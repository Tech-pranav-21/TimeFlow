-- Stage 2C Daily Schedule Management: schedule types, per-occurrence status,
-- stable pattern_item_id identity, commitment grouping, and holiday entry statuses.

ALTER TABLE timetable_entries
    ADD COLUMN IF NOT EXISTS schedule_type VARCHAR(20) NOT NULL DEFAULT 'personal',
    ADD COLUMN IF NOT EXISTS status VARCHAR(20) NOT NULL DEFAULT 'pending',
    ADD COLUMN IF NOT EXISTS pattern_item_id UUID REFERENCES weekday_pattern_items(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS commitment_group_id UUID;

ALTER TABLE weekday_pattern_items
    ADD COLUMN IF NOT EXISTS schedule_type VARCHAR(20) NOT NULL DEFAULT 'personal',
    ADD COLUMN IF NOT EXISTS commitment_group_id UUID;

ALTER TABLE holiday_schedule_entries
    ADD COLUMN IF NOT EXISTS schedule_type VARCHAR(20) NOT NULL DEFAULT 'personal',
    ADD COLUMN IF NOT EXISTS commitment_group_id UUID;

CREATE TABLE IF NOT EXISTS holiday_entry_statuses (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    holiday_entry_id UUID NOT NULL REFERENCES holiday_schedule_entries(id) ON DELETE CASCADE,
    holiday_date DATE NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'pending',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, holiday_entry_id, holiday_date)
);

CREATE INDEX IF NOT EXISTS idx_holiday_entry_statuses_user_date
    ON holiday_entry_statuses(user_id, holiday_date);

CREATE INDEX IF NOT EXISTS idx_timetable_entries_commitment_group
    ON timetable_entries(commitment_group_id)
    WHERE commitment_group_id IS NOT NULL;
