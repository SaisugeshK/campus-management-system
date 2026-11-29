package com.college.staff;

import com.college.shared.domain.AppendOnlyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "staff_qualifications")
public class StaffQualification extends AppendOnlyEntity {

    @Column(name = "staff_id", nullable = false)
    private UUID staffId;

    @Column(name = "degree", nullable = false)
    private String degree;

    @Column(name = "institution", nullable = false)
    private String institution;

    @Column(name = "year_completed")
    private Integer yearCompleted;

    @Column(name = "specialization")
    private String specialization;
}
