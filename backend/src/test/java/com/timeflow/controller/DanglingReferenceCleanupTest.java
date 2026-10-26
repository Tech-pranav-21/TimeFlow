package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Issue 16: dangling related-record references.
 *
 * time_records.task_id, time_records.timetable_entry_id, active_timers.task_id,
 * active_timers.timetable_entry_id, tasks.roadmap_topic_id, tasks.learning_area_id,
 * and roadmaps.learning_area_id were plain UUID columns with no foreign key at
 * all - unlike every category_id column in this schema, which has always used
 * "REFERENCES ... ON DELETE SET NULL". Deleting the row on the other end of one
 * of these seven relationships (a Task, a TimetableEntry, a RoadmapTopic, or a
 * LearningArea) could leave the referencing row silently pointing at nothing.
 *
 * The fix is V6__fk_constraints_for_soft_references.sql: it adds the missing
 * foreign key for each of the seven columns above, with ON DELETE SET NULL,
 * matching the category_id convention exactly. That is pure SQL/DDL - none of
 * these seven fields are JPA relationships (they're plain UUID scalars), so
 * Hibernate never manages them and a mocked repository cannot execute a real
 * foreign key trigger. The migration itself was verified directly against a
 * real local PostgreSQL 16 instance: seed rows with deliberately dangling ids
 * -> apply the migration -> confirm the cleanup UPDATEs null them out -> delete
 * the referenced rows -> confirm the new FK fires and clears the reference
 * while the referencing row survives with all its other data intact.
 *
 * What IS meaningfully testable here, and what these tests cover, is the
 * application-code side: that every affected deletion still succeeds, and that
 * every consumer of the now-nullable id (tracking history, analytics, the
 * entity's own API serialization, available-slots) already tolerates a null id
 * without crashing. Each test simulates the FK's guaranteed post-condition
 * (id cleared, referencing row untouched) with an explicit comment, standing in
 * for the real trigger proven separately above.
 */
class DanglingReferenceCleanupTest {

    static AppUser user() {
        UUID id = UUID.randomUUID();
        AppUser u = new AppUser(id + "@example.com", "u" + id.toString().substring(0, 8), "hash");
        u.id = id;
        return u;
    }

    InsightsController insightsWithDefaults(TaskRepository t, TimeRecordRepository r) {
        TimetableMonthRepository m = mock(TimetableMonthRepository.class);
        CategoryRepository c = mock(CategoryRepository.class);
        RoadmapRepository rm = mock(RoadmapRepository.class);
        HolidayScheduleRepository h = mock(HolidayScheduleRepository.class);
        HolidayOverrideRepository ho = mock(HolidayOverrideRepository.class);
        DesignatedHolidayDateRepository dhd = mock(DesignatedHolidayDateRepository.class);
        when(m.findByUserIdAndMonthAndType(any(), any(), any())).thenReturn(Optional.empty());
        when(ho.findByUserIdAndDate(any(), any())).thenReturn(Optional.empty());
        when(c.findByUserIdOrderByName(any())).thenReturn(List.of());
        when(h.findByUserId(any())).thenReturn(Optional.empty());
        return new InsightsController(t, r, m, c, rm, h, ho, dhd, "Asia/Kolkata");
    }

    // ---------- A, E, F, G: delete a Task with an existing TimeRecord ----------

    @Test
    void taskDeletionLeavesHistoricalTimeRecordIntactAndAnalyticsTrackingStillWork() {
        TaskRepository taskRepo = mock(TaskRepository.class);
        CategoryRepository categoryRepo = mock(CategoryRepository.class);
        RoadmapTopicRepository topicRepo = mock(RoadmapTopicRepository.class);
        LearningAreaRepository areaRepo = mock(LearningAreaRepository.class);
        TimeRecordRepository recordRepo = mock(TimeRecordRepository.class);
        ActiveTimerRepository timerRepo = mock(ActiveTimerRepository.class);
        TimetableEntryRepository entryRepo = mock(TimetableEntryRepository.class);

        AppUser owner = user();
        Task task = new Task();
        task.id = UUID.randomUUID();
        task.user = owner;
        task.title = "Write report";
        task.date = LocalDate.parse("2026-09-10");

        TimeRecord record = new TimeRecord();
        record.id = UUID.randomUUID();
        record.user = owner;
        record.title = "Worked on report";
        record.taskId = task.id;
        record.actualMinutes = 45;
        record.plannedMinutes = 45;
        record.date = LocalDate.parse("2026-09-10");
        record.startTime = Instant.parse("2026-09-10T04:00:00Z");
        record.endTime = Instant.parse("2026-09-10T04:45:00Z");

        when(taskRepo.findByIdAndUserId(task.id, owner.id)).thenReturn(Optional.of(task));

        TaskController taskController = new TaskController(taskRepo, categoryRepo, topicRepo, areaRepo);
        Map<String, Object> deleteResult = taskController.delete(owner, task.id);
        assertEquals(true, deleteResult.get("success"));
        verify(taskRepo).delete(task);

        // Simulated FK post-condition (verified for real against Postgres above):
        // the TimeRecord row survives untouched except for the now-dangling id.
        record.taskId = null;

        when(recordRepo.findByUserIdOrderByDateDescStartTimeDesc(owner.id)).thenReturn(List.of(record));
        when(recordRepo.findByUserIdAndDateBetween(owner.id, record.date, record.date)).thenReturn(List.of(record));

        TimeTrackingController timeController = new TimeTrackingController(recordRepo, timerRepo, categoryRepo, taskRepo, entryRepo, "Asia/Kolkata");

        // G: tracking/history does not crash and shows the record with no task link.
        List<?> history = timeController.list(owner);
        assertEquals(1, history.size());
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) history.get(0);
        assertNull(out.get("taskId"));
        assertEquals(45, out.get("actualMinutes"));
        assertEquals("2026-09-10", out.get("date"));
        assertEquals("Worked on report", out.get("title"));

        // F: analytics does not crash and the actual minutes are still counted.
        InsightsController insights = insightsWithDefaults(taskRepo, recordRepo);
        when(taskRepo.findByUserIdAndDateBetween(owner.id, record.date, record.date)).thenReturn(List.of());
        Map<String, Object> daily = insights.daily(owner, "2026-09-10");
        assertEquals(45, daily.get("actualMinutes"));
    }

    // ---------- B: delete a Task with an active timer referencing it ----------

    @Test
    void taskDeletionClearsActiveTimersDanglingTaskIdWithoutDeletingTheTimer() {
        TaskRepository taskRepo = mock(TaskRepository.class);
        CategoryRepository categoryRepo = mock(CategoryRepository.class);
        RoadmapTopicRepository topicRepo = mock(RoadmapTopicRepository.class);
        LearningAreaRepository areaRepo = mock(LearningAreaRepository.class);
        ActiveTimerRepository timerRepo = mock(ActiveTimerRepository.class);

        AppUser owner = user();
        Task task = new Task();
        task.id = UUID.randomUUID();
        task.user = owner;
        task.title = "Write report";
        task.date = LocalDate.parse("2026-09-10");

        ActiveTimer timer = new ActiveTimer();
        timer.id = UUID.randomUUID();
        timer.user = owner;
        timer.title = "Working on report";
        timer.taskId = task.id;
        timer.plannedMinutes = 30;
        timer.startTime = Instant.parse("2026-09-10T04:00:00Z");

        when(taskRepo.findByIdAndUserId(task.id, owner.id)).thenReturn(Optional.of(task));
        TaskController taskController = new TaskController(taskRepo, categoryRepo, topicRepo, areaRepo);
        taskController.delete(owner, task.id);

        // Deleting the task is unrelated to the timer's own lifecycle: unlike
        // Reset Data (Fix-12, which deletes the whole ActiveTimer row), a plain
        // task deletion only clears the dangling task_id via the new FK - the
        // timer itself keeps running.
        timer.taskId = null;
        when(timerRepo.findByUserId(owner.id)).thenReturn(Optional.of(timer));

        TimeRecordRepository recordRepo = mock(TimeRecordRepository.class);
        TimetableEntryRepository entryRepo = mock(TimetableEntryRepository.class);
        TimeTrackingController timeController = new TimeTrackingController(recordRepo, timerRepo, categoryRepo, taskRepo, entryRepo, "Asia/Kolkata");

        Map<String, Object> active = timeController.active(owner);
        @SuppressWarnings("unchecked")
        Map<String, Object> activeTimerOut = (Map<String, Object>) active.get("active");
        assertNotNull(activeTimerOut, "the timer must still be running");
        assertNull(activeTimerOut.get("taskId"));
        assertEquals("Working on report", activeTimerOut.get("title"));
    }

    // ---------- C, E: delete a TimetableEntry with an existing TimeRecord ----------

    @Test
    void timetableEntryDeletionLeavesHistoricalTimeRecordIntact() {
        TimetableMonthRepository months = mock(TimetableMonthRepository.class);
        CategoryRepository categories = mock(CategoryRepository.class);
        HolidayScheduleRepository holidays = mock(HolidayScheduleRepository.class);
        HolidayOverrideRepository overrides = mock(HolidayOverrideRepository.class);
        com.timeflow.timetable.AvailableSlotsService slots = mock(com.timeflow.timetable.AvailableSlotsService.class);

        AppUser owner = user();
        TimetableMonth month = new TimetableMonth(owner, "2026-09");
        TimetableEntry entry = new TimetableEntry(month, LocalDate.parse("2026-09-10"),
                "Deep work", "09:00", "10:00", null, null, false);
        entry.id = UUID.randomUUID();
        month.entries.add(entry);
        when(months.findByUserIdAndMonthAndType(owner.id, "2026-09", "normal")).thenReturn(Optional.of(month));

        TimetableController timetableController = new TimetableController(months, categories, holidays, overrides, slots, "Asia/Kolkata");
        Map<String, Object> deleteResult = timetableController.deleteEntry(owner, entry.id, "2026-09");
        assertEquals(true, deleteResult.get("success"));
        assertTrue(month.entries.isEmpty(), "the entry must actually be removed");

        TimeRecord record = new TimeRecord();
        record.id = UUID.randomUUID();
        record.user = owner;
        record.title = "Did the deep work block";
        record.timetableEntryId = entry.id;
        record.actualMinutes = 60;
        record.plannedMinutes = 60;
        record.date = LocalDate.parse("2026-09-10");
        record.startTime = Instant.parse("2026-09-10T03:30:00Z");
        record.endTime = Instant.parse("2026-09-10T04:30:00Z");

        // Simulated FK post-condition: the record survives, only the dangling
        // timetable entry link is cleared.
        record.timetableEntryId = null;

        TaskRepository taskRepo = mock(TaskRepository.class);
        ActiveTimerRepository timerRepo = mock(ActiveTimerRepository.class);
        TimetableEntryRepository entryRepo = mock(TimetableEntryRepository.class);
        TimeRecordRepository recordRepo = mock(TimeRecordRepository.class);
        when(recordRepo.findByUserIdOrderByDateDescStartTimeDesc(owner.id)).thenReturn(List.of(record));
        TimeTrackingController timeController = new TimeTrackingController(recordRepo, timerRepo, categories, taskRepo, entryRepo, "Asia/Kolkata");

        List<?> history = timeController.list(owner);
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) history.get(0);
        assertNull(out.get("timetableEntryId"));
        assertEquals(60, out.get("actualMinutes"));
        assertEquals("Did the deep work block", out.get("title"));
    }

    // ---------- D: delete a TimetableEntry with an active timer referencing it ----------

    @Test
    void timetableEntryDeletionClearsActiveTimersDanglingEntryIdWithoutDeletingTheTimer() {
        TimetableMonthRepository months = mock(TimetableMonthRepository.class);
        CategoryRepository categories = mock(CategoryRepository.class);
        HolidayScheduleRepository holidays = mock(HolidayScheduleRepository.class);
        HolidayOverrideRepository overrides = mock(HolidayOverrideRepository.class);
        com.timeflow.timetable.AvailableSlotsService slots = mock(com.timeflow.timetable.AvailableSlotsService.class);

        AppUser owner = user();
        TimetableMonth month = new TimetableMonth(owner, "2026-09");
        TimetableEntry entry = new TimetableEntry(month, LocalDate.parse("2026-09-10"),
                "Deep work", "09:00", "10:00", null, null, false);
        entry.id = UUID.randomUUID();
        month.entries.add(entry);
        when(months.findByUserIdAndMonthAndType(owner.id, "2026-09", "normal")).thenReturn(Optional.of(month));

        TimetableController timetableController = new TimetableController(months, categories, holidays, overrides, slots, "Asia/Kolkata");
        timetableController.deleteEntry(owner, entry.id, "2026-09");

        ActiveTimer timer = new ActiveTimer();
        timer.id = UUID.randomUUID();
        timer.user = owner;
        timer.title = "Deep work";
        timer.timetableEntryId = entry.id;
        timer.plannedMinutes = 60;
        timer.startTime = Instant.parse("2026-09-10T03:30:00Z");

        // Simulated FK post-condition: the timer keeps running, only the
        // dangling timetable entry link is cleared.
        timer.timetableEntryId = null;

        ActiveTimerRepository timerRepo = mock(ActiveTimerRepository.class);
        when(timerRepo.findByUserId(owner.id)).thenReturn(Optional.of(timer));

        TaskRepository taskRepo = mock(TaskRepository.class);
        TimeRecordRepository recordRepo = mock(TimeRecordRepository.class);
        TimetableEntryRepository entryRepo = mock(TimetableEntryRepository.class);
        TimeTrackingController timeController = new TimeTrackingController(recordRepo, timerRepo, categories, taskRepo, entryRepo, "Asia/Kolkata");

        Map<String, Object> active = timeController.active(owner);
        @SuppressWarnings("unchecked")
        Map<String, Object> activeTimerOut = (Map<String, Object>) active.get("active");
        assertNotNull(activeTimerOut);
        assertNull(activeTimerOut.get("timetableEntryId"));
    }

    // ---------- H: available-slots is unaffected (it never reads these fields) ----------

    @Test
    void taskWithClearedRoadmapAndLearningLinksSerializesCleanly() {
        // AvailableSlotsService/AvailableSlotsCalculator build occupied blocks from
        // a Task's date/time/estimatedTimeMinutes only (verified by inspection -
        // neither class reads roadmapTopicId or learningAreaId anywhere), so a
        // Task left with both cleared by the new FK cannot affect that
        // computation. This confirms the other place Task data is serialized
        // (its own API) also tolerates both being null - the same shape a
        // dangling-reference cleanup produces.
        TaskRepository taskRepo = mock(TaskRepository.class);
        CategoryRepository categoryRepo = mock(CategoryRepository.class);
        RoadmapTopicRepository topicRepo = mock(RoadmapTopicRepository.class);
        LearningAreaRepository areaRepo = mock(LearningAreaRepository.class);
        TaskController taskController = new TaskController(taskRepo, categoryRepo, topicRepo, areaRepo);

        AppUser owner = user();
        Task task = new Task();
        task.id = UUID.randomUUID();
        task.user = owner;
        task.title = "Untouched task";
        task.date = LocalDate.parse("2026-09-10");
        task.roadmapTopicId = null;
        task.learningAreaId = null;

        Map<String, Object> out = taskController.out(task);
        assertNull(out.get("roadmapTopicId"));
        assertNull(out.get("learningAreaId"));
        assertEquals("Untouched task", out.get("title"));
    }

    // ---------- New relationship: delete a RoadmapTopic with a Task referencing it ----------

    @Test
    void roadmapTopicDeletionClearsDanglingTaskReferenceButKeepsTheTask() {
        RoadmapRepository roadmapRepo = mock(RoadmapRepository.class);
        RoadmapTopicRepository topicRepo = mock(RoadmapTopicRepository.class);
        MonthlyRoadmapSelectionRepository selectionRepo = mock(MonthlyRoadmapSelectionRepository.class);
        CategoryRepository categoryRepo = mock(CategoryRepository.class);
        LearningAreaRepository areaRepo = mock(LearningAreaRepository.class);

        AppUser owner = user();
        Roadmap roadmap = new Roadmap();
        roadmap.id = UUID.randomUUID();
        roadmap.user = owner;
        roadmap.title = "Q4 roadmap";
        RoadmapTopic topic = new RoadmapTopic();
        topic.id = UUID.randomUUID();
        topic.roadmap = roadmap;
        topic.title = "Write spec";
        topic.month = "2026-09";
        topic.originalMonth = "2026-09";

        when(topicRepo.findByIdAndRoadmapUserId(topic.id, owner.id)).thenReturn(Optional.of(topic));
        RoadmapController roadmapController = new RoadmapController(roadmapRepo, topicRepo, selectionRepo, categoryRepo, areaRepo);
        Map<String, Object> deleteResult = roadmapController.deleteTopic(owner, topic.id);
        assertEquals(true, deleteResult.get("success"));
        verify(topicRepo).delete(topic);

        TaskRepository taskRepo = mock(TaskRepository.class);
        Task task = new Task();
        task.id = UUID.randomUUID();
        task.user = owner;
        task.title = "Draft the spec";
        task.date = LocalDate.parse("2026-09-10");
        task.roadmapTopicId = topic.id;

        // Simulated FK post-condition: the task survives, only the dangling
        // topic link is cleared.
        task.roadmapTopicId = null;
        when(taskRepo.findByIdAndUserId(task.id, owner.id)).thenReturn(Optional.of(task));

        TaskController taskController = new TaskController(taskRepo, categoryRepo, topicRepo, areaRepo);
        Map<String, Object> taskOut = taskController.out(task);
        assertNull(taskOut.get("roadmapTopicId"));
        assertEquals("Draft the spec", taskOut.get("title"));
    }

    // ---------- New relationship: delete a LearningArea referenced by a Task and a Roadmap ----------

    @Test
    void learningAreaDeletionClearsDanglingReferencesOnTasksAndRoadmapsButKeepsThem() {
        LearningAreaRepository areaRepo = mock(LearningAreaRepository.class);
        CategoryRepository categoryRepo = mock(CategoryRepository.class);

        AppUser owner = user();
        LearningArea area = new LearningArea();
        area.id = UUID.randomUUID();
        area.user = owner;
        area.title = "Learn Spanish";

        when(areaRepo.findByIdAndUserId(area.id, owner.id)).thenReturn(Optional.of(area));
        LearningController learningController = new LearningController(areaRepo, categoryRepo);
        Map<String, Object> deleteResult = learningController.delete(owner, area.id);
        assertEquals(true, deleteResult.get("success"));
        verify(areaRepo).delete(area);

        Task task = new Task();
        task.id = UUID.randomUUID();
        task.user = owner;
        task.title = "Practice vocabulary";
        task.date = LocalDate.parse("2026-09-10");
        task.learningAreaId = null; // simulated FK post-condition

        Roadmap roadmap = new Roadmap();
        roadmap.id = UUID.randomUUID();
        roadmap.user = owner;
        roadmap.title = "Spanish fluency";
        roadmap.learningAreaId = null; // simulated FK post-condition

        TaskRepository taskRepo = mock(TaskRepository.class);
        RoadmapTopicRepository topicRepo = mock(RoadmapTopicRepository.class);
        TaskController taskController = new TaskController(taskRepo, categoryRepo, topicRepo, areaRepo);
        Map<String, Object> taskOut = taskController.out(task);
        assertNull(taskOut.get("learningAreaId"));
        assertEquals("Practice vocabulary", taskOut.get("title"));

        RoadmapRepository roadmapRepo = mock(RoadmapRepository.class);
        MonthlyRoadmapSelectionRepository selectionRepo = mock(MonthlyRoadmapSelectionRepository.class);
        RoadmapController roadmapController = new RoadmapController(roadmapRepo, topicRepo, selectionRepo, categoryRepo, areaRepo);
        Map<String, Object> roadmapOut = roadmapController.roadmap(roadmap);
        assertNull(roadmapOut.get("learningAreaId"));
        assertEquals("Spanish fluency", roadmapOut.get("title"));
    }

    // ---------- J: account deletion still removes all user-owned data ----------

    @Test
    void accountDeletionStillDeletesTheUserRow() {
        UserRepository users = mock(UserRepository.class);
        TaskRepository taskRepo = mock(TaskRepository.class);
        TimeRecordRepository recordRepo = mock(TimeRecordRepository.class);
        RoadmapRepository roadmapRepo = mock(RoadmapRepository.class);
        LearningAreaRepository areaRepo = mock(LearningAreaRepository.class);
        CategoryRepository categoryRepo = mock(CategoryRepository.class);
        TimetableMonthRepository months = mock(TimetableMonthRepository.class);
        HolidayScheduleRepository holidays = mock(HolidayScheduleRepository.class);
        HolidayOverrideRepository overrides = mock(HolidayOverrideRepository.class);
        MonthlyRoadmapSelectionRepository selections = mock(MonthlyRoadmapSelectionRepository.class);
        ActiveTimerRepository timerRepo = mock(ActiveTimerRepository.class);
        ProfileController profileController = mock(ProfileController.class);

        DataController data = new DataController(users, taskRepo, recordRepo, roadmapRepo, areaRepo, categoryRepo,
                months, holidays, overrides, selections, timerRepo, profileController);

        AppUser owner = user();
        Map<String, Object> result = data.account(owner);

        assertEquals(true, result.get("success"));
        verify(users).delete(owner);
        // The actual cascade - every table with "user_id ... ON DELETE CASCADE",
        // including active_timers - is a pre-existing, unmodified database
        // constraint (see V1__initial_timeflow_schema.sql); this fix does not
        // touch it, so account deletion continues to remove everything the user
        // owns, including any active timer, in one statement.
    }
}
