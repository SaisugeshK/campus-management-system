package com.college.approvals;

import com.college.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ApprovalEngineTest extends IntegrationTestBase {

    private String submit(UUID requester, String type, String dept, Double amount) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("requestType", type, "title", type + " " + UUID.randomUUID(),
                "payload", "{\"description\":\"test\"}", "submit", true));
        if (dept != null) body.put("departmentId", seed.dept(dept).toString());
        if (amount != null) body.put("amount", amount);
        JsonNode created = body(postAs(requester, "/api/v1/requests", body).andExpect(status().isCreated()));
        return created.get("request").get("id").asString();
    }

    private JsonNode decide(UUID actor, String id, String action, String comment, int expected) throws Exception {
        Map<String, Object> b = new java.util.HashMap<>(Map.of("action", action));
        if (comment != null) b.put("comment", comment);
        return body(postAs(actor, "/api/v1/requests/{id}/decisions", b, id).andExpect(status().is(expected)));
    }

    @Test
    void routesThroughStagesInOrderAndCompletes() throws Exception {
        String id = submit(user("anita.rao"), "CONFERENCE", "CSE", 12000.0);
        decide(user("principal"), id, "APPROVE", null, 403); // principal is stage 2, not yet active
        JsonNode afterHod = decide(user("hod.cse"), id, "APPROVE", null, 200);
        assertThat(afterHod.get("request").get("status").asString()).isEqualTo("PENDING");
        assertThat(afterHod.get("request").get("currentStage").asString()).isEqualTo("Principal approval");
        JsonNode done = decide(user("principal"), id, "APPROVE", "ok", 200);
        assertThat(done.get("request").get("status").asString()).isEqualTo("APPROVED");
        assertThat(done.get("history").size()).isEqualTo(3);
        Integer notified = jdbc.queryForObject("select count(*) from notifications where user_id = ? and title like 'Approved:%'",
                Integer.class, user("anita.rao"));
        assertThat(notified).isPositive();
    }

    @Test
    void otherDepartmentHodCannotDecide() throws Exception {
        String id = submit(user("anita.rao"), "EVENT", "CSE", null);
        decide(user("hod.ece"), id, "APPROVE", null, 403);
        getAs(user("hod.ece"), "/api/v1/requests/{id}", id).andExpect(status().isForbidden());
    }

    @Test
    void selfApprovalIsDeniedEvenWithApproverRole() throws Exception {
        // HOD of CSE raises a CSE request: they cannot approve it, so the stage is re-routed upward.
        String id = submit(user("hod.cse"), "EVENT", "CSE", null);
        decide(user("hod.cse"), id, "APPROVE", null, 403);
        JsonNode d = body(getAs(user("hod.cse"), "/api/v1/requests/{id}", id));
        assertThat(d.get("stages").get(0).get("approverRole").asString()).isEqualTo("PRINCIPAL");
        decide(user("principal"), id, "APPROVE", null, 200);
    }

    @Test
    void duplicateDecisionsAreRejected() throws Exception {
        String id = submit(user("vikram.singh"), "CONFERENCE", "CSE", null);
        decide(user("hod.cse"), id, "APPROVE", null, 200);
        decide(user("hod.cse"), id, "APPROVE", null, 403);
    }

    @Test
    void returnedRequestCanBeRevisedAndResubmittedWithHistory() throws Exception {
        UUID requester = user("meera.nair");
        String id = submit(requester, "PURCHASE", "CSE", 8000.0);
        decide(user("hod.cse"), id, "RETURN", null, 400); // comment required
        decide(user("hod.cse"), id, "RETURN", "Attach a quotation", 200);
        JsonNode r = body(getAs(requester, "/api/v1/requests/{id}", id));
        assertThat(r.get("request").get("status").asString()).isEqualTo("RETURNED");
        long version = r.get("request").get("version").asLong();
        putAs(requester, "/api/v1/requests/{id}", Map.of("title", "Lab mice (revised)", "amount", 7500, "payload", "{\"items\":\"10 mice\"}",
                "note", "Added quotation", "version", version), id).andExpect(status().isOk());
        JsonNode resubmitted = body(postAs(requester, "/api/v1/requests/{id}/submit", null, id).andExpect(status().isOk()));
        assertThat(resubmitted.get("request").get("status").asString()).isEqualTo("PENDING");
        assertThat(resubmitted.get("versions").size()).isEqualTo(2);
        // the HOD decides again in the new round
        decide(user("hod.cse"), id, "APPROVE", null, 200);
        decide(user("accounts"), id, "APPROVE", null, 200);
        JsonNode done = body(getAs(requester, "/api/v1/requests/{id}", id));
        // 7,500 is below the principal threshold, so the request completes after finance
        assertThat(done.get("request").get("status").asString()).isEqualTo("APPROVED");
    }

    @Test
    void amountThresholdAddsPrincipalStage() throws Exception {
        String id = submit(user("arjun.das"), "PURCHASE", "CSE", 80000.0);
        decide(user("hod.cse"), id, "APPROVE", null, 200);
        JsonNode afterFinance = decide(user("accounts"), id, "APPROVE", null, 200);
        assertThat(afterFinance.get("request").get("status").asString()).isEqualTo("PENDING");
        assertThat(afterFinance.get("request").get("currentStage").asString()).isEqualTo("Principal approval");
    }

    @Test
    void parallelStagesAllNeedToApprove() throws Exception {
        String id = submit(user("farah.khan"), "INDUSTRIAL_VISIT", "ECE", 15000.0);
        decide(user("hod.ece"), id, "APPROVE", null, 200);
        decide(user("principal"), id, "APPROVE", null, 200);
        JsonNode one = decide(user("accounts"), id, "APPROVE", null, 200);
        assertThat(one.get("request").get("status").asString()).isEqualTo("PENDING");
        JsonNode both = decide(user("transport"), id, "APPROVE", null, 200);
        assertThat(both.get("request").get("status").asString()).isEqualTo("APPROVED");
    }

    @Test
    void rejectionEndsTheRequest() throws Exception {
        String id = submit(user("rahul.verma"), "EVENT", "ECE", null);
        JsonNode r = decide(user("hod.ece"), id, "REJECT", "Clashes with exams", 200);
        assertThat(r.get("request").get("status").asString()).isEqualTo("REJECTED");
        decide(user("principal"), id, "APPROVE", null, 422);
    }

    @Test
    void activeDelegationAllowsDecisionButExpiredDoesNot() throws Exception {
        UUID hod = user("hod.mech");
        UUID delegate = user("sneha.reddy");
        String id = submit(user("joseph.mathew"), "CONFERENCE", "MECH", null);
        decide(delegate, id, "APPROVE", null, 403);
        // expired delegation grants nothing
        jdbc.update("""
                insert into delegations (id, delegator_id, delegate_id, scope, valid_from, valid_to, created_by, created_at)
                values (?, ?, ?, 'APPROVALS', ?, ?, ?, now())
                """, UUID.randomUUID(), hod, delegate, java.sql.Timestamp.from(Instant.now().minus(3, ChronoUnit.DAYS)),
                java.sql.Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS)), hod);
        decide(delegate, id, "APPROVE", null, 403);
        postAs(hod, "/api/v1/delegations", Map.of("delegatorId", hod, "delegateId", delegate, "scope", "APPROVALS",
                "validFrom", Instant.now().minusSeconds(60).toString(), "validTo", Instant.now().plus(2, ChronoUnit.DAYS).toString()))
                .andExpect(status().isCreated());
        JsonNode r = decide(delegate, id, "APPROVE", "on behalf of HOD", 200);
        JsonNode approval = r.get("history").get(1);
        assertThat(approval.get("onBehalfOfName").asString()).isEqualTo("Dr. Suresh Patil");
        // the delegator cannot then decide the same stage again
        assertThat(r.get("request").get("currentStage").asString()).isEqualTo("Principal approval");
    }

    @Test
    void delegateCannotApproveOwnRequest() throws Exception {
        UUID hod = user("hod.mba");
        UUID delegate = user("nikhil.joshi");
        postAs(hod, "/api/v1/delegations", Map.of("delegatorId", hod, "delegateId", delegate, "scope", "APPROVALS",
                "validFrom", Instant.now().minusSeconds(60).toString(), "validTo", Instant.now().plus(1, ChronoUnit.DAYS).toString()))
                .andExpect(status().isCreated());
        String id = submit(delegate, "CONFERENCE", "MBA", null);
        decide(delegate, id, "APPROVE", null, 403);
    }

    @Test
    void cannotDelegateSomeoneElsesAuthority() throws Exception {
        postAs(user("anita.rao"), "/api/v1/delegations", Map.of("delegatorId", user("hod.cse"), "delegateId", user("anita.rao"),
                "scope", "APPROVALS", "validFrom", Instant.now().toString(), "validTo", Instant.now().plus(1, ChronoUnit.DAYS).toString()))
                .andExpect(status().isForbidden());
    }

    @Test
    void concurrentDecisionsOnSameStageResultInOneApproval() throws Exception {
        String id = submit(user("deepa.kulkarni"), "CONFERENCE", "ECE", null);
        UUID hod = user("hod.ece");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            tasks.add(() -> postAs(hod, "/api/v1/requests/{id}/decisions", Map.of("action", "APPROVE"), id)
                    .andReturn().getResponse().getStatus());
        }
        List<Integer> codes = new ArrayList<>();
        for (Future<Integer> f : pool.invokeAll(tasks)) codes.add(f.get());
        pool.shutdown();
        assertThat(codes).containsOnlyOnce(200);
        Integer approvals = jdbc.queryForObject("select count(*) from request_decisions where request_id = ?::uuid and action = 'APPROVE'",
                Integer.class, id);
        assertThat(approvals).isEqualTo(1);
    }

    @Test
    void requesterCancelsPendingRequest() throws Exception {
        UUID requester = user("vikram.singh");
        String id = submit(requester, "GENERAL", "CSE", null);
        postAs(user("anita.rao"), "/api/v1/requests/{id}/cancel", Map.of("reason", "x"), id).andExpect(status().isForbidden());
        postAs(requester, "/api/v1/requests/{id}/cancel", Map.of("reason", "No longer needed"), id)
                .andExpect(status().isOk()).andExpect(jsonPath("$.request.status").value("CANCELLED"));
        decide(user("hod.cse"), id, "APPROVE", null, 422);
    }

    @Test
    void templateChangesDoNotAffectSubmittedRequests() throws Exception {
        String id = submit(user("anita.rao"), "EXTERNAL_EXAM", "CSE", null);
        String templateId = jdbc.queryForObject("select id::text from workflow_templates where request_type = 'EXTERNAL_EXAM' and active", String.class);
        putAs(user("admin"), "/api/v1/approvals/templates/{id}", Map.of("requestType", "EXTERNAL_EXAM", "name", "External exam (principal only)",
                "stages", List.of(Map.of("seq", 1, "name", "Principal", "approverRole", "PRINCIPAL", "approverScope", "COLLEGE"))), templateId)
                .andExpect(status().isOk());
        // existing request still waits on the HOD stage from its snapshot
        JsonNode d = body(getAs(user("anita.rao"), "/api/v1/requests/{id}", id));
        assertThat(d.get("request").get("currentStage").asString()).isEqualTo("HOD approval");
        // a new request follows the new version
        String id2 = submit(user("anita.rao"), "EXTERNAL_EXAM", "CSE", null);
        JsonNode d2 = body(getAs(user("anita.rao"), "/api/v1/requests/{id}", id2));
        assertThat(d2.get("request").get("currentStage").asString()).isEqualTo("Principal");
    }

    @Test
    void escalationAlertsButNeverApproves() throws Exception {
        String id = submit(user("meera.nair"), "GENERAL", "CSE", null);
        jdbc.update("update request_stages set due_at = now() - interval '1 hour' where request_id = ?::uuid and status = 'PENDING'", id);
        UUID admin = user("admin");
        // trigger through the service as the scheduler would
        int n = approvals.escalateOverdue();
        assertThat(n).isGreaterThanOrEqualTo(1);
        JsonNode d = body(getAs(admin, "/api/v1/requests/{id}", id));
        assertThat(d.get("request").get("status").asString()).isEqualTo("PENDING");
        assertThat(d.get("history").toString()).contains("ESCALATE");
    }

    @org.springframework.beans.factory.annotation.Autowired
    ApprovalService approvals;
}
