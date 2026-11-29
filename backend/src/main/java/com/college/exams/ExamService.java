package com.college.exams;

import com.college.attendance.AttendanceService;
import com.college.exams.ExamDtos.*;
import com.college.finance.FinanceStatus;
import com.college.notifications.NotificationService;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.policy.PolicyService;
import com.college.shared.security.AuthContext;
import com.college.shared.security.CurrentUser;
import com.college.shared.sequence.SequenceService;
import com.college.students.RosterService;
import com.college.students.StudentDtos.RosterEntry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Exams up to the point of marks entry (PLAN.md 6.6): create → papers → schedule (section and room clash checks) →
 * eligibility snapshot with reviewable overrides → hall tickets. Marks, moderation, publication and revisions are in
 * {@link MarksService}.
 */
@Service
@Transactional
public class ExamService {

    static final List<String> ORDER = List.of("DRAFT", "SCHEDULED", "ELIGIBILITY_FROZEN", "HALL_TICKETS_ISSUED", "MARKS_ENTRY", "PUBLISHED", "CLOSED");

    private final ExamQueries queries;
    private final AttendanceService attendance;
    private final RosterService rosters;
    private final FinanceStatus finance;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SequenceService sequences;
    private final PolicyService policy;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public ExamService(ExamQueries queries, AttendanceService attendance, RosterService rosters, FinanceStatus finance,
                       CurrentUser currentUser, AuditService audit, NotificationService notifications, SequenceService sequences,
                       PolicyService policy, JdbcTemplate jdbc, AppProperties props) {
        this.queries = queries;
        this.attendance = attendance;
        this.rosters = rosters;
        this.finance = finance;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.sequences = sequences;
        this.policy = policy;
        this.jdbc = jdbc;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public List<GradeRuleView> gradeRules() {
        currentUser.get();
        return queries.gradeRules();
    }

    @Transactional(readOnly = true)
    public List<ExamSummary> list(UUID termId) {
        AuthContext ctx = currentUser.get();
        if (!ctx.has("exams.manage") && !ctx.has("marks.moderate") && !ctx.has("marks.publish") && !ctx.has("marks.enter")) {
            throw ApiException.forbidden("Not allowed");
        }
        return queries.exams(termId);
    }

    @Transactional(readOnly = true)
    public ExamDetail detail(UUID id) {
        AuthContext ctx = currentUser.get();
        if (!ctx.has("exams.manage") && !ctx.has("marks.moderate") && !ctx.has("marks.publish") && !ctx.has("marks.enter")) {
            throw ApiException.forbidden("Not allowed");
        }
        ExamSummary s = queries.exam(id);
        Map<String, Object> extra = jdbc.queryForMap("""
                select g.name || ' v' || g.version_no rule, e.revaluation_days,
                  (select count(*) from hall_tickets h where h.exam_id = e.id and h.revoked_at is null) tickets
                from exams e join grade_rules g on g.id = e.grade_rule_id where e.id = ?
                """, id);
        Integer withheld = jdbc.queryForObject("""
                select count(distinct x.student_id) from exam_eligibility x join exam_papers p on p.id = x.paper_id
                where p.exam_id = ? and x.eligible and not exists (select 1 from hall_tickets h where h.exam_id = p.exam_id and h.student_id = x.student_id)
                """, Integer.class, id);
        List<String> actions = new ArrayList<>();
        boolean manage = ctx.has("exams.manage");
        switch (s.status()) {
            case "DRAFT" -> {
                if (manage) actions.addAll(List.of("GENERATE_PAPERS", "EDIT_PAPERS", "SCHEDULE"));
            }
            case "SCHEDULED" -> {
                if (manage) actions.addAll(List.of("EDIT_PAPERS", "FREEZE_ELIGIBILITY"));
            }
            case "ELIGIBILITY_FROZEN" -> {
                if (manage) actions.addAll(List.of("OVERRIDE_ELIGIBILITY", "ISSUE_HALL_TICKETS"));
            }
            case "HALL_TICKETS_ISSUED" -> {
                if (manage) actions.addAll(List.of("OVERRIDE_ELIGIBILITY", "ISSUE_HALL_TICKETS", "OPEN_MARKS"));
            }
            case "MARKS_ENTRY" -> {
                if (ctx.has("marks.publish") && s.papers() > 0 && s.papersModerated() == s.papers()) actions.add("PUBLISH");
            }
            case "PUBLISHED" -> {
                if (manage) actions.addAll(List.of("REVISE_MARKS", "CLOSE"));
            }
            default -> {
            }
        }
        return new ExamDetail(s, (String) extra.get("rule"), ((Number) extra.get("revaluation_days")).intValue(), queries.papers(id),
                ((Number) extra.get("tickets")).intValue(), withheld == null ? 0 : withheld, actions);
    }

    public ExamDetail create(ExamInput in) {
        AuthContext ctx = currentUser.require("exams.manage");
        UUID rule = in.gradeRuleId() != null ? in.gradeRuleId()
                : jdbc.queryForObject("select id from grade_rules where active order by created_at desc limit 1", UUID.class);
        BigDecimal minAtt = in.minAttendance() != null ? in.minAttendance() : policy.getDecimal("attendance.min_percent", "75");
        int revalDays = in.revaluationDays() != null ? in.revaluationDays() : policy.getInt("exams.revaluation_days", 7);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into exams (id, term_id, name, exam_type, status, grade_rule_id, min_attendance, counts_for_credits, revaluation_days,
                                   created_by, created_at, updated_at)
                values (?,?,?,?, 'DRAFT', ?,?,?,?,?, now(), now())
                """, id, in.termId(), in.name().trim(), in.examType(), rule, minAtt, !"INTERNAL".equals(in.examType()), revalDays, ctx.userId());
        audit.record("exam.create", "Exam", id, in.name());
        return detail(id);
    }

    /**
     * Creates papers: one per class allocation of the term (optionally limited to sections) for internal/semester
     * exams; one per backlog subject for supplementary exams. Existing papers are kept.
     */
    public ExamDetail generatePapers(UUID examId, GenerateInput in) {
        currentUser.require("exams.manage");
        Map<String, Object> e = lockExam(examId);
        requireStatus(e, "DRAFT");
        BigDecimal max = in.maxMarks() != null ? in.maxMarks() : ("INTERNAL".equals(e.get("exam_type")) ? BigDecimal.valueOf(50) : BigDecimal.valueOf(100));
        int created;
        if ("SUPPLEMENTARY".equals(e.get("exam_type"))) {
            created = jdbc.update("""
                    insert into exam_papers (id, exam_id, offering_id, subject_id, section_id, max_marks, credits, status, created_at, updated_at)
                    select gen_random_uuid(), ?, null, b.subject_id, null, ?, max(b.credits), 'SCHEDULED', now(), now()
                    from exam_results b join exams be on be.id = b.exam_id
                    where b.current and not b.passed and be.counts_for_credits
                      and not exists (select 1 from exam_results p2 join exams e2 on e2.id = p2.exam_id
                                      where p2.student_id = b.student_id and p2.subject_id = b.subject_id and p2.current and p2.passed and e2.counts_for_credits)
                      and not exists (select 1 from exam_papers x where x.exam_id = ? and x.subject_id = b.subject_id and x.section_id is null)
                    group by b.subject_id
                    """, examId, max, examId);
        } else {
            UUID[] sections = in.sectionIds() == null || in.sectionIds().isEmpty() ? null : in.sectionIds().toArray(new UUID[0]);
            created = jdbc.update("""
                    insert into exam_papers (id, exam_id, offering_id, subject_id, section_id, max_marks, credits, status, created_at, updated_at)
                    select gen_random_uuid(), ?, o.id, o.subject_id, o.section_id, ?,
                           coalesce((select cs.credits from batch_curricula bc join curriculum_subjects cs on cs.curriculum_version_id = bc.curriculum_version_id
                                     join sections sx on sx.batch_id = bc.batch_id where sx.id = o.section_id and bc.to_date is null and cs.subject_id = o.subject_id limit 1),
                                    sub.credits),
                           'SCHEDULED', now(), now()
                    from course_offerings o join subjects sub on sub.id = o.subject_id
                    where o.term_id = ? and o.status = 'ACTIVE' and (cast(? as uuid[]) is null or o.section_id = any(cast(? as uuid[])))
                      and not exists (select 1 from exam_papers x where x.exam_id = ? and x.subject_id = o.subject_id and x.section_id = o.section_id)
                    """, examId, max, e.get("term_id"), sections, sections, examId);
        }
        audit.record("exam.papers_generate", "Exam", examId, created + " paper(s)");
        return detail(examId);
    }

    public ExamDetail schedulePaper(UUID examId, UUID paperId, PaperScheduleInput in) {
        currentUser.require("exams.manage");
        Map<String, Object> e = lockExam(examId);
        if (!List.of("DRAFT", "SCHEDULED").contains(e.get("status"))) throw ApiException.rule("schedule_locked", "Papers can be changed only before eligibility is frozen");
        Map<String, Object> p = jdbc.queryForList("select section_id from exam_papers where id = ? and exam_id = ?", paperId, examId).stream()
                .findFirst().orElseThrow(() -> ApiException.notFound("Paper"));
        LocalTime end = in.startTime().plusMinutes(in.durationMin());
        if (p.get("section_id") != null) {
            List<String> clash = jdbc.queryForList("""
                    select s.code from exam_papers x join subjects s on s.id = x.subject_id
                    where x.exam_id = ? and x.id <> ? and x.section_id = ? and x.exam_date = ?
                      and x.start_time < ? and (x.start_time + make_interval(mins => x.duration_min)) > ?
                    """, String.class, examId, paperId, p.get("section_id"), in.examDate(), Time.valueOf(end), Time.valueOf(in.startTime()));
            if (!clash.isEmpty()) throw ApiException.conflict("section_clash", "The section already writes " + clash.get(0) + " at that time");
        }
        if (in.roomId() != null) {
            List<String> roomClash = jdbc.queryForList("""
                    select s.code from exam_papers x join subjects s on s.id = x.subject_id
                    where x.id <> ? and x.room_id = ? and x.exam_date = ?
                      and x.start_time < ? and (x.start_time + make_interval(mins => x.duration_min)) > ?
                    """, String.class, paperId, in.roomId(), in.examDate(), Time.valueOf(end), Time.valueOf(in.startTime()));
            if (!roomClash.isEmpty()) throw ApiException.conflict("room_clash", "The room is already used for " + roomClash.get(0) + " at that time");
        }
        jdbc.update("""
                update exam_papers set exam_date = ?, start_time = ?, duration_min = ?, room_id = ?, max_marks = ?, updated_at = now(), version = version + 1
                where id = ?
                """, in.examDate(), Time.valueOf(in.startTime()), in.durationMin(), in.roomId(), in.maxMarks(), paperId);
        return detail(examId);
    }

    public ExamDetail removePaper(UUID examId, UUID paperId) {
        currentUser.require("exams.manage");
        requireStatus(lockExam(examId), "DRAFT");
        if (jdbc.update("delete from exam_papers where id = ? and exam_id = ?", paperId, examId) == 0) throw ApiException.notFound("Paper");
        return detail(examId);
    }

    public ExamDetail schedule(UUID examId) {
        currentUser.require("exams.manage");
        Map<String, Object> e = lockExam(examId);
        requireStatus(e, "DRAFT");
        Integer papers = jdbc.queryForObject("select count(*) from exam_papers where exam_id = ?", Integer.class, examId);
        Integer undated = jdbc.queryForObject("select count(*) from exam_papers where exam_id = ? and (exam_date is null or start_time is null)", Integer.class, examId);
        if (papers == null || papers == 0) throw ApiException.rule("no_papers", "Add papers first");
        if (undated != null && undated > 0) throw ApiException.rule("unscheduled_papers", undated + " paper(s) have no date and time");
        setStatus(examId, "SCHEDULED");
        audit.record("exam.schedule", "Exam", examId, "Timetable published");
        return detail(examId);
    }

    /** Takes the eligibility snapshot from attendance (regular exams) or backlogs (supplementary). Runs once. */
    public ExamDetail freezeEligibility(UUID examId) {
        AuthContext ctx = currentUser.require("exams.manage");
        Map<String, Object> e = lockExam(examId);
        requireStatus(e, "SCHEDULED");
        BigDecimal min = (BigDecimal) e.get("min_attendance");
        LocalDate today = LocalDate.now(props.zone());
        int rows = 0;
        for (Map<String, Object> p : jdbc.queryForList("select id, offering_id, subject_id from exam_papers where exam_id = ?", examId)) {
            UUID paperId = (UUID) p.get("id");
            if (p.get("offering_id") == null) {
                // Supplementary: everyone with this subject as a backlog.
                rows += jdbc.update("""
                        insert into exam_eligibility (id, paper_id, student_id, attendance_percent, eligible, reason, created_at)
                        select gen_random_uuid(), ?, b.student_id, null, true, 'Backlog', now()
                        from (select distinct r.student_id from exam_results r join exams be on be.id = r.exam_id
                              where r.subject_id = ? and r.current and not r.passed and be.counts_for_credits
                                and not exists (select 1 from exam_results r2 join exams e2 on e2.id = r2.exam_id
                                                where r2.student_id = r.student_id and r2.subject_id = r.subject_id and r2.current and r2.passed and e2.counts_for_credits)) b
                        on conflict (paper_id, student_id) do nothing
                        """, paperId, p.get("subject_id"));
                continue;
            }
            UUID offering = (UUID) p.get("offering_id");
            Map<UUID, Double> pct = attendance.offeringPercents(offering);
            for (RosterEntry r : rosters.offeringRoster(offering, today)) {
                Double v = pct.get(r.studentId());
                boolean eligible = v == null || v >= min.doubleValue();
                String reason = v == null ? "No classes recorded" : eligible ? null : "Attendance " + v + "% below " + min + "%";
                rows += jdbc.update("""
                        insert into exam_eligibility (id, paper_id, student_id, attendance_percent, eligible, reason, created_at)
                        values (?,?,?,?,?,?, now()) on conflict (paper_id, student_id) do nothing
                        """, UUID.randomUUID(), paperId, r.studentId(), v == null ? null : BigDecimal.valueOf(v), eligible, reason);
            }
        }
        jdbc.update("update exams set eligibility_frozen_at = now() where id = ?", examId);
        setStatus(examId, "ELIGIBILITY_FROZEN");
        audit.record("exam.eligibility_freeze", "Exam", examId, rows + " eligibility row(s)", Map.of("by", ctx.userId()));
        return detail(examId);
    }

    @Transactional(readOnly = true)
    public List<EligibilityRow> eligibility(UUID examId, UUID paperId, Boolean onlyIneligible) {
        currentUser.require("exams.manage");
        return jdbc.query("""
                select x.id, x.paper_id, sub.code, x.student_id, s.roll_no, s.full_name, x.attendance_percent, x.eligible, x.reason, x.overridden, x.override_reason
                from exam_eligibility x join exam_papers p on p.id = x.paper_id join subjects sub on sub.id = p.subject_id join students s on s.id = x.student_id
                where p.exam_id = ? and (cast(? as uuid) is null or p.id = ?) and (not ? or not x.eligible or x.overridden)
                order by sub.code, s.roll_no
                """, (rs, i) -> new EligibilityRow((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), (UUID) rs.getObject(4),
                rs.getString(5), rs.getString(6), rs.getBigDecimal(7), rs.getBoolean(8), rs.getString(9), rs.getBoolean(10), rs.getString(11)),
                examId, paperId, paperId, Boolean.TRUE.equals(onlyIneligible));
    }

    /** Overrides are explicit, reasoned and audited; they are allowed until marks entry opens. */
    public EligibilityRow overrideEligibility(UUID examId, UUID eligibilityId, OverrideInput in) {
        AuthContext ctx = currentUser.require("exams.manage");
        Map<String, Object> e = lockExam(examId);
        if (!List.of("ELIGIBILITY_FROZEN", "HALL_TICKETS_ISSUED").contains(e.get("status"))) {
            throw ApiException.rule("eligibility_locked", "Eligibility can be changed only between the freeze and the start of marks entry");
        }
        int n = jdbc.update("""
                update exam_eligibility x set eligible = ?, overridden = true, override_reason = ?, overridden_by = ?, overridden_at = now()
                from exam_papers p where p.id = x.paper_id and p.exam_id = ? and x.id = ?
                """, in.eligible(), in.reason().trim(), ctx.userId(), examId, eligibilityId);
        if (n == 0) throw ApiException.notFound("Eligibility record");
        audit.record("exam.eligibility_override", "Exam", examId, (in.eligible() ? "Allowed: " : "Barred: ") + in.reason());
        return eligibility(examId, null, false).stream().filter(r -> r.id().equals(eligibilityId)).findFirst().orElseThrow();
    }

    /** Issues hall tickets to students eligible for at least one paper. Safe to run again for late overrides. */
    public ExamDetail issueHallTickets(UUID examId) {
        AuthContext ctx = currentUser.require("exams.manage");
        Map<String, Object> e = lockExam(examId);
        if (!List.of("ELIGIBILITY_FROZEN", "HALL_TICKETS_ISSUED").contains(e.get("status"))) {
            throw ApiException.rule("invalid_state", "Freeze eligibility before issuing hall tickets");
        }
        boolean requireNoDues = policy.getBool("exams.hall_ticket_requires_no_dues", false);
        int year = LocalDate.now(props.zone()).getYear();
        int issued = 0;
        int withheld = 0;
        List<UUID> notify = new ArrayList<>();
        for (UUID student : jdbc.queryForList("""
                select distinct x.student_id from exam_eligibility x join exam_papers p on p.id = x.paper_id
                where p.exam_id = ? and x.eligible and not exists (select 1 from hall_tickets h where h.exam_id = p.exam_id and h.student_id = x.student_id)
                """, UUID.class, examId)) {
            if (requireNoDues && finance.hasOverdueDues(student)) {
                withheld++;
                continue;
            }
            String no = sequences.format("HT" + year + "-", 6, sequences.next("hall_ticket." + year));
            jdbc.update("insert into hall_tickets (id, exam_id, student_id, ticket_no, issued_at, issued_by) values (?,?,?,?, now(), ?)",
                    UUID.randomUUID(), examId, student, no, ctx.userId());
            issued++;
            jdbc.queryForList("select user_id from students where id = ? and user_id is not null", UUID.class, student).forEach(notify::add);
        }
        setStatus(examId, "HALL_TICKETS_ISSUED");
        audit.record("exam.hall_tickets", "Exam", examId, issued + " issued" + (withheld > 0 ? ", " + withheld + " withheld for overdue fees" : ""));
        notifications.notifyAll(notify, "exams", "Hall ticket issued: " + e.get("name"), null, "/hall-tickets");
        return detail(examId);
    }

    public ExamDetail openMarksEntry(UUID examId) {
        currentUser.require("exams.manage");
        Map<String, Object> e = lockExam(examId);
        requireStatus(e, "HALL_TICKETS_ISSUED");
        jdbc.update("update exam_papers set status = 'MARKS_ENTRY', updated_at = now() where exam_id = ? and status = 'SCHEDULED'", examId);
        setStatus(examId, "MARKS_ENTRY");
        List<UUID> teachers = jdbc.queryForList("""
                select distinct st.user_id from exam_papers p join course_offerings o on o.id = p.offering_id join staff st on st.id = o.staff_id
                where p.exam_id = ? and st.user_id is not null
                """, UUID.class, examId);
        notifications.notifyAll(teachers, "exams", "Marks entry open: " + e.get("name"), null, "/marks");
        audit.record("exam.marks_open", "Exam", examId, "Marks entry opened");
        return detail(examId);
    }

    public ExamDetail close(UUID examId) {
        currentUser.require("exams.manage");
        requireStatus(lockExam(examId), "PUBLISHED");
        setStatus(examId, "CLOSED");
        audit.record("exam.close", "Exam", examId, "Closed");
        return detail(examId);
    }

    // ================================================================== hall tickets (students)

    @Transactional(readOnly = true)
    public List<HallTicketView> myHallTickets() {
        UUID userId = currentUser.id();
        UUID student = jdbc.queryForList("select id from students where user_id = ?", UUID.class, userId).stream().findFirst()
                .orElseThrow(() -> ApiException.forbidden("Only students have hall tickets"));
        return hallTickets(student);
    }

    @Transactional(readOnly = true)
    public List<HallTicketView> hallTickets(UUID studentId) {
        String college = jdbc.queryForObject("select name from colleges order by created_at limit 1", String.class);
        boolean dues = finance.hasOverdueDues(studentId);
        List<HallTicketView> out = new ArrayList<>();
        jdbc.query("""
                select h.id, h.ticket_no, e.id, e.name, t.name, s.full_name, s.roll_no, p.code || ' ' || b.name, h.issued_at
                from hall_tickets h join exams e on e.id = h.exam_id join terms t on t.id = e.term_id join students s on s.id = h.student_id
                join batches b on b.id = s.batch_id join programs p on p.id = b.program_id
                where h.student_id = ? and h.revoked_at is null and e.status <> 'CLOSED' order by h.issued_at desc
                """, rs -> {
            UUID examId = (UUID) rs.getObject(3);
            List<HallTicketPaper> papers = jdbc.query("""
                    select sub.code, sub.name, p.exam_date, p.start_time, p.duration_min, r.code from exam_eligibility x
                    join exam_papers p on p.id = x.paper_id join subjects sub on sub.id = p.subject_id left join rooms r on r.id = p.room_id
                    where p.exam_id = ? and x.student_id = ? and x.eligible order by p.exam_date, p.start_time
                    """, (r2, i) -> new HallTicketPaper(r2.getString(1), r2.getString(2), r2.getDate(3) == null ? null : r2.getDate(3).toLocalDate(),
                    r2.getTime(4) == null ? null : r2.getTime(4).toLocalTime(), r2.getInt(5), r2.getString(6)), examId, studentId);
            List<String> barred = jdbc.queryForList("""
                    select sub.code from exam_eligibility x join exam_papers p on p.id = x.paper_id join subjects sub on sub.id = p.subject_id
                    where p.exam_id = ? and x.student_id = ? and not x.eligible order by sub.code
                    """, String.class, examId, studentId);
            out.add(new HallTicketView((UUID) rs.getObject(1), rs.getString(2), examId, rs.getString(4), rs.getString(5), rs.getString(6),
                    rs.getString(7), rs.getString(8), rs.getTimestamp(9).toInstant(), papers, barred, dues, college));
        }, studentId);
        return out;
    }

    // ================================================================== helpers

    Map<String, Object> lockExam(UUID id) {
        return jdbc.queryForList("select id, term_id, name, exam_type, status, min_attendance, grade_rule_id, result_version, published_at, revaluation_days, counts_for_credits from exams where id = ? for update", id)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Exam"));
    }

    void setStatus(UUID examId, String status) {
        jdbc.update("update exams set status = ?, updated_at = now(), version = version + 1 where id = ?", status, examId);
    }

    static void requireStatus(Map<String, Object> exam, String status) {
        if (!status.equals(exam.get("status"))) {
            throw ApiException.rule("invalid_state", "The exam is " + String.valueOf(exam.get("status")).toLowerCase().replace('_', ' ')
                    + "; this step needs it to be " + status.toLowerCase().replace('_', ' '));
        }
    }
}
