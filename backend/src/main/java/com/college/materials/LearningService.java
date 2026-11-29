package com.college.materials;

import com.college.academics.OfferingAccess;
import com.college.academics.OfferingAccess.OfferingInfo;
import com.college.materials.LearningDtos.*;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.students.RosterService;
import com.college.students.StudentDtos.RosterEntry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Learning materials, assignments and submissions per class allocation. The class teacher (or department staff with
 * materials.manage) authors; enrolled students see published items only and submit their own work.
 */
@Service
@Transactional
public class LearningService {

    private final LearningMaterialRepository materials;
    private final AssignmentRepository assignments;
    private final SubmissionRepository submissions;
    private final OfferingAccess offerings;
    private final RosterService rosters;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final Lookups lookups;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public LearningService(LearningMaterialRepository materials, AssignmentRepository assignments, SubmissionRepository submissions,
                           OfferingAccess offerings, RosterService rosters, CurrentUser currentUser, AuditService audit,
                           NotificationService notifications, Lookups lookups, JdbcTemplate jdbc, AppProperties props) {
        this.materials = materials;
        this.assignments = assignments;
        this.submissions = submissions;
        this.offerings = offerings;
        this.rosters = rosters;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ================================================================== courses

    /** Classes the user teaches, or (for students) the classes they are enrolled in, in the current term. */
    @Transactional(readOnly = true)
    public List<CourseCard> courses() {
        AuthContext ctx = currentUser.get();
        Optional<UUID> staff = offerings.staffIdOf(ctx.userId());
        Optional<UUID> student = offerings.studentIdOf(ctx.userId());
        String base = """
                select o.id, sub.code, sub.name, p.code || ' ' || b.name || ' · ' || sec.name, st.full_name,
                  (select count(*) from learning_materials m where m.offering_id = o.id and (? or (m.published and (m.visible_from is null or m.visible_from <= now())))),
                  (select count(*) from assignments a where a.offering_id = o.id and a.status = 'PUBLISHED' and coalesce(a.late_until, a.due_at) > now())
                from course_offerings o join subjects sub on sub.id = o.subject_id join sections sec on sec.id = o.section_id
                join batches b on b.id = sec.batch_id join programs p on p.id = b.program_id join staff st on st.id = o.staff_id
                join terms t on t.id = o.term_id
                where t.status = 'ACTIVE' and o.status = 'ACTIVE' and %s order by sub.code
                """;
        if (staff.isPresent()) {
            return jdbc.query(base.formatted("o.staff_id = ?"), (rs, i) -> card(rs, "TEACHER"), true, staff.get());
        }
        if (student.isPresent()) {
            return jdbc.query(base.formatted("""
                    ((not o.elective and o.section_id = (select section_id from students where id = ?))
                     or o.id in (select offering_id from subject_registrations where student_id = ? and status = 'APPROVED'))
                    """), (rs, i) -> card(rs, "STUDENT"), false, student.get(), student.get());
        }
        return List.of();
    }

    @Transactional(readOnly = true)
    public CourseDetail course(UUID offeringId) {
        AuthContext ctx = currentUser.get();
        OfferingInfo o = offering(offeringId);
        boolean manage = canManage(ctx, o);
        UUID studentId = manage ? null : requireStudent(ctx, o);
        Instant now = Instant.now();
        List<MaterialView> ms = materials.findByOfferingIdOrderByUnitNoAscCreatedAtDesc(offeringId).stream()
                .filter(m -> manage || m.visibleToStudents(now)).map(LearningService::view).toList();
        List<AssignmentView> as = assignments.findByOfferingIdOrderByDueAtDesc(offeringId).stream()
                .filter(a -> manage || !"DRAFT".equals(a.getStatus())).map(a -> view(a, studentId)).toList();
        Double pct = jdbc.queryForObject("""
                select case when count(*) filter (where status <> 'SKIPPED') = 0 then 0
                       else round(100.0 * count(*) filter (where status = 'DONE') / count(*) filter (where status <> 'SKIPPED'), 1) end
                from lesson_plans where offering_id = ?
                """, Double.class, offeringId);
        String teacher = jdbc.queryForObject("select full_name from staff where id = ?", String.class, o.staffId());
        return new CourseDetail(offeringId, lookups.offerings(List.of(offeringId)).get(offeringId), teacher, manage, ms, as,
                pct == null ? 0 : pct);
    }

    // ================================================================== materials

    public MaterialView saveMaterial(UUID id, MaterialInput in) {
        AuthContext ctx = currentUser.get();
        OfferingInfo o = offering(in.offeringId());
        if (!canManage(ctx, o)) throw ApiException.forbidden("Only the class teacher can publish materials");
        LearningMaterial m = id == null ? new LearningMaterial() : materials.findById(id).orElseThrow(() -> ApiException.notFound("Material"));
        if (id != null && !m.getOfferingId().equals(in.offeringId())) throw ApiException.badRequest("offering_mismatch", "Material belongs to another class");
        if (("LINK".equals(in.kind()) || "VIDEO".equals(in.kind())) && (in.url() == null || in.url().isBlank())) {
            throw ApiException.badRequest("url_required", "Links and videos need a URL");
        }
        boolean wasPublished = m.isPublished();
        m.setOfferingId(in.offeringId());
        m.setTitle(in.title().trim());
        m.setDescription(blank(in.description()));
        m.setKind(in.kind());
        m.setUrl(blank(in.url()));
        m.setUnitNo(in.unitNo());
        m.setPublished(Boolean.TRUE.equals(in.published()));
        m.setVisibleFrom(in.visibleFrom());
        if (id == null) m.setCreatedBy(ctx.userId());
        m = materials.save(m);
        audit.record(id == null ? "material.create" : "material.update", "LearningMaterial", m.getId(), m.getTitle());
        if (m.isPublished() && !wasPublished) notifyStudents(o, "New material: " + m.getTitle(), "/courses/" + o.id());
        return view(m);
    }

    public void deleteMaterial(UUID id) {
        AuthContext ctx = currentUser.get();
        LearningMaterial m = materials.findById(id).orElseThrow(() -> ApiException.notFound("Material"));
        if (!canManage(ctx, offering(m.getOfferingId()))) throw ApiException.forbidden("Only the class teacher can remove materials");
        materials.delete(m);
        audit.record("material.delete", "LearningMaterial", id, m.getTitle());
    }

    // ================================================================== assignments

    public AssignmentView saveAssignment(UUID id, AssignmentInput in) {
        AuthContext ctx = currentUser.get();
        OfferingInfo o = offering(in.offeringId());
        if (!canManage(ctx, o)) throw ApiException.forbidden("Only the class teacher can set assignments");
        if (in.lateUntil() != null && in.lateUntil().isBefore(in.dueAt())) throw ApiException.badRequest("invalid_dates", "The late window must end after the due time");
        Assignment a = id == null ? new Assignment() : assignments.findById(id).orElseThrow(() -> ApiException.notFound("Assignment"));
        if (id != null && "CLOSED".equals(a.getStatus())) throw ApiException.rule("closed", "A closed assignment cannot be changed");
        if (id != null && a.getMaxMarks().compareTo(in.maxMarks()) != 0 && !submissions.findByAssignmentIdOrderBySubmittedAtAsc(id).isEmpty()) {
            throw ApiException.rule("has_submissions", "Maximum marks cannot change after students have submitted");
        }
        a.setOfferingId(in.offeringId());
        a.setTitle(in.title().trim());
        a.setInstructions(blank(in.instructions()));
        a.setDueAt(in.dueAt());
        a.setLateUntil(in.lateUntil());
        a.setMaxMarks(in.maxMarks());
        if (id == null) a.setCreatedBy(ctx.userId());
        a = assignments.save(a);
        audit.record(id == null ? "assignment.create" : "assignment.update", "Assignment", a.getId(), a.getTitle());
        return view(a, null);
    }

    public AssignmentView setAssignmentStatus(UUID id, String status) {
        AuthContext ctx = currentUser.get();
        Assignment a = assignments.findById(id).orElseThrow(() -> ApiException.notFound("Assignment"));
        OfferingInfo o = offering(a.getOfferingId());
        if (!canManage(ctx, o)) throw ApiException.forbidden("Only the class teacher can change this assignment");
        if ("PUBLISHED".equals(status) && !"DRAFT".equals(a.getStatus())) throw ApiException.rule("invalid_state", "Only drafts can be published");
        if ("CLOSED".equals(status) && !"PUBLISHED".equals(a.getStatus())) throw ApiException.rule("invalid_state", "Only published assignments can be closed");
        a.setStatus(status);
        a = assignments.save(a);
        audit.record("assignment." + status.toLowerCase(), "Assignment", id, a.getTitle());
        if ("PUBLISHED".equals(status)) notifyStudents(o, "Assignment: " + a.getTitle(), "/assignments/" + id);
        return view(a, null);
    }

    @Transactional(readOnly = true)
    public AssignmentDetail assignment(UUID id) {
        AuthContext ctx = currentUser.get();
        Assignment a = assignments.findById(id).orElseThrow(() -> ApiException.notFound("Assignment"));
        OfferingInfo o = offering(a.getOfferingId());
        boolean manage = canManage(ctx, o);
        if (manage) {
            Map<UUID, Submission> byStudent = new HashMap<>();
            submissions.findByAssignmentIdOrderBySubmittedAtAsc(id).forEach(s -> byStudent.put(s.getStudentId(), s));
            List<RosterEntry> roster = rosters.offeringRoster(o.id(), LocalDate.now(props.zone()));
            List<RosterSubmission> rows = roster.stream().map(r -> new RosterSubmission(r.studentId(), r.rollNo(), r.fullName(),
                    byStudent.containsKey(r.studentId()) ? view(byStudent.get(r.studentId()), r.rollNo(), r.fullName()) : null)).toList();
            return new AssignmentDetail(view(a, null), true, false, a.acceptsUntil(), null, rows);
        }
        if ("DRAFT".equals(a.getStatus())) throw ApiException.notFound("Assignment");
        UUID studentId = requireStudent(ctx, o);
        SubmissionView mine = submissions.findByAssignmentIdAndStudentId(id, studentId).map(s -> view(s, null, null)).orElse(null);
        Instant until = a.acceptsUntil();
        boolean canSubmit = until != null && Instant.now().isBefore(until) && (mine == null || "SUBMITTED".equals(mine.status()) || "RETURNED".equals(mine.status()));
        return new AssignmentDetail(view(a, studentId), false, canSubmit, until, mine, List.of());
    }

    public SubmissionView submit(UUID assignmentId, SubmissionInput in) {
        AuthContext ctx = currentUser.get();
        Assignment a = assignments.findById(assignmentId).orElseThrow(() -> ApiException.notFound("Assignment"));
        OfferingInfo o = offering(a.getOfferingId());
        UUID studentId = requireStudent(ctx, o);
        Instant now = Instant.now();
        Instant until = a.acceptsUntil();
        if (until == null || !now.isBefore(until)) throw ApiException.rule("closed", "Submissions for this assignment are closed");
        Submission s = submissions.findByAssignmentIdAndStudentId(assignmentId, studentId).orElse(null);
        if (s != null && "GRADED".equals(s.getStatus())) throw ApiException.rule("graded", "This submission has been graded");
        // A submission may start empty: files are attached to it afterwards (they need the submission to exist).
        if (s == null) {
            s = new Submission();
            s.setAssignmentId(assignmentId);
            s.setStudentId(studentId);
        }
        s.setTextAnswer(blank(in.textAnswer()));
        s.setSubmittedAt(now);
        s.setLate(now.isAfter(a.getDueAt()));
        s.setStatus("SUBMITTED");
        try {
            s = submissions.saveAndFlush(s);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw ApiException.conflict("duplicate_submission", "You already submitted; reload to edit your submission");
        }
        audit.record("submission.submit", "AssignmentSubmission", s.getId(), a.getTitle() + (s.isLate() ? " (late)" : ""));
        return view(s, null, null);
    }

    public SubmissionView grade(UUID submissionId, GradeInput in) {
        AuthContext ctx = currentUser.get();
        Submission s = submissions.findForUpdate(submissionId).orElseThrow(() -> ApiException.notFound("Submission"));
        Assignment a = assignments.findById(s.getAssignmentId()).orElseThrow();
        if (!canManage(ctx, offering(a.getOfferingId()))) throw ApiException.forbidden("Only the class teacher can grade");
        if (in.marks().compareTo(a.getMaxMarks()) > 0) throw ApiException.badRequest("marks_too_high", "Marks cannot exceed " + a.getMaxMarks());
        if ("RETURNED".equals(in.status()) && (in.feedback() == null || in.feedback().isBlank())) {
            throw ApiException.badRequest("feedback_required", "Tell the student what to improve when returning work");
        }
        s.setMarks(in.marks());
        s.setFeedback(blank(in.feedback()));
        s.setStatus(in.status());
        s.setGradedBy(ctx.userId());
        s.setGradedAt(Instant.now());
        s = submissions.save(s);
        audit.record("submission.grade", "AssignmentSubmission", s.getId(), in.marks() + "/" + a.getMaxMarks());
        Optional<UUID> user = jdbc.queryForList("select user_id from students where id = ?", UUID.class, s.getStudentId()).stream().filter(java.util.Objects::nonNull).findFirst();
        user.ifPresent(u -> notifications.notify(u, "learning", ("RETURNED".equals(in.status()) ? "Work returned: " : "Graded: ") + a.getTitle(),
                in.marks() + " / " + a.getMaxMarks(), "/assignments/" + a.getId()));
        return view(s, null, null);
    }

    // ================================================================== access (also used by file policies)

    /**
     * The class teacher, or the department's academic head (timetable.manage in the class's department). Every
     * faculty member holds materials.manage, so that permission alone must not open other teachers' classes.
     */
    boolean canManage(AuthContext ctx, OfferingInfo o) {
        return (ctx.has("materials.manage") && offerings.teaches(ctx, o)) || ctx.hasInDepartment("timetable.manage", o.departmentId());
    }

    boolean canManageOffering(AuthContext ctx, UUID offeringId) {
        return offerings.find(offeringId).map(o -> canManage(ctx, o)).orElse(false);
    }

    /** Student id of the caller if enrolled in the class; otherwise 404 so the class is not revealed. */
    UUID requireStudent(AuthContext ctx, OfferingInfo o) {
        UUID studentId = offerings.studentIdOf(ctx.userId()).orElseThrow(() -> ApiException.notFound("Class"));
        if (!offerings.enrolled(studentId, o, LocalDate.now(props.zone()))) throw ApiException.notFound("Class");
        return studentId;
    }

    boolean isEnrolledStudent(AuthContext ctx, UUID offeringId) {
        return offerings.find(offeringId).flatMap(o -> offerings.studentIdOf(ctx.userId())
                .map(s -> offerings.enrolled(s, o, LocalDate.now(props.zone())))).orElse(false);
    }

    Optional<UUID> studentIdOfUser(UUID userId) {
        return offerings.studentIdOf(userId);
    }

    Optional<LearningMaterial> material(UUID id) {
        return materials.findById(id);
    }

    Optional<Assignment> assignmentEntity(UUID id) {
        return assignments.findById(id);
    }

    Optional<Submission> submissionEntity(UUID id) {
        return submissions.findById(id);
    }

    // ================================================================== helpers

    private OfferingInfo offering(UUID id) {
        return offerings.find(id).orElseThrow(() -> ApiException.notFound("Class"));
    }

    private void notifyStudents(OfferingInfo o, String title, String link) {
        List<UUID> users = rosters.offeringRoster(o.id(), LocalDate.now(props.zone())).stream()
                .flatMap(r -> jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, r.studentId()).stream())
                .toList();
        notifications.notifyAll(users, "learning", title, lookups.offerings(List.of(o.id())).get(o.id()), link);
    }

    private CourseCard card(java.sql.ResultSet rs, String role) throws java.sql.SQLException {
        return new CourseCard((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getInt(6), rs.getInt(7), role);
    }

    private AssignmentView view(Assignment a, UUID studentId) {
        Map<String, Object> counts = jdbc.queryForMap("""
                select count(*) total, count(*) filter (where status = 'GRADED') graded from assignment_submissions where assignment_id = ?
                """, a.getId());
        Submission mine = studentId == null ? null : submissions.findByAssignmentIdAndStudentId(a.getId(), studentId).orElse(null);
        return new AssignmentView(a.getId(), a.getOfferingId(), a.getTitle(), a.getInstructions(), a.getDueAt(), a.getLateUntil(),
                a.getMaxMarks(), a.getStatus(), ((Number) counts.get("total")).intValue(), ((Number) counts.get("graded")).intValue(),
                mine == null ? null : mine.getStatus(), mine == null || "SUBMITTED".equals(mine.getStatus()) ? null : mine.getMarks(), a.getVersion());
    }

    private SubmissionView view(Submission s, String rollNo, String name) {
        if (rollNo == null) {
            Map<String, Object> st = jdbc.queryForMap("select roll_no, full_name from students where id = ?", s.getStudentId());
            rollNo = (String) st.get("roll_no");
            name = (String) st.get("full_name");
        }
        return new SubmissionView(s.getId(), s.getAssignmentId(), s.getStudentId(), rollNo, name, s.getTextAnswer(), s.getSubmittedAt(),
                s.isLate(), s.getStatus(), s.getMarks(), s.getFeedback(), s.getGradedAt(), s.getVersion());
    }

    private static MaterialView view(LearningMaterial m) {
        return new MaterialView(m.getId(), m.getOfferingId(), m.getTitle(), m.getDescription(), m.getKind(), m.getUrl(), m.getUnitNo(),
                m.isPublished(), m.getVisibleFrom(), m.getCreatedAt(), m.getVersion());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
