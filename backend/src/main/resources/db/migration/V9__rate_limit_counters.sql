-- TIMEFLOW-FIX-30 Stage 4: Rate limiting.
--
-- Fixed-window counters for the public/authentication endpoints (login, admin login, signup,
-- demo start), keyed by bucket + client address. They live in the application's own PostgreSQL
-- database because that is the one piece of state every backend instance already shares: the
-- limits stay correct when the API runs on more than one Render instance, and no new service is
-- needed. See com.timeflow.ratelimit.JdbcRateLimitStore and backend/RATE_LIMITING.md.
--
-- Purely additive: a new, standalone table with no foreign keys to any existing table, so it
-- cannot affect any existing data or query. Rows are short-lived - each one is reset in place
-- when its window has passed and is deleted by RateLimitCleanupScheduler shortly after.
CREATE TABLE rate_limit_counters (
    bucket        VARCHAR(32)  NOT NULL,
    -- Normalised client address (IPv4, or the /64 prefix for IPv6). At most 45 characters in practice.
    client_key    VARCHAR(64)  NOT NULL,
    window_start  TIMESTAMPTZ  NOT NULL,
    expires_at    TIMESTAMPTZ  NOT NULL,
    attempt_count INTEGER      NOT NULL CHECK (attempt_count >= 0),
    PRIMARY KEY (bucket, client_key)
);

-- Supports the periodic "delete everything whose window has ended" sweep.
CREATE INDEX idx_rate_limit_counters_expires_at ON rate_limit_counters(expires_at);
