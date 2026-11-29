package com.college.leave;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveRequestRepository extends JpaRepository<LeaveRequest, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from LeaveRequest l where l.id = :id")
    Optional<LeaveRequest> findForUpdate(@Param("id") UUID id);

    Optional<LeaveRequest> findByApprovalRequestId(UUID approvalRequestId);

    List<LeaveRequest> findByUserIdOrderByStartDateDesc(UUID userId);

    @Query("""
            select l from LeaveRequest l where l.userId = :userId and l.status in ('PENDING','APPROVED','RETURNED')
              and l.startDate <= :to and l.endDate >= :from and l.id <> :exclude
            """)
    List<LeaveRequest> findOverlapping(@Param("userId") UUID userId, @Param("from") LocalDate from, @Param("to") LocalDate to,
                                       @Param("exclude") UUID exclude);

    @Query("""
            select l from LeaveRequest l where l.staffId = :staffId and l.status in ('PENDING','APPROVED')
              and l.startDate <= :date and l.endDate >= :date
            """)
    List<LeaveRequest> findActiveForStaffOn(@Param("staffId") UUID staffId, @Param("date") LocalDate date);

    @Query("""
            select l from LeaveRequest l where l.studentId in :studentIds and l.status = 'APPROVED'
              and l.startDate <= :date and l.endDate >= :date
            """)
    List<LeaveRequest> findApprovedForStudentsOn(@Param("studentIds") Collection<UUID> studentIds, @Param("date") LocalDate date);

    @Query("""
            select l from LeaveRequest l where (:deptFilter = false or l.departmentId in :depts)
              and (:status is null or l.status = :status) and l.startDate <= :to and l.endDate >= :from
            order by l.startDate desc
            """)
    List<LeaveRequest> search(@Param("deptFilter") boolean deptFilter, @Param("depts") Collection<UUID> depts,
                              @Param("status") String status, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
