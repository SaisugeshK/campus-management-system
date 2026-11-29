package com.college.students;

import com.college.shared.domain.AppendOnlyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Explicit guardian to student linkage with per-area consent flags. */
@Getter
@Setter
@Entity
@Table(name = "guardian_student_links")
public class GuardianLink extends AppendOnlyEntity {

    @Column(name = "guardian_id", nullable = false)
    private UUID guardianId;

    @Column(name = "student_id", nullable = false)
    private UUID studentId;

    @Column(name = "relation", nullable = false)
    private String relation;

    @Column(name = "is_primary", nullable = false)
    private boolean primary;

    @Column(name = "can_view_attendance", nullable = false)
    private boolean canViewAttendance = true;

    @Column(name = "can_view_results", nullable = false)
    private boolean canViewResults = true;

    @Column(name = "can_view_fees", nullable = false)
    private boolean canViewFees = true;

    @Column(name = "active", nullable = false)
    private boolean active = true;
}
