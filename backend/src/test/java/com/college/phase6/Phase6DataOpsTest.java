package com.college.phase6;

import com.college.dataops.Csv;
import com.college.dataops.ExportService;
import com.college.phase3.Phase3Support;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Imports (validate, preview, commit once), academic-year rollover (preview, idempotent) and report exports (queued, scoped). */
class Phase6DataOpsTest extends Phase3Support {

    @Autowired
    ExportService exports;

    @Autowired
    com.college.identity.service.AdminBootstrap adminBootstrap;

    @Test
    void firstAdministratorIsCreatedOnlyWhenThereIsNone() {
        // The test database already has a Super Admin, so the bootstrap must not create another.
        String email = "boot." + uniq() + "@example.org";
        assertThat(adminBootstrap.bootstrap(email)).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, email)).isZero();
    }

    private static String uniq() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private String cseBatchName() {
        return jdbc.queryForObject("select b.name from batches b join programs p on p.id = b.program_id where p.code = 'BTECH-CSE' order by b.start_year desc limit 1", String.class);
    }

    @Test
    void studentImportsAreValidatedPreviewedAndCommittedOnce() throws Exception {
        UUID office = user("office");
        String batch = cseBatchName();
        String a = uniq();
        String b = uniq();
        String header = "full_name,email,program_code,batch_name,section_name,date_of_birth,guardian_name,guardian_email,guardian_phone\n";
        String bad = header
                + "Import One " + a + ",imp." + a + "@example.org,BTECH-CSE," + batch + ",A,2008-01-02,Parent " + a + ",par." + a + "@example.org,+91 90000 11111\n"
                + "Import Bad,imp.bad." + a + "@example.org,NO-SUCH,2026-2030,,2008-13-40,,,\n"
                + "Import Dup,imp." + a + "@example.org,BTECH-CSE," + batch + ",,,,,\n";
        JsonNode job = body(postAs(office, "/api/v1/imports", Map.of("kind", "STUDENTS", "fileName", "students.csv", "csv", bad)).andExpect(status().isCreated()));
        assertThat(job.get("status").asString()).isEqualTo("VALIDATED");
        assertThat(job.get("totalRows").asInt()).isEqualTo(3);
        assertThat(job.get("errorRows").asInt()).isEqualTo(2);
        assertThat(job.get("errors").findValuesAsString("field")).contains("program_code", "date_of_birth", "email");
        postAs(office, "/api/v1/imports/{id}/commit", Map.of(), job.get("id").asString()).andExpect(status().isUnprocessableContent());
        postAs(office, "/api/v1/imports/{id}/discard", Map.of(), job.get("id").asString()).andExpect(status().isOk());

        String good = header
                + "Import One " + a + ",imp." + a + "@example.org,BTECH-CSE," + batch + ",A,2008-01-02,Parent " + a + ",par." + a + "@example.org,+91 90000 11111\n"
                + "\"Import, Two " + b + "\",imp." + b + "@example.org,btech-cse," + batch + ",,,,,\n";
        JsonNode ok = body(postAs(office, "/api/v1/imports", Map.of("kind", "STUDENTS", "csv", good)).andExpect(status().isCreated()));
        assertThat(ok.get("errorRows").asInt()).isZero();
        postAs(user("principal"), "/api/v1/imports/{id}/commit", Map.of(), ok.get("id").asString()).andExpect(status().isForbidden());
        JsonNode done = body(postAs(office, "/api/v1/imports/{id}/commit", Map.of(), ok.get("id").asString()).andExpect(status().isOk()));
        assertThat(done.get("status").asString()).isEqualTo("COMMITTED");
        assertThat(done.get("result").get("created").asInt()).isEqualTo(2);
        postAs(office, "/api/v1/imports/{id}/commit", Map.of(), ok.get("id").asString()).andExpect(status().isConflict());

        Map<String, Object> s1 = jdbc.queryForMap("select * from students where email = ?", "imp." + a + "@example.org");
        assertThat(s1.get("user_id")).isNotNull();
        assertThat((String) s1.get("roll_no")).isNotBlank();
        assertThat(jdbc.queryForObject("select count(*) from guardian_student_links where student_id = ?", Integer.class, s1.get("id"))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select full_name from students where email = ?", String.class, "imp." + b + "@example.org")).isEqualTo("Import, Two " + b);
        assertThat(jdbc.queryForObject("select count(*) from student_enrollments where student_id = ? and reason = 'IMPORT'", Integer.class, s1.get("id"))).isEqualTo(1);

        // The same people cannot be imported twice.
        JsonNode again = body(postAs(office, "/api/v1/imports", Map.of("kind", "STUDENTS", "csv", good)).andExpect(status().isCreated()));
        assertThat(again.get("errorRows").asInt()).isEqualTo(2);
        postAs(newUser("FACULTY", "CSE"), "/api/v1/imports", Map.of("kind", "STUDENTS", "csv", good)).andExpect(status().isForbidden());
        postAs(office, "/api/v1/imports", Map.of("kind", "STUDENTS", "csv", "name,email\nx,y\n")).andExpect(status().isBadRequest());
        String template = getAs(office, "/api/v1/imports/templates/STUDENTS").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(template).startsWith("full_name,email,program_code");
    }

    @Test
    void staffImportCreatesOnboardingRecordsWithAccounts() throws Exception {
        UUID hr = user("hr");
        String a = uniq();
        String csv = "full_name,email,department_code,staff_type,designation,joining_date,employee_no\n"
                + "Dr. Import " + a + ",staff." + a + "@example.org,CSE,TEACHING,Assistant Professor," + LocalDate.now() + ",LEG-" + a + "\n"
                + "Clerk " + a + ",clerk." + a + "@example.org,ECE,non_teaching,Office Assistant," + LocalDate.now() + ",\n";
        JsonNode job = body(postAs(hr, "/api/v1/imports", Map.of("kind", "STAFF", "csv", csv)).andExpect(status().isCreated()));
        assertThat(job.get("errorRows").asInt()).isZero();
        body(postAs(hr, "/api/v1/imports/{id}/commit", Map.of(), job.get("id").asString()).andExpect(status().isOk()));
        Map<String, Object> s = jdbc.queryForMap("select * from staff where email = ?", "staff." + a + "@example.org");
        assertThat(s.get("employee_no")).isEqualTo("LEG-" + a);
        assertThat(s.get("status")).isEqualTo("ONBOARDING");
        assertThat(jdbc.queryForObject("""
                select count(*) from user_roles ur join roles r on r.id = ur.role_id where ur.user_id = ? and r.code = 'FACULTY'
                """, Integer.class, s.get("user_id"))).isEqualTo(1);
        postAs(user("office"), "/api/v1/imports", Map.of("kind", "STAFF", "csv", csv)).andExpect(status().isForbidden());
    }

    @Test
    void rolloverIsPreviewableIdempotentAndKeepsHistory() throws Exception {
        UUID admin = user("admin");
        int y = 3000 + ThreadLocalRandom.current().nextInt(5000);
        String tag = uniq();
        UUID year = UUID.randomUUID();
        jdbc.update("insert into academic_years (id, name, start_date, end_date, is_current, created_at, updated_at) values (?,?,?,?, false, now(), now())",
                year, "Test " + y + "-" + String.format("%02d", (y + 1) % 100), LocalDate.of(2040, 6, 1), LocalDate.of(2041, 5, 31));
        jdbc.update("insert into terms (id, academic_year_id, name, term_type, start_date, end_date, status, created_at, updated_at) values (?,?,?, 'ODD', ?, ?, 'ACTIVE', now(), now())",
                UUID.randomUUID(), year, "Odd Semester " + y, LocalDate.of(2040, 6, 1), LocalDate.of(2040, 11, 30));
        UUID program = UUID.randomUUID();
        jdbc.update("insert into programs (id, department_id, code, name, duration_terms, created_at, updated_at) values (?,?,?,?, 2, now(), now())",
                program, seed.dept("CSE"), "TST-" + tag, "Test programme " + tag);
        UUID continuing = UUID.randomUUID();
        UUID finalYear = UUID.randomUUID();
        jdbc.update("insert into batches (id, program_id, name, start_year, end_year, current_term_no, created_at, updated_at) values (?,?, 'B1', 2040, 2041, 1, now(), now())", continuing, program);
        jdbc.update("insert into batches (id, program_id, name, start_year, end_year, current_term_no, created_at, updated_at) values (?,?, 'B0', 2039, 2040, 2, now(), now())", finalYear, program);
        UUID moving = student(program, continuing, 1, tag + "a");
        UUID behind = student(program, continuing, 0, tag + "b");
        UUID leaving = student(program, finalYear, 2, tag + "c");

        String batches = continuing + "," + finalYear;
        JsonNode preview = body(getAs(admin, "/api/v1/rollover/preview?fromYearId={y}&batchIds={b}", year, batches).andExpect(status().isOk()));
        assertThat(preview.get("newYearName").asString()).isEqualTo("Test " + (y + 1) + "-" + String.format("%02d", (y + 2) % 100));
        assertThat(preview.get("terms").get(0).get("name").asString()).isEqualTo("Odd Semester " + (y + 1));
        assertThat(preview.get("alreadyRolledOver").asBoolean()).isFalse();
        assertThat(preview.get("warnings").toString()).contains("not closed");
        getAs(user("principal"), "/api/v1/rollover/preview?fromYearId={y}", year).andExpect(status().isForbidden());

        Map<String, Object> body = new HashMap<>(Map.of("fromYearId", year, "batchIds", List.of(continuing, finalYear)));
        JsonNode first = body(postAs(admin, "/api/v1/rollover", body).andExpect(status().isOk()));
        assertThat(first.get("termsCreated").asInt()).isEqualTo(1);
        assertThat(first.get("newYearIsCurrent").asBoolean()).isFalse();
        JsonNode second = body(postAs(admin, "/api/v1/rollover", body).andExpect(status().isOk()));
        assertThat(second.get("ranAt").asString()).isEqualTo(first.get("ranAt").asString());

        assertThat(jdbc.queryForObject("select current_term_no from students where id = ?", Integer.class, moving)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select current_term_no from students where id = ?", Integer.class, behind)).isEqualTo(0);
        assertThat(jdbc.queryForObject("select status from students where id = ?", String.class, leaving)).isEqualTo("GRADUATED");
        assertThat(jdbc.queryForObject("select status from batches where id = ?", String.class, finalYear)).isEqualTo("GRADUATED");
        assertThat(jdbc.queryForObject("select count(*) from terms where academic_year_id = ? and status = 'CLOSED'", Integer.class, year)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from academic_years where name = ?", Integer.class, preview.get("newYearName").asString())).isEqualTo(1);
        assertThat(body(getAs(admin, "/api/v1/rollover/preview?fromYearId={y}&batchIds={b}", year, continuing)).get("alreadyRolledOver").asBoolean()).isTrue();
    }

    private UUID student(UUID program, UUID batch, int term, String tag) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into students (id, admission_no, roll_no, full_name, email, program_id, batch_id, current_term_no, admission_date, status, created_at, updated_at)
                values (?,?,?,?,?,?,?,?, current_date - 400, 'ACTIVE', now(), now())
                """, id, "RADM-" + tag, "RROLL-" + tag, "Rollover " + tag, "roll." + tag + "@college.example", program, batch, term);
        return id;
    }

    @Test
    void exportsRunInTheBackgroundAreScopedAndPrivate() throws Exception {
        UUID principal = user("principal");
        JsonNode reports = body(getAs(principal, "/api/v1/exports/reports"));
        assertThat(reports.findValuesAsString("code")).contains("STUDENTS", "AUDIT", "FEE_DUES");
        assertThat(body(getAs(newUser("FACULTY", "CSE"), "/api/v1/exports/reports")).size()).isZero();

        JsonNode job = body(postAs(principal, "/api/v1/exports", Map.of("report", "STUDENTS", "params", Map.of("status", "ACTIVE"))).andExpect(status().isAccepted()));
        assertThat(job.get("status").asString()).isEqualTo("QUEUED");
        exports.runPending();
        JsonNode done = body(getAs(principal, "/api/v1/exports/{id}", job.get("id").asString()));
        assertThat(done.get("status").asString()).isEqualTo("DONE");
        assertThat(done.get("rowCount").asInt()).isGreaterThan(5);
        String fileId = done.get("fileId").asString();
        String csv = getAs(principal, "/api/v1/files/{id}/content", fileId).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).contains("Roll no,Admission no,Name");
        getAs(user("accounts"), "/api/v1/exports/{id}", job.get("id").asString()).andExpect(status().isNotFound());
        assertThat(getAs(user("accounts"), "/api/v1/files/{id}/content", fileId).andReturn().getResponse().getStatus()).isIn(403, 404);

        // Accounts may export fee dues but not the audit log; audit ranges are capped.
        postAs(user("accounts"), "/api/v1/exports", Map.of("report", "AUDIT", "params", Map.of("from", "2026-01-01", "to", "2026-01-05"))).andExpect(status().isForbidden());
        postAs(user("accounts"), "/api/v1/exports", Map.of("report", "FEE_DUES", "params", Map.of())).andExpect(status().isAccepted());
        postAs(principal, "/api/v1/exports", Map.of("report", "AUDIT", "params", Map.of("from", "2026-01-01", "to", "2026-03-01"))).andExpect(status().isBadRequest());
        postAs(principal, "/api/v1/exports", Map.of("report", "RESULTS", "params", Map.of())).andExpect(status().isBadRequest());
        exports.runPending();
    }

    @Test
    void csvCellsCannotRunAsSpreadsheetFormulas() {
        assertThat(Csv.line(List.of("=HYPERLINK(\"x\")", "+1", "@SUM(A1)", "plain", -5))).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\",'+1,'@SUM(A1),plain,-5\r\n");
        assertThat(Csv.parse("a,\"b,c\",\"d\"\"e\"\r\n1,2,3\n")).containsExactly(List.of("a", "b,c", "d\"e"), List.of("1", "2", "3"));
    }
}
