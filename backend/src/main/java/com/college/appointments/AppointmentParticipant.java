package com.college.appointments;

import com.college.shared.domain.AppendOnlyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "appointment_participants")
public class AppointmentParticipant extends AppendOnlyEntity {

    @Column(name = "appointment_id", nullable = false)
    private UUID appointmentId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "response", nullable = false)
    private String response = "PENDING";
}
