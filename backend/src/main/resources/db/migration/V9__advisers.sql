-- Faculty adviser (mentor) allocation. Used by student-permission approvals (ADVISER stage scope) and student
-- record visibility; the mentoring module (phase 5) adds meetings and confidential counselling on top.
CREATE TABLE adviser_assignments (
    id           uuid PRIMARY KEY,
    student_id   uuid        NOT NULL REFERENCES students(id),
    staff_id     uuid        NOT NULL REFERENCES staff(id),
    from_date    date        NOT NULL,
    to_date      date,
    active       boolean     NOT NULL DEFAULT true,
    assigned_by  uuid        REFERENCES users(id),
    created_at   timestamptz NOT NULL
);
CREATE UNIQUE INDEX ux_adviser_active_student ON adviser_assignments (student_id) WHERE active;
CREATE INDEX ix_adviser_staff ON adviser_assignments (staff_id) WHERE active;
