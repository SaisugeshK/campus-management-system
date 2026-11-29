package com.college.staff;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "job_candidates")
public class JobCandidate extends BaseEntity {

    @Column(name = "opening_id", nullable = false)
    private UUID openingId;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Column(name = "email", nullable = false)
    private String email;

    @Column(name = "phone")
    private String phone;

    @Column(name = "stage", nullable = false)
    private String stage = "APPLIED";

    @Column(name = "notes")
    private String notes;

    @Column(name = "interview_at")
    private Instant interviewAt;

    @Column(name = "staff_id")
    private UUID staffId;
}
