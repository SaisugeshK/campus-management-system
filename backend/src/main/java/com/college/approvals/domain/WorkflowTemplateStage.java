package com.college.approvals.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "workflow_template_stages")
public class WorkflowTemplateStage {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(nullable = false)
    private int seq;

    @Column(nullable = false)
    private String name;

    @Column(name = "approver_role", nullable = false)
    private String approverRole;

    @Column(name = "approver_scope", nullable = false)
    private String approverScope = "DEPARTMENT";

    @Column(name = "named_user_id")
    private UUID namedUserId;

    @Column(nullable = false)
    private int quorum = 1;

    @Column(name = "due_hours", nullable = false)
    private int dueHours = 48;

    @Column(name = "escalate_to_role")
    private String escalateToRole;

    @Column(name = "min_amount")
    private BigDecimal minAmount;
}
