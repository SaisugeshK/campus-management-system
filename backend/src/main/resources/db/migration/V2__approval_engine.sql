-- Configurable multi-stage approval engine (PLAN.md 6.2).

CREATE TABLE workflow_templates (
    id             uuid PRIMARY KEY,
    request_type   varchar(50)   NOT NULL,
    name           varchar(200)  NOT NULL,
    department_id  uuid          REFERENCES departments(id),
    min_amount     numeric(14,2),
    max_amount     numeric(14,2),
    template_version int         NOT NULL DEFAULT 1,
    active         boolean       NOT NULL DEFAULT true,
    required_attachments int     NOT NULL DEFAULT 0,
    description    varchar(500),
    created_at     timestamptz   NOT NULL,
    updated_at     timestamptz   NOT NULL,
    version        bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_workflow_templates_type ON workflow_templates (request_type) WHERE active;

-- Stages with the same seq run in parallel; the request advances when all stages at a seq complete.
CREATE TABLE workflow_template_stages (
    id              uuid PRIMARY KEY,
    template_id     uuid         NOT NULL REFERENCES workflow_templates(id) ON DELETE CASCADE,
    seq             int          NOT NULL CHECK (seq > 0),
    name            varchar(100) NOT NULL,
    approver_role   varchar(50)  NOT NULL,
    approver_scope  varchar(20)  NOT NULL DEFAULT 'DEPARTMENT', -- DEPARTMENT | COLLEGE | ADVISER | NAMED_USER
    named_user_id   uuid         REFERENCES users(id),
    quorum          int          NOT NULL DEFAULT 1 CHECK (quorum > 0),
    due_hours       int          NOT NULL DEFAULT 48,
    escalate_to_role varchar(50),
    min_amount      numeric(14,2)  -- stage applies only when request amount >= min_amount
);

CREATE TABLE approval_requests (
    id               uuid PRIMARY KEY,
    request_type     varchar(50)   NOT NULL,
    title            varchar(300)  NOT NULL,
    requester_id     uuid          NOT NULL REFERENCES users(id),
    department_id    uuid          REFERENCES departments(id),
    amount           numeric(14,2),
    currency         varchar(3),
    payload          text,
    subject_type     varchar(100),
    subject_id       uuid,
    status           varchar(20)   NOT NULL DEFAULT 'DRAFT',
    -- DRAFT | PENDING | APPROVED | REJECTED | RETURNED | CANCELLED | REVOKED
    template_id      uuid          REFERENCES workflow_templates(id),
    template_snapshot text,
    current_seq      int,
    round            int           NOT NULL DEFAULT 0,
    revision         int           NOT NULL DEFAULT 1,
    submitted_at     timestamptz,
    completed_at     timestamptz,
    effect_applied   boolean       NOT NULL DEFAULT false,
    created_at       timestamptz   NOT NULL,
    updated_at       timestamptz   NOT NULL,
    version          bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_requests_requester ON approval_requests (requester_id, created_at DESC);
CREATE INDEX ix_requests_status ON approval_requests (status, request_type);
CREATE INDEX ix_requests_subject ON approval_requests (subject_type, subject_id);

CREATE TABLE request_versions (
    id           uuid PRIMARY KEY,
    request_id   uuid         NOT NULL REFERENCES approval_requests(id),
    revision     int          NOT NULL,
    title        varchar(300) NOT NULL,
    amount       numeric(14,2),
    payload      text,
    note         varchar(1000),
    created_by   uuid         NOT NULL REFERENCES users(id),
    created_at   timestamptz  NOT NULL,
    UNIQUE (request_id, revision)
);

CREATE TABLE request_stages (
    id             uuid PRIMARY KEY,
    request_id     uuid         NOT NULL REFERENCES approval_requests(id),
    round          int          NOT NULL,
    seq            int          NOT NULL,
    name           varchar(100) NOT NULL,
    approver_role  varchar(50)  NOT NULL,
    approver_scope varchar(20)  NOT NULL,
    named_user_id  uuid,
    quorum         int          NOT NULL DEFAULT 1,
    approvals      int          NOT NULL DEFAULT 0,
    status         varchar(20)  NOT NULL, -- WAITING | PENDING | APPROVED | REJECTED | RETURNED | CANCELLED | SKIPPED
    due_at         timestamptz,
    escalate_to_role varchar(50),
    escalated_at   timestamptz,
    activated_at   timestamptz,
    completed_at   timestamptz,
    version        bigint       NOT NULL DEFAULT 0
);
CREATE INDEX ix_request_stages_request ON request_stages (request_id, round, seq);
CREATE INDEX ix_request_stages_pending ON request_stages (status, approver_role) WHERE status = 'PENDING';

CREATE TABLE request_decisions (
    id            uuid PRIMARY KEY,
    request_id    uuid         NOT NULL REFERENCES approval_requests(id),
    stage_id      uuid         REFERENCES request_stages(id),
    actor_id      uuid         REFERENCES users(id),  -- null for system actions (escalation)
    on_behalf_of  uuid         REFERENCES users(id),
    action        varchar(20)  NOT NULL, -- SUBMIT | APPROVE | REJECT | RETURN | RESUBMIT | CANCEL | REVOKE | COMMENT | ESCALATE
    comment       varchar(2000),
    revision      int          NOT NULL,
    created_at    timestamptz  NOT NULL
);
CREATE INDEX ix_request_decisions_request ON request_decisions (request_id, created_at);
-- An actor may cast at most one decision per stage (prevents repeated/duplicate decisions).
CREATE UNIQUE INDEX ux_decision_once_per_stage ON request_decisions (stage_id, actor_id)
    WHERE stage_id IS NOT NULL AND action IN ('APPROVE','REJECT','RETURN');

CREATE TABLE delegations (
    id            uuid PRIMARY KEY,
    delegator_id  uuid         NOT NULL REFERENCES users(id),
    delegate_id   uuid         NOT NULL REFERENCES users(id),
    scope         varchar(50)  NOT NULL, -- APPROVALS | APPOINTMENTS | request type code
    valid_from    timestamptz  NOT NULL,
    valid_to      timestamptz  NOT NULL,
    reason        varchar(500),
    revoked_at    timestamptz,
    created_by    uuid         NOT NULL REFERENCES users(id),
    created_at    timestamptz  NOT NULL,
    CHECK (delegator_id <> delegate_id),
    CHECK (valid_to > valid_from)
);
CREATE INDEX ix_delegations_delegate ON delegations (delegate_id, valid_from, valid_to);
