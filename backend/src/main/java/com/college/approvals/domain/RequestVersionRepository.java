package com.college.approvals.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RequestVersionRepository extends JpaRepository<RequestVersion, UUID> {

    List<RequestVersion> findByRequestIdOrderByRevisionAsc(UUID requestId);
}
