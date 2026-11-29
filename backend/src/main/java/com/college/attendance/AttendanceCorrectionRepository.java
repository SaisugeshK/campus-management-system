package com.college.attendance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttendanceCorrectionRepository extends JpaRepository<AttendanceCorrection, UUID> {
    Optional<AttendanceCorrection> findByApprovalRequestId(UUID approvalRequestId);

    List<AttendanceCorrection> findByRecordIdOrderByCreatedAtDesc(UUID recordId);

    List<AttendanceCorrection> findByRequestedByOrderByCreatedAtDesc(UUID requestedBy);
}
