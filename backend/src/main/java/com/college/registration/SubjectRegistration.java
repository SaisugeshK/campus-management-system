package com.college.registration;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "subject_registrations")
public class SubjectRegistration extends BaseEntity {

    @Column(name = "student_id", nullable = false)
    private UUID studentId;

    @Column(name = "term_id", nullable = false)
    private UUID termId;

    @Column(name = "subject_id", nullable = false)
    private UUID subjectId;

    @Column(name = "offering_id")
    private UUID offeringId;

    @Column(name = "category", nullable = false)
    private String category;

    @Column(name = "credits", nullable = false)
    private BigDecimal credits;

    @Column(name = "status", nullable = false)
    private String status = "SELECTED";

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_note")
    private String decisionNote;
}
