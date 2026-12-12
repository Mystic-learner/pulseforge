-- Persist the breaking-point plan alongside the run (null for plain load tests)
ALTER TABLE runs ADD COLUMN IF NOT EXISTS step_plan_json TEXT;

-- One row per evaluated step in a breaking-point run
CREATE TABLE IF NOT EXISTS run_steps (
    run_id         VARCHAR(64)      NOT NULL,
    step_index     INT              NOT NULL,
    users          INT              NOT NULL,
    verdict        VARCHAR(16)      NOT NULL,
    machine_reason VARCHAR(64),
    human_reason   TEXT,
    requests       INT              NOT NULL DEFAULT 0,
    p95_ms         DOUBLE PRECISION,
    error_rate     DOUBLE PRECISION,
    measured_at    TIMESTAMP        NOT NULL,
    PRIMARY KEY (run_id, step_index),
    FOREIGN KEY (run_id) REFERENCES runs(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS run_steps_run_id_idx ON run_steps (run_id, step_index);
