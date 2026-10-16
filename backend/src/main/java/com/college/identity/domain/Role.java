package com.college.identity.domain;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.HashSet;
import java.util.Set;

@Getter
@Setter
@Entity
@Table(name = "roles")
public class Role extends BaseEntity {

    public static final String SUPER_ADMIN = "SUPER_ADMIN";
    public static final String PRINCIPAL = "PRINCIPAL";
    public static final String HOD = "HOD";
    public static final String FACULTY = "FACULTY";
    public static final String STUDENT = "STUDENT";
    public static final String GUARDIAN = "GUARDIAN";

    @Column(nullable = false, unique = true)
    private String code;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "department_scoped", nullable = false)
    private boolean departmentScoped;

    @Column(nullable = false)
    private boolean privileged;

    @Column(name = "system_role", nullable = false)
    private boolean systemRole = true;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "role_permissions", joinColumns = @JoinColumn(name = "role_id"))
    @Column(name = "permission_key")
    private Set<String> permissions = new HashSet<>();
}
