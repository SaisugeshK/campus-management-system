package com.college.leave;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

@Getter
@Setter
@Entity
@Table(name = "leave_types")
public class LeaveType extends BaseEntity {

    @Column(name = "code", nullable = false)
    private String code;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "applies_to", nullable = false)
    private String appliesTo = "STAFF";

    @Column(name = "annual_quota", nullable = false)
    private BigDecimal annualQuota;

    @Column(name = "paid", nullable = false)
    private boolean paid = true;

    @Column(name = "requires_document", nullable = false)
    private boolean requiresDocument;

    @Column(name = "allow_half_day", nullable = false)
    private boolean allowHalfDay = true;

    @Column(name = "active", nullable = false)
    private boolean active = true;
}
