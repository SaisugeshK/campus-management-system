-- Phase 2: authority calendars and appointments (PLAN.md 6.3).
-- btree_gist is a trusted extension (PostgreSQL 13+), creatable by the database owner.
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE availability_rules (
    id             uuid PRIMARY KEY,
    host_user_id   uuid         NOT NULL REFERENCES users(id),
    day_of_week    int          NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    start_time     time         NOT NULL,
    end_time       time         NOT NULL,
    slot_minutes   int          NOT NULL DEFAULT 30 CHECK (slot_minutes BETWEEN 5 AND 240),
    buffer_minutes int          NOT NULL DEFAULT 0 CHECK (buffer_minutes BETWEEN 0 AND 120),
    max_per_day    int          NOT NULL DEFAULT 8 CHECK (max_per_day > 0),
    location       varchar(200),
    mode           varchar(20)  NOT NULL DEFAULT 'IN_PERSON', -- IN_PERSON | ONLINE
    timezone       varchar(64)  NOT NULL DEFAULT 'Asia/Kolkata',
    valid_from     date         NOT NULL,
    valid_to       date,
    active         boolean      NOT NULL DEFAULT true,
    created_at     timestamptz  NOT NULL,
    updated_at     timestamptz  NOT NULL,
    version        bigint       NOT NULL DEFAULT 0,
    CHECK (end_time > start_time)
);
CREATE INDEX ix_availability_host ON availability_rules (host_user_id) WHERE active;

CREATE TABLE calendar_blocks (
    id            uuid PRIMARY KEY,
    host_user_id  uuid         NOT NULL REFERENCES users(id),
    start_at      timestamptz  NOT NULL,
    end_at        timestamptz  NOT NULL,
    reason        varchar(200),
    created_by    uuid         REFERENCES users(id),
    created_at    timestamptz  NOT NULL,
    CHECK (end_at > start_at)
);
CREATE INDEX ix_blocks_host ON calendar_blocks (host_user_id, start_at);

CREATE TABLE recurrence_series (
    id            uuid PRIMARY KEY,
    host_user_id  uuid         NOT NULL REFERENCES users(id),
    organizer_id  uuid         NOT NULL REFERENCES users(id),
    frequency     varchar(20)  NOT NULL, -- WEEKLY | BIWEEKLY | MONTHLY
    occurrences   int          NOT NULL CHECK (occurrences BETWEEN 1 AND 52),
    title         varchar(300) NOT NULL,
    status        varchar(20)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | CANCELLED
    created_at    timestamptz  NOT NULL
);

CREATE TABLE appointments (
    id                      uuid PRIMARY KEY,
    host_user_id            uuid          NOT NULL REFERENCES users(id),
    requester_id            uuid          NOT NULL REFERENCES users(id),
    title                   varchar(300)  NOT NULL,
    purpose                 varchar(4000),
    start_at                timestamptz   NOT NULL,
    end_at                  timestamptz   NOT NULL,
    location                varchar(200),
    mode                    varchar(20)   NOT NULL DEFAULT 'IN_PERSON',
    status                  varchar(20)   NOT NULL DEFAULT 'PENDING',
    -- PENDING | ACCEPTED | RESCHEDULE_PROPOSED | REJECTED | CANCELLED | EXPIRED | COMPLETED | NO_SHOW
    reservation_expires_at  timestamptz,
    proposed_start_at       timestamptz,
    proposed_end_at         timestamptz,
    proposed_by             uuid          REFERENCES users(id),
    decision_note           varchar(1000),
    decided_by              uuid          REFERENCES users(id),
    decided_on_behalf_of    uuid          REFERENCES users(id),
    series_id               uuid          REFERENCES recurrence_series(id),
    occurrence_no           int,
    created_at              timestamptz   NOT NULL,
    updated_at              timestamptz   NOT NULL,
    version                 bigint        NOT NULL DEFAULT 0,
    CHECK (end_at > start_at)
);
-- No two live bookings may overlap on a host's calendar, even under concurrent requests.
ALTER TABLE appointments ADD CONSTRAINT ex_appointments_no_overlap
    EXCLUDE USING gist (host_user_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&)
    WHERE (status IN ('PENDING', 'ACCEPTED', 'RESCHEDULE_PROPOSED'));
CREATE INDEX ix_appointments_requester ON appointments (requester_id, start_at);
CREATE INDEX ix_appointments_host ON appointments (host_user_id, start_at);

CREATE TABLE appointment_participants (
    id              uuid PRIMARY KEY,
    appointment_id  uuid        NOT NULL REFERENCES appointments(id) ON DELETE CASCADE,
    user_id         uuid        NOT NULL REFERENCES users(id),
    response        varchar(20) NOT NULL DEFAULT 'PENDING', -- PENDING | ACCEPTED | DECLINED
    created_at      timestamptz NOT NULL,
    UNIQUE (appointment_id, user_id)
);

CREATE TABLE meeting_notes (
    id              uuid PRIMARY KEY,
    appointment_id  uuid          NOT NULL REFERENCES appointments(id),
    author_id       uuid          NOT NULL REFERENCES users(id),
    content         varchar(8000) NOT NULL,
    visibility      varchar(20)   NOT NULL DEFAULT 'PARTICIPANTS', -- PARTICIPANTS | HOST_ONLY
    created_at      timestamptz   NOT NULL
);

CREATE TABLE action_items (
    id              uuid PRIMARY KEY,
    appointment_id  uuid         NOT NULL REFERENCES appointments(id),
    title           varchar(500) NOT NULL,
    assignee_id     uuid         REFERENCES users(id),
    due_date        date,
    status          varchar(20)  NOT NULL DEFAULT 'OPEN', -- OPEN | DONE | DROPPED
    created_by      uuid         NOT NULL REFERENCES users(id),
    created_at      timestamptz  NOT NULL,
    updated_at      timestamptz  NOT NULL,
    version         bigint       NOT NULL DEFAULT 0
);
