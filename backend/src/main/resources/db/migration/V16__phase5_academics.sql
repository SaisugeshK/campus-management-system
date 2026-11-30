-- Phase 5 (Track A): mentoring, certificates and transcripts, research, placements, quality (feedback, surveys,
-- accreditation evidence).

-- ---------------------------------------------------------------- mentoring
-- Meetings between a student and their adviser. The summary and agreed actions are shared with the student;
-- adviser notes are not. Confidential counselling notes are separate and need mentoring.confidential.
CREATE TABLE mentoring_meetings (
    id                uuid PRIMARY KEY,
    student_id        uuid          NOT NULL REFERENCES students(id),
    mentor_user_id    uuid          NOT NULL REFERENCES users(id),
    met_on            date          NOT NULL,
    mode              varchar(20)   NOT NULL DEFAULT 'IN_PERSON', -- IN_PERSON | ONLINE | PHONE
    summary           varchar(4000) NOT NULL,
    actions           varchar(2000),
    adviser_notes     varchar(4000),
    follow_up_on      date,
    follow_up_status  varchar(20)   NOT NULL DEFAULT 'NONE',      -- NONE | OPEN | DONE
    follow_up_note    varchar(1000),
    created_at        timestamptz   NOT NULL,
    updated_at        timestamptz   NOT NULL,
    version           bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_mentoring_student ON mentoring_meetings (student_id, met_on DESC);
CREATE INDEX ix_mentoring_follow_up ON mentoring_meetings (mentor_user_id) WHERE follow_up_status = 'OPEN';

CREATE TABLE counselling_notes (
    id          uuid PRIMARY KEY,
    student_id  uuid          NOT NULL REFERENCES students(id),
    author_id   uuid          NOT NULL REFERENCES users(id),
    category    varchar(30)   NOT NULL DEFAULT 'GENERAL', -- ACADEMIC | PERSONAL | WELLBEING | CAREER | GENERAL
    note        varchar(8000) NOT NULL,
    created_at  timestamptz   NOT NULL
);
CREATE INDEX ix_counselling_student ON counselling_notes (student_id, created_at DESC);

-- ---------------------------------------------------------------- certificates
CREATE TABLE certificate_requests (
    id                   uuid PRIMARY KEY,
    student_id           uuid          NOT NULL REFERENCES students(id),
    cert_type            varchar(20)   NOT NULL, -- BONAFIDE | TRANSCRIPT | TRANSFER
    purpose              varchar(500)  NOT NULL,
    copies               int           NOT NULL DEFAULT 1 CHECK (copies BETWEEN 1 AND 5),
    status               varchar(20)   NOT NULL DEFAULT 'SUBMITTED', -- SUBMITTED | IN_APPROVAL | APPROVED | REJECTED | ISSUED | CANCELLED
    decision_note        varchar(1000),
    decided_by           uuid          REFERENCES users(id),
    decided_at           timestamptz,
    approval_request_id  uuid          REFERENCES approval_requests(id),
    requested_by         uuid          NOT NULL REFERENCES users(id),
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_certificate_request_open ON certificate_requests (student_id, cert_type)
    WHERE status IN ('SUBMITTED', 'IN_APPROVAL', 'APPROVED');

-- Issued certificates keep a snapshot of what they certify. Serial numbers and verification codes are unique.
CREATE TABLE certificates (
    id                 uuid PRIMARY KEY,
    request_id         uuid          NOT NULL UNIQUE REFERENCES certificate_requests(id),
    student_id         uuid          NOT NULL REFERENCES students(id),
    cert_type          varchar(20)   NOT NULL,
    serial_no          varchar(40)   NOT NULL UNIQUE,
    verification_code  varchar(20)   NOT NULL UNIQUE,
    content            text          NOT NULL, -- JSON snapshot
    status             varchar(20)   NOT NULL DEFAULT 'VALID', -- VALID | REVOKED
    issued_by          uuid          NOT NULL REFERENCES users(id),
    issued_at          timestamptz   NOT NULL,
    revoked_by         uuid          REFERENCES users(id),
    revoked_at         timestamptz,
    revoke_reason      varchar(1000)
);
CREATE INDEX ix_certificates_student ON certificates (student_id, issued_at DESC);

-- ---------------------------------------------------------------- research
CREATE TABLE research_projects (
    id                 uuid PRIMARY KEY,
    title              varchar(300)  NOT NULL,
    abstract           varchar(8000),
    pi_user_id         uuid          NOT NULL REFERENCES users(id),
    department_id      uuid          REFERENCES departments(id),
    funding_agency     varchar(200),
    grant_amount       numeric(14,2) CHECK (grant_amount IS NULL OR grant_amount >= 0),
    currency           varchar(3),
    start_date         date,
    end_date           date,
    status             varchar(20)   NOT NULL DEFAULT 'PROPOSED', -- PROPOSED | ACTIVE | COMPLETED | CLOSED
    ethics_required    boolean       NOT NULL DEFAULT false,
    ethics_status      varchar(20)   NOT NULL DEFAULT 'NOT_REQUIRED', -- NOT_REQUIRED | NOT_SUBMITTED | PENDING | APPROVED | RETURNED | REJECTED
    ethics_request_id  uuid          REFERENCES approval_requests(id),
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL,
    version            bigint        NOT NULL DEFAULT 0,
    CHECK (end_date IS NULL OR start_date IS NULL OR end_date >= start_date)
);
CREATE INDEX ix_research_pi ON research_projects (pi_user_id);

CREATE TABLE research_collaborators (
    id             uuid PRIMARY KEY,
    project_id     uuid          NOT NULL REFERENCES research_projects(id) ON DELETE CASCADE,
    user_id        uuid          REFERENCES users(id),
    external_name  varchar(200),
    affiliation    varchar(200),
    role           varchar(30)   NOT NULL DEFAULT 'CO_INVESTIGATOR', -- CO_INVESTIGATOR | RESEARCH_SCHOLAR | STUDENT | EXTERNAL
    CHECK (user_id IS NOT NULL OR external_name IS NOT NULL)
);
CREATE UNIQUE INDEX ux_research_collaborator_user ON research_collaborators (project_id, user_id) WHERE user_id IS NOT NULL;

CREATE TABLE research_publications (
    id             uuid PRIMARY KEY,
    project_id     uuid          REFERENCES research_projects(id),
    owner_user_id  uuid          NOT NULL REFERENCES users(id),
    department_id  uuid          REFERENCES departments(id),
    pub_type       varchar(20)   NOT NULL, -- JOURNAL | CONFERENCE | BOOK | BOOK_CHAPTER | PATENT
    title          varchar(400)  NOT NULL,
    authors        varchar(1000) NOT NULL,
    venue          varchar(300),
    pub_year       int           NOT NULL CHECK (pub_year BETWEEN 1950 AND 2100),
    doi            varchar(200),
    url            varchar(1000),
    indexed_in     varchar(100),
    created_at     timestamptz   NOT NULL,
    updated_at     timestamptz   NOT NULL
);
CREATE UNIQUE INDEX ux_publication_doi ON research_publications (lower(doi)) WHERE doi IS NOT NULL;
CREATE INDEX ix_publications_owner ON research_publications (owner_user_id, pub_year DESC);

-- ---------------------------------------------------------------- placements and internships
CREATE TABLE companies (
    id             uuid PRIMARY KEY,
    name           varchar(200)  NOT NULL UNIQUE,
    sector         varchar(100),
    website        varchar(300),
    contact_name   varchar(200),
    contact_email  varchar(254),
    contact_phone  varchar(32),
    notes          varchar(2000),
    created_at     timestamptz   NOT NULL,
    updated_at     timestamptz   NOT NULL
);

CREATE TABLE placement_drives (
    id                    uuid PRIMARY KEY,
    company_id            uuid          NOT NULL REFERENCES companies(id),
    kind                  varchar(20)   NOT NULL DEFAULT 'PLACEMENT', -- PLACEMENT | INTERNSHIP
    title                 varchar(300)  NOT NULL,
    role_title            varchar(200)  NOT NULL,
    description           varchar(8000),
    location              varchar(200),
    package_amount        numeric(14,2), -- annual CTC for placements, monthly stipend for internships
    currency              varchar(3)    NOT NULL DEFAULT 'INR',
    min_cgpa              numeric(4,2),
    max_backlogs          int,
    graduating_year       int,
    application_deadline  timestamptz   NOT NULL,
    drive_date            date,
    status                varchar(20)   NOT NULL DEFAULT 'DRAFT', -- DRAFT | OPEN | CLOSED | COMPLETED | CANCELLED
    created_by            uuid          REFERENCES users(id),
    created_at            timestamptz   NOT NULL,
    updated_at            timestamptz   NOT NULL,
    version               bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_drives_status ON placement_drives (status, application_deadline);

CREATE TABLE placement_drive_programs (
    drive_id    uuid NOT NULL REFERENCES placement_drives(id) ON DELETE CASCADE,
    program_id  uuid NOT NULL REFERENCES programs(id),
    PRIMARY KEY (drive_id, program_id)
);

CREATE TABLE job_applications (
    id              uuid PRIMARY KEY,
    drive_id        uuid          NOT NULL REFERENCES placement_drives(id),
    student_id      uuid          NOT NULL REFERENCES students(id),
    status          varchar(20)   NOT NULL DEFAULT 'APPLIED', -- APPLIED | SHORTLISTED | REJECTED | SELECTED | WITHDRAWN
    cgpa_at_apply   numeric(4,2),
    backlogs_at_apply int         NOT NULL DEFAULT 0,
    round_note      varchar(1000),
    applied_at      timestamptz   NOT NULL,
    updated_at      timestamptz   NOT NULL,
    version         bigint        NOT NULL DEFAULT 0,
    UNIQUE (drive_id, student_id)
);
CREATE INDEX ix_applications_student ON job_applications (student_id);

CREATE TABLE job_offers (
    id              uuid PRIMARY KEY,
    application_id  uuid          NOT NULL UNIQUE REFERENCES job_applications(id),
    student_id      uuid          NOT NULL REFERENCES students(id),
    kind            varchar(20)   NOT NULL,
    package_amount  numeric(14,2),
    currency        varchar(3)    NOT NULL DEFAULT 'INR',
    joining_date    date,
    end_date        date,          -- internships
    status          varchar(20)   NOT NULL DEFAULT 'OFFERED', -- OFFERED | ACCEPTED | DECLINED | REVOKED
    responded_at    timestamptz,
    created_by      uuid          REFERENCES users(id),
    created_at      timestamptz   NOT NULL,
    updated_at      timestamptz   NOT NULL
);
-- One accepted full-time offer per student (internships are not limited).
CREATE UNIQUE INDEX ux_one_accepted_placement ON job_offers (student_id) WHERE status = 'ACCEPTED' AND kind = 'PLACEMENT';

-- ---------------------------------------------------------------- quality: feedback and surveys
CREATE TABLE surveys (
    id                  uuid PRIMARY KEY,
    title               varchar(300)  NOT NULL,
    description         varchar(2000),
    kind                varchar(20)   NOT NULL, -- COURSE_FEEDBACK | GENERAL
    audience            varchar(20)   NOT NULL DEFAULT 'STUDENTS', -- STUDENTS | STAFF | ALL
    term_id             uuid          REFERENCES terms(id),
    department_id       uuid          REFERENCES departments(id),
    anonymous           boolean       NOT NULL DEFAULT true,
    min_responses       int           NOT NULL DEFAULT 5 CHECK (min_responses >= 1),
    opens_at            timestamptz   NOT NULL,
    closes_at           timestamptz   NOT NULL,
    status              varchar(20)   NOT NULL DEFAULT 'DRAFT', -- DRAFT | OPEN | CLOSED
    created_by          uuid          REFERENCES users(id),
    created_at          timestamptz   NOT NULL,
    updated_at          timestamptz   NOT NULL,
    version             bigint        NOT NULL DEFAULT 0,
    CHECK (closes_at > opens_at),
    CHECK (kind <> 'COURSE_FEEDBACK' OR term_id IS NOT NULL)
);

CREATE TABLE survey_questions (
    id         uuid PRIMARY KEY,
    survey_id  uuid          NOT NULL REFERENCES surveys(id) ON DELETE CASCADE,
    seq        int           NOT NULL,
    text       varchar(500)  NOT NULL,
    qtype      varchar(20)   NOT NULL, -- RATING | TEXT | CHOICE
    options    varchar(1000),           -- CHOICE: options separated by |
    required   boolean       NOT NULL DEFAULT true,
    UNIQUE (survey_id, seq)
);

-- Who has answered (to stop double answers) is kept apart from what they answered, so anonymous answers
-- cannot be traced back. For course feedback there is one participation per class.
CREATE TABLE survey_participation (
    survey_id     uuid         NOT NULL REFERENCES surveys(id),
    user_id       uuid         NOT NULL REFERENCES users(id),
    offering_key  uuid         NOT NULL, -- the class (course offering) for course feedback; the survey id otherwise
    submitted_at  date         NOT NULL, -- date only, so it cannot be matched to a response timestamp
    PRIMARY KEY (survey_id, user_id, offering_key)
);

CREATE TABLE survey_responses (
    id           uuid PRIMARY KEY,
    survey_id    uuid         NOT NULL REFERENCES surveys(id),
    offering_id  uuid         REFERENCES course_offerings(id),
    respondent   uuid         REFERENCES users(id), -- NULL for anonymous surveys
    created_on   date         NOT NULL
);
CREATE INDEX ix_survey_responses ON survey_responses (survey_id, offering_id);

CREATE TABLE survey_answers (
    response_id  uuid          NOT NULL REFERENCES survey_responses(id) ON DELETE CASCADE,
    question_id  uuid          NOT NULL REFERENCES survey_questions(id),
    rating       int           CHECK (rating IS NULL OR rating BETWEEN 1 AND 5),
    choice       varchar(200),
    text         varchar(4000),
    PRIMARY KEY (response_id, question_id)
);

-- ---------------------------------------------------------------- quality: accreditation evidence
CREATE TABLE accreditation_evidence (
    id              uuid PRIMARY KEY,
    framework       varchar(30)   NOT NULL, -- NAAC | NBA | NIRF | ISO | OTHER
    criterion       varchar(50)   NOT NULL,
    title           varchar(300)  NOT NULL,
    description     varchar(4000),
    academic_year   varchar(20),
    department_id   uuid          REFERENCES departments(id),
    status          varchar(20)   NOT NULL DEFAULT 'DRAFT', -- DRAFT | READY | SUBMITTED
    created_by      uuid          NOT NULL REFERENCES users(id),
    created_at      timestamptz   NOT NULL,
    updated_at      timestamptz   NOT NULL,
    version         bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_accreditation_framework ON accreditation_evidence (framework, criterion);

-- ---------------------------------------------------------------- approval routes
DO $$
DECLARE ethics uuid := gen_random_uuid(); tc uuid := gen_random_uuid();
BEGIN
  INSERT INTO workflow_templates (id, request_type, name, template_version, active, required_attachments, description, created_at, updated_at) VALUES
  (ethics, 'RESEARCH_ETHICS', 'Research ethics approval', 1, true, 0, 'Research coordinator review, then principal; the protocol is attached to the project', now(), now()),
  (tc, 'TRANSFER_CERTIFICATE', 'Transfer certificate', 1, true, 0, 'Office checks records and dues, then principal approves', now(), now());
  INSERT INTO workflow_template_stages (id, template_id, seq, name, approver_role, approver_scope, quorum, due_hours, escalate_to_role, min_amount) VALUES
  (gen_random_uuid(), ethics, 1, 'Research committee review', 'QUALITY_COORDINATOR', 'COLLEGE', 1, 120, 'PRINCIPAL', NULL),
  (gen_random_uuid(), ethics, 2, 'Principal approval', 'PRINCIPAL', 'COLLEGE', 1, 120, NULL, NULL),
  (gen_random_uuid(), tc, 1, 'Office verification', 'OFFICE_STAFF', 'COLLEGE', 1, 48, 'PRINCIPAL', NULL),
  (gen_random_uuid(), tc, 2, 'Principal approval', 'PRINCIPAL', 'COLLEGE', 1, 72, NULL, NULL);
END $$;

-- Counsellor: the only role that reads confidential counselling notes written by others (PLAN.md section 5).
INSERT INTO roles (id, code, name, description, department_scoped, privileged, created_at, updated_at) VALUES
('00000000-0000-0000-0000-000000000020', 'COUNSELLOR', 'Student Counsellor', 'Confidential counselling and student wellbeing', false, false, now(), now());
INSERT INTO role_permissions (role_id, permission_key)
SELECT '00000000-0000-0000-0000-000000000020', p FROM unnest(ARRAY['mentoring.confidential', 'mentoring.manage', 'students.view',
  'appointments.host', 'appointments.book', 'leave.request', 'requests.create']) AS p;

-- Office staff and the research/quality coordinator decide stages of the new routes.
INSERT INTO role_permissions (role_id, permission_key)
SELECT r.id, 'approvals.decide' FROM roles r WHERE r.code IN ('OFFICE_STAFF', 'QUALITY_COORDINATOR')
ON CONFLICT DO NOTHING;
