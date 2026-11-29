package com.college.appointments;

import com.college.shared.domain.AppendOnlyEntity;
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
@Table(name = "calendar_blocks")
public class CalendarBlock extends AppendOnlyEntity {

    @Column(name = "host_user_id", nullable = false)
    private UUID hostUserId;

    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    @Column(name = "end_at", nullable = false)
    private Instant endAt;

    @Column(name = "reason")
    private String reason;

    @Column(name = "created_by")
    private UUID createdBy;
}
