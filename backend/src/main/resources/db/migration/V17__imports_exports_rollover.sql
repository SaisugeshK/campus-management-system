-- Phase 6: bulk imports (validate, preview, commit once), report exports (queued, permission-scoped CSV files) and
-- academic-year rollover (previewable, idempotent, history kept).

CREATE TABLE import_jobs (
    id            uuid PRIMARY KEY,
    kind          varchar(20)   NOT NULL, -- STUDENTS | STAFF
    file_name     varchar(255),
    status        varchar(20)   NOT NULL, -- VALIDATED | COMMITTED | DISCARDED
    total_rows    int           NOT NULL,
    valid_rows    int           NOT NULL,
    error_rows    int           NOT NULL,
    content       text          NOT NULL,  -- the uploaded CSV, kept until commit or discard for re-validation
    errors        text,                    -- JSON list of {row, field, message}
    result        text,                    -- JSON summary after commit
    send_invitations boolean    NOT NULL DEFAULT false,
    created_by    uuid          NOT NULL REFERENCES users(id),
    created_at    timestamptz   NOT NULL,
    committed_by  uuid          REFERENCES users(id),
    committed_at  timestamptz,
    version       bigint        NOT NULL DEFAULT 0
);
CREATE INDEX ix_import_jobs_created ON import_jobs (created_by, created_at DESC);

CREATE TABLE export_jobs (
    id            uuid PRIMARY KEY,
    report        varchar(40)   NOT NULL,
    params        text          NOT NULL,  -- JSON filters
    status        varchar(20)   NOT NULL DEFAULT 'QUEUED', -- QUEUED | RUNNING | DONE | FAILED
    row_count     int,
    file_id       uuid          REFERENCES stored_files(id),
    error         varchar(1000),
    requested_by  uuid          NOT NULL REFERENCES users(id),
    created_at    timestamptz   NOT NULL,
    started_at    timestamptz,
    finished_at   timestamptz
);
CREATE INDEX ix_export_jobs_queue ON export_jobs (created_at) WHERE status = 'QUEUED';
CREATE INDEX ix_export_jobs_user ON export_jobs (requested_by, created_at DESC);

-- One rollover per academic year: running it again returns the recorded result instead of repeating it.
CREATE TABLE rollover_runs (
    id                uuid PRIMARY KEY,
    from_year_id      uuid          NOT NULL UNIQUE REFERENCES academic_years(id),
    to_year_id        uuid          NOT NULL REFERENCES academic_years(id),
    summary           text          NOT NULL, -- JSON
    run_by            uuid          NOT NULL REFERENCES users(id),
    run_at            timestamptz   NOT NULL
);
