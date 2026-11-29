-- Phase 0/1 foundation: organization, identity, audit, notifications, outbox, files, settings.
-- Conventions: UUID primary keys, UTC timestamptz audit columns, explicit status columns,
-- optimistic locking via "version" where concurrent edits matter.

-- ---------------------------------------------------------------- organization
CREATE TABLE colleges (
    id          uuid PRIMARY KEY,
    code        varchar(32)  NOT NULL UNIQUE,
    name        varchar(200) NOT NULL,
    timezone    varchar(64)  NOT NULL DEFAULT 'Asia/Kolkata',
    currency    varchar(3)     NOT NULL DEFAULT 'INR',
    address     varchar(500),
    email       varchar(254),
    phone       varchar(32),
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    version     bigint       NOT NULL DEFAULT 0
);

CREATE TABLE campuses (
    id          uuid PRIMARY KEY,
    college_id  uuid         NOT NULL REFERENCES colleges(id),
    code        varchar(32)  NOT NULL,
    name        varchar(200) NOT NULL,
    address     varchar(500),
    active      boolean      NOT NULL DEFAULT true,
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    version     bigint       NOT NULL DEFAULT 0,
    UNIQUE (college_id, code)
);

CREATE TABLE departments (
    id          uuid PRIMARY KEY,
    college_id  uuid         NOT NULL REFERENCES colleges(id),
    campus_id   uuid         REFERENCES campuses(id),
    code        varchar(32)  NOT NULL,
    name        varchar(200) NOT NULL,
    kind        varchar(20)  NOT NULL DEFAULT 'ACADEMIC',   -- ACADEMIC | ADMINISTRATIVE
    active      boolean      NOT NULL DEFAULT true,
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    version     bigint       NOT NULL DEFAULT 0,
    UNIQUE (college_id, code)
);

CREATE TABLE academic_years (
    id          uuid PRIMARY KEY,
    name        varchar(32)  NOT NULL UNIQUE,
    start_date  date         NOT NULL,
    end_date    date         NOT NULL,
    is_current  boolean      NOT NULL DEFAULT false,
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    version     bigint       NOT NULL DEFAULT 0,
    CHECK (end_date > start_date)
);
CREATE UNIQUE INDEX ux_academic_years_current ON academic_years (is_current) WHERE is_current;

CREATE TABLE terms (
    id               uuid PRIMARY KEY,
    academic_year_id uuid        NOT NULL REFERENCES academic_years(id),
    name             varchar(64) NOT NULL,
    term_type        varchar(16) NOT NULL DEFAULT 'ODD',       -- ODD | EVEN | SUMMER
    start_date       date        NOT NULL,
    end_date         date        NOT NULL,
    status           varchar(16) NOT NULL DEFAULT 'PLANNED',   -- PLANNED | ACTIVE | CLOSED
    created_at       timestamptz NOT NULL,
    updated_at       timestamptz NOT NULL,
    version          bigint      NOT NULL DEFAULT 0,
    UNIQUE (academic_year_id, name),
    CHECK (end_date > start_date)
);

CREATE TABLE programs (
    id             uuid PRIMARY KEY,
    department_id  uuid         NOT NULL REFERENCES departments(id),
    code           varchar(32)  NOT NULL UNIQUE,
    name           varchar(200) NOT NULL,
    level          varchar(16)  NOT NULL DEFAULT 'UG',  -- UG | PG | DIPLOMA | PHD
    duration_terms int          NOT NULL CHECK (duration_terms BETWEEN 1 AND 16),
    total_credits  int          NOT NULL DEFAULT 160,
    active         boolean      NOT NULL DEFAULT true,
    created_at     timestamptz  NOT NULL,
    updated_at     timestamptz  NOT NULL,
    version        bigint       NOT NULL DEFAULT 0
);

CREATE TABLE batches (
    id              uuid PRIMARY KEY,
    program_id      uuid        NOT NULL REFERENCES programs(id),
    name            varchar(64) NOT NULL,
    start_year      int         NOT NULL,
    end_year        int         NOT NULL,
    current_term_no int         NOT NULL DEFAULT 1,
    status          varchar(16) NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | GRADUATED | ARCHIVED
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    version         bigint      NOT NULL DEFAULT 0,
    UNIQUE (program_id, name),
    CHECK (end_year >= start_year)
);

CREATE TABLE sections (
    id          uuid PRIMARY KEY,
    batch_id    uuid        NOT NULL REFERENCES batches(id),
    name        varchar(16) NOT NULL,
    capacity    int         NOT NULL DEFAULT 60 CHECK (capacity > 0),
    created_at  timestamptz NOT NULL,
    updated_at  timestamptz NOT NULL,
    version     bigint      NOT NULL DEFAULT 0,
    UNIQUE (batch_id, name)
);

CREATE TABLE rooms (
    id          uuid PRIMARY KEY,
    campus_id   uuid         NOT NULL REFERENCES campuses(id),
    code        varchar(32)  NOT NULL,
    name        varchar(200) NOT NULL,
    room_type   varchar(20)  NOT NULL DEFAULT 'CLASSROOM', -- CLASSROOM | LAB | AUDITORIUM | SEMINAR_HALL | OFFICE | OTHER
    capacity    int          NOT NULL DEFAULT 60 CHECK (capacity > 0),
    bookable    boolean      NOT NULL DEFAULT false,
    active      boolean      NOT NULL DEFAULT true,
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    version     bigint       NOT NULL DEFAULT 0,
    UNIQUE (campus_id, code)
);

CREATE TABLE calendar_days (
    id          uuid PRIMARY KEY,
    day         date         NOT NULL,
    day_type    varchar(20)  NOT NULL,  -- HOLIDAY | EXAM | EVENT | WORKING_SATURDAY
    title       varchar(200) NOT NULL,
    campus_id   uuid         REFERENCES campuses(id),
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    version     bigint       NOT NULL DEFAULT 0
);
CREATE INDEX ix_calendar_days_day ON calendar_days (day);

CREATE TABLE policy_settings (
    key          varchar(100) PRIMARY KEY,
    value        varchar(1000) NOT NULL,
    value_type   varchar(16)  NOT NULL DEFAULT 'STRING', -- STRING | INT | DECIMAL | BOOLEAN
    description  varchar(500),
    updated_at   timestamptz  NOT NULL,
    updated_by   uuid
);

-- ---------------------------------------------------------------- identity
CREATE TABLE users (
    id                  uuid PRIMARY KEY,
    email               varchar(254) NOT NULL,
    display_name        varchar(200) NOT NULL,
    phone               varchar(32),
    password_hash       varchar(200),
    status              varchar(20)  NOT NULL DEFAULT 'INVITED', -- INVITED | ACTIVE | SUSPENDED | DEACTIVATED
    email_verified      boolean      NOT NULL DEFAULT false,
    timezone            varchar(64),
    mfa_required        boolean      NOT NULL DEFAULT false,
    last_login_at       timestamptz,
    password_changed_at timestamptz,
    suspended_reason    varchar(500),
    created_at          timestamptz  NOT NULL,
    updated_at          timestamptz  NOT NULL,
    version             bigint       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_users_email ON users (lower(email));

CREATE TABLE permissions (
    key          varchar(100) PRIMARY KEY,
    module       varchar(50)  NOT NULL,
    description  varchar(300) NOT NULL,
    sensitive    boolean      NOT NULL DEFAULT false
);

CREATE TABLE roles (
    id            uuid PRIMARY KEY,
    code          varchar(50)  NOT NULL UNIQUE,
    name          varchar(100) NOT NULL,
    description   varchar(500),
    department_scoped boolean  NOT NULL DEFAULT false,
    privileged    boolean      NOT NULL DEFAULT false,
    system_role   boolean      NOT NULL DEFAULT true,
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    version       bigint       NOT NULL DEFAULT 0
);

CREATE TABLE role_permissions (
    role_id        uuid         NOT NULL REFERENCES roles(id) ON DELETE CASCADE,
    permission_key varchar(100) NOT NULL REFERENCES permissions(key) ON DELETE CASCADE,
    PRIMARY KEY (role_id, permission_key)
);

-- Effective-dated role assignment, optionally scoped to a department.
CREATE TABLE user_roles (
    id            uuid PRIMARY KEY,
    user_id       uuid        NOT NULL REFERENCES users(id),
    role_id       uuid        NOT NULL REFERENCES roles(id),
    department_id uuid        REFERENCES departments(id),
    valid_from    date        NOT NULL,
    valid_to      date,
    assigned_by   uuid        REFERENCES users(id),
    revoked_at    timestamptz,
    revoked_by    uuid        REFERENCES users(id),
    created_at    timestamptz NOT NULL,
    updated_at    timestamptz NOT NULL,
    version       bigint      NOT NULL DEFAULT 0,
    CHECK (valid_to IS NULL OR valid_to >= valid_from)
);
CREATE INDEX ix_user_roles_user ON user_roles (user_id) WHERE revoked_at IS NULL;
CREATE INDEX ix_user_roles_role ON user_roles (role_id) WHERE revoked_at IS NULL;

-- Single-use tokens: email verification, password reset, invitation acceptance, OTP.
CREATE TABLE auth_tokens (
    id          uuid PRIMARY KEY,
    user_id     uuid         NOT NULL REFERENCES users(id),
    purpose     varchar(20)  NOT NULL,  -- VERIFY_EMAIL | PASSWORD_RESET | INVITATION | EMAIL_OTP
    token_hash  varchar(128) NOT NULL UNIQUE,
    expires_at  timestamptz  NOT NULL,
    used_at     timestamptz,
    created_at  timestamptz  NOT NULL
);
CREATE INDEX ix_auth_tokens_user ON auth_tokens (user_id, purpose);

CREATE TABLE login_events (
    id          uuid PRIMARY KEY,
    user_id     uuid REFERENCES users(id),
    email       varchar(254) NOT NULL,
    success     boolean      NOT NULL,
    reason      varchar(50),
    ip_address  varchar(64),
    user_agent  varchar(300),
    created_at  timestamptz  NOT NULL
);
CREATE INDEX ix_login_events_email_time ON login_events (lower(email), created_at);

-- ---------------------------------------------------------------- audit
CREATE TABLE audit_events (
    id             uuid PRIMARY KEY,
    occurred_at    timestamptz  NOT NULL,
    actor_id       uuid,
    on_behalf_of   uuid,
    action         varchar(100) NOT NULL,
    entity_type    varchar(100) NOT NULL,
    entity_id      varchar(64),
    summary        varchar(500),
    details        text,
    ip_address     varchar(64),
    correlation_id varchar(64)
);
CREATE INDEX ix_audit_entity ON audit_events (entity_type, entity_id);
CREATE INDEX ix_audit_actor ON audit_events (actor_id, occurred_at DESC);
CREATE INDEX ix_audit_time ON audit_events (occurred_at DESC);

-- ---------------------------------------------------------------- notifications and outbox
CREATE TABLE notifications (
    id          uuid PRIMARY KEY,
    user_id     uuid         NOT NULL REFERENCES users(id),
    category    varchar(50)  NOT NULL,
    title       varchar(200) NOT NULL,
    body        varchar(2000),
    link        varchar(500),
    dedupe_key  varchar(200),
    read_at     timestamptz,
    created_at  timestamptz  NOT NULL
);
CREATE INDEX ix_notifications_user ON notifications (user_id, created_at DESC);
CREATE UNIQUE INDEX ux_notifications_dedupe ON notifications (user_id, dedupe_key) WHERE dedupe_key IS NOT NULL;

CREATE TABLE outbox_events (
    id               uuid PRIMARY KEY,
    event_type       varchar(50)  NOT NULL,   -- EMAIL | SMS | WEBHOOK | INTEGRATION
    channel_key      varchar(200),
    payload          text         NOT NULL,
    status           varchar(16)  NOT NULL DEFAULT 'PENDING', -- PENDING | PROCESSING | SENT | FAILED | DEAD
    attempts         int          NOT NULL DEFAULT 0,
    next_attempt_at  timestamptz  NOT NULL,
    locked_until     timestamptz,
    last_error       varchar(1000),
    created_at       timestamptz  NOT NULL,
    completed_at     timestamptz
);
CREATE INDEX ix_outbox_pending ON outbox_events (status, next_attempt_at);

CREATE TABLE delivery_attempts (
    id           uuid PRIMARY KEY,
    outbox_id    uuid        NOT NULL REFERENCES outbox_events(id),
    attempt_no   int         NOT NULL,
    success      boolean     NOT NULL,
    provider     varchar(50) NOT NULL,
    detail       varchar(1000),
    created_at   timestamptz NOT NULL
);

-- Demo/local mail capture (stands in for an SMTP provider; never used in prod).
CREATE TABLE captured_emails (
    id          uuid PRIMARY KEY,
    to_address  varchar(254) NOT NULL,
    subject     varchar(300) NOT NULL,
    body        text         NOT NULL,
    created_at  timestamptz  NOT NULL
);

-- ---------------------------------------------------------------- files
CREATE TABLE stored_files (
    id                 uuid PRIMARY KEY,
    original_name      varchar(255) NOT NULL,
    content_type       varchar(100) NOT NULL,
    size_bytes         bigint       NOT NULL,
    sha256             varchar(64)    NOT NULL,
    storage_key        varchar(300) NOT NULL UNIQUE,
    owner_id           uuid         NOT NULL REFERENCES users(id),
    audience           varchar(20)  NOT NULL DEFAULT 'PRIVATE', -- PRIVATE | LINKED | AUTHENTICATED | PUBLIC
    linked_entity_type varchar(100),
    linked_entity_id   uuid,
    retention_category varchar(30)  NOT NULL DEFAULT 'GENERAL',
    created_at         timestamptz  NOT NULL,
    deleted_at         timestamptz
);
CREATE INDEX ix_files_linked ON stored_files (linked_entity_type, linked_entity_id);

-- Records which opt-in demo seed steps have run (demo/test environments only; empty in production).
CREATE TABLE demo_seed_steps (
    step        varchar(100) PRIMARY KEY,
    applied_at  timestamptz  NOT NULL
);
