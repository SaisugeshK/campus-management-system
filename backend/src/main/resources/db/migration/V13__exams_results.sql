-- Phase 3: exams and results (PLAN.md 6.6).
-- Draft → scheduled → eligibility snapshot (reviewable overrides) → hall tickets → marks entry → moderation →
-- publication. Students never see unpublished results; published marks are locked and corrected only through an
-- approved revision that creates a new result version. Grading rules are versioned.

-- ---------------------------------------------------------------- grading rules
CREATE TABLE grade_rules (
    id             uuid PRIMARY KEY,
    name           varchar(100)  NOT NULL,
    version_no     int           NOT NULL,
    pass_percent   numeric(5,2)  NOT NULL CHECK (pass_percent BETWEEN 0 AND 100),
    decimals       int           NOT NULL DEFAULT 2 CHECK (decimals BETWEEN 0 AND 4), -- rounding of percentages, HALF_UP
    active         boolean       NOT NULL DEFAULT true,
    created_by     uuid          REFERENCES users(id),
    created_at     timestamptz   NOT NULL,
    UNIQUE (name, version_no)
);
CREATE TABLE grade_bands (
    id             uuid PRIMARY KEY,
    grade_rule_id  uuid          NOT NULL REFERENCES grade_rules(id) ON DELETE CASCADE,
    grade          varchar(5)    NOT NULL,
    min_percent    numeric(5,2)  NOT NULL CHECK (min_percent BETWEEN 0 AND 100),
    grade_point    numeric(4,2)  NOT NULL CHECK (grade_point >= 0),
    passing        boolean       NOT NULL,
    UNIQUE (grade_rule_id, grade),
    UNIQUE (grade_rule_id, min_percent)
);

-- ---------------------------------------------------------------- exams and papers
CREATE TABLE exams (
    id                   uuid PRIMARY KEY,
    term_id              uuid          NOT NULL REFERENCES terms(id),
    name                 varchar(200)  NOT NULL,
    exam_type            varchar(20)   NOT NULL, -- INTERNAL | SEMESTER | SUPPLEMENTARY
    status               varchar(20)   NOT NULL DEFAULT 'DRAFT',
    -- DRAFT | SCHEDULED | ELIGIBILITY_FROZEN | HALL_TICKETS_ISSUED | MARKS_ENTRY | PUBLISHED | CLOSED
    grade_rule_id        uuid          NOT NULL REFERENCES grade_rules(id),
    min_attendance       numeric(5,2)  NOT NULL DEFAULT 75,
    counts_for_credits   boolean       NOT NULL DEFAULT true, -- semester and supplementary exams earn credits; internals do not
    revaluation_days     int           NOT NULL DEFAULT 7 CHECK (revaluation_days BETWEEN 0 AND 60),
    eligibility_frozen_at timestamptz,
    published_at         timestamptz,
    published_by         uuid          REFERENCES users(id),
    result_version       int           NOT NULL DEFAULT 0,
    created_by           uuid          REFERENCES users(id),
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_exams_term ON exams (term_id);

CREATE TABLE exam_papers (
    id             uuid PRIMARY KEY,
    exam_id        uuid          NOT NULL REFERENCES exams(id) ON DELETE CASCADE,
    offering_id    uuid          REFERENCES course_offerings(id), -- null for supplementary papers spanning sections
    subject_id     uuid          NOT NULL REFERENCES subjects(id),
    section_id     uuid          REFERENCES sections(id),
    exam_date      date,
    start_time     time,
    duration_min   int           NOT NULL DEFAULT 180 CHECK (duration_min BETWEEN 15 AND 600),
    room_id        uuid          REFERENCES rooms(id),
    max_marks      numeric(6,2)  NOT NULL CHECK (max_marks > 0),
    credits        numeric(4,1)  NOT NULL DEFAULT 0,
    status         varchar(20)   NOT NULL DEFAULT 'SCHEDULED',
    -- SCHEDULED | MARKS_ENTRY | SUBMITTED | MODERATED | PUBLISHED
    submitted_by   uuid          REFERENCES users(id),
    submitted_at   timestamptz,
    moderated_by   uuid          REFERENCES users(id),
    moderated_at   timestamptz,
    moderation_note varchar(1000),
    created_at     timestamptz   NOT NULL,
    updated_at     timestamptz   NOT NULL,
    version        bigint        NOT NULL DEFAULT 0,
    UNIQUE (exam_id, subject_id, section_id)
);

-- Eligibility snapshot taken when the exam officer freezes eligibility; overrides are recorded, never silent.
CREATE TABLE exam_eligibility (
    id                  uuid PRIMARY KEY,
    paper_id            uuid          NOT NULL REFERENCES exam_papers(id) ON DELETE CASCADE,
    student_id          uuid          NOT NULL REFERENCES students(id),
    attendance_percent  numeric(5,1),
    eligible            boolean       NOT NULL,
    reason              varchar(300),
    overridden          boolean       NOT NULL DEFAULT false,
    override_reason     varchar(1000),
    overridden_by       uuid          REFERENCES users(id),
    overridden_at       timestamptz,
    created_at          timestamptz   NOT NULL,
    UNIQUE (paper_id, student_id)
);

CREATE TABLE hall_tickets (
    id          uuid PRIMARY KEY,
    exam_id     uuid          NOT NULL REFERENCES exams(id) ON DELETE CASCADE,
    student_id  uuid          NOT NULL REFERENCES students(id),
    ticket_no   varchar(40)   NOT NULL UNIQUE,
    issued_at   timestamptz   NOT NULL,
    issued_by   uuid          REFERENCES users(id),
    revoked_at  timestamptz,
    UNIQUE (exam_id, student_id)
);

-- Marks as entered by the teacher. Locked (no direct edits) once the paper is submitted; after publication only an
-- approved revision changes them.
CREATE TABLE mark_entries (
    id          uuid PRIMARY KEY,
    paper_id    uuid          NOT NULL REFERENCES exam_papers(id) ON DELETE CASCADE,
    student_id  uuid          NOT NULL REFERENCES students(id),
    marks       numeric(6,2)  CHECK (marks IS NULL OR marks >= 0),
    absent      boolean       NOT NULL DEFAULT false,
    entered_by  uuid          REFERENCES users(id),
    entered_at  timestamptz,
    created_at  timestamptz   NOT NULL,
    updated_at  timestamptz   NOT NULL,
    version     bigint        NOT NULL DEFAULT 0,
    UNIQUE (paper_id, student_id),
    CHECK (NOT (absent AND marks IS NOT NULL))
);

-- Published results. A correction or revaluation adds a new row with a higher result_version; earlier rows stay.
CREATE TABLE exam_results (
    id              uuid PRIMARY KEY,
    exam_id         uuid          NOT NULL REFERENCES exams(id),
    paper_id        uuid          NOT NULL REFERENCES exam_papers(id),
    student_id      uuid          NOT NULL REFERENCES students(id),
    subject_id      uuid          NOT NULL REFERENCES subjects(id),
    result_version  int           NOT NULL,
    marks           numeric(6,2),
    max_marks       numeric(6,2)  NOT NULL,
    percent         numeric(6,2),
    grade           varchar(5)    NOT NULL,
    grade_point     numeric(4,2)  NOT NULL,
    credits         numeric(4,1)  NOT NULL,
    passed          boolean       NOT NULL,
    status          varchar(20)   NOT NULL, -- PASS | FAIL | ABSENT | NOT_ELIGIBLE
    current         boolean       NOT NULL DEFAULT true,
    reason          varchar(1000),
    grade_rule_id   uuid          NOT NULL REFERENCES grade_rules(id),
    published_at    timestamptz   NOT NULL,
    created_at      timestamptz   NOT NULL
);
CREATE UNIQUE INDEX ux_results_current ON exam_results (paper_id, student_id) WHERE current;
CREATE INDEX ix_results_student ON exam_results (student_id, subject_id) WHERE current;

-- Authorised changes to published marks (approval route MARK_REVISION) and student revaluation requests.
CREATE TABLE mark_revisions (
    id                   uuid PRIMARY KEY,
    paper_id             uuid          NOT NULL REFERENCES exam_papers(id),
    student_id           uuid          NOT NULL REFERENCES students(id),
    old_marks            numeric(6,2),
    new_marks            numeric(6,2),
    new_absent           boolean       NOT NULL DEFAULT false,
    reason               varchar(1000) NOT NULL,
    source               varchar(20)   NOT NULL, -- CORRECTION | REVALUATION
    status               varchar(20)   NOT NULL DEFAULT 'PENDING', -- PENDING | APPROVED | REJECTED | APPLIED
    approval_request_id  uuid          REFERENCES approval_requests(id),
    requested_by         uuid          REFERENCES users(id),
    applied_at           timestamptz,
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL DEFAULT 0
);

CREATE TABLE revaluation_requests (
    id            uuid PRIMARY KEY,
    result_id     uuid          NOT NULL REFERENCES exam_results(id),
    paper_id      uuid          NOT NULL REFERENCES exam_papers(id),
    student_id    uuid          NOT NULL REFERENCES students(id),
    reason        varchar(1000) NOT NULL,
    status        varchar(20)   NOT NULL DEFAULT 'REQUESTED', -- REQUESTED | UNCHANGED | CHANGED | WITHDRAWN
    reviewed_marks numeric(6,2),
    decision_note varchar(1000),
    decided_by    uuid          REFERENCES users(id),
    decided_at    timestamptz,
    revision_id   uuid          REFERENCES mark_revisions(id),
    created_at    timestamptz   NOT NULL,
    updated_at    timestamptz   NOT NULL,
    version       bigint        NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_revaluation_open ON revaluation_requests (paper_id, student_id) WHERE status = 'REQUESTED';

-- ---------------------------------------------------------------- defaults
INSERT INTO grade_rules (id, name, version_no, pass_percent, decimals, active, created_at)
VALUES ('00000000-0000-0000-0000-0000000000a1', 'Ten-point scale', 1, 40, 2, true, now());
INSERT INTO grade_bands (id, grade_rule_id, grade, min_percent, grade_point, passing) VALUES
(gen_random_uuid(), '00000000-0000-0000-0000-0000000000a1', 'O',  90, 10, true),
(gen_random_uuid(), '00000000-0000-0000-0000-0000000000a1', 'A+', 80, 9,  true),
(gen_random_uuid(), '00000000-0000-0000-0000-0000000000a1', 'A',  70, 8,  true),
(gen_random_uuid(), '00000000-0000-0000-0000-0000000000a1', 'B+', 60, 7,  true),
(gen_random_uuid(), '00000000-0000-0000-0000-0000000000a1', 'B',  50, 6,  true),
(gen_random_uuid(), '00000000-0000-0000-0000-0000000000a1', 'C',  40, 5,  true),
(gen_random_uuid(), '00000000-0000-0000-0000-0000000000a1', 'F',  0,  0,  false);

INSERT INTO policy_settings (key, value, value_type, description, updated_at) VALUES
('exams.revaluation_days', '7', 'INT', 'Days after publication during which students may request revaluation', now()),
('exams.hall_ticket_requires_no_dues', 'false', 'BOOLEAN', 'Withhold hall tickets from students with overdue fees (otherwise a warning is shown)', now());

-- Corrections to published marks: exam officer review, then principal.
DO $$
DECLARE t uuid := gen_random_uuid();
BEGIN
  INSERT INTO workflow_templates (id, request_type, name, template_version, active, required_attachments, description, created_at, updated_at)
  VALUES (t, 'MARK_REVISION', 'Published mark correction', 1, true, 0, 'Correction of published marks: exam officer, then principal', now(), now());
  INSERT INTO workflow_template_stages (id, template_id, seq, name, approver_role, approver_scope, quorum, due_hours, escalate_to_role, min_amount) VALUES
  (gen_random_uuid(), t, 1, 'Exam officer review', 'EXAM_OFFICER', 'COLLEGE', 1, 48, 'PRINCIPAL', NULL),
  (gen_random_uuid(), t, 2, 'Principal approval', 'PRINCIPAL', 'COLLEGE', 1, 72, NULL, NULL);
END $$;
