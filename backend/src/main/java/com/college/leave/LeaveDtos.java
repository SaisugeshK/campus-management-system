package com.college.leave;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class LeaveDtos {

    private LeaveDtos() {
    }

    public record LeaveTypeView(UUID id, String code, String name, String appliesTo, BigDecimal annualQuota, boolean paid,
                                boolean requiresDocument, boolean allowHalfDay, boolean active, Long version) {
    }

    public record LeaveTypeRequest(@NotBlank @Size(max = 20) String code, @NotBlank @Size(max = 100) String name,
                                   @NotBlank @Pattern(regexp = "STAFF|TEACHING|NON_TEACHING|STUDENT") String appliesTo,
                                   @NotNull @DecimalMin("0") BigDecimal annualQuota, Boolean paid, Boolean requiresDocument,
                                   Boolean allowHalfDay, Boolean active) {
    }

    public record BalanceView(UUID leaveTypeId, String code, String name, BigDecimal entitled, BigDecimal used,
                              BigDecimal pending, BigDecimal available) {
    }

    public record LeaveRequestInput(@NotNull UUID leaveTypeId, @NotNull LocalDate startDate, @NotNull LocalDate endDate,
                                    @Pattern(regexp = "FULL|FIRST_HALF|SECOND_HALF") String startHalf,
                                    @Pattern(regexp = "FULL|FIRST_HALF|SECOND_HALF") String endHalf,
                                    @NotBlank @Size(max = 2000) String reason, Boolean emergency,
                                    @Size(max = 4000) String handoverNotes, Long version) {
    }

    public record LeaveSummary(UUID id, UUID userId, String requesterName, UUID staffId, UUID studentId, UUID departmentId,
                               String departmentName, String leaveType, LocalDate startDate, LocalDate endDate,
                               String startHalf, String endHalf, BigDecimal days, String reason, boolean emergency,
                               String status, String coverageStatus, UUID approvalRequestId, Instant createdAt, Long version) {
    }

    public record CoverageView(UUID id, UUID sessionId, LocalDate sessionDate, String slotName, String classLabel,
                               String sectionName, UUID originalStaffId, String originalStaffName, UUID substituteStaffId,
                               String substituteName, String status, Instant offerExpiresAt, String overrideReason,
                               String handoverNotes, String sessionStatus, String attendanceStatus, UUID leaveRequestId) {
    }

    public record CoverageEventView(String action, String actorName, String staffName, String note, Instant createdAt) {
    }

    public record LeaveDetail(LeaveSummary leave, String handoverNotes, String cancelledReason, List<CoverageView> coverage,
                              List<String> allowedActions, boolean canPlanCoverage) {
    }

    public record Candidate(UUID staffId, String name, String departmentName, boolean sameDepartment, boolean subjectMatch,
                            boolean eligible, long sessionsThatDay, String note) {
    }

    public record OfferRequest(@NotNull UUID substituteStaffId, @Size(max = 500) String overrideReason,
                               @Size(max = 4000) String handoverNotes) {
    }

    public record ReasonInput(@NotBlank @Size(max = 1000) String reason) {
    }

    public record HandoverInput(@Size(max = 4000) String handoverNotes) {
    }
}
