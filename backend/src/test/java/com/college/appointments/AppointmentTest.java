package com.college.appointments;

import com.college.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Authority calendars and appointments (PLAN.md 6.3). Each test uses its own host so calendars never collide. */
class AppointmentTest extends IntegrationTestBase {

    private UUID host;
    private UUID requester;
    private UUID other;

    @BeforeEach
    void setUpHost() throws Exception {
        host = newUser("FACULTY", "MECH"); // faculty may host; avoid extra HODs (shared test database)
        requester = newUser("FACULTY", "CSE");
        other = newUser("FACULTY", "ECE");
        for (int day = 1; day <= 7; day++) {
            postAs(host, "/api/v1/appointments/availability", Map.of("hostId", host.toString(), "dayOfWeek", day,
                    "startTime", "09:00", "endTime", "12:00", "slotMinutes", 30, "bufferMinutes", 0, "maxPerDay", 4,
                    "validFrom", LocalDate.now().minusDays(1).toString())).andExpect(status().isCreated());
        }
    }

    private List<JsonNode> freeSlots() throws Exception {
        JsonNode slots = body(getAs(requester, "/api/v1/appointments/hosts/{id}/slots?from={f}&to={t}", host,
                LocalDate.now().plusDays(1), LocalDate.now().plusDays(10)).andExpect(status().isOk()));
        List<JsonNode> out = new ArrayList<>();
        slots.forEach(s -> {
            if (s.get("available").asBoolean()) out.add(s);
        });
        assertThat(out).isNotEmpty();
        return out;
    }

    private Map<String, Object> booking(JsonNode slot, String title) {
        Map<String, Object> b = new HashMap<>();
        b.put("hostId", host.toString());
        b.put("startAt", slot.get("startAt").asString());
        b.put("title", title);
        b.put("purpose", "Discuss project " + title);
        return b;
    }

    private JsonNode book(UUID who, JsonNode slot, int expected) throws Exception {
        return body(postAs(who, "/api/v1/appointments", booking(slot, "Meeting " + UUID.randomUUID()))
                .andExpect(status().is(expected)));
    }

    private String id(JsonNode detail) {
        return detail.get("summary").get("id").asString();
    }

    @Test
    void requestReservesSlotAndHostAccepts() throws Exception {
        JsonNode slot = freeSlots().get(0);
        JsonNode d = book(requester, slot, 201);
        assertThat(d.get("summary").get("status").asString()).isEqualTo("PENDING");
        assertThat(d.get("summary").get("reservationExpiresAt").isNull()).isFalse();

        // The slot is shown as booked, without revealing who booked it.
        LocalDate slotDay = Instant.parse(slot.get("startAt").asString()).atZone(java.time.ZoneId.of("Asia/Kolkata")).toLocalDate();
        JsonNode again = body(getAs(other, "/api/v1/appointments/hosts/{id}/slots?from={f}&to={t}", host, slotDay, slotDay));
        JsonNode same = null;
        for (JsonNode s : again) if (s.get("startAt").asString().equals(slot.get("startAt").asString())) same = s;
        assertThat(same.get("available").asBoolean()).isFalse();
        assertThat(same.get("reason").asString()).isEqualTo("Booked");
        assertThat(same.toString()).doesNotContain("Discuss project");

        book(other, slot, 409);

        // Requester cannot decide their own request; host can.
        postAs(requester, "/api/v1/appointments/{id}/decision", Map.of("action", "ACCEPT"), id(d)).andExpect(status().isForbidden());
        JsonNode accepted = body(postAs(host, "/api/v1/appointments/{id}/decision", Map.of("action", "ACCEPT"), id(d))
                .andExpect(status().isOk()));
        assertThat(accepted.get("summary").get("status").asString()).isEqualTo("ACCEPTED");
        // Repeated decisions are rejected.
        postAs(host, "/api/v1/appointments/{id}/decision", Map.of("action", "ACCEPT"), id(d)).andExpect(status().isConflict());

        Integer notified = jdbc.queryForObject("select count(*) from notifications where user_id = ? and title like 'Appointment confirmed:%'",
                Integer.class, requester);
        assertThat(notified).isEqualTo(1);
    }

    @Test
    void concurrentBookingsOfTheSameSlotOnlyOneSucceeds() throws Exception {
        JsonNode slot = freeSlots().get(1);
        List<UUID> people = List.of(requester, other, newUser("FACULTY", "MECH"), newUser("STUDENT", null));
        ExecutorService pool = Executors.newFixedThreadPool(people.size());
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (UUID p : people) {
                Callable<Integer> c = () -> postAs(p, "/api/v1/appointments", booking(slot, "Race " + p))
                        .andReturn().getResponse().getStatus();
                results.add(pool.submit(c));
            }
            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> f : results) codes.add(f.get());
            assertThat(codes).filteredOn(c -> c == 201).hasSize(1);
            assertThat(codes).filteredOn(c -> c == 409).hasSize(people.size() - 1);
        } finally {
            pool.shutdownNow();
        }
        Integer live = jdbc.queryForObject("select count(*) from appointments where host_user_id = ? and start_at = ?::timestamptz",
                Integer.class, host, slot.get("startAt").asString());
        assertThat(live).isEqualTo(1);
    }

    @Test
    void expiredReservationFreesTheSlot() throws Exception {
        JsonNode slot = freeSlots().get(2);
        JsonNode d = book(requester, slot, 201);
        jdbc.update("update appointments set reservation_expires_at = now() - interval '1 minute' where id = ?::uuid", id(d));
        postAs(host, "/api/v1/appointments/{id}/decision", Map.of("action", "ACCEPT"), id(d)).andExpect(status().isConflict());
        // The lapsed reservation no longer blocks the slot; the next booking expires it.
        book(other, slot, 201);
        String st = jdbc.queryForObject("select status from appointments where id = ?::uuid", String.class, id(d));
        assertThat(st).isEqualTo("EXPIRED");
    }

    @Test
    void timesOutsideAvailabilityAndBlockedTimesAreRefused() throws Exception {
        JsonNode slot = freeSlots().get(0);
        Map<String, Object> odd = booking(slot, "Odd time");
        odd.put("startAt", Instant.parse(slot.get("startAt").asString()).plus(7, ChronoUnit.MINUTES).toString());
        postAs(requester, "/api/v1/appointments", odd).andExpect(status().isUnprocessableContent());

        Instant s = Instant.parse(slot.get("startAt").asString());
        postAs(requester, "/api/v1/appointments/blocks", Map.of("hostId", host.toString(), "startAt", s.toString(),
                "endAt", s.plus(1, ChronoUnit.HOURS).toString())).andExpect(status().isForbidden());
        postAs(host, "/api/v1/appointments/blocks", Map.of("hostId", host.toString(), "startAt", s.toString(),
                "endAt", s.plus(1, ChronoUnit.HOURS).toString(), "reason", "Board meeting")).andExpect(status().isCreated());
        book(requester, slot, 409);
    }

    @Test
    void assistantManagesOnlyDelegatedCalendars() throws Exception {
        UUID assistant = user("assistant");
        JsonNode d = book(requester, freeSlots().get(0), 201);
        postAs(assistant, "/api/v1/appointments/{id}/decision", Map.of("action", "ACCEPT"), id(d)).andExpect(status().isNotFound());

        postAs(host, "/api/v1/delegations", Map.of("delegatorId", host.toString(), "delegateId", assistant.toString(),
                "scope", "APPOINTMENTS", "validFrom", Instant.now().minusSeconds(60).toString(),
                "validTo", Instant.now().plus(5, ChronoUnit.DAYS).toString())).andExpect(status().is2xxSuccessful());
        JsonNode accepted = body(postAs(assistant, "/api/v1/appointments/{id}/decision", Map.of("action", "ACCEPT"), id(d))
                .andExpect(status().isOk()));
        assertThat(accepted.get("decidedOnBehalfOfName").isNull()).isFalse();
        Integer audited = jdbc.queryForObject("select count(*) from audit_events where action = 'appointment.accept' and actor_id = ? and on_behalf_of = ?",
                Integer.class, assistant, host);
        assertThat(audited).isEqualTo(1);

        // An APPROVALS delegation does not cover calendars.
        UUID host2 = newUser("FACULTY", "MBA");
        postAs(host2, "/api/v1/delegations", Map.of("delegatorId", host2.toString(), "delegateId", assistant.toString(),
                "scope", "APPROVALS", "validFrom", Instant.now().minusSeconds(60).toString(),
                "validTo", Instant.now().plus(5, ChronoUnit.DAYS).toString())).andExpect(status().is2xxSuccessful());
        getAs(assistant, "/api/v1/appointments/availability?hostId={h}", host2).andExpect(status().isForbidden());
    }

    @Test
    void rescheduleNeedsTheOtherSidesConfirmation() throws Exception {
        List<JsonNode> free = freeSlots();
        JsonNode d = book(requester, free.get(0), 201);
        postAs(host, "/api/v1/appointments/{id}/decision", Map.of("action", "ACCEPT"), id(d)).andExpect(status().isOk());

        JsonNode target = free.get(3);
        Map<String, Object> proposal = Map.of("startAt", target.get("startAt").asString(), "endAt", target.get("endAt").asString(),
                "note", "Clash with exam board");
        JsonNode proposed = body(postAs(host, "/api/v1/appointments/{id}/propose", proposal, id(d)).andExpect(status().isOk()));
        assertThat(proposed.get("summary").get("status").asString()).isEqualTo("RESCHEDULE_PROPOSED");
        // The proposer cannot confirm their own proposal.
        postAs(host, "/api/v1/appointments/{id}/proposal-response", Map.of("accept", true), id(d)).andExpect(status().isForbidden());

        // Declining keeps the original accepted time.
        JsonNode declined = body(postAs(requester, "/api/v1/appointments/{id}/proposal-response", Map.of("accept", false), id(d))
                .andExpect(status().isOk()));
        assertThat(declined.get("summary").get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(declined.get("summary").get("startAt").asString()).isEqualTo(free.get(0).get("startAt").asString());

        postAs(host, "/api/v1/appointments/{id}/propose", proposal, id(d)).andExpect(status().isOk());
        JsonNode moved = body(postAs(requester, "/api/v1/appointments/{id}/proposal-response", Map.of("accept", true), id(d))
                .andExpect(status().isOk()));
        assertThat(moved.get("summary").get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(Instant.parse(moved.get("summary").get("startAt").asString())).isEqualTo(Instant.parse(target.get("startAt").asString()));
        // The old slot is free again.
        book(other, free.get(0), 201);
    }

    @Test
    void recurringSeriesIsFiniteAndOccurrencesCanBeCancelledIndividually() throws Exception {
        JsonNode slot = freeSlots().get(0);
        Map<String, Object> b = booking(slot, "Weekly review");
        b.put("recurrence", Map.of("frequency", "WEEKLY", "occurrences", 60));
        postAs(requester, "/api/v1/appointments", b).andExpect(status().isBadRequest());

        b.put("recurrence", Map.of("frequency", "WEEKLY", "occurrences", 3));
        b.put("participantIds", List.of(requester.toString()));
        // Host schedules on own calendar: confirmed directly, requester invited.
        JsonNode d = body(postAs(host, "/api/v1/appointments", b).andExpect(status().isCreated()));
        assertThat(d.get("summary").get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(d.get("series").get("occurrences").asInt()).isEqualTo(3);
        UUID seriesId = UUID.fromString(d.get("series").get("id").asString());
        List<UUID> occ = jdbc.queryForList("select id from appointments where series_id = ? order by occurrence_no", UUID.class, seriesId);
        assertThat(occ).hasSize(3);

        postAs(host, "/api/v1/appointments/{id}/cancel", Map.of("reason", "Holiday week", "scope", "SINGLE"), occ.get(1))
                .andExpect(status().isOk());
        List<String> statuses = jdbc.queryForList("select status from appointments where series_id = ? order by occurrence_no", String.class, seriesId);
        assertThat(statuses).containsExactly("ACCEPTED", "CANCELLED", "ACCEPTED");
        // Participant sees it and can RSVP; an outsider cannot see it at all.
        postAs(requester, "/api/v1/appointments/{id}/rsvp", Map.of("response", "ACCEPTED"), occ.get(0)).andExpect(status().isOk());
        getAs(other, "/api/v1/appointments/{id}", occ.get(0)).andExpect(status().isNotFound());
    }

    @Test
    void hostOnlyNotesAreHiddenFromParticipants() throws Exception {
        JsonNode d = book(requester, freeSlots().get(0), 201);
        postAs(host, "/api/v1/appointments/{id}/decision", Map.of("action", "ACCEPT"), id(d)).andExpect(status().isOk());
        postAs(host, "/api/v1/appointments/{id}/notes", Map.of("content", "Private assessment", "visibility", "HOST_ONLY"), id(d))
                .andExpect(status().isCreated());
        postAs(host, "/api/v1/appointments/{id}/notes", Map.of("content", "Shared minutes"), id(d)).andExpect(status().isCreated());
        postAs(requester, "/api/v1/appointments/{id}/notes", Map.of("content", "x", "visibility", "HOST_ONLY"), id(d))
                .andExpect(status().isForbidden());
        JsonNode seen = body(getAs(requester, "/api/v1/appointments/{id}", id(d)));
        assertThat(seen.get("notes").toString()).contains("Shared minutes").doesNotContain("Private assessment");
        JsonNode hostView = body(getAs(host, "/api/v1/appointments/{id}", id(d)));
        assertThat(hostView.get("notes").size()).isEqualTo(2);

        JsonNode action = body(postAs(host, "/api/v1/appointments/{id}/actions",
                Map.of("title", "Send draft", "assigneeId", requester.toString()), id(d)).andExpect(status().isCreated()));
        postAs(other, "/api/v1/appointments/{id}/actions", Map.of("title", "x"), id(d)).andExpect(status().isNotFound());
        putAs(requester, "/api/v1/appointments/actions/{a}", Map.of("status", "DONE"), action.get("id").asString())
                .andExpect(status().isOk());
    }

    @Test
    void rejectionNeedsAReasonAndUsersWithoutBookingPermissionCannotBook() throws Exception {
        JsonNode d = book(requester, freeSlots().get(0), 201);
        postAs(host, "/api/v1/appointments/{id}/decision", Map.of("action", "REJECT"), id(d)).andExpect(status().isBadRequest());
        postAs(host, "/api/v1/appointments/{id}/decision", Map.of("action", "REJECT", "note", "Please meet the HOD first"), id(d))
                .andExpect(status().isOk());
        UUID driver = user("driver1");
        postAs(driver, "/api/v1/appointments", booking(freeSlots().get(1), "No permission")).andExpect(status().isForbidden());
    }
}
