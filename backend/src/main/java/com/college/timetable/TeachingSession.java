package com.college.timetable;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A concrete class meeting; assignedStaffId differs from scheduledStaffId when a substitute teaches. */
@Getter
@Setter
@Entity
@Table(name = "teaching_sessions")
public class TeachingSession extends BaseEntity {

    @Column(name = "offering_id", nullable = false)
    private UUID offeringId;

    @Column(name = "section_id", nullable = false)
    private UUID sectionId;

    @Column(name = "session_date", nullable = false)
    private LocalDate sessionDate;

    @Column(name = "slot_id", nullable = false)
    private UUID slotId;

    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    @Column(name = "end_at", nullable = false)
    private Instant endAt;

    @Column(name = "room_id")
    private UUID roomId;

    @Column(name = "scheduled_staff_id", nullable = false)
    private UUID scheduledStaffId;

    @Column(name = "assigned_staff_id", nullable = false)
    private UUID assignedStaffId;

    @Column(name = "status", nullable = false)
    private String status = "SCHEDULED";

    @Column(name = "cancel_reason")
    private String cancelReason;

    @Column(name = "attendance_status", nullable = false)
    private String attendanceStatus = "NOT_TAKEN";

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "submitted_by")
    private UUID submittedBy;

    @Column(name = "locked_at")
    private Instant lockedAt;

    @Column(name = "timetable_entry_id")
    private UUID timetableEntryId;

    @Column(name = "origin", nullable = false)
    private String origin = "TIMETABLE";

    @Column(name = "rescheduled_from")
    private UUID rescheduledFrom;
}
