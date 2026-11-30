package com.college.dataops;

import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.students.StudentDtos.PromotionPreview;
import com.college.students.StudentDtos.PromotionRequest;
import com.college.students.StudentService;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Academic-year rollover (PLAN.md 6.9): previewable, idempotent, never overwrites history. Creates the next academic
 * year and its terms (dates and names shifted by one year), promotes each selected batch to its next semester or
 * graduates it (through the existing per-batch promotion, which keeps enrollment history), and, when the current
 * year is rolled over, makes the new year current: the old year's open terms are closed and the first new term
 * becomes active. A year is rolled over at most once; repeating the request returns the recorded result.
 */
@Service
@Transactional
public class RolloverService {

    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(\\d{4})(?:([-/])(\\d{2,4}))?(?!\\d)");

    public record TermPlan(String name, String termType, LocalDate startDate, LocalDate endDate) {
    }

    public record BatchPlan(UUID batchId, String batchName, int fromTermNo, int toTermNo, boolean graduation, int students, int skipped,
                            List<String> skippedReasons) {
    }

    public record Preview(UUID fromYearId, String fromYearName, boolean fromYearIsCurrent, String newYearName, LocalDate newYearStart,
                          LocalDate newYearEnd, boolean newYearExists, List<TermPlan> terms, List<BatchPlan> batches,
                          List<String> warnings, boolean alreadyRolledOver, Map<String, Object> previousResult) {
    }

    public record ExecuteInput(@NotNull UUID fromYearId, @Size(max = 200) List<UUID> batchIds, LocalDate effectiveFrom) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final StudentService studentService;
    private final AuditService audit;
    private final JsonMapper json;
    private final AppProperties props;

    public RolloverService(JdbcTemplate jdbc, CurrentUser currentUser, StudentService studentService, AuditService audit, JsonMapper json,
                           AppProperties props) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.studentService = studentService;
        this.audit = audit;
        this.json = json;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public Preview preview(UUID fromYearId, List<UUID> batchIds) {
        require();
        Map<String, Object> year = year(fromYearId);
        String newName = shiftName((String) year.get("name"));
        LocalDate start = ((java.sql.Date) year.get("start_date")).toLocalDate().plusYears(1);
        LocalDate end = ((java.sql.Date) year.get("end_date")).toLocalDate().plusYears(1);
        boolean exists = count("select count(*) from academic_years where name = ?", newName) > 0;
        List<TermPlan> terms = jdbc.query("select name, term_type, start_date, end_date from terms where academic_year_id = ? order by start_date",
                (rs, i) -> new TermPlan(shiftName(rs.getString(1)), rs.getString(2), rs.getDate(3).toLocalDate().plusYears(1),
                        rs.getDate(4).toLocalDate().plusYears(1)), fromYearId);
        List<BatchPlan> batches = new ArrayList<>();
        for (UUID b : selectedBatches(batchIds)) {
            PromotionPreview p = studentService.previewPromotion(b);
            batches.add(new BatchPlan(b, p.batchName(), p.fromTermNo(), p.toTermNo(), p.graduation(), p.eligible(), p.skipped(), p.skippedReasons()));
        }
        List<String> warnings = new ArrayList<>();
        int open = count("select count(*) from terms where academic_year_id = ? and status <> 'CLOSED'", fromYearId);
        if (open > 0) warnings.add(open + " term(s) of " + year.get("name") + " are not closed yet; rollover closes them");
        int unpublished = count("""
                select count(*) from exams e join terms t on t.id = e.term_id where t.academic_year_id = ? and e.status not in ('PUBLISHED','CANCELLED')
                """, fromYearId);
        if (unpublished > 0) warnings.add(unpublished + " exam(s) of this year are not published yet");
        int pendingRegs = count("""
                select count(*) from subject_registrations r join terms t on t.id = r.term_id where t.academic_year_id = ? and r.status = 'SUBMITTED'
                """, fromYearId);
        if (pendingRegs > 0) warnings.add(pendingRegs + " course registration(s) are still waiting for approval");
        if (batches.stream().anyMatch(b -> b.skipped() > 0)) warnings.add("Some students are not in their batch's semester and will not move; see the batch details");
        Map<String, Object> previous = previous(fromYearId);
        return new Preview(fromYearId, (String) year.get("name"), Boolean.TRUE.equals(year.get("is_current")), newName, start, end, exists, terms,
                batches, warnings, previous != null, previous);
    }

    /** Runs the rollover once. A second call for the same year returns the first run's result unchanged. */
    public Map<String, Object> execute(ExecuteInput in) {
        AuthContext ctx = require();
        // Serialise concurrent attempts on the same year.
        jdbc.query("select id from academic_years where id = ? for update", rs -> {
        }, in.fromYearId());
        Map<String, Object> previous = previous(in.fromYearId());
        if (previous != null) return previous;
        Preview p = preview(in.fromYearId(), in.batchIds());
        LocalDate effective = in.effectiveFrom() != null ? in.effectiveFrom() : LocalDate.now(props.zone());

        UUID newYear = jdbc.queryForList("select id from academic_years where name = ?", UUID.class, p.newYearName()).stream().findFirst().orElse(null);
        if (newYear == null) {
            newYear = UUID.randomUUID();
            jdbc.update("insert into academic_years (id, name, start_date, end_date, is_current, created_at, updated_at) values (?,?,?,?, false, now(), now())",
                    newYear, p.newYearName(), p.newYearStart(), p.newYearEnd());
        }
        int termsCreated = 0;
        UUID firstTerm = null;
        for (TermPlan t : p.terms()) {
            UUID existing = jdbc.queryForList("select id from terms where academic_year_id = ? and name = ?", UUID.class, newYear, t.name())
                    .stream().findFirst().orElse(null);
            if (existing == null) {
                existing = UUID.randomUUID();
                jdbc.update("""
                        insert into terms (id, academic_year_id, name, term_type, start_date, end_date, status, created_at, updated_at)
                        values (?,?,?,?,?,?, 'PLANNED', now(), now())
                        """, existing, newYear, t.name(), t.termType(), t.startDate(), t.endDate());
                termsCreated++;
            }
            if (firstTerm == null) firstTerm = existing;
        }

        List<Map<String, Object>> promoted = new ArrayList<>();
        for (BatchPlan b : p.batches()) {
            PromotionPreview r = studentService.promote(new PromotionRequest(b.batchId(), b.fromTermNo(), effective));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("batch", r.batchName());
            m.put("action", r.graduation() ? "GRADUATED" : "PROMOTED");
            m.put("toTermNo", r.toTermNo());
            m.put("students", r.eligible());
            m.put("skipped", r.skipped());
            promoted.add(m);
        }

        int closed = jdbc.update("update terms set status = 'CLOSED', updated_at = now(), version = version + 1 where academic_year_id = ? and status <> 'CLOSED'",
                in.fromYearId());
        boolean madeCurrent = false;
        if (p.fromYearIsCurrent()) {
            jdbc.update("update academic_years set is_current = false, updated_at = now() where is_current");
            jdbc.update("update academic_years set is_current = true, updated_at = now() where id = ?", newYear);
            if (firstTerm != null) jdbc.update("update terms set status = 'ACTIVE', updated_at = now() where id = ?", firstTerm);
            madeCurrent = true;
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("fromYear", p.fromYearName());
        summary.put("newYear", p.newYearName());
        summary.put("newYearId", newYear);
        summary.put("termsCreated", termsCreated);
        summary.put("termsClosed", closed);
        summary.put("newYearIsCurrent", madeCurrent);
        summary.put("batches", promoted);
        summary.put("ranAt", Instant.now().toString());
        jdbc.update("insert into rollover_runs (id, from_year_id, to_year_id, summary, run_by, run_at) values (?,?,?,?,?, now())",
                UUID.randomUUID(), in.fromYearId(), newYear, json.writeValueAsString(summary), ctx.userId());
        audit.record("rollover.execute", "AcademicYear", in.fromYearId(), p.fromYearName() + " → " + p.newYearName(), summary);
        return summary;
    }

    // ================================================================== helpers

    /** "2025-26" → "2026-27", "2026" → "2027", "Odd Semester 2026" → "Odd Semester 2027"; otherwise appends " (next)". */
    static String shiftName(String name) {
        Matcher m = YEAR.matcher(name);
        StringBuilder b = new StringBuilder();
        boolean found = false;
        while (m.find()) {
            found = true;
            int y = Integer.parseInt(m.group(1)) + 1;
            String rep = String.valueOf(y);
            if (m.group(3) != null) {
                int second = Integer.parseInt(m.group(3)) + 1;
                rep += m.group(2) + (m.group(3).length() == 2 ? String.format("%02d", second % 100) : String.valueOf(second));
            }
            m.appendReplacement(b, rep);
        }
        m.appendTail(b);
        return found ? b.toString() : name + " (next)";
    }

    private List<UUID> selectedBatches(List<UUID> batchIds) {
        if (batchIds != null) {
            for (UUID b : batchIds) {
                if (count("select count(*) from batches where id = ? and status = 'ACTIVE'", b) == 0) throw ApiException.badRequest("unknown_batch", "A selected batch is not active");
            }
            return batchIds;
        }
        return jdbc.queryForList("select b.id from batches b join programs p on p.id = b.program_id where b.status = 'ACTIVE' order by p.code, b.start_year", UUID.class);
    }

    private Map<String, Object> year(UUID id) {
        return jdbc.queryForList("select * from academic_years where id = ?", id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Academic year"));
    }

    private Map<String, Object> previous(UUID fromYearId) {
        return jdbc.queryForList("select summary from rollover_runs where from_year_id = ?", String.class, fromYearId).stream().findFirst()
                .map(s -> json.readValue(s, new TypeReference<Map<String, Object>>() {
                })).orElse(null);
    }

    private AuthContext require() {
        AuthContext ctx = currentUser.get();
        if (!ctx.hasCollegeWide("college.manage") || !ctx.hasCollegeWide("students.promote")) {
            throw ApiException.forbidden("Rollover needs college administration and promotion rights");
        }
        return ctx;
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }
}
