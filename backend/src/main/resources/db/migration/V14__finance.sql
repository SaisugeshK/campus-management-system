-- Phase 3: fees, payments, receipts, refunds and scholarships (PLAN.md 6.7).
-- Amounts are numeric with a currency code. The ledger is append-only: corrections are reversal entries. Payment
-- success comes only from a verified provider callback (or an accountant recording an offline payment), never from the
-- browser. Callbacks and initiations are idempotent.

CREATE TABLE fee_heads (
    id          uuid PRIMARY KEY,
    code        varchar(30)  NOT NULL UNIQUE,
    name        varchar(120) NOT NULL,
    refundable  boolean      NOT NULL DEFAULT false,
    active      boolean      NOT NULL DEFAULT true,
    created_at  timestamptz  NOT NULL
);

CREATE TABLE fee_plans (
    id                uuid PRIMARY KEY,
    name              varchar(200)  NOT NULL,
    academic_year_id  uuid          NOT NULL REFERENCES academic_years(id),
    program_id        uuid          REFERENCES programs(id),
    batch_id          uuid          REFERENCES batches(id),
    currency          varchar(3)    NOT NULL DEFAULT 'INR',
    status            varchar(20)   NOT NULL DEFAULT 'DRAFT', -- DRAFT | ACTIVE | ARCHIVED
    created_by        uuid          REFERENCES users(id),
    created_at        timestamptz   NOT NULL,
    updated_at        timestamptz   NOT NULL,
    version           bigint        NOT NULL DEFAULT 0
);

CREATE TABLE fee_plan_items (
    id              uuid PRIMARY KEY,
    plan_id         uuid           NOT NULL REFERENCES fee_plans(id) ON DELETE CASCADE,
    fee_head_id     uuid           NOT NULL REFERENCES fee_heads(id),
    installment_no  int            NOT NULL DEFAULT 1 CHECK (installment_no BETWEEN 1 AND 12),
    amount          numeric(12,2)  NOT NULL CHECK (amount > 0),
    due_date        date           NOT NULL,
    created_at      timestamptz    NOT NULL,
    UNIQUE (plan_id, fee_head_id, installment_no)
);

-- What a student owes. Generated from a plan exactly once per (student, plan item).
CREATE TABLE fee_obligations (
    id              uuid PRIMARY KEY,
    student_id      uuid           NOT NULL REFERENCES students(id),
    plan_id         uuid           REFERENCES fee_plans(id),
    plan_item_id    uuid           REFERENCES fee_plan_items(id),
    fee_head_id     uuid           NOT NULL REFERENCES fee_heads(id),
    description     varchar(300)   NOT NULL,
    amount          numeric(12,2)  NOT NULL CHECK (amount > 0),
    currency        varchar(3)     NOT NULL,
    due_date        date           NOT NULL,
    status          varchar(20)    NOT NULL DEFAULT 'OPEN', -- OPEN | PARTIAL | PAID | WAIVED | CANCELLED
    paid_amount     numeric(12,2)  NOT NULL DEFAULT 0,
    concession_amount numeric(12,2) NOT NULL DEFAULT 0,
    created_at      timestamptz    NOT NULL,
    updated_at      timestamptz    NOT NULL,
    version         bigint         NOT NULL DEFAULT 0,
    CHECK (paid_amount >= 0 AND concession_amount >= 0)
);
CREATE UNIQUE INDEX ux_obligation_plan_item ON fee_obligations (student_id, plan_item_id) WHERE plan_item_id IS NOT NULL;
CREATE INDEX ix_obligations_student ON fee_obligations (student_id, due_date);

-- Payment attempts. provider MOCK is the sandbox; production refuses to start with it (ProductionSafetyGuard).
CREATE TABLE payments (
    id                uuid PRIMARY KEY,
    student_id        uuid           NOT NULL REFERENCES students(id),
    amount            numeric(12,2)  NOT NULL CHECK (amount > 0),
    currency          varchar(3)     NOT NULL,
    method            varchar(20)    NOT NULL, -- ONLINE | CASH | CHEQUE | BANK_TRANSFER
    provider          varchar(20)    NOT NULL, -- MOCK | OFFLINE | <gateway>
    provider_ref      varchar(100)   UNIQUE,
    idempotency_key   varchar(100)   NOT NULL UNIQUE,
    status            varchar(20)    NOT NULL DEFAULT 'INITIATED', -- INITIATED | SUCCEEDED | FAILED | EXPIRED
    failure_reason    varchar(500),
    reference_note    varchar(300),  -- cheque / transfer reference for offline payments
    initiated_by      uuid           REFERENCES users(id),
    completed_at      timestamptz,
    reconciled        boolean        NOT NULL DEFAULT false,
    reconciled_at     timestamptz,
    sandbox           boolean        NOT NULL DEFAULT false,
    created_at        timestamptz    NOT NULL,
    updated_at        timestamptz    NOT NULL,
    version           bigint         NOT NULL DEFAULT 0
);
CREATE INDEX ix_payments_student ON payments (student_id, created_at DESC);

CREATE TABLE payment_allocations (
    id             uuid PRIMARY KEY,
    payment_id     uuid           NOT NULL REFERENCES payments(id),
    obligation_id  uuid           NOT NULL REFERENCES fee_obligations(id),
    amount         numeric(12,2)  NOT NULL CHECK (amount > 0),
    UNIQUE (payment_id, obligation_id)
);

CREATE TABLE receipts (
    id          uuid PRIMARY KEY,
    receipt_no  varchar(40)    NOT NULL UNIQUE,
    payment_id  uuid           NOT NULL UNIQUE REFERENCES payments(id),
    student_id  uuid           NOT NULL REFERENCES students(id),
    amount      numeric(12,2)  NOT NULL,
    currency    varchar(3)     NOT NULL,
    issued_at   timestamptz    NOT NULL
);

-- Callbacks received from a provider, deduplicated by the provider's event id.
CREATE TABLE payment_webhook_events (
    id            uuid PRIMARY KEY,
    provider      varchar(20)   NOT NULL,
    event_id      varchar(100)  NOT NULL,
    provider_ref  varchar(100),
    payload       text          NOT NULL,
    outcome       varchar(30)   NOT NULL, -- APPLIED | DUPLICATE | REJECTED_SIGNATURE | REJECTED_VERIFICATION | IGNORED
    received_at   timestamptz   NOT NULL,
    UNIQUE (provider, event_id)
);

-- The sandbox gateway's own record of transactions (what a real gateway would report). Used to verify callbacks and
-- for reconciliation. Only the MOCK provider writes here; production refuses to start with MOCK enabled.
CREATE TABLE sandbox_gateway_transactions (
    provider_ref  varchar(100)   PRIMARY KEY,
    amount        numeric(12,2)  NOT NULL,
    currency      varchar(3)     NOT NULL,
    outcome       varchar(20)    NOT NULL, -- SUCCESS | FAILURE
    settled_at    timestamptz    NOT NULL
);

CREATE TABLE refunds (
    id                   uuid PRIMARY KEY,
    payment_id           uuid           NOT NULL REFERENCES payments(id),
    student_id           uuid           NOT NULL REFERENCES students(id),
    amount               numeric(12,2)  NOT NULL CHECK (amount > 0),
    reason               varchar(1000)  NOT NULL,
    status               varchar(20)    NOT NULL DEFAULT 'PENDING', -- PENDING | APPROVED | REJECTED | CANCELLED
    approval_request_id  uuid           REFERENCES approval_requests(id),
    requested_by         uuid           REFERENCES users(id),
    processed_at         timestamptz,
    created_at           timestamptz    NOT NULL,
    updated_at           timestamptz    NOT NULL,
    version              bigint         NOT NULL DEFAULT 0
);

CREATE TABLE scholarship_schemes (
    id               uuid PRIMARY KEY,
    name             varchar(200)   NOT NULL,
    description      varchar(4000),
    academic_year_id uuid           NOT NULL REFERENCES academic_years(id),
    award_type       varchar(10)    NOT NULL, -- FIXED | PERCENT (of tuition obligations)
    award_value      numeric(12,2)  NOT NULL CHECK (award_value > 0),
    opens_on         date           NOT NULL,
    closes_on        date           NOT NULL,
    seats            int            CHECK (seats IS NULL OR seats > 0),
    status           varchar(20)    NOT NULL DEFAULT 'OPEN', -- OPEN | CLOSED
    created_by       uuid           REFERENCES users(id),
    created_at       timestamptz    NOT NULL,
    updated_at       timestamptz    NOT NULL,
    version          bigint         NOT NULL DEFAULT 0,
    CHECK (closes_on >= opens_on),
    CHECK (award_type <> 'PERCENT' OR award_value <= 100)
);

CREATE TABLE scholarship_applications (
    id                   uuid PRIMARY KEY,
    scheme_id            uuid           NOT NULL REFERENCES scholarship_schemes(id),
    student_id           uuid           NOT NULL REFERENCES students(id),
    statement            varchar(4000)  NOT NULL,
    status               varchar(20)    NOT NULL DEFAULT 'SUBMITTED', -- SUBMITTED | UNDER_REVIEW | AWARDED | REJECTED | WITHDRAWN
    recommended_amount   numeric(12,2),
    awarded_amount       numeric(12,2),
    approval_request_id  uuid           REFERENCES approval_requests(id),
    decided_at           timestamptz,
    created_at           timestamptz    NOT NULL,
    updated_at           timestamptz    NOT NULL,
    version              bigint         NOT NULL DEFAULT 0,
    UNIQUE (scheme_id, student_id)
);

-- Append-only money movements per student. Positive amount = student owes more (CHARGE, REFUND paid out);
-- negative = reduces what is owed (PAYMENT, CONCESSION). REVERSAL negates an earlier entry.
CREATE TABLE ledger_entries (
    id                uuid PRIMARY KEY,
    student_id        uuid           NOT NULL REFERENCES students(id),
    entry_type        varchar(20)    NOT NULL, -- CHARGE | PAYMENT | CONCESSION | REFUND | REVERSAL
    amount            numeric(12,2)  NOT NULL CHECK (amount <> 0),
    currency          varchar(3)     NOT NULL,
    obligation_id     uuid           REFERENCES fee_obligations(id),
    payment_id        uuid           REFERENCES payments(id),
    refund_id         uuid           REFERENCES refunds(id),
    reverses_entry_id uuid           UNIQUE REFERENCES ledger_entries(id),
    description       varchar(300)   NOT NULL,
    created_by        uuid           REFERENCES users(id),
    created_at        timestamptz    NOT NULL
);
CREATE INDEX ix_ledger_student ON ledger_entries (student_id, created_at);
CREATE UNIQUE INDEX ux_ledger_charge_once ON ledger_entries (obligation_id) WHERE entry_type = 'CHARGE';
CREATE UNIQUE INDEX ux_ledger_payment_once ON ledger_entries (payment_id, obligation_id) WHERE entry_type = 'PAYMENT';

CREATE FUNCTION ledger_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'ledger_entries are append-only; post a REVERSAL entry instead';
END $$;
CREATE TRIGGER trg_ledger_immutable BEFORE UPDATE OR DELETE ON ledger_entries
  FOR EACH ROW EXECUTE FUNCTION ledger_immutable();

INSERT INTO fee_heads (id, code, name, refundable, created_at) VALUES
(gen_random_uuid(), 'TUITION', 'Tuition fee', false, now()),
(gen_random_uuid(), 'EXAM', 'Examination fee', false, now()),
(gen_random_uuid(), 'LIBRARY', 'Library fee', false, now()),
(gen_random_uuid(), 'LAB', 'Laboratory fee', false, now()),
(gen_random_uuid(), 'DEPOSIT', 'Caution deposit', true, now()),
(gen_random_uuid(), 'REVALUATION', 'Revaluation fee', false, now());

INSERT INTO policy_settings (key, value, value_type, description, updated_at) VALUES
('finance.payment_expiry_minutes', '30', 'INT', 'Minutes before an unfinished online payment attempt expires', now()),
('exams.revaluation_fee', '0', 'DECIMAL', 'Fee charged per revaluation request (0 = free)', now());
