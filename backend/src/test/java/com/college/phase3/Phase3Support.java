package com.college.phase3;

import com.college.support.IntegrationTestBase;
import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Shared helpers for Phase 3 tests. */
public abstract class Phase3Support extends IntegrationTestBase {

    /**
     * Drives an approval request to completion as the principal. Routes whose first approver is the requester's own
     * role (accountant, exam officer, HOD) are re-routed to the principal by the engine, so the principal decides each
     * stage.
     */
    public void approveFully(String requestId) throws Exception {
        UUID requester = jdbc.queryForObject("select requester_id from approval_requests where id = ?::uuid", UUID.class, requestId);
        for (int i = 0; i < 6; i++) {
            String status = jdbc.queryForObject("select status from approval_requests where id = ?::uuid", String.class, requestId);
            if (!"PENDING".equals(status)) break;
            UUID approver = approverForCurrentStage(requestId, requester);
            int code = postAs(approver, "/api/v1/requests/{id}/decisions", Map.of("action", "APPROVE"), requestId).andReturn().getResponse().getStatus();
            assertThat(code).as("decision by an eligible approver").isEqualTo(200);
        }
        JsonNode done = body(getAs(requester, "/api/v1/requests/{id}", requestId));
        assertThat(done.get("request").get("status").asString()).isEqualTo("APPROVED");
    }

    /**
     * Someone other than the requester who holds the pending stage's role (in the request's department for
     * department-scoped stages). Other test classes may have created extra holders of a role, so this does not
     * assume who it is.
     */
    private UUID approverForCurrentStage(String requestId, UUID requester) {
        return jdbc.queryForList("""
                select ur.user_id from request_stages s join approval_requests r on r.id = s.request_id
                join roles ro on ro.code = s.approver_role join user_roles ur on ur.role_id = ro.id join users u on u.id = ur.user_id
                where s.request_id = ?::uuid and s.status = 'PENDING' and ur.revoked_at is null and u.status = 'ACTIVE'
                  and ur.valid_from <= current_date and (ur.valid_to is null or ur.valid_to >= current_date)
                  and ur.user_id <> ?
                  and (s.approver_scope <> 'DEPARTMENT' or ur.department_id is null or ur.department_id = r.department_id)
                order by u.created_at limit 1
                """, UUID.class, requestId, requester).stream().findFirst()
                .orElseThrow(() -> new AssertionError("No eligible approver for the pending stage of " + requestId));
    }

    protected UUID studentId(String login) {
        return jdbc.queryForObject("select id from students where email = ?", UUID.class, login + "@college.example");
    }

    protected UUID activeTerm() {
        return jdbc.queryForObject("select id from terms where status = 'ACTIVE' order by start_date limit 1", UUID.class);
    }
}
