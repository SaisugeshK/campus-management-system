package com.college.staff;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "job_openings")
public class JobOpening extends BaseEntity {

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "department_id", nullable = false)
    private UUID departmentId;

    @Column(name = "staff_type", nullable = false)
    private String staffType;

    @Column(name = "positions", nullable = false)
    private int positions = 1;

    @Column(name = "description")
    private String description;

    @Column(name = "status", nullable = false)
    private String status = "OPEN";

    @Column(name = "closes_on")
    private LocalDate closesOn;
}
