package com.college.approvals;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ApprovalDtos {

    private ApprovalDtos() {
    }

    public record NewRequest(@NotBlank @Pattern(regexp = "[A-Z_]{2,50}") String requestType,
                             @NotBlank @Size(max = 300) String title, UUID departmentId,
                             @DecimalMin("0") BigDecimal amount, @Size(max = 20000) String payload,
                             Boolean submit) {
    }

    public record ReviseRequest(@NotBlank @Size(max = 300) String title, @DecimalMin("0") BigDecimal amount,
                                @Size(max = 20000) String payload, @Size(max = 1000) String note,
                                @NotNull Long version) {
    }

    public record DecisionRequest(UUID stageId, @NotBlank @Pattern(regexp = "APPROVE|REJECT|RETURN") String action,
                                  @Size(max = 2000) String comment, Long version) {
    }

    public record ReasonRequest(@NotBlank @Size(max = 1000) String reason) {
    }

    public record CommentRequest(@NotBlank @Size(max = 2000) String comment) {
    }

    public record RequestSummary(UUID id, String requestType, String title, UUID requesterId, String requesterName,
                                 UUID departmentId, String departmentName, BigDecimal amount, String currency,
                                 String status, Integer currentSeq, String currentStage, Instant submittedAt,
                                 Instant completedAt, Instant createdAt, Long version) {
    }

    public record StageView(UUID id, int round, int seq, String name, String approverRole, String approverScope,
                            int quorum, int approvals, String status, Instant dueAt, Instant activatedAt,
                            Instant completedAt, Instant escalatedAt) {
    }

    public record DecisionView(UUID id, UUID stageId, UUID actorId, String actorName, UUID onBehalfOf,
                               String onBehalfOfName, String action, String comment, int revision, Instant createdAt) {
    }

    public record VersionView(int revision, String title, BigDecimal amount, String payload, String note,
                              UUID createdBy, Instant createdAt) {
    }

    public record RequestDetail(RequestSummary request, String payload, String subjectType, UUID subjectId,
                                TemplateSnapshot template, List<StageView> stages, List<DecisionView> history,
                                List<VersionView> versions, List<String> allowedActions, UUID actionableStageId,
                                UUID actingOnBehalfOf) {
    }

    public record InboxItem(RequestSummary request, StageView stage, UUID onBehalfOf, String onBehalfOfName,
                            boolean overdue) {
    }

    public record StageInput(@Min(1) @Max(20) int seq, @NotBlank @Size(max = 100) String name,
                             @NotBlank String approverRole,
                             @NotBlank @Pattern(regexp = "DEPARTMENT|COLLEGE|ADVISER|NAMED_USER") String approverScope,
                             UUID namedUserId, @Min(1) @Max(10) Integer quorum, @Min(1) @Max(720) Integer dueHours,
                             String escalateToRole, @DecimalMin("0") BigDecimal minAmount) {
    }

    public record TemplateInput(@NotBlank @Pattern(regexp = "[A-Z_]{2,50}") String requestType,
                                @NotBlank @Size(max = 200) String name, UUID departmentId,
                                @DecimalMin("0") BigDecimal minAmount, @DecimalMin("0") BigDecimal maxAmount,
                                @Min(0) @Max(10) Integer requiredAttachments, @Size(max = 500) String description,
                                @NotEmpty List<StageInput> stages) {
    }

    public record TemplateView(UUID id, String requestType, String name, UUID departmentId, BigDecimal minAmount,
                               BigDecimal maxAmount, int templateVersion, boolean active, int requiredAttachments,
                               String description, List<StageInput> stages) {
    }

    public record DelegationInput(@NotNull UUID delegatorId, @NotNull UUID delegateId,
                                  @NotBlank @Size(max = 50) String scope, @NotNull Instant validFrom,
                                  @NotNull @Future Instant validTo, @Size(max = 500) String reason) {
    }

    public record DelegationView(UUID id, UUID delegatorId, String delegatorName, UUID delegateId, String delegateName,
                                 String scope, Instant validFrom, Instant validTo, String reason, Instant revokedAt,
                                 boolean active) {
    }
}
