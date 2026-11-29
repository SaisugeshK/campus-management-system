package com.college.leave;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "coverage_assignments")
public class CoverageAssignment extends BaseEntity {

    @Column(name = "leave_request_id")
    private UUID leaveRequestId;

    @Column(name = "session_id", nullable = false)
    private UUID sessionId;

    @Column(name = "original_staff_id", nullable = false)
    private UUID originalStaffId;

    @Column(name = "substitute_staff_id")
    private UUID substituteStaffId;

    @Column(name = "status", nullable = false)
    private String status = "UNCOVERED";

    @Column(name = "offered_at")
    private Instant offeredAt;

    @Column(name = "offer_expires_at")
    private Instant offerExpiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    @Column(name = "offered_by")
    private UUID offeredBy;

    @Column(name = "override_reason")
    private String overrideReason;

    @Column(name = "handover_notes")
    private String handoverNotes;
}
