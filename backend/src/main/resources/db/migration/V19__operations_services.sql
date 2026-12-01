-- Phase 5 (Track B): hostel, payroll, procurement and assets, student services, visitors and gate passes, alumni.

-- ---------------------------------------------------------------- hostel
CREATE TABLE hostel_blocks (
    id              uuid PRIMARY KEY,
    name            varchar(100)  NOT NULL UNIQUE,
    gender          varchar(10)   NOT NULL DEFAULT 'MIXED', -- MALE | FEMALE | MIXED
    warden_user_id  uuid          REFERENCES users(id),
    fee_amount      numeric(10,2) CHECK (fee_amount IS NULL OR fee_amount >= 0), -- per semester
    active          boolean       NOT NULL DEFAULT true,
    created_at      timestamptz   NOT NULL
);

CREATE TABLE hostel_rooms (
    id          uuid PRIMARY KEY,
    block_id    uuid          NOT NULL REFERENCES hostel_blocks(id),
    room_no     varchar(20)   NOT NULL,
    floor       int,
    capacity    int           NOT NULL CHECK (capacity > 0),
    status      varchar(20)   NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | MAINTENANCE | CLOSED
    created_at  timestamptz   NOT NULL,
    UNIQUE (block_id, room_no)
);

CREATE TABLE hostel_allocations (
    id                 uuid PRIMARY KEY,
    room_id            uuid          NOT NULL REFERENCES hostel_rooms(id),
    student_id         uuid          NOT NULL REFERENCES students(id),
    from_date          date          NOT NULL,
    to_date            date,
    status             varchar(20)   NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | ENDED
    fee_obligation_id  uuid          REFERENCES fee_obligations(id),
    allocated_by       uuid          REFERENCES users(id),
    created_at         timestamptz   NOT NULL
);
CREATE UNIQUE INDEX ux_hostel_one_active ON hostel_allocations (student_id) WHERE status = 'ACTIVE';
CREATE INDEX ix_hostel_room_active ON hostel_allocations (room_id) WHERE status = 'ACTIVE';

CREATE TABLE hostel_maintenance (
    id           uuid PRIMARY KEY,
    room_id      uuid          NOT NULL REFERENCES hostel_rooms(id),
    reported_by  uuid          NOT NULL REFERENCES users(id),
    description  varchar(2000) NOT NULL,
    status       varchar(20)   NOT NULL DEFAULT 'OPEN', -- OPEN | IN_PROGRESS | RESOLVED
    resolution   varchar(1000),
    created_at   timestamptz   NOT NULL,
    resolved_at  timestamptz
);

-- ---------------------------------------------------------------- payroll
-- Salary structures are effective-dated history; a pay run is approved (PAYROLL_RUN) before payslips are visible.
CREATE TABLE salary_structures (
    id                uuid PRIMARY KEY,
    staff_id          uuid          NOT NULL REFERENCES staff(id),
    effective_from    date          NOT NULL,
    basic             numeric(12,2) NOT NULL CHECK (basic >= 0),
    hra               numeric(12,2) NOT NULL DEFAULT 0 CHECK (hra >= 0),
    da                numeric(12,2) NOT NULL DEFAULT 0 CHECK (da >= 0),
    other_allowances  numeric(12,2) NOT NULL DEFAULT 0 CHECK (other_allowances >= 0),
    pf_percent        numeric(5,2)  NOT NULL DEFAULT 12 CHECK (pf_percent BETWEEN 0 AND 100),
    professional_tax  numeric(10,2) NOT NULL DEFAULT 0 CHECK (professional_tax >= 0),
    tds_percent       numeric(5,2)  NOT NULL DEFAULT 0 CHECK (tds_percent BETWEEN 0 AND 100),
    created_by        uuid          REFERENCES users(id),
    created_at        timestamptz   NOT NULL,
    UNIQUE (staff_id, effective_from)
);

CREATE TABLE payroll_runs (
    id                   uuid PRIMARY KEY,
    period               varchar(7)    NOT NULL UNIQUE, -- YYYY-MM
    status               varchar(20)   NOT NULL DEFAULT 'DRAFT', -- DRAFT | IN_APPROVAL | APPROVED | PAID | CANCELLED
    total_gross          numeric(14,2) NOT NULL DEFAULT 0,
    total_net            numeric(14,2) NOT NULL DEFAULT 0,
    staff_count          int           NOT NULL DEFAULT 0,
    approval_request_id  uuid          REFERENCES approval_requests(id),
    prepared_by          uuid          NOT NULL REFERENCES users(id),
    paid_on              date,
    payment_reference    varchar(100),
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL DEFAULT 0
);

CREATE TABLE payslips (
    id                uuid PRIMARY KEY,
    run_id            uuid          NOT NULL REFERENCES payroll_runs(id) ON DELETE CASCADE,
    staff_id          uuid          NOT NULL REFERENCES staff(id),
    days_in_month     int           NOT NULL,
    lop_days          numeric(5,1)  NOT NULL DEFAULT 0,
    basic             numeric(12,2) NOT NULL,
    hra               numeric(12,2) NOT NULL,
    da                numeric(12,2) NOT NULL,
    other_allowances  numeric(12,2) NOT NULL,
    gross             numeric(12,2) NOT NULL,
    lop_deduction     numeric(12,2) NOT NULL,
    pf                numeric(12,2) NOT NULL,
    professional_tax  numeric(12,2) NOT NULL,
    tds               numeric(12,2) NOT NULL,
    net               numeric(12,2) NOT NULL,
    UNIQUE (run_id, staff_id)
);

-- ---------------------------------------------------------------- procurement and assets
CREATE TABLE vendors (
    id          uuid PRIMARY KEY,
    name        varchar(200)  NOT NULL UNIQUE,
    gstin       varchar(20),
    contact     varchar(200),
    email       varchar(254),
    phone       varchar(32),
    active      boolean       NOT NULL DEFAULT true,
    created_at  timestamptz   NOT NULL
);

CREATE TABLE purchase_requests (
    id                   uuid PRIMARY KEY,
    request_no           varchar(30)   NOT NULL UNIQUE,
    title                varchar(300)  NOT NULL,
    justification        varchar(2000) NOT NULL,
    department_id        uuid          REFERENCES departments(id),
    requested_by         uuid          NOT NULL REFERENCES users(id),
    total_estimate       numeric(14,2) NOT NULL CHECK (total_estimate >= 0),
    status               varchar(20)   NOT NULL DEFAULT 'IN_APPROVAL', -- IN_APPROVAL | RETURNED | APPROVED | REJECTED | ORDERED | RECEIVED | CANCELLED
    approval_request_id  uuid          REFERENCES approval_requests(id),
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL DEFAULT 0
);

CREATE TABLE purchase_request_items (
    id                uuid PRIMARY KEY,
    request_id        uuid          NOT NULL REFERENCES purchase_requests(id) ON DELETE CASCADE,
    seq               int           NOT NULL,
    description       varchar(300)  NOT NULL,
    quantity          numeric(10,2) NOT NULL CHECK (quantity > 0),
    unit              varchar(20)   NOT NULL DEFAULT 'nos',
    est_unit_price    numeric(12,2) NOT NULL CHECK (est_unit_price >= 0),
    item_type         varchar(20)   NOT NULL DEFAULT 'CONSUMABLE', -- CONSUMABLE | ASSET
    received_qty      numeric(10,2) NOT NULL DEFAULT 0,
    UNIQUE (request_id, seq)
);

CREATE TABLE vendor_quotes (
    id           uuid PRIMARY KEY,
    request_id   uuid          NOT NULL REFERENCES purchase_requests(id),
    vendor_id    uuid          NOT NULL REFERENCES vendors(id),
    amount       numeric(14,2) NOT NULL CHECK (amount > 0),
    valid_until  date,
    notes        varchar(1000),
    created_at   timestamptz   NOT NULL,
    UNIQUE (request_id, vendor_id)
);

CREATE TABLE purchase_orders (
    id           uuid PRIMARY KEY,
    po_no        varchar(30)   NOT NULL UNIQUE,
    request_id   uuid          NOT NULL UNIQUE REFERENCES purchase_requests(id),
    vendor_id    uuid          NOT NULL REFERENCES vendors(id),
    quote_id     uuid          REFERENCES vendor_quotes(id),
    amount       numeric(14,2) NOT NULL CHECK (amount > 0),
    status       varchar(20)   NOT NULL DEFAULT 'ISSUED', -- ISSUED | PARTIALLY_RECEIVED | RECEIVED | CANCELLED
    paid_amount  numeric(14,2) NOT NULL DEFAULT 0,
    issued_by    uuid          NOT NULL REFERENCES users(id),
    issued_at    timestamptz   NOT NULL
);

CREATE TABLE goods_receipts (
    id           uuid PRIMARY KEY,
    po_id        uuid          NOT NULL REFERENCES purchase_orders(id),
    received_on  date          NOT NULL,
    notes        varchar(1000),
    received_by  uuid          NOT NULL REFERENCES users(id),
    created_at   timestamptz   NOT NULL
);

CREATE TABLE goods_receipt_lines (
    receipt_id  uuid          NOT NULL REFERENCES goods_receipts(id) ON DELETE CASCADE,
    item_id     uuid          NOT NULL REFERENCES purchase_request_items(id),
    quantity    numeric(10,2) NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (receipt_id, item_id)
);

-- Payment to the vendor is recorded separately from ordering and receipt, and only after goods are received.
CREATE TABLE vendor_payments (
    id           uuid PRIMARY KEY,
    po_id        uuid          NOT NULL REFERENCES purchase_orders(id),
    amount       numeric(14,2) NOT NULL CHECK (amount > 0),
    paid_on      date          NOT NULL,
    reference    varchar(100)  NOT NULL,
    recorded_by  uuid          NOT NULL REFERENCES users(id),
    created_at   timestamptz   NOT NULL
);

CREATE TABLE stock_items (
    id             uuid PRIMARY KEY,
    name           varchar(200)  NOT NULL UNIQUE,
    unit           varchar(20)   NOT NULL DEFAULT 'nos',
    quantity       numeric(12,2) NOT NULL DEFAULT 0 CHECK (quantity >= 0),
    reorder_level  numeric(12,2) NOT NULL DEFAULT 0,
    created_at     timestamptz   NOT NULL,
    updated_at     timestamptz   NOT NULL
);

CREATE TABLE stock_movements (
    id          uuid PRIMARY KEY,
    item_id     uuid          NOT NULL REFERENCES stock_items(id),
    quantity    numeric(12,2) NOT NULL CHECK (quantity <> 0), -- + in, - out
    reason      varchar(30)   NOT NULL, -- RECEIPT | ISSUE | ADJUSTMENT
    reference   varchar(200),
    created_by  uuid          REFERENCES users(id),
    created_at  timestamptz   NOT NULL
);

CREATE TABLE assets (
    id                 uuid PRIMARY KEY,
    tag                varchar(40)   NOT NULL UNIQUE,
    name               varchar(300)  NOT NULL,
    category           varchar(50),
    department_id      uuid          REFERENCES departments(id),
    location           varchar(200),
    custodian_user_id  uuid          REFERENCES users(id),
    purchase_date      date,
    cost               numeric(14,2),
    po_id              uuid          REFERENCES purchase_orders(id),
    status             varchar(20)   NOT NULL DEFAULT 'IN_USE', -- IN_USE | IN_STORE | IN_REPAIR | DISPOSED
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL
);

CREATE TABLE asset_events (
    id          uuid PRIMARY KEY,
    asset_id    uuid          NOT NULL REFERENCES assets(id),
    kind        varchar(20)   NOT NULL, -- ACQUIRED | MOVED | REPAIR | RETURNED | DISPOSED
    note        varchar(1000),
    cost        numeric(12,2),
    created_by  uuid          REFERENCES users(id),
    created_at  timestamptz   NOT NULL
);

-- ---------------------------------------------------------------- student services
CREATE TABLE support_tickets (
    id           uuid PRIMARY KEY,
    ticket_no    varchar(30)   NOT NULL UNIQUE,
    raised_by    uuid          NOT NULL REFERENCES users(id),
    category     varchar(20)   NOT NULL, -- IT | FACILITIES | ACADEMIC | FEES | HOSTEL | TRANSPORT | OTHER
    priority     varchar(10)   NOT NULL DEFAULT 'NORMAL', -- LOW | NORMAL | HIGH
    subject      varchar(300)  NOT NULL,
    description  varchar(4000) NOT NULL,
    status       varchar(20)   NOT NULL DEFAULT 'OPEN', -- OPEN | IN_PROGRESS | RESOLVED | CLOSED
    assigned_to  uuid          REFERENCES users(id),
    created_at   timestamptz   NOT NULL,
    updated_at   timestamptz   NOT NULL,
    resolved_at  timestamptz
);

CREATE TABLE ticket_comments (
    id          uuid PRIMARY KEY,
    ticket_id   uuid          NOT NULL REFERENCES support_tickets(id) ON DELETE CASCADE,
    author_id   uuid          NOT NULL REFERENCES users(id),
    body        varchar(4000) NOT NULL,
    internal    boolean       NOT NULL DEFAULT false,
    created_at  timestamptz   NOT NULL
);

-- Anonymous grievances keep the submitter so they can follow it, but handlers never see who it is.
CREATE TABLE grievances (
    id            uuid PRIMARY KEY,
    grievance_no  varchar(30)   NOT NULL UNIQUE,
    raised_by     uuid          NOT NULL REFERENCES users(id),
    anonymous     boolean       NOT NULL DEFAULT false,
    category      varchar(30)   NOT NULL, -- ACADEMIC | HARASSMENT | DISCRIMINATION | FACILITIES | ADMINISTRATION | OTHER
    subject       varchar(300)  NOT NULL,
    description   varchar(8000) NOT NULL,
    status        varchar(20)   NOT NULL DEFAULT 'SUBMITTED', -- SUBMITTED | UNDER_REVIEW | RESOLVED | REJECTED
    resolution    varchar(4000),
    handled_by    uuid          REFERENCES users(id),
    created_at    timestamptz   NOT NULL,
    updated_at    timestamptz   NOT NULL,
    resolved_at   timestamptz
);

CREATE TABLE lost_found_items (
    id            uuid PRIMARY KEY,
    kind          varchar(10)   NOT NULL, -- LOST | FOUND
    description   varchar(1000) NOT NULL,
    location      varchar(200),
    event_date    date          NOT NULL,
    reported_by   uuid          NOT NULL REFERENCES users(id),
    status        varchar(20)   NOT NULL DEFAULT 'OPEN', -- OPEN | RETURNED | CLOSED
    returned_to   varchar(200),
    handled_by    uuid          REFERENCES users(id),
    created_at    timestamptz   NOT NULL,
    updated_at    timestamptz   NOT NULL
);

CREATE TABLE disciplinary_records (
    id             uuid PRIMARY KEY,
    student_id     uuid          NOT NULL REFERENCES students(id),
    incident_date  date          NOT NULL,
    description    varchar(4000) NOT NULL,
    action         varchar(20)   NOT NULL, -- WARNING | FINE | SUSPENSION | OTHER
    action_detail  varchar(1000),
    status         varchar(20)   NOT NULL DEFAULT 'OPEN', -- OPEN | CLOSED
    recorded_by    uuid          NOT NULL REFERENCES users(id),
    created_at     timestamptz   NOT NULL,
    updated_at     timestamptz   NOT NULL
);
CREATE INDEX ix_disciplinary_student ON disciplinary_records (student_id);

CREATE TABLE student_clearances (
    id            uuid PRIMARY KEY,
    student_id    uuid          NOT NULL REFERENCES students(id),
    reason        varchar(30)   NOT NULL, -- GRADUATION | TRANSFER | WITHDRAWAL
    status        varchar(20)   NOT NULL DEFAULT 'IN_PROGRESS', -- IN_PROGRESS | CLEARED | CANCELLED
    created_at    timestamptz   NOT NULL,
    cleared_at    timestamptz
);
CREATE UNIQUE INDEX ux_student_clearance_open ON student_clearances (student_id) WHERE status = 'IN_PROGRESS';

-- ---------------------------------------------------------------- visitors and gate passes
CREATE TABLE visitors (
    id              uuid PRIMARY KEY,
    pass_no         varchar(30)   NOT NULL UNIQUE,
    name            varchar(200)  NOT NULL,
    phone           varchar(32),
    purpose         varchar(500)  NOT NULL,
    host_user_id    uuid          REFERENCES users(id),
    hostel_visit    boolean       NOT NULL DEFAULT false,
    expected_at     timestamptz,
    status          varchar(20)   NOT NULL, -- PENDING_APPROVAL | EXPECTED | CHECKED_IN | CHECKED_OUT | CANCELLED | DENIED
    badge_no        varchar(20),
    checked_in_at   timestamptz,
    checked_out_at  timestamptz,
    created_by      uuid          NOT NULL REFERENCES users(id),
    decided_by      uuid          REFERENCES users(id),
    created_at      timestamptz   NOT NULL
);
CREATE INDEX ix_visitors_expected ON visitors (expected_at);

CREATE TABLE gate_passes (
    id           uuid PRIMARY KEY,
    pass_no      varchar(30)   NOT NULL UNIQUE,
    student_id   uuid          NOT NULL REFERENCES students(id),
    reason       varchar(500)  NOT NULL,
    leave_at     timestamptz   NOT NULL,
    return_by    timestamptz   NOT NULL,
    status       varchar(20)   NOT NULL DEFAULT 'PENDING', -- PENDING | APPROVED | REJECTED | OUT | RETURNED | CANCELLED
    decided_by   uuid          REFERENCES users(id),
    decision_note varchar(500),
    exited_at    timestamptz,
    returned_at  timestamptz,
    late         boolean       NOT NULL DEFAULT false,
    created_at   timestamptz   NOT NULL,
    CHECK (return_by > leave_at)
);
CREATE INDEX ix_gate_passes_student ON gate_passes (student_id, created_at DESC);

-- ---------------------------------------------------------------- alumni
CREATE TABLE alumni_profiles (
    id                 uuid PRIMARY KEY,
    student_id         uuid          UNIQUE REFERENCES students(id),
    user_id            uuid          UNIQUE REFERENCES users(id),
    full_name          varchar(200)  NOT NULL,
    email              varchar(254)  NOT NULL,
    graduation_year    int           NOT NULL,
    program_id         uuid          REFERENCES programs(id),
    current_org        varchar(200),
    job_title          varchar(200),
    city               varchar(100),
    linkedin_url       varchar(300),
    consent_directory  boolean       NOT NULL DEFAULT false,
    consent_contact    boolean       NOT NULL DEFAULT false,
    mentor_available   boolean       NOT NULL DEFAULT false,
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL
);

CREATE TABLE alumni_events (
    id           uuid PRIMARY KEY,
    title        varchar(300)  NOT NULL,
    description  varchar(4000),
    venue        varchar(200),
    starts_at    timestamptz   NOT NULL,
    created_by   uuid          NOT NULL REFERENCES users(id),
    created_at   timestamptz   NOT NULL
);

CREATE TABLE alumni_event_rsvps (
    event_id    uuid          NOT NULL REFERENCES alumni_events(id) ON DELETE CASCADE,
    profile_id  uuid          NOT NULL REFERENCES alumni_profiles(id),
    status      varchar(10)   NOT NULL, -- GOING | NOT_GOING
    updated_at  timestamptz   NOT NULL,
    PRIMARY KEY (event_id, profile_id)
);

CREATE TABLE alumni_mentoring_requests (
    id          uuid PRIMARY KEY,
    profile_id  uuid          NOT NULL REFERENCES alumni_profiles(id),
    student_id  uuid          NOT NULL REFERENCES students(id),
    message     varchar(2000) NOT NULL,
    status      varchar(20)   NOT NULL DEFAULT 'PENDING', -- PENDING | ACCEPTED | DECLINED
    created_at  timestamptz   NOT NULL,
    updated_at  timestamptz   NOT NULL
);
CREATE UNIQUE INDEX ux_alumni_mentoring_open ON alumni_mentoring_requests (profile_id, student_id) WHERE status = 'PENDING';

-- ---------------------------------------------------------------- permissions and policies
INSERT INTO role_permissions (role_id, permission_key)
SELECT r.id, 'grievances.manage' FROM roles r WHERE r.code = 'PRINCIPAL' ON CONFLICT DO NOTHING;

INSERT INTO policy_settings (key, value, value_type, description, updated_at) VALUES
('hostel.visiting_from', '16:00', 'STRING', 'Hostel visiting hours start (local time)', now()),
('hostel.visiting_to', '19:00', 'STRING', 'Hostel visiting hours end (local time)', now()),
('gatepass.max_hours', '12', 'INT', 'Longest a gate pass may be for (hours)', now())
ON CONFLICT (key) DO NOTHING;
