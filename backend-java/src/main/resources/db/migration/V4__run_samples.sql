-- samples_complete: false until the final flush succeeds; default false
-- covers crash recovery (feature 1) automatically since it never reaches flush
ALTER TABLE runs ADD COLUMN IF NOT EXISTS samples_complete BOOLEAN NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS run_samples (
    run_id         VARCHAR(64)       NOT NULL,
    elapsed_sec    INT               NOT NULL,
    sampled_at     TIMESTAMP         NOT NULL,
    active_users   INT               NOT NULL,
    requests       INT               NOT NULL,
    errors         INT               NOT NULL,
    errors_4xx     INT               NOT NULL DEFAULT 0,
    errors_5xx     INT               NOT NULL DEFAULT 0,
    errors_network INT               NOT NULL DEFAULT 0,
    avg_ms         DOUBLE PRECISION,
    p50_ms         DOUBLE PRECISION,
    p95_ms         DOUBLE PRECISION,
    p99_ms         DOUBLE PRECISION,
    max_ms         DOUBLE PRECISION,
    PRIMARY KEY (run_id, elapsed_sec),
    FOREIGN KEY (run_id) REFERENCES runs(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS run_samples_run_id_idx ON run_samples (run_id, elapsed_sec);
