package com.college.finance;

import com.college.finance.FinanceDtos.*;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class FinanceController {

    private final FeeService fees;
    private final PaymentService payments;
    private final RefundService refunds;
    private final ScholarshipService scholarships;

    public FinanceController(FeeService fees, PaymentService payments, RefundService refunds, ScholarshipService scholarships) {
        this.fees = fees;
        this.payments = payments;
        this.refunds = refunds;
        this.scholarships = scholarships;
    }

    // ---------------------------------------------------------------- setup

    @GetMapping("/fees/heads")
    public List<FeeHeadView> heads() {
        return fees.heads();
    }

    @PostMapping("/fees/heads")
    @ResponseStatus(HttpStatus.CREATED)
    public FeeHeadView createHead(@Valid @RequestBody FeeHeadInput body) {
        return fees.saveHead(null, body);
    }

    @PutMapping("/fees/heads/{id}")
    public FeeHeadView updateHead(@PathVariable UUID id, @Valid @RequestBody FeeHeadInput body) {
        return fees.saveHead(id, body);
    }

    @GetMapping("/fees/plans")
    public List<PlanView> plans() {
        return fees.plans();
    }

    @PostMapping("/fees/plans")
    @ResponseStatus(HttpStatus.CREATED)
    public PlanView createPlan(@Valid @RequestBody PlanInput body) {
        return fees.createPlan(body);
    }

    @GetMapping("/fees/plans/{id}")
    public PlanView plan(@PathVariable UUID id) {
        return fees.plan(id);
    }

    @PostMapping("/fees/plans/{id}/items")
    public PlanView addItem(@PathVariable UUID id, @Valid @RequestBody PlanItemInput body) {
        return fees.addItem(id, body);
    }

    @DeleteMapping("/fees/plans/{id}/items/{itemId}")
    public PlanView removeItem(@PathVariable UUID id, @PathVariable UUID itemId) {
        return fees.removeItem(id, itemId);
    }

    @PostMapping("/fees/plans/{id}/activate")
    public PlanView activate(@PathVariable UUID id) {
        return fees.activate(id);
    }

    @PostMapping("/fees/plans/{id}/generate")
    public GenerateResult generate(@PathVariable UUID id) {
        return fees.generate(id);
    }

    // ---------------------------------------------------------------- obligations and accounts

    @PostMapping("/fees/obligations")
    @ResponseStatus(HttpStatus.CREATED)
    public ObligationView charge(@Valid @RequestBody ChargeInput body) {
        return fees.charge(body);
    }

    @PostMapping("/fees/obligations/{id}/waive")
    public ObligationView waive(@PathVariable UUID id, @Valid @RequestBody ReasonInput body) {
        return fees.waive(id, body.reason());
    }

    @PostMapping("/fees/obligations/{id}/cancel")
    public ObligationView cancel(@PathVariable UUID id, @Valid @RequestBody ReasonInput body) {
        return fees.cancel(id, body.reason());
    }

    @GetMapping("/fees/me")
    public Account myAccount() {
        return fees.account(null);
    }

    @GetMapping("/fees/students/{studentId}")
    public Account account(@PathVariable UUID studentId) {
        return fees.account(studentId);
    }

    @GetMapping("/fees/dues")
    public List<DueRow> dues(@RequestParam(defaultValue = "false") boolean overdueOnly, @RequestParam(required = false) String q) {
        return fees.dues(overdueOnly, q);
    }

    // ---------------------------------------------------------------- payments

    @PostMapping("/payments/initiate")
    public InitiateResult initiate(@Valid @RequestBody InitiateInput body) {
        return payments.initiate(body);
    }

    @GetMapping("/payments/sandbox/{ref}")
    public SandboxCheckout sandbox(@PathVariable String ref) {
        return payments.sandboxCheckout(ref);
    }

    @PostMapping("/payments/sandbox/{ref}/complete")
    public PaymentView sandboxComplete(@PathVariable String ref, @Valid @RequestBody SandboxCompleteInput body) {
        return payments.sandboxComplete(ref, body.outcome());
    }

    /** Provider callback: authenticated by its HMAC signature, not by a session (no CSRF, no login). */
    @PostMapping("/payments/webhooks/{provider}")
    public ResponseEntity<Map<String, String>> callback(@PathVariable String provider, @RequestBody String body,
                                                        @RequestHeader(value = "X-Signature", required = false) String signature) {
        String outcome = payments.handleCallback(provider.toUpperCase(), body, signature);
        HttpStatus status = "REJECTED_SIGNATURE".equals(outcome) ? HttpStatus.UNAUTHORIZED
                : "REJECTED_VERIFICATION".equals(outcome) ? HttpStatus.UNPROCESSABLE_CONTENT : HttpStatus.OK;
        return ResponseEntity.status(status).body(Map.of("outcome", outcome));
    }

    @PostMapping("/payments/offline")
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentView offline(@Valid @RequestBody OfflinePaymentInput body) {
        return payments.recordOffline(body);
    }

    @GetMapping("/payments")
    public List<PaymentView> search(@RequestParam(required = false) String status,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return payments.search(status, from, to);
    }

    @GetMapping("/payments/{id}")
    public PaymentView payment(@PathVariable UUID id) {
        return payments.get(id);
    }

    @GetMapping("/payments/reconciliation")
    public Reconciliation reconciliation(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return payments.reconciliation(date);
    }

    @PostMapping("/payments/reconciliation")
    public Reconciliation reconcile(@Valid @RequestBody ReconcileInput body) {
        return payments.markReconciled(body.date());
    }

    @GetMapping("/receipts/{id}")
    public ReceiptView receipt(@PathVariable UUID id) {
        return payments.receipt(id);
    }

    @PostMapping("/refunds")
    @ResponseStatus(HttpStatus.CREATED)
    public RefundView refund(@Valid @RequestBody RefundInput body) {
        return refunds.request(body);
    }

    // ---------------------------------------------------------------- scholarships

    @GetMapping("/scholarships/schemes")
    public List<SchemeView> schemes() {
        return scholarships.schemes();
    }

    @PostMapping("/scholarships/schemes")
    @ResponseStatus(HttpStatus.CREATED)
    public SchemeView createScheme(@Valid @RequestBody SchemeInput body) {
        return scholarships.saveScheme(null, body);
    }

    @PutMapping("/scholarships/schemes/{id}")
    public SchemeView updateScheme(@PathVariable UUID id, @Valid @RequestBody SchemeInput body) {
        return scholarships.saveScheme(id, body);
    }

    @GetMapping("/scholarships/applications")
    public List<ApplicationView> applications(@RequestParam(required = false) UUID schemeId, @RequestParam(required = false) String status) {
        return scholarships.applications(schemeId, status);
    }

    @PostMapping("/scholarships/applications")
    @ResponseStatus(HttpStatus.CREATED)
    public ApplicationView apply(@Valid @RequestBody ApplyInput body) {
        return scholarships.apply(body);
    }

    @PostMapping("/scholarships/applications/{id}/withdraw")
    public ApplicationView withdraw(@PathVariable UUID id) {
        return scholarships.withdraw(id);
    }

    @PostMapping("/scholarships/applications/{id}/recommend")
    public ApplicationView recommend(@PathVariable UUID id, @Valid @RequestBody RecommendInput body) {
        return scholarships.recommend(id, body);
    }

    @PostMapping("/scholarships/applications/{id}/reject")
    public ApplicationView reject(@PathVariable UUID id, @Valid @RequestBody ReasonInput body) {
        return scholarships.reject(id, body.reason());
    }
}
