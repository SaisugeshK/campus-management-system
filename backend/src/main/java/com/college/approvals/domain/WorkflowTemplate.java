package com.college.approvals.domain;

import com.college.shared.domain.BaseEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "workflow_templates")
public class WorkflowTemplate extends BaseEntity {

    @Column(name = "request_type", nullable = false)
    private String requestType;

    @Column(nullable = false)
    private String name;

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(name = "min_amount")
    private BigDecimal minAmount;

    @Column(name = "max_amount")
    private BigDecimal maxAmount;

    @Column(name = "template_version", nullable = false)
    private int templateVersion = 1;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "required_attachments", nullable = false)
    private int requiredAttachments;

    private String description;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "template_id", nullable = false)
    @OrderBy("seq ASC")
    private List<WorkflowTemplateStage> stages = new ArrayList<>();
}
