package com.college.organization;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "programs")
public class Program extends BaseEntity {

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(name = "code")
    private String code;

    @Column(name = "name")
    private String name;

    @Column(name = "level")
    private String level = "UG";

    @Column(name = "duration_terms")
    private int durationTerms;

    @Column(name = "total_credits")
    private int totalCredits = 160;

    @Column(name = "active")
    private boolean active = true;
}
