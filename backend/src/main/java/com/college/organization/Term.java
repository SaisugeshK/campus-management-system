package com.college.organization;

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
@Table(name = "terms")
public class Term extends BaseEntity {

    @Column(name = "academic_year_id")
    private UUID academicYearId;

    @Column(name = "name")
    private String name;

    @Column(name = "term_type")
    private String termType = "ODD";

    @Column(name = "start_date")
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "status")
    private String status = "PLANNED";
}
