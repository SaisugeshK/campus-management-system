package com.college.attendance;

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
@Table(name = "attendance_records")
public class AttendanceRecord {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "session_id", nullable = false)
    private UUID sessionId;

    @Column(name = "student_id", nullable = false)
    private UUID studentId;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "original_status")
    private String originalStatus;

    @Column(name = "remarks")
    private String remarks;

    @Column(name = "marked_by", nullable = false)
    private UUID markedBy;

    @Column(name = "marked_at", nullable = false)
    private Instant markedAt;

    @Column(name = "corrected_at")
    private Instant correctedAt;

    @Version
    private Long version;
}
