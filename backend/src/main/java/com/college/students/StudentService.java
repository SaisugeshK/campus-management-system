package com.college.students;

import com.college.identity.domain.User;
import com.college.identity.service.UserAdminService;
import com.college.organization.Batch;
import com.college.organization.OrganizationService;
import com.college.organization.Program;
import com.college.organization.Section;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.web.PageResponse;
import com.college.shared.web.Paging;
import com.college.students.StudentDtos.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class StudentService {

    private final StudentRepository students;
    private final StudentEnrollmentRepository enrollments;
    private final GuardianRepository guardians;
    private final GuardianLinkRepository links;
    private final StudentAccess access;
    private final OrganizationService org;
    private final UserAdminService userAdmin;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final Lookups lookups;
    private final NamedParameterJdbcTemplate jdbc;
    private final AppProperties props;

    public StudentService(StudentRepository students, StudentEnrollmentRepository enrollments, GuardianRepository guardians,
                          GuardianLinkRepository links, StudentAccess access, OrganizationService org,
                          UserAdminService userAdmin, CurrentUser currentUser, AuditService audit, Lookups lookups,
                          NamedParameterJdbcTemplate jdbc, AppProperties props) {
        this.students = students;
        this.enrollments = enrollments;
        this.guardians = guardians;
        this.links = links;
        this.access = access;
        this.org = org;
        this.userAdmin = userAdmin;
        this.currentUser = currentUser;
        this.audit = audit;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public Student get(UUID id) {
        return students.findById(id).orElseThrow(() -> ApiException.notFound("Student"));
    }

    /** Loads a student the current user may see (404 otherwise, to avoid revealing existence). */
    @Transactional(readOnly = true)
    public Student visible(UUID id) {
        Student s = get(id);
        if (access.level(currentUser.get(), s) == StudentAccess.Level.NONE) throw ApiException.notFound("Student");
        return s;
    }

    @Transactional(readOnly = true)
    public Student mine() {
        return students.findByUserId(currentUser.id()).orElseThrow(() -> ApiException.rule("not_student", "This action requires a student record"));
    }

    private boolean canManage(AuthContext ctx) {
        return ctx.hasCollegeWide("students.manage");
    }

    // ------------------------------------------------------------------ search

    @Transactional(readOnly = true)
    public PageResponse<StudentSummary> search(String q, UUID programId, UUID batchId, UUID sectionId, String status,
                                               Integer page, Integer size) {
        AuthContext ctx = currentUser.require("students.view");
        var pageable = Paging.of(page, size, null, Set.of(), null);
        String scope;
        MapSqlParameterSource p = new MapSqlParameterSource();
        if (ctx.hasCollegeWide("students.view")) {
            scope = "true";
        } else {
            Set<UUID> hodDepts = new java.util.HashSet<>();
            ctx.grants().stream().filter(g -> "HOD".equals(g.roleCode()) && g.departmentId() != null).forEach(g -> hodDepts.add(g.departmentId()));
            p.addValue("hodDepts", hodDepts.isEmpty() ? Set.of(new UUID(0, 0)) : hodDepts);
            p.addValue("me", ctx.userId());
            scope = """
                    (pr.department_id in (:hodDepts)
                     or s.section_id in (select o.section_id from course_offerings o join staff st on st.id = o.staff_id
                                         join terms t on t.id = o.term_id where st.user_id = :me and t.status in ('ACTIVE','PLANNED')))
                    """;
        }
        p.addValue("q", Paging.like(q)).addValue("program", programId).addValue("batch", batchId).addValue("section", sectionId)
                .addValue("status", status == null || status.isBlank() ? null : status)
                .addValue("limit", pageable.getPageSize()).addValue("offset", pageable.getOffset());
        String where = """
                from students s join programs pr on pr.id = s.program_id join batches b on b.id = s.batch_id
                left join sections sec on sec.id = s.section_id
                where (cast(:q as varchar) is null or lower(s.full_name) like :q escape '!' or lower(s.roll_no) like :q escape '!'
                       or lower(s.admission_no) like :q escape '!' or lower(s.email) like :q escape '!')
                  and (cast(:program as uuid) is null or s.program_id = :program)
                  and (cast(:batch as uuid) is null or s.batch_id = :batch)
                  and (cast(:section as uuid) is null or s.section_id = :section)
                  and (cast(:status as varchar) is null or s.status = :status)
                  and """ + " " + scope;
        Long total = jdbc.queryForObject("select count(*) " + where, p, Long.class);
        List<StudentSummary> items = jdbc.query("select s.*, pr.code as program_code, b.name as batch_name, sec.name as section_name "
                + where + " order by s.roll_no limit :limit offset :offset", p, (rs, i) -> new StudentSummary(
                (UUID) rs.getObject("id"), (UUID) rs.getObject("user_id"), rs.getString("admission_no"), rs.getString("roll_no"),
                rs.getString("full_name"), rs.getString("email"), (UUID) rs.getObject("program_id"), rs.getString("program_code"),
                (UUID) rs.getObject("batch_id"), rs.getString("batch_name"), (UUID) rs.getObject("section_id"),
                rs.getString("section_name"), rs.getInt("current_term_no"), rs.getString("status")));
        long t = total == null ? 0 : total;
        return new PageResponse<>(items, pageable.getPageNumber(), pageable.getPageSize(), t, (int) Math.ceil((double) t / pageable.getPageSize()));
    }

    // ------------------------------------------------------------------ detail

    @Transactional(readOnly = true)
    public StudentDetail detail(UUID id) {
        AuthContext ctx = currentUser.get();
        Student s = get(id);
        StudentAccess.Level level = access.level(ctx, s);
        if (level == StudentAccess.Level.NONE) throw ApiException.notFound("Student");
        return detailOf(ctx, s, level);
    }

    private StudentDetail detailOf(AuthContext ctx, Student s, StudentAccess.Level level) {
        boolean sensitive = level == StudentAccess.Level.SELF || level == StudentAccess.Level.COLLEGE
                || level == StudentAccess.Level.DEPARTMENT || level == StudentAccess.Level.GUARDIAN;
        List<GuardianView> gv = sensitive ? guardianViews(s.getId(), level == StudentAccess.Level.GUARDIAN ? ctx.userId() : null) : List.of();
        List<StudentEnrollment> hist = enrollments.findByStudentIdOrderByFromDateDesc(s.getId());
        Map<UUID, String> batchNames = lookups.batches(hist.stream().map(StudentEnrollment::getBatchId).toList());
        Map<UUID, String> sectionNames = lookups.sections(hist.stream().map(StudentEnrollment::getSectionId).toList());
        return new StudentDetail(summary(s), sensitive ? s.getPhone() : null, sensitive ? s.getDateOfBirth() : null, s.getGender(),
                sensitive ? s.getAddress() : null, sensitive ? s.getCategory() : null, s.getBloodGroup(), s.getAdmissionDate(),
                s.getGraduatedOn(), access.departmentOf(s), gv,
                hist.stream().map(e -> new EnrollmentView(e.getId(), batchNames.get(e.getBatchId()), sectionNames.get(e.getSectionId()),
                        e.getTermNo(), e.getFromDate(), e.getToDate(), e.getReason(), e.getNote())).toList(),
                level.name(), canManage(ctx), s.getVersion());
    }

    /** Guardians of a student; when {@code onlyUser} is set (a guardian viewing), only their own link is shown. */
    private List<GuardianView> guardianViews(UUID studentId, UUID onlyUser) {
        List<GuardianView> out = new ArrayList<>();
        for (GuardianLink l : links.findByStudentIdAndActiveTrue(studentId)) {
            Guardian g = guardians.findById(l.getGuardianId()).orElseThrow();
            if (onlyUser != null && !onlyUser.equals(g.getUserId())) continue;
            out.add(new GuardianView(l.getId(), g.getId(), g.getUserId(), g.getFullName(), l.getRelation(), g.getEmail(), g.getPhone(),
                    g.getOccupation(), l.isPrimary(), l.isCanViewAttendance(), l.isCanViewResults(), l.isCanViewFees(), g.getUserId() != null));
        }
        return out;
    }

    public StudentSummary summary(Student s) {
        Map<UUID, String> programs = lookups.programs(List.of(s.getProgramId()));
        String batchName = jdbc.queryForObject("select name from batches where id = :id", new MapSqlParameterSource("id", s.getBatchId()), String.class);
        String sectionName = s.getSectionId() == null ? null
                : jdbc.queryForObject("select name from sections where id = :id", new MapSqlParameterSource("id", s.getSectionId()), String.class);
        return new StudentSummary(s.getId(), s.getUserId(), s.getAdmissionNo(), s.getRollNo(), s.getFullName(), s.getEmail(),
                s.getProgramId(), programs.get(s.getProgramId()), s.getBatchId(), batchName, s.getSectionId(), sectionName,
                s.getCurrentTermNo(), s.getStatus());
    }

    // ------------------------------------------------------------------ commands

    public StudentDetail update(UUID id, StudentUpdate req) {
        AuthContext ctx = currentUser.require("students.manage");
        Student s = get(id);
        if (!req.version().equals(s.getVersion())) throw ApiException.conflict("concurrent_modification", "Record changed; reload");
        s.setFullName(req.fullName().trim());
        s.setEmail(User.normalizeEmail(req.email()));
        s.setPhone(req.phone());
        s.setDateOfBirth(req.dateOfBirth());
        s.setGender(req.gender());
        s.setAddress(req.address());
        s.setCategory(req.category());
        s.setBloodGroup(req.bloodGroup());
        students.save(s);
        audit.record("student.update", "Student", id, s.getRollNo());
        return detailOf(ctx, s, access.level(ctx, s));
    }

    public StudentDetail changeSection(UUID id, SectionChange req) {
        AuthContext ctx = currentUser.require("students.manage");
        Student s = get(id);
        Section target = org.section(req.sectionId());
        if (!target.getBatchId().equals(s.getBatchId())) throw ApiException.rule("different_batch", "Section belongs to another batch");
        if (target.getId().equals(s.getSectionId())) throw ApiException.rule("same_section", "Student is already in this section");
        lockSection(target.getId());
        if (students.countBySectionIdAndStatus(target.getId(), "ACTIVE") >= target.getCapacity()) {
            throw ApiException.rule("section_full", "Section " + target.getName() + " is at capacity");
        }
        closeOpenEnrollment(s, req.effectiveFrom().minusDays(1));
        openEnrollment(s, target.getId(), s.getCurrentTermNo(), req.effectiveFrom(), "SECTION_CHANGE", req.note());
        s.setSectionId(target.getId());
        students.save(s);
        audit.record("student.section_change", "Student", id, "Moved to section " + target.getName());
        return detailOf(ctx, s, access.level(ctx, s));
    }

    public StudentDetail changeStatus(UUID id, StatusChange req) {
        AuthContext ctx = currentUser.require("students.manage");
        Student s = get(id);
        if (s.getStatus().equals(req.status())) throw ApiException.rule("same_status", "Student already has this status");
        if ("GRADUATED".equals(s.getStatus())) throw ApiException.rule("graduated", "Graduated records cannot change status");
        String old = s.getStatus();
        if (!"ACTIVE".equals(req.status()) && !"SUSPENDED".equals(req.status())) {
            closeOpenEnrollment(s, req.effectiveFrom().minusDays(1));
            openEnrollment(s, s.getSectionId(), s.getCurrentTermNo(), req.effectiveFrom(),
                    "WITHDRAWN".equals(req.status()) ? "WITHDRAWAL" : "TRANSFER", req.reason());
        } else if ("ACTIVE".equals(req.status()) && ("WITHDRAWN".equals(old) || "TRANSFERRED".equals(old))) {
            closeOpenEnrollment(s, req.effectiveFrom().minusDays(1));
            openEnrollment(s, s.getSectionId(), s.getCurrentTermNo(), req.effectiveFrom(), "ADMISSION", "Readmitted: " + req.reason());
        }
        s.setStatus(req.status());
        students.save(s);
        audit.record("student.status", "Student", id, old + " → " + req.status() + ": " + req.reason());
        return detailOf(ctx, s, access.level(ctx, s));
    }

    // ------------------------------------------------------------------ guardians

    public StudentDetail addGuardian(UUID studentId, GuardianRequest req) {
        AuthContext ctx = currentUser.require("students.manage");
        Student s = get(studentId);
        Guardian g = new Guardian();
        g.setFullName(req.fullName().trim());
        g.setEmail(req.email() == null ? null : User.normalizeEmail(req.email()));
        g.setPhone(req.phone());
        g.setOccupation(req.occupation());
        if (Boolean.TRUE.equals(req.createAccount())) {
            if (g.getEmail() == null) throw ApiException.badRequest("email_required", "An email is required to create a guardian account");
            User u = userAdmin.createInvitedAccount(g.getEmail(), g.getFullName(), g.getPhone(), "GUARDIAN", null, true);
            guardians.findByUserId(u.getId()).ifPresent(existing -> {
                throw ApiException.conflict("guardian_exists", "This email already belongs to a guardian; link the existing guardian instead");
            });
            g.setUserId(u.getId());
        }
        g = guardians.save(g);
        link(s, g, req.relation(), req.primary(), req.canViewAttendance(), req.canViewResults(), req.canViewFees());
        audit.record("student.guardian_add", "Student", studentId, g.getFullName() + " (" + req.relation() + ")");
        return detailOf(ctx, s, access.level(ctx, s));
    }

    public StudentDetail updateGuardianLink(UUID studentId, UUID linkId, GuardianLinkUpdate req) {
        AuthContext ctx = currentUser.require("students.manage");
        Student s = get(studentId);
        GuardianLink l = links.findById(linkId).filter(x -> x.getStudentId().equals(studentId))
                .orElseThrow(() -> ApiException.notFound("Guardian link"));
        if (req.primary() != null) l.setPrimary(req.primary());
        if (req.canViewAttendance() != null) l.setCanViewAttendance(req.canViewAttendance());
        if (req.canViewResults() != null) l.setCanViewResults(req.canViewResults());
        if (req.canViewFees() != null) l.setCanViewFees(req.canViewFees());
        if (req.active() != null) l.setActive(req.active());
        links.save(l);
        audit.record("student.guardian_link", "Student", studentId, "Guardian access updated",
                Map.of("attendance", l.isCanViewAttendance(), "results", l.isCanViewResults(), "fees", l.isCanViewFees(), "active", l.isActive()));
        return detailOf(ctx, s, access.level(ctx, s));
    }

    GuardianLink link(Student s, Guardian g, String relation, Boolean primary, Boolean att, Boolean res, Boolean fees) {
        GuardianLink l = new GuardianLink();
        l.setGuardianId(g.getId());
        l.setStudentId(s.getId());
        l.setRelation(relation);
        l.setPrimary(Boolean.TRUE.equals(primary));
        l.setCanViewAttendance(att == null || att);
        l.setCanViewResults(res == null || res);
        l.setCanViewFees(fees == null || fees);
        try {
            return links.saveAndFlush(l);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("already_linked", "This guardian is already linked to the student");
        }
    }

    /** Students linked to the current guardian user. */
    @Transactional(readOnly = true)
    public List<StudentSummary> myChildren() {
        Guardian g = guardians.findByUserId(currentUser.id()).orElse(null);
        if (g == null) return List.of();
        return links.findByGuardianIdAndActiveTrue(g.getId()).stream().map(l -> summary(get(l.getStudentId()))).toList();
    }

    // ------------------------------------------------------------------ promotion and graduation

    @Transactional(readOnly = true)
    public PromotionPreview previewPromotion(UUID batchId) {
        currentUser.require("students.promote");
        Batch b = org.batch(batchId);
        Program p = org.program(b.getProgramId());
        List<Student> list = students.findByBatchIdAndStatus(batchId, "ACTIVE");
        List<String> skipped = new ArrayList<>();
        int eligible = 0;
        for (Student s : list) {
            if (s.getCurrentTermNo() != b.getCurrentTermNo()) skipped.add(s.getRollNo() + ": in term " + s.getCurrentTermNo());
            else eligible++;
        }
        boolean graduation = b.getCurrentTermNo() >= p.getDurationTerms();
        return new PromotionPreview(batchId, p.getCode() + " " + b.getName(), b.getCurrentTermNo(),
                graduation ? b.getCurrentTermNo() : b.getCurrentTermNo() + 1, graduation, eligible, skipped.size(), skipped, Instant.now());
    }

    /**
     * Promotes (or graduates) a batch. Idempotent: the caller states the term being promoted from, and a second call
     * after success is refused instead of promoting twice. History rows are added, never overwritten.
     */
    public PromotionPreview promote(PromotionRequest req) {
        AuthContext ctx = currentUser.require("students.promote");
        // Row lock serializes concurrent promotion attempts for the same batch.
        jdbc.query("select id from batches where id = :id for update", new MapSqlParameterSource("id", req.batchId()), rs -> null);
        Batch b = org.batch(req.batchId());
        if (b.getCurrentTermNo() != req.fromTermNo()) {
            throw ApiException.conflict("already_promoted", "Batch is in term " + b.getCurrentTermNo() + ", not " + req.fromTermNo());
        }
        Program p = org.program(b.getProgramId());
        boolean graduation = b.getCurrentTermNo() >= p.getDurationTerms();
        LocalDate effective = req.effectiveFrom() == null ? LocalDate.now(props.zone()) : req.effectiveFrom();
        int moved = 0;
        List<String> skipped = new ArrayList<>();
        for (Student s : students.findByBatchIdAndStatus(b.getId(), "ACTIVE")) {
            if (s.getCurrentTermNo() != req.fromTermNo()) {
                skipped.add(s.getRollNo() + ": in term " + s.getCurrentTermNo());
                continue;
            }
            closeOpenEnrollment(s, effective.minusDays(1));
            if (graduation) {
                openEnrollment(s, s.getSectionId(), s.getCurrentTermNo(), effective, "GRADUATION", null);
                s.setStatus("GRADUATED");
                s.setGraduatedOn(effective);
            } else {
                s.setCurrentTermNo(s.getCurrentTermNo() + 1);
                openEnrollment(s, s.getSectionId(), s.getCurrentTermNo(), effective, "PROMOTION", null);
            }
            students.save(s);
            moved++;
        }
        if (graduation) {
            jdbc.update("update batches set status = 'GRADUATED', updated_at = now(), version = version + 1 where id = :id",
                    new MapSqlParameterSource("id", b.getId()));
        } else {
            jdbc.update("update batches set current_term_no = current_term_no + 1, updated_at = now(), version = version + 1 where id = :id",
                    new MapSqlParameterSource("id", b.getId()));
        }
        audit.record(graduation ? "batch.graduate" : "batch.promote", "Batch", b.getId(),
                (graduation ? "Graduated " : "Promoted ") + moved + " students from term " + req.fromTermNo(), Map.of("skipped", skipped.size()));
        return new PromotionPreview(b.getId(), p.getCode() + " " + b.getName(), req.fromTermNo(),
                graduation ? req.fromTermNo() : req.fromTermNo() + 1, graduation, moved, skipped.size(), skipped, Instant.now());
    }

    // ------------------------------------------------------------------ enrollment helpers

    void closeOpenEnrollment(Student s, LocalDate toDate) {
        for (StudentEnrollment e : enrollments.findByStudentIdOrderByFromDateDesc(s.getId())) {
            if (e.getToDate() == null) {
                e.setToDate(toDate.isBefore(e.getFromDate()) ? e.getFromDate() : toDate);
                enrollments.save(e);
            }
        }
    }

    StudentEnrollment openEnrollment(Student s, UUID sectionId, int termNo, LocalDate from, String reason, String note) {
        StudentEnrollment e = new StudentEnrollment();
        e.setStudentId(s.getId());
        e.setProgramId(s.getProgramId());
        e.setBatchId(s.getBatchId());
        e.setSectionId(sectionId);
        e.setTermNo(termNo);
        e.setFromDate(from);
        e.setReason(reason);
        e.setNote(note);
        e.setCreatedBy(currentUser.findId().orElse(null));
        return enrollments.save(e);
    }

    void lockSection(UUID sectionId) {
        jdbc.query("select id from sections where id = :id for update", new MapSqlParameterSource("id", sectionId), rs -> null);
    }
}
