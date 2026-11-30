-- Phase 4 (Track A): circulars and news (PLAN.md 6.8), achievements with evidence verification, and approved
-- event / trip / participation permissions on the campus calendar.

-- ---------------------------------------------------------------- circulars and news
-- A post's text lives in post_versions. Readers always see published_version; a revision of a live post is a new
-- version that goes through review again while the published one stays visible.
CREATE TABLE posts (
    id                   uuid PRIMARY KEY,
    kind                 varchar(20)   NOT NULL DEFAULT 'CIRCULAR', -- CIRCULAR | NEWS
    reference_no         varchar(40)   UNIQUE,
    department_id        uuid          REFERENCES departments(id),  -- reviewing department; NULL = college-wide
    status               varchar(20)   NOT NULL DEFAULT 'DRAFT',    -- DRAFT | IN_REVIEW | RETURNED | PUBLISHED | REJECTED | WITHDRAWN (of current_version)
    current_version      int           NOT NULL DEFAULT 1,
    published_version    int,
    notified_version     int,
    published_at         timestamptz,
    withdrawn_reason     varchar(500),
    approval_request_id  uuid          REFERENCES approval_requests(id),
    created_by           uuid          NOT NULL REFERENCES users(id),
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_posts_live ON posts (published_at DESC) WHERE published_version IS NOT NULL;

-- Everything a reviewer approves is per version: text, audience, schedule, acknowledgment and public flags.
CREATE TABLE post_versions (
    id            uuid PRIMARY KEY,
    post_id       uuid          NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    version_no    int           NOT NULL,
    title         varchar(300)  NOT NULL,
    body          text          NOT NULL,
    change_note   varchar(500),
    requires_ack  boolean       NOT NULL DEFAULT false,
    is_public     boolean       NOT NULL DEFAULT false,
    publish_at    timestamptz,
    expires_at    timestamptz,
    created_by    uuid          REFERENCES users(id),
    created_at    timestamptz   NOT NULL,
    updated_at    timestamptz   NOT NULL,
    UNIQUE (post_id, version_no),
    CHECK (expires_at IS NULL OR publish_at IS NULL OR expires_at > publish_at)
);

-- Audience rules per version: a reader matches the version if any rule matches.
CREATE TABLE post_audiences (
    id             uuid PRIMARY KEY,
    post_id        uuid         NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    version_no     int          NOT NULL,
    audience       varchar(20)  NOT NULL, -- ALL | STAFF | STUDENTS | ROLE | DEPARTMENT | BATCH
    role_code      varchar(50),
    department_id  uuid         REFERENCES departments(id),
    batch_id       uuid         REFERENCES batches(id),
    CHECK (audience <> 'ROLE' OR role_code IS NOT NULL),
    CHECK (audience <> 'DEPARTMENT' OR department_id IS NOT NULL),
    CHECK (audience <> 'BATCH' OR batch_id IS NOT NULL)
);
CREATE INDEX ix_post_audiences_post ON post_audiences (post_id, version_no);

-- Acknowledgment records user, time and the version that was read.
CREATE TABLE post_acknowledgments (
    post_id          uuid         NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    user_id          uuid         NOT NULL REFERENCES users(id),
    version_no       int          NOT NULL,
    acknowledged_at  timestamptz  NOT NULL,
    PRIMARY KEY (post_id, user_id, version_no)
);

-- ---------------------------------------------------------------- achievements
-- Evidence verification (owner → verifier) and publication (ACHIEVEMENT approval route) are separate steps.
CREATE TABLE achievements (
    id                   uuid PRIMARY KEY,
    owner_user_id        uuid          NOT NULL REFERENCES users(id),
    owner_kind           varchar(10)   NOT NULL, -- STAFF | STUDENT
    department_id        uuid          REFERENCES departments(id),
    category             varchar(30)   NOT NULL, -- EXAM_PASSED | CERTIFICATION | QUALIFICATION | FDP | CONFERENCE | PUBLICATION | PATENT | GRANT | AWARD | OTHER
    title                varchar(300)  NOT NULL,
    issuer               varchar(300),
    achieved_on          date          NOT NULL,
    description          varchar(4000),
    evidence_url         varchar(1000),
    verification_status  varchar(20)   NOT NULL DEFAULT 'DRAFT',  -- DRAFT | SUBMITTED | RETURNED | VERIFIED | REJECTED
    verified_by          uuid          REFERENCES users(id),
    verified_at          timestamptz,
    verification_note    varchar(1000),
    publication_status   varchar(20)   NOT NULL DEFAULT 'NONE',   -- NONE | IN_REVIEW | RETURNED | PUBLISHED | REJECTED | WITHDRAWN
    publish_public       boolean       NOT NULL DEFAULT false,
    published_at         timestamptz,
    approval_request_id  uuid          REFERENCES approval_requests(id),
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_achievements_owner ON achievements (owner_user_id, achieved_on DESC);
CREATE INDEX ix_achievements_queue ON achievements (department_id) WHERE verification_status = 'SUBMITTED';

CREATE TABLE achievement_history (
    id              uuid PRIMARY KEY,
    achievement_id  uuid          NOT NULL REFERENCES achievements(id) ON DELETE CASCADE,
    action          varchar(30)   NOT NULL,
    note            varchar(1000),
    actor_id        uuid          REFERENCES users(id),
    created_at      timestamptz   NOT NULL
);
CREATE INDEX ix_achievement_history ON achievement_history (achievement_id, created_at);

-- ---------------------------------------------------------------- events and trips
-- Created exactly once when an EVENT / GUEST_LECTURE / INDUSTRIAL_VISIT / CONFERENCE / EXTERNAL_EXAM request is
-- approved. Revoking the approval cancels the entry; history is kept.
CREATE TABLE campus_events (
    id             uuid PRIMARY KEY,
    request_id     uuid          NOT NULL UNIQUE REFERENCES approval_requests(id),
    kind           varchar(30)   NOT NULL,
    title          varchar(300)  NOT NULL,
    department_id  uuid          REFERENCES departments(id),
    organizer_id   uuid          NOT NULL REFERENCES users(id),
    start_date     date          NOT NULL,
    end_date       date          NOT NULL,
    venue          varchar(300),
    capacity       int           CHECK (capacity IS NULL OR capacity > 0),
    status         varchar(20)   NOT NULL DEFAULT 'SCHEDULED', -- SCHEDULED | CANCELLED | COMPLETED
    cancel_reason  varchar(500),
    created_at     timestamptz   NOT NULL,
    updated_at     timestamptz   NOT NULL,
    version        bigint        NOT NULL DEFAULT 0,
    CHECK (end_date >= start_date)
);
CREATE INDEX ix_campus_events_dates ON campus_events (start_date, end_date);

-- Students on an approved trip or event, with their own confirmation.
CREATE TABLE event_participants (
    id              uuid PRIMARY KEY,
    event_id        uuid          NOT NULL REFERENCES campus_events(id),
    student_id      uuid          NOT NULL REFERENCES students(id),
    consent_status  varchar(20)   NOT NULL DEFAULT 'PENDING', -- PENDING | CONFIRMED | DECLINED
    consent_at      timestamptz,
    added_by        uuid          REFERENCES users(id),
    created_at      timestamptz   NOT NULL,
    UNIQUE (event_id, student_id)
);
CREATE INDEX ix_event_participants_student ON event_participants (student_id);
