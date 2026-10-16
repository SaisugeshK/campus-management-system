package com.college.approvals.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "request_stages")
public class RequestStage {

    public static final String WAITING = "WAITING";
    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String RETURNED = "RETURNED";
    public static final String CANCELLED = "CANCELLED";
    public static final String SKIPPED = "SKIPPED";

    @Id
    private UUID id = UUID.randomUUID();

    @Version
    private Long version;

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @Column(nullable = false)
    private int round;

    @Column(nullable = false)
    private int seq;

    @Column(nullable = false)
    private String name;

    @Column(name = "approver_role", nullable = false)
    private String approverRole;

    @Column(name = "approver_scope", nullable = false)
    private String approverScope;

    @Column(name = "named_user_id")
    private UUID namedUserId;

    @Column(nullable = false)
    private int quorum = 1;

    @Column(nullable = false)
    private int approvals;

    @Column(nullable = false)
    private String status = WAITING;

    @Column(name = "due_at")
    private Instant dueAt;

    @Column(name = "escalate_to_role")
    private String escalateToRole;

    @Column(name = "escalated_at")
    private Instant escalatedAt;

    @Column(name = "activated_at")
    private Instant activatedAt;

    @Column(name = "completed_at")
    private Instant completedAt;
}
