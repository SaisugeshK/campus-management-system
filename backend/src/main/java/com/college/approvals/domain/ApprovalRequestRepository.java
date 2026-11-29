package com.college.approvals.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ApprovalRequest r where r.id = :id")
    Optional<ApprovalRequest> findForUpdate(@Param("id") UUID id);

    @Query("""
            select r from ApprovalRequest r where r.requesterId = :requester
              and (:type is null or r.requestType = :type)
              and (:status is null or r.status = :status)
            """)
    Page<ApprovalRequest> findMine(@Param("requester") UUID requester, @Param("type") String type,
                                   @Param("status") ApprovalRequest.Status status, Pageable pageable);

    List<ApprovalRequest> findBySubjectTypeAndSubjectIdOrderByCreatedAtDesc(String subjectType, UUID subjectId);

    List<ApprovalRequest> findByIdIn(Collection<UUID> ids);
}
