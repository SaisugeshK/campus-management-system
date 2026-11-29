package com.college.appointments;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AvailabilityRuleRepository extends JpaRepository<AvailabilityRule, UUID> {
    List<AvailabilityRule> findByHostUserIdOrderByDayOfWeekAscStartTimeAsc(UUID hostUserId);

    List<AvailabilityRule> findByHostUserIdAndActiveTrue(UUID hostUserId);

    List<AvailabilityRule> findByActiveTrue();
}
