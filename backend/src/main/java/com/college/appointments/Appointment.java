package com.college.appointments;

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
@Table(name = "appointments")
public class Appointment extends BaseEntity {

    @Column(name = "host_user_id", nullable = false)
    private UUID hostUserId;

    @Column(name = "requester_id", nullable = false)
    private UUID requesterId;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "purpose")
    private String purpose;

    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    @Column(name = "end_at", nullable = false)
    private Instant endAt;

    @Column(name = "location")
    private String location;

    @Column(name = "mode", nullable = false)
    private String mode = "IN_PERSON";

    @Column(name = "status", nullable = false)
    private String status = "PENDING";

    @Column(name = "reservation_expires_at")
    private Instant reservationExpiresAt;

    @Column(name = "proposed_start_at")
    private Instant proposedStartAt;

    @Column(name = "proposed_end_at")
    private Instant proposedEndAt;

    @Column(name = "proposed_by")
    private UUID proposedBy;

    @Column(name = "decision_note")
    private String decisionNote;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_on_behalf_of")
    private UUID decidedOnBehalfOf;

    @Column(name = "series_id")
    private UUID seriesId;

    @Column(name = "occurrence_no")
    private Integer occurrenceNo;

    @Column(name = "previous_status")
    private String previousStatus;

    @Column(name = "cancel_reason")
    private String cancelReason;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

    public static final java.util.Set<String> LIVE = java.util.Set.of("PENDING", "ACCEPTED", "RESCHEDULE_PROPOSED");

    public boolean isLive() {
        return LIVE.contains(status);
    }
}
