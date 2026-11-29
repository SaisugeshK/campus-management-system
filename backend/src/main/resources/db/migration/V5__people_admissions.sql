-- Phase 2: students, guardians, staff, admissions, numbering sequences.

-- Gap-tolerant counters for human-readable identifiers (admission numbers, receipts, certificates...).
CREATE TABLE number_sequences (
    name        varchar(100) PRIMARY KEY,
    next_value  bigint       NOT NULL DEFAULT 1
);

ALTER TABLE stored_files ADD COLUMN label varchar(100);

-- ---------------------------------------------------------------- staff
CREATE TABLE staff (
    id              uuid PRIMARY KEY,
    user_id         uuid         UNIQUE REFERENCES users(id),
    employee_no     varchar(32)  NOT NULL UNIQUE,
    full_name       varchar(200) NOT NULL,
    email           varchar(254) NOT NULL,
    phone           varchar(32),
    staff_type      varchar(20)  NOT NULL,              -- TEACHING | NON_TEACHING
    designation     varchar(100) NOT NULL,
    department_id   uuid         NOT NULL REFERENCES departments(id),
    joining_date    date         NOT NULL,
    exit_date       date,
    status          varchar(20)  NOT NULL DEFAULT 'ACTIVE', -- ONBOARDING | ACTIVE | EXITING | EXITED
    date_of_birth   date,
    gender          varchar(20),
    specialization  varchar(200),
    max_weekly_hours int         NOT NULL DEFAULT 18 CHECK (max_weekly_hours BETWEEN 0 AND 60),
    created_at      timestamptz  NOT NULL,
    updated_at      timestamptz  NOT NULL,
    version         bigint       NOT NULL DEFAULT 0
);
CREATE INDEX ix_staff_department ON staff (department_id, status);

CREATE TABLE staff_qualifications (
    id              uuid PRIMARY KEY,
    staff_id        uuid         NOT NULL REFERENCES staff(id) ON DELETE CASCADE,
    degree          varchar(100) NOT NULL,
    institution     varchar(200) NOT NULL,
    year_completed  int,
    specialization  varchar(200),
    created_at      timestamptz  NOT NULL
);

-- Effective-dated department assignment history.
CREATE TABLE staff_assignments (
    id              uuid PRIMARY KEY,
    staff_id        uuid         NOT NULL REFERENCES staff(id),
    department_id   uuid         NOT NULL REFERENCES departments(id),
    designation     varchar(100) NOT NULL,
    from_date       date         NOT NULL,
    to_date         date,
    note            varchar(500),
    created_by      uuid         REFERENCES users(id),
    created_at      timestamptz  NOT NULL
);
CREATE INDEX ix_staff_assignments_staff ON staff_assignments (staff_id, from_date);

-- Onboarding tasks and exit clearance checklist.
CREATE TABLE staff_clearance_items (
    id          uuid PRIMARY KEY,
    staff_id    uuid         NOT NULL REFERENCES staff(id),
    kind        varchar(20)  NOT NULL,                 -- ONBOARDING | EXIT
    item        varchar(200) NOT NULL,
    owner_role  varchar(50)  NOT NULL,
    status      varchar(20)  NOT NULL DEFAULT 'PENDING', -- PENDING | DONE | WAIVED
    note        varchar(500),
    done_by     uuid         REFERENCES users(id),
    done_at     timestamptz,
    created_at  timestamptz  NOT NULL
);
CREATE INDEX ix_clearance_staff ON staff_clearance_items (staff_id, kind);

CREATE TABLE job_openings (
    id             uuid PRIMARY KEY,
    title          varchar(200) NOT NULL,
    department_id  uuid         NOT NULL REFERENCES departments(id),
    staff_type     varchar(20)  NOT NULL,
    positions      int          NOT NULL DEFAULT 1 CHECK (positions > 0),
    description    varchar(4000),
    status         varchar(20)  NOT NULL DEFAULT 'OPEN',  -- OPEN | ON_HOLD | CLOSED
    closes_on      date,
    created_at     timestamptz  NOT NULL,
    updated_at     timestamptz  NOT NULL,
    version        bigint       NOT NULL DEFAULT 0
);

CREATE TABLE job_candidates (
    id            uuid PRIMARY KEY,
    opening_id    uuid         NOT NULL REFERENCES job_openings(id),
    full_name     varchar(200) NOT NULL,
    email         varchar(254) NOT NULL,
    phone         varchar(32),
    stage         varchar(20)  NOT NULL DEFAULT 'APPLIED', -- APPLIED | SHORTLISTED | INTERVIEW | OFFERED | HIRED | REJECTED | WITHDRAWN
    notes         varchar(4000),
    interview_at  timestamptz,
    staff_id      uuid         REFERENCES staff(id),
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    version       bigint       NOT NULL DEFAULT 0,
    UNIQUE (opening_id, email)
);

-- ---------------------------------------------------------------- students and guardians
CREATE TABLE students (
    id               uuid PRIMARY KEY,
    user_id          uuid         UNIQUE REFERENCES users(id),
    admission_no     varchar(32)  NOT NULL UNIQUE,
    roll_no          varchar(32)  NOT NULL UNIQUE,
    full_name        varchar(200) NOT NULL,
    email            varchar(254) NOT NULL,
    phone            varchar(32),
    date_of_birth    date,
    gender           varchar(20),
    address          varchar(500),
    category         varchar(30),
    blood_group      varchar(5),
    program_id       uuid         NOT NULL REFERENCES programs(id),
    batch_id         uuid         NOT NULL REFERENCES batches(id),
    section_id       uuid         REFERENCES sections(id),
    current_term_no  int          NOT NULL DEFAULT 1,
    admission_date   date         NOT NULL,
    status           varchar(20)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | SUSPENDED | TRANSFERRED | WITHDRAWN | GRADUATED
    graduated_on     date,
    created_at       timestamptz  NOT NULL,
    updated_at       timestamptz  NOT NULL,
    version          bigint       NOT NULL DEFAULT 0
);
CREATE INDEX ix_students_section ON students (section_id, status);
CREATE INDEX ix_students_batch ON students (batch_id, status);
CREATE INDEX ix_students_name ON students (lower(full_name));

-- Section/term history used to resolve the roster effective on a date.
CREATE TABLE student_enrollments (
    id          uuid PRIMARY KEY,
    student_id  uuid         NOT NULL REFERENCES students(id),
    program_id  uuid         NOT NULL REFERENCES programs(id),
    batch_id    uuid         NOT NULL REFERENCES batches(id),
    section_id  uuid         REFERENCES sections(id),
    term_no     int          NOT NULL,
    from_date   date         NOT NULL,
    to_date     date,
    reason      varchar(30)  NOT NULL,  -- ADMISSION | PROMOTION | SECTION_CHANGE | TRANSFER | GRADUATION | WITHDRAWAL | DETENTION
    note        varchar(500),
    created_by  uuid         REFERENCES users(id),
    created_at  timestamptz  NOT NULL,
    CHECK (to_date IS NULL OR to_date >= from_date)
);
CREATE INDEX ix_enrollments_section_dates ON student_enrollments (section_id, from_date, to_date);
CREATE INDEX ix_enrollments_student ON student_enrollments (student_id, from_date);

CREATE TABLE guardians (
    id          uuid PRIMARY KEY,
    user_id     uuid         UNIQUE REFERENCES users(id),
    full_name   varchar(200) NOT NULL,
    email       varchar(254),
    phone       varchar(32)  NOT NULL,
    occupation  varchar(100),
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    version     bigint       NOT NULL DEFAULT 0
);

-- Explicit guardian linkage with per-area consent flags (PLAN.md section 4: guardians see only permitted records).
CREATE TABLE guardian_student_links (
    id                  uuid PRIMARY KEY,
    guardian_id         uuid        NOT NULL REFERENCES guardians(id),
    student_id          uuid        NOT NULL REFERENCES students(id),
    relation            varchar(30) NOT NULL,
    is_primary          boolean     NOT NULL DEFAULT false,
    can_view_attendance boolean     NOT NULL DEFAULT true,
    can_view_results    boolean     NOT NULL DEFAULT true,
    can_view_fees       boolean     NOT NULL DEFAULT true,
    active              boolean     NOT NULL DEFAULT true,
    created_at          timestamptz NOT NULL,
    UNIQUE (guardian_id, student_id)
);
CREATE INDEX ix_guardian_links_student ON guardian_student_links (student_id) WHERE active;

-- ---------------------------------------------------------------- admissions
CREATE TABLE admission_applications (
    id                 uuid PRIMARY KEY,
    application_no     varchar(32)   NOT NULL UNIQUE,
    applicant_name     varchar(200)  NOT NULL,
    email              varchar(254)  NOT NULL,
    phone              varchar(32)   NOT NULL,
    date_of_birth      date          NOT NULL,
    gender             varchar(20),
    address            varchar(500),
    category           varchar(30),
    program_id         uuid          NOT NULL REFERENCES programs(id),
    academic_year_id   uuid          NOT NULL REFERENCES academic_years(id),
    previous_institution varchar(200),
    previous_score     numeric(5,2),
    guardian_name      varchar(200)  NOT NULL,
    guardian_relation  varchar(30)   NOT NULL,
    guardian_phone     varchar(32)   NOT NULL,
    guardian_email     varchar(254),
    status             varchar(20)   NOT NULL DEFAULT 'DRAFT',
    -- DRAFT | SUBMITTED | UNDER_REVIEW | RETURNED | ACCEPTED | WAITLISTED | REJECTED | OFFER_ACCEPTED | ENROLLED | WITHDRAWN | OFFER_EXPIRED
    source             varchar(20)   NOT NULL DEFAULT 'OFFICE',  -- OFFICE | ONLINE
    documents_verified boolean       NOT NULL DEFAULT false,
    review_notes       varchar(2000),
    decision_notes     varchar(2000),
    reviewed_by        uuid          REFERENCES users(id),
    decided_by         uuid          REFERENCES users(id),
    decided_at         timestamptz,
    offer_expires_at   timestamptz,
    offer_token_hash   varchar(128),
    target_batch_id    uuid          REFERENCES batches(id),
    target_section_id  uuid          REFERENCES sections(id),
    student_id         uuid          UNIQUE REFERENCES students(id),
    submitted_at       timestamptz,
    created_by         uuid          REFERENCES users(id),
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL,
    version            bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_applications_status ON admission_applications (status, program_id);
CREATE INDEX ix_applications_email ON admission_applications (lower(email));

CREATE TABLE admission_events (
    id              uuid PRIMARY KEY,
    application_id  uuid         NOT NULL REFERENCES admission_applications(id),
    from_status     varchar(20),
    to_status       varchar(20)  NOT NULL,
    actor_id        uuid         REFERENCES users(id),
    note            varchar(2000),
    created_at      timestamptz  NOT NULL
);
CREATE INDEX ix_admission_events_app ON admission_events (application_id, created_at);
