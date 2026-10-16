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
@Table(name = "departments")
public class Department extends BaseEntity {

    @Column(name = "college_id")
    private UUID collegeId;

    @Column(name = "campus_id")
    private UUID campusId;

    @Column(name = "code")
    private String code;

    @Column(name = "name")
    private String name;

    @Column(name = "kind")
    private String kind = "ACADEMIC";

    @Column(name = "active")
    private boolean active = true;
}
