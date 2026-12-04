-- Stage 2 Phase 2A: Cross-module integration links & justified indexes

ALTER TABLE active_timers
    ADD COLUMN IF NOT EXISTS learning_area_id UUID REFERENCES learning_areas(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS roadmap_topic_id UUID REFERENCES roadmap_topics(id) ON DELETE SET NULL;

ALTER TABLE time_records
    ADD COLUMN IF NOT EXISTS learning_area_id UUID REFERENCES learning_areas(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS roadmap_topic_id UUID REFERENCES roadmap_topics(id) ON DELETE SET NULL;

ALTER TABLE timetable_entries
    ADD COLUMN IF NOT EXISTS task_id UUID REFERENCES tasks(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS learning_area_id UUID REFERENCES learning_areas(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS roadmap_topic_id UUID REFERENCES roadmap_topics(id) ON DELETE SET NULL;

ALTER TABLE roadmap_topics
    ADD COLUMN IF NOT EXISTS prerequisite_topic_id UUID REFERENCES roadmap_topics(id) ON DELETE SET NULL;

ALTER TABLE notification_preferences
    ADD COLUMN IF NOT EXISTS learning_reminders BOOLEAN NOT NULL DEFAULT TRUE;

-- Justified partial indexes matching actual query patterns
CREATE INDEX IF NOT EXISTS idx_time_records_user_learning
    ON time_records(user_id, learning_area_id)
    WHERE learning_area_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_time_records_user_roadmap_topic
    ON time_records(user_id, roadmap_topic_id)
    WHERE roadmap_topic_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_timetable_entries_task_id
    ON timetable_entries(task_id)
    WHERE task_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_tasks_roadmap_topic_id
    ON tasks(roadmap_topic_id)
    WHERE roadmap_topic_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_tasks_learning_area_id
    ON tasks(learning_area_id)
    WHERE learning_area_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_roadmaps_learning_area_id
    ON roadmaps(learning_area_id)
    WHERE learning_area_id IS NOT NULL;
