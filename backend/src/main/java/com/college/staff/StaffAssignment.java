package com.college.staff;

import com.college.shared.domain.AppendOnlyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

/** Effective-dated department assignment history. */
@Getter
@Setter
@Entity
@Table(name = "staff_assignments")
public class StaffAssignment extends AppendOnlyEntity {

    @Column(name = "staff_id", nullable = false)
    private UUID staffId;

    @Column(name = "department_id", nullable = false)
    private UUID departmentId;

    @Column(name = "designation", nullable = false)
    private String designation;

    @Column(name = "from_date", nullable = false)
    private LocalDate fromDate;

    @Column(name = "to_date")
    private LocalDate toDate;

    @Column(name = "note")
    private String note;

    @Column(name = "created_by")
    private UUID createdBy;
}
