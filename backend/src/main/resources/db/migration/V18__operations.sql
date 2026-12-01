-- Phase 4 (Track B): resource bookings, library, transport, activities. Money (library fines, transport fees) is
-- booked as fee obligations through finance.ModuleCharges.

INSERT INTO fee_heads (id, code, name, refundable, active, created_at) VALUES
  (gen_random_uuid(), 'LIBRARY_FINE', 'Library fine', false, true, now()),
  (gen_random_uuid(), 'TRANSPORT', 'Transport fee', true, true, now()),
  (gen_random_uuid(), 'HOSTEL', 'Hostel fee', true, true, now())
ON CONFLICT (code) DO NOTHING;

-- ---------------------------------------------------------------- resource bookings
CREATE TABLE bookable_resources (
    id                 uuid PRIMARY KEY,
    code               varchar(40)   NOT NULL UNIQUE,
    name               varchar(200)  NOT NULL,
    kind               varchar(20)   NOT NULL, -- ROOM | LAB | AUDITORIUM | SEMINAR_HALL | EQUIPMENT | SPORTS
    room_id            uuid          REFERENCES rooms(id),
    department_id      uuid          REFERENCES departments(id),
    capacity           int           CHECK (capacity IS NULL OR capacity > 0),
    requires_approval  boolean       NOT NULL DEFAULT true,
    max_hours          int           NOT NULL DEFAULT 8 CHECK (max_hours BETWEEN 1 AND 72),
    description        varchar(2000),
    active             boolean       NOT NULL DEFAULT true,
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL,
    version            bigint        NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_bookable_room ON bookable_resources (room_id) WHERE room_id IS NOT NULL;

-- Pending bookings hold the slot so two people cannot be approved for the same time.
CREATE TABLE resource_bookings (
    id                   uuid PRIMARY KEY,
    resource_id          uuid          NOT NULL REFERENCES bookable_resources(id),
    title                varchar(200)  NOT NULL,
    purpose              varchar(2000),
    starts_at            timestamptz   NOT NULL,
    ends_at              timestamptz   NOT NULL,
    attendees            int           CHECK (attendees IS NULL OR attendees > 0),
    status               varchar(20)   NOT NULL, -- PENDING | APPROVED | REJECTED | CANCELLED
    requested_by         uuid          NOT NULL REFERENCES users(id),
    approval_request_id  uuid          REFERENCES approval_requests(id),
    decision_note        varchar(1000),
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL,
    version              bigint        NOT NULL DEFAULT 0,
    CHECK (ends_at > starts_at),
    EXCLUDE USING gist (resource_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&) WHERE (status IN ('PENDING', 'APPROVED'))
);
CREATE INDEX ix_resource_bookings_user ON resource_bookings (requested_by, starts_at DESC);

-- ---------------------------------------------------------------- library
CREATE TABLE library_titles (
    id          uuid PRIMARY KEY,
    isbn        varchar(20),
    title       varchar(400)  NOT NULL,
    authors     varchar(400),
    publisher   varchar(200),
    pub_year    int,
    subject     varchar(200),
    created_at  timestamptz   NOT NULL,
    updated_at  timestamptz   NOT NULL
);
CREATE UNIQUE INDEX ux_library_isbn ON library_titles (isbn) WHERE isbn IS NOT NULL;
CREATE INDEX ix_library_titles_search ON library_titles (lower(title));

CREATE TABLE library_copies (
    id            uuid PRIMARY KEY,
    title_id      uuid          NOT NULL REFERENCES library_titles(id),
    accession_no  varchar(40)   NOT NULL UNIQUE,
    location      varchar(100),
    status        varchar(20)   NOT NULL DEFAULT 'AVAILABLE', -- AVAILABLE | ON_LOAN | ON_HOLD | LOST | WITHDRAWN
    created_at    timestamptz   NOT NULL,
    updated_at    timestamptz   NOT NULL,
    version       bigint        NOT NULL DEFAULT 0
);

CREATE TABLE library_loans (
    id                  uuid PRIMARY KEY,
    copy_id             uuid          NOT NULL REFERENCES library_copies(id),
    borrower_id         uuid          NOT NULL REFERENCES users(id),
    issued_at           timestamptz   NOT NULL,
    due_on              date          NOT NULL,
    returned_at         timestamptz,
    renewals            int           NOT NULL DEFAULT 0,
    fine_amount         numeric(10,2) NOT NULL DEFAULT 0,
    fine_obligation_id  uuid          REFERENCES fee_obligations(id),
    issued_by           uuid          REFERENCES users(id),
    returned_to         uuid          REFERENCES users(id),
    lost                boolean       NOT NULL DEFAULT false,
    version             bigint        NOT NULL DEFAULT 0
);
-- A copy has at most one open loan.
CREATE UNIQUE INDEX ux_library_open_loan ON library_loans (copy_id) WHERE returned_at IS NULL;
CREATE INDEX ix_library_loans_borrower ON library_loans (borrower_id) WHERE returned_at IS NULL;

CREATE TABLE library_reservations (
    id           uuid PRIMARY KEY,
    title_id     uuid          NOT NULL REFERENCES library_titles(id),
    user_id      uuid          NOT NULL REFERENCES users(id),
    status       varchar(20)   NOT NULL DEFAULT 'WAITING', -- WAITING | READY | FULFILLED | CANCELLED | EXPIRED
    copy_id      uuid          REFERENCES library_copies(id),
    ready_until  date,
    created_at   timestamptz   NOT NULL,
    updated_at   timestamptz   NOT NULL
);
CREATE UNIQUE INDEX ux_library_reservation_open ON library_reservations (title_id, user_id) WHERE status IN ('WAITING', 'READY');

-- ---------------------------------------------------------------- transport
CREATE TABLE vehicles (
    id                uuid PRIMARY KEY,
    reg_no            varchar(20)   NOT NULL UNIQUE,
    kind              varchar(20)   NOT NULL DEFAULT 'BUS', -- BUS | MINIBUS | VAN | CAR
    make_model        varchar(100),
    capacity          int           NOT NULL CHECK (capacity > 0),
    status            varchar(20)   NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | MAINTENANCE | RETIRED
    insurance_expiry  date,
    fitness_expiry    date,
    permit_expiry     date,
    pollution_expiry  date,
    created_at        timestamptz   NOT NULL,
    updated_at        timestamptz   NOT NULL,
    version           bigint        NOT NULL DEFAULT 0
);

CREATE TABLE transport_drivers (
    id              uuid PRIMARY KEY,
    user_id         uuid          NOT NULL UNIQUE REFERENCES users(id),
    licence_no      varchar(40)   NOT NULL UNIQUE,
    licence_expiry  date          NOT NULL,
    phone           varchar(32),
    active          boolean       NOT NULL DEFAULT true,
    created_at      timestamptz   NOT NULL
);

CREATE TABLE transport_routes (
    id          uuid PRIMARY KEY,
    code        varchar(20)   NOT NULL UNIQUE,
    name        varchar(200)  NOT NULL,
    vehicle_id  uuid          REFERENCES vehicles(id),
    driver_id   uuid          REFERENCES transport_drivers(id),
    fee_amount  numeric(10,2) CHECK (fee_amount IS NULL OR fee_amount >= 0), -- per semester
    active      boolean       NOT NULL DEFAULT true,
    created_at  timestamptz   NOT NULL,
    updated_at  timestamptz   NOT NULL,
    version     bigint        NOT NULL DEFAULT 0
);

CREATE TABLE route_stops (
    id           uuid PRIMARY KEY,
    route_id     uuid          NOT NULL REFERENCES transport_routes(id) ON DELETE CASCADE,
    seq          int           NOT NULL,
    name         varchar(200)  NOT NULL,
    pickup_time  time,
    drop_time    time,
    latitude     numeric(9,6),
    longitude    numeric(9,6),
    UNIQUE (route_id, seq)
);

CREATE TABLE transport_allocations (
    id                 uuid PRIMARY KEY,
    route_id           uuid          NOT NULL REFERENCES transport_routes(id),
    stop_id            uuid          NOT NULL REFERENCES route_stops(id),
    user_id            uuid          NOT NULL REFERENCES users(id),
    student_id         uuid          REFERENCES students(id),
    from_date          date          NOT NULL,
    to_date            date,
    status             varchar(20)   NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | ENDED
    fee_obligation_id  uuid          REFERENCES fee_obligations(id),
    allocated_by       uuid          REFERENCES users(id),
    created_at         timestamptz   NOT NULL
);
CREATE UNIQUE INDEX ux_transport_one_active ON transport_allocations (user_id) WHERE status = 'ACTIVE';
CREATE INDEX ix_transport_route_active ON transport_allocations (route_id) WHERE status = 'ACTIVE';

CREATE TABLE transport_trips (
    id            uuid PRIMARY KEY,
    route_id      uuid          NOT NULL REFERENCES transport_routes(id),
    trip_date     date          NOT NULL,
    direction     varchar(10)   NOT NULL, -- PICKUP | DROP
    status        varchar(20)   NOT NULL DEFAULT 'SCHEDULED', -- SCHEDULED | STARTED | COMPLETED | CANCELLED
    driver_id     uuid          REFERENCES transport_drivers(id),
    started_at    timestamptz,
    completed_at  timestamptz,
    note          varchar(500),
    UNIQUE (route_id, trip_date, direction)
);

-- Positions are simulated in the demo and must say so; a real tracker integration replaces the source.
CREATE TABLE trip_positions (
    id           uuid PRIMARY KEY,
    trip_id      uuid          NOT NULL REFERENCES transport_trips(id) ON DELETE CASCADE,
    latitude     numeric(9,6)  NOT NULL,
    longitude    numeric(9,6)  NOT NULL,
    simulated    boolean       NOT NULL,
    recorded_at  timestamptz   NOT NULL
);
CREATE INDEX ix_trip_positions ON trip_positions (trip_id, recorded_at DESC);

CREATE TABLE vehicle_maintenance (
    id           uuid PRIMARY KEY,
    vehicle_id   uuid          NOT NULL REFERENCES vehicles(id),
    service_date date          NOT NULL,
    kind         varchar(30)   NOT NULL, -- SERVICE | REPAIR | INSPECTION | TYRES | OTHER
    description  varchar(1000),
    cost         numeric(12,2) CHECK (cost IS NULL OR cost >= 0),
    next_due     date,
    recorded_by  uuid          REFERENCES users(id),
    created_at   timestamptz   NOT NULL
);

-- ---------------------------------------------------------------- activities
CREATE TABLE clubs (
    id                   uuid PRIMARY KEY,
    name                 varchar(200)  NOT NULL UNIQUE,
    kind                 varchar(20)   NOT NULL DEFAULT 'CLUB', -- CLUB | SPORT | CULTURAL | SOCIAL
    description          varchar(2000),
    coordinator_user_id  uuid          REFERENCES users(id),
    max_members          int           CHECK (max_members IS NULL OR max_members > 0),
    active               boolean       NOT NULL DEFAULT true,
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL
);

CREATE TABLE club_members (
    id          uuid PRIMARY KEY,
    club_id     uuid          NOT NULL REFERENCES clubs(id),
    student_id  uuid          NOT NULL REFERENCES students(id),
    role        varchar(20)   NOT NULL DEFAULT 'MEMBER', -- MEMBER | LEAD
    status      varchar(20)   NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | LEFT
    joined_on   date          NOT NULL,
    left_on     date
);
CREATE UNIQUE INDEX ux_club_member_active ON club_members (club_id, student_id) WHERE status = 'ACTIVE';

CREATE TABLE activity_events (
    id                     uuid PRIMARY KEY,
    club_id                uuid          REFERENCES clubs(id),
    title                  varchar(300)  NOT NULL,
    kind                   varchar(20)   NOT NULL DEFAULT 'EVENT', -- EVENT | COMPETITION | WORKSHOP | MATCH | PERFORMANCE
    description            varchar(4000),
    venue                  varchar(200),
    starts_at              timestamptz   NOT NULL,
    ends_at                timestamptz   NOT NULL,
    capacity               int           CHECK (capacity IS NULL OR capacity > 0),
    registration_deadline  timestamptz,
    status                 varchar(20)   NOT NULL DEFAULT 'OPEN', -- OPEN | CLOSED | COMPLETED | CANCELLED
    created_by             uuid          NOT NULL REFERENCES users(id),
    created_at             timestamptz   NOT NULL,
    updated_at             timestamptz   NOT NULL,
    version                bigint        NOT NULL DEFAULT 0,
    CHECK (ends_at > starts_at)
);

CREATE TABLE activity_registrations (
    id                uuid PRIMARY KEY,
    event_id          uuid          NOT NULL REFERENCES activity_events(id),
    student_id        uuid          NOT NULL REFERENCES students(id),
    status            varchar(20)   NOT NULL, -- REGISTERED | WAITLISTED | CANCELLED | ATTENDED | ABSENT
    registered_at     timestamptz   NOT NULL,
    certificate_no    varchar(40)   UNIQUE,
    certificate_code  varchar(20)   UNIQUE,
    updated_at        timestamptz   NOT NULL
);
CREATE UNIQUE INDEX ux_activity_registration ON activity_registrations (event_id, student_id) WHERE status <> 'CANCELLED';
CREATE INDEX ix_activity_registrations_student ON activity_registrations (student_id);

-- Library and transport policies (editable under Administration → Policy settings).
INSERT INTO policy_settings (key, value, value_type, description, updated_at) VALUES
('library.student_loan_limit', '3', 'INT', 'Books a student may have on loan at once', now()),
('library.staff_loan_limit', '6', 'INT', 'Books a staff member may have on loan at once', now()),
('library.student_loan_days', '14', 'INT', 'Loan period for students (days)', now()),
('library.staff_loan_days', '30', 'INT', 'Loan period for staff (days)', now()),
('library.max_renewals', '2', 'INT', 'Renewals allowed per loan (none while another reader is waiting)', now()),
('library.fine_per_day', '2.00', 'DECIMAL', 'Overdue fine per day; students are charged through fees', now()),
('library.hold_days', '3', 'INT', 'Days a returned book is held for the next reader in the queue', now()),
('transport.expiry_warning_days', '30', 'INT', 'Days before a vehicle or licence document expires to start warning', now())
ON CONFLICT (key) DO NOTHING;
