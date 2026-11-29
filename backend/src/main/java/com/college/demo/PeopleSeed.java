package com.college.demo;

import com.college.academics.AcademicsDtos.OfferingRequest;
import com.college.academics.AcademicsDtos.SubjectRequest;
import com.college.academics.AcademicsService;
import com.college.admissions.AdmissionDtos.ApplicationRequest;
import com.college.admissions.AdmissionDtos.DecisionRequest;
import com.college.admissions.AdmissionDtos.DocumentReview;
import com.college.admissions.AdmissionService;
import com.college.shared.security.AppUserDetails;
import com.college.shared.sequence.SequenceService;
import com.college.timetable.TimetableDtos.EntryRequest;
import com.college.timetable.TimetableDtos.NewVersionRequest;
import com.college.timetable.TimetableService;
import com.college.timetable.TimetableVersionRepository;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Phase 2 synthetic data: staff records, CSE first-year subjects/offerings/timetables with generated sessions and two
 * weeks of attendance history, students with a linked guardian and an adviser, authority availability, and admission
 * applications in several states. Timetables and admissions go through the real services (as the demo administrator)
 * so business rules and generated identifiers are exactly what the application produces.
 */
@Component
public class PeopleSeed implements DemoSeedStep {

    private final SequenceService sequences;
    private final AcademicsService academics;
    private final TimetableService timetables;
    private final TimetableVersionRepository versions;
    private final AdmissionService admissions;
    private final EntityManager em;

    public PeopleSeed(SequenceService sequences, AcademicsService academics, TimetableService timetables,
                      TimetableVersionRepository versions, AdmissionService admissions, EntityManager em) {
        this.em = em;
        this.sequences = sequences;
        this.academics = academics;
        this.timetables = timetables;
        this.versions = versions;
        this.admissions = admissions;
    }

    @Override
    public String name() {
        return "people-timetable";
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public void apply(SeedSupport s) {
        JdbcTemplate jdbc = s.jdbc();
        UUID admin = s.userByEmail("admin");
        var previous = SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AppUserDetails(admin, "admin@" + SeedSupport.DOMAIN, null, true), null, List.of()));
        try {
            Map<String, UUID> staff = staffRecords(s);
            UUID term = jdbc.queryForObject("select id from terms where status = 'ACTIVE' order by start_date limit 1", UUID.class);
            int startYear = jdbc.queryForObject("select max(start_year) from batches b join programs p on p.id = b.program_id where p.code = 'BTECH-CSE'", Integer.class);
            UUID batch = jdbc.queryForObject("select b.id from batches b join programs p on p.id = b.program_id where p.code = 'BTECH-CSE' and b.start_year = ?",
                    UUID.class, startYear);
            UUID secA = jdbc.queryForObject("select id from sections where batch_id = ? and name = 'A'", UUID.class, batch);
            UUID secB = jdbc.queryForObject("select id from sections where batch_id = ? and name = 'B'", UUID.class, batch);

            Map<UUID, UUID[]> sectionStudents = new LinkedHashMap<>();
            sectionStudents.put(secA, students(s, batch, secA, startYear, "A", staff.get("meera.nair")).toArray(new UUID[0]));
            sectionStudents.put(secB, students(s, batch, secB, startYear, "B", staff.get("arjun.das")).toArray(new UUID[0]));

            if (term != null) timetable(s, term, secA, secB, staff, sectionStudents);
            availability(s);
            applications(s, startYear);
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    // ------------------------------------------------------------------ staff

    private Map<String, UUID> staffRecords(SeedSupport s) {
        Object[][] people = {
                {"hod.cse", "CSE", "Professor and Head", "TEACHING"}, {"hod.ece", "ECE", "Professor and Head", "TEACHING"},
                {"hod.mech", "MECH", "Professor and Head", "TEACHING"}, {"hod.mba", "MBA", "Professor and Head", "TEACHING"},
                {"anita.rao", "CSE", "Associate Professor", "TEACHING"}, {"vikram.singh", "CSE", "Assistant Professor", "TEACHING"},
                {"meera.nair", "CSE", "Assistant Professor", "TEACHING"}, {"arjun.das", "CSE", "Assistant Professor", "TEACHING"},
                {"farah.khan", "ECE", "Associate Professor", "TEACHING"}, {"rahul.verma", "ECE", "Assistant Professor", "TEACHING"},
                {"deepa.kulkarni", "ECE", "Assistant Professor", "TEACHING"}, {"joseph.mathew", "MECH", "Associate Professor", "TEACHING"},
                {"sneha.reddy", "MECH", "Assistant Professor", "TEACHING"}, {"nikhil.joshi", "MBA", "Assistant Professor", "TEACHING"},
                {"hr", "ADMIN", "HR Executive", "NON_TEACHING"}, {"office", "ADMIN", "Office Superintendent", "NON_TEACHING"},
                {"accounts", "ACCTS", "Accounts Officer", "NON_TEACHING"}, {"library", "ADMIN", "Librarian", "NON_TEACHING"}};
        Map<String, UUID> out = new LinkedHashMap<>();
        LocalDate joined = s.today().minusYears(3);
        for (Object[] p : people) {
            String local = (String) p[0];
            UUID user = s.userByEmail(local);
            String name = s.jdbc().queryForObject("select display_name from users where id = ?", String.class, user);
            UUID id = UUID.randomUUID();
            String empNo = sequences.format("EMP", 5, sequences.next("staff.employee_no"));
            s.jdbc().update("""
                    insert into staff (id, user_id, employee_no, full_name, email, staff_type, designation, department_id,
                                       joining_date, status, max_weekly_hours, created_at, updated_at)
                    values (?,?,?,?,?,?,?,?,?, 'ACTIVE', 18, ?, ?)
                    """, id, user, empNo, name, local + "@" + SeedSupport.DOMAIN, p[3], p[2], s.dept((String) p[1]), joined, s.now(), s.now());
            s.jdbc().update("""
                    insert into staff_assignments (id, staff_id, department_id, designation, from_date, note, created_at)
                    values (?,?,?,?,?, 'Joined', ?)
                    """, UUID.randomUUID(), id, s.dept((String) p[1]), p[2], joined, s.now());
            out.put(local, id);
        }
        return out;
    }

    // ------------------------------------------------------------------ students, guardian, advisers

    private static final String[][] NAMES = {
            {"aarav.kumar", "Aarav Kumar"}, {"diya.sharma", "Diya Sharma"}, {"ishaan.patel", "Ishaan Patel"},
            {"kavya.menon", "Kavya Menon"}, {"rohan.gupta", "Rohan Gupta"}, {"sanya.iyer", "Sanya Iyer"},
            {"tanvi.joshi", "Tanvi Joshi"}, {"vihaan.reddy", "Vihaan Reddy"}, {"zara.khan", "Zara Khan"},
            {"aditya.nair", "Aditya Nair"}, {"bhavya.das", "Bhavya Das"}, {"chirag.verma", "Chirag Verma"},
            {"esha.pillai", "Esha Pillai"}, {"farhan.ali", "Farhan Ali"}, {"gauri.rao", "Gauri Rao"},
            {"harsh.singh", "Harsh Singh"}};

    private List<UUID> students(SeedSupport s, UUID batch, UUID section, int startYear, String sec, UUID adviser) {
        JdbcTemplate jdbc = s.jdbc();
        UUID program = jdbc.queryForObject("select program_id from batches where id = ?", UUID.class, batch);
        int termNo = jdbc.queryForObject("select current_term_no from batches where id = ?", Integer.class, batch);
        List<UUID> out = new ArrayList<>();
        int offset = "A".equals(sec) ? 0 : 8;
        LocalDate admitted = LocalDate.of(startYear, 7, 10);
        for (int i = offset; i < offset + 8; i++) {
            UUID user = s.user(NAMES[i][0], NAMES[i][1]);
            s.grant(user, "STUDENT", null);
            UUID id = UUID.randomUUID();
            String adm = sequences.format("ADM-" + startYear, 5, sequences.next("admission_no." + startYear));
            String roll = sequences.format("CSE-" + startYear, 3, sequences.next("roll_no." + batch));
            jdbc.update("""
                    insert into students (id, user_id, admission_no, roll_no, full_name, email, program_id, batch_id, section_id,
                                          current_term_no, admission_date, status, date_of_birth, created_at, updated_at)
                    values (?,?,?,?,?,?,?,?,?,?,?, 'ACTIVE', ?, ?, ?)
                    """, id, user, adm, roll, NAMES[i][1], NAMES[i][0] + "@" + SeedSupport.DOMAIN, program, batch, section,
                    termNo, admitted, LocalDate.of(startYear - 18, 1 + i % 12, 1 + i), s.now(), s.now());
            jdbc.update("""
                    insert into student_enrollments (id, student_id, program_id, batch_id, section_id, term_no, from_date, reason, created_at)
                    values (?,?,?,?,?, 1, ?, 'ADMISSION', ?)
                    """, UUID.randomUUID(), id, program, batch, section, admitted, s.now());
            jdbc.update("""
                    insert into adviser_assignments (id, student_id, staff_id, from_date, active, created_at)
                    values (?,?,?,?, true, ?)
                    """, UUID.randomUUID(), id, adviser, admitted, s.now());
            out.add(id);
        }
        if ("A".equals(sec)) {
            // A guardian account linked to the first student, with all consent flags on.
            UUID gUser = s.user("guardian", "Gopal Kumar");
            s.grant(gUser, "GUARDIAN", null);
            UUID guardian = UUID.randomUUID();
            jdbc.update("insert into guardians (id, user_id, full_name, email, phone, created_at, updated_at) values (?,?,?,?,?,?,?)",
                    guardian, gUser, "Gopal Kumar", "guardian@" + SeedSupport.DOMAIN, "+91-90000-00001", s.now(), s.now());
            jdbc.update("""
                    insert into guardian_student_links (id, guardian_id, student_id, relation, is_primary, created_at)
                    values (?,?,?, 'Father', true, ?)
                    """, UUID.randomUUID(), guardian, out.get(0), s.now());
        }
        return out;
    }

    // ------------------------------------------------------------------ subjects, offerings, timetables, attendance

    private void timetable(SeedSupport s, UUID term, UUID secA, UUID secB, Map<String, UUID> staff, Map<UUID, UUID[]> roster) {
        JdbcTemplate jdbc = s.jdbc();
        UUID cse = s.dept("CSE");
        Object[][] subjects = {
                {"CS101", "Programming in C", "THEORY", "anita.rao"}, {"CS102", "Digital Logic", "THEORY", "vikram.singh"},
                {"MA101", "Engineering Mathematics I", "THEORY", "meera.nair"}, {"CS103", "Computing Lab", "LAB", "arjun.das"}};
        List<UUID> subjectIds = new ArrayList<>();
        for (Object[] sub : subjects) {
            subjectIds.add(academics.saveSubject(null, new SubjectRequest(cse, (String) sub[0], (String) sub[1],
                    new BigDecimal("4"), (String) sub[2], 6, true)).id());
        }
        List<UUID> slots = jdbc.queryForList("select id from time_slots where slot_type = 'CLASS' order by seq", UUID.class);
        UUID roomA = jdbc.queryForObject("select id from rooms where code = 'A101'", UUID.class);
        UUID roomB = jdbc.queryForObject("select id from rooms where code = 'A102'", UUID.class);
        UUID lab = jdbc.queryForObject("select id from rooms where code = 'LAB1'", UUID.class);
        LocalDate today = s.today();
        LocalDate termStart = jdbc.queryForObject("select start_date from terms where id = ?", LocalDate.class, term);
        Map<UUID, UUID> sectionRoom = Map.of(secA, roomA, secB, roomB);
        int[] shift = {0, 2};
        int idx = 0;
        for (UUID section : List.of(secA, secB)) {
            List<UUID> offerings = new ArrayList<>();
            for (int k = 0; k < subjects.length; k++) {
                offerings.add(academics.saveOffering(null, new OfferingRequest(term, subjectIds.get(k), section,
                        staff.get((String) subjects[k][3]), false, null, null)).id());
            }
            var version = timetables.createVersion(new NewVersionRequest(term, section, termStart, false, "Demo timetable"));
            UUID versionId = version.version().id();
            for (int day = 1; day <= 6; day++) {
                for (int p = 0; p < 3; p++) {
                    int k = (day + p + shift[idx]) % 4;
                    UUID room = k == 3 ? (idx == 0 ? lab : jdbc.queryForObject("select id from rooms where code = 'LAB2'", UUID.class)) : sectionRoom.get(section);
                    timetables.setEntry(versionId, new EntryRequest(day, slots.get(p), offerings.get(k), room));
                }
            }
            timetables.publish(versionId);
            // History: the last two weeks of classes, with attendance already taken.
            timetables.generateSessions(versions.findById(versionId).orElseThrow(), today.minusDays(14).isBefore(termStart) ? termStart : today.minusDays(14),
                    today.minusDays(1));
            em.flush(); // sessions are saved through JPA; the history below is written with plain SQL
            attendanceHistory(s, section, roster.get(section), today);
            idx++;
        }
    }

    /** Marks sessions older than yesterday; yesterday's stay open so faculty see pending attendance. */
    private void attendanceHistory(SeedSupport s, UUID section, UUID[] students, LocalDate today) {
        JdbcTemplate jdbc = s.jdbc();
        List<Map<String, Object>> sessions = jdbc.queryForList("""
                select ts.id, ts.end_at, st.user_id from teaching_sessions ts join staff st on st.id = ts.assigned_staff_id
                where ts.section_id = ? and ts.session_date < ? and ts.status = 'SCHEDULED' order by ts.start_at
                """, section, today.minusDays(1));
        int n = 0;
        for (Map<String, Object> row : sessions) {
            UUID sid = (UUID) row.get("id");
            UUID teacher = (UUID) row.get("user_id");
            Timestamp end = (Timestamp) row.get("end_at");
            for (int i = 0; i < students.length; i++) {
                // Deterministic pattern: student 3 (index 2) is often absent so shortage alerts have something to show.
                int h = Math.floorMod((n * 7 + i * 13), 20);
                String status = i == 2 ? (h < 9 ? "ABSENT" : "PRESENT") : h == 0 ? "ABSENT" : h == 1 ? "LATE" : h == 2 && i % 3 == 0 ? "EXCUSED" : "PRESENT";
                jdbc.update("""
                        insert into attendance_records (id, session_id, student_id, status, marked_by, marked_at)
                        values (?,?,?,?,?,?)
                        """, UUID.randomUUID(), sid, students[i], status, teacher, end);
            }
            jdbc.update("""
                    update teaching_sessions set status = 'CONDUCTED', attendance_status = 'LOCKED', submitted_at = ?, submitted_by = ?,
                      locked_at = ? where id = ?
                    """, end, teacher, Timestamp.from(end.toInstant().plusSeconds(48 * 3600)), sid);
            n++;
        }
    }

    // ------------------------------------------------------------------ appointment availability

    private void availability(SeedSupport s) {
        Object[][] hosts = {{"principal", "Principal's office", 30, 4}, {"hod.cse", "CSE department office", 20, 6}};
        for (Object[] h : hosts) {
            UUID host = s.userByEmail((String) h[0]);
            for (int day = 1; day <= 5; day++) {
                s.jdbc().update("""
                        insert into availability_rules (id, host_user_id, day_of_week, start_time, end_time, slot_minutes, buffer_minutes,
                                                        max_per_day, location, mode, timezone, valid_from, active, created_at, updated_at)
                        values (?,?,?,?,?,?, 10, ?, ?, 'IN_PERSON', 'Asia/Kolkata', ?, true, ?, ?)
                        """, UUID.randomUUID(), host, day, LocalTime.of(14, 0), LocalTime.of(16, 30), h[2], h[3], h[1],
                        s.today().minusDays(7), s.now(), s.now());
            }
        }
        // The authority assistant manages the principal's calendar for the demo.
        s.jdbc().update("""
                insert into delegations (id, delegator_id, delegate_id, scope, valid_from, valid_to, reason, created_by, created_at)
                values (?,?,?, 'APPOINTMENTS', ?, ?, 'Demo: assistant manages the principal''s calendar', ?, ?)
                """, UUID.randomUUID(), s.userByEmail("principal"), s.userByEmail("assistant"), s.now(),
                Timestamp.from(Instant.now().plusSeconds(85L * 24 * 3600)), s.userByEmail("principal"), s.now());
    }

    // ------------------------------------------------------------------ admissions

    private void applications(SeedSupport s, int startYear) {
        UUID program = s.jdbc().queryForObject("select id from programs where code = 'BTECH-CSE'", UUID.class);
        String[][] applicants = {
                {"Neha Bhat", "neha.bhat.applicant"}, {"Karan Mehta", "karan.mehta.applicant"},
                {"Lavanya Krishnan", "lavanya.k.applicant"}, {"Mohit Saxena", "mohit.s.applicant"}};
        int i = 0;
        for (String[] a : applicants) {
            ApplicationRequest req = new ApplicationRequest(a[0], a[1] + "@" + SeedSupport.DOMAIN, "+91-90000-1000" + i,
                    LocalDate.of(startYear - 17, 3 + i, 10 + i), i % 2 == 0 ? "Female" : "Male", "Demo City (synthetic)", "GENERAL",
                    program, null, "Demo Higher Secondary School", new BigDecimal(82 + i * 4), "Parent of " + a[0], "Parent",
                    "+91-90000-2000" + i, null, null);
            UUID id = admissions.create(req, true).application().id();
            if (i >= 1) admissions.transition(id, "START_REVIEW", "Documents received");
            if (i >= 2) admissions.reviewDocuments(id, new DocumentReview(true, "Marksheet and ID verified"));
            if (i == 3) admissions.decide(id, new DecisionRequest("ACCEPT", "Meets eligibility", 14, null, null));
            i++;
        }
    }
}
