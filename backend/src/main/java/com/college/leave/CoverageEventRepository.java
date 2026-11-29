package com.college.leave;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CoverageEventRepository extends JpaRepository<CoverageEvent, UUID> {
    List<CoverageEvent> findByAssignmentIdOrderByCreatedAtAsc(UUID assignmentId);
}
