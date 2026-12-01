package com.college.phase5ops;

import com.college.phase5.Phase5Support;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 5 Track B: hostel, payroll, procurement and assets, student services, visitors and gate passes, alumni. */
class Phase5OperationsTest extends Phase5Support {

    private static String uniq() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    private String block(UUID warden, int capacity) throws Exception {
        String block = body(postAs(warden, "/api/v1/hostel/blocks", Map.of("name", "Block " + uniq(), "gender", "MIXED", "wardenUserId", warden, "feeAmount", 20000))
                .andExpect(status().isCreated())).get("id").asString();
        return body(postAs(warden, "/api/v1/hostel/blocks/{id}/rooms", Map.of("roomNo", "101", "floor", 1, "capacity", capacity, "status", "ACTIVE"), block))
                .get("rooms").get(0).get("id").asString();
    }

    @Test
    void hostelBedsAreLimitedFeesChargedAndMaintenanceTracked() throws Exception {
        UUID warden = user("warden");
        String room = block(warden, 1);
        NewStudent a = newStudent("tanvi.joshi");
        NewStudent b = newStudent("tanvi.joshi");
        JsonNode alloc = body(postAs(warden, "/api/v1/hostel/allocations", Map.of("roomId", room, "studentId", a.studentId())).andExpect(status().isCreated()));
        JsonNode full = body(postAs(warden, "/api/v1/hostel/allocations", Map.of("roomId", room, "studentId", b.studentId())).andExpect(status().isUnprocessableContent()));
        assertThat(full.get("code").asString()).isEqualTo("room_full");
        postAs(warden, "/api/v1/hostel/allocations", Map.of("roomId", block(warden, 2), "studentId", a.studentId())).andExpect(status().isConflict());
        String ob = alloc.get("feeObligationId").asString();
        assertThat(jdbc.queryForObject("select amount from fee_obligations where id = ?::uuid", BigDecimal.class, ob)).isEqualByComparingTo("20000");

        JsonNode me = body(getAs(a.userId(), "/api/v1/hostel/me"));
        assertThat(me.get("allocation").get("roomNo").asString()).isEqualTo("101");
        String req = body(postAs(a.userId(), "/api/v1/hostel/maintenance", Map.of("description", "Fan not working")).andExpect(status().isCreated())).get("id").asString();
        postAs(b.userId(), "/api/v1/hostel/maintenance", Map.of("description", "x")).andExpect(status().isForbidden());
        putAs(warden, "/api/v1/hostel/maintenance/{id}", Map.of("status", "RESOLVED", "resolution", "Fan replaced"), req).andExpect(status().isOk());
        getAs(a.userId(), "/api/v1/hostel/allocations").andExpect(status().isForbidden());

        postAs(warden, "/api/v1/hostel/allocations/{id}/check-out", Map.of(), alloc.get("id").asString()).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select status from fee_obligations where id = ?::uuid", String.class, ob)).isEqualTo("CANCELLED");
        postAs(warden, "/api/v1/hostel/allocations", Map.of("roomId", room, "studentId", b.studentId())).andExpect(status().isCreated());
    }

    @Test
    void payrollRunsDeductLossOfPayAndNeedApprovalBeforePayslipsShow() throws Exception {
        UUID hr = user("hr");
        UUID employee = newUser("FACULTY", "CSE");
        UUID staff = UUID.randomUUID();
        jdbc.update("""
                insert into staff (id, user_id, employee_no, full_name, email, staff_type, designation, department_id, joining_date, status, created_at, updated_at)
                values (?,?,?,?,?, 'TEACHING', 'Professor', ?, date '1980-01-01', 'ACTIVE', now(), now())
                """, staff, employee, "PAY-" + uniq(), "Payroll Person", emailOf(employee), seed.dept("CSE"));
        postAs(hr, "/api/v1/payroll/structures", Map.of("staffId", staff, "effectiveFrom", "1980-01-01", "basic", 30000, "hra", 10000, "da", 5000,
                "pfPercent", 12, "professionalTax", 200)).andExpect(status().isCreated());
        // A past month nobody else has used (the test database is shared between runs).
        YearMonth month;
        do {
            month = YearMonth.of(1985 + ThreadLocalRandom.current().nextInt(35), 4 + ThreadLocalRandom.current().nextInt(1) * 2);
            month = YearMonth.of(month.getYear(), ThreadLocalRandom.current().nextBoolean() ? 4 : 6);
        } while (jdbc.queryForObject("select count(*) from payroll_runs where period = ?", Integer.class, month.toString()) > 0);
        UUID lop = jdbc.queryForObject("select id from leave_types where code = 'LOP'", UUID.class);
        jdbc.update("""
                insert into leave_requests (id, user_id, staff_id, department_id, leave_type_id, start_date, end_date, days, reason, status, created_at, updated_at)
                values (?,?,?,?,?,?,?, 2, 'Personal', 'APPROVED', now(), now())
                """, UUID.randomUUID(), employee, staff, seed.dept("CSE"), lop, month.atDay(10), month.atDay(11));

        JsonNode run = body(postAs(hr, "/api/v1/payroll/runs", Map.of("period", month.toString())).andExpect(status().isOk()));
        JsonNode slip = run.get("payslips").findParents("staffId").stream().filter(n -> n.get("staffId").asString().equals(staff.toString())).findFirst().orElseThrow();
        assertThat(new BigDecimal(slip.get("lopDays").asString())).isEqualByComparingTo("2");
        assertThat(new BigDecimal(slip.get("gross").asString())).isEqualByComparingTo("45000");
        assertThat(new BigDecimal(slip.get("lopDeduction").asString())).isEqualByComparingTo("3000");
        assertThat(new BigDecimal(slip.get("pf").asString())).isEqualByComparingTo("3920.00");
        assertThat(new BigDecimal(slip.get("net").asString())).isEqualByComparingTo("37880.00");

        assertThat(body(getAs(employee, "/api/v1/payroll/payslips/mine")).size()).isZero();
        getAs(employee, "/api/v1/payroll/runs").andExpect(status().isForbidden());
        String runId = run.get("id").asString();
        JsonNode submitted = body(postAs(hr, "/api/v1/payroll/runs/{id}/submit", Map.of(), runId).andExpect(status().isOk()));
        postAs(hr, "/api/v1/payroll/runs/{id}/paid", Map.of("paidOn", LocalDate.now().toString(), "reference", "NEFT-1"), runId).andExpect(status().isUnprocessableContent());
        approveFully(submitted.get("approvalRequestId").asString());
        assertThat(body(getAs(employee, "/api/v1/payroll/payslips/mine")).findValuesAsString("period")).contains(month.toString());
        postAs(hr, "/api/v1/payroll/runs", Map.of("period", month.toString())).andExpect(status().isConflict());
        assertThat(body(postAs(hr, "/api/v1/payroll/runs/{id}/paid", Map.of("paidOn", LocalDate.now().toString(), "reference", "NEFT-1"), runId)
                .andExpect(status().isOk())).get("status").asString()).isEqualTo("PAID");
    }

    @Test
    void procurementSeparatesApprovalOrderReceiptAndPayment() throws Exception {
        UUID requester = newUser("FACULTY", "CSE");
        UUID buyer = user("resources");
        UUID finance = user("accounts");
        JsonNode pr = body(postAs(requester, "/api/v1/procurement/requests", Map.of("title", "Lab upgrade", "justification", "Replace old PCs",
                "items", List.of(Map.of("description", "Desktop PC " + uniq(), "quantity", 2, "unit", "nos", "estUnitPrice", 30000, "itemType", "ASSET"),
                        Map.of("description", "Network cable " + uniq(), "quantity", 10, "unit", "m", "estUnitPrice", 50, "itemType", "CONSUMABLE"))))
                .andExpect(status().isCreated()));
        String id = pr.get("id").asString();
        assertThat(new BigDecimal(pr.get("totalEstimate").asString())).isEqualByComparingTo("60500");
        String vendor = body(postAs(buyer, "/api/v1/procurement/vendors", Map.of("name", "Example Computers " + uniq())).andExpect(status().isCreated())).get("id").asString();
        String vendor2 = body(postAs(buyer, "/api/v1/procurement/vendors", Map.of("name", "Pricey Supplies " + uniq()))).get("id").asString();
        postAs(buyer, "/api/v1/procurement/requests/{id}/quotes", Map.of("vendorId", vendor, "amount", 58000), id).andExpect(status().isOk());
        JsonNode quoted = body(postAs(buyer, "/api/v1/procurement/requests/{id}/quotes", Map.of("vendorId", vendor2, "amount", 70000), id));
        String cheap = quoted.get("quotes").get(0).get("id").asString();
        String dear = quoted.get("quotes").get(1).get("id").asString();
        postAs(buyer, "/api/v1/procurement/requests/{id}/order", Map.of("quoteId", cheap), id).andExpect(status().isUnprocessableContent());

        approveFully(pr.get("approvalRequestId").asString());
        postAs(requester, "/api/v1/procurement/requests/{id}/order", Map.of("quoteId", cheap), id).andExpect(status().isForbidden());
        postAs(buyer, "/api/v1/procurement/requests/{id}/order", Map.of("quoteId", dear), id).andExpect(status().isUnprocessableContent());
        JsonNode ordered = body(postAs(buyer, "/api/v1/procurement/requests/{id}/order", Map.of("quoteId", cheap), id).andExpect(status().isOk()));
        assertThat(ordered.get("order").get("poNo").asString()).startsWith("PO-");
        postAs(finance, "/api/v1/procurement/requests/{id}/payments", Map.of("amount", 1000, "paidOn", LocalDate.now().toString(), "reference", "X"), id)
                .andExpect(status().isUnprocessableContent());

        String pc = ordered.get("items").get(0).get("id").asString();
        String cable = ordered.get("items").get(1).get("id").asString();
        JsonNode partial = body(postAs(buyer, "/api/v1/procurement/requests/{id}/receipts", Map.of("receivedOn", LocalDate.now().toString(),
                "lines", List.of(Map.of("itemId", pc, "quantity", 2), Map.of("itemId", cable, "quantity", 4))), id).andExpect(status().isOk()));
        assertThat(partial.get("order").get("status").asString()).isEqualTo("PARTIALLY_RECEIVED");
        postAs(buyer, "/api/v1/procurement/requests/{id}/receipts", Map.of("receivedOn", LocalDate.now().toString(),
                "lines", List.of(Map.of("itemId", cable, "quantity", 7))), id).andExpect(status().isUnprocessableContent());
        postAs(buyer, "/api/v1/procurement/requests/{id}/payments", Map.of("amount", 1000, "paidOn", LocalDate.now().toString(), "reference", "X"), id)
                .andExpect(status().isForbidden());
        postAs(finance, "/api/v1/procurement/requests/{id}/payments", Map.of("amount", 58000, "paidOn", LocalDate.now().toString(), "reference", "NEFT-9"), id)
                .andExpect(status().isOk());
        postAs(finance, "/api/v1/procurement/requests/{id}/payments", Map.of("amount", 1, "paidOn", LocalDate.now().toString(), "reference", "NEFT-10"), id)
                .andExpect(status().isUnprocessableContent());
        JsonNode done = body(postAs(buyer, "/api/v1/procurement/requests/{id}/receipts", Map.of("receivedOn", LocalDate.now().toString(),
                "lines", List.of(Map.of("itemId", cable, "quantity", 6))), id).andExpect(status().isOk()));
        assertThat(done.get("status").asString()).isEqualTo("RECEIVED");
        String poId = done.get("order").get("id").asString();
        assertThat(jdbc.queryForObject("select count(*) from assets where po_id = ?::uuid", Integer.class, poId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select quantity from stock_items where name = ?", BigDecimal.class,
                ordered.get("items").get(1).get("description").asString())).isEqualByComparingTo("10");
    }

    @Test
    void ticketsGrievancesDisciplineAndClearanceRespectPrivacy() throws Exception {
        NewStudent s = newStudent("tanvi.joshi");
        UUID office = user("office");
        UUID principal = user("principal");
        String ticket = body(postAs(s.userId(), "/api/v1/services/tickets", Map.of("category", "IT", "subject", "Wi-Fi down", "description", "No Wi-Fi in library"))
                .andExpect(status().isCreated())).get("id").asString();
        putAs(office, "/api/v1/services/tickets/{id}", Map.of("comment", "Router 3 faulty", "internal", true, "status", "IN_PROGRESS"), ticket).andExpect(status().isOk());
        putAs(office, "/api/v1/services/tickets/{id}", Map.of("comment", "Fixed, please check", "internal", false, "status", "RESOLVED"), ticket).andExpect(status().isOk());
        JsonNode seen = body(getAs(s.userId(), "/api/v1/services/tickets/{id}", ticket));
        assertThat(seen.get("comments").size()).isEqualTo(1);
        assertThat(seen.get("status").asString()).isEqualTo("RESOLVED");
        putAs(s.userId(), "/api/v1/services/tickets/{id}", Map.of("status", "CLOSED", "internal", false), ticket).andExpect(status().isForbidden());
        getAs(newUser("FACULTY", "CSE"), "/api/v1/services/tickets/{id}", ticket).andExpect(status().isNotFound());

        JsonNode g = body(postAs(s.userId(), "/api/v1/services/grievances", Map.of("category", "ADMINISTRATION", "subject", "Fee counter delays",
                "description", "Long queues every morning", "anonymous", true)).andExpect(status().isCreated()));
        JsonNode asHandler = body(getAs(principal, "/api/v1/services/grievances?handle=true")).findParents("id").stream()
                .filter(n -> n.get("id").asString().equals(g.get("id").asString())).findFirst().orElseThrow();
        assertThat(asHandler.get("raisedBy").asString()).isEqualTo("Anonymous");
        assertThat(jdbc.queryForObject("select count(*) from audit_events where entity_id = ? and summary like ?", Integer.class,
                g.get("id").asString(), "%" + emailOf(s.userId()) + "%")).isZero();
        getAs(office, "/api/v1/services/grievances?handle=true").andExpect(status().isForbidden());
        putAs(principal, "/api/v1/services/grievances/{id}", Map.of("status", "RESOLVED"), g.get("id").asString()).andExpect(status().isBadRequest());
        putAs(principal, "/api/v1/services/grievances/{id}", Map.of("status", "RESOLVED", "resolution", "Second counter opened"), g.get("id").asString()).andExpect(status().isOk());
        assertThat(body(getAs(s.userId(), "/api/v1/services/grievances")).get(0).get("status").asString()).isEqualTo("RESOLVED");

        postAs(principal, "/api/v1/services/discipline", Map.of("studentId", s.studentId(), "incidentDate", LocalDate.now().toString(),
                "description", "Damaged lab equipment", "action", "FINE", "actionDetail", "Replacement cost")).andExpect(status().isCreated());
        assertThat(body(getAs(s.userId(), "/api/v1/services/discipline/me")).size()).isEqualTo(1);
        getAs(newUser("HOD", "CSE"), "/api/v1/services/discipline?studentId={id}", s.studentId()).andExpect(status().isForbidden());

        // Clearance is blocked while a library book is out.
        UUID librarian = user("library");
        String title = body(postAs(librarian, "/api/v1/library/titles", Map.of("title", "Clearance test " + uniq()))).get("id").asString();
        String acc = body(postAs(librarian, "/api/v1/library/titles/{id}/copies", Map.of("count", 1), title)).get("copyList").get(0).get("accessionNo").asString();
        postAs(librarian, "/api/v1/library/loans", Map.of("accessionNo", acc, "borrowerId", s.userId())).andExpect(status().isCreated());
        JsonNode c = body(postAs(s.userId(), "/api/v1/services/clearances", Map.of("reason", "TRANSFER")).andExpect(status().isCreated()));
        assertThat(c.get("allClear").asBoolean()).isFalse();
        postAs(office, "/api/v1/services/clearances/{id}/complete", Map.of(), c.get("id").asString()).andExpect(status().isUnprocessableContent());
        postAs(librarian, "/api/v1/library/returns", Map.of("accessionNo", acc, "lost", false)).andExpect(status().isOk());
        assertThat(body(postAs(office, "/api/v1/services/clearances/{id}/complete", Map.of(), c.get("id").asString()).andExpect(status().isOk()))
                .get("status").asString()).isEqualTo("CLEARED");
    }

    @Test
    void visitorsCheckInAndOutAndGatePassesNeedApproval() throws Exception {
        UUID host = newUser("FACULTY", "CSE");
        UUID gate = user("office");
        jdbc.update("insert into staff (id, user_id, employee_no, full_name, email, staff_type, designation, department_id, joining_date, status, created_at, updated_at) "
                + "values (?,?,?,?,?, 'TEACHING', 'Lecturer', ?, current_date - 100, 'ACTIVE', now(), now())", UUID.randomUUID(), host, "VIS-" + uniq(), "Host", emailOf(host), seed.dept("CSE"));
        String v = body(postAs(host, "/api/v1/visitors", Map.of("name", "Guest Speaker", "purpose", "Seminar", "expectedAt", Instant.now().plus(1, ChronoUnit.HOURS).toString()))
                .andExpect(status().isCreated())).get("id").asString();
        postAs(host, "/api/v1/visitors/{id}/check-in", Map.of(), v).andExpect(status().isForbidden());
        assertThat(body(postAs(gate, "/api/v1/visitors/{id}/check-in", Map.of("badgeNo", "B12"), v).andExpect(status().isOk())).get("status").asString()).isEqualTo("CHECKED_IN");
        postAs(gate, "/api/v1/visitors/{id}/check-out", Map.of(), v).andExpect(status().isOk());

        // A visit to a hostel resident needs the warden first, then happens in visiting hours.
        UUID warden = user("warden");
        NewStudent resident = newStudent("tanvi.joshi");
        postAs(warden, "/api/v1/hostel/allocations", Map.of("roomId", block(warden, 2), "studentId", resident.studentId())).andExpect(status().isCreated());
        String hv = body(postAs(gate, "/api/v1/visitors", Map.of("name", "Parent", "purpose", "Visit", "hostUserId", resident.userId())).andExpect(status().isCreated())).get("id").asString();
        assertThat(body(getAs(gate, "/api/v1/visitors?scope=gate")).findParents("id").stream().filter(n -> n.get("id").asString().equals(hv)).findFirst().orElseThrow()
                .get("status").asString()).isEqualTo("PENDING_APPROVAL");
        postAs(gate, "/api/v1/visitors/{id}/check-in", Map.of(), hv).andExpect(status().isUnprocessableContent());
        postAs(warden, "/api/v1/visitors/{id}/hostel-decision", Map.of("approve", true), hv).andExpect(status().isOk());
        // Visiting hours through the settings API (it refreshes the policy cache); all day so the test does not depend on the clock.
        putAs(user("admin"), "/api/v1/settings/{key}", Map.of("value", "00:00"), "hostel.visiting_from").andExpect(status().isOk());
        putAs(user("admin"), "/api/v1/settings/{key}", Map.of("value", "23:59"), "hostel.visiting_to").andExpect(status().isOk());
        postAs(gate, "/api/v1/visitors/{id}/check-in", Map.of(), hv).andExpect(status().isOk());

        // Gate pass: the student's HOD approves; the gate records exit and return.
        NewStudent st = newStudent("tanvi.joshi");
        UUID hod = newUser("HOD", "CSE");
        String gp = body(postAs(st.userId(), "/api/v1/gate-passes", Map.of("reason", "Doctor's appointment", "leaveAt", Instant.now().plus(5, ChronoUnit.MINUTES).toString(),
                "returnBy", Instant.now().plus(3, ChronoUnit.HOURS).toString())).andExpect(status().isCreated())).get("id").asString();
        postAs(gate, "/api/v1/gate-passes/{id}/exit", Map.of(), gp).andExpect(status().isUnprocessableContent());
        postAs(newUser("HOD", "ECE"), "/api/v1/gate-passes/{id}/decision", Map.of("approve", true), gp).andExpect(status().isForbidden());
        postAs(hod, "/api/v1/gate-passes/{id}/decision", Map.of("approve", true), gp).andExpect(status().isOk());
        assertThat(body(postAs(gate, "/api/v1/gate-passes/{id}/exit", Map.of(), gp).andExpect(status().isOk())).get("status").asString()).isEqualTo("OUT");
        JsonNode back = body(postAs(gate, "/api/v1/gate-passes/{id}/return", Map.of(), gp).andExpect(status().isOk()));
        assertThat(back.get("late").asBoolean()).isFalse();
        postAs(st.userId(), "/api/v1/gate-passes", Map.of("reason", "Trip", "leaveAt", Instant.now().plus(1, ChronoUnit.HOURS).toString(),
                "returnBy", Instant.now().plus(30, ChronoUnit.HOURS).toString())).andExpect(status().isUnprocessableContent());
    }

    @Test
    void alumniDirectoryRespectsConsentAndMentoringSharesContactOnlyWhenAccepted() throws Exception {
        NewStudent grad = newStudent("tanvi.joshi");
        jdbc.update("update students set status = 'GRADUATED', graduated_on = current_date - 30 where id = ?", grad.studentId());
        NewStudent quiet = newStudent("tanvi.joshi");
        jdbc.update("update students set status = 'GRADUATED', graduated_on = current_date - 30 where id = ?", quiet.studentId());
        JsonNode profile = body(getAs(grad.userId(), "/api/v1/alumni/me").andExpect(status().isOk()));
        body(getAs(quiet.userId(), "/api/v1/alumni/me"));
        putAs(grad.userId(), "/api/v1/alumni/me", Map.of("currentOrg", "Example Corp", "jobTitle", "Engineer", "consentDirectory", true,
                "consentContact", false, "mentorAvailable", true)).andExpect(status().isOk());

        NewStudent current = newStudent("tanvi.joshi");
        JsonNode dir = body(getAs(current.userId(), "/api/v1/alumni/directory?mentors=true"));
        JsonNode listed = dir.findParents("id").stream().filter(n -> n.get("id").asString().equals(profile.get("id").asString())).findFirst().orElseThrow();
        assertThat(listed.get("email").isNull()).isTrue();
        assertThat(body(getAs(current.userId(), "/api/v1/alumni/directory")).toString()).doesNotContain(emailOf(quiet.userId()));
        getAs(current.userId(), "/api/v1/alumni/me").andExpect(status().isNoContent());

        JsonNode req = body(postAs(current.userId(), "/api/v1/alumni/mentoring", Map.of("profileId", profile.get("id").asString(), "message", "Advice on interviews"))
                .andExpect(status().isCreated()));
        assertThat(req.get("contactEmail").isNull()).isTrue();
        postAs(current.userId(), "/api/v1/alumni/mentoring/{id}/decision", Map.of("accept", true), req.get("id").asString()).andExpect(status().isNotFound());
        postAs(grad.userId(), "/api/v1/alumni/mentoring/{id}/decision", Map.of("accept", true), req.get("id").asString()).andExpect(status().isOk());
        JsonNode mine = body(getAs(current.userId(), "/api/v1/alumni/mentoring")).get(0);
        assertThat(mine.get("contactEmail").asString()).isEqualTo(emailOf(grad.userId()));

        String ev = body(postAs(user("placement"), "/api/v1/alumni/events", Map.of("title", "Alumni meet " + uniq(), "startsAt", Instant.now().plus(20, ChronoUnit.DAYS).toString()))
                .andExpect(status().isCreated())).get("id").asString();
        assertThat(body(postAs(grad.userId(), "/api/v1/alumni/events/{id}/rsvp", Map.of("status", "GOING"), ev)).get("going").asInt()).isEqualTo(1);
    }
}
