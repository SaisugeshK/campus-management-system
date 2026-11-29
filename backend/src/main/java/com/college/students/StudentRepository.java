package com.college.students;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StudentRepository extends JpaRepository<Student, UUID> {

    Optional<Student> findByUserId(UUID userId);

    List<Student> findByIdIn(Collection<UUID> ids);

    List<Student> findByBatchIdAndStatus(UUID batchId, String status);

    long countBySectionIdAndStatus(UUID sectionId, String status);
}
