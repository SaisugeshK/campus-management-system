package com.college.phase4;

import com.college.phase3.Phase3Support;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Event / trip permissions: details checked on submission, approved requests on the calendar, capped participants. */
class Phase4EventsTest extends Phase3Support {

    private String request(UUID requester, String type, Map<String, Object> payload) throws Exception {
        Map<String, Object> body = Map.of("requestType", type, "title", type + " " + UUID.randomUUID(),
                "departmentId", seed.dept("CSE").toString(), "payload", json.writeValueAsString(payload), "submit", true);
        return body(postAs(requester, "/api/v1/requests", body).andExpect(status().isCreated())).get("request").get("id").asString();
    }

    private String eventOf(String requestId) {
        return jdbc.queryForObject("select id from campus_events where request_id = ?::uuid", String.class, requestId);
    }

    @Test
    void approvedVisitIsScheduledWithCappedParticipantsWhoConfirm() throws Exception {
        UUID organizer = newUser("FACULTY", "CSE");
        String date = LocalDate.now().plusDays(20).toString();
        String req = request(organizer, "INDUSTRIAL_VISIT", Map.of("company", "Example Works", "location", "Pune", "date", date,
                "students", 2, "description", "Plant visit"));
        assertThat(jdbc.queryForObject("select count(*) from campus_events where request_id = ?::uuid", Integer.class, req)).isZero();
        approveFully(req);
        String id = eventOf(req);

        JsonNode calendar = body(getAs(user("tanvi.joshi"), "/api/v1/events?from={f}&to={t}", date, date));
        assertThat(calendar.findValuesAsString("id")).contains(id);
        JsonNode ev = body(getAs(organizer, "/api/v1/events/{id}", id)).get("event");
        assertThat(ev.get("capacity").asInt()).isEqualTo(2);
        assertThat(ev.get("venue").asString()).isEqualTo("Pune");
        assertThat(ev.get("canManage").asBoolean()).isTrue();

        UUID a = studentId("tanvi.joshi");
        UUID b = studentId("aarav.kumar");
        UUID c = studentId("ishaan.patel");
        postAs(organizer, "/api/v1/events/{id}/participants", Map.of("studentIds", List.of(a, b, c)), id).andExpect(status().isUnprocessableContent());
        postAs(newUser("FACULTY", "CSE"), "/api/v1/events/{id}/participants", Map.of("studentIds", List.of(a)), id).andExpect(status().isForbidden());
        JsonNode detail = body(postAs(organizer, "/api/v1/events/{id}/participants", Map.of("studentIds", List.of(a, b)), id).andExpect(status().isOk()));
        assertThat(detail.get("participants").size()).isEqualTo(2);
        // Adding someone already on the list is harmless; a new one is over the cap.
        postAs(organizer, "/api/v1/events/{id}/participants", Map.of("studentIds", List.of(a)), id).andExpect(status().isOk());
        postAs(organizer, "/api/v1/events/{id}/participants", Map.of("studentIds", List.of(c)), id).andExpect(status().isUnprocessableContent());

        // The student sees the trip and confirms; someone not on it cannot.
        JsonNode mine = body(getAs(user("tanvi.joshi"), "/api/v1/events/mine"));
        assertThat(mine.findValuesAsString("id")).contains(id);
        JsonNode consent = body(postAs(user("tanvi.joshi"), "/api/v1/events/{id}/consent", Map.of("confirm", true), id).andExpect(status().isOk()));
        assertThat(consent.get("myConsent").asString()).isEqualTo("CONFIRMED");
        assertThat(consent.get("confirmed").asInt()).isEqualTo(1);
        assertThat(body(getAs(user("tanvi.joshi"), "/api/v1/events/{id}", id)).get("participants").size()).as("students do not see the list").isZero();
        postAs(user("ishaan.patel"), "/api/v1/events/{id}/consent", Map.of("confirm", true), id).andExpect(status().isNotFound());

        // Revoking the approval cancels the calendar entry and tells the participants.
        postAs(user("principal"), "/api/v1/requests/{id}/revoke", Map.of("reason", "Site closed"), req).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select status from campus_events where id = ?::uuid", String.class, id)).isEqualTo("CANCELLED");
        Integer told = jdbc.queryForObject("select count(*) from notifications where user_id = ? and title like 'Cancelled:%' and link = ?",
                Integer.class, user("tanvi.joshi"), "/events/" + id);
        assertThat(told).isEqualTo(1);
        postAs(user("aarav.kumar"), "/api/v1/events/{id}/consent", Map.of("confirm", true), id).andExpect(status().isUnprocessableContent());
    }

    @Test
    void requestDetailsAreCheckedOnSubmission() throws Exception {
        UUID organizer = newUser("FACULTY", "CSE");
        Map<String, Object> backwards = Map.of("startDate", LocalDate.now().plusDays(5).toString(),
                "endDate", LocalDate.now().plusDays(3).toString(), "venue", "Hall A", "description", "x");
        Map<String, Object> body = Map.of("requestType", "EVENT", "title", "Fest " + UUID.randomUUID(),
                "departmentId", seed.dept("CSE").toString(), "payload", json.writeValueAsString(backwards), "submit", true);
        postAs(organizer, "/api/v1/requests", body).andExpect(status().isBadRequest());

        Map<String, Object> past = Map.of("exam", "Cloud certification", "date", LocalDate.now().minusDays(1).toString());
        Map<String, Object> body2 = Map.of("requestType", "EXTERNAL_EXAM", "title", "Exam " + UUID.randomUUID(),
                "departmentId", seed.dept("CSE").toString(), "payload", json.writeValueAsString(past), "submit", true);
        postAs(organizer, "/api/v1/requests", body2).andExpect(status().isUnprocessableContent());

        // A conference permission goes on the calendar but takes no students.
        String req = request(organizer, "CONFERENCE", Map.of("conference", "Systems Conf", "location", "Bengaluru",
                "startDate", LocalDate.now().plusDays(30).toString(), "endDate", LocalDate.now().plusDays(32).toString()));
        approveFully(req);
        String id = eventOf(req);
        postAs(organizer, "/api/v1/events/{id}/participants", Map.of("studentIds", List.of(studentId("tanvi.joshi"))), id)
                .andExpect(status().isUnprocessableContent());
        JsonNode cancelled = body(postAs(organizer, "/api/v1/events/{id}/cancel", Map.of("reason", "Travel not possible"), id).andExpect(status().isOk()));
        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
    }
}
