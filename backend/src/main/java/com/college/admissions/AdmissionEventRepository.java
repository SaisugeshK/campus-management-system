package com.college.admissions;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AdmissionEventRepository extends JpaRepository<AdmissionEvent, UUID> {
    List<AdmissionEvent> findByApplicationIdOrderByCreatedAtAsc(UUID applicationId);
}
