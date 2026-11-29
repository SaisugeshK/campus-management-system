package com.college.approvals.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface RequestStageRepository extends JpaRepository<RequestStage, UUID> {

    List<RequestStage> findByRequestIdOrderByRoundAscSeqAsc(UUID requestId);

    List<RequestStage> findByRequestIdAndRoundAndSeq(UUID requestId, int round, int seq);

    List<RequestStage> findByRequestIdAndRound(UUID requestId, int round);

    @Query("select s from RequestStage s where s.status = com.college.approvals.domain.RequestStage.PENDING and s.approverRole in :roles")
    List<RequestStage> findPendingForRoles(@Param("roles") Collection<String> roles);

    @Query("select s from RequestStage s where s.status = com.college.approvals.domain.RequestStage.PENDING and s.namedUserId = :userId")
    List<RequestStage> findPendingNamed(@Param("userId") UUID userId);

    @Query("select s from RequestStage s where s.status = com.college.approvals.domain.RequestStage.PENDING and s.dueAt < :now and s.escalatedAt is null")
    List<RequestStage> findOverdue(@Param("now") Instant now);
}
