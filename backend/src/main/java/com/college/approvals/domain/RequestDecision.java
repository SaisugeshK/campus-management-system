package com.college.approvals.domain;

import com.college.shared.domain.AppendOnlyEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "request_decisions")
public class RequestDecision extends AppendOnlyEntity {

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @Column(name = "stage_id")
    private UUID stageId;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "on_behalf_of")
    private UUID onBehalfOf;

    @Column(nullable = false)
    private String action;

    private String comment;

    @Column(nullable = false)
    private int revision;
}
