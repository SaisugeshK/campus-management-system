package com.college.leave;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CoverageAssignmentRepository extends JpaRepository<CoverageAssignment, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CoverageAssignment c where c.id = :id")
    Optional<CoverageAssignment> findForUpdate(@Param("id") UUID id);

    List<CoverageAssignment> findByLeaveRequestIdOrderByCreatedAtAsc(UUID leaveRequestId);

    @Query("select c from CoverageAssignment c where c.sessionId = :sessionId and c.status in ('UNCOVERED','OFFERED','ACCEPTED','DELIVERED')")
    Optional<CoverageAssignment> findLiveForSession(@Param("sessionId") UUID sessionId);

    List<CoverageAssignment> findBySubstituteStaffIdAndStatusIn(UUID staffId, Collection<String> statuses);

    @Query("select c from CoverageAssignment c where c.status = 'OFFERED' and c.offerExpiresAt < :now")
    List<CoverageAssignment> findExpiredOffers(@Param("now") Instant now);

    List<CoverageAssignment> findByStatusIn(Collection<String> statuses);
}
