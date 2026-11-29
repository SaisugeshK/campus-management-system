package com.college.materials;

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
@Table(name = "assignments")
public class Assignment extends BaseEntity {

    @Column(name = "offering_id", nullable = false)
    private UUID offeringId;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "instructions")
    private String instructions;

    @Column(name = "due_at", nullable = false)
    private Instant dueAt;

    @Column(name = "late_until")
    private Instant lateUntil;

    @Column(name = "max_marks", nullable = false)
    private BigDecimal maxMarks;

    @Column(name = "status", nullable = false)
    private String status = "DRAFT";

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    /** Last moment a submission is accepted (late window included), or null when closed. */
    public Instant acceptsUntil() {
        if (!"PUBLISHED".equals(status)) return null;
        return lateUntil != null ? lateUntil : dueAt;
    }
}
