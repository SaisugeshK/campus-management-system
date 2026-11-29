package com.college.appointments;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ActionItemRepository extends JpaRepository<ActionItem, UUID> {
    List<ActionItem> findByAppointmentIdOrderByCreatedAtAsc(UUID appointmentId);

    List<ActionItem> findByAssigneeIdAndStatusOrderByDueDateAsc(UUID assigneeId, String status);
}
