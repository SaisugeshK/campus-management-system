package com.college.students;

import com.college.shared.domain.AppendOnlyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

/** Section/term history; the roster for a date is resolved from these rows. */
@Getter
@Setter
@Entity
@Table(name = "student_enrollments")
public class StudentEnrollment extends AppendOnlyEntity {

    @Column(name = "student_id", nullable = false)
    private UUID studentId;

    @Column(name = "program_id", nullable = false)
    private UUID programId;

    @Column(name = "batch_id", nullable = false)
    private UUID batchId;

    @Column(name = "section_id")
    private UUID sectionId;

    @Column(name = "term_no", nullable = false)
    private int termNo;

    @Column(name = "from_date", nullable = false)
    private LocalDate fromDate;

    @Column(name = "to_date")
    private LocalDate toDate;

    @Column(name = "reason", nullable = false)
    private String reason;

    @Column(name = "note")
    private String note;

    @Column(name = "created_by")
    private UUID createdBy;
}
