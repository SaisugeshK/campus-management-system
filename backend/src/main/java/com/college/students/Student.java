package com.college.students;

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
@Table(name = "students")
public class Student extends BaseEntity {

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "admission_no", nullable = false)
    private String admissionNo;

    @Column(name = "roll_no", nullable = false)
    private String rollNo;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Column(name = "email", nullable = false)
    private String email;

    @Column(name = "phone")
    private String phone;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(name = "gender")
    private String gender;

    @Column(name = "address")
    private String address;

    @Column(name = "category")
    private String category;

    @Column(name = "blood_group")
    private String bloodGroup;

    @Column(name = "program_id", nullable = false)
    private UUID programId;

    @Column(name = "batch_id", nullable = false)
    private UUID batchId;

    @Column(name = "section_id")
    private UUID sectionId;

    @Column(name = "current_term_no", nullable = false)
    private int currentTermNo = 1;

    @Column(name = "admission_date", nullable = false)
    private LocalDate admissionDate;

    @Column(name = "status", nullable = false)
    private String status = "ACTIVE";

    @Column(name = "graduated_on")
    private LocalDate graduatedOn;
}
