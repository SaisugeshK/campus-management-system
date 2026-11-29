package com.college.curriculum;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LessonPlanRepository extends JpaRepository<LessonPlan, UUID> {
    List<LessonPlan> findByOfferingIdOrderByUnitNoAscPlannedDateAscCreatedAtAsc(UUID offeringId);
}
