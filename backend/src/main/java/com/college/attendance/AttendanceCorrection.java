package com.college.attendance;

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
@Table(name = "attendance_corrections")
public class AttendanceCorrection extends AppendOnlyEntity {

    @Column(name = "record_id", nullable = false)
    private UUID recordId;

    @Column(name = "from_status", nullable = false)
    private String fromStatus;

    @Column(name = "to_status", nullable = false)
    private String toStatus;

    @Column(name = "reason", nullable = false)
    private String reason;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Column(name = "status", nullable = false)
    private String status = "PENDING";

    @Column(name = "approval_request_id")
    private UUID approvalRequestId;

    @Column(name = "applied_at")
    private Instant appliedAt;
}
