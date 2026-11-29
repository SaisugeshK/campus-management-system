package com.college.leave;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveBalanceRepository extends JpaRepository<LeaveBalance, UUID> {

    List<LeaveBalance> findByUserIdAndAcademicYearId(UUID userId, UUID academicYearId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from LeaveBalance b where b.userId = :u and b.leaveTypeId = :t and b.academicYearId = :y")
    Optional<LeaveBalance> findForUpdate(@Param("u") UUID userId, @Param("t") UUID leaveTypeId, @Param("y") UUID yearId);
}
