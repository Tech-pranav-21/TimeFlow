ALTER TABLE active_timers
    ADD COLUMN is_paused BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN paused_at TIMESTAMPTZ,
    ADD COLUMN accumulated_paused_seconds BIGINT NOT NULL DEFAULT 0 CHECK (accumulated_paused_seconds >= 0);
