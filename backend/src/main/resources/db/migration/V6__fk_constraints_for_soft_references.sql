-- Issue 16: dangling related-record references.
--
-- time_records.task_id, time_records.timetable_entry_id, active_timers.task_id,
-- active_timers.timetable_entry_id, tasks.roadmap_topic_id, tasks.learning_area_id,
-- and roadmaps.learning_area_id were stored as plain UUID columns with no foreign
-- key at all, unlike every category_id column in this schema (which has always
-- used "REFERENCES ... ON DELETE SET NULL"). Because the referenced row could be
-- deleted independently (e.g. deleting a Task that still has TimeRecords, or an
-- active timer, pointing at it; deleting a RoadmapTopic or LearningArea that a
-- Task still points to; deleting a Roadmap's LearningArea), these columns could
-- silently keep pointing at a row that no longer exists.
--
-- This migration brings them in line with the category_id convention already
-- used throughout this schema: add the missing foreign key with
-- ON DELETE SET NULL. All of these columns are optional (nullable) and are only
-- ever informational cross-references - never joined on to require the target
-- row's existence - so clearing a stale id on deletion is safe and matches how
-- category_id already behaves. This does not delete or alter the referencing
-- row itself, so historical TimeRecords remain fully intact and usable; only a
-- now-meaningless id is cleared.
--
-- Safe for existing databases: any reference that already points at a deleted
-- row (which could only happen before this fix existed) is nulled out first,
-- so the new constraint can be added without failing validation against
-- pre-existing data. No column type, nullability, or table is changed, so this
-- is compatible with ddl-auto: validate.

UPDATE time_records SET task_id = NULL
    WHERE task_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM tasks WHERE tasks.id = time_records.task_id);
UPDATE time_records SET timetable_entry_id = NULL
    WHERE timetable_entry_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM timetable_entries WHERE timetable_entries.id = time_records.timetable_entry_id);

UPDATE active_timers SET task_id = NULL
    WHERE task_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM tasks WHERE tasks.id = active_timers.task_id);
UPDATE active_timers SET timetable_entry_id = NULL
    WHERE timetable_entry_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM timetable_entries WHERE timetable_entries.id = active_timers.timetable_entry_id);

UPDATE tasks SET roadmap_topic_id = NULL
    WHERE roadmap_topic_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM roadmap_topics WHERE roadmap_topics.id = tasks.roadmap_topic_id);
UPDATE tasks SET learning_area_id = NULL
    WHERE learning_area_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM learning_areas WHERE learning_areas.id = tasks.learning_area_id);

UPDATE roadmaps SET learning_area_id = NULL
    WHERE learning_area_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM learning_areas WHERE learning_areas.id = roadmaps.learning_area_id);

ALTER TABLE time_records ADD CONSTRAINT fk_time_records_task
    FOREIGN KEY (task_id) REFERENCES tasks(id) ON DELETE SET NULL;
ALTER TABLE time_records ADD CONSTRAINT fk_time_records_timetable_entry
    FOREIGN KEY (timetable_entry_id) REFERENCES timetable_entries(id) ON DELETE SET NULL;

ALTER TABLE active_timers ADD CONSTRAINT fk_active_timers_task
    FOREIGN KEY (task_id) REFERENCES tasks(id) ON DELETE SET NULL;
ALTER TABLE active_timers ADD CONSTRAINT fk_active_timers_timetable_entry
    FOREIGN KEY (timetable_entry_id) REFERENCES timetable_entries(id) ON DELETE SET NULL;

ALTER TABLE tasks ADD CONSTRAINT fk_tasks_roadmap_topic
    FOREIGN KEY (roadmap_topic_id) REFERENCES roadmap_topics(id) ON DELETE SET NULL;
ALTER TABLE tasks ADD CONSTRAINT fk_tasks_learning_area
    FOREIGN KEY (learning_area_id) REFERENCES learning_areas(id) ON DELETE SET NULL;

ALTER TABLE roadmaps ADD CONSTRAINT fk_roadmaps_learning_area
    FOREIGN KEY (learning_area_id) REFERENCES learning_areas(id) ON DELETE SET NULL;
