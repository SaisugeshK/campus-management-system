-- Phase 2: leave types, balances, leave requests, substitute coverage (PLAN.md 6.4).

CREATE TABLE leave_types (
    id               uuid PRIMARY KEY,
    code             varchar(20)  NOT NULL UNIQUE,
    name             varchar(100) NOT NULL,
    applies_to       varchar(20)  NOT NULL DEFAULT 'STAFF', -- STAFF | TEACHING | NON_TEACHING | STUDENT
    annual_quota     numeric(5,1) NOT NULL DEFAULT 0,       -- 0 = not tracked
    paid             boolean      NOT NULL DEFAULT true,
    requires_document boolean     NOT NULL DEFAULT false,
    allow_half_day   boolean      NOT NULL DEFAULT true,
    active           boolean      NOT NULL DEFAULT true,
    created_at       timestamptz  NOT NULL,
    updated_at       timestamptz  NOT NULL,
    version          bigint       NOT NULL DEFAULT 0
);

CREATE TABLE leave_balances (
    id                uuid PRIMARY KEY,
    user_id           uuid         NOT NULL REFERENCES users(id),
    leave_type_id     uuid         NOT NULL REFERENCES leave_types(id),
    academic_year_id  uuid         NOT NULL REFERENCES academic_years(id),
    entitled          numeric(5,1) NOT NULL,
    used              numeric(5,1) NOT NULL DEFAULT 0,
    created_at        timestamptz  NOT NULL,
    updated_at        timestamptz  NOT NULL,
    version           bigint       NOT NULL DEFAULT 0,
    UNIQUE (user_id, leave_type_id, academic_year_id),
    CHECK (used >= 0)
);

CREATE TABLE leave_requests (
    id                   uuid PRIMARY KEY,
    user_id              uuid          NOT NULL REFERENCES users(id),
    staff_id             uuid          REFERENCES staff(id),
    student_id           uuid          REFERENCES students(id),
    department_id        uuid          REFERENCES departments(id),
    leave_type_id        uuid          NOT NULL REFERENCES leave_types(id),
    start_date           date          NOT NULL,
    end_date             date          NOT NULL,
    start_half           varchar(12)   NOT NULL DEFAULT 'FULL', -- FULL | FIRST_HALF | SECOND_HALF
    end_half             varchar(12)   NOT NULL DEFAULT 'FULL',
    days                 numeric(5,1)  NOT NULL,
    reason               varchar(2000) NOT NULL,
    emergency            boolean       NOT NULL DEFAULT false,
    handover_notes       varchar(4000),
    status               varchar(20)   NOT NULL DEFAULT 'DRAFT', -- DRAFT | PENDING | APPROVED | REJECTED | RETURNED | CANCELLED
    coverage_status      varchar(20)   NOT NULL DEFAULT 'NOT_REQUIRED', -- NOT_REQUIRED | UNCOVERED | PARTIAL | COVERED
    approval_request_id  uuid          REFERENCES approval_requests(id),
    balance_applied      boolean       NOT NULL DEFAULT false,
    cancelled_reason     varchar(1000),
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL DEFAULT 0,
    CHECK (end_date >= start_date)
);
CREATE INDEX ix_leave_user_dates ON leave_requests (user_id, start_date, end_date);
CREATE INDEX ix_leave_staff_dates ON leave_requests (staff_id, start_date, end_date) WHERE status IN ('PENDING','APPROVED');

-- One coverage row per affected teaching session; at most one live row per session.
CREATE TABLE coverage_assignments (
    id                    uuid PRIMARY KEY,
    leave_request_id      uuid         REFERENCES leave_requests(id),
    session_id            uuid         NOT NULL REFERENCES teaching_sessions(id),
    original_staff_id     uuid         NOT NULL REFERENCES staff(id),
    substitute_staff_id   uuid         REFERENCES staff(id),
    status                varchar(20)  NOT NULL DEFAULT 'UNCOVERED',
    -- UNCOVERED | OFFERED | ACCEPTED | DELIVERED | CLASS_CANCELLED | RELEASED
    offered_at            timestamptz,
    offer_expires_at      timestamptz,
    responded_at          timestamptz,
    offered_by            uuid         REFERENCES users(id),
    override_reason       varchar(500),
    handover_notes        varchar(4000),
    created_at            timestamptz  NOT NULL,
    updated_at            timestamptz  NOT NULL,
    version               bigint       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_coverage_live_session ON coverage_assignments (session_id) WHERE status IN ('UNCOVERED','OFFERED','ACCEPTED','DELIVERED');
CREATE INDEX ix_coverage_leave ON coverage_assignments (leave_request_id);
CREATE INDEX ix_coverage_substitute ON coverage_assignments (substitute_staff_id, status);

CREATE TABLE coverage_events (
    id             uuid PRIMARY KEY,
    assignment_id  uuid         NOT NULL REFERENCES coverage_assignments(id),
    action         varchar(30)  NOT NULL, -- CREATED | OFFERED | ACCEPTED | DECLINED | EXPIRED | RELEASED | CANCELLED_CLASS | DELIVERED | REOPENED
    actor_id       uuid         REFERENCES users(id),
    staff_id       uuid         REFERENCES staff(id),
    note           varchar(1000),
    created_at     timestamptz  NOT NULL
);
CREATE INDEX ix_coverage_events_assignment ON coverage_events (assignment_id, created_at);

INSERT INTO leave_types (id, code, name, applies_to, annual_quota, paid, requires_document, allow_half_day, created_at, updated_at) VALUES
(gen_random_uuid(), 'CL', 'Casual leave', 'STAFF', 12, true, false, true, now(), now()),
(gen_random_uuid(), 'SL', 'Sick leave', 'STAFF', 10, true, false, true, now(), now()),
(gen_random_uuid(), 'EL', 'Earned leave', 'STAFF', 15, true, false, false, now(), now()),
(gen_random_uuid(), 'OD', 'On duty (official)', 'STAFF', 0, true, false, true, now(), now()),
(gen_random_uuid(), 'LOP', 'Leave without pay', 'STAFF', 0, false, false, true, now(), now()),
(gen_random_uuid(), 'ML', 'Maternity / paternity leave', 'STAFF', 0, true, true, false, now(), now()),
(gen_random_uuid(), 'SLV', 'Student leave', 'STUDENT', 0, true, false, true, now(), now()),
(gen_random_uuid(), 'SMED', 'Student medical leave', 'STUDENT', 0, true, true, false, now(), now());
