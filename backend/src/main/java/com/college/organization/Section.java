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
@Table(name = "sections")
public class Section extends BaseEntity {

    @Column(name = "batch_id")
    private UUID batchId;

    @Column(name = "name")
    private String name;

    @Column(name = "capacity")
    private int capacity = 60;
}
