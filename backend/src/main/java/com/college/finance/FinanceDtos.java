package com.college.finance;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class FinanceDtos {

    private FinanceDtos() {
    }

    // ---------------------------------------------------------------- fee setup

    public record FeeHeadView(UUID id, String code, String name, boolean refundable, boolean active) {
    }

    public record FeeHeadInput(@NotBlank @Size(max = 30) @Pattern(regexp = "[A-Z0-9_]+") String code,
                               @NotBlank @Size(max = 120) String name, Boolean refundable, Boolean active) {
    }

    public record PlanItemView(UUID id, UUID feeHeadId, String feeHead, int installmentNo, BigDecimal amount, LocalDate dueDate) {
    }

    public record PlanView(UUID id, String name, UUID academicYearId, String academicYear, UUID programId, String programCode,
                           UUID batchId, String batchName, String currency, String status, BigDecimal total, int students,
                           int obligations, List<PlanItemView> items, Long version) {
    }

    public record PlanInput(@NotBlank @Size(max = 200) String name, @NotNull UUID academicYearId, UUID programId, UUID batchId,
                            @Pattern(regexp = "[A-Z]{3}") String currency) {
    }

    public record PlanItemInput(@NotNull UUID feeHeadId, @NotNull @Min(1) @Max(12) Integer installmentNo,
                                @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
                                @NotNull LocalDate dueDate) {
    }

    public record GenerateResult(int students, int created, int alreadyExisting) {
    }

    public record ChargeInput(@NotNull UUID studentId, @NotNull UUID feeHeadId, @NotBlank @Size(max = 300) String description,
                              @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
                              @NotNull LocalDate dueDate) {
    }

    public record ReasonInput(@NotBlank @Size(max = 1000) String reason) {
    }

    // ---------------------------------------------------------------- student account

    public record ObligationView(UUID id, String feeHead, String description, BigDecimal amount, BigDecimal paid,
                                 BigDecimal concession, BigDecimal outstanding, String currency, LocalDate dueDate,
                                 boolean overdue, String status) {
    }

    public record PaymentView(UUID id, UUID studentId, String studentName, BigDecimal amount, String currency, String method,
                              String provider, String providerRef, String status, String failureReason, String referenceNote,
                              String receiptNo, UUID receiptId, boolean sandbox, boolean reconciled, Instant createdAt,
                              Instant completedAt, BigDecimal refunded) {
    }

    public record LedgerView(UUID id, String entryType, BigDecimal amount, String currency, String description, Instant createdAt) {
    }

    public record RefundView(UUID id, UUID paymentId, BigDecimal amount, String reason, String status, UUID approvalRequestId,
                             Instant createdAt, Instant processedAt) {
    }

    public record Account(UUID studentId, String studentName, String rollNo, String currency, BigDecimal totalCharged,
                          BigDecimal totalPaid, BigDecimal totalConcession, BigDecimal balance, BigDecimal overdue,
                          List<ObligationView> obligations, List<PaymentView> payments, List<RefundView> refunds,
                          List<LedgerView> ledger, boolean canPay, boolean canManage) {
    }

    public record DueRow(UUID studentId, String rollNo, String studentName, String batch, BigDecimal outstanding,
                         BigDecimal overdue, LocalDate oldestDue) {
    }

    // ---------------------------------------------------------------- payments

    public record InitiateInput(@NotNull UUID studentId, @NotEmpty @Size(max = 50) List<UUID> obligationIds,
                                @NotBlank @Size(min = 8, max = 100) String idempotencyKey) {
    }

    public record InitiateResult(UUID paymentId, String providerRef, BigDecimal amount, String currency, String checkoutPath,
                                 boolean sandbox) {
    }

    public record SandboxCheckout(String providerRef, BigDecimal amount, String currency, String payerName, String status) {
    }

    public record SandboxCompleteInput(@NotBlank @Pattern(regexp = "SUCCESS|FAILURE") String outcome) {
    }

    public record OfflinePaymentInput(@NotNull UUID studentId, @NotEmpty @Size(max = 50) List<UUID> obligationIds,
                                      @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
                                      @NotBlank @Pattern(regexp = "CASH|CHEQUE|BANK_TRANSFER") String method,
                                      @Size(max = 300) String reference,
                                      @NotBlank @Size(min = 8, max = 100) String idempotencyKey) {
    }

    public record ReceiptView(UUID id, String receiptNo, UUID paymentId, String studentName, String rollNo, String program,
                              BigDecimal amount, String currency, String method, String providerRef, Instant issuedAt,
                              List<ReceiptLine> lines, String collegeName, boolean sandbox) {
    }

    public record ReceiptLine(String description, BigDecimal amount) {
    }

    public record ReconRow(String providerRef, UUID paymentId, String studentName, String method, BigDecimal paymentAmount,
                           BigDecimal gatewayAmount, BigDecimal ledgerAmount, String status, boolean reconciled) {
    }

    public record Reconciliation(LocalDate date, int matched, int mismatched, BigDecimal collected, List<ReconRow> rows) {
    }

    public record ReconcileInput(@NotNull LocalDate date) {
    }

    public record RefundInput(@NotNull UUID paymentId, @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
                              @NotBlank @Size(max = 1000) String reason) {
    }

    // ---------------------------------------------------------------- scholarships

    public record SchemeView(UUID id, String name, String description, UUID academicYearId, String academicYear,
                             String awardType, BigDecimal awardValue, LocalDate opensOn, LocalDate closesOn, Integer seats,
                             int awarded, int applications, String status, boolean open, String myApplicationStatus, Long version) {
    }

    public record SchemeInput(@NotBlank @Size(max = 200) String name, @Size(max = 4000) String description,
                              @NotNull UUID academicYearId, @NotBlank @Pattern(regexp = "FIXED|PERCENT") String awardType,
                              @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal awardValue,
                              @NotNull LocalDate opensOn, @NotNull LocalDate closesOn, @Min(1) Integer seats,
                              @Pattern(regexp = "OPEN|CLOSED") String status) {
    }

    public record ApplyInput(@NotNull UUID schemeId, @NotBlank @Size(max = 4000) String statement) {
    }

    public record ApplicationView(UUID id, UUID schemeId, String schemeName, UUID studentId, String studentName, String rollNo,
                                  String statement, String status, BigDecimal recommendedAmount, BigDecimal awardedAmount,
                                  UUID approvalRequestId, Instant createdAt, Instant decidedAt, BigDecimal maxAward) {
    }

    public record RecommendInput(@NotNull @DecimalMin("0.01") @DecimalMax("10000000") @Digits(integer = 10, fraction = 2) BigDecimal amount,
                                 @Size(max = 1000) String note) {
    }
}
