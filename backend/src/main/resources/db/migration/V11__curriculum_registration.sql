-- Phase 3: versioned curriculum (PLAN.md 6.6) and academic registration.

-- ---------------------------------------------------------------- curriculum
-- A program's curriculum is versioned. A version is edited only while DRAFT or RETURNED, goes through the CURRICULUM
-- approval route, and is immutable once APPROVED. Batches are mapped to one approved version; later versions never
-- change existing batches.
CREATE TABLE curriculum_versions (
    id                   uuid PRIMARY KEY,
    program_id           uuid          NOT NULL REFERENCES programs(id),
    version_no           int           NOT NULL,
    title                varchar(200)  NOT NULL,
    status               varchar(20)   NOT NULL DEFAULT 'DRAFT', -- DRAFT | IN_REVIEW | RETURNED | APPROVED | REJECTED | RETIRED
    effective_from_year  int,
    min_credits          numeric(6,1),
    notes                varchar(4000),
    based_on_id          uuid          REFERENCES curriculum_versions(id),
    approval_request_id  uuid          REFERENCES approval_requests(id),
    created_by           uuid          REFERENCES users(id),
    approved_at          timestamptz,
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL DEFAULT 0,
    UNIQUE (program_id, version_no)
);

CREATE TABLE curriculum_subjects (
    id                     uuid PRIMARY KEY,
    curriculum_version_id  uuid          NOT NULL REFERENCES curriculum_versions(id) ON DELETE CASCADE,
    subject_id             uuid          NOT NULL REFERENCES subjects(id),
    term_no                int           NOT NULL CHECK (term_no BETWEEN 1 AND 12),
    category               varchar(20)   NOT NULL DEFAULT 'CORE', -- CORE | ELECTIVE | LAB | PROJECT
    credits                numeric(4,1)  NOT NULL CHECK (credits >= 0),
    elective_group         varchar(50),  -- students pick one subject per group in a term
    created_at             timestamptz   NOT NULL,
    UNIQUE (curriculum_version_id, subject_id),
    CHECK (category <> 'ELECTIVE' OR elective_group IS NOT NULL)
);
CREATE INDEX ix_curriculum_subjects_term ON curriculum_subjects (curriculum_version_id, term_no);

CREATE TABLE curriculum_prerequisites (
    curriculum_subject_id    uuid NOT NULL REFERENCES curriculum_subjects(id) ON DELETE CASCADE,
    prerequisite_subject_id  uuid NOT NULL REFERENCES subjects(id),
    PRIMARY KEY (curriculum_subject_id, prerequisite_subject_id)
);

CREATE TABLE course_outcomes (
    id                     uuid PRIMARY KEY,
    curriculum_subject_id  uuid          NOT NULL REFERENCES curriculum_subjects(id) ON DELETE CASCADE,
    code                   varchar(20)   NOT NULL,
    description            varchar(1000) NOT NULL,
    created_at             timestamptz   NOT NULL,
    UNIQUE (curriculum_subject_id, code)
);

-- Which approved curriculum a batch follows. Changing it is rare, audited and kept in history.
CREATE TABLE batch_curricula (
    id                     uuid PRIMARY KEY,
    batch_id               uuid          NOT NULL REFERENCES batches(id),
    curriculum_version_id  uuid          NOT NULL REFERENCES curriculum_versions(id),
    from_date              date          NOT NULL,
    to_date                date,
    reason                 varchar(500),
    mapped_by              uuid          REFERENCES users(id),
    created_at             timestamptz   NOT NULL
);
CREATE UNIQUE INDEX ux_batch_curricula_current ON batch_curricula (batch_id) WHERE to_date IS NULL;

-- Lesson plans per class allocation, with completion tracking.
CREATE TABLE lesson_plans (
    id            uuid PRIMARY KEY,
    offering_id   uuid          NOT NULL REFERENCES course_offerings(id),
    unit_no       int           NOT NULL DEFAULT 1,
    topic         varchar(500)  NOT NULL,
    planned_date  date,
    hours         numeric(4,1)  NOT NULL DEFAULT 1 CHECK (hours > 0),
    outcome_codes varchar(200),
    status        varchar(20)   NOT NULL DEFAULT 'PLANNED', -- PLANNED | DONE | SKIPPED
    completed_on  date,
    notes         varchar(2000),
    created_by    uuid          REFERENCES users(id),
    created_at    timestamptz   NOT NULL,
    updated_at    timestamptz   NOT NULL,
    version       bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_lesson_plans_offering ON lesson_plans (offering_id, unit_no, planned_date);

-- ---------------------------------------------------------------- registration
ALTER TABLE course_offerings ADD COLUMN capacity int CHECK (capacity IS NULL OR capacity > 0);

CREATE TABLE registration_windows (
    id           uuid PRIMARY KEY,
    term_id      uuid          NOT NULL REFERENCES terms(id),
    batch_id     uuid          NOT NULL REFERENCES batches(id),
    opens_at     timestamptz   NOT NULL,
    closes_at    timestamptz   NOT NULL,
    min_credits  numeric(5,1)  NOT NULL DEFAULT 0,
    max_credits  numeric(5,1)  NOT NULL DEFAULT 40,
    created_by   uuid          REFERENCES users(id),
    created_at   timestamptz   NOT NULL,
    updated_at   timestamptz   NOT NULL,
    version      bigint        NOT NULL DEFAULT 0,
    UNIQUE (term_id, batch_id),
    CHECK (closes_at > opens_at),
    CHECK (max_credits >= min_credits)
);

-- One registration per student, term and subject. Submitted registrations are approved by the student's adviser or HOD.
CREATE TABLE subject_registrations (
    id            uuid PRIMARY KEY,
    student_id    uuid          NOT NULL REFERENCES students(id),
    term_id       uuid          NOT NULL REFERENCES terms(id),
    subject_id    uuid          NOT NULL REFERENCES subjects(id),
    offering_id   uuid          REFERENCES course_offerings(id),
    category      varchar(20)   NOT NULL, -- CORE | ELECTIVE | LAB | PROJECT
    credits       numeric(4,1)  NOT NULL,
    status        varchar(20)   NOT NULL DEFAULT 'SELECTED', -- SELECTED | SUBMITTED | APPROVED | REJECTED | DROPPED
    decided_by    uuid          REFERENCES users(id),
    decided_at    timestamptz,
    decision_note varchar(1000),
    created_at    timestamptz   NOT NULL,
    updated_at    timestamptz   NOT NULL,
    version       bigint        NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_registration_live ON subject_registrations (student_id, term_id, subject_id) WHERE status <> 'DROPPED' AND status <> 'REJECTED';
CREATE INDEX ix_registration_offering ON subject_registrations (offering_id) WHERE status = 'APPROVED';
