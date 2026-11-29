-- Phase 3: learning materials, assignments and submissions. Files attach through the private file store with
-- per-record access policies (LearningMaterial, Assignment, AssignmentSubmission).

CREATE TABLE learning_materials (
    id            uuid PRIMARY KEY,
    offering_id   uuid          NOT NULL REFERENCES course_offerings(id),
    title         varchar(300)  NOT NULL,
    description   varchar(4000),
    kind          varchar(20)   NOT NULL DEFAULT 'NOTE', -- NOTE | SLIDES | LINK | VIDEO | READING
    url           varchar(1000),
    unit_no       int,
    published     boolean       NOT NULL DEFAULT false,
    visible_from  timestamptz,
    created_by    uuid          NOT NULL REFERENCES users(id),
    created_at    timestamptz   NOT NULL,
    updated_at    timestamptz   NOT NULL,
    version       bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_materials_offering ON learning_materials (offering_id, created_at DESC);

CREATE TABLE assignments (
    id            uuid PRIMARY KEY,
    offering_id   uuid          NOT NULL REFERENCES course_offerings(id),
    title         varchar(300)  NOT NULL,
    instructions  varchar(8000),
    due_at        timestamptz   NOT NULL,
    late_until    timestamptz,
    max_marks     numeric(6,2)  NOT NULL CHECK (max_marks > 0),
    status        varchar(20)   NOT NULL DEFAULT 'DRAFT', -- DRAFT | PUBLISHED | CLOSED
    created_by    uuid          NOT NULL REFERENCES users(id),
    created_at    timestamptz   NOT NULL,
    updated_at    timestamptz   NOT NULL,
    version       bigint        NOT NULL DEFAULT 0,
    CHECK (late_until IS NULL OR late_until >= due_at)
);
CREATE INDEX ix_assignments_offering ON assignments (offering_id, due_at);

CREATE TABLE assignment_submissions (
    id             uuid PRIMARY KEY,
    assignment_id  uuid          NOT NULL REFERENCES assignments(id),
    student_id     uuid          NOT NULL REFERENCES students(id),
    text_answer    varchar(8000),
    submitted_at   timestamptz   NOT NULL,
    late           boolean       NOT NULL DEFAULT false,
    status         varchar(20)   NOT NULL DEFAULT 'SUBMITTED', -- SUBMITTED | GRADED | RETURNED
    marks          numeric(6,2)  CHECK (marks IS NULL OR marks >= 0),
    feedback       varchar(4000),
    graded_by      uuid          REFERENCES users(id),
    graded_at      timestamptz,
    created_at     timestamptz   NOT NULL,
    updated_at     timestamptz   NOT NULL,
    version        bigint        NOT NULL DEFAULT 0,
    UNIQUE (assignment_id, student_id)
);
