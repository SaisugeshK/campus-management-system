package com.college.attendance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "staff_attendance")
public class StaffAttendance {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "staff_id", nullable = false)
    private UUID staffId;

    @Column(name = "day", nullable = false)
    private LocalDate day;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "check_in")
    private LocalTime checkIn;

    @Column(name = "check_out")
    private LocalTime checkOut;

    @Column(name = "source", nullable = false)
    private String source = "MANUAL";

    @Column(name = "remarks")
    private String remarks;

    @Column(name = "recorded_by")
    private UUID recordedBy;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Version
    private Long version;
}
