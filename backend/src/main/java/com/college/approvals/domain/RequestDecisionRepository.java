package com.college.approvals.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RequestDecisionRepository extends JpaRepository<RequestDecision, UUID> {

    List<RequestDecision> findByRequestIdOrderByCreatedAtAsc(UUID requestId);

    boolean existsByStageIdAndActorId(UUID stageId, UUID actorId);

    boolean existsByStageIdAndOnBehalfOf(UUID stageId, UUID onBehalfOf);
}
