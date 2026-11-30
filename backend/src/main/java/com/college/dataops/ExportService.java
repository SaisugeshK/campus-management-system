package com.college.dataops;

import com.college.files.FileService;
import com.college.files.StoredFile;
import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.policy.PolicyService;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import jakarta.validation.constraints.NotBlank;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Report exports (PLAN.md section 8): CSV files generated in the background from a queue, so large exports never
 * block a request. Access is checked when the export is requested (permission and department scope are captured
 * in the job) and the file is private to the requester. Exports are capped in size, written without sensitive
 * columns the requester may not see, and protected against spreadsheet formula injection.
 */
@Service
public class ExportService {

    private static final Logger log = LoggerFactory.getLogger(ExportService.class);
    static final int MAX_ROWS = 50_000;

    /** Report definitions: who may run them. */
    public record ReportInfo(String code, String title, String description, List<String> filters) {
    }

    public record ExportInput(@NotBlank String report, Map<String, String> params) {
    }

    public record ExportView(UUID id, String report, Map<String, String> params, String status, Integer rowCount, UUID fileId,
                             String error, Instant createdAt, Instant finishedAt) {
    }

    private static final Map<String, ReportInfo> REPORTS = new LinkedHashMap<>();

    static {
        REPORTS.put("STUDENTS", new ReportInfo("STUDENTS", "Student list", "Students with programme, batch, section and status",
                List.of("departmentId", "programId", "batchId", "status")));
        REPORTS.put("ATTENDANCE_SHORTAGE", new ReportInfo("ATTENDANCE_SHORTAGE", "Attendance shortage",
                "Students below an attendance percentage in a semester", List.of("termId", "threshold", "departmentId")));
        REPORTS.put("RESULTS", new ReportInfo("RESULTS", "Published results", "Published results of one exam", List.of("examId", "departmentId")));
        REPORTS.put("FEE_DUES", new ReportInfo("FEE_DUES", "Fee dues", "Outstanding fees per student (overdue only by default)",
                List.of("overdueOnly", "departmentId")));
        REPORTS.put("AUDIT", new ReportInfo("AUDIT", "Audit log", "Audit events in a date range (at most 31 days)", List.of("from", "to", "action")));
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final FileService files;
    private final AuditService audit;
    private final PolicyService policy;
    private final JsonMapper json;
    private final TransactionTemplate tx;

    public ExportService(JdbcTemplate jdbc, CurrentUser currentUser, FileService files, AuditService audit, PolicyService policy,
                         JsonMapper json, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.files = files;
        this.audit = audit;
        this.policy = policy;
        this.json = json;
        this.tx = tx;
    }

    /** Reports the current user may export. */
    @Transactional(readOnly = true)
    public List<ReportInfo> reports() {
        AuthContext ctx = currentUser.get();
        if (!ctx.has("reports.export")) return List.of();
        return REPORTS.values().stream().filter(r -> scopeFor(ctx, r.code()) != null).toList();
    }

    @Transactional
    public ExportView request(ExportInput in) {
        AuthContext ctx = currentUser.require("reports.export");
        if (!REPORTS.containsKey(in.report())) throw ApiException.badRequest("unknown_report", "Unknown report");
        Scope scope = scopeFor(ctx, in.report());
        if (scope == null) throw ApiException.forbidden("You cannot export this report");
        Map<String, String> params = new HashMap<>(in.params() == null ? Map.of() : in.params());
        params.keySet().retainAll(Set.copyOf(REPORTS.get(in.report()).filters()));
        validate(in.report(), params);
        // The department scope is fixed at request time; the background run does not re-read the user's roles.
        if (scope.departments() != null) {
            String dept = params.get("departmentId");
            if (dept != null && !scope.departments().contains(UUID.fromString(dept))) throw ApiException.forbidden("That department is outside your access");
            params.put("_scope", String.join(",", scope.departments().stream().map(UUID::toString).toList()));
        }
        if (scope.sensitive()) params.put("_sensitive", "true");
        Integer queued = jdbc.queryForObject("select count(*) from export_jobs where requested_by = ? and status in ('QUEUED','RUNNING')",
                Integer.class, ctx.userId());
        if (queued != null && queued >= 3) throw ApiException.rule("too_many_exports", "You already have 3 exports running; wait for them to finish");
        UUID id = UUID.randomUUID();
        jdbc.update("insert into export_jobs (id, report, params, status, requested_by, created_at) values (?,?,?, 'QUEUED', ?, now())",
                id, in.report(), json.writeValueAsString(params), ctx.userId());
        audit.record("export.request", "ExportJob", id, in.report(), Map.of("params", publicParams(params)));
        return view(id);
    }

    @Transactional(readOnly = true)
    public List<ExportView> mine() {
        AuthContext ctx = currentUser.get();
        return jdbc.queryForList("select id from export_jobs where requested_by = ? order by created_at desc limit 50", UUID.class, ctx.userId())
                .stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public ExportView get(UUID id) {
        ExportView v = view(id);
        UUID owner = jdbc.queryForObject("select requested_by from export_jobs where id = ?", UUID.class, id);
        if (!currentUser.get().isUser(owner)) throw ApiException.notFound("Export");
        return v;
    }

    // ================================================================== background worker

    @Scheduled(fixedDelay = 5_000, initialDelay = 15_000)
    public void scheduledRun() {
        runPending();
    }

    /** Runs queued exports one by one, each in its own transaction. Returns how many ran. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public int runPending() {
        int n = 0;
        while (n < 20) {
            UUID id = tx.execute(s -> jdbc.queryForList("""
                    update export_jobs set status = 'RUNNING', started_at = now() where id = (
                      select id from export_jobs where status = 'QUEUED' order by created_at limit 1 for update skip locked) returning id
                    """, UUID.class).stream().findFirst().orElse(null));
            if (id == null) break;
            n++;
            try {
                tx.executeWithoutResult(s -> generate(id));
            } catch (RuntimeException e) {
                log.warn("Export {} failed: {}", id, e.toString());
                String msg = e instanceof ApiException ? e.getMessage() : "The export failed; try again or narrow the filters";
                tx.executeWithoutResult(s -> jdbc.update("update export_jobs set status = 'FAILED', error = ?, finished_at = now() where id = ?",
                        msg.length() > 1000 ? msg.substring(0, 1000) : msg, id));
            }
        }
        return n;
    }

    private void generate(UUID id) {
        Map<String, Object> job = jdbc.queryForMap("select * from export_jobs where id = ?", id);
        String report = (String) job.get("report");
        Map<String, String> p = json.readValue((String) job.get("params"), new TypeReference<Map<String, String>>() {
        });
        UUID[] scope = p.containsKey("_scope") && !p.get("_scope").isEmpty()
                ? java.util.Arrays.stream(p.get("_scope").split(",")).map(UUID::fromString).toArray(UUID[]::new) : null;
        boolean sensitive = "true".equals(p.get("_sensitive"));
        StringBuilder out = new StringBuilder("﻿");
        int[] rows = {0};
        Consumer<List<?>> emit = cells -> {
            if (rows[0] >= MAX_ROWS) throw ApiException.rule("too_large", "More than " + MAX_ROWS + " rows; narrow the filters");
            out.append(Csv.line(cells));
            rows[0]++;
        };
        switch (report) {
            case "STUDENTS" -> students(p, scope, sensitive, out, emit);
            case "ATTENDANCE_SHORTAGE" -> attendance(p, scope, out, emit);
            case "RESULTS" -> results(p, scope, out, emit);
            case "FEE_DUES" -> dues(p, scope, out, emit);
            case "AUDIT" -> auditLog(p, out, emit);
            default -> throw ApiException.badRequest("unknown_report", "Unknown report");
        }
        UUID owner = (UUID) job.get("requested_by");
        String name = report.toLowerCase().replace('_', '-') + "-" + LocalDate.now() + ".csv";
        StoredFile f = files.storeGenerated(out.toString().getBytes(StandardCharsets.UTF_8), name, "text/csv", owner, "EXPORT");
        jdbc.update("update export_jobs set status = 'DONE', row_count = ?, file_id = ?, finished_at = now() where id = ?", rows[0], f.getId(), id);
        audit.recordAs(owner, "export.complete", "ExportJob", id, report + ": " + rows[0] + " rows");
    }

    // ================================================================== reports

    private void students(Map<String, String> p, UUID[] scope, boolean sensitive, StringBuilder out, Consumer<List<?>> emit) {
        out.append(Csv.line(sensitive
                ? List.of("Roll no", "Admission no", "Name", "Email", "Phone", "Programme", "Batch", "Section", "Semester", "Status")
                : List.of("Roll no", "Admission no", "Name", "Programme", "Batch", "Section", "Semester", "Status")));
        jdbc.query("""
                select s.roll_no, s.admission_no, s.full_name, s.email, s.phone, p.name program, b.name batch, sec.name section, s.current_term_no, s.status
                from students s join programs p on p.id = s.program_id join batches b on b.id = s.batch_id left join sections sec on sec.id = s.section_id
                where (cast(? as uuid[]) is null or p.department_id = any(cast(? as uuid[])))
                  and (cast(? as uuid) is null or p.department_id = ?) and (cast(? as uuid) is null or s.program_id = ?)
                  and (cast(? as uuid) is null or s.batch_id = ?) and (cast(? as varchar) is null or s.status = ?)
                order by p.code, b.start_year, s.roll_no
                """, rs -> {
            emit.accept(sensitive
                    ? List.of(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), nz(rs.getString(5)), rs.getString(6), rs.getString(7),
                    nz(rs.getString(8)), rs.getInt(9), rs.getString(10))
                    : List.of(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(6), rs.getString(7), nz(rs.getString(8)), rs.getInt(9),
                    rs.getString(10)));
        }, scope, scope, uuid(p, "departmentId"), uuid(p, "departmentId"), uuid(p, "programId"), uuid(p, "programId"),
                uuid(p, "batchId"), uuid(p, "batchId"), p.get("status"), p.get("status"));
    }

    private void attendance(Map<String, String> p, UUID[] scope, StringBuilder out, Consumer<List<?>> emit) {
        double threshold = Double.parseDouble(p.getOrDefault("threshold", "75"));
        boolean excusedIn = policy.getBool("attendance.excused_in_denominator", false);
        out.append(Csv.line(List.of("Roll no", "Name", "Programme", "Section", "Classes", "Present", "Excused", "Attendance %")));
        jdbc.query("""
                select s.roll_no, s.full_name, p.name, sec.name, count(*) total,
                  count(*) filter (where ar.status in ('PRESENT','LATE')) present, count(*) filter (where ar.status = 'EXCUSED') excused
                from attendance_records ar join teaching_sessions ts on ts.id = ar.session_id join course_offerings o on o.id = ts.offering_id
                join students s on s.id = ar.student_id join programs p on p.id = s.program_id left join sections sec on sec.id = s.section_id
                where o.term_id = ? and ts.status <> 'CANCELLED'
                  and (cast(? as uuid[]) is null or p.department_id = any(cast(? as uuid[]))) and (cast(? as uuid) is null or p.department_id = ?)
                group by s.id, s.roll_no, s.full_name, p.name, sec.name order by s.roll_no
                """, rs -> {
            int total = rs.getInt(5);
            int present = rs.getInt(6);
            int excused = rs.getInt(7);
            int denom = total - (excusedIn ? 0 : excused);
            double pct = denom <= 0 ? 100.0 : Math.round(present * 1000.0 / denom) / 10.0;
            if (pct < threshold) emit.accept(List.of(rs.getString(1), rs.getString(2), rs.getString(3), nz(rs.getString(4)), total, present, excused, pct));
        }, UUID.fromString(p.get("termId")), scope, scope, uuid(p, "departmentId"), uuid(p, "departmentId"));
    }

    private void results(Map<String, String> p, UUID[] scope, StringBuilder out, Consumer<List<?>> emit) {
        out.append(Csv.line(List.of("Roll no", "Name", "Subject code", "Subject", "Marks", "Max marks", "Grade", "Grade point", "Credits", "Result")));
        jdbc.query("""
                select s.roll_no, s.full_name, sub.code, sub.name, r.marks, r.max_marks, r.grade, r.grade_point, r.credits, r.status
                from exam_results r join students s on s.id = r.student_id join subjects sub on sub.id = r.subject_id
                join programs p on p.id = s.program_id
                where r.exam_id = ? and r.current
                  and (cast(? as uuid[]) is null or p.department_id = any(cast(? as uuid[]))) and (cast(? as uuid) is null or p.department_id = ?)
                order by s.roll_no, sub.code
                """, rs -> {
            emit.accept(List.of(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5) == null ? "" : rs.getBigDecimal(5),
                    rs.getBigDecimal(6), rs.getString(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getString(10)));
        }, UUID.fromString(p.get("examId")), scope, scope, uuid(p, "departmentId"), uuid(p, "departmentId"));
    }

    private void dues(Map<String, String> p, UUID[] scope, StringBuilder out, Consumer<List<?>> emit) {
        boolean overdueOnly = !"false".equals(p.get("overdueOnly"));
        out.append(Csv.line(List.of("Roll no", "Name", "Programme", "Fee", "Due date", "Amount", "Paid", "Concession", "Outstanding", "Currency")));
        jdbc.query("""
                select s.roll_no, s.full_name, p.name, o.description, o.due_date, o.amount, o.paid_amount, o.concession_amount,
                  o.amount - o.paid_amount - o.concession_amount outstanding, o.currency
                from fee_obligations o join students s on s.id = o.student_id join programs p on p.id = s.program_id
                where o.status in ('OPEN','PARTIAL') and (not ? or o.due_date < current_date)
                  and (cast(? as uuid[]) is null or p.department_id = any(cast(? as uuid[]))) and (cast(? as uuid) is null or p.department_id = ?)
                order by s.roll_no, o.due_date
                """, rs -> {
            emit.accept(List.of(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getDate(5).toLocalDate(), rs.getBigDecimal(6),
                    rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getString(10)));
        }, overdueOnly, scope, scope, uuid(p, "departmentId"), uuid(p, "departmentId"));
    }

    private void auditLog(Map<String, String> p, StringBuilder out, Consumer<List<?>> emit) {
        out.append(Csv.line(List.of("Time (UTC)", "Actor", "Action", "Entity type", "Entity id", "Summary")));
        LocalDate from = LocalDate.parse(p.get("from"));
        LocalDate to = LocalDate.parse(p.get("to"));
        jdbc.query("""
                select e.occurred_at, u.email, e.action, e.entity_type, e.entity_id, e.summary from audit_events e left join users u on u.id = e.actor_id
                where e.occurred_at >= ? and e.occurred_at < ? and (cast(? as varchar) is null or e.action like ? || '%')
                order by e.occurred_at
                """, rs -> {
            emit.accept(List.of(rs.getTimestamp(1).toInstant().toString(), nz(rs.getString(2)), rs.getString(3), rs.getString(4), nz(rs.getString(5)),
                    nz(rs.getString(6))));
        }, Timestamp.valueOf(from.atStartOfDay()), Timestamp.valueOf(to.plusDays(1).atStartOfDay()), p.get("action"), p.get("action"));
    }

    // ================================================================== access

    /** Departments a report covers for this user (null departments = college-wide); null result = not allowed. */
    private record Scope(Set<UUID> departments, boolean sensitive) {
    }

    private Scope scopeFor(AuthContext ctx, String report) {
        String perm = switch (report) {
            case "STUDENTS" -> "students.view";
            case "ATTENDANCE_SHORTAGE" -> "attendance.view";
            case "RESULTS" -> "results.view";
            case "FEE_DUES" -> "fees.view";
            case "AUDIT" -> "audit.view";
            default -> null;
        };
        if (perm == null || !ctx.has("reports.export")) return null;
        if (ctx.hasCollegeWide(perm)) return new Scope(null, "STUDENTS".equals(report) && ctx.hasCollegeWide("students.manage"));
        if ("AUDIT".equals(report)) return null;
        // Department-scoped exports only for heads of department (teachers' access is per class, not per department).
        Set<UUID> depts = new java.util.HashSet<>();
        for (AuthContext.Grant g : ctx.grants()) {
            if (g.departmentId() != null && "HOD".equals(g.roleCode()) && g.permissions().contains(perm)) depts.add(g.departmentId());
        }
        return depts.isEmpty() ? null : new Scope(depts, false);
    }

    private void validate(String report, Map<String, String> p) {
        try {
            for (String k : List.of("departmentId", "programId", "batchId", "termId", "examId")) if (p.get(k) != null && !p.get(k).isBlank()) UUID.fromString(p.get(k));
            p.values().removeIf(v -> v == null || v.isBlank());
            switch (report) {
                case "ATTENDANCE_SHORTAGE" -> {
                    if (!p.containsKey("termId")) throw ApiException.badRequest("term_required", "Choose a semester");
                    double t = Double.parseDouble(p.getOrDefault("threshold", "75"));
                    if (t <= 0 || t > 100) throw ApiException.badRequest("invalid_threshold", "The threshold must be between 0 and 100");
                }
                case "RESULTS" -> {
                    if (!p.containsKey("examId")) throw ApiException.badRequest("exam_required", "Choose an exam");
                }
                case "AUDIT" -> {
                    if (!p.containsKey("from") || !p.containsKey("to")) throw ApiException.badRequest("range_required", "Choose a date range");
                    LocalDate f = LocalDate.parse(p.get("from"));
                    LocalDate t = LocalDate.parse(p.get("to"));
                    if (t.isBefore(f) || ChronoUnit.DAYS.between(f, t) > 31) throw ApiException.badRequest("invalid_range", "Choose at most 31 days");
                }
                case "STUDENTS" -> {
                    if (p.containsKey("status") && !Set.of("ACTIVE", "SUSPENDED", "TRANSFERRED", "WITHDRAWN", "GRADUATED").contains(p.get("status"))) {
                        throw ApiException.badRequest("invalid_status", "Unknown student status");
                    }
                }
                default -> {
                }
            }
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw ApiException.badRequest("invalid_filter", "A filter value is not valid");
        }
    }

    private ExportView view(UUID id) {
        Map<String, Object> j = jdbc.queryForList("select * from export_jobs where id = ?", id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Export"));
        Map<String, String> params = json.readValue((String) j.get("params"), new TypeReference<Map<String, String>>() {
        });
        return new ExportView(id, (String) j.get("report"), publicParams(params), (String) j.get("status"), (Integer) j.get("row_count"),
                (UUID) j.get("file_id"), (String) j.get("error"), ts(j.get("created_at")), ts(j.get("finished_at")));
    }

    private static Map<String, String> publicParams(Map<String, String> p) {
        Map<String, String> m = new LinkedHashMap<>(p);
        m.keySet().removeIf(k -> k.startsWith("_"));
        return m;
    }

    private static UUID uuid(Map<String, String> p, String k) {
        return p.get(k) == null ? null : UUID.fromString(p.get(k));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static Instant ts(Object o) {
        if (o == null) return null;
        if (o instanceof Timestamp t) return t.toInstant();
        if (o instanceof java.time.OffsetDateTime d) return d.toInstant();
        return (Instant) o;
    }
}
