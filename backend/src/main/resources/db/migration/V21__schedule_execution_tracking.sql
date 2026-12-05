-- Phase D1: Daily Schedule execution tracking (manual Start, On Time / Delayed, automatic end)
ALTER TABLE timetable_entries
    ADD COLUMN IF NOT EXISTS started_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS completed_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS execution_timing VARCHAR(20);

ALTER TABLE holiday_entry_statuses
    ADD COLUMN IF NOT EXISTS started_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS completed_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS execution_timing VARCHAR(20);
