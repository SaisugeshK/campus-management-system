package com.college.approvals.domain;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "approval_requests")
public class ApprovalRequest extends BaseEntity {

    public enum Status { DRAFT, PENDING, APPROVED, REJECTED, RETURNED, CANCELLED, REVOKED }

    @Column(name = "request_type", nullable = false)
    private String requestType;

    @Column(nullable = false)
    private String title;

    @Column(name = "requester_id", nullable = false)
    private UUID requesterId;

    @Column(name = "department_id")
    private UUID departmentId;

    private BigDecimal amount;

    private String currency;

    /** Type-specific JSON document (dates, destination, budget lines...). */
    private String payload;

    @Column(name = "subject_type")
    private String subjectType;

    @Column(name = "subject_id")
    private UUID subjectId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.DRAFT;

    @Column(name = "template_id")
    private UUID templateId;

    @Column(name = "template_snapshot")
    private String templateSnapshot;

    @Column(name = "current_seq")
    private Integer currentSeq;

    @Column(nullable = false)
    private int round;

    @Column(nullable = false)
    private int revision = 1;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "effect_applied", nullable = false)
    private boolean effectApplied;
}
