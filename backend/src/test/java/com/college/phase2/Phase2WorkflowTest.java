package com.college.phase2;

import com.college.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 2 acceptance flows (PLAN.md section 14): end-to-end admission, attendance rules, absent-faculty coverage and
 * guardian linkage. Uses the synthetic people/timetable seed. Tests that need a class on a particular day are skipped
 * (not failed) when the academic calendar has none, e.g. between terms.
 */
class Phase2WorkflowTest extends IntegrationTestBase {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    // ------------------------------------------------------------------ admissions

    @Test
    void admissionRunsEndToEndAndCreatesOneStudent() throws Exception {
        UUID admin = user("admin");
        String email = "applicant." + UUID.randomUUID().toString().substring(0, 8) + "@college.example";
        UUID program = jdbc.queryForObject("select id from programs where code = 'BTECH-CSE'", UUID.class);
        Map<String, Object> form = new HashMap<>(Map.of("applicantName", "Test Applicant", "email", email, "phone", "+91-90000-99999",
                "dateOfBirth", "2008-04-01", "programId", program.toString(), "guardianName", "Test Parent",
                "guardianRelation", "Mother", "guardianPhone", "+91-90000-88888"));

        postAs(user("anita.rao"), "/api/v1/admissions?submit=true", form).andExpect(status().isForbidden());
        JsonNode created = body(postAs(admin, "/api/v1/admissions?submit=true", form).andExpect(status().isCreated()));
        String id = created.get("application").get("id").asString();
        assertThat(created.get("application").get("status").asString()).isEqualTo("SUBMITTED");

        // Enrolment before acceptance is refused by the state machine.
        postAs(admin, "/api/v1/admissions/{id}/enroll", null, id).andExpect(status().is4xxClientError());

        postAs(admin, "/api/v1/admissions/{id}/review", null, id).andExpect(status().isOk());
        postAs(admin, "/api/v1/admissions/{id}/documents", Map.of("verified", true, "notes", "ok"), id).andExpect(status().isOk());
        postAs(admin, "/api/v1/admissions/{id}/decision", Map.of("decision", "ACCEPT", "offerValidDays", 7), id).andExpect(status().isOk());
        postAs(admin, "/api/v1/admissions/{id}/offer-acceptance", Map.of("note", "Accepted at the office"), id).andExpect(status().isOk());
        JsonNode enrolled = body(postAs(admin, "/api/v1/admissions/{id}/enroll", null, id).andExpect(status().isOk()));
        assertThat(enrolled.get("rollNo").asString()).startsWith("CSE-");
        assertThat(enrolled.get("admissionNo").asString()).startsWith("ADM-");

        // Exactly once: a second enrolment is a conflict and no duplicate student exists.
        postAs(admin, "/api/v1/admissions/{id}/enroll", null, id).andExpect(status().is4xxClientError());
        Integer students = jdbc.queryForObject("select count(*) from students where lower(email) = lower(?)", Integer.class, email);
        assertThat(students).isEqualTo(1);
        assertThat(latestEmailBody(email)).isNotNull();
    }

    // ------------------------------------------------------------------ attendance

    @Test
    void onlyTheAssignedTeacherMarksAttendanceAndRecordsAreUnique() throws Exception {
        List<Map<String, Object>> open = jdbc.queryForList("""
                select ts.id, st.user_id from teaching_sessions ts join staff st on st.id = ts.assigned_staff_id
                where ts.attendance_status = 'NOT_TAKEN' and ts.status = 'SCHEDULED' and ts.start_at < now()
                  and ts.start_at > now() - interval '40 hours' order by ts.start_at desc limit 1
                """);
        assumeTrue(!open.isEmpty(), "No recent unmarked class in the demo calendar");
        UUID session = (UUID) open.get(0).get("id");
        UUID teacher = (UUID) open.get(0).get("user_id");
        UUID otherTeacher = jdbc.queryForObject("""
                select st.user_id from staff st where st.staff_type = 'TEACHING' and st.user_id <> ? and st.department_id = (select id from departments where code = 'CSE')
                  and st.user_id not in (select u.id from users u join user_roles ur on ur.user_id = u.id join roles r on r.id = ur.role_id where r.code in ('HOD','PRINCIPAL','SUPER_ADMIN'))
                limit 1
                """, UUID.class, teacher);

        JsonNode sheet = body(getAs(teacher, "/api/v1/attendance/sessions/{id}", session).andExpect(status().isOk()));
        assertThat(sheet.get("canMark").asBoolean()).isTrue();
        List<Map<String, Object>> marks = new ArrayList<>();
        sheet.get("rows").forEach(r -> marks.add(Map.of("studentId", r.get("studentId").asString(), "status", "PRESENT")));
        assertThat(marks).isNotEmpty();

        postAs(otherTeacher, "/api/v1/attendance/sessions/{id}", Map.of("marks", marks), session).andExpect(status().isForbidden());
        postAs(teacher, "/api/v1/attendance/sessions/{id}", Map.of("marks", marks), session).andExpect(status().isOk());
        postAs(teacher, "/api/v1/attendance/sessions/{id}", Map.of("marks", marks), session).andExpect(status().is2xxSuccessful());
        Integer records = jdbc.queryForObject("select count(*) from attendance_records where session_id = ?", Integer.class, session);
        assertThat(records).isEqualTo(marks.size());
    }

    @Test
    void lockedAttendanceChangesOnlyThroughACorrectionWithAReason() throws Exception {
        List<Map<String, Object>> locked = jdbc.queryForList("""
                select r.id, r.session_id, st.user_id from attendance_records r join teaching_sessions ts on ts.id = r.session_id
                join staff st on st.id = ts.assigned_staff_id where ts.attendance_status = 'LOCKED' and r.status = 'ABSENT' limit 1
                """);
        assumeTrue(!locked.isEmpty(), "No locked attendance in the demo history");
        UUID record = (UUID) locked.get(0).get("id");
        UUID session = (UUID) locked.get(0).get("session_id");
        UUID teacher = (UUID) locked.get(0).get("user_id");
        UUID student = jdbc.queryForObject("select student_id from attendance_records where id = ?", UUID.class, record);

        postAs(teacher, "/api/v1/attendance/sessions/{id}", Map.of("marks", List.of(Map.of("studentId", student.toString(), "status", "PRESENT"))),
                session).andExpect(status().is4xxClientError());
        postAs(teacher, "/api/v1/attendance/corrections", Map.of("recordId", record.toString(), "toStatus", "EXCUSED", "reason", " "))
                .andExpect(status().isBadRequest());
        postAs(teacher, "/api/v1/attendance/corrections", Map.of("recordId", record.toString(), "toStatus", "EXCUSED",
                "reason", "Medical certificate submitted")).andExpect(status().is2xxSuccessful());
        // The original value is untouched until the correction is approved.
        String now = jdbc.queryForObject("select status from attendance_records where id = ?", String.class, record);
        assertThat(now).isEqualTo("ABSENT");
    }

    @Test
    void guardiansSeeOnlyLinkedStudentsAndStudentsOnlyThemselves() throws Exception {
        UUID guardian = user("guardian");
        UUID linked = jdbc.queryForObject("select id from students where email = 'aarav.kumar@college.example'", UUID.class);
        UUID unlinked = jdbc.queryForObject("select id from students where email = 'diya.sharma@college.example'", UUID.class);
        JsonNode summary = body(getAs(guardian, "/api/v1/attendance/students/{id}", linked).andExpect(status().isOk()));
        assertThat(summary.get("overallPercent").asDouble()).isBetween(0.0, 100.0);
        getAs(guardian, "/api/v1/attendance/students/{id}", unlinked).andExpect(status().is4xxClientError());
        getAs(guardian, "/api/v1/students/{id}", unlinked).andExpect(status().isNotFound());
        getAs(user("diya.sharma"), "/api/v1/students/{id}", linked).andExpect(status().isNotFound());
        getAs(user("diya.sharma"), "/api/v1/students/{id}", unlinked).andExpect(status().isOk());
    }

    @Test
    void frequentlyAbsentStudentFallsBelowTheMinimum() throws Exception {
        // Seed pattern: the third student of each section misses most classes.
        UUID student = jdbc.queryForObject("select id from students where email = 'ishaan.patel@college.example'", UUID.class);
        Integer marked = jdbc.queryForObject("select count(*) from attendance_records where student_id = ?", Integer.class, student);
        assumeTrue(marked != null && marked > 5, "Not enough attendance history in the demo calendar");
        JsonNode s = body(getAs(user("ishaan.patel"), "/api/v1/attendance/students/{id}", student).andExpect(status().isOk()));
        assertThat(s.get("overallPercent").asDouble()).isLessThan(s.get("minimumPercent").asDouble());
    }

    // ------------------------------------------------------------------ leave and substitute coverage

    @Test
    void absentFacultyClassesAreCoveredBeforeElectiveLeaveIsApproved() throws Exception {
        UUID faculty = user("anita.rao");
        List<LocalDate> days = jdbc.queryForList("""
                select ts.session_date from teaching_sessions ts join staff st on st.id = ts.assigned_staff_id
                where st.user_id = ? and ts.status = 'SCHEDULED' and ts.session_date > current_date + 1
                group by ts.session_date order by ts.session_date limit 1
                """, LocalDate.class, faculty);
        assumeTrue(!days.isEmpty(), "No upcoming classes in the demo calendar");
        LocalDate day = days.get(0);
        UUID casual = jdbc.queryForObject("select id from leave_types where code = 'CL'", UUID.class);
        JsonNode leave = body(postAs(faculty, "/api/v1/leave", Map.of("leaveTypeId", casual.toString(), "startDate", day.toString(),
                "endDate", day.toString(), "reason", "Family function")).andExpect(status().isCreated()));
        JsonNode coverage = leave.get("coverage");
        assertThat(coverage.size()).isPositive();
        String approval = leave.get("leave").get("approvalRequestId").asString();

        UUID hod = user("hod.cse");
        // Elective leave cannot be finally approved while classes are uncovered.
        postAs(hod, "/api/v1/requests/{id}/decisions", Map.of("action", "APPROVE"), approval).andExpect(status().is4xxClientError());

        for (JsonNode c : coverage) {
            String cid = c.get("id").asString();
            JsonNode candidates = body(getAs(hod, "/api/v1/coverage/{id}/candidates", cid).andExpect(status().isOk()));
            assertThat(candidates.size()).isPositive();
            UUID sub = UUID.fromString(candidates.get(0).get("staffId").asString());
            assertThat(sub).isNotEqualTo(UUID.fromString(leave.get("leave").get("staffId").asString()));
            UUID subUser = jdbc.queryForObject("select user_id from staff where id = ?", UUID.class, sub);
            // Faculty cannot plan coverage for themselves; the HOD offers it.
            postAs(faculty, "/api/v1/coverage/{id}/offer", Map.of("substituteStaffId", sub.toString()), cid).andExpect(status().isForbidden());
            postAs(hod, "/api/v1/coverage/{id}/offer", Map.of("substituteStaffId", sub.toString(), "handoverNotes", "Chapter 4"), cid)
                    .andExpect(status().isOk());
            // Someone other than the substitute cannot acknowledge.
            postAs(faculty, "/api/v1/coverage/{id}/acknowledge", null, cid).andExpect(status().is4xxClientError());
            JsonNode ack = body(postAs(subUser, "/api/v1/coverage/{id}/acknowledge", null, cid).andExpect(status().isOk()));
            assertThat(ack.get("status").asString()).isEqualTo("ACCEPTED");
        }
        postAs(hod, "/api/v1/requests/{id}/decisions", Map.of("action", "APPROVE"), approval).andExpect(status().isOk());
        JsonNode after = body(getAs(faculty, "/api/v1/leave/{id}", leave.get("leave").get("id").asString()));
        assertThat(after.get("leave").get("status").asString()).isEqualTo("APPROVED");
        assertThat(after.get("leave").get("coverageStatus").asString()).isEqualTo("COVERED");
        // The covered sessions are now assigned to the substitutes, with the original teacher preserved.
        Integer reassigned = jdbc.queryForObject("""
                select count(*) from teaching_sessions ts join coverage_assignments c on c.session_id = ts.id
                where c.leave_request_id = ?::uuid and ts.assigned_staff_id = c.substitute_staff_id and ts.scheduled_staff_id = c.original_staff_id
                """, Integer.class, leave.get("leave").get("id").asString());
        assertThat(reassigned).isEqualTo(coverage.size());
    }

    @Test
    void declinedSubstituteOfferReturnsTheClassToUncovered() throws Exception {
        UUID faculty = user("vikram.singh");
        List<LocalDate> days = jdbc.queryForList("""
                select ts.session_date from teaching_sessions ts join staff st on st.id = ts.assigned_staff_id
                where st.user_id = ? and ts.status = 'SCHEDULED' and ts.session_date > current_date + 1
                  and not exists (select 1 from coverage_assignments c where c.session_id = ts.id)
                group by ts.session_date order by ts.session_date desc limit 1
                """, LocalDate.class, faculty);
        assumeTrue(!days.isEmpty(), "No upcoming classes in the demo calendar");
        UUID sick = jdbc.queryForObject("select id from leave_types where code = 'SL'", UUID.class);
        JsonNode leave = body(postAs(faculty, "/api/v1/leave", Map.of("leaveTypeId", sick.toString(), "startDate", days.get(0).toString(),
                "endDate", days.get(0).toString(), "reason", "Unwell", "emergency", true)).andExpect(status().isCreated()));
        String cid = leave.get("coverage").get(0).get("id").asString();
        UUID hod = user("hod.cse");
        JsonNode candidates = body(getAs(hod, "/api/v1/coverage/{id}/candidates", cid));
        UUID sub = UUID.fromString(candidates.get(0).get("staffId").asString());
        UUID subUser = jdbc.queryForObject("select user_id from staff where id = ?", UUID.class, sub);
        postAs(hod, "/api/v1/coverage/{id}/offer", Map.of("substituteStaffId", sub.toString()), cid).andExpect(status().isOk());
        postAs(subUser, "/api/v1/coverage/{id}/decline", Map.of("reason", "Lab duty"), cid).andExpect(status().isOk());
        String st = jdbc.queryForObject("select status from coverage_assignments where id = ?::uuid", String.class, cid);
        assertThat(st).isEqualTo("UNCOVERED");
        // Emergency leave may be approved with classes uncovered (with a warning).
        postAs(hod, "/api/v1/requests/{id}/decisions", Map.of("action", "APPROVE"), leave.get("leave").get("approvalRequestId").asString())
                .andExpect(status().isOk());
    }
}
