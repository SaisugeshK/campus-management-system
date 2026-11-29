package com.college.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

@Getter
@Entity
@Table(name = "permissions")
public class Permission {

    @Id
    private String key;

    @Column(nullable = false)
    private String module;

    @Column(nullable = false)
    private String description;

    @Column(nullable = false)
    private boolean sensitive;
}
