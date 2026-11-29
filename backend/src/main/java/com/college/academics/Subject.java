package com.college.academics;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "subjects")
public class Subject extends BaseEntity {

    @Column(name = "department_id", nullable = false)
    private UUID departmentId;

    @Column(name = "code", nullable = false)
    private String code;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "credits", nullable = false)
    private BigDecimal credits;

    @Column(name = "subject_type", nullable = false)
    private String subjectType = "THEORY";

    @Column(name = "weekly_hours", nullable = false)
    private int weeklyHours = 3;

    @Column(name = "active", nullable = false)
    private boolean active = true;
}
