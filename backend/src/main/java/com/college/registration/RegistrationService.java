package com.college.registration;

import com.college.curriculum.CurriculumService;
import com.college.notifications.NotificationService;
import com.college.organization.OrganizationService;
import com.college.organization.Term;
import com.college.registration.RegistrationDtos.*;
import com.college.shared.audit.AuditService;
import com.college.shared.config.AppProperties;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Subject registration for a term: core subjects of the student's curriculum term are always included; students pick
 * one subject per elective group, subject to prerequisites (passed results), elective capacity and the window's credit
 * limits; the adviser or HOD approves. Approved elective registrations become the attendance roster of that offering.
 */
@Service
@Transactional
public class RegistrationService {

    private final SubjectRegistrationRepository registrations;
    private final StudentRepository students;
    private final StudentAccess studentAccess;
    private final CurriculumService curricula;
    private final OrganizationService org;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final NotificationService notifications;
    private final Lookups lookups;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public RegistrationService(SubjectRegistrationRepository registrations, StudentRepository students, StudentAccess studentAccess,
                               CurriculumService curricula, OrganizationService org, CurrentUser currentUser, AuditService audit,
                               NotificationService notifications, Lookups lookups, JdbcTemplate jdbc, AppProperties props) {
        this.registrations = registrations;
        this.students = students;
        this.studentAccess = studentAccess;
        this.curricula = curricula;
        this.org = org;
        this.currentUser = currentUser;
        this.audit = audit;
        this.notifications = notifications;
        this.lookups = lookups;
        this.jdbc = jdbc;
        this.props = props;
    }

    // ================================================================== windows

    @Transactional(readOnly = true)
    public List<WindowView> windows(UUID termId) {
        currentUser.get();
        return jdbc.query("""
                select w.id, w.term_id, t.name, w.batch_id, p.code || ' ' || b.name, w.opens_at, w.closes_at, w.min_credits, w.max_credits, w.version
                from registration_windows w join terms t on t.id = w.term_id join batches b on b.id = w.batch_id join programs p on p.id = b.program_id
                where (cast(? as uuid) is null or w.term_id = ?) order by w.opens_at desc
                """, (rs, i) -> window(rs), termId, termId);
    }

    public WindowView saveWindow(UUID id, WindowInput in) {
        AuthContext ctx = currentUser.get();
        UUID dept = jdbc.queryForList("select p.department_id from batches b join programs p on p.id = b.program_id where b.id = ?",
                UUID.class, in.batchId()).stream().findFirst().orElseThrow(() -> ApiException.notFound("Batch"));
        if (!ctx.hasInDepartment("registration.manage", dept)) throw ApiException.forbidden("Only the department can manage registration windows");
        if (!in.closesAt().isAfter(in.opensAt())) throw ApiException.badRequest("invalid_dates", "The window must close after it opens");
        if (in.maxCredits().compareTo(in.minCredits()) < 0) throw ApiException.badRequest("invalid_credits", "Maximum credits must not be below the minimum");
        if (id == null) {
            id = UUID.randomUUID();
            try {
                jdbc.update("""
                        insert into registration_windows (id, term_id, batch_id, opens_at, closes_at, min_credits, max_credits, created_by, created_at, updated_at)
                        values (?,?,?,?,?,?,?,?, now(), now())
                        """, id, in.termId(), in.batchId(), Timestamp.from(in.opensAt()), Timestamp.from(in.closesAt()), in.minCredits(), in.maxCredits(), ctx.userId());
            } catch (org.springframework.dao.DuplicateKeyException e) {
                throw ApiException.conflict("window_exists", "This batch already has a registration window for the term");
            }
        } else {
            int n = jdbc.update("""
                    update registration_windows set opens_at = ?, closes_at = ?, min_credits = ?, max_credits = ?, updated_at = now(), version = version + 1
                    where id = ?
                    """, Timestamp.from(in.opensAt()), Timestamp.from(in.closesAt()), in.minCredits(), in.maxCredits(), id);
            if (n == 0) throw ApiException.notFound("Registration window");
        }
        audit.record("registration.window_save", "RegistrationWindow", id, in.opensAt() + " – " + in.closesAt());
        UUID finalId = id;
        return windows(in.termId()).stream().filter(w -> w.id().equals(finalId)).findFirst().orElseThrow();
    }

    // ================================================================== student self-service

    @Transactional(readOnly = true)
    public MyRegistration mine() {
        return build(me(), null);
    }

    public MyRegistration select(UUID subjectId) {
        Student s = me();
        Context c = context(s, true);
        SubjectOption opt = c.options.get(subjectId);
        if (opt == null) throw ApiException.badRequest("not_in_curriculum", "This subject is not offered to you this semester");
        if (!opt.prerequisitesMet()) throw ApiException.rule("prerequisites_not_met", "Pass the prerequisite subjects first");
        List<SubjectRegistration> live = registrations.findLive(s.getId(), c.term.getId());
        if (live.stream().anyMatch(r -> !"SELECTED".equals(r.getStatus()))) {
            throw ApiException.rule("already_submitted", "Your registration is submitted; ask your adviser to return it to make changes");
        }
        if (live.stream().anyMatch(r -> r.getSubjectId().equals(subjectId))) return build(s, null);
        if ("ELECTIVE".equals(opt.category())) {
            // One subject per elective group: replace the earlier choice in the same group.
            for (SubjectRegistration r : live) {
                SubjectOption other = c.options.get(r.getSubjectId());
                if (other != null && Objects.equals(other.electiveGroup(), opt.electiveGroup()) && "ELECTIVE".equals(other.category())) {
                    r.setStatus("DROPPED");
                    registrations.save(r);
                }
            }
            registrations.flush();
            if (opt.offeringId() == null) throw ApiException.rule("not_offered", "This elective is not offered to your section this term");
            if (opt.capacity() != null) {
                // Lock the offering so two students cannot take the last seat at the same time.
                jdbc.query("select id from course_offerings where id = ? for update", rs -> {
                }, opt.offeringId());
                if (registrations.countLiveForOffering(opt.offeringId()) >= opt.capacity()) {
                    throw ApiException.conflict("elective_full", "This elective is full");
                }
            }
        }
        insert(s, c.term.getId(), opt, "SELECTED");
        return build(s, null);
    }

    public MyRegistration unselect(UUID subjectId) {
        Student s = me();
        Context c = context(s, true);
        SubjectRegistration r = registrations.findLive(s.getId(), c.term.getId()).stream().filter(x -> x.getSubjectId().equals(subjectId))
                .findFirst().orElseThrow(() -> ApiException.notFound("Registration"));
        if (!"SELECTED".equals(r.getStatus())) throw ApiException.rule("already_submitted", "Submitted registrations cannot be changed");
        if (!"ELECTIVE".equals(r.getCategory())) throw ApiException.rule("core_subject", "Core subjects cannot be removed");
        r.setStatus("DROPPED");
        registrations.save(r);
        return build(s, null);
    }

    public MyRegistration submit() {
        Student s = me();
        Context c = context(s, true);
        List<SubjectRegistration> live = registrations.findLive(s.getId(), c.term.getId());
        if (live.stream().anyMatch(r -> !"SELECTED".equals(r.getStatus()))) throw ApiException.rule("already_submitted", "Already submitted");
        Set<UUID> have = live.stream().map(SubjectRegistration::getSubjectId).collect(Collectors.toSet());
        for (SubjectOption o : c.options.values()) {
            if (!"ELECTIVE".equals(o.category()) && !have.contains(o.subjectId())) {
                insert(s, c.term.getId(), o, "SELECTED");
                have.add(o.subjectId());
            }
        }
        registrations.flush();
        List<String> problems = problems(s, c, registrations.findLive(s.getId(), c.term.getId()));
        if (!problems.isEmpty()) throw ApiException.rule("registration_incomplete", String.join("; ", problems));
        for (SubjectRegistration r : registrations.findLive(s.getId(), c.term.getId())) {
            r.setStatus("SUBMITTED");
            r.setDecisionNote(null);
            registrations.save(r);
        }
        audit.record("registration.submit", "Student", s.getId(), c.term.getName());
        List<UUID> approvers = jdbc.queryForList("""
                select st.user_id from adviser_assignments a join staff st on st.id = a.staff_id where a.student_id = ? and a.active and st.user_id is not null
                """, UUID.class, s.getId());
        if (approvers.isEmpty()) {
            notifications.notifyRole("HOD", studentAccess.departmentOf(s), "registration", "Registration to approve: " + s.getFullName(),
                    c.term.getName(), "/registrations");
        } else {
            notifications.notifyAll(approvers, "registration", "Registration to approve: " + s.getFullName(), c.term.getName(), "/registrations");
        }
        return build(s, null);
    }

    // ================================================================== approval

    @Transactional(readOnly = true)
    public List<PendingStudent> pending() {
        AuthContext ctx = currentUser.get();
        Set<UUID> scope = ctx.departmentScope("registration.approve");
        return jdbc.query("""
                select s.id, s.roll_no, s.full_name, coalesce(p.code || ' ' || b.name || ' · ' || sec.name, '-'), r.term_id, t.name,
                       count(*), sum(r.credits), max(r.updated_at)
                from subject_registrations r join students s on s.id = r.student_id join terms t on t.id = r.term_id
                join batches b on b.id = s.batch_id join programs p on p.id = b.program_id left join sections sec on sec.id = s.section_id
                where r.status = 'SUBMITTED' and (
                    exists (select 1 from adviser_assignments a join staff st on st.id = a.staff_id where a.student_id = s.id and a.active and st.user_id = ?)
                    or (? and (cast(? as uuid[]) is null or p.department_id = any(cast(? as uuid[])))))
                group by s.id, s.roll_no, s.full_name, p.code, b.name, sec.name, r.term_id, t.name order by max(r.updated_at)
                """, (rs, i) -> new PendingStudent((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), (UUID) rs.getObject(5),
                rs.getString(6), rs.getInt(7), rs.getBigDecimal(8), rs.getTimestamp(9).toInstant()),
                ctx.userId(), ctx.has("registration.approve"), scope == null ? null : scope.toArray(new UUID[0]), scope == null ? null : scope.toArray(new UUID[0]));
    }

    @Transactional(readOnly = true)
    public MyRegistration forStudent(UUID studentId, UUID termId) {
        Student s = students.findById(studentId).orElseThrow(() -> ApiException.notFound("Student"));
        AuthContext ctx = currentUser.get();
        if (studentAccess.level(ctx, s) == StudentAccess.Level.NONE) throw ApiException.notFound("Student");
        return build(s, termId);
    }

    public MyRegistration decide(UUID studentId, DecisionInput in) {
        AuthContext ctx = currentUser.get();
        Student s = students.findById(studentId).orElseThrow(() -> ApiException.notFound("Student"));
        boolean adviser = studentAccess.advises(ctx.userId(), studentId);
        if (!adviser && !ctx.hasInDepartment("registration.approve", studentAccess.departmentOf(s))) {
            throw ApiException.forbidden("Only the student's adviser or HOD can decide this registration");
        }
        if (ctx.userId().equals(s.getUserId())) throw ApiException.forbidden("You cannot approve your own registration");
        jdbc.query("select id from students where id = ? for update", rs -> {
        }, studentId);
        List<SubjectRegistration> submitted = registrations.findLive(studentId, in.termId()).stream()
                .filter(r -> "SUBMITTED".equals(r.getStatus())).toList();
        if (submitted.isEmpty()) throw ApiException.conflict("nothing_to_decide", "No submitted registration is waiting");
        boolean approve = "APPROVE".equals(in.action());
        if (!approve && (in.note() == null || in.note().isBlank())) throw ApiException.badRequest("note_required", "Tell the student what to change");
        for (SubjectRegistration r : submitted) {
            r.setStatus(approve ? "APPROVED" : "SELECTED");
            r.setDecidedBy(ctx.userId());
            r.setDecidedAt(Instant.now());
            r.setDecisionNote(in.note() == null ? null : in.note().trim());
            registrations.save(r);
        }
        audit.record(approve ? "registration.approve" : "registration.return", "Student", studentId,
                submitted.size() + " subject(s)" + (in.note() == null ? "" : ": " + in.note()));
        if (s.getUserId() != null) {
            notifications.notify(s.getUserId(), "registration", approve ? "Registration approved" : "Registration returned for changes",
                    in.note(), "/registration");
        }
        return build(s, in.termId());
    }

    // ================================================================== degree progress

    @Transactional(readOnly = true)
    public DegreeProgress progress(UUID studentId) {
        AuthContext ctx = currentUser.get();
        Student s = studentId == null ? me() : students.findById(studentId).orElseThrow(() -> ApiException.notFound("Student"));
        if (!studentAccess.canViewArea(ctx, s, "results")) throw ApiException.notFound("Student");
        UUID cv = curricula.versionForBatch(s.getBatchId());
        Map<String, BigDecimal[]> byCat = new LinkedHashMap<>();
        BigDecimal required = BigDecimal.ZERO;
        String title = null;
        if (cv != null) {
            title = jdbc.queryForObject("select title || ' (v' || version_no || ')' from curriculum_versions where id = ?", String.class, cv);
            jdbc.query("""
                    select category, sum(credits) from curriculum_subjects where curriculum_version_id = ? and category <> 'ELECTIVE' group by category
                    """, rs -> {
                byCat.put(rs.getString(1), new BigDecimal[]{rs.getBigDecimal(2), BigDecimal.ZERO});
            }, cv);
            BigDecimal elect = jdbc.queryForObject("""
                    select coalesce(sum(m), 0) from (select max(credits) m from curriculum_subjects where curriculum_version_id = ?
                    and category = 'ELECTIVE' group by term_no, elective_group) g
                    """, BigDecimal.class, cv);
            if (elect != null && elect.signum() > 0) byCat.put("ELECTIVE", new BigDecimal[]{elect, BigDecimal.ZERO});
            for (BigDecimal[] v : byCat.values()) required = required.add(v[0]);
            // The curriculum's stated graduation requirement wins when later semesters are not entered yet.
            BigDecimal min = jdbc.queryForObject("select min_credits from curriculum_versions where id = ?", BigDecimal.class, cv);
            if (min != null && min.compareTo(required) > 0) required = min;
        }
        // Earned: the best passing current result per subject in credit-bearing exams.
        BigDecimal earned = BigDecimal.ZERO;
        BigDecimal weighted = BigDecimal.ZERO;
        BigDecimal gradedCredits = BigDecimal.ZERO;
        for (Map<String, Object> row : jdbc.queryForList("""
                select distinct on (r.subject_id) r.subject_id, r.credits, r.grade_point, r.passed,
                       coalesce((select cs.category from curriculum_subjects cs where cs.curriculum_version_id = ? and cs.subject_id = r.subject_id), 'CORE') category
                from exam_results r join exams e on e.id = r.exam_id
                where r.student_id = ? and r.current and e.counts_for_credits
                order by r.subject_id, r.passed desc, r.grade_point desc
                """, cv, s.getId())) {
            BigDecimal credits = (BigDecimal) row.get("credits");
            if (Boolean.TRUE.equals(row.get("passed"))) {
                earned = earned.add(credits);
                byCat.computeIfAbsent((String) row.get("category"), k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO})[1] =
                        byCat.get((String) row.get("category"))[1].add(credits);
                weighted = weighted.add(credits.multiply((BigDecimal) row.get("grade_point")));
                gradedCredits = gradedCredits.add(credits);
            }
        }
        BigDecimal registered = jdbc.queryForObject("""
                select coalesce(sum(credits), 0) from subject_registrations where student_id = ? and status = 'APPROVED'
                  and subject_id not in (select r.subject_id from exam_results r join exams e on e.id = r.exam_id
                                         where r.student_id = ? and r.current and r.passed and e.counts_for_credits)
                """, BigDecimal.class, s.getId(), s.getId());
        List<Backlog> backlogs = jdbc.query("""
                select r.subject_id, sub.code, sub.name, r.grade from exam_results r join exams e on e.id = r.exam_id join subjects sub on sub.id = r.subject_id
                where r.student_id = ? and r.current and e.counts_for_credits and not r.passed
                  and not exists (select 1 from exam_results r2 join exams e2 on e2.id = r2.exam_id
                                  where r2.student_id = r.student_id and r2.subject_id = r.subject_id and r2.current and r2.passed and e2.counts_for_credits)
                order by sub.code
                """, (rs, i) -> new Backlog((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4)), s.getId());
        List<Backlog> distinct = new ArrayList<>(backlogs.stream().collect(Collectors.toMap(Backlog::subjectId, b -> b, (a, b) -> a, LinkedHashMap::new)).values());
        double pct = required.signum() == 0 ? 0 : earned.multiply(BigDecimal.valueOf(100)).divide(required, 1, RoundingMode.HALF_UP).doubleValue();
        BigDecimal cgpa = gradedCredits.signum() == 0 ? null : weighted.divide(gradedCredits, 2, RoundingMode.HALF_UP);
        return new DegreeProgress(s.getId(), s.getFullName(), title, required, earned, registered == null ? BigDecimal.ZERO : registered,
                Math.min(pct, 100), byCat.entrySet().stream().map(e -> new CategoryProgress(e.getKey(), e.getValue()[0], e.getValue()[1])).toList(),
                distinct, cgpa);
    }

    // ================================================================== internals

    private record Context(Term term, UUID curriculumId, int termNo, WindowView window, Map<UUID, SubjectOption> options) {
    }

    private Context context(Student s, boolean requireOpenWindow) {
        LocalDate today = LocalDate.now(props.zone());
        Term term = org.currentTerm(today);
        UUID cv = curricula.versionForBatch(s.getBatchId());
        int termNo = s.getCurrentTermNo();
        WindowView w = jdbc.query("""
                select w.id, w.term_id, t.name, w.batch_id, p.code || ' ' || b.name, w.opens_at, w.closes_at, w.min_credits, w.max_credits, w.version
                from registration_windows w join terms t on t.id = w.term_id join batches b on b.id = w.batch_id join programs p on p.id = b.program_id
                where w.term_id = ? and w.batch_id = ?
                """, (rs, i) -> window(rs), term.getId(), s.getBatchId()).stream().findFirst().orElse(null);
        if (requireOpenWindow) {
            if (cv == null) throw ApiException.rule("no_curriculum", "Your batch has no approved curriculum yet");
            if (w == null || !w.open()) throw ApiException.rule("window_closed", "Registration is not open for your batch");
        }
        Map<UUID, SubjectOption> options = new LinkedHashMap<>();
        if (cv != null) {
            Set<UUID> passed = new HashSet<>(jdbc.queryForList("""
                    select distinct r.subject_id from exam_results r join exams e on e.id = r.exam_id
                    where r.student_id = ? and r.current and r.passed and e.counts_for_credits
                    """, UUID.class, s.getId()));
            Map<UUID, SubjectRegistration> mine = registrations.findLive(s.getId(), term.getId()).stream()
                    .collect(Collectors.toMap(SubjectRegistration::getSubjectId, r -> r, (a, b) -> a));
            jdbc.query("""
                    select cs.id, cs.subject_id, sub.code, sub.name, cs.category, cs.credits, cs.elective_group,
                           (select o.id from course_offerings o where o.term_id = ? and o.subject_id = cs.subject_id and o.section_id = ? and o.status = 'ACTIVE' limit 1) offering
                    from curriculum_subjects cs join subjects sub on sub.id = cs.subject_id
                    where cs.curriculum_version_id = ? and cs.term_no = ? order by cs.category, cs.elective_group nulls first, sub.code
                    """, rs -> {
                UUID csId = (UUID) rs.getObject(1);
                UUID subjectId = (UUID) rs.getObject(2);
                UUID offering = (UUID) rs.getObject(8);
                List<Prerequisite> pre = jdbc.query("""
                        select p.prerequisite_subject_id, s.code from curriculum_prerequisites p join subjects s on s.id = p.prerequisite_subject_id
                        where p.curriculum_subject_id = ?
                        """, (r2, j) -> new Prerequisite((UUID) r2.getObject(1), r2.getString(2), passed.contains((UUID) r2.getObject(1))), csId);
                Integer capacity = offering == null ? null : jdbc.queryForObject("select capacity from course_offerings where id = ?", Integer.class, offering);
                long taken = offering == null ? 0 : registrations.countLiveForOffering(offering);
                SubjectRegistration reg = mine.get(subjectId);
                options.put(subjectId, new SubjectOption(subjectId, rs.getString(3), rs.getString(4), rs.getString(5), rs.getBigDecimal(6),
                        rs.getString(7), offering, capacity, taken, pre, pre.stream().allMatch(Prerequisite::satisfied),
                        reg == null ? null : reg.getStatus(), reg == null ? null : reg.getId()));
            }, term.getId(), s.getSectionId(), cv, termNo);
        }
        return new Context(term, cv, termNo, w, options);
    }

    private MyRegistration build(Student s, UUID termId) {
        Context c;
        try {
            c = context(s, false);
        } catch (ApiException e) {
            return new MyRegistration(s.getId(), s.getFullName(), null, null, s.getCurrentTermNo(), null, null, null, List.of(),
                    BigDecimal.ZERO, "NOT_OPEN", null, List.of(e.getMessage()));
        }
        if (termId != null && !termId.equals(c.term.getId())) {
            // A past term: show the registrations only.
            return new MyRegistration(s.getId(), s.getFullName(), termId, null, s.getCurrentTermNo(), c.curriculumId, null, null,
                    List.of(), BigDecimal.ZERO, "HISTORY", null, List.of());
        }
        List<SubjectRegistration> live = registrations.findLive(s.getId(), c.term.getId());
        BigDecimal credits = live.stream().map(SubjectRegistration::getCredits).reduce(BigDecimal.ZERO, BigDecimal::add);
        Set<String> statuses = live.stream().map(SubjectRegistration::getStatus).collect(Collectors.toSet());
        String overall = live.isEmpty() ? (c.window != null && c.window.open() ? "NOT_STARTED" : "NOT_OPEN")
                : statuses.contains("APPROVED") ? "APPROVED" : statuses.contains("SUBMITTED") ? "SUBMITTED" : "IN_PROGRESS";
        String note = live.stream().map(SubjectRegistration::getDecisionNote).filter(Objects::nonNull).findFirst().orElse(null);
        String title = c.curriculumId == null ? null
                : jdbc.queryForObject("select title || ' (v' || version_no || ')' from curriculum_versions where id = ?", String.class, c.curriculumId);
        List<String> problems = "IN_PROGRESS".equals(overall) || "NOT_STARTED".equals(overall) ? problems(s, c, live) : List.of();
        if (c.curriculumId == null) problems = List.of("Your batch has no approved curriculum yet");
        return new MyRegistration(s.getId(), s.getFullName(), c.term.getId(), c.term.getName(), c.termNo, c.curriculumId, title,
                c.window, List.copyOf(c.options.values()), credits, overall, note, problems);
    }

    /** What still prevents submission: unchosen elective groups, credit limits, unmet prerequisites. */
    private List<String> problems(Student s, Context c, List<SubjectRegistration> live) {
        List<String> out = new ArrayList<>();
        Set<UUID> have = live.stream().map(SubjectRegistration::getSubjectId).collect(Collectors.toSet());
        Map<String, Boolean> groups = new LinkedHashMap<>();
        BigDecimal credits = BigDecimal.ZERO;
        for (SubjectOption o : c.options.values()) {
            if ("ELECTIVE".equals(o.category())) {
                groups.merge(o.electiveGroup(), have.contains(o.subjectId()), Boolean::logicalOr);
                if (have.contains(o.subjectId())) credits = credits.add(o.credits());
            } else {
                credits = credits.add(o.credits());
                if (!o.prerequisitesMet()) out.add(o.code() + ": prerequisites not passed");
            }
        }
        groups.forEach((g, chosen) -> {
            if (!chosen) out.add("Choose one elective in group " + g);
        });
        if (c.window != null) {
            if (credits.compareTo(c.window.minCredits()) < 0) out.add("At least " + c.window.minCredits() + " credits are required (" + credits + " selected)");
            if (credits.compareTo(c.window.maxCredits()) > 0) out.add("At most " + c.window.maxCredits() + " credits are allowed (" + credits + " selected)");
        }
        return out;
    }

    private void insert(Student s, UUID termId, SubjectOption o, String status) {
        SubjectRegistration r = new SubjectRegistration();
        r.setStudentId(s.getId());
        r.setTermId(termId);
        r.setSubjectId(o.subjectId());
        r.setOfferingId(o.offeringId());
        r.setCategory(o.category());
        r.setCredits(o.credits());
        r.setStatus(status);
        try {
            registrations.saveAndFlush(r);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw ApiException.conflict("already_registered", "You already registered for this subject");
        }
    }

    private Student me() {
        UUID userId = currentUser.id();
        return students.findByUserId(userId).orElseThrow(() -> ApiException.forbidden("Only students register for subjects"));
    }

    private WindowView window(java.sql.ResultSet rs) throws java.sql.SQLException {
        Instant opens = rs.getTimestamp(6).toInstant();
        Instant closes = rs.getTimestamp(7).toInstant();
        Instant now = Instant.now();
        return new WindowView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), (UUID) rs.getObject(4), rs.getString(5),
                opens, closes, rs.getBigDecimal(8), rs.getBigDecimal(9), !now.isBefore(opens) && now.isBefore(closes), rs.getLong(10));
    }
}
