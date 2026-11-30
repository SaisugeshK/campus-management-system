package com.college.phase5;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Placements (eligibility, one accepted offer) and quality (anonymous feedback, restricted results, accreditation). */
class Phase5PlacementQualityTest extends Phase5Support {

    private String company(UUID officer) throws Exception {
        return body(postAs(officer, "/api/v1/placements/companies", Map.of("name", "Example Systems " + UUID.randomUUID(), "sector", "Software"))
                .andExpect(status().isCreated())).get("id").asString();
    }

    private String openDrive(UUID officer, String companyId, String kind, Double minCgpa) throws Exception {
        UUID program = jdbc.queryForObject("select id from programs where code = 'BTECH-CSE'", UUID.class);
        Map<String, Object> in = new HashMap<>(Map.of("companyId", companyId, "kind", kind, "title", kind + " drive " + UUID.randomUUID(),
                "roleTitle", "Graduate Engineer", "packageAmount", 600000, "applicationDeadline", Instant.now().plus(5, ChronoUnit.DAYS).toString(),
                "driveDate", LocalDate.now().plusDays(10).toString(), "programIds", List.of(program)));
        if (minCgpa != null) in.put("minCgpa", minCgpa);
        String id = body(postAs(officer, "/api/v1/placements/drives", in).andExpect(status().isCreated())).get("id").asString();
        postAs(officer, "/api/v1/placements/drives/{id}/status", Map.of("status", "OPEN"), id).andExpect(status().isOk());
        return id;
    }

    @Test
    void eligibleStudentsApplyAndHoldAtMostOneAcceptedPlacement() throws Exception {
        UUID officer = user("placement");
        NewStudent s = newStudent("tanvi.joshi");
        NewStudent weak = newStudent("tanvi.joshi");
        publishResult(s.studentId(), "MA101", "A+", "9", true);
        String companyA = company(officer);
        String driveA = openDrive(officer, companyA, "PLACEMENT", 7.0);
        String driveB = openDrive(officer, company(officer), "PLACEMENT", null);
        String intern = openDrive(officer, company(officer), "INTERNSHIP", null);

        // Eligibility: CGPA below the minimum (no graded results) is refused with the reason.
        JsonNode refused = body(postAs(weak.userId(), "/api/v1/placements/drives/{id}/apply", Map.of(), driveA).andExpect(status().isUnprocessableContent()));
        assertThat(refused.get("detail").asString()).contains("CGPA");
        JsonNode drive = body(getAs(s.userId(), "/api/v1/placements/drives/{id}", driveA));
        assertThat(drive.get("myEligibility").get("eligible").asBoolean()).isTrue();

        String appA = body(postAs(s.userId(), "/api/v1/placements/drives/{id}/apply", Map.of(), driveA).andExpect(status().isCreated())).get("id").asString();
        postAs(s.userId(), "/api/v1/placements/drives/{id}/apply", Map.of(), driveA).andExpect(status().isConflict());
        String appB = body(postAs(s.userId(), "/api/v1/placements/drives/{id}/apply", Map.of(), driveB).andExpect(status().isCreated())).get("id").asString();
        String appI = body(postAs(s.userId(), "/api/v1/placements/drives/{id}/apply", Map.of(), intern).andExpect(status().isCreated())).get("id").asString();
        getAs(s.userId(), "/api/v1/placements/drives/{id}/applications", driveA).andExpect(status().isForbidden());

        // Offer before selection is refused; select, offer, accept.
        postAs(officer, "/api/v1/placements/applications/{id}/offer", Map.of(), appA).andExpect(status().isUnprocessableContent());
        postAs(officer, "/api/v1/placements/applications/{id}/status", Map.of("status", "SHORTLISTED"), appA).andExpect(status().isOk());
        postAs(officer, "/api/v1/placements/applications/{id}/status", Map.of("status", "SELECTED", "note", "Cleared all rounds"), appA).andExpect(status().isOk());
        JsonNode offered = body(postAs(officer, "/api/v1/placements/applications/{id}/offer", Map.of("joiningDate", LocalDate.now().plusMonths(6).toString()), appA)
                .andExpect(status().isOk()));
        String offerId = offered.get("offer").get("id").asString();
        postAs(weak.userId(), "/api/v1/placements/offers/{id}/respond", Map.of("accept", true), offerId).andExpect(status().isNotFound());
        JsonNode accepted = body(postAs(s.userId(), "/api/v1/placements/offers/{id}/respond", Map.of("accept", true), offerId).andExpect(status().isOk()));
        assertThat(accepted.get("offer").get("status").asString()).isEqualTo("ACCEPTED");

        // Other open placement applications are withdrawn; internships are not affected; new placement drives are closed to them.
        JsonNode mine = body(getAs(s.userId(), "/api/v1/placements/applications/mine"));
        for (JsonNode a : mine) {
            if (a.get("id").asString().equals(appB)) assertThat(a.get("status").asString()).isEqualTo("WITHDRAWN");
            if (a.get("id").asString().equals(appI)) assertThat(a.get("status").asString()).isEqualTo("APPLIED");
        }
        String driveC = openDrive(officer, company(officer), "PLACEMENT", null);
        postAs(s.userId(), "/api/v1/placements/drives/{id}/apply", Map.of(), driveC).andExpect(status().isUnprocessableContent());

        JsonNode stats = body(getAs(officer, "/api/v1/placements/stats"));
        assertThat(stats.get("placed").asInt()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void courseFeedbackIsAnonymousOncePerClassAndResultsAreRestricted() throws Exception {
        UUID quality = user("quality");
        UUID term = activeTerm();
        Map<String, Object> in = new HashMap<>(Map.of("title", "Mid-semester course feedback " + UUID.randomUUID(), "kind", "COURSE_FEEDBACK",
                "audience", "STUDENTS", "termId", term, "anonymous", true, "minResponses", 2,
                "opensAt", Instant.now().minus(1, ChronoUnit.HOURS).toString(), "closesAt", Instant.now().plus(3, ChronoUnit.DAYS).toString(),
                "questions", List.of(Map.of("text", "The teacher explains clearly", "qtype", "RATING", "required", true),
                        Map.of("text", "Pace of the course", "qtype", "CHOICE", "options", "Too slow|Right|Too fast", "required", true),
                        Map.of("text", "Any comments", "qtype", "TEXT", "required", false))));
        postAs(user("tanvi.joshi"), "/api/v1/surveys", in).andExpect(status().isForbidden());
        JsonNode survey = body(postAs(quality, "/api/v1/surveys", in).andExpect(status().isCreated()));
        String id = survey.get("id").asString();
        postAs(quality, "/api/v1/surveys/{id}/status", Map.of("status", "OPEN"), id).andExpect(status().isOk());

        NewStudent a = newStudent("tanvi.joshi");
        NewStudent b = newStudent("tanvi.joshi");
        JsonNode forA = body(getAs(a.userId(), "/api/v1/surveys/{id}", id));
        assertThat(forA.get("myTargets").size()).isGreaterThan(0);
        String offering = forA.get("myTargets").get(0).get("offeringId").asString();
        List<String> qs = forA.get("questions").findValuesAsString("id");

        Map<String, Object> answers = Map.of("offeringId", offering, "answers", List.of(
                Map.of("questionId", qs.get(0), "rating", 4), Map.of("questionId", qs.get(1), "choice", "Right"),
                Map.of("questionId", qs.get(2), "text", "More examples please")));
        postAs(a.userId(), "/api/v1/surveys/{id}/responses", Map.of("offeringId", offering, "answers", List.of(
                Map.of("questionId", qs.get(0), "rating", 4), Map.of("questionId", qs.get(1), "choice", "Sideways"))), id).andExpect(status().isBadRequest());
        postAs(a.userId(), "/api/v1/surveys/{id}/responses", answers, id).andExpect(status().isCreated());
        postAs(a.userId(), "/api/v1/surveys/{id}/responses", answers, id).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select count(*) from survey_responses where survey_id = ?::uuid and respondent is not null", Integer.class, id)).isZero();

        // The class teacher sees nothing while the survey is open, and only ratings (no comments) once closed with enough answers.
        UUID teacher = jdbc.queryForObject("select st.user_id from course_offerings o join staff st on st.id = o.staff_id where o.id = ?::uuid", UUID.class, offering);
        getAs(teacher, "/api/v1/surveys/{id}/results", id).andExpect(status().isUnprocessableContent());
        postAs(b.userId(), "/api/v1/surveys/{id}/responses", Map.of("offeringId", offering, "answers", List.of(
                Map.of("questionId", qs.get(0), "rating", 2), Map.of("questionId", qs.get(1), "choice", "Too fast"))), id).andExpect(status().isCreated());
        postAs(quality, "/api/v1/surveys/{id}/status", Map.of("status", "CLOSED"), id).andExpect(status().isOk());

        JsonNode full = body(getAs(quality, "/api/v1/surveys/{id}/results", id).andExpect(status().isOk()));
        assertThat(full.get("fullAccess").asBoolean()).isTrue();
        assertThat(full.get("groups").get(0).get("questions").get(2).get("comments").toString()).contains("More examples please");
        JsonNode own = body(getAs(teacher, "/api/v1/surveys/{id}/results", id).andExpect(status().isOk()));
        assertThat(own.get("fullAccess").asBoolean()).isFalse();
        JsonNode group = own.get("groups").get(0);
        assertThat(group.get("suppressed").asBoolean()).isFalse();
        assertThat(group.get("questions").get(0).get("averageRating").asDouble()).isEqualTo(3.0);
        assertThat(group.get("questions").get(2).get("comments").size()).isZero();
        getAs(newUser("FACULTY", "ECE"), "/api/v1/surveys/{id}/results", id).andExpect(status().isNotFound());
        postAs(b.userId(), "/api/v1/surveys/{id}/responses", answers, id).andExpect(status().isUnprocessableContent());
    }

    @Test
    void accreditationEvidenceIsForQualityStaffOnly() throws Exception {
        UUID quality = user("quality");
        Map<String, Object> in = new HashMap<>(Map.of("framework", "NAAC", "criterion", "2.3.1", "title", "Student-centric learning methods",
                "academicYear", "2025-26", "status", "DRAFT"));
        JsonNode e = body(postAs(quality, "/api/v1/accreditation", in).andExpect(status().isCreated()));
        in.put("status", "READY");
        in.put("version", e.get("version").asLong());
        assertThat(body(putAs(quality, "/api/v1/accreditation/{id}", in, e.get("id").asString()).andExpect(status().isOk())).get("status").asString()).isEqualTo("READY");
        putAs(quality, "/api/v1/accreditation/{id}", in, e.get("id").asString()).andExpect(status().isConflict());
        getAs(newUser("FACULTY", "CSE"), "/api/v1/accreditation").andExpect(status().isForbidden());
        assertThat(body(getAs(quality, "/api/v1/accreditation?framework=NAAC&criterion=2.3")).findValuesAsString("id")).contains(e.get("id").asString());
    }
}
