package com.college.demo;

import com.college.curriculum.CurriculumDtos.CompleteInput;
import com.college.curriculum.CurriculumDtos.LessonPlanInput;
import com.college.curriculum.CurriculumService;
import com.college.exams.ExamDtos.*;
import com.college.exams.ExamService;
import com.college.exams.MarksService;
import com.college.finance.FeeService;
import com.college.finance.FinanceDtos.*;
import com.college.finance.PaymentService;
import com.college.finance.ScholarshipService;
import com.college.materials.LearningDtos.AssignmentInput;
import com.college.materials.LearningDtos.MaterialInput;
import com.college.materials.LearningService;
import com.college.shared.security.AppUserDetails;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Phase 3 synthetic data, created through the real services as the responsible demo users: an approved CSE
 * curriculum mapped to first year (with an open-elective group), lesson plans, a material and an assignment, a fully
 * run and published internal exam, a scheduled end-semester exam, a fee plan with dues and some payments, a
 * scholarship scheme with an application, and an open registration window.
 */
@Component
public class Phase3Seed implements DemoSeedStep {

    private final CurriculumService curricula;
    private final LearningService learning;
    private final ExamService exams;
    private final MarksService marks;
    private final FeeService fees;
    private final PaymentService payments;
    private final ScholarshipService scholarships;

    public Phase3Seed(CurriculumService curricula, LearningService learning, ExamService exams, MarksService marks, FeeService fees,
                      PaymentService payments, ScholarshipService scholarships) {
        this.curricula = curricula;
        this.learning = learning;
        this.exams = exams;
        this.marks = marks;
        this.fees = fees;
        this.payments = payments;
        this.scholarships = scholarships;
    }

    @Override
    public String name() {
        return "phase3-academics-finance";
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public void apply(SeedSupport s) {
        JdbcTemplate jdbc = s.jdbc();
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        try {
            UUID term = jdbc.queryForList("select id from terms where status = 'ACTIVE' order by start_date limit 1", UUID.class).stream().findFirst().orElse(null);
            UUID batch = jdbc.queryForObject("""
                    select b.id from batches b join programs p on p.id = b.program_id where p.code = 'BTECH-CSE' order by b.start_year desc limit 1
                    """, UUID.class);
            UUID program = jdbc.queryForObject("select id from programs where code = 'BTECH-CSE'", UUID.class);
            curriculum(s, program, batch);
            if (term != null) {
                lessonsAndMaterials(s, term);
                internalExam(s, term);
                semesterExam(s, term);
                electivesAndRegistration(s, term, batch);
            }
            finance(s, batch);
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    // ------------------------------------------------------------------ curriculum

    private void curriculum(SeedSupport s, UUID program, UUID batch) {
        JdbcTemplate jdbc = s.jdbc();
        UUID cse = s.dept("CSE");
        Object[][] extra = {
                {"CS201", "Data Structures", "THEORY"}, {"CS202", "Computer Organisation", "THEORY"}, {"MA201", "Discrete Mathematics", "THEORY"},
                {"CS203", "Data Structures Lab", "LAB"}, {"OE101", "Communication Skills", "ELECTIVE"}, {"OE102", "Environmental Studies", "ELECTIVE"},
                {"OE201", "Introduction to Economics", "ELECTIVE"}, {"OE202", "Psychology of Learning", "ELECTIVE"}};
        for (Object[] x : extra) {
            jdbc.update("""
                    insert into subjects (id, department_id, code, name, credits, subject_type, weekly_hours, active, created_at, updated_at)
                    values (?,?,?,?,?,?, 3, true, now(), now()) on conflict (code) do nothing
                    """, UUID.randomUUID(), cse, x[0], x[1], "ELECTIVE".equals(x[2]) ? new BigDecimal("2") : new BigDecimal("4"), x[2]);
        }
        UUID v = UUID.randomUUID();
        jdbc.update("""
                insert into curriculum_versions (id, program_id, version_no, title, status, effective_from_year, min_credits, notes, created_by,
                                                 approved_at, created_at, updated_at)
                values (?,?, 1, 'B.Tech CSE curriculum 2025', 'APPROVED', 2025, 160, 'Synthetic demo curriculum', ?, now(), now(), now())
                """, v, program, s.userByEmail("hod.cse"));
        Object[][] rows = {
                {"CS101", 1, "CORE", "4", null, null}, {"CS102", 1, "CORE", "4", null, null}, {"MA101", 1, "CORE", "4", null, null},
                {"CS103", 1, "LAB", "2", null, null}, {"OE101", 1, "ELECTIVE", "2", "Open elective 1", null}, {"OE102", 1, "ELECTIVE", "2", "Open elective 1", null},
                {"CS201", 2, "CORE", "4", null, "CS101"}, {"CS202", 2, "CORE", "4", null, "CS102"}, {"MA201", 2, "CORE", "4", null, "MA101"},
                {"CS203", 2, "LAB", "2", null, "CS101"}, {"OE201", 2, "ELECTIVE", "2", "Open elective 2", null}, {"OE202", 2, "ELECTIVE", "2", "Open elective 2", null}};
        for (Object[] r : rows) {
            UUID cs = UUID.randomUUID();
            UUID subject = jdbc.queryForObject("select id from subjects where code = ?", UUID.class, r[0]);
            jdbc.update("""
                    insert into curriculum_subjects (id, curriculum_version_id, subject_id, term_no, category, credits, elective_group, created_at)
                    values (?,?,?,?,?,?,?, now())
                    """, cs, v, subject, r[1], r[2], new BigDecimal((String) r[3]), r[4]);
            if (r[5] != null) {
                jdbc.update("insert into curriculum_prerequisites (curriculum_subject_id, prerequisite_subject_id) values (?, (select id from subjects where code = ?))",
                        cs, r[5]);
            }
            jdbc.update("insert into course_outcomes (id, curriculum_subject_id, code, description, created_at) values (?,?, 'CO1', ?, now())",
                    UUID.randomUUID(), cs, "Explain the core concepts of " + jdbc.queryForObject("select name from subjects where id = ?", String.class, subject));
        }
        jdbc.update("""
                insert into batch_curricula (id, batch_id, curriculum_version_id, from_date, reason, mapped_by, created_at)
                values (?,?,?,?, 'Initial mapping', ?, now())
                """, UUID.randomUUID(), batch, v, s.today().minusMonths(4), s.userByEmail("admin"));
        // A draft revision waiting to be submitted, so the proposal workflow has something to show.
        UUID draft = UUID.randomUUID();
        jdbc.update("""
                insert into curriculum_versions (id, program_id, version_no, title, status, effective_from_year, min_credits, based_on_id, created_by, created_at, updated_at)
                values (?,?, 2, 'B.Tech CSE curriculum 2027 (proposal)', 'DRAFT', 2027, 160, ?, ?, now(), now())
                """, draft, program, v, s.userByEmail("hod.cse"));
        jdbc.update("""
                insert into curriculum_subjects (id, curriculum_version_id, subject_id, term_no, category, credits, elective_group, created_at)
                select gen_random_uuid(), ?, subject_id, term_no, category, credits, elective_group, now() from curriculum_subjects where curriculum_version_id = ?
                """, draft, v);
    }

    // ------------------------------------------------------------------ lessons, materials, assignment

    private void lessonsAndMaterials(SeedSupport s, UUID term) {
        JdbcTemplate jdbc = s.jdbc();
        UUID offering = offering(jdbc, term, "CS101", "A");
        if (offering == null) return;
        as(s, "anita.rao", () -> {
            String[] topics = {"Introduction to programming and algorithms", "Variables, data types and operators", "Control flow: if, switch, loops",
                    "Functions and recursion", "Arrays and strings", "Pointers", "Structures and files"};
            for (int i = 0; i < topics.length; i++) {
                var lp = curricula.saveLesson(null, new LessonPlanInput(offering, i / 2 + 1, topics[i], s.today().minusDays(28 - i * 7L),
                        new BigDecimal("3"), "CO1", null));
                if (i < 4) curricula.completeLesson(lp.id(), new CompleteInput("DONE", s.today().minusDays(27 - i * 7L), null));
            }
            learning.saveMaterial(null, new MaterialInput(offering, "Unit 1 notes: algorithms and flowcharts", "Read before the first lab.", "NOTE", null, 1, true, null));
            learning.saveMaterial(null, new MaterialInput(offering, "C reference (cppreference.com)", null, "LINK", "https://en.cppreference.com/w/c", 1, true, null));
            var a = learning.saveAssignment(null, new AssignmentInput(offering, "Assignment 1: loops and functions",
                    "Write programs for the five exercises in the attached sheet. Submit source code as text or files.",
                    Instant.now().plus(5, ChronoUnit.DAYS), Instant.now().plus(7, ChronoUnit.DAYS), new BigDecimal("20")));
            learning.setAssignmentStatus(a.id(), "PUBLISHED");
            return null;
        });
    }

    // ------------------------------------------------------------------ exams

    private void internalExam(SeedSupport s, UUID term) {
        JdbcTemplate jdbc = s.jdbc();
        ExamDetail d = as(s, "exams", () -> exams.create(new ExamInput(term, "Internal Assessment 1", "INTERNAL", null, null, 7)));
        UUID examId = d.summary().id();
        as(s, "exams", () -> exams.generatePapers(examId, new GenerateInput(null, new BigDecimal("50"))));
        List<PaperView> papers = as(s, "exams", () -> exams.detail(examId).papers());
        UUID room = jdbc.queryForObject("select id from rooms where code = 'A101'", UUID.class);
        UUID room2 = jdbc.queryForObject("select id from rooms where code = 'A102'", UUID.class);
        for (PaperView p : papers) {
            // Section A and B write the same subject at the same time in different rooms.
            int subjectIndex = (int) papers.stream().map(PaperView::subjectCode).distinct().toList().indexOf(p.subjectCode());
            LocalDate date = s.today().minusDays(12 - subjectIndex);
            UUID r = p.sectionName().endsWith("A") ? room : room2;
            as(s, "exams", () -> exams.schedulePaper(examId, p.id(), new PaperScheduleInput(date, LocalTime.of(10, 0), 90, r, new BigDecimal("50"))));
        }
        as(s, "exams", () -> exams.schedule(examId));
        as(s, "exams", () -> exams.freezeEligibility(examId));
        as(s, "exams", () -> exams.issueHallTickets(examId));
        as(s, "exams", () -> exams.openMarksEntry(examId));
        int n = 0;
        for (PaperView p : papers) {
            String teacher = jdbc.queryForObject("select u.email from course_offerings o join staff st on st.id = o.staff_id join users u on u.id = st.user_id where o.id = ?",
                    String.class, p.offeringId()).split("@")[0];
            MarkSheet sheet = as(s, teacher, () -> marks.sheet(p.id()));
            List<MarkInput> entries = new ArrayList<>();
            for (MarkRow row : sheet.rows()) {
                if (!row.eligible()) continue;
                int h = Math.floorMod(row.rollNo().hashCode() + n * 31, 100);
                if (h < 4) entries.add(new MarkInput(row.studentId(), null, true));
                else entries.add(new MarkInput(row.studentId(), BigDecimal.valueOf(14 + (h * 36 / 100)), false));
            }
            if (!entries.isEmpty()) as(s, teacher, () -> marks.saveMarks(p.id(), new MarksInput(entries)));
            as(s, teacher, () -> marks.submit(p.id()));
            as(s, "hod.cse", () -> marks.moderate(p.id(), new ModerationInput("APPROVE", "Checked against answer scripts", null)));
            n++;
        }
        as(s, "exams", () -> marks.publish(examId));
    }

    private void semesterExam(SeedSupport s, UUID term) {
        JdbcTemplate jdbc = s.jdbc();
        ExamDetail d = as(s, "exams", () -> exams.create(new ExamInput(term, "End Semester Examination", "SEMESTER", null, null, 10)));
        UUID examId = d.summary().id();
        as(s, "exams", () -> exams.generatePapers(examId, new GenerateInput(null, new BigDecimal("100"))));
        List<PaperView> papers = as(s, "exams", () -> exams.detail(examId).papers());
        UUID hall = jdbc.queryForObject("select id from rooms where code = 'AUD'", UUID.class);
        List<String> subjects = papers.stream().map(PaperView::subjectCode).distinct().toList();
        LocalDate termEnd = jdbc.queryForObject("select end_date from terms where id = ?", LocalDate.class, term);
        for (PaperView p : papers) {
            int idx = subjects.indexOf(p.subjectCode());
            LocalDate date = termEnd.plusDays(3 + idx * 2L);
            LocalTime start = p.sectionName().endsWith("A") ? LocalTime.of(9, 30) : LocalTime.of(14, 0);
            as(s, "exams", () -> exams.schedulePaper(examId, p.id(), new PaperScheduleInput(date, start, 180, hall, new BigDecimal("100"))));
        }
        as(s, "exams", () -> exams.schedule(examId));
    }

    // ------------------------------------------------------------------ electives and registration

    private void electivesAndRegistration(SeedSupport s, UUID term, UUID batch) {
        JdbcTemplate jdbc = s.jdbc();
        for (String sec : List.of("A", "B")) {
            UUID section = jdbc.queryForObject("select id from sections where batch_id = ? and name = ?", UUID.class, batch, sec);
            Object[][] el = {{"OE101", "meera.nair"}, {"OE102", "arjun.das"}};
            for (Object[] e : el) {
                jdbc.update("""
                        insert into course_offerings (id, term_id, subject_id, section_id, staff_id, elective, status, capacity, created_at, updated_at)
                        values (?,?, (select id from subjects where code = ?), ?, (select s.id from staff s join users u on u.id = s.user_id where u.email = ?),
                                true, 'ACTIVE', 6, now(), now())
                        """, UUID.randomUUID(), term, e[0], section, e[1] + "@" + SeedSupport.DOMAIN);
            }
        }
        jdbc.update("""
                insert into registration_windows (id, term_id, batch_id, opens_at, closes_at, min_credits, max_credits, created_by, created_at, updated_at)
                values (?,?,?,?,?, 12, 24, ?, now(), now())
                """, UUID.randomUUID(), term, batch, java.sql.Timestamp.from(Instant.now().minus(2, ChronoUnit.DAYS)),
                java.sql.Timestamp.from(Instant.now().plus(10, ChronoUnit.DAYS)), s.userByEmail("hod.cse"));
    }

    // ------------------------------------------------------------------ finance

    private void finance(SeedSupport s, UUID batch) {
        JdbcTemplate jdbc = s.jdbc();
        UUID year = jdbc.queryForObject("select id from academic_years where is_current", UUID.class);
        UUID tuition = jdbc.queryForObject("select id from fee_heads where code = 'TUITION'", UUID.class);
        UUID exam = jdbc.queryForObject("select id from fee_heads where code = 'EXAM'", UUID.class);
        UUID lab = jdbc.queryForObject("select id from fee_heads where code = 'LAB'", UUID.class);
        LocalDate today = s.today();
        PlanView plan = as(s, "accounts", () -> fees.createPlan(new PlanInput("B.Tech CSE first year fees", year, null, batch, "INR")));
        as(s, "accounts", () -> fees.addItem(plan.id(), new PlanItemInput(tuition, 1, new BigDecimal("55000.00"), today.minusDays(40))));
        as(s, "accounts", () -> fees.addItem(plan.id(), new PlanItemInput(tuition, 2, new BigDecimal("55000.00"), today.plusDays(45))));
        as(s, "accounts", () -> fees.addItem(plan.id(), new PlanItemInput(exam, 1, new BigDecimal("2500.00"), today.minusDays(5))));
        as(s, "accounts", () -> fees.addItem(plan.id(), new PlanItemInput(lab, 1, new BigDecimal("4000.00"), today.plusDays(20))));
        as(s, "accounts", () -> fees.activate(plan.id()));
        as(s, "accounts", () -> fees.generate(plan.id()));
        // Most students paid the first tuition installment at the office; a few have not (overdue dues on the dashboard).
        List<Map<String, Object>> due = jdbc.queryForList("""
                select o.id, o.student_id, o.amount, s.email from fee_obligations o join students s on s.id = o.student_id
                join fee_heads h on h.id = o.fee_head_id join fee_plan_items i on i.id = o.plan_item_id
                where o.plan_id = ? and h.code = 'TUITION' and i.installment_no = 1 order by s.roll_no
                """, plan.id());
        int k = 0;
        for (Map<String, Object> o : due) {
            k++;
            if (k % 5 == 0) continue; // unpaid
            BigDecimal amount = k % 7 == 0 ? new BigDecimal("30000.00") : (BigDecimal) o.get("amount"); // one partial payment
            UUID ob = (UUID) o.get("id");
            UUID student = (UUID) o.get("student_id");
            boolean bank = k % 2 == 0;
            String ref = bank ? "NEFT-DEMO-" + (1000 + k) : null;
            as(s, "accounts", () -> payments.recordOffline(new OfflinePaymentInput(student, List.of(ob), amount, bank ? "BANK_TRANSFER" : "CASH",
                    ref, "seed-offline-" + ob)));
        }
        SchemeView scheme = as(s, "accounts", () -> scholarships.saveScheme(null, new SchemeInput("Merit scholarship",
                "For first-year students in the top 10% of their entrance examination (synthetic).", year, "PERCENT", new BigDecimal("25"),
                today.minusDays(10), today.plusDays(20), 3, "OPEN")));
        as(s, "diya.sharma", () -> scholarships.apply(new ApplyInput(scheme.id(),
                "I scored in the top 5% of the entrance examination and would like to apply for the merit scholarship.")));
    }

    // ------------------------------------------------------------------ helpers

    private UUID offering(JdbcTemplate jdbc, UUID term, String subject, String section) {
        return jdbc.queryForList("""
                select o.id from course_offerings o join subjects sub on sub.id = o.subject_id join sections sec on sec.id = o.section_id
                join batches b on b.id = sec.batch_id join programs p on p.id = b.program_id
                where o.term_id = ? and sub.code = ? and sec.name = ? and p.code = 'BTECH-CSE' order by b.start_year desc limit 1
                """, UUID.class, term, subject, section).stream().findFirst().orElse(null);
    }

    /** Runs the action as a demo user, so services apply their normal permission rules and audit the right actor. */
    private <T> T as(SeedSupport s, String login, Supplier<T> action) {
        UUID user = s.userByEmail(login);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AppUserDetails(user, login + "@" + SeedSupport.DOMAIN, null, true), null, List.of()));
        return action.get();
    }
}
