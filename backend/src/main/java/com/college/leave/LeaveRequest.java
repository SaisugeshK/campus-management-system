package com.college.leave;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "leave_requests")
public class LeaveRequest extends BaseEntity {

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "staff_id")
    private UUID staffId;

    @Column(name = "student_id")
    private UUID studentId;

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(name = "leave_type_id", nullable = false)
    private UUID leaveTypeId;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(name = "start_half", nullable = false)
    private String startHalf = "FULL";

    @Column(name = "end_half", nullable = false)
    private String endHalf = "FULL";

    @Column(name = "days", nullable = false)
    private BigDecimal days;

    @Column(name = "reason", nullable = false)
    private String reason;

    @Column(name = "emergency", nullable = false)
    private boolean emergency;

    @Column(name = "handover_notes")
    private String handoverNotes;

    @Column(name = "status", nullable = false)
    private String status = "DRAFT";

    @Column(name = "coverage_status", nullable = false)
    private String coverageStatus = "NOT_REQUIRED";

    @Column(name = "approval_request_id")
    private UUID approvalRequestId;

    @Column(name = "balance_applied", nullable = false)
    private boolean balanceApplied;

    @Column(name = "cancelled_reason")
    private String cancelledReason;
}
