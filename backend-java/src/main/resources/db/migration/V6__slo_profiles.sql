CREATE TABLE IF NOT EXISTS slo_profiles (
    id             VARCHAR(64)       PRIMARY KEY,
    name           VARCHAR(60)       NOT NULL,
    p95_ms         DOUBLE PRECISION,
    p99_ms         DOUBLE PRECISION,
    max_error_rate DOUBLE PRECISION,
    min_throughput DOUBLE PRECISION,
    min_requests   INT               NOT NULL DEFAULT 50,
    is_default     BOOLEAN           NOT NULL DEFAULT false,
    created_at     TIMESTAMP         NOT NULL,
    updated_at     TIMESTAMP         NOT NULL
);

CREATE INDEX IF NOT EXISTS slo_profiles_name_idx ON slo_profiles (name);

ALTER TABLE runs ADD COLUMN IF NOT EXISTS slo_json          TEXT;
ALTER TABLE runs ADD COLUMN IF NOT EXISTS slo_profile_name  VARCHAR(60);
ALTER TABLE runs ADD COLUMN IF NOT EXISTS verdict           VARCHAR(16);
ALTER TABLE runs ADD COLUMN IF NOT EXISTS verdict_json      TEXT;
