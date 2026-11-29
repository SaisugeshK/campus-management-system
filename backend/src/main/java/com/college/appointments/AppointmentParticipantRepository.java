package com.college.appointments;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AppointmentParticipantRepository extends JpaRepository<AppointmentParticipant, UUID> {
    List<AppointmentParticipant> findByAppointmentId(UUID appointmentId);

    Optional<AppointmentParticipant> findByAppointmentIdAndUserId(UUID appointmentId, UUID userId);
}
