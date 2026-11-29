package com.college.materials;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LearningMaterialRepository extends JpaRepository<LearningMaterial, UUID> {
    List<LearningMaterial> findByOfferingIdOrderByUnitNoAscCreatedAtDesc(UUID offeringId);
}
