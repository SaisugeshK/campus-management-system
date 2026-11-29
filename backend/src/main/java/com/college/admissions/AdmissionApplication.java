package com.college.admissions;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "admission_applications")
public class AdmissionApplication extends BaseEntity {

    @Column(name = "application_no", nullable = false)
    private String applicationNo;

    @Column(name = "applicant_name", nullable = false)
    private String applicantName;

    @Column(name = "email", nullable = false)
    private String email;

    @Column(name = "phone", nullable = false)
    private String phone;

    @Column(name = "date_of_birth", nullable = false)
    private LocalDate dateOfBirth;

    @Column(name = "gender")
    private String gender;

    @Column(name = "address")
    private String address;

    @Column(name = "category")
    private String category;

    @Column(name = "program_id", nullable = false)
    private UUID programId;

    @Column(name = "academic_year_id", nullable = false)
    private UUID academicYearId;

    @Column(name = "previous_institution")
    private String previousInstitution;

    @Column(name = "previous_score")
    private BigDecimal previousScore;

    @Column(name = "guardian_name", nullable = false)
    private String guardianName;

    @Column(name = "guardian_relation", nullable = false)
    private String guardianRelation;

    @Column(name = "guardian_phone", nullable = false)
    private String guardianPhone;

    @Column(name = "guardian_email")
    private String guardianEmail;

    @Column(name = "status", nullable = false)
    private String status = "DRAFT";

    @Column(name = "source", nullable = false)
    private String source = "OFFICE";

    @Column(name = "documents_verified", nullable = false)
    private boolean documentsVerified;

    @Column(name = "review_notes")
    private String reviewNotes;

    @Column(name = "decision_notes")
    private String decisionNotes;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "offer_expires_at")
    private Instant offerExpiresAt;

    @Column(name = "offer_token_hash")
    private String offerTokenHash;

    @Column(name = "target_batch_id")
    private UUID targetBatchId;

    @Column(name = "target_section_id")
    private UUID targetSectionId;

    @Column(name = "student_id")
    private UUID studentId;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "created_by")
    private UUID createdBy;
}
