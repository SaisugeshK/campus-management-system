package com.college.academics;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SubjectRepository extends JpaRepository<Subject, UUID> {
    List<Subject> findAllByOrderByCode();

    List<Subject> findByDepartmentIdOrderByCode(UUID departmentId);

    Optional<Subject> findByCode(String code);

    List<Subject> findByIdIn(Collection<UUID> ids);
}
