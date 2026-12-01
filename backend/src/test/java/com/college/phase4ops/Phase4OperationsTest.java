package com.college.phase4ops;

import com.college.phase5.Phase5Support;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 4 Track B: resource bookings, library, transport, activities. */
class Phase4OperationsTest extends Phase5Support {

    private static String uniq() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    @Test
    void resourceBookingsCannotOverlapAndNeedApproval() throws Exception {
        UUID manager = user("resources");
        String code = "HALL-" + uniq();
        String resource = body(postAs(manager, "/api/v1/resources", Map.of("code", code, "name", "Seminar hall " + code, "kind", "SEMINAR_HALL",
                "capacity", 30, "requiresApproval", true, "maxHours", 4)).andExpect(status().isCreated())).get("id").asString();
        UUID a = newUser("FACULTY", "CSE");
        UUID b = newUser("FACULTY", "CSE");
        Instant start = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);

        JsonNode first = body(postAs(a, "/api/v1/resources/bookings", Map.of("resourceId", resource, "title", "Guest talk",
                "startsAt", start.toString(), "endsAt", start.plus(2, ChronoUnit.HOURS).toString(), "attendees", 25)).andExpect(status().isCreated()));
        assertThat(first.get("status").asString()).isEqualTo("PENDING");
        // A pending booking holds the slot: an overlapping request is refused, an adjacent one is fine.
        postAs(b, "/api/v1/resources/bookings", Map.of("resourceId", resource, "title", "Overlap", "startsAt", start.plus(1, ChronoUnit.HOURS).toString(),
                "endsAt", start.plus(3, ChronoUnit.HOURS).toString())).andExpect(status().isConflict());
        postAs(b, "/api/v1/resources/bookings", Map.of("resourceId", resource, "title", "After", "startsAt", start.plus(2, ChronoUnit.HOURS).toString(),
                "endsAt", start.plus(3, ChronoUnit.HOURS).toString())).andExpect(status().isCreated());
        postAs(b, "/api/v1/resources/bookings", Map.of("resourceId", resource, "title", "Too many", "startsAt", start.plus(5, ChronoUnit.HOURS).toString(),
                "endsAt", start.plus(6, ChronoUnit.HOURS).toString(), "attendees", 31)).andExpect(status().isUnprocessableContent());
        postAs(b, "/api/v1/resources/bookings", Map.of("resourceId", resource, "title", "Too long", "startsAt", start.plus(10, ChronoUnit.HOURS).toString(),
                "endsAt", start.plus(15, ChronoUnit.HOURS).toString())).andExpect(status().isUnprocessableContent());

        approveFully(first.get("approvalRequestId").asString());
        JsonNode mine = body(getAs(a, "/api/v1/resources/bookings/mine"));
        assertThat(mine.findValuesAsString("status")).contains("APPROVED");
        String id = first.get("id").asString();
        postAs(b, "/api/v1/resources/bookings/{id}/cancel", Map.of(), id).andExpect(status().isForbidden());
        postAs(a, "/api/v1/resources/bookings/{id}/cancel", Map.of(), id).andExpect(status().isOk());
        postAs(b, "/api/v1/resources/bookings", Map.of("resourceId", resource, "title", "Now free", "startsAt", start.toString(),
                "endsAt", start.plus(1, ChronoUnit.HOURS).toString())).andExpect(status().isCreated());

        // Rooms used by the timetable cannot be booked over a class.
        Map<String, Object> session = jdbc.queryForList("""
                select room_id, start_at, end_at from teaching_sessions where room_id is not null and status <> 'CANCELLED' and start_at > now() + interval '1 hour'
                  and room_id not in (select room_id from bookable_resources where room_id is not null) order by start_at limit 1
                """).stream().findFirst().orElse(null);
        if (session != null) {
            String roomRes = body(postAs(manager, "/api/v1/resources", Map.of("code", "ROOM-" + uniq(), "name", "Room resource", "kind", "ROOM",
                    "roomId", session.get("room_id").toString(), "requiresApproval", false))).get("id").asString();
            postAs(a, "/api/v1/resources/bookings", Map.of("resourceId", roomRes, "title", "Clash", "startsAt",
                    ((java.sql.Timestamp) session.get("start_at")).toInstant().toString(), "endsAt", ((java.sql.Timestamp) session.get("end_at")).toInstant().toString()))
                    .andExpect(status().isConflict());
        }
    }

    @Test
    void libraryLoansHoldsRenewalsAndFines() throws Exception {
        UUID librarian = user("library");
        String title = body(postAs(librarian, "/api/v1/library/titles", Map.of("title", "Operating Systems " + uniq(), "authors", "A. Author",
                "isbn", "978" + (long) (Math.random() * 1e10))).andExpect(status().isCreated())).get("id").asString();
        JsonNode withCopy = body(postAs(librarian, "/api/v1/library/titles/{id}/copies", Map.of("count", 1, "location", "Shelf A3"), title));
        String accession = withCopy.get("copyList").get(0).get("accessionNo").asString();
        NewStudent a = newStudent("tanvi.joshi");
        NewStudent b = newStudent("tanvi.joshi");
        NewStudent c = newStudent("tanvi.joshi");

        JsonNode loan = body(postAs(librarian, "/api/v1/library/loans", Map.of("accessionNo", accession, "borrowerId", a.userId())).andExpect(status().isCreated()));
        postAs(librarian, "/api/v1/library/loans", Map.of("accessionNo", accession, "borrowerId", b.userId())).andExpect(status().isConflict());
        postAs(a.userId(), "/api/v1/library/loans", Map.of("accessionNo", accession, "borrowerId", a.userId())).andExpect(status().isForbidden());

        // B joins the queue; A can no longer renew.
        postAs(b.userId(), "/api/v1/library/titles/{id}/reserve", Map.of(), title).andExpect(status().isCreated());
        postAs(b.userId(), "/api/v1/library/titles/{id}/reserve", Map.of(), title).andExpect(status().isConflict());
        postAs(a.userId(), "/api/v1/library/loans/{id}/renew", Map.of(), loan.get("id").asString()).andExpect(status().isUnprocessableContent());

        // Returned five days late: the student is charged through fees, and the copy is held for B.
        jdbc.update("update library_loans set due_on = current_date - 5 where id = ?::uuid", loan.get("id").asString());
        JsonNode returned = body(postAs(librarian, "/api/v1/library/returns", Map.of("accessionNo", accession, "lost", false)).andExpect(status().isOk()));
        assertThat(new BigDecimal(returned.get("fineAmount").asString())).isEqualByComparingTo("10.00");
        assertThat(jdbc.queryForObject("""
                select count(*) from fee_obligations o join fee_heads h on h.id = o.fee_head_id where o.student_id = ? and h.code = 'LIBRARY_FINE' and o.amount = 10
                """, Integer.class, a.studentId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from ledger_entries where student_id = ? and entry_type = 'CHARGE'", Integer.class, a.studentId())).isEqualTo(1);
        assertThat(body(getAs(b.userId(), "/api/v1/library/reservations/mine")).get(0).get("status").asString()).isEqualTo("READY");
        postAs(librarian, "/api/v1/library/loans", Map.of("accessionNo", accession, "borrowerId", c.userId())).andExpect(status().isConflict());
        JsonNode toB = body(postAs(librarian, "/api/v1/library/loans", Map.of("accessionNo", accession, "borrowerId", b.userId())).andExpect(status().isCreated()));
        assertThat(body(getAs(b.userId(), "/api/v1/library/reservations/mine")).size()).isZero();

        // Renewal while nobody is waiting extends the due date.
        JsonNode renewed = body(postAs(b.userId(), "/api/v1/library/loans/{id}/renew", Map.of(), toB.get("id").asString()).andExpect(status().isOk()));
        assertThat(renewed.get("renewals").asInt()).isEqualTo(1);
        getAs(b.userId(), "/api/v1/library/loans").andExpect(status().isForbidden());
        assertThat(body(getAs(b.userId(), "/api/v1/library/loans/mine")).findValuesAsString("title")).isNotEmpty();
    }

    @Test
    void transportAllocationsRespectSeatsChargeFeesAndShowTrips() throws Exception {
        UUID manager = user("transport");
        String tag = uniq();
        String vehicle = body(postAs(manager, "/api/v1/transport/vehicles", Map.of("regNo", "KA 01 T " + tag, "kind", "VAN", "capacity", 2, "status", "ACTIVE",
                "insuranceExpiry", LocalDate.now().plusDays(10).toString(), "fitnessExpiry", LocalDate.now().plusYears(1).toString())).andExpect(status().isCreated()))
                .get("id").asString();
        JsonNode v = body(getAs(manager, "/api/v1/transport/vehicles")).findParents("id").stream().filter(n -> n.get("id").asString().equals(vehicle)).findFirst().orElseThrow();
        assertThat(v.get("warnings").toString()).contains("Insurance expires");
        UUID driverUser = user("driver1");
        String driver = body(postAs(manager, "/api/v1/transport/drivers", Map.of("userId", driverUser, "licenceNo", "DL-DRIVER1",
                "licenceExpiry", LocalDate.now().plusYears(3).toString())).andExpect(status().isOk())).get("id").asString();
        JsonNode route = body(postAs(manager, "/api/v1/transport/routes", Map.of("code", "R" + tag, "name", "City loop " + tag, "vehicleId", vehicle,
                "driverId", driver, "feeAmount", 1500, "stops", List.of(Map.of("name", "Bus stand", "pickupTime", "07:30"), Map.of("name", "Market", "pickupTime", "07:45"))))
                .andExpect(status().isCreated()));
        String routeId = route.get("id").asString();
        String stop = route.get("stops").get(0).get("id").asString();

        NewStudent s1 = newStudent("tanvi.joshi");
        NewStudent s2 = newStudent("tanvi.joshi");
        NewStudent s3 = newStudent("tanvi.joshi");
        JsonNode alloc = body(postAs(manager, "/api/v1/transport/allocations", Map.of("routeId", routeId, "stopId", stop, "userId", s1.userId())).andExpect(status().isCreated()));
        postAs(manager, "/api/v1/transport/allocations", Map.of("routeId", routeId, "stopId", stop, "userId", s1.userId())).andExpect(status().isConflict());
        postAs(manager, "/api/v1/transport/allocations", Map.of("routeId", routeId, "stopId", stop, "userId", s2.userId())).andExpect(status().isCreated());
        JsonNode full = body(postAs(manager, "/api/v1/transport/allocations", Map.of("routeId", routeId, "stopId", stop, "userId", s3.userId()))
                .andExpect(status().isUnprocessableContent()));
        assertThat(full.get("code").asString()).isEqualTo("route_full");
        String obligation = alloc.get("feeObligationId").asString();
        assertThat(jdbc.queryForObject("select amount from fee_obligations where id = ?::uuid", BigDecimal.class, obligation)).isEqualByComparingTo("1500");

        // Ending an allocation frees the seat and cancels the unpaid fee.
        postAs(manager, "/api/v1/transport/allocations/{id}/end", Map.of(), alloc.get("id").asString()).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select status from fee_obligations where id = ?::uuid", String.class, obligation)).isEqualTo("CANCELLED");
        postAs(manager, "/api/v1/transport/allocations", Map.of("routeId", routeId, "stopId", stop, "userId", s3.userId())).andExpect(status().isCreated());

        // Students see their own transport, not the passenger list; the route's driver runs the trip with simulated positions.
        getAs(s3.userId(), "/api/v1/transport/allocations").andExpect(status().isForbidden());
        postAs(user("driver2"), "/api/v1/transport/routes/{id}/trips?direction=PICKUP", Map.of(), routeId).andExpect(status().isForbidden());
        JsonNode trip = body(postAs(driverUser, "/api/v1/transport/routes/{id}/trips?direction=PICKUP", Map.of(), routeId).andExpect(status().isCreated()));
        postAs(driverUser, "/api/v1/transport/routes/{id}/trips?direction=PICKUP", Map.of(), routeId).andExpect(status().isConflict());
        postAs(driverUser, "/api/v1/transport/trips/{id}/positions/simulated", Map.of("latitude", 12.97, "longitude", 77.59), trip.get("id").asString())
                .andExpect(status().isOk());
        JsonNode me = body(getAs(s3.userId(), "/api/v1/transport/me"));
        assertThat(me.get("route").get("code").asString()).isEqualTo("R" + tag);
        assertThat(me.get("todayPickup").get("lastPosition").get("simulated").asBoolean()).isTrue();
        postAs(driverUser, "/api/v1/transport/trips/{id}/complete", Map.of(), trip.get("id").asString()).andExpect(status().isOk());
    }

    @Test
    void activitiesHaveWaitlistsAttendanceAndCertificates() throws Exception {
        UUID organiser = newUser("HOD", "CSE");
        String club = body(postAs(organiser, "/api/v1/clubs", Map.of("name", "Robotics club " + uniq(), "kind", "CLUB", "coordinatorUserId", organiser))
                .andExpect(status().isCreated())).get("id").asString();
        Instant start = Instant.now().plus(3, ChronoUnit.DAYS);
        Map<String, Object> in = new HashMap<>(Map.of("clubId", club, "title", "Line follower contest", "kind", "COMPETITION", "venue", "Lab 2",
                "startsAt", start.toString(), "endsAt", start.plus(3, ChronoUnit.HOURS).toString(), "capacity", 1));
        String event = body(postAs(organiser, "/api/v1/activities", in).andExpect(status().isCreated())).get("id").asString();
        NewStudent a = newStudent("tanvi.joshi");
        NewStudent b = newStudent("tanvi.joshi");
        postAs(a.userId(), "/api/v1/clubs/{id}/members", Map.of(), club).andExpect(status().isOk());
        postAs(a.userId(), "/api/v1/clubs/{id}/members", Map.of(), club).andExpect(status().isConflict());

        assertThat(body(postAs(a.userId(), "/api/v1/activities/{id}/register", Map.of(), event)).get("myStatus").asString()).isEqualTo("REGISTERED");
        assertThat(body(postAs(b.userId(), "/api/v1/activities/{id}/register", Map.of(), event)).get("myStatus").asString()).isEqualTo("WAITLISTED");
        deleteAs(a.userId(), "/api/v1/activities/{id}/register", event).andExpect(status().isOk());
        assertThat(body(getAs(b.userId(), "/api/v1/activities/{id}", event)).get("myStatus").asString()).isEqualTo("REGISTERED");
        getAs(b.userId(), "/api/v1/activities/{id}/registrations", event).andExpect(status().isForbidden());

        // After the event: attendance, certificate, public verification.
        postAs(organiser, "/api/v1/activities/{id}/complete", Map.of("attended", List.of(b.studentId())), event).andExpect(status().isUnprocessableContent());
        jdbc.update("update activity_events set starts_at = now() - interval '2 hours', ends_at = now() - interval '1 hour' where id = ?::uuid", event);
        postAs(organiser, "/api/v1/activities/{id}/complete", Map.of("attended", List.of(a.studentId())), event).andExpect(status().isBadRequest());
        JsonNode done = body(postAs(organiser, "/api/v1/activities/{id}/complete", Map.of("attended", List.of(b.studentId())), event).andExpect(status().isOk()));
        assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
        JsonNode cert = body(getAs(b.userId(), "/api/v1/activities/{id}/certificate", event).andExpect(status().isOk()));
        assertThat(cert.get("certificateNo").asString()).startsWith("ACT-");
        getAs(a.userId(), "/api/v1/activities/{id}/certificate", event).andExpect(status().isNotFound());
        JsonNode pub = body(mvc.perform(get("/api/v1/public/activity-certificates/{code}", cert.get("code").asString())).andExpect(status().isOk()));
        assertThat(pub.get("eventTitle").asString()).isEqualTo("Line follower contest");
        postAs(organiser, "/api/v1/activities/{id}/complete", Map.of("attended", List.of(b.studentId())), event).andExpect(status().isConflict());
    }
}
