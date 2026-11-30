package com.college.dataops;

import com.college.identity.domain.User;
import com.college.identity.service.UserAdminService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.sequence.SequenceService;
import com.college.staff.StaffDtos.StaffRequest;
import com.college.staff.StaffService;
import com.college.students.Guardian;
import com.college.students.GuardianLink;
import com.college.students.GuardianLinkRepository;
import com.college.students.GuardianRepository;
import com.college.students.Student;
import com.college.students.StudentEnrollment;
import com.college.students.StudentEnrollmentRepository;
import com.college.students.StudentRepository;
import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Bulk import of students and staff from CSV (PLAN.md section 8). Upload → every row validated against the database
 * and the rest of the file → preview with row-level errors → commit. Commit is all-or-nothing, re-validates first
 * (the data may have changed since the preview), and happens at most once per job. The uploaded file (personal data)
 * is deleted once the job is committed or discarded; only the summary is kept. Accounts are created as invited
 * users; invitations are sent only when requested.
 */
@Service
@Transactional
public class ImportService {

    static final int MAX_ROWS = 2000;
    static final int MAX_CHARS = 2_000_000;
    private static final java.util.regex.Pattern EMAIL = java.util.regex.Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    public static final List<String> STUDENT_COLUMNS = List.of("full_name", "email", "program_code", "batch_name", "section_name", "admission_no",
            "roll_no", "phone", "date_of_birth", "gender", "admission_date", "guardian_name", "guardian_email", "guardian_phone", "guardian_relation");
    public static final List<String> STAFF_COLUMNS = List.of("full_name", "email", "department_code", "staff_type", "designation", "joining_date",
            "employee_no", "phone", "date_of_birth", "gender", "specialization");
    private static final Set<String> STUDENT_REQUIRED = Set.of("full_name", "email", "program_code", "batch_name");
    private static final Set<String> STAFF_REQUIRED = Set.of("full_name", "email", "department_code", "staff_type", "designation", "joining_date");

    public record UploadInput(@NotBlank @Pattern(regexp = "STUDENTS|STAFF") String kind, @Size(max = 255) String fileName,
                              @NotBlank String csv, Boolean sendInvitations) {
    }

    public record RowError(int row, String field, String message) {
    }

    public record JobView(UUID id, String kind, String fileName, String status, int totalRows, int validRows, int errorRows,
                          List<String> columns, List<List<String>> preview, List<RowError> errors, Map<String, Object> result,
                          boolean sendInvitations, Instant createdAt, String createdByName, Instant committedAt) {
    }

    /** One parsed row with its resolved references (filled during validation). */
    private record Row(int line, Map<String, String> v, Map<String, Object> ref) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final JsonMapper json;
    private final AppProperties props;
    private final SequenceService sequences;
    private final UserAdminService userAdmin;
    private final StudentRepository students;
    private final StudentEnrollmentRepository enrollments;
    private final GuardianRepository guardians;
    private final GuardianLinkRepository guardianLinks;
    private final StaffService staffService;
    private final EntityManager em;

    public ImportService(JdbcTemplate jdbc, CurrentUser currentUser, AuditService audit, JsonMapper json, AppProperties props,
                         SequenceService sequences, UserAdminService userAdmin, StudentRepository students,
                         StudentEnrollmentRepository enrollments, GuardianRepository guardians, GuardianLinkRepository guardianLinks,
                         StaffService staffService, EntityManager em) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.audit = audit;
        this.json = json;
        this.props = props;
        this.sequences = sequences;
        this.userAdmin = userAdmin;
        this.students = students;
        this.enrollments = enrollments;
        this.guardians = guardians;
        this.guardianLinks = guardianLinks;
        this.staffService = staffService;
        this.em = em;
    }

    /** A template with the header row and one example row. */
    public String template(String kind) {
        if ("STUDENTS".equals(kind)) {
            return Csv.line(STUDENT_COLUMNS) + Csv.line(List.of("Asha Verma", "asha.verma@example.org", "BTECH-CSE", "2026-2030", "A", "", "",
                    "+91 90000 00000", "2008-05-14", "FEMALE", "2026-07-15", "Ravi Verma", "ravi.verma@example.org", "+91 90000 00001", "Father"));
        }
        if ("STAFF".equals(kind)) {
            return Csv.line(STAFF_COLUMNS) + Csv.line(List.of("Dr. Kiran Rao", "kiran.rao@example.org", "CSE", "TEACHING", "Assistant Professor",
                    "2026-06-01", "", "+91 90000 00002", "", "", "Machine learning"));
        }
        throw ApiException.badRequest("unknown_kind", "Use STUDENTS or STAFF");
    }

    // ================================================================== upload and validate

    public JobView upload(UploadInput in) {
        AuthContext ctx = requireFor(in.kind());
        if (in.csv().length() > MAX_CHARS) throw ApiException.badRequest("file_too_large", "The file is larger than 2 MB; split it into smaller files");
        List<List<String>> rows = Csv.parse(in.csv());
        if (rows.isEmpty()) throw ApiException.badRequest("empty_file", "The file is empty");
        if (rows.size() - 1 > MAX_ROWS) throw ApiException.badRequest("too_many_rows", "At most " + MAX_ROWS + " rows per file");
        List<String> header = rows.get(0).stream().map(h -> h.trim().toLowerCase(Locale.ROOT).replace(' ', '_')).toList();
        List<String> expected = "STUDENTS".equals(in.kind()) ? STUDENT_COLUMNS : STAFF_COLUMNS;
        Set<String> required = "STUDENTS".equals(in.kind()) ? STUDENT_REQUIRED : STAFF_REQUIRED;
        List<String> missing = required.stream().filter(c -> !header.contains(c)).sorted().toList();
        if (!missing.isEmpty()) throw ApiException.badRequest("missing_columns", "Missing column(s): " + String.join(", ", missing) + ". Download the template.");
        List<String> unknown = header.stream().filter(h -> !h.isEmpty() && !expected.contains(h)).toList();
        if (!unknown.isEmpty()) throw ApiException.badRequest("unknown_columns", "Unknown column(s): " + String.join(", ", unknown));
        if (rows.size() == 1) throw ApiException.badRequest("no_rows", "The file has a header but no rows");

        List<RowError> errors = new ArrayList<>();
        List<Row> parsed = validate(in.kind(), header, rows, errors);
        Set<Integer> bad = new HashSet<>();
        errors.forEach(e -> bad.add(e.row()));
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into import_jobs (id, kind, file_name, status, total_rows, valid_rows, error_rows, content, errors, send_invitations, created_by, created_at)
                values (?,?,?, 'VALIDATED', ?,?,?,?,?,?,?, now())
                """, id, in.kind(), in.fileName(), parsed.size(), parsed.size() - bad.size(), bad.size(), in.csv(), json.writeValueAsString(errors),
                Boolean.TRUE.equals(in.sendInvitations()), ctx.userId());
        audit.record("import.upload", "ImportJob", id, in.kind() + ": " + parsed.size() + " rows, " + bad.size() + " with errors");
        return view(id);
    }

    /** Commits a fully valid job. Re-validates first; a job is committed at most once. */
    public JobView commit(UUID id) {
        Map<String, Object> job = jdbc.queryForList("select * from import_jobs where id = ? for update", id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Import"));
        String kind = (String) job.get("kind");
        AuthContext ctx = requireFor(kind);
        if (!ctx.isUser((UUID) job.get("created_by"))) throw ApiException.forbidden("Only the person who uploaded the file can commit it");
        if (!"VALIDATED".equals(job.get("status"))) throw ApiException.conflict("already_" + ((String) job.get("status")).toLowerCase(), "This import is already " + ((String) job.get("status")).toLowerCase());
        List<List<String>> rows = Csv.parse((String) job.get("content"));
        List<String> header = rows.get(0).stream().map(h -> h.trim().toLowerCase(Locale.ROOT).replace(' ', '_')).toList();
        List<RowError> errors = new ArrayList<>();
        List<Row> parsed = validate(kind, header, rows, errors);
        if (!errors.isEmpty()) {
            Set<Integer> bad = new HashSet<>();
            errors.forEach(e -> bad.add(e.row()));
            jdbc.update("update import_jobs set errors = ?, valid_rows = ?, error_rows = ?, version = version + 1 where id = ?",
                    json.writeValueAsString(errors), parsed.size() - bad.size(), bad.size(), id);
            throw ApiException.rule("rows_invalid", bad.size() + " row(s) have errors; fix the file and upload it again");
        }
        boolean invite = Boolean.TRUE.equals(job.get("send_invitations"));
        int created = 0;
        List<String> numbers = new ArrayList<>();
        for (Row r : parsed) {
            numbers.add("STUDENTS".equals(kind) ? createStudent(r, invite) : createStaff(r, invite));
            created++;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("created", created);
        result.put("first", numbers.isEmpty() ? null : numbers.get(0));
        result.put("last", numbers.isEmpty() ? null : numbers.get(numbers.size() - 1));
        result.put("invitationsSent", invite);
        jdbc.update("""
                update import_jobs set status = 'COMMITTED', result = ?, committed_by = ?, committed_at = now(), version = version + 1,
                  content = '' where id = ?
                """, json.writeValueAsString(result), ctx.userId(), id);
        audit.record("import.commit", "ImportJob", id, kind + ": " + created + " created");
        return view(id);
    }

    public JobView discard(UUID id) {
        Map<String, Object> job = jdbc.queryForList("select * from import_jobs where id = ? for update", id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Import"));
        requireFor((String) job.get("kind"));
        if (!"VALIDATED".equals(job.get("status"))) throw ApiException.conflict("not_open", "Only validated imports can be discarded");
        // The uploaded content holds personal data; drop it when the import is abandoned.
        jdbc.update("update import_jobs set status = 'DISCARDED', content = '', version = version + 1 where id = ?", id);
        audit.record("import.discard", "ImportJob", id, null);
        return view(id);
    }

    @Transactional(readOnly = true)
    public List<JobView> list() {
        AuthContext ctx = currentUser.get();
        List<String> kinds = new ArrayList<>();
        if (canImport(ctx, "STUDENTS")) kinds.add("STUDENTS");
        if (canImport(ctx, "STAFF")) kinds.add("STAFF");
        if (kinds.isEmpty()) throw ApiException.forbidden("You cannot import data");
        return jdbc.queryForList("select id from import_jobs where kind = any(?) order by created_at desc limit 50", UUID.class,
                (Object) kinds.toArray(new String[0])).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public JobView get(UUID id) {
        JobView v = view(id);
        requireFor(v.kind());
        return v;
    }

    // ================================================================== validation

    private List<Row> validate(String kind, List<String> header, List<List<String>> rows, List<RowError> errors) {
        List<Row> out = new ArrayList<>();
        Set<String> emails = new HashSet<>();
        Set<String> numbers = new HashSet<>();
        Set<String> rolls = new HashSet<>();
        for (int i = 1; i < rows.size(); i++) {
            int line = i + 1;
            Map<String, String> v = new HashMap<>();
            List<String> cells = rows.get(i);
            for (int c = 0; c < header.size(); c++) {
                String cell = c < cells.size() ? cells.get(c).trim() : "";
                if (!header.get(c).isEmpty()) v.put(header.get(c), cell);
            }
            if (cells.size() > header.size() && cells.subList(header.size(), cells.size()).stream().anyMatch(x -> !x.isBlank())) {
                errors.add(new RowError(line, null, "More values than columns"));
            }
            Row r = new Row(line, v, new HashMap<>());
            for (String req : "STUDENTS".equals(kind) ? STUDENT_REQUIRED : STAFF_REQUIRED) {
                if (v.getOrDefault(req, "").isEmpty()) errors.add(new RowError(line, req, "Required"));
            }
            String email = v.getOrDefault("email", "").toLowerCase(Locale.ROOT);
            if (!email.isEmpty()) {
                if (!EMAIL.matcher(email).matches()) errors.add(new RowError(line, "email", "Not a valid email address"));
                else if (!emails.add(email)) errors.add(new RowError(line, "email", "Appears twice in this file"));
            }
            for (String f : List.of("date_of_birth", "admission_date", "joining_date")) {
                String d = v.getOrDefault(f, "");
                if (d.isEmpty()) continue;
                try {
                    LocalDate parsed = LocalDate.parse(d);
                    if (parsed.isAfter(LocalDate.now(props.zone()).plusYears(1))) errors.add(new RowError(line, f, "Date is too far in the future"));
                    r.ref().put(f, parsed);
                } catch (DateTimeParseException e) {
                    errors.add(new RowError(line, f, "Use the date format YYYY-MM-DD"));
                }
            }
            if ("STUDENTS".equals(kind)) validateStudent(r, email, numbers, rolls, errors);
            else validateStaff(r, email, numbers, errors);
            out.add(r);
        }
        return out;
    }

    private void validateStudent(Row r, String email, Set<String> admissionNos, Set<String> rollNos, List<RowError> errors) {
        Map<String, String> v = r.v();
        if (!email.isEmpty() && count("select count(*) from students where lower(email) = ?", email) > 0) {
            errors.add(new RowError(r.line(), "email", "A student with this email already exists"));
        }
        if (!email.isEmpty() && count("select count(*) from students s join users u on u.id = s.user_id where lower(u.email) = ?", email) > 0) {
            errors.add(new RowError(r.line(), "email", "This account already belongs to a student"));
        }
        String adm = v.getOrDefault("admission_no", "");
        if (!adm.isEmpty() && (!admissionNos.add(adm) || count("select count(*) from students where admission_no = ?", adm) > 0)) {
            errors.add(new RowError(r.line(), "admission_no", "Admission number already used"));
        }
        String roll = v.getOrDefault("roll_no", "");
        if (!roll.isEmpty() && (!rollNos.add(roll) || count("select count(*) from students where roll_no = ?", roll) > 0)) {
            errors.add(new RowError(r.line(), "roll_no", "Roll number already used"));
        }
        UUID program = jdbc.queryForList("select id from programs where upper(code) = upper(?)", UUID.class, v.getOrDefault("program_code", ""))
                .stream().findFirst().orElse(null);
        if (program == null) {
            if (!v.getOrDefault("program_code", "").isEmpty()) errors.add(new RowError(r.line(), "program_code", "Unknown programme code"));
            return;
        }
        r.ref().put("programId", program);
        List<Map<String, Object>> batch = jdbc.queryForList("select id, current_term_no, status from batches where program_id = ? and name = ?",
                program, v.getOrDefault("batch_name", ""));
        if (batch.isEmpty()) {
            if (!v.getOrDefault("batch_name", "").isEmpty()) errors.add(new RowError(r.line(), "batch_name", "No such batch in this programme"));
            return;
        }
        if ("GRADUATED".equals(batch.get(0).get("status"))) errors.add(new RowError(r.line(), "batch_name", "The batch has graduated"));
        r.ref().put("batchId", batch.get(0).get("id"));
        r.ref().put("termNo", batch.get(0).get("current_term_no"));
        String section = v.getOrDefault("section_name", "");
        if (!section.isEmpty()) {
            UUID sec = jdbc.queryForList("select id from sections where batch_id = ? and name = ?", UUID.class, batch.get(0).get("id"), section)
                    .stream().findFirst().orElse(null);
            if (sec == null) errors.add(new RowError(r.line(), "section_name", "No such section in this batch"));
            r.ref().put("sectionId", sec);
        }
        String gEmail = v.getOrDefault("guardian_email", "");
        if (!gEmail.isEmpty() && !EMAIL.matcher(gEmail).matches()) errors.add(new RowError(r.line(), "guardian_email", "Not a valid email address"));
        if (gEmail.equalsIgnoreCase(email) && !email.isEmpty()) errors.add(new RowError(r.line(), "guardian_email", "Must differ from the student's email"));
        if (!gEmail.isEmpty() && v.getOrDefault("guardian_name", "").isEmpty()) errors.add(new RowError(r.line(), "guardian_name", "Required with a guardian email"));
        if (!v.getOrDefault("guardian_name", "").isEmpty() && v.getOrDefault("guardian_phone", "").isEmpty()) {
            errors.add(new RowError(r.line(), "guardian_phone", "Required when a guardian is given"));
        }
        String gender = v.getOrDefault("gender", "");
        if (!gender.isEmpty() && !Set.of("MALE", "FEMALE", "OTHER").contains(gender.toUpperCase(Locale.ROOT))) {
            errors.add(new RowError(r.line(), "gender", "Use MALE, FEMALE or OTHER"));
        }
    }

    private void validateStaff(Row r, String email, Set<String> employeeNos, List<RowError> errors) {
        Map<String, String> v = r.v();
        if (!email.isEmpty() && count("select count(*) from staff where lower(email) = ?", email) > 0) {
            errors.add(new RowError(r.line(), "email", "A staff record with this email already exists"));
        }
        String emp = v.getOrDefault("employee_no", "");
        if (!emp.isEmpty() && (!employeeNos.add(emp) || count("select count(*) from staff where employee_no = ?", emp) > 0)) {
            errors.add(new RowError(r.line(), "employee_no", "Employee number already used"));
        }
        String type = v.getOrDefault("staff_type", "").toUpperCase(Locale.ROOT);
        if (!type.isEmpty() && !Set.of("TEACHING", "NON_TEACHING").contains(type)) errors.add(new RowError(r.line(), "staff_type", "Use TEACHING or NON_TEACHING"));
        UUID dept = jdbc.queryForList("select id from departments where upper(code) = upper(?)", UUID.class, v.getOrDefault("department_code", ""))
                .stream().findFirst().orElse(null);
        if (dept == null && !v.getOrDefault("department_code", "").isEmpty()) errors.add(new RowError(r.line(), "department_code", "Unknown department code"));
        r.ref().put("departmentId", dept);
    }

    // ================================================================== creation

    private String createStudent(Row r, boolean invite) {
        Map<String, String> v = r.v();
        UUID programId = (UUID) r.ref().get("programId");
        UUID batchId = (UUID) r.ref().get("batchId");
        UUID sectionId = (UUID) r.ref().get("sectionId");
        if (sectionId == null) {
            sectionId = jdbc.queryForList("""
                    select sec.id from sections sec where sec.batch_id = ?
                    order by (select count(*) from students s where s.section_id = sec.id and s.status = 'ACTIVE'), sec.name limit 1
                    """, UUID.class, batchId).stream().findFirst().orElse(null);
        }
        LocalDate today = LocalDate.now(props.zone());
        LocalDate admitted = r.ref().get("admission_date") instanceof LocalDate d ? d : today;
        Map<String, Object> pb = jdbc.queryForMap("select p.code, b.start_year from programs p join batches b on b.program_id = p.id where b.id = ?", batchId);
        Student s = new Student();
        s.setAdmissionNo(!v.getOrDefault("admission_no", "").isEmpty() ? v.get("admission_no")
                : sequences.format("ADM-" + admitted.getYear(), 5, sequences.next("admission_no." + admitted.getYear())));
        String shortCode = ((String) pb.get("code")).replaceFirst("^[A-Z]+-", "");
        s.setRollNo(!v.getOrDefault("roll_no", "").isEmpty() ? v.get("roll_no")
                : sequences.format(shortCode + "-" + pb.get("start_year"), 3, sequences.next("roll_no." + batchId)));
        s.setFullName(v.get("full_name"));
        s.setEmail(User.normalizeEmail(v.get("email")));
        s.setPhone(blank(v.get("phone")));
        s.setDateOfBirth((LocalDate) r.ref().get("date_of_birth"));
        s.setGender(blank(v.get("gender")) == null ? null : v.get("gender").toUpperCase(Locale.ROOT));
        s.setProgramId(programId);
        s.setBatchId(batchId);
        s.setSectionId(sectionId);
        s.setCurrentTermNo((Integer) r.ref().get("termNo"));
        s.setAdmissionDate(admitted);
        User u = userAdmin.createInvitedAccount(s.getEmail(), s.getFullName(), s.getPhone(), "STUDENT", null, invite);
        s.setUserId(u.getId());
        s = students.save(s);
        StudentEnrollment e = new StudentEnrollment();
        e.setStudentId(s.getId());
        e.setProgramId(programId);
        e.setBatchId(batchId);
        e.setSectionId(sectionId);
        e.setTermNo(s.getCurrentTermNo());
        e.setFromDate(admitted);
        e.setReason("IMPORT");
        e.setNote("Bulk import");
        e.setCreatedBy(currentUser.id());
        enrollments.save(e);
        String gName = blank(v.get("guardian_name"));
        if (gName != null) {
            String gEmail = blank(v.get("guardian_email"));
            Guardian g = null;
            if (gEmail != null) {
                User gu = userAdmin.createInvitedAccount(gEmail, gName, blank(v.get("guardian_phone")), "GUARDIAN", null, invite);
                g = guardians.findByUserId(gu.getId()).orElse(null);
                if (g == null) {
                    g = new Guardian();
                    g.setUserId(gu.getId());
                }
            }
            if (g == null) g = new Guardian();
            if (g.getFullName() == null) {
                g.setFullName(gName);
                g.setEmail(gEmail);
                g.setPhone(blank(v.get("guardian_phone")));
                g = guardians.save(g);
            }
            GuardianLink link = new GuardianLink();
            link.setGuardianId(g.getId());
            link.setStudentId(s.getId());
            link.setRelation(blank(v.get("guardian_relation")) == null ? "Guardian" : v.get("guardian_relation"));
            link.setPrimary(true);
            guardianLinks.save(link);
        }
        em.flush();
        return s.getRollNo();
    }

    private String createStaff(Row r, boolean invite) {
        Map<String, String> v = r.v();
        var detail = staffService.create(new StaffRequest(v.get("full_name"), v.get("email"), blank(v.get("phone")),
                v.get("staff_type").toUpperCase(Locale.ROOT), v.get("designation"), (UUID) r.ref().get("departmentId"),
                (LocalDate) r.ref().get("joining_date"), (LocalDate) r.ref().get("date_of_birth"), blank(v.get("gender")),
                blank(v.get("specialization")), null, invite, null));
        em.flush();
        UUID staffId = jdbc.queryForObject("select id from staff where lower(email) = ?", UUID.class, User.normalizeEmail(v.get("email")));
        String emp = blank(v.get("employee_no"));
        if (emp != null) jdbc.update("update staff set employee_no = ? where id = ?", emp, staffId);
        return emp != null ? emp : jdbc.queryForObject("select employee_no from staff where id = ?", String.class, staffId);
    }

    // ================================================================== helpers

    private boolean canImport(AuthContext ctx, String kind) {
        return "STUDENTS".equals(kind) ? ctx.hasCollegeWide("students.manage") && ctx.hasCollegeWide("admissions.enroll")
                : ctx.hasCollegeWide("staff.manage");
    }

    private AuthContext requireFor(String kind) {
        AuthContext ctx = currentUser.get();
        if (!canImport(ctx, kind)) throw ApiException.forbidden("You cannot import " + kind.toLowerCase());
        return ctx;
    }

    private JobView view(UUID id) {
        Map<String, Object> j = jdbc.queryForList("""
                select j.*, u.display_name creator from import_jobs j join users u on u.id = j.created_by where j.id = ?
                """, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Import"));
        List<List<String>> rows = ((String) j.get("content")).isEmpty() ? List.of() : Csv.parse((String) j.get("content"));
        List<String> header = rows.isEmpty() ? List.of() : rows.get(0);
        List<List<String>> preview = rows.size() <= 1 ? List.of() : rows.subList(1, Math.min(rows.size(), 51));
        List<RowError> errors = j.get("errors") == null ? List.of()
                : json.readValue((String) j.get("errors"), new TypeReference<List<RowError>>() {
        });
        Map<String, Object> result = j.get("result") == null ? null
                : json.readValue((String) j.get("result"), new TypeReference<Map<String, Object>>() {
        });
        return new JobView(id, (String) j.get("kind"), (String) j.get("file_name"), (String) j.get("status"), (Integer) j.get("total_rows"),
                (Integer) j.get("valid_rows"), (Integer) j.get("error_rows"), header, preview, errors.size() > 500 ? errors.subList(0, 500) : errors,
                result, (Boolean) j.get("send_invitations"), ts(j.get("created_at")), (String) j.get("creator"), ts(j.get("committed_at")));
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private static Instant ts(Object o) {
        if (o == null) return null;
        if (o instanceof java.sql.Timestamp t) return t.toInstant();
        if (o instanceof java.time.OffsetDateTime d) return d.toInstant();
        return (Instant) o;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
