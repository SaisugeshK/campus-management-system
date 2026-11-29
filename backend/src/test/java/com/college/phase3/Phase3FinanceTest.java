package com.college.phase3;

import com.college.shared.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3 finance: accounts, sandbox payments and callbacks, offline payments, refunds, scholarships, reconciliation. */
class Phase3FinanceTest extends Phase3Support {

    @Autowired
    AppProperties props;

    private String openObligation(UUID studentId) {
        return jdbc.queryForList("""
                select id::text from fee_obligations o where student_id = ? and status in ('OPEN','PARTIAL')
                  and not exists (select 1 from payment_allocations a join payments p on p.id = a.payment_id where a.obligation_id = o.id and p.status = 'INITIATED')
                order by due_date limit 1
                """, String.class, studentId).stream().findFirst().orElseThrow();
    }

    private String sign(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(props.payments().webhookSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void feeAccountsAreVisibleOnlyToTheStudentGuardianAndFinance() throws Exception {
        UUID aarav = studentId("aarav.kumar");
        JsonNode acc = body(getAs(user("aarav.kumar"), "/api/v1/fees/me").andExpect(status().isOk()));
        assertThat(acc.get("obligations").size()).isPositive();
        assertThat(acc.get("canPay").asBoolean()).isTrue();
        getAs(user("guardian"), "/api/v1/fees/students/{id}", aarav).andExpect(status().isOk());
        getAs(user("accounts"), "/api/v1/fees/students/{id}", aarav).andExpect(status().isOk());
        getAs(user("diya.sharma"), "/api/v1/fees/students/{id}", aarav).andExpect(status().isNotFound());
        getAs(user("anita.rao"), "/api/v1/fees/students/{id}", aarav).andExpect(status().isNotFound());
        // Ledger balance equals charges minus payments and concessions plus refunds.
        BigDecimal balance = jdbc.queryForObject("select coalesce(sum(amount), 0) from ledger_entries where student_id = ?", BigDecimal.class, aarav);
        assertThat(new BigDecimal(acc.get("balance").asString())).isEqualByComparingTo(balance);
    }

    @Test
    void sandboxPaymentSucceedsOnlyThroughAVerifiedCallbackAndExactlyOnce() throws Exception {
        UUID payer = user("rohan.gupta");
        UUID student = studentId("rohan.gupta");
        String ob = openObligation(student);
        BigDecimal outstanding = jdbc.queryForObject("select amount - paid_amount - concession_amount from fee_obligations where id = ?::uuid", BigDecimal.class, ob);
        String key = "test-" + UUID.randomUUID();
        Map<String, Object> init = Map.of("studentId", student.toString(), "obligationIds", List.of(ob), "idempotencyKey", key);
        postAs(user("diya.sharma"), "/api/v1/payments/initiate", init).andExpect(status().isNotFound());
        JsonNode first = body(postAs(payer, "/api/v1/payments/initiate", init).andExpect(status().isOk()));
        JsonNode again = body(postAs(payer, "/api/v1/payments/initiate", init).andExpect(status().isOk()));
        assertThat(again.get("paymentId").asString()).isEqualTo(first.get("paymentId").asString());
        postAs(payer, "/api/v1/payments/initiate", Map.of("studentId", student.toString(), "obligationIds", List.of(ob), "idempotencyKey", key + "-2"))
                .andExpect(status().isConflict());
        String ref = first.get("providerRef").asString();
        String paymentId = first.get("paymentId").asString();

        // A forged callback is rejected; a correctly signed one the gateway never settled is rejected too.
        String fake = "{\"eventId\":\"evt_forged\",\"providerRef\":\"" + ref + "\",\"outcome\":\"SUCCESS\",\"amount\":\"" + outstanding.toPlainString() + "\"}";
        mvc.perform(post("/api/v1/payments/webhooks/mock").contentType(MediaType.APPLICATION_JSON).content(fake).header("X-Signature", "00ff"))
                .andExpect(status().isUnauthorized());
        String unsettled = "{\"eventId\":\"evt_" + UUID.randomUUID() + "\",\"providerRef\":\"" + ref + "\",\"outcome\":\"SUCCESS\",\"amount\":\"" + outstanding.toPlainString() + "\"}";
        mvc.perform(post("/api/v1/payments/webhooks/mock").contentType(MediaType.APPLICATION_JSON).content(unsettled).header("X-Signature", sign(unsettled)))
                .andExpect(status().isUnprocessableContent());
        assertThat(jdbc.queryForObject("select status from payments where id = ?::uuid", String.class, paymentId)).isEqualTo("INITIATED");

        JsonNode done = body(postAs(payer, "/api/v1/payments/sandbox/{ref}/complete", Map.of("outcome", "SUCCESS"), ref).andExpect(status().isOk()));
        assertThat(done.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(done.get("receiptNo").asString()).startsWith("RCPT-");
        assertThat(jdbc.queryForObject("select status from fee_obligations where id = ?::uuid", String.class, ob)).isEqualTo("PAID");

        // A genuine, verifiable callback delivered again (provider retry) changes nothing.
        String retry = "{\"eventId\":\"evt_retry_" + UUID.randomUUID() + "\",\"providerRef\":\"" + ref + "\",\"outcome\":\"SUCCESS\",\"amount\":\"" + outstanding.toPlainString() + "\"}";
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/payments/webhooks/mock").contentType(MediaType.APPLICATION_JSON).content(retry).header("X-Signature", sign(retry)))
                    .andExpect(status().isOk());
        }
        Integer ledgerRows = jdbc.queryForObject("select count(*) from ledger_entries where payment_id = ?::uuid and entry_type = 'PAYMENT'", Integer.class, paymentId);
        Integer receipts = jdbc.queryForObject("select count(*) from receipts where payment_id = ?::uuid", Integer.class, paymentId);
        assertThat(ledgerRows).isEqualTo(1);
        assertThat(receipts).isEqualTo(1);
        getAs(payer, "/api/v1/receipts/{id}", done.get("receiptId").asString()).andExpect(status().isOk());
        getAs(user("diya.sharma"), "/api/v1/receipts/{id}", done.get("receiptId").asString()).andExpect(status().isNotFound());

        // The day's reconciliation matches the gateway, the payment and the ledger.
        JsonNode recon = body(getAs(user("accounts"), "/api/v1/payments/reconciliation?date={d}", LocalDate.now(props.zone())).andExpect(status().isOk()));
        boolean matched = false;
        for (JsonNode r : recon.get("rows")) if (ref.equals(r.get("providerRef").asString(null))) matched = "MATCHED".equals(r.get("status").asString());
        assertThat(matched).isTrue();
        getAs(payer, "/api/v1/payments/reconciliation?date={d}", LocalDate.now()).andExpect(status().isForbidden());
    }

    @Test
    void declinedPaymentLeavesTheFeeOutstanding() throws Exception {
        UUID payer = user("sanya.iyer");
        UUID student = studentId("sanya.iyer");
        String ob = openObligation(student);
        JsonNode init = body(postAs(payer, "/api/v1/payments/initiate", Map.of("studentId", student.toString(), "obligationIds", List.of(ob),
                "idempotencyKey", "test-" + UUID.randomUUID())).andExpect(status().isOk()));
        JsonNode failed = body(postAs(payer, "/api/v1/payments/sandbox/{ref}/complete", Map.of("outcome", "FAILURE"), init.get("providerRef").asString())
                .andExpect(status().isOk()));
        assertThat(failed.get("status").asString()).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("select status from fee_obligations where id = ?::uuid", String.class, ob)).isIn("OPEN", "PARTIAL");
        Integer receipts = jdbc.queryForObject("select count(*) from receipts where payment_id = ?::uuid", Integer.class, init.get("paymentId").asString());
        assertThat(receipts).isZero();
    }

    @Test
    void ledgerEntriesCannotBeEditedOrDeleted() {
        UUID id = jdbc.queryForObject("select id from ledger_entries limit 1", UUID.class);
        assertThatThrownBy(() -> jdbc.update("update ledger_entries set amount = 1 where id = ?", id)).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("delete from ledger_entries where id = ?", id)).hasMessageContaining("append-only");
    }

    @Test
    void offlinePaymentsNeedFinanceStaffAndAreIdempotent() throws Exception {
        UUID student = studentId("vihaan.reddy");
        String ob = openObligation(student);
        String key = "test-" + UUID.randomUUID();
        Map<String, Object> body = Map.of("studentId", student.toString(), "obligationIds", List.of(ob), "amount", 1000, "method", "CASH", "idempotencyKey", key);
        postAs(user("vihaan.reddy"), "/api/v1/payments/offline", body).andExpect(status().isForbidden());
        JsonNode p1 = body(postAs(user("accounts"), "/api/v1/payments/offline", body).andExpect(status().isCreated()));
        JsonNode p2 = body(postAs(user("accounts"), "/api/v1/payments/offline", body).andExpect(status().isCreated()));
        assertThat(p2.get("id").asString()).isEqualTo(p1.get("id").asString());
        assertThat(jdbc.queryForObject("select status from fee_obligations where id = ?::uuid", String.class, ob)).isEqualTo("PARTIAL");
    }

    @Test
    void refundsNeedApprovalAndReopenTheFee() throws Exception {
        UUID student = studentId("gauri.rao");
        String ob = openObligation(student);
        BigDecimal outstanding = jdbc.queryForObject("select amount - paid_amount - concession_amount from fee_obligations where id = ?::uuid", BigDecimal.class, ob);
        JsonNode pay = body(postAs(user("accounts"), "/api/v1/payments/offline", Map.of("studentId", student.toString(), "obligationIds", List.of(ob),
                "amount", outstanding, "method", "CHEQUE", "reference", "CHQ-1", "idempotencyKey", "test-" + UUID.randomUUID())).andExpect(status().isCreated()));
        String paymentId = pay.get("id").asString();
        postAs(user("accounts"), "/api/v1/refunds", Map.of("paymentId", paymentId, "amount", outstanding.add(BigDecimal.ONE), "reason", "Too much"))
                .andExpect(status().isUnprocessableContent());
        postAs(user("gauri.rao"), "/api/v1/refunds", Map.of("paymentId", paymentId, "amount", 100, "reason", "x")).andExpect(status().isForbidden());
        JsonNode refund = body(postAs(user("accounts"), "/api/v1/refunds", Map.of("paymentId", paymentId, "amount", 1000, "reason", "Duplicate cheque"))
                .andExpect(status().isCreated()));
        assertThat(jdbc.queryForObject("select status from fee_obligations where id = ?::uuid", String.class, ob)).isEqualTo("PAID");
        approveFully(refund.get("approvalRequestId").asString());
        assertThat(jdbc.queryForObject("select status from refunds where id = ?::uuid", String.class, refund.get("id").asString())).isEqualTo("APPROVED");
        assertThat(jdbc.queryForObject("select status from fee_obligations where id = ?::uuid", String.class, ob)).isEqualTo("PARTIAL");
        Integer refundEntries = jdbc.queryForObject("select count(*) from ledger_entries where refund_id = ?::uuid and entry_type = 'REFUND'", Integer.class,
                refund.get("id").asString());
        assertThat(refundEntries).isEqualTo(1);
    }

    @Test
    void scholarshipAwardsAreCappedApprovedAndAppliedAsConcessions() throws Exception {
        UUID applicantUser = user("harsh.singh");
        UUID applicant = studentId("harsh.singh");
        JsonNode schemes = body(getAs(applicantUser, "/api/v1/scholarships/schemes").andExpect(status().isOk()));
        String schemeId = null;
        for (JsonNode s : schemes) if (s.get("open").asBoolean()) schemeId = s.get("id").asString();
        org.junit.jupiter.api.Assumptions.assumeTrue(schemeId != null, "No open scholarship scheme");
        JsonNode app = body(postAs(applicantUser, "/api/v1/scholarships/applications", Map.of("schemeId", schemeId, "statement", "Merit"))
                .andExpect(status().isCreated()));
        postAs(applicantUser, "/api/v1/scholarships/applications", Map.of("schemeId", schemeId, "statement", "again")).andExpect(status().isConflict());
        String id = app.get("id").asString();
        BigDecimal max = new BigDecimal(app.get("maxAward").asString());
        postAs(applicantUser, "/api/v1/scholarships/applications/{id}/recommend", Map.of("amount", 10), id).andExpect(status().isForbidden());
        postAs(user("accounts"), "/api/v1/scholarships/applications/{id}/recommend", Map.of("amount", max.add(BigDecimal.ONE)), id)
                .andExpect(status().isUnprocessableContent());
        BigDecimal award = max.min(new BigDecimal("5000")).max(BigDecimal.ONE);
        BigDecimal before = jdbc.queryForObject("select coalesce(sum(concession_amount), 0) from fee_obligations where student_id = ?", BigDecimal.class, applicant);
        JsonNode rec = body(postAs(user("accounts"), "/api/v1/scholarships/applications/{id}/recommend", Map.of("amount", award, "note", "Top 5%"), id)
                .andExpect(status().isOk()));
        assertThat(rec.get("status").asString()).isEqualTo("UNDER_REVIEW");
        approveFully(rec.get("approvalRequestId").asString());
        JsonNode after = body(getAs(applicantUser, "/api/v1/scholarships/applications"));
        String status = null;
        for (JsonNode a : after) if (a.get("id").asString().equals(id)) status = a.get("status").asString();
        assertThat(status).isEqualTo("AWARDED");
        BigDecimal concessions = jdbc.queryForObject("select coalesce(sum(concession_amount), 0) from fee_obligations where student_id = ?", BigDecimal.class, applicant);
        assertThat(concessions.subtract(before)).isPositive();
    }

    @Test
    void generatingDuesTwiceCreatesNothingNew() throws Exception {
        String plan = jdbc.queryForObject("select id::text from fee_plans where status = 'ACTIVE' limit 1", String.class);
        // The first run may create dues for students enrolled since the plan was generated; a second run creates none.
        postAs(user("accounts"), "/api/v1/fees/plans/{id}/generate", null, plan).andExpect(status().isOk());
        JsonNode r = body(postAs(user("accounts"), "/api/v1/fees/plans/{id}/generate", null, plan).andExpect(status().isOk()));
        assertThat(r.get("created").asInt()).isZero();
        assertThat(r.get("alreadyExisting").asInt()).isPositive();
        postAs(user("anita.rao"), "/api/v1/fees/plans/{id}/generate", null, plan).andExpect(status().isForbidden());
    }
}
