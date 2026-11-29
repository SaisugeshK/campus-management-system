package com.college.timetable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "session_swaps")
public class SessionSwap {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "requester_staff_id", nullable = false)
    private UUID requesterStaffId;

    @Column(name = "session_a_id", nullable = false)
    private UUID sessionAId;

    @Column(name = "session_b_id", nullable = false)
    private UUID sessionBId;

    @Column(name = "counterpart_staff_id", nullable = false)
    private UUID counterpartStaffId;

    @Column(name = "status", nullable = false)
    private String status = "PENDING";

    @Column(name = "note")
    private String note;

    @Column(name = "responded_at")
    private Instant respondedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Version
    private Long version;
}
