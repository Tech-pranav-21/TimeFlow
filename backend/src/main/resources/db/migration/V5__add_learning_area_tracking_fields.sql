ALTER TABLE learning_areas ADD COLUMN type VARCHAR(30) NOT NULL DEFAULT 'course';
ALTER TABLE learning_areas ADD COLUMN target_completion_date DATE;
ALTER TABLE learning_areas ADD COLUMN progress_percentage INTEGER NOT NULL DEFAULT 0;
ALTER TABLE learning_areas ADD COLUMN total_hours_spent DOUBLE PRECISION;

-- Honest backfill only: mark already-completed items as 100% progress (a real
-- fact we already know from their status), leave everything else at the
-- default 0 rather than guessing. total_hours_spent is left NULL for existing
-- rows since there is no reliable way to recover that value - it was never
-- actually persisted before this migration.
UPDATE learning_areas SET progress_percentage = 100 WHERE status = 'completed';

-- Recover target completion dates that a previous version of the app smuggled
-- into the free-text "goal" column as literal "Target: YYYY-MM-DD" text (the
-- only way that text could ever get into "goal" through the app). Only rows
-- whose goal is an exact match for that pattern are touched; "goal" itself is
-- left untouched either way so no user text is destroyed.
UPDATE learning_areas
SET target_completion_date = substring(goal from 'Target: ([0-9]{4}-[0-9]{2}-[0-9]{2})')::date
WHERE goal ~ '^Target: [0-9]{4}-[0-9]{2}-[0-9]{2}$';
