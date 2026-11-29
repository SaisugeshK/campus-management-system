package com.college.students;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GuardianLinkRepository extends JpaRepository<GuardianLink, UUID> {
    List<GuardianLink> findByStudentIdAndActiveTrue(UUID studentId);

    List<GuardianLink> findByGuardianIdAndActiveTrue(UUID guardianId);

    Optional<GuardianLink> findByGuardianIdAndStudentId(UUID guardianId, UUID studentId);
}
