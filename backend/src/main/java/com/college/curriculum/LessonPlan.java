package com.college.curriculum;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "lesson_plans")
public class LessonPlan extends BaseEntity {

    @Column(name = "offering_id", nullable = false)
    private UUID offeringId;

    @Column(name = "unit_no", nullable = false)
    private int unitNo = 1;

    @Column(name = "topic", nullable = false)
    private String topic;

    @Column(name = "planned_date")
    private LocalDate plannedDate;

    @Column(name = "hours", nullable = false)
    private BigDecimal hours = BigDecimal.ONE;

    @Column(name = "outcome_codes")
    private String outcomeCodes;

    @Column(name = "status", nullable = false)
    private String status = "PLANNED";

    @Column(name = "completed_on")
    private LocalDate completedOn;

    @Column(name = "notes")
    private String notes;

    @Column(name = "created_by")
    private UUID createdBy;
}
