package com.college.exams;

import com.college.approvals.ApprovalService;
import com.college.approvals.domain.ApprovalRequest;
import com.college.exams.ExamDtos.*;
import com.college.finance.Ledger;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.policy.PolicyService;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.students.Student;
import com.college.students.StudentAccess;
import com.college.students.StudentRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Marks entry by the class teacher, moderation by the HOD or exam officer (never the person who submitted the marks),
 * publication under the exam's grade rule version, and controlled changes afterwards: published marks are locked and
 * change only through an approved MARK_REVISION, which adds a new result version and keeps the old one. Students see
 * results only once published, and may request revaluation within the exam's window.
 */
@Service
@Transactional
public class MarksService {

    static final String REVISION_TYPE = "MARK_REVISION";
    static final String REVISION_SUBJECT = "MarkRevision";

    private final ExamQueries queries;
    private final ExamService exams;
    private final ApprovalService approvals;
    private final StudentRepository students;
    private final StudentAccess studentAccess;
    private final Ledger ledger;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final PolicyService policy;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public MarksService(ExamQueries queries, ExamService exams, ApprovalService approvals, StudentRepository students,
                        StudentAccess studentAccess, Ledger ledger, CurrentUser currentUser, AuditService audit,
                        NotificationService notifications, PolicyService policy, JdbcTemplate jdbc, AppProperties props) {
        this.queries = queries;
        this.exams = exams;
        this.approvals = approvals;
        this.students = students;
        this.studentAccess = studentAccess;
        this.ledger = ledger;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.policy = policy;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ================================================================== marks entry

    /** Papers the current user enters marks for (their class allocations) or moderates (their department). */
    @Transactional(readOnly = true)
    public List<PaperView> myPapers() {
        AuthContext ctx = currentUser.get();
        UUID staff = jdbc.queryForList("select id from staff where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().orElse(null);
        List<UUID> ids = new ArrayList<>(jdbc.queryForList("""
                select p.id from exam_papers p join exams e on e.id = p.exam_id left join course_offerings o on o.id = p.offering_id
                where e.status in ('MARKS_ENTRY','PUBLISHED') and o.staff_id = ?
                """, UUID.class, staff));
        if (ctx.has("marks.moderate")) {
            var scope = ctx.departmentScope("marks.moderate");
            ids.addAll(jdbc.queryForList("""
                    select p.id from exam_papers p join exams e on e.id = p.exam_id join subjects sub on sub.id = p.subject_id
                    where e.status = 'MARKS_ENTRY' and p.status = 'SUBMITTED' and (cast(? as uuid[]) is null or sub.department_id = any(cast(? as uuid[])))
                    """, UUID.class, scope == null ? null : scope.toArray(new UUID[0]), scope == null ? null : scope.toArray(new UUID[0])));
        }
        return ids.stream().distinct().map(queries::paper).toList();
    }

    @Transactional(readOnly = true)
    public MarkSheet sheet(UUID paperId) {
        AuthContext ctx = currentUser.get();
        PaperView p = queries.paper(paperId);
        Map<String, Object> e = jdbc.queryForMap("select name, status from exams where id = ?", p.examId());
        boolean enter = canEnter(ctx, p);
        boolean moderate = canModerate(ctx, p);
        if (!enter && !moderate && !ctx.has("exams.manage") && !ctx.has("marks.publish")) throw ApiException.forbidden("Not allowed");
        List<MarkRow> rows = jdbc.query("""
                select s.id, s.roll_no, s.full_name, x.eligible, m.marks, coalesce(m.absent, false)
                from exam_eligibility x join students s on s.id = x.student_id left join mark_entries m on m.paper_id = x.paper_id and m.student_id = x.student_id
                where x.paper_id = ? order by s.roll_no
                """, (rs, i) -> new MarkRow((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getBigDecimal(5), rs.getBoolean(6)),
                paperId);
        boolean open = "MARKS_ENTRY".equals(e.get("status")) && "MARKS_ENTRY".equals(p.status());
        return new MarkSheet(p, (String) e.get("name"), (String) e.get("status"), rows, enter && open, enter && open,
                moderate && "SUBMITTED".equals(p.status()) && "MARKS_ENTRY".equals(e.get("status")), "PUBLISHED".equals(p.status()));
    }

    public MarkSheet saveMarks(UUID paperId, MarksInput in) {
        AuthContext ctx = currentUser.get();
        PaperView p = lockPaper(paperId);
        if (!canEnter(ctx, p)) throw ApiException.forbidden("Only the class teacher enters marks for this paper");
        requireOpen(p);
        Map<UUID, Boolean> eligible = new HashMap<>();
        jdbc.query("select student_id, eligible from exam_eligibility where paper_id = ?", rs -> {
            eligible.put((UUID) rs.getObject(1), rs.getBoolean(2));
        }, paperId);
        for (MarkInput m : in.entries()) {
            Boolean ok = eligible.get(m.studentId());
            if (ok == null) throw ApiException.badRequest("not_on_paper", "A student is not registered for this paper");
            if (!ok) throw ApiException.rule("not_eligible", "Marks cannot be entered for a student who is not eligible");
            boolean absent = Boolean.TRUE.equals(m.absent());
            if (!absent && m.marks() != null && m.marks().compareTo(p.maxMarks()) > 0) {
                throw ApiException.badRequest("marks_too_high", "Marks cannot exceed " + p.maxMarks());
            }
            jdbc.update("""
                    insert into mark_entries (id, paper_id, student_id, marks, absent, entered_by, entered_at, created_at, updated_at)
                    values (?,?,?,?,?,?, now(), now(), now())
                    on conflict (paper_id, student_id) do update set marks = excluded.marks, absent = excluded.absent,
                      entered_by = excluded.entered_by, entered_at = now(), updated_at = now(), version = mark_entries.version + 1
                    """, UUID.randomUUID(), paperId, m.studentId(), absent ? null : m.marks(), absent, ctx.userId());
        }
        audit.record("marks.save", "ExamPaper", paperId, in.entries().size() + " mark(s)");
        return sheet(paperId);
    }

    public MarkSheet submit(UUID paperId) {
        AuthContext ctx = currentUser.get();
        PaperView p = lockPaper(paperId);
        if (!canEnter(ctx, p)) throw ApiException.forbidden("Only the class teacher submits marks for this paper");
        requireOpen(p);
        Integer missing = jdbc.queryForObject("""
                select count(*) from exam_eligibility x left join mark_entries m on m.paper_id = x.paper_id and m.student_id = x.student_id
                where x.paper_id = ? and x.eligible and (m.id is null or (m.marks is null and not m.absent))
                """, Integer.class, paperId);
        if (missing != null && missing > 0) throw ApiException.rule("marks_incomplete", missing + " eligible student(s) have no marks or absence recorded");
        jdbc.update("update exam_papers set status = 'SUBMITTED', submitted_by = ?, submitted_at = now(), moderation_note = null, updated_at = now(), version = version + 1 where id = ?",
                ctx.userId(), paperId);
        audit.record("marks.submit", "ExamPaper", paperId, p.subjectCode() + " " + p.sectionName());
        notifyModerators(p);
        return sheet(paperId);
    }

    /** Moderation: approve (optionally with reasoned adjustments) or return to the teacher. Never by the submitter. */
    public MarkSheet moderate(UUID paperId, ModerationInput in) {
        AuthContext ctx = currentUser.get();
        PaperView p = lockPaper(paperId);
        if (!canModerate(ctx, p)) throw ApiException.forbidden("Only the HOD or exam officer moderates marks");
        if (!"SUBMITTED".equals(p.status())) throw ApiException.rule("not_submitted", "Marks have not been submitted for moderation");
        UUID submitter = jdbc.queryForObject("select submitted_by from exam_papers where id = ?", UUID.class, paperId);
        if (ctx.userId().equals(submitter)) throw ApiException.forbidden("You cannot moderate marks you submitted");
        boolean approve = "APPROVE".equals(in.action());
        if (!approve && (in.note() == null || in.note().isBlank())) throw ApiException.badRequest("note_required", "Explain what the teacher should correct");
        if (approve && in.adjustments() != null) {
            for (Adjustment a : in.adjustments()) {
                if (a.marks().compareTo(p.maxMarks()) > 0) throw ApiException.badRequest("marks_too_high", "Marks cannot exceed " + p.maxMarks());
                BigDecimal old = jdbc.queryForList("select marks from mark_entries where paper_id = ? and student_id = ?", BigDecimal.class, paperId, a.studentId())
                        .stream().findFirst().orElse(null);
                int n = jdbc.update("""
                        update mark_entries set marks = ?, absent = false, updated_at = now(), version = version + 1 where paper_id = ? and student_id = ?
                        """, a.marks(), paperId, a.studentId());
                if (n == 0) throw ApiException.badRequest("not_on_paper", "No marks recorded for that student");
                audit.record("marks.moderation_adjust", "ExamPaper", paperId, old + " → " + a.marks() + ": " + a.reason(), Map.of("student", a.studentId()));
            }
        }
        jdbc.update("""
                update exam_papers set status = ?, moderated_by = ?, moderated_at = case when ? then now() end, moderation_note = ?, updated_at = now(), version = version + 1
                where id = ?
                """, approve ? "MODERATED" : "MARKS_ENTRY", ctx.userId(), approve, in.note(), paperId);
        audit.record(approve ? "marks.moderate_approve" : "marks.moderate_return", "ExamPaper", paperId, in.note() == null ? "" : in.note());
        if (submitter != null) {
            notifications.notify(submitter, "exams", (approve ? "Marks approved: " : "Marks returned: ") + p.subjectCode() + " " + p.sectionName(),
                    in.note(), "/marks/" + paperId);
        }
        return sheet(paperId);
    }

    // ================================================================== publication

    public ExamDetail publish(UUID examId) {
        AuthContext ctx = currentUser.require("marks.publish");
        Map<String, Object> e = exams.lockExam(examId);
        ExamService.requireStatus(e, "MARKS_ENTRY");
        Integer pending = jdbc.queryForObject("select count(*) from exam_papers where exam_id = ? and status <> 'MODERATED'", Integer.class, examId);
        if (pending != null && pending > 0) throw ApiException.rule("papers_pending", pending + " paper(s) are not moderated yet");
        UUID rule = (UUID) e.get("grade_rule_id");
        int count = 0;
        for (Map<String, Object> row : jdbc.queryForList("""
                select p.id paper_id, p.subject_id, p.max_marks, p.credits, x.student_id, x.eligible, m.marks, coalesce(m.absent, false) absent
                from exam_papers p join exam_eligibility x on x.paper_id = p.id left join mark_entries m on m.paper_id = p.id and m.student_id = x.student_id
                where p.exam_id = ?
                """, examId)) {
            insertResult(examId, row, rule, 1, null);
            count++;
        }
        jdbc.update("update exam_papers set status = 'PUBLISHED', updated_at = now() where exam_id = ?", examId);
        jdbc.update("update exams set status = 'PUBLISHED', published_at = now(), published_by = ?, result_version = 1, updated_at = now(), version = version + 1 where id = ?",
                ctx.userId(), examId);
        audit.record("exam.publish", "Exam", examId, count + " result(s) published");
        List<UUID> users = jdbc.queryForList("""
                select distinct s.user_id from exam_results r join students s on s.id = r.student_id where r.exam_id = ? and s.user_id is not null
                """, UUID.class, examId);
        notifications.notifyAll(users, "exams", "Results published: " + e.get("name"), null, "/results");
        return exams.detail(examId);
    }

    private void insertResult(UUID examId, Map<String, Object> row, UUID rule, int version, String reason) {
        BigDecimal max = (BigDecimal) row.get("max_marks");
        ExamQueries.Graded g = queries.grade(rule, (BigDecimal) row.get("marks"), max, Boolean.TRUE.equals(row.get("absent")),
                Boolean.TRUE.equals(row.get("eligible")));
        jdbc.update("""
                insert into exam_results (id, exam_id, paper_id, student_id, subject_id, result_version, marks, max_marks, percent, grade, grade_point,
                                          credits, passed, status, current, reason, grade_rule_id, published_at, created_at)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,?, true, ?, ?, now(), now())
                """, UUID.randomUUID(), examId, row.get("paper_id"), row.get("student_id"), row.get("subject_id"), version, row.get("marks"), max,
                g.percent(), g.grade(), g.gradePoint(), row.get("credits"), g.passed(), g.status(), reason, rule);
    }

    // ================================================================== results

    @Transactional(readOnly = true)
    public StudentResults myResults() {
        UUID userId = currentUser.id();
        Student s = students.findByUserId(userId).orElseThrow(() -> ApiException.forbidden("Only students have results"));
        return results(s, true);
    }

    @Transactional(readOnly = true)
    public StudentResults studentResults(UUID studentId) {
        AuthContext ctx = currentUser.get();
        Student s = students.findById(studentId).orElseThrow(() -> ApiException.notFound("Student"));
        if (!studentAccess.canViewArea(ctx, s, "results")) throw ApiException.notFound("Student");
        return results(s, ctx.userId().equals(s.getUserId()));
    }

    private StudentResults results(Student s, boolean self) {
        Instant now = Instant.now();
        Map<UUID, ExamResult> byExam = new LinkedHashMap<>();
        Map<UUID, List<ResultRow>> rows = new LinkedHashMap<>();
        jdbc.query("""
                select e.id, e.name, e.exam_type, t.name, e.published_at, e.revaluation_days, e.status,
                       r.id, r.paper_id, r.subject_id, sub.code, sub.name, r.marks, r.max_marks, r.percent, r.grade, r.grade_point, r.credits, r.passed,
                       r.status, r.result_version,
                       (select v.status from revaluation_requests v where v.paper_id = r.paper_id and v.student_id = r.student_id order by v.created_at desc limit 1)
                from exam_results r join exams e on e.id = r.exam_id join terms t on t.id = e.term_id join subjects sub on sub.id = r.subject_id
                where r.student_id = ? and r.current and e.status in ('PUBLISHED','CLOSED')
                order by e.published_at desc, sub.code
                """, rs -> {
            UUID examId = (UUID) rs.getObject(1);
            Instant published = rs.getTimestamp(5).toInstant();
            boolean window = "PUBLISHED".equals(rs.getString(7)) && now.isBefore(published.plus(rs.getInt(6), ChronoUnit.DAYS));
            String revStatus = rs.getString(22);
            String status = rs.getString(20);
            boolean canReval = self && window && ("PASS".equals(status) || "FAIL".equals(status))
                    && !"REQUESTED".equals(revStatus) && !"CHANGE_PROPOSED".equals(revStatus);
            byExam.putIfAbsent(examId, new ExamResult(examId, rs.getString(2), rs.getString(3), rs.getString(4), published, null, null, List.of()));
            rows.computeIfAbsent(examId, k -> new ArrayList<>()).add(new ResultRow((UUID) rs.getObject(8), (UUID) rs.getObject(9), (UUID) rs.getObject(10),
                    rs.getString(11), rs.getString(12), rs.getBigDecimal(13), rs.getBigDecimal(14), rs.getBigDecimal(15), rs.getString(16),
                    rs.getBigDecimal(17), rs.getBigDecimal(18), rs.getBoolean(19), status, rs.getInt(21), canReval, revStatus));
        }, s.getId());
        List<ExamResult> out = new ArrayList<>();
        byExam.forEach((id, er) -> {
            List<ResultRow> rs = rows.get(id);
            BigDecimal credits = rs.stream().map(ResultRow::credits).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal weighted = rs.stream().filter(r -> r.credits() != null).map(r -> r.credits().multiply(r.gradePoint())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal earned = rs.stream().filter(ResultRow::passed).map(ResultRow::credits).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal sgpa = "INTERNAL".equals(er.examType()) || credits.signum() == 0 ? null : weighted.divide(credits, 2, RoundingMode.HALF_UP);
            out.add(new ExamResult(er.examId(), er.examName(), er.examType(), er.termName(), er.publishedAt(), sgpa, earned, rs));
        });
        return new StudentResults(s.getId(), s.getFullName(), s.getRollNo(), out);
    }

    @Transactional(readOnly = true)
    public List<PaperStats> stats(UUID examId) {
        AuthContext ctx = currentUser.get();
        if (!ctx.has("exams.manage") && !ctx.has("marks.moderate") && !ctx.has("marks.publish")) throw ApiException.forbidden("Not allowed");
        return jdbc.query("""
                select p.id, sub.code, coalesce(pr.code || ' ' || b.name || ' · ' || sec.name, 'Backlog'),
                  count(*) filter (where r.status in ('PASS','FAIL')), count(*) filter (where r.status = 'PASS'),
                  count(*) filter (where r.status = 'ABSENT'), count(*) filter (where r.status = 'NOT_ELIGIBLE'),
                  round(avg(r.percent) filter (where r.status in ('PASS','FAIL')), 2)
                from exam_papers p join subjects sub on sub.id = p.subject_id left join sections sec on sec.id = p.section_id
                left join batches b on b.id = sec.batch_id left join programs pr on pr.id = b.program_id
                left join exam_results r on r.paper_id = p.id and r.current
                where p.exam_id = ? group by p.id, sub.code, pr.code, b.name, sec.name order by sub.code
                """, (rs, i) -> {
            int appeared = rs.getInt(4);
            int passed = rs.getInt(5);
            return new PaperStats((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), appeared, passed, rs.getInt(6), rs.getInt(7),
                    rs.getBigDecimal(8), appeared == 0 ? null : BigDecimal.valueOf(passed * 100.0 / appeared).setScale(1, RoundingMode.HALF_UP));
        }, examId);
    }

    // ================================================================== revisions (after publication)

    public RevisionView requestRevision(UUID paperId, RevisionInput in) {
        AuthContext ctx = currentUser.get();
        PaperView p = queries.paper(paperId);
        if (!ctx.has("exams.manage") && !canModerate(ctx, p)) throw ApiException.forbidden("Only the exam office or HOD can request a correction");
        if (!"PUBLISHED".equals(p.status())) throw ApiException.rule("not_published", "Before publication, marks are corrected through moderation");
        return createRevision(p, in.studentId(), in.newMarks(), Boolean.TRUE.equals(in.absent()), in.reason(), "CORRECTION", ctx.userId());
    }

    private RevisionView createRevision(PaperView p, UUID studentId, BigDecimal newMarks, boolean absent, String reason, String source, UUID by) {
        if (!absent && newMarks == null) throw ApiException.badRequest("marks_required", "Give the corrected marks or mark the student absent");
        if (!absent && newMarks.compareTo(p.maxMarks()) > 0) throw ApiException.badRequest("marks_too_high", "Marks cannot exceed " + p.maxMarks());
        jdbc.query("select id from exam_papers where id = ? for update", rs -> {
        }, p.id());
        Map<String, Object> current = jdbc.queryForList("select marks from exam_results where paper_id = ? and student_id = ? and current", p.id(), studentId)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Result"));
        Integer open = jdbc.queryForObject("select count(*) from mark_revisions where paper_id = ? and student_id = ? and status = 'PENDING'",
                Integer.class, p.id(), studentId);
        if (open != null && open > 0) throw ApiException.conflict("revision_pending", "A correction for this student is already awaiting approval");
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into mark_revisions (id, paper_id, student_id, old_marks, new_marks, new_absent, reason, source, status, requested_by, created_at, updated_at)
                values (?,?,?,?,?,?,?,?, 'PENDING', ?, now(), now())
                """, id, p.id(), studentId, current.get("marks"), absent ? null : newMarks, absent, reason.trim(), source, by);
        String student = jdbc.queryForObject("select full_name || ' (' || roll_no || ')' from students where id = ?", String.class, studentId);
        UUID dept = paperDepartment(p);
        ApprovalRequest ar = approvals.submitForSubject(REVISION_TYPE, "Mark correction " + p.subjectCode() + ": " + student, dept, null,
                Map.of("description", current.get("marks") + " → " + (absent ? "absent" : newMarks) + ". " + reason.trim()), REVISION_SUBJECT, id);
        jdbc.update("update mark_revisions set approval_request_id = ? where id = ?", ar.getId(), id);
        audit.record("marks.revision_request", "ExamPaper", p.id(), current.get("marks") + " → " + (absent ? "AB" : newMarks) + ": " + reason);
        return revision(id);
    }

    /** Effect of the MARK_REVISION approval route. */
    void onRevisionDecision(UUID revisionId, String outcome) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select r.paper_id, r.student_id, r.new_marks, r.new_absent, r.reason, r.status, p.exam_id from mark_revisions r
                join exam_papers p on p.id = r.paper_id where r.id = ? for update of r
                """, revisionId);
        if (rows.isEmpty() || !"PENDING".equals(rows.get(0).get("status"))) return;
        Map<String, Object> r = rows.get(0);
        UUID paperId = (UUID) r.get("paper_id");
        UUID studentId = (UUID) r.get("student_id");
        if (!"APPROVED".equals(outcome)) {
            jdbc.update("update mark_revisions set status = 'REJECTED', updated_at = now(), version = version + 1 where id = ?", revisionId);
            jdbc.update("update revaluation_requests set status = 'UNCHANGED', updated_at = now() where revision_id = ? and status = 'CHANGE_PROPOSED'", revisionId);
            return;
        }
        UUID examId = (UUID) r.get("exam_id");
        Map<String, Object> exam = exams.lockExam(examId);
        jdbc.update("""
                update mark_entries set marks = ?, absent = ?, updated_at = now(), version = version + 1 where paper_id = ? and student_id = ?
                """, r.get("new_marks"), r.get("new_absent"), paperId, studentId);
        Integer last = jdbc.queryForObject("select max(result_version) from exam_results where paper_id = ? and student_id = ?", Integer.class, paperId, studentId);
        jdbc.update("update exam_results set current = false where paper_id = ? and student_id = ? and current", paperId, studentId);
        Map<String, Object> row = jdbc.queryForMap("""
                select p.id paper_id, p.subject_id, p.max_marks, p.credits, x.student_id, x.eligible, m.marks, coalesce(m.absent, false) absent
                from exam_papers p join exam_eligibility x on x.paper_id = p.id left join mark_entries m on m.paper_id = p.id and m.student_id = x.student_id
                where p.id = ? and x.student_id = ?
                """, paperId, studentId);
        int version = (last == null ? 0 : last) + 1;
        insertResult(examId, row, (UUID) exam.get("grade_rule_id"), version, (String) r.get("reason"));
        jdbc.update("update exams set result_version = greatest(result_version, ?), updated_at = now() where id = ?", version, examId);
        jdbc.update("update mark_revisions set status = 'APPLIED', applied_at = now(), updated_at = now(), version = version + 1 where id = ?", revisionId);
        jdbc.update("update revaluation_requests set status = 'CHANGED', updated_at = now() where revision_id = ? and status = 'CHANGE_PROPOSED'", revisionId);
        audit.recordAs(null, "marks.revision_apply", "ExamPaper", paperId, "Result version " + version + " for student " + studentId);
        jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, studentId)
                .forEach(u -> notifications.notify(u, "exams", "Your result was revised: " + exam.get("name"), null, "/results"));
    }

    @Transactional(readOnly = true)
    public List<RevisionView> revisions(UUID examId) {
        currentUser.require("exams.manage");
        return jdbc.queryForList("""
                select r.id from mark_revisions r join exam_papers p on p.id = r.paper_id where p.exam_id = ? order by r.created_at desc
                """, UUID.class, examId).stream().map(this::revision).toList();
    }

    // ================================================================== revaluation

    public RevaluationView requestRevaluation(UUID resultId, RevaluationInput in) {
        UUID userId = currentUser.id();
        Student s = students.findByUserId(userId).orElseThrow(() -> ApiException.forbidden("Only students request revaluation"));
        Map<String, Object> r = jdbc.queryForList("""
                select r.paper_id, r.student_id, r.status, r.current, e.status estatus, e.published_at, e.revaluation_days, e.name, sub.code
                from exam_results r join exams e on e.id = r.exam_id join subjects sub on sub.id = r.subject_id where r.id = ?
                """, resultId).stream().findFirst().orElseThrow(() -> ApiException.notFound("Result"));
        if (!s.getId().equals(r.get("student_id"))) throw ApiException.notFound("Result");
        if (!Boolean.TRUE.equals(r.get("current"))) throw ApiException.rule("superseded", "This result has been superseded");
        if (!List.of("PASS", "FAIL").contains(r.get("status"))) throw ApiException.rule("not_applicable", "Revaluation applies to evaluated answer papers only");
        Instant deadline = ((Timestamp) r.get("published_at")).toInstant().plus(((Number) r.get("revaluation_days")).longValue(), ChronoUnit.DAYS);
        if (!"PUBLISHED".equals(r.get("estatus")) || Instant.now().isAfter(deadline)) throw ApiException.rule("window_closed", "The revaluation window has closed");
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into revaluation_requests (id, result_id, paper_id, student_id, reason, status, created_at, updated_at)
                    values (?,?,?,?,?, 'REQUESTED', now(), now())
                    """, id, resultId, r.get("paper_id"), s.getId(), in.reason().trim());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("already_requested", "A revaluation request for this paper is already open");
        }
        BigDecimal fee = policy.getDecimal("exams.revaluation_fee", "0");
        if (fee.signum() > 0) {
            UUID head = jdbc.queryForObject("select id from fee_heads where code = 'REVALUATION'", UUID.class);
            String currency = jdbc.queryForObject("select currency from colleges order by created_at limit 1", String.class);
            UUID ob = UUID.randomUUID();
            String desc = "Revaluation fee: " + r.get("code") + " (" + r.get("name") + ")";
            jdbc.update("""
                    insert into fee_obligations (id, student_id, fee_head_id, description, amount, currency, due_date, status, created_at, updated_at)
                    values (?,?,?,?,?,?,?, 'OPEN', now(), now())
                    """, ob, s.getId(), head, desc, fee, currency, LocalDate.now(props.zone()).plusDays(7));
            ledger.post(s.getId(), "CHARGE", fee, currency, ob, null, null, desc, userId);
        }
        audit.record("revaluation.request", "ExamResult", resultId, in.reason());
        notifications.notifyRole("EXAM_OFFICER", null, "exams", "Revaluation requested: " + r.get("code"), s.getFullName(), "/exams/revaluations");
        return revaluation(id);
    }

    @Transactional(readOnly = true)
    public List<RevaluationView> revaluations(String status) {
        AuthContext ctx = currentUser.get();
        Optional<Student> me = students.findByUserId(ctx.userId());
        if (!ctx.has("exams.manage") && me.isEmpty()) throw ApiException.forbidden("Not allowed");
        UUID studentFilter = ctx.has("exams.manage") ? null : me.get().getId();
        return jdbc.queryForList("""
                select id from revaluation_requests where (cast(? as uuid) is null or student_id = ?) and (cast(? as text) is null or status = cast(? as text))
                order by created_at desc
                """, UUID.class, studentFilter, studentFilter, status, status).stream().map(this::revaluation).toList();
    }

    public RevaluationView decideRevaluation(UUID id, RevaluationDecision in) {
        AuthContext ctx = currentUser.require("exams.manage");
        Map<String, Object> v = jdbc.queryForList("select paper_id, student_id, status, reason from revaluation_requests where id = ? for update", id)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Revaluation request"));
        if (!"REQUESTED".equals(v.get("status"))) throw ApiException.rule("decided", "This request has already been decided");
        PaperView p = queries.paper((UUID) v.get("paper_id"));
        BigDecimal current = jdbc.queryForObject("select marks from exam_results where paper_id = ? and student_id = ? and current", BigDecimal.class,
                p.id(), v.get("student_id"));
        boolean changed = in.reviewedMarks() != null && (current == null || in.reviewedMarks().compareTo(current) != 0);
        if (!changed) {
            jdbc.update("""
                    update revaluation_requests set status = 'UNCHANGED', reviewed_marks = ?, decision_note = ?, decided_by = ?, decided_at = now(), updated_at = now()
                    where id = ?
                    """, current, in.note(), ctx.userId(), id);
        } else {
            RevisionView rev = createRevision(p, (UUID) v.get("student_id"), in.reviewedMarks(), false,
                    "Revaluation: " + (in.note() == null ? v.get("reason") : in.note()), "REVALUATION", ctx.userId());
            jdbc.update("""
                    update revaluation_requests set status = 'CHANGE_PROPOSED', reviewed_marks = ?, decision_note = ?, decided_by = ?, decided_at = now(),
                      revision_id = ?, updated_at = now() where id = ?
                    """, in.reviewedMarks(), in.note(), ctx.userId(), rev.id(), id);
        }
        audit.record("revaluation.decide", "RevaluationRequest", id, changed ? "Change proposed: " + current + " → " + in.reviewedMarks() : "Unchanged");
        jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, v.get("student_id"))
                .forEach(u -> notifications.notify(u, "exams", "Revaluation " + (changed ? "result: marks change pending approval" : "result: marks unchanged"),
                        p.subjectCode(), "/results"));
        return revaluation(id);
    }

    // ================================================================== helpers

    private boolean canEnter(AuthContext ctx, PaperView p) {
        if (!ctx.has("marks.enter")) return false;
        if (p.offeringId() != null) {
            UUID staff = jdbc.queryForList("select id from staff where user_id = ?", UUID.class, ctx.userId()).stream().findFirst().orElse(null);
            UUID teacher = jdbc.queryForObject("select staff_id from course_offerings where id = ?", UUID.class, p.offeringId());
            return staff != null && staff.equals(teacher);
        }
        return ctx.hasInDepartment("marks.enter", paperDepartment(p));
    }

    private boolean canModerate(AuthContext ctx, PaperView p) {
        return ctx.hasInDepartment("marks.moderate", paperDepartment(p));
    }

    private UUID paperDepartment(PaperView p) {
        if (p.sectionId() != null) {
            return jdbc.queryForObject("""
                    select pr.department_id from sections s join batches b on b.id = s.batch_id join programs pr on pr.id = b.program_id where s.id = ?
                    """, UUID.class, p.sectionId());
        }
        return jdbc.queryForObject("select department_id from subjects where id = ?", UUID.class, p.subjectId());
    }

    private PaperView lockPaper(UUID paperId) {
        jdbc.query("select id from exam_papers where id = ? for update", rs -> {
        }, paperId);
        return queries.paper(paperId);
    }

    private void requireOpen(PaperView p) {
        String examStatus = jdbc.queryForObject("select status from exams where id = ?", String.class, p.examId());
        if (!"MARKS_ENTRY".equals(examStatus) || !"MARKS_ENTRY".equals(p.status())) {
            throw ApiException.rule("marks_locked", "Marks for this paper are " + ("PUBLISHED".equals(p.status()) ? "published and locked" : "not open for entry"));
        }
    }

    private void notifyModerators(PaperView p) {
        notifications.notifyRole("HOD", paperDepartment(p), "exams", "Marks to moderate: " + p.subjectCode() + " " + p.sectionName(), null, "/marks/" + p.id());
    }

    private RevisionView revision(UUID id) {
        return jdbc.query("""
                select r.id, r.paper_id, sub.code, r.student_id, s.full_name, r.old_marks, r.new_marks, r.new_absent, r.reason, r.source, r.status,
                       r.approval_request_id, r.created_at
                from mark_revisions r join exam_papers p on p.id = r.paper_id join subjects sub on sub.id = p.subject_id join students s on s.id = r.student_id
                where r.id = ?
                """, (rs, i) -> new RevisionView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), (UUID) rs.getObject(4), rs.getString(5),
                rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBoolean(8), rs.getString(9), rs.getString(10), rs.getString(11), (UUID) rs.getObject(12),
                rs.getTimestamp(13).toInstant()), id).stream().findFirst().orElseThrow();
    }

    private RevaluationView revaluation(UUID id) {
        return jdbc.query("""
                select v.id, v.result_id, v.paper_id, e.name, sub.code, v.student_id, s.full_name, s.roll_no,
                       (select marks from exam_results r where r.paper_id = v.paper_id and r.student_id = v.student_id and r.current), p.max_marks,
                       v.reason, v.status, v.reviewed_marks, v.decision_note, v.created_at, v.decided_at
                from revaluation_requests v join exam_papers p on p.id = v.paper_id join exams e on e.id = p.exam_id
                join subjects sub on sub.id = p.subject_id join students s on s.id = v.student_id where v.id = ?
                """, (rs, i) -> new RevaluationView((UUID) rs.getObject(1), (UUID) rs.getObject(2), (UUID) rs.getObject(3), rs.getString(4), rs.getString(5),
                (UUID) rs.getObject(6), rs.getString(7), rs.getString(8), rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getString(11), rs.getString(12),
                rs.getBigDecimal(13), rs.getString(14), rs.getTimestamp(15).toInstant(), rs.getTimestamp(16) == null ? null : rs.getTimestamp(16).toInstant()), id)
                .stream().findFirst().orElseThrow();
    }
}
