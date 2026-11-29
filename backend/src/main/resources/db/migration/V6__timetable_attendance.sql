-- Phase 2: subjects and offerings (extended by curriculum in phase 3), timetable, class sessions, attendance.

CREATE TABLE subjects (
    id             uuid PRIMARY KEY,
    department_id  uuid         NOT NULL REFERENCES departments(id),
    code           varchar(32)  NOT NULL UNIQUE,
    name           varchar(200) NOT NULL,
    credits        numeric(4,1) NOT NULL DEFAULT 3,
    subject_type   varchar(20)  NOT NULL DEFAULT 'THEORY', -- THEORY | LAB | PROJECT | ELECTIVE
    weekly_hours   int          NOT NULL DEFAULT 3 CHECK (weekly_hours BETWEEN 0 AND 20),
    active         boolean      NOT NULL DEFAULT true,
    created_at     timestamptz  NOT NULL,
    updated_at     timestamptz  NOT NULL,
    version        bigint       NOT NULL DEFAULT 0
);

-- A subject taught to a section in a term by an assigned faculty member (faculty allocation).
CREATE TABLE course_offerings (
    id            uuid PRIMARY KEY,
    term_id       uuid        NOT NULL REFERENCES terms(id),
    subject_id    uuid        NOT NULL REFERENCES subjects(id),
    section_id    uuid        NOT NULL REFERENCES sections(id),
    staff_id      uuid        NOT NULL REFERENCES staff(id),
    elective      boolean     NOT NULL DEFAULT false,
    status        varchar(20) NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | CLOSED
    created_at    timestamptz NOT NULL,
    updated_at    timestamptz NOT NULL,
    version       bigint      NOT NULL DEFAULT 0,
    UNIQUE (term_id, subject_id, section_id)
);
CREATE INDEX ix_offerings_staff ON course_offerings (staff_id, term_id);

CREATE TABLE time_slots (
    id          uuid PRIMARY KEY,
    seq         int          NOT NULL UNIQUE,
    name        varchar(32)  NOT NULL,
    start_time  time         NOT NULL,
    end_time    time         NOT NULL,
    slot_type   varchar(10)  NOT NULL DEFAULT 'CLASS', -- CLASS | BREAK
    CHECK (end_time > start_time)
);

CREATE TABLE timetable_versions (
    id             uuid PRIMARY KEY,
    term_id        uuid        NOT NULL REFERENCES terms(id),
    section_id     uuid        NOT NULL REFERENCES sections(id),
    version_no     int         NOT NULL,
    status         varchar(20) NOT NULL DEFAULT 'DRAFT', -- DRAFT | PUBLISHED | ARCHIVED
    effective_from date        NOT NULL,
    published_at   timestamptz,
    published_by   uuid        REFERENCES users(id),
    note           varchar(500),
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    version        bigint      NOT NULL DEFAULT 0,
    UNIQUE (term_id, section_id, version_no)
);
CREATE UNIQUE INDEX ux_timetable_published ON timetable_versions (term_id, section_id) WHERE status = 'PUBLISHED';

CREATE TABLE timetable_entries (
    id            uuid PRIMARY KEY,
    version_id    uuid        NOT NULL REFERENCES timetable_versions(id) ON DELETE CASCADE,
    day_of_week   int         NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    slot_id       uuid        NOT NULL REFERENCES time_slots(id),
    offering_id   uuid        NOT NULL REFERENCES course_offerings(id),
    room_id       uuid        REFERENCES rooms(id),
    staff_id      uuid        NOT NULL REFERENCES staff(id),
    created_at    timestamptz NOT NULL,
    UNIQUE (version_id, day_of_week, slot_id)
);

-- Concrete class meetings generated from the published timetable.
CREATE TABLE teaching_sessions (
    id                  uuid PRIMARY KEY,
    offering_id         uuid         NOT NULL REFERENCES course_offerings(id),
    section_id          uuid         NOT NULL REFERENCES sections(id),
    session_date        date         NOT NULL,
    slot_id             uuid         NOT NULL REFERENCES time_slots(id),
    start_at            timestamptz  NOT NULL,
    end_at              timestamptz  NOT NULL,
    room_id             uuid         REFERENCES rooms(id),
    scheduled_staff_id  uuid         NOT NULL REFERENCES staff(id),
    assigned_staff_id   uuid         NOT NULL REFERENCES staff(id),
    status              varchar(20)  NOT NULL DEFAULT 'SCHEDULED', -- SCHEDULED | CONDUCTED | CANCELLED
    cancel_reason       varchar(500),
    attendance_status   varchar(20)  NOT NULL DEFAULT 'NOT_TAKEN', -- NOT_TAKEN | SUBMITTED | LOCKED
    submitted_at        timestamptz,
    submitted_by        uuid         REFERENCES users(id),
    locked_at           timestamptz,
    timetable_entry_id  uuid         REFERENCES timetable_entries(id) ON DELETE SET NULL,
    origin              varchar(20)  NOT NULL DEFAULT 'TIMETABLE', -- TIMETABLE | RESCHEDULED | EXTRA
    rescheduled_from    uuid         REFERENCES teaching_sessions(id),
    created_at          timestamptz  NOT NULL,
    updated_at          timestamptz  NOT NULL,
    version             bigint       NOT NULL DEFAULT 0,
    CHECK (end_at > start_at)
);
CREATE UNIQUE INDEX ux_sessions_offering_slot ON teaching_sessions (offering_id, session_date, slot_id) WHERE status <> 'CANCELLED';
CREATE INDEX ix_sessions_assigned ON teaching_sessions (assigned_staff_id, session_date);
CREATE INDEX ix_sessions_section_date ON teaching_sessions (section_id, session_date);
CREATE INDEX ix_sessions_date ON teaching_sessions (session_date, status);

CREATE TABLE session_swaps (
    id                uuid PRIMARY KEY,
    requester_staff_id uuid       NOT NULL REFERENCES staff(id),
    session_a_id      uuid        NOT NULL REFERENCES teaching_sessions(id),
    session_b_id      uuid        NOT NULL REFERENCES teaching_sessions(id),
    counterpart_staff_id uuid     NOT NULL REFERENCES staff(id),
    status            varchar(20) NOT NULL DEFAULT 'PENDING', -- PENDING | ACCEPTED | DECLINED | CANCELLED
    note              varchar(500),
    responded_at      timestamptz,
    created_at        timestamptz NOT NULL,
    version           bigint      NOT NULL DEFAULT 0
);

CREATE TABLE attendance_records (
    id              uuid PRIMARY KEY,
    session_id      uuid         NOT NULL REFERENCES teaching_sessions(id),
    student_id      uuid         NOT NULL REFERENCES students(id),
    status          varchar(10)  NOT NULL,  -- PRESENT | ABSENT | LATE | EXCUSED
    original_status varchar(10),
    remarks         varchar(300),
    marked_by       uuid         NOT NULL REFERENCES users(id),
    marked_at       timestamptz  NOT NULL,
    corrected_at    timestamptz,
    version         bigint       NOT NULL DEFAULT 0,
    UNIQUE (session_id, student_id)
);
CREATE INDEX ix_attendance_student ON attendance_records (student_id);

CREATE TABLE attendance_corrections (
    id                   uuid PRIMARY KEY,
    record_id            uuid         NOT NULL REFERENCES attendance_records(id),
    from_status          varchar(10)  NOT NULL,
    to_status            varchar(10)  NOT NULL,
    reason               varchar(1000) NOT NULL,
    requested_by         uuid         NOT NULL REFERENCES users(id),
    status               varchar(20)  NOT NULL DEFAULT 'PENDING', -- PENDING | APPROVED | REJECTED | CANCELLED
    approval_request_id  uuid         REFERENCES approval_requests(id),
    applied_at           timestamptz,
    created_at           timestamptz  NOT NULL
);
CREATE UNIQUE INDEX ux_correction_pending ON attendance_corrections (record_id) WHERE status = 'PENDING';

CREATE TABLE staff_attendance (
    id           uuid PRIMARY KEY,
    staff_id     uuid         NOT NULL REFERENCES staff(id),
    day          date         NOT NULL,
    status       varchar(20)  NOT NULL, -- PRESENT | ABSENT | LATE | HALF_DAY | ON_LEAVE | ON_DUTY
    check_in     time,
    check_out    time,
    source       varchar(20)  NOT NULL DEFAULT 'MANUAL', -- MANUAL | BIOMETRIC | LEAVE
    remarks      varchar(300),
    recorded_by  uuid         REFERENCES users(id),
    recorded_at  timestamptz  NOT NULL,
    version      bigint       NOT NULL DEFAULT 0,
    UNIQUE (staff_id, day)
);

-- Default bell schedule (editable).
INSERT INTO time_slots (id, seq, name, start_time, end_time, slot_type) VALUES
(gen_random_uuid(), 1, 'P1', '09:00', '09:50', 'CLASS'),
(gen_random_uuid(), 2, 'P2', '09:50', '10:40', 'CLASS'),
(gen_random_uuid(), 3, 'Break', '10:40', '11:00', 'BREAK'),
(gen_random_uuid(), 4, 'P3', '11:00', '11:50', 'CLASS'),
(gen_random_uuid(), 5, 'P4', '11:50', '12:40', 'CLASS'),
(gen_random_uuid(), 6, 'Lunch', '12:40', '13:30', 'BREAK'),
(gen_random_uuid(), 7, 'P5', '13:30', '14:20', 'CLASS'),
(gen_random_uuid(), 8, 'P6', '14:20', '15:10', 'CLASS'),
(gen_random_uuid(), 9, 'P7', '15:20', '16:10', 'CLASS');
