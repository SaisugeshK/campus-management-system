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
@Table(name = "recurrence_series")
public class RecurrenceSeries extends AppendOnlyEntity {

    @Column(name = "host_user_id", nullable = false)
    private UUID hostUserId;

    @Column(name = "organizer_id", nullable = false)
    private UUID organizerId;

    @Column(name = "frequency", nullable = false)
    private String frequency;

    @Column(name = "occurrences", nullable = false)
    private int occurrences;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "status", nullable = false)
    private String status = "ACTIVE";
}
