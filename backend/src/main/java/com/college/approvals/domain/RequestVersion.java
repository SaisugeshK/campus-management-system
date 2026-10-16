package com.college.approvals.domain;

import com.college.shared.domain.AppendOnlyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "request_versions")
public class RequestVersion extends AppendOnlyEntity {

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @Column(nullable = false)
    private int revision;

    @Column(nullable = false)
    private String title;

    private BigDecimal amount;

    private String payload;

    private String note;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;
}
