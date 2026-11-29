package com.college.staff;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface JobCandidateRepository extends JpaRepository<JobCandidate, UUID> {
    List<JobCandidate> findByOpeningIdOrderByCreatedAtAsc(UUID openingId);
}
