package com.college.approvals.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface DelegationRepository extends JpaRepository<Delegation, UUID> {

    @Query("""
            select d from Delegation d where d.delegateId = :delegate and d.revokedAt is null
              and d.validFrom <= :now and d.validTo > :now
            """)
    List<Delegation> findActiveForDelegate(@Param("delegate") UUID delegate, @Param("now") Instant now);

    @Query("select d from Delegation d where d.delegatorId = :user or d.delegateId = :user order by d.validFrom desc")
    List<Delegation> findInvolving(@Param("user") UUID user);
}
