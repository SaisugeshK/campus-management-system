package com.college.curriculum;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "curriculum_versions")
public class CurriculumVersion extends BaseEntity {

    @Column(name = "program_id", nullable = false)
    private UUID programId;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "status", nullable = false)
    private String status = "DRAFT";

    @Column(name = "effective_from_year")
    private Integer effectiveFromYear;

    @Column(name = "min_credits")
    private BigDecimal minCredits;

    @Column(name = "notes")
    private String notes;

    @Column(name = "based_on_id")
    private UUID basedOnId;

    @Column(name = "approval_request_id")
    private UUID approvalRequestId;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    public boolean isEditable() {
        return "DRAFT".equals(status) || "RETURNED".equals(status);
    }
}
