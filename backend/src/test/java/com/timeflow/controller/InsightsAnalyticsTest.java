package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InsightsAnalyticsTest {
    final UUID userA = UUID.randomUUID();
    final UUID userB = UUID.randomUUID();

    TaskRepository tasks;
    TimeRecordRepository records;
    TimetableMonthRepository months;
    CategoryRepository categories;
    RoadmapRepository roadmaps;
    HolidayScheduleRepository holidays;
    HolidayEntryStatusRepository holidayEntryStatuses;
    HolidayOverrideRepository overrides;
    DesignatedHolidayDateRepository holidayDates;
    LearningAreaRepository learningAreas;
    InsightsController insights;

    @BeforeEach
    void setup() {
        tasks = mock(TaskRepository.class);
        records = mock(TimeRecordRepository.class);
        months = mock(TimetableMonthRepository.class);
        categories = mock(CategoryRepository.class);
        roadmaps = mock(RoadmapRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        holidayEntryStatuses = mock(HolidayEntryStatusRepository.class);
        overrides = mock(HolidayOverrideRepository.class);
        holidayDates = mock(DesignatedHolidayDateRepository.class);
        learningAreas = mock(LearningAreaRepository.class);
        insights = new InsightsController(
                tasks, records, months, categories, roadmaps, holidays,
                holidayEntryStatuses, overrides, holidayDates, learningAreas, "Asia/Kolkata"
        );

        when(tasks.findByUserIdAndDateBetween(any(), any(), any())).thenReturn(List.of());
        when(tasks.findByUserIdOrderByDateAscTimeAsc(any())).thenReturn(List.of());
        when(records.findByUserIdAndDateBetween(any(), any(), any())).thenReturn(List.of());
        when(months.findByUserIdAndMonthAndType(any(), any(), any())).thenReturn(Optional.empty());
        when(months.findByUserId(any())).thenReturn(List.of());
        when(overrides.findByUserIdAndDate(any(), any())).thenReturn(Optional.empty());
        when(categories.findByUserIdOrderByName(any())).thenReturn(List.of());
        when(roadmaps.findByUserIdOrderByCreatedAtDesc(any())).thenReturn(List.of());
        when(learningAreas.findByUserIdOrderByCreatedAtDesc(any())).thenReturn(List.of());
        when(holidays.findByUserId(any())).thenReturn(Optional.empty());
        when(holidayEntryStatuses.findByUserIdAndDate(any(), any())).thenReturn(List.of());
    }

    @Test
    void emptyWeekHasZerosAndNoMostProductiveDay() {
        Map<String, Object> w = insights.weekly(user(userB), "2026-09-15");
        assertEquals(0, w.get("totalTasks"));
        assertEquals(0, w.get("tasksCompleted"));
        assertEquals(0, w.get("plannedMinutes"));
        assertEquals(0, w.get("actualMinutes"));
        assertEquals(0L, w.get("productiveDaysCount"));
        assertEquals(0, w.get("consistencyScore"));
        assertFalse(w.containsKey("mostProductiveDay"));
    }

    @Test
    void oneCompletedTaskDoesNotInventActualMinutes() {
        Task t = new Task();
        t.status = "completed";
        t.date = LocalDate.of(2026, 9, 15);
        when(tasks.findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 15)), eq(LocalDate.of(2026, 9, 15))))
                .thenReturn(List.of(t));
        Map<String, Object> d = insights.daily(user(userB), "2026-09-15");
        assertEquals(1, d.get("tasksCompleted"));
        assertEquals(1, d.get("totalTasks"));
        assertEquals(100, d.get("completionPercentage"));
        assertEquals(0, d.get("actualMinutes"));
        assertFalse(d.containsKey("mostProductiveDay"));
    }

    @Test
    void multipleCompletedTasksCountOnlyCompleted() {
        Task done = new Task();
        done.status = "completed";
        Task open = new Task();
        open.status = "pending";
        when(tasks.findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 15)), eq(LocalDate.of(2026, 9, 15))))
                .thenReturn(List.of(done, done, open));
        Map<String, Object> d = insights.daily(user(userB), "2026-09-15");
        assertEquals(2, d.get("tasksCompleted"));
        assertEquals(3, d.get("totalTasks"));
        assertEquals(66, d.get("completionPercentage"));
    }

    @Test
    void actualTimeRecordsDriveHoursAndMostProductiveDay() {
        TimeRecord r = rec(90);
        r.date = LocalDate.of(2026, 9, 14);
        when(records.findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 14)), eq(LocalDate.of(2026, 9, 14))))
                .thenReturn(List.of(r));
        when(records.findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 9)), eq(LocalDate.of(2026, 9, 15))))
                .thenReturn(List.of(r));
        Map<String, Object> w = insights.weekly(user(userB), "2026-09-15");
        assertEquals(90, w.get("actualMinutes"));
        assertEquals("Monday", w.get("mostProductiveDay"));
        assertEquals(1L, w.get("productiveDaysCount"));
    }

    @Test
    void scheduledTimetableMinutesArePlannedNotActual() {
        AppUser u = user(userB);
        LocalDate d = LocalDate.of(2026, 9, 15);
        TimetableMonth tm = new TimetableMonth(u, "2026-09");
        tm.entries.add(new TimetableEntry(tm, d, "Work", "09:00", "11:00", null, null, false));
        when(months.findByUserIdAndMonthAndType(userB, "2026-09", "normal")).thenReturn(Optional.of(tm));
        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        assertEquals(120, daily.get("plannedMinutes"));
        assertEquals(0, daily.get("actualMinutes"));
    }

    @Test
    void weeklyQueriesOnlyTheAuthenticatedUser() {
        insights.weekly(user(userB), "2026-09-15");
        verify(records, never()).findByUserIdAndDateBetween(eq(userA), any(), any());
        verify(tasks, never()).findByUserIdAndDateBetween(eq(userA), any(), any());
        verify(records, atLeastOnce()).findByUserIdAndDateBetween(eq(userB), any(), any());
        verify(tasks, atLeastOnce()).findByUserIdAndDateBetween(eq(userB), any(), any());
    }

    @Test
    void dashboardIncludesTodayRecordsForRealHourlyCharting() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        TimeRecord r = rec(90);
        r.id = UUID.randomUUID();
        r.title = "Evening study";
        r.startTime = java.time.Instant.parse("2026-09-15T12:30:00Z");
        r.endTime = java.time.Instant.parse("2026-09-15T14:00:00Z");

        when(records.findByUserIdAndDateBetween(eq(userB), eq(d), eq(d))).thenReturn(List.of(r));
        when(roadmaps.findByUserIdOrderByCreatedAtDesc(userB)).thenReturn(List.of());
        when(records.findByUserIdOrderByDateDescStartTimeDesc(userB)).thenReturn(List.of(r));

        Map<String, Object> dash = insights.dashboard(user(userB), "2026-09-15");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> todayRecords = (List<Map<String, Object>>) dash.get("todayRecords");
        assertNotNull(todayRecords);
        assertEquals(1, todayRecords.size());
        assertEquals("Evening study", todayRecords.get(0).get("title"));
        assertEquals(90, todayRecords.get(0).get("actualMinutes"));
        assertEquals("2026-09-15T12:30:00Z", todayRecords.get(0).get("startTime"));
        assertEquals("2026-09-15T14:00:00Z", todayRecords.get(0).get("endTime"));
    }

    @Test
    void categoryDistributionIncludesUncategorizedAndReconcilesToTotalMinutes() {
        AppUser u = user(userB);
        LocalDate d = LocalDate.of(2026, 9, 15);
        Category study = new Category(u, "Study", "#3b82f6", "book");
        study.id = UUID.randomUUID();

        TimeRecord categorized = rec(45);
        categorized.category = study;
        categorized.date = d;
        TimeRecord uncategorized = rec(30);
        uncategorized.category = null;
        uncategorized.date = d;

        when(categories.findByUserIdOrderByName(userB)).thenReturn(List.of(study));
        when(records.findByUserIdAndDateBetween(eq(userB), eq(d), eq(d))).thenReturn(List.of(categorized, uncategorized));

        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        assertEquals(75, daily.get("actualMinutes"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> dist = (List<Map<String, Object>>) daily.get("categoryDistribution");
        assertEquals(2, dist.size());
        int sum = dist.stream().mapToInt(m -> ((Number) m.get("minutes")).intValue()).sum();
        assertEquals(75, sum);
        assertTrue(dist.stream().anyMatch(m -> "Uncategorized".equals(m.get("name")) && Integer.valueOf(30).equals(m.get("minutes"))));
    }

    @Test
    void timeBySourceUsesMutuallyExclusivePrecedenceAndReconcilesToTotalMinutes() {
        AppUser u = user(userB);
        LocalDate d = LocalDate.of(2026, 9, 15);
        UUID areaId = UUID.randomUUID();
        UUID topicId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();

        // Record with ALL four references -> classified once as "learning"
        TimeRecord learningRec = rec(50);
        learningRec.learningAreaId = areaId;
        learningRec.roadmapTopicId = topicId;
        learningRec.taskId = taskId;
        learningRec.timetableEntryId = entryId;
        learningRec.date = d;

        // Record with roadmapTopicId + taskId + timetableEntryId -> "roadmap"
        TimeRecord roadmapRec = rec(40);
        roadmapRec.roadmapTopicId = topicId;
        roadmapRec.taskId = taskId;
        roadmapRec.timetableEntryId = entryId;
        roadmapRec.date = d;

        // Record with taskId + timetableEntryId -> "task"
        TimeRecord taskRec = rec(30);
        taskRec.taskId = taskId;
        taskRec.timetableEntryId = entryId;
        taskRec.date = d;

        // Record with timetableEntryId only -> "timetable"
        TimeRecord timetableRec = rec(20);
        timetableRec.timetableEntryId = entryId;
        timetableRec.date = d;

        // Record with no links -> "general"
        TimeRecord generalRec = rec(10);
        generalRec.date = d;

        when(records.findByUserIdAndDateBetween(eq(userB), eq(d), eq(d)))
                .thenReturn(List.of(learningRec, roadmapRec, taskRec, timetableRec, generalRec));

        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        assertEquals(150, daily.get("actualMinutes"));

        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> bySource = (Map<String, Map<String, Object>>) daily.get("timeBySource");
        assertEquals(50, bySource.get("learning").get("minutes"));
        assertEquals(40, bySource.get("roadmap").get("minutes"));
        assertEquals(30, bySource.get("task").get("minutes"));
        assertEquals(20, bySource.get("timetable").get("minutes"));
        assertEquals(10, bySource.get("general").get("minutes"));

        int totalSourceMins = bySource.values().stream()
                .mapToInt(v -> ((Number) v.get("minutes")).intValue())
                .sum();
        assertEquals(150, totalSourceMins);
    }

    @Test
    @SuppressWarnings("unchecked")
    void schedulePerformanceExcludesFixedAndBreaksAndComputesAdherence() {
        AppUser u = user(userB);
        LocalDate d = LocalDate.of(2026, 9, 15);
        TimetableMonth tm = new TimetableMonth(u, "2026-09");

        // 5 Personal Activities: 3 done, 1 delayed, 1 not_done
        for (int i = 0; i < 3; i++) {
            TimetableEntry e = new TimetableEntry(tm, d, "Personal Done " + i, "08:0" + i, "09:0" + i, null, null, false);
            e.scheduleType = "personal";
            e.status = "done";
            tm.entries.add(e);
        }
        TimetableEntry delayed = new TimetableEntry(tm, d, "Personal Delayed", "10:00", "11:00", null, null, false);
        delayed.scheduleType = "personal";
        delayed.status = "delayed";
        tm.entries.add(delayed);

        TimetableEntry notDone = new TimetableEntry(tm, d, "Personal Not Done", "11:00", "12:00", null, null, false);
        notDone.scheduleType = "personal";
        notDone.status = "not_done";
        tm.entries.add(notDone);

        // Fixed Commitment and Break must NOT be counted as Personal Activity completion
        TimetableEntry fixed = new TimetableEntry(tm, d, "Work Shift", "13:00", "17:00", null, null, false);
        fixed.scheduleType = "fixed";
        fixed.status = "pending";
        tm.entries.add(fixed);

        TimetableEntry brk = new TimetableEntry(tm, d, "Lunch Break", "12:00", "13:00", null, null, false);
        brk.scheduleType = "break";
        brk.status = "pending";
        tm.entries.add(brk);

        // Reusable pattern template item should NOT be counted directly (only materialized entries)
        WeekdayPattern pattern = new WeekdayPattern(tm, 2);
        PatternItem templateItem = new PatternItem(pattern, "Template Only", "18:00", "19:00", null, null);
        templateItem.scheduleType = "personal";
        pattern.items.add(templateItem);
        tm.patterns.add(pattern);

        when(months.findByUserIdAndMonthAndType(userB, "2026-09", "normal")).thenReturn(Optional.of(tm));

        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        Map<String, Object> sp = (Map<String, Object>) daily.get("schedulePerformance");
        assertEquals(5, sp.get("totalPersonalActivities"));
        assertEquals(3, sp.get("completedActivities"));
        assertEquals(1, sp.get("delayedActivities"));
        assertEquals(1, sp.get("notDoneActivities"));
        assertEquals(0, sp.get("pendingActivities"));
        assertEquals(70, sp.get("adherencePercentage"));
        assertEquals(60, sp.get("completionPercentage"));
        // Planned minutes excludes the 60m break (5h personal + 4h fixed = 540m), not templateItem
        assertEquals(540, daily.get("plannedMinutes"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void criticalExampleThreeHoursDoneWithoutTimerShows100AdherenceAndZeroActual() {
        AppUser u = user(userB);
        LocalDate d = LocalDate.of(2026, 9, 15);
        TimetableMonth tm = new TimetableMonth(u, "2026-09");
        TimetableEntry e1 = new TimetableEntry(tm, d, "Deep Study", "09:00", "12:00", null, null, false);
        e1.scheduleType = "personal";
        e1.status = "done";
        tm.entries.add(e1);

        when(months.findByUserIdAndMonthAndType(userB, "2026-09", "normal")).thenReturn(Optional.of(tm));

        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        Map<String, Object> sp = (Map<String, Object>) daily.get("schedulePerformance");
        assertEquals(180, daily.get("plannedMinutes"));
        assertEquals(0, daily.get("actualMinutes"));
        assertEquals(100, sp.get("completionPercentage"));
        assertEquals(100, sp.get("adherencePercentage"));
        assertEquals(100, daily.get("consistencyScore"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void holidayScheduleUsesDateSpecificStatusOverlaysAndExcludesFixedAndBreaks() {
        AppUser u = user(userB);
        LocalDate holidayDate = LocalDate.of(2026, 9, 15);

        HolidayOverride ho = new HolidayOverride(u, holidayDate, true);
        ho.promptAnswered = true;
        when(overrides.findByUserIdAndDate(userB, holidayDate)).thenReturn(Optional.of(ho));

        HolidaySchedule hs = new HolidaySchedule(u);
        hs.title = "Holiday";
        HolidayScheduleEntry p1 = new HolidayScheduleEntry(hs, "Morning Walk", "08:00", "09:00", null, null);
        p1.id = UUID.randomUUID();
        p1.scheduleType = "personal";
        HolidayScheduleEntry p2 = new HolidayScheduleEntry(hs, "Reading", "10:00", "11:00", null, null);
        p2.id = UUID.randomUUID();
        p2.scheduleType = "personal";
        HolidayScheduleEntry brk = new HolidayScheduleEntry(hs, "Nap", "14:00", "15:00", null, null);
        brk.id = UUID.randomUUID();
        brk.scheduleType = "break";
        hs.entries.addAll(List.of(p1, p2, brk));
        when(holidays.findByUserId(userB)).thenReturn(Optional.of(hs));

        HolidayEntryStatus s1 = new HolidayEntryStatus(u, p1, holidayDate, "done");
        when(holidayEntryStatuses.findByUserIdAndDate(userB, holidayDate)).thenReturn(List.of(s1));

        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        Map<String, Object> sp = (Map<String, Object>) daily.get("schedulePerformance");
        assertEquals(2, sp.get("totalPersonalActivities"));
        assertEquals(1, sp.get("completedActivities"));
        assertEquals(1, sp.get("pendingActivities"));
        assertEquals(50, sp.get("adherencePercentage"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void taskCompletionReflectsCompletedAtInTimezoneAndCountsOverdue() {
        AppUser u = user(userB);
        LocalDate today = LocalDate.of(2026, 9, 15);

        // Task scheduled yesterday, completed at 2026-09-14T20:00:00Z = 2026-09-15T01:30:00+05:30 (Asia/Kolkata!)
        Task completedToday = new Task();
        completedToday.id = UUID.randomUUID();
        completedToday.date = LocalDate.of(2026, 9, 14);
        completedToday.status = "completed";
        completedToday.completedAt = Instant.parse("2026-09-14T20:00:00Z");

        // Overdue task from Sept 13 still pending
        Task overdue = new Task();
        overdue.id = UUID.randomUUID();
        overdue.date = LocalDate.of(2026, 9, 13);
        overdue.status = "pending";

        when(tasks.findByUserIdAndDateBetween(eq(userB), eq(today), eq(today))).thenReturn(List.of());
        when(tasks.findByUserIdOrderByDateAscTimeAsc(userB)).thenReturn(List.of(completedToday, overdue));

        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        Map<String, Object> tp = (Map<String, Object>) daily.get("taskPerformance");
        assertEquals(1, tp.get("completedTasks"));
        assertEquals(1, tp.get("totalTasks"));
        assertEquals(100, tp.get("completionPercentage"));
        assertEquals(1, tp.get("overdueTasks"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void uncategorizedTimeInheritsCategoryFromLinkedTaskOrTimetableWithoutDoubleCounting() {
        AppUser u = user(userB);
        LocalDate d = LocalDate.of(2026, 9, 15);

        Category work = new Category(u, "Work", "#2563eb", "briefcase");
        work.id = UUID.randomUUID();
        Category study = new Category(u, "Study", "#059669", "book");
        study.id = UUID.randomUUID();

        Task linkedTask = new Task();
        linkedTask.id = UUID.randomUUID();
        linkedTask.category = work;

        TimetableMonth tm = new TimetableMonth(u, "2026-09");
        TimetableEntry linkedEntry = new TimetableEntry(tm, d, "Study Block", "09:00", "10:00", study, null, false);
        linkedEntry.id = UUID.randomUUID();
        tm.entries.add(linkedEntry);

        TimeRecord taskRec = rec(3);
        taskRec.taskId = linkedTask.id;
        taskRec.category = null;
        taskRec.date = d;

        TimeRecord ttRec = rec(19);
        ttRec.timetableEntryId = linkedEntry.id;
        ttRec.category = null;
        ttRec.date = d;

        when(categories.findByUserIdOrderByName(userB)).thenReturn(List.of(study, work));
        when(tasks.findByUserIdOrderByDateAscTimeAsc(userB)).thenReturn(List.of(linkedTask));
        when(months.findByUserId(userB)).thenReturn(List.of(tm));
        when(records.findByUserIdAndDateBetween(eq(userB), eq(d), eq(d))).thenReturn(List.of(taskRec, ttRec));

        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        assertEquals(22, daily.get("actualMinutes"));

        List<Map<String, Object>> dist = (List<Map<String, Object>>) daily.get("categoryDistribution");
        assertEquals(2, dist.size());
        assertFalse(dist.stream().anyMatch(m -> "Uncategorized".equals(m.get("name"))));
        assertTrue(dist.stream().anyMatch(m -> "Work".equals(m.get("name")) && Integer.valueOf(3).equals(m.get("minutes"))));
        assertTrue(dist.stream().anyMatch(m -> "Study".equals(m.get("name")) && Integer.valueOf(19).equals(m.get("minutes"))));
        int sum = dist.stream().mapToInt(m -> ((Number) m.get("minutes")).intValue()).sum();
        assertEquals(22, sum);
    }

    @Test
    @SuppressWarnings("unchecked")
    void scheduleLinkedTaskRoadmapAndLearningWorkIsAttributedWithoutDoubleCounting() {
        AppUser u = user(userB);
        LocalDate d = LocalDate.of(2026, 9, 15);

        TimetableMonth tm = new TimetableMonth(u, "2026-09");
        TimetableEntry college = new TimetableEntry(tm, d, "College", "09:00", "17:00", null, null, false);
        college.id = UUID.randomUUID();
        college.scheduleType = "fixed";
        tm.entries.add(college);

        Task dsaTask = new Task();
        dsaTask.id = UUID.randomUUID();
        dsaTask.title = "DSA Practice";
        dsaTask.status = "pending";

        LearningArea reactArea = new LearningArea();
        reactArea.id = UUID.randomUUID();
        reactArea.title = "React Learning";
        reactArea.status = "active";

        TimeRecord taskRec = rec(35);
        taskRec.id = UUID.randomUUID();
        taskRec.title = "DSA Practice";
        taskRec.timetableEntryId = college.id;
        taskRec.taskId = dsaTask.id;
        taskRec.date = d;

        TimeRecord learningRec = rec(25);
        learningRec.id = UUID.randomUUID();
        learningRec.title = "React Learning";
        learningRec.timetableEntryId = college.id;
        learningRec.learningAreaId = reactArea.id;
        learningRec.date = d;

        when(months.findByUserId(userB)).thenReturn(List.of(tm));
        when(tasks.findByUserIdOrderByDateAscTimeAsc(userB)).thenReturn(List.of(dsaTask));
        when(learningAreas.findByUserIdOrderByCreatedAtDesc(userB)).thenReturn(List.of(reactArea));
        when(records.findByUserIdAndDateBetween(eq(userB), eq(d), eq(d))).thenReturn(List.of(taskRec, learningRec));

        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        // Total tracked time is 35 + 25 = 60 (never double counted)
        assertEquals(60, daily.get("actualMinutes"));

        Map<String, Object> slw = (Map<String, Object>) daily.get("scheduleLinkedWork");
        assertEquals(60, slw.get("totalMinutes"));
        assertEquals(2, slw.get("sessionCount"));
        List<Map<String, Object>> bySched = (List<Map<String, Object>>) slw.get("bySchedule");
        assertEquals(1, bySched.size());
        assertEquals("College", bySched.get(0).get("scheduleTitle"));
        assertEquals(60, bySched.get(0).get("totalMinutes"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void scheduleStreakEndpointExcludesFixedAndBreaksAndCountsConsecutiveDays() {
        AppUser u = user(userB);
        LocalDate today = LocalDate.of(2026, 9, 15);
        LocalDate yesterday = LocalDate.of(2026, 9, 14);

        TimetableMonth tm = new TimetableMonth(u, "2026-09");
        TimetableEntry y1 = new TimetableEntry(tm, yesterday, "Study", "09:00", "10:00", null, null, false);
        y1.scheduleType = "personal";
        y1.status = "done";
        TimetableEntry yFixed = new TimetableEntry(tm, yesterday, "College", "10:00", "16:00", null, null, false);
        yFixed.scheduleType = "fixed";
        yFixed.status = "pending";

        TimetableEntry t1 = new TimetableEntry(tm, today, "Study", "09:00", "10:00", null, null, false);
        t1.scheduleType = "personal";
        t1.status = "done";
        TimetableEntry tBreak = new TimetableEntry(tm, today, "Lunch", "12:00", "13:00", null, null, false);
        tBreak.scheduleType = "break";
        tBreak.status = "pending";

        tm.entries.addAll(List.of(y1, yFixed, t1, tBreak));
        when(months.findByUserId(userB)).thenReturn(List.of(tm));

        Map<String, Object> streak = insights.scheduleStreak(u, "2026-09-15");
        assertEquals(2, streak.get("currentStreak"));
        assertEquals(2, streak.get("longestStreak"));
        assertEquals(2, streak.get("totalSuccessfulDays"));
        assertEquals(100, streak.get("todayCompletionPercentage"));
    }

    static TimeRecord rec(int minutes) {
        TimeRecord r = new TimeRecord();
        r.actualMinutes = minutes;
        return r;
    }

    static AppUser user(UUID id) {
        AppUser u = new AppUser(id + "@example.com", "u" + id.toString().substring(0, 8), "hash");
        u.id = id;
        return u;
    }
}
