package com.college.phase5;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Mentoring (with confidential counselling), certificates and transcripts, research with ethics clearance. */
class Phase5AcademicServicesTest extends Phase5Support {

    @Test
    void advisersRecordMeetingsAndConfidentialNotesStayRestricted() throws Exception {
        NewStudent s = newStudent("tanvi.joshi");
        UUID adviser = newAdviser(s.studentId(), "CSE");
        UUID otherFaculty = newUser("FACULTY", "CSE");
        UUID hod = newUser("HOD", "CSE");
        UUID counsellor = newUser("COUNSELLOR", null);

        Map<String, Object> meeting = new HashMap<>(Map.of("metOn", LocalDate.now().toString(), "mode", "IN_PERSON",
                "summary", "Discussed attendance in Mathematics", "actions", "Attend tutorial hours", "adviserNotes", "Seemed stressed",
                "followUpOn", LocalDate.now().plusDays(14).toString()));
        postAs(otherFaculty, "/api/v1/mentoring/students/{id}/meetings", meeting, s.studentId()).andExpect(status().isNotFound());
        JsonNode d = body(postAs(adviser, "/api/v1/mentoring/students/{id}/meetings", meeting, s.studentId()).andExpect(status().isOk()));
        assertThat(d.get("meetings").get(0).get("followUpStatus").asString()).isEqualTo("OPEN");
        assertThat(body(getAs(adviser, "/api/v1/mentoring/mentees")).findValuesAsString("studentId")).contains(s.studentId().toString());

        // The student sees the shared summary and actions, never the adviser's notes.
        JsonNode mine = body(getAs(s.userId(), "/api/v1/mentoring/me"));
        assertThat(mine.get("meetings").get(0).get("summary").asString()).contains("attendance");
        assertThat(mine.get("meetings").get(0).get("adviserNotes").isNull()).isTrue();
        getAs(s.userId(), "/api/v1/mentoring/students/{id}", s.studentId()).andExpect(status().isNotFound());

        // Confidential counselling: the author and counsellors read it; the HOD sees mentoring but not the note.
        postAs(adviser, "/api/v1/mentoring/students/{id}/counselling", Map.of("category", "WELLBEING", "note", "Family difficulties; referred"), s.studentId())
                .andExpect(status().isOk());
        JsonNode asHod = body(getAs(hod, "/api/v1/mentoring/students/{id}", s.studentId()).andExpect(status().isOk()));
        assertThat(asHod.get("counselling").size()).isZero();
        assertThat(asHod.get("meetings").size()).isEqualTo(1);
        JsonNode asCounsellor = body(getAs(counsellor, "/api/v1/mentoring/students/{id}", s.studentId()).andExpect(status().isOk()));
        assertThat(asCounsellor.get("counselling").size()).isEqualTo(1);
        assertThat(asCounsellor.get("canSeeConfidential").asBoolean()).isTrue();
        Integer audited = jdbc.queryForObject("select count(*) from audit_events where action = 'counselling.view' and entity_id = ?",
                Integer.class, s.studentId().toString());
        assertThat(audited).isGreaterThanOrEqualTo(1);

        String meetingId = d.get("meetings").get(0).get("id").asString();
        JsonNode done = body(putAs(adviser, "/api/v1/mentoring/meetings/{id}/follow-up", Map.of("status", "DONE", "note", "Attending now"), meetingId)
                .andExpect(status().isOk()));
        assertThat(done.get("meetings").get(0).get("followUpStatus").asString()).isEqualTo("DONE");
        Map<String, Object> future = new HashMap<>(meeting);
        future.put("metOn", LocalDate.now().plusDays(1).toString());
        postAs(adviser, "/api/v1/mentoring/students/{id}/meetings", future, s.studentId()).andExpect(status().isBadRequest());
    }

    @Test
    void certificatesAreIssuedWithSerialsVerifiedPubliclyAndRevoked() throws Exception {
        NewStudent s = newStudent("tanvi.joshi");
        UUID office = user("office");

        JsonNode req = body(postAs(s.userId(), "/api/v1/certificates/requests", Map.of("certType", "BONAFIDE", "purpose", "Bank account")).andExpect(status().isCreated()));
        postAs(s.userId(), "/api/v1/certificates/requests", Map.of("certType", "BONAFIDE", "purpose", "Again")).andExpect(status().isConflict());
        postAs(s.userId(), "/api/v1/certificates/requests/{id}/issue", Map.of(), req.get("id").asString()).andExpect(status().isForbidden());
        JsonNode issued = body(postAs(office, "/api/v1/certificates/requests/{id}/issue", Map.of(), req.get("id").asString()).andExpect(status().isOk()));
        assertThat(issued.get("status").asString()).isEqualTo("ISSUED");
        assertThat(issued.get("serialNo").asString()).startsWith("BON-");

        JsonNode cert = body(getAs(s.userId(), "/api/v1/certificates/{id}", issued.get("certificateId").asString()).andExpect(status().isOk()));
        assertThat(cert.get("content").get("studentName").asString()).startsWith("Test Student");
        getAs(user("tanvi.joshi"), "/api/v1/certificates/{id}", issued.get("certificateId").asString()).andExpect(status().isNotFound());

        // Public verification shows minimal data only.
        String code = cert.get("verificationCode").asString();
        JsonNode v = body(mvc.perform(get("/api/v1/public/certificates/verify/{code}", code)).andExpect(status().isOk()));
        assertThat(v.get("status").asString()).isEqualTo("VALID");
        assertThat(v.has("rollNo")).isFalse();
        mvc.perform(get("/api/v1/public/certificates/verify/{code}", "NOSUCHCODE1")).andExpect(status().isNotFound());

        postAs(office, "/api/v1/certificates/{id}/revoke", Map.of("reason", "Issued with a wrong purpose"), issued.get("certificateId").asString()).andExpect(status().isOk());
        assertThat(body(mvc.perform(get("/api/v1/public/certificates/verify/{code}", code))).get("status").asString()).isEqualTo("REVOKED");
        postAs(office, "/api/v1/certificates/{id}/revoke", Map.of("reason", "again"), issued.get("certificateId").asString()).andExpect(status().isConflict());
    }

    @Test
    void transcriptsNeedPublishedResultsAndTransferCertificatesNeedApprovalAndNoDues() throws Exception {
        NewStudent s = newStudent("tanvi.joshi");
        UUID office = user("office");
        postAs(s.userId(), "/api/v1/certificates/requests", Map.of("certType", "TRANSCRIPT", "purpose", "Higher studies")).andExpect(status().isUnprocessableContent());

        publishResult(s.studentId(), "MA101", "A", "8", true);
        publishResult(s.studentId(), "CS103", "O", "10", true);
        JsonNode tr = body(postAs(s.userId(), "/api/v1/certificates/requests", Map.of("certType", "TRANSCRIPT", "purpose", "Higher studies")).andExpect(status().isCreated()));
        JsonNode issued = body(postAs(office, "/api/v1/certificates/requests/{id}/issue", Map.of(), tr.get("id").asString()).andExpect(status().isOk()));
        JsonNode content = body(getAs(s.userId(), "/api/v1/certificates/{id}", issued.get("certificateId").asString())).get("content");
        assertThat(content.get("lines").size()).isEqualTo(2);
        assertThat(new BigDecimal(content.get("cgpa").asString())).isEqualByComparingTo("9.00");

        // Transfer certificate: office and principal approve first; then fees must be settled before issue.
        JsonNode tc = body(postAs(s.userId(), "/api/v1/certificates/requests", Map.of("certType", "TRANSFER", "purpose", "Moving city")).andExpect(status().isCreated()));
        assertThat(tc.get("status").asString()).isEqualTo("IN_APPROVAL");
        postAs(office, "/api/v1/certificates/requests/{id}/issue", Map.of(), tc.get("id").asString()).andExpect(status().isUnprocessableContent());
        approveFully(tc.get("approvalRequestId").asString());
        jdbc.update("""
                insert into fee_obligations (id, student_id, fee_head_id, description, amount, currency, due_date, status, created_at, updated_at)
                select gen_random_uuid(), ?, id, 'Test dues', 500, 'INR', current_date - 1, 'OPEN', now(), now() from fee_heads limit 1
                """, s.studentId());
        JsonNode blocked = body(postAs(office, "/api/v1/certificates/requests/{id}/issue", Map.of(), tc.get("id").asString()).andExpect(status().isUnprocessableContent()));
        assertThat(blocked.get("code").asString()).isEqualTo("dues_outstanding");
        postAs(office, "/api/v1/certificates/requests/{id}/reject", Map.of("note", "Clear fees first"), tc.get("id").asString()).andExpect(status().isOk());
    }

    @Test
    void researchNeedsEthicsApprovalBeforeItStartsAndDoisAreUnique() throws Exception {
        UUID pi = newUser("FACULTY", "CSE");
        UUID other = newUser("FACULTY", "CSE");
        Map<String, Object> in = new HashMap<>(Map.of("title", "Study on learning analytics " + UUID.randomUUID(), "ethicsRequired", true,
                "fundingAgency", "State Research Council", "grantAmount", 250000, "startDate", LocalDate.now().toString()));
        JsonNode p = body(postAs(pi, "/api/v1/research/projects", in).andExpect(status().isCreated()));
        String id = p.get("id").asString();
        assertThat(p.get("ethicsStatus").asString()).isEqualTo("NOT_SUBMITTED");

        postAs(pi, "/api/v1/research/projects/{id}/status", Map.of("status", "ACTIVE"), id).andExpect(status().isUnprocessableContent());
        postAs(pi, "/api/v1/research/projects/{id}/ethics", Map.of(), id).andExpect(status().isUnprocessableContent());
        postAs(other, "/api/v1/research/projects/{id}/status", Map.of("status", "CLOSED"), id).andExpect(status().isForbidden());
        attachFile("ResearchProject", UUID.fromString(id), pi);
        JsonNode pending = body(postAs(pi, "/api/v1/research/projects/{id}/ethics", Map.of(), id).andExpect(status().isOk()));
        assertThat(pending.get("ethicsStatus").asString()).isEqualTo("PENDING");
        approveFully(pending.get("ethicsRequestId").asString());
        JsonNode active = body(postAs(pi, "/api/v1/research/projects/{id}/status", Map.of("status", "ACTIVE"), id).andExpect(status().isOk()));
        assertThat(active.get("ethicsStatus").asString()).isEqualTo("APPROVED");
        assertThat(active.get("status").asString()).isEqualTo("ACTIVE");

        postAs(pi, "/api/v1/research/projects/{id}/collaborators", Map.of("userId", other, "role", "CO_INVESTIGATOR"), id).andExpect(status().isOk());
        postAs(pi, "/api/v1/research/projects/{id}/collaborators", Map.of("userId", other, "role", "CO_INVESTIGATOR"), id).andExpect(status().isConflict());

        String doi = "10.5555/test." + UUID.randomUUID();
        Map<String, Object> pub = new HashMap<>(Map.of("projectId", id, "pubType", "JOURNAL", "title", "Predicting attendance shortfalls",
                "authors", "A. Author, B. Author", "venue", "Journal of Education Data", "pubYear", 2026, "doi", doi));
        postAs(other, "/api/v1/research/publications", pub).andExpect(status().isCreated());
        pub.put("doi", doi.toUpperCase());
        postAs(pi, "/api/v1/research/publications", pub).andExpect(status().isConflict());
        getAs(user("tanvi.joshi"), "/api/v1/research/projects").andExpect(status().isForbidden());
    }
}
