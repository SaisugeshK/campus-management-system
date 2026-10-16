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
@Table(name = "batches")
public class Batch extends BaseEntity {

    @Column(name = "program_id")
    private UUID programId;

    @Column(name = "name")
    private String name;

    @Column(name = "start_year")
    private int startYear;

    @Column(name = "end_year")
    private int endYear;

    @Column(name = "current_term_no")
    private int currentTermNo = 1;

    @Column(name = "status")
    private String status = "ACTIVE";
}
