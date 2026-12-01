package com.college.phase2;

import com.college.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 2 administrative flows: staff lifecycle, adviser allocation, timetable conflicts, session changes and swaps,
 * batch promotion and biometric import. Records are created per test where possible so the shared demo data used
 * by other tests is not disturbed.
 */
class Phase2ManagementTest extends IntegrationTestBase {

    private static String uniq() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    // ------------------------------------------------------------------ staff / HR

    @Test
    void studentAndStaffDirectoriesListWithoutAnExplicitSort() throws Exception {
        UUID admin = user("admin");
        JsonNode students = body(getAs(admin, "/api/v1/students").andExpect(status().isOk()));
        assertThat(students.get("items").size()).isPositive();
        JsonNode staff = body(getAs(admin, "/api/v1/staff").andExpect(status().isOk()));
        assertThat(staff.get("items").size()).isPositive();
    }

    @Test
    void staffLifecycleFromOnboardingThroughTransferToExit() throws Exception {
        UUID hr = user("hr");
        String email = "new.faculty." + uniq() + "@college.example";
        Map<String, Object> req = new HashMap<>(Map.of("fullName", "New Faculty", "email", email, "staffType", "TEACHING",
                "designation", "Assistant Professor", "departmentId", seed.dept("CSE").toString(), "joiningDate", LocalDate.now().minusDays(30).toString(),
                "sendInvitation", false));

        postAs(user("anita.rao"), "/api/v1/staff", req).andExpect(status().isForbidden());
        JsonNode created = body(postAs(hr, "/api/v1/staff", req).andExpect(status().isCreated()));
        String id = created.get("staff").get("id").asString();
        assertThat(created.get("staff").get("status").asString()).isEqualTo("ONBOARDING");
        assertThat(created.get("staff").get("employeeNo").asString()).startsWith("EMP");
        assertThat(created.get("onboarding").size()).isPositive();
        postAs(hr, "/api/v1/staff", req).andExpect(status().isConflict());

        UUID userId = UUID.fromString(created.get("staff").get("userId").asString());
        Integer cseFaculty = jdbc.queryForObject("""
                select count(*) from user_roles ur join roles r on r.id = ur.role_id
                where ur.user_id = ? and r.code = 'FACULTY' and ur.department_id = ? and ur.revoked_at is null
                """, Integer.class, userId, seed.dept("CSE"));
        assertThat(cseFaculty).isEqualTo(1);

        postAs(hr, "/api/v1/staff/{id}/activate", null, id).andExpect(status().isOk());
        JsonNode moved = body(postAs(hr, "/api/v1/staff/{id}/transfer", Map.of("departmentId", seed.dept("ECE").toString(),
                "designation", "Assistant Professor", "effectiveFrom", LocalDate.now().toString()), id).andExpect(status().isOk()));
        assertThat(moved.get("staff").get("departmentName").asString()).contains("Electronics");
        assertThat(moved.get("assignments").size()).isEqualTo(2);
        Integer eceFaculty = jdbc.queryForObject("""
                select count(*) from user_roles ur join roles r on r.id = ur.role_id
                where ur.user_id = ? and r.code = 'FACULTY' and ur.department_id = ? and ur.revoked_at is null
                """, Integer.class, userId, seed.dept("ECE"));
        assertThat(eceFaculty).isEqualTo(1);

        JsonNode exiting = body(postAs(hr, "/api/v1/staff/{id}/exit", Map.of("lastWorkingDay", LocalDate.now().toString(),
                "reason", "Relocating"), id).andExpect(status().isOk()));
        assertThat(exiting.get("staff").get("status").asString()).isEqualTo("EXITING");
        postAs(hr, "/api/v1/staff/{id}/exit/complete", null, id).andExpect(status().isUnprocessableContent());

        // Another office cannot complete an item that is not theirs; HR may waive.
        String libraryItem = null;
        for (JsonNode item : exiting.get("exit")) if (item.get("ownerRole").asString().equals("LIBRARIAN")) libraryItem = item.get("id").asString();
        putAs(user("accounts"), "/api/v1/staff/{id}/clearance/{item}", Map.of("status", "DONE"), id, libraryItem).andExpect(status().isForbidden());
        putAs(user("library"), "/api/v1/staff/{id}/clearance/{item}", Map.of("status", "DONE"), id, libraryItem).andExpect(status().isOk());
        for (JsonNode item : exiting.get("exit")) {
            if (!item.get("id").asString().equals(libraryItem)) {
                putAs(hr, "/api/v1/staff/{id}/clearance/{item}", Map.of("status", "WAIVED", "note", "Test"), id, item.get("id").asString())
                        .andExpect(status().isOk());
            }
        }
        JsonNode exited = body(postAs(hr, "/api/v1/staff/{id}/exit/complete", null, id).andExpect(status().isOk()));
        assertThat(exited.get("staff").get("status").asString()).isEqualTo("EXITED");
        String account = jdbc.queryForObject("select status from users where id = ?", String.class, userId);
        assertThat(account).isEqualTo("DEACTIVATED");
    }

    // ------------------------------------------------------------------ advisers

    @Test
    void advisersAreAssignedByTheStudentsDepartmentWithHistoryKept() throws Exception {
        UUID student = jdbc.queryForObject("select id from students where email = 'harsh.singh@college.example'", UUID.class);
        UUID vikramStaff = jdbc.queryForObject("select s.id from staff s join users u on u.id = s.user_id where u.email = 'vikram.singh@college.example'", UUID.class);
        UUID hrStaff = jdbc.queryForObject("select s.id from staff s join users u on u.id = s.user_id where u.email = 'hr@college.example'", UUID.class);

        postAs(user("hod.ece"), "/api/v1/students/{id}/advisers", Map.of("staffId", vikramStaff.toString()), student).andExpect(status().isForbidden());
        postAs(user("vikram.singh"), "/api/v1/students/{id}/advisers", Map.of("staffId", vikramStaff.toString()), student).andExpect(status().isForbidden());
        postAs(user("hod.cse"), "/api/v1/students/{id}/advisers", Map.of("staffId", hrStaff.toString()), student).andExpect(status().isBadRequest());

        JsonNode history = body(postAs(user("hod.cse"), "/api/v1/students/{id}/advisers", Map.of("staffId", vikramStaff.toString()), student)
                .andExpect(status().isOk()));
        assertThat(history.size()).isEqualTo(2);
        long active = 0;
        for (JsonNode h : history) if (h.get("active").asBoolean()) active++;
        assertThat(active).isEqualTo(1);
        postAs(user("hod.cse"), "/api/v1/students/{id}/advisers", Map.of("staffId", vikramStaff.toString()), student).andExpect(status().isConflict());

        JsonNode advisees = body(getAs(user("vikram.singh"), "/api/v1/students/advisees").andExpect(status().isOk()));
        assertThat(advisees.toString()).contains("Harsh Singh");
        // The adviser can now open the student's record.
        getAs(user("vikram.singh"), "/api/v1/students/{id}", student).andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ timetable conflicts

    @Test
    void timetableDraftRefusesFacultyClashesWithAnotherPublishedTimetable() throws Exception {
        UUID hod = user("hod.cse");
        Map<String, Object> clash = jdbc.queryForMap("""
                select e.day_of_week, e.slot_id, o.subject_id, o.term_id, v.section_id
                from timetable_entries e join timetable_versions v on v.id = e.version_id join course_offerings o on o.id = e.offering_id
                join sections s on s.id = v.section_id where v.status = 'PUBLISHED' and s.name = 'A' limit 1
                """);
        UUID sectionB = jdbc.queryForObject("""
                select b.id from sections b join sections a on a.batch_id = b.batch_id where a.id = ? and b.name = 'B'
                """, UUID.class, clash.get("section_id"));
        // Same subject in section B is taught by the same faculty member.
        UUID offeringB = jdbc.queryForObject("select id from course_offerings where section_id = ? and subject_id = ? and term_id = ?",
                UUID.class, sectionB, clash.get("subject_id"), clash.get("term_id"));

        // Effective date must fall within the term: use its last day.
        String effective = jdbc.queryForObject("select end_date from terms where id = ?", LocalDate.class, clash.get("term_id")).toString();
        JsonNode draft = body(postAs(hod, "/api/v1/timetables", Map.of("termId", clash.get("term_id").toString(), "sectionId", sectionB.toString(),
                "effectiveFrom", effective, "copyFromPublished", false)).andExpect(status().is2xxSuccessful()));
        String draftId = draft.get("version").get("id").asString();
        try {
            postAs(user("hod.ece"), "/api/v1/timetables", Map.of("termId", clash.get("term_id").toString(), "sectionId", sectionB.toString(),
                    "effectiveFrom", effective)).andExpect(status().isForbidden());
            putAs(hod, "/api/v1/timetables/{id}/entries", Map.of("dayOfWeek", clash.get("day_of_week"), "slotId", clash.get("slot_id").toString(),
                    "offeringId", offeringB.toString()), draftId).andExpect(status().isConflict());
            postAs(hod, "/api/v1/timetables/{id}/publish", null, draftId).andExpect(status().isUnprocessableContent());
        } finally {
            deleteAs(hod, "/api/v1/timetables/{id}", draftId).andExpect(status().is2xxSuccessful());
        }
    }

    // ------------------------------------------------------------------ session changes

    /** An upcoming scheduled class of the faculty member, avoiding the dates the leave tests pick (first/last). */
    private Map<String, Object> upcomingSession(String faculty) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select ts.id, ts.session_date, ts.slot_id, ts.section_id, ts.offering_id from teaching_sessions ts
                join staff st on st.id = ts.assigned_staff_id join users u on u.id = st.user_id
                where u.email = ? and ts.status = 'SCHEDULED' and ts.session_date > current_date + 2
                  and not exists (select 1 from coverage_assignments c where c.session_id = ts.id)
                order by ts.session_date, ts.start_at
                """, faculty + "@college.example");
        assumeTrue(rows.size() >= 3, "Not enough upcoming classes in the demo calendar");
        return rows.get(rows.size() / 2);
    }

    @Test
    void rescheduleMovesAClassAndKeepsTheOriginalAsCancelled() throws Exception {
        Map<String, Object> s = upcomingSession("meera.nair");
        UUID id = (UUID) s.get("id");
        // The seeded timetable uses only the first three periods, so the fifth is free for everyone.
        UUID freeSlot = jdbc.queryForObject("select id from time_slots where slot_type = 'CLASS' order by seq offset 4 limit 1", UUID.class);
        UUID busySlot = jdbc.queryForObject("""
                select ts.slot_id from teaching_sessions ts where ts.section_id = ? and ts.session_date = ? and ts.id <> ? and ts.status = 'SCHEDULED' limit 1
                """, UUID.class, s.get("section_id"), s.get("session_date"), id);
        String date = s.get("session_date").toString();

        postAs(user("meera.nair"), "/api/v1/sessions/{id}/reschedule", Map.of("date", date, "slotId", freeSlot.toString(), "reason", "x"), id)
                .andExpect(status().isForbidden());
        postAs(user("hod.cse"), "/api/v1/sessions/{id}/reschedule", Map.of("date", date, "slotId", busySlot.toString(), "reason", "Clash"), id)
                .andExpect(status().isConflict());
        JsonNode moved = body(postAs(user("hod.cse"), "/api/v1/sessions/{id}/reschedule",
                Map.of("date", date, "slotId", freeSlot.toString(), "reason", "Seminar in the morning"), id).andExpect(status().isOk()));
        assertThat(moved.get("origin").asString()).isEqualTo("RESCHEDULED");
        String original = jdbc.queryForObject("select status from teaching_sessions where id = ?", String.class, id);
        assertThat(original).isEqualTo("CANCELLED");
        // A class with attendance already taken cannot be cancelled.
        UUID marked = jdbc.queryForObject("select id from teaching_sessions where attendance_status = 'LOCKED' limit 1", UUID.class);
        postAs(user("admin"), "/api/v1/sessions/{id}/cancel", Map.of("reason", "x"), marked).andExpect(status().isUnprocessableContent());
    }

    @Test
    void teachersSwapClassesOnlyWithTheOtherTeachersConsent() throws Exception {
        Map<String, Object> mine = upcomingSession("anita.rao");
        Map<String, Object> theirs = upcomingSession("vikram.singh");
        JsonNode swap = body(postAs(user("anita.rao"), "/api/v1/sessions/swaps", Map.of("mySessionId", mine.get("id").toString(),
                "otherSessionId", theirs.get("id").toString(), "note", "Conference"))
                .andExpect(status().is2xxSuccessful()));
        String swapId = swap.get("id").asString();
        postAs(user("meera.nair"), "/api/v1/sessions/swaps/{id}/accept", null, swapId).andExpect(status().isForbidden());
        postAs(user("anita.rao"), "/api/v1/sessions/swaps/{id}/accept", null, swapId).andExpect(status().isForbidden());

        JsonNode result = body(postAs(user("vikram.singh"), "/api/v1/sessions/swaps/{id}/accept", null, swapId));
        String status = result.get("status").asString();
        if ("ACCEPTED".equals(status)) {
            UUID nowTeaching = jdbc.queryForObject("select assigned_staff_id from teaching_sessions where id = ?", UUID.class, mine.get("id"));
            UUID vikram = jdbc.queryForObject("select s.id from staff s join users u on u.id = s.user_id where u.email = 'vikram.singh@college.example'", UUID.class);
            assertThat(nowTeaching).isEqualTo(vikram);
            postAs(user("vikram.singh"), "/api/v1/sessions/swaps/{id}/accept", null, swapId).andExpect(status().isUnprocessableContent());
        } else {
            // Teacher clash detected at acceptance; the swap stays pending and nothing moved.
            assertThat(result.get("code").asString()).isEqualTo("teacher_busy");
        }
    }

    @Test
    void facultyMayAddAnExtraClassOnlyForTheirOwnOffering() throws Exception {
        Map<String, Object> s = upcomingSession("arjun.das");
        UUID lastSlot = jdbc.queryForObject("select id from time_slots where slot_type = 'CLASS' order by seq desc limit 1", UUID.class);
        Map<String, Object> body = Map.of("offeringId", s.get("offering_id").toString(), "date", s.get("session_date").toString(), "slotId", lastSlot.toString());
        postAs(user("farah.khan"), "/api/v1/sessions/extra", body).andExpect(status().isForbidden());
        JsonNode extra = body(postAs(user("arjun.das"), "/api/v1/sessions/extra", body).andExpect(status().isCreated()));
        assertThat(extra.get("origin").asString()).isEqualTo("EXTRA");
        postAs(user("arjun.das"), "/api/v1/sessions/extra", body).andExpect(status().isConflict());
    }

    // ------------------------------------------------------------------ promotion

    @Test
    void promotionIsPreviewableAndRunsOnlyOncePerTerm() throws Exception {
        Map<String, Object> batch = jdbc.queryForMap("""
                select b.id, b.program_id, b.current_term_no from batches b join programs p on p.id = b.program_id
                where p.code = 'BTECH-MECH' order by b.start_year limit 1
                """);
        UUID batchId = (UUID) batch.get("id");
        int term = (Integer) batch.get("current_term_no");
        for (int i = 0; i < 2; i++) {
            UUID sid = UUID.randomUUID();
            String tag = uniq();
            jdbc.update("""
                    insert into students (id, admission_no, roll_no, full_name, email, program_id, batch_id, current_term_no, admission_date, status, created_at, updated_at)
                    values (?,?,?,?,?,?,?,?, current_date - 400, 'ACTIVE', now(), now())
                    """, sid, "TADM-" + tag, "TROLL-" + tag, "Promo Student " + tag, "promo." + tag + "@college.example",
                    batch.get("program_id"), batchId, i == 0 ? term : term - 1);
        }
        UUID admin = user("admin");
        getAs(user("office"), "/api/v1/students/promotions/preview?batchId={b}", batchId).andExpect(status().isForbidden());
        JsonNode preview = body(getAs(admin, "/api/v1/students/promotions/preview?batchId={b}", batchId).andExpect(status().isOk()));
        assertThat(preview.get("skipped").asInt()).isPositive();
        int eligible = preview.get("eligible").asInt();
        assertThat(eligible).isPositive();

        JsonNode done = body(postAs(admin, "/api/v1/students/promotions", Map.of("batchId", batchId.toString(), "fromTermNo", term))
                .andExpect(status().isOk()));
        assertThat(done.get("eligible").asInt()).isEqualTo(eligible);
        postAs(admin, "/api/v1/students/promotions", Map.of("batchId", batchId.toString(), "fromTermNo", term)).andExpect(status().isConflict());
        Integer history = jdbc.queryForObject("""
                select count(*) from student_enrollments e join students s on s.id = e.student_id
                where s.batch_id = ? and e.reason in ('PROMOTION','GRADUATION')
                """, Integer.class, batchId);
        assertThat(history).isEqualTo(eligible);
    }

    // ------------------------------------------------------------------ biometric import

    @Test
    void biometricImportRecordsKnownStaffAndReportsProblems() throws Exception {
        String empNo = jdbc.queryForObject("select employee_no from staff s join users u on u.id = s.user_id where u.email = 'office@college.example'", String.class);
        String day = LocalDate.now().minusDays(3).toString();
        JsonNode result = body(postAs(user("hr"), "/api/v1/attendance/staff/import", Map.of("rows", List.of(
                Map.of("employeeNo", empNo, "day", day, "checkIn", "09:05", "checkOut", "17:10"),
                Map.of("employeeNo", "EMP-NOPE", "day", day, "checkIn", "09:00")))).andExpect(status().isOk()));
        assertThat(result.get("imported").asInt()).isEqualTo(1);
        assertThat(result.get("problems").toString()).contains("EMP-NOPE");
        postAs(user("anita.rao"), "/api/v1/attendance/staff/import", Map.of("rows", List.of(
                Map.of("employeeNo", empNo, "day", day, "checkIn", "09:05")))).andExpect(status().isForbidden());
    }
}
