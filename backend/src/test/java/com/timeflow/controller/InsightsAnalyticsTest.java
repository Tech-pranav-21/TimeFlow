package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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

    @Test
    @SuppressWarnings("unchecked")
    void weeklyAndMonthlyUseBulkHolidayQueriesWithoutPerDayNPlusOne() {
        AppUser u = user(userB);
        LocalDate d1 = LocalDate.of(2026, 9, 14);
        LocalDate d2 = LocalDate.of(2026, 9, 15);

        HolidaySchedule hs = new HolidaySchedule(u);
        hs.title = "Holiday Plan";
        HolidayScheduleEntry he1 = new HolidayScheduleEntry(hs, "Deep Work", "09:00", "10:00", null, null);
        he1.id = UUID.randomUUID();
        he1.scheduleType = "personal";
        hs.entries.add(he1);
        when(holidays.findByUserId(userB)).thenReturn(Optional.of(hs));

        HolidayOverride ov1 = new HolidayOverride(u, d1, true);
        ov1.promptAnswered = true;
        HolidayOverride ov2 = new HolidayOverride(u, d2, true);
        ov2.promptAnswered = true;

        HolidayEntryStatus st1 = new HolidayEntryStatus(u, he1, d1, "done");
        st1.executionTiming = "on_time";
        HolidayEntryStatus st2 = new HolidayEntryStatus(u, he1, d2, "done");
        st2.executionTiming = "delayed";

        when(overrides.findByUserIdAndDateBetween(eq(userB), any(), any())).thenReturn(List.of(ov1, ov2));
        when(holidayEntryStatuses.findByUserIdAndDateBetween(eq(userB), any(), any())).thenReturn(List.of(st1, st2));

        Map<String, Object> weekly = insights.weekly(u, "2026-09-15");
        Map<String, Object> weeklySched = (Map<String, Object>) weekly.get("schedulePerformance");
        assertEquals(2, weeklySched.get("totalPersonalActivities"));
        assertEquals(2, weeklySched.get("completedActivities"));
        assertEquals(1, weeklySched.get("onTimeCompletedActivities"));
        assertEquals(1, weeklySched.get("delayedStartActivities"));

        Map<String, Object> monthly = insights.monthly(u, "2026-09");
        Map<String, Object> monthlySched = (Map<String, Object>) monthly.get("schedulePerformance");
        assertEquals(2, monthlySched.get("totalPersonalActivities"));
        assertEquals(2, monthlySched.get("completedActivities"));
        assertEquals(1, monthlySched.get("onTimeCompletedActivities"));
        assertEquals(1, monthlySched.get("delayedStartActivities"));

        verify(overrides, never()).findByUserIdAndDate(eq(userB), eq(LocalDate.of(2026, 9, 1)));
        verify(holidayEntryStatuses, never()).findByUserIdAndDate(eq(userB), eq(LocalDate.of(2026, 9, 1)));
        verify(overrides, times(1)).findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 9)), eq(LocalDate.of(2026, 9, 15)));
        verify(overrides, times(1)).findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 1)), eq(LocalDate.of(2026, 9, 30)));
        verify(holidayEntryStatuses, times(1)).findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 9)), eq(LocalDate.of(2026, 9, 15)));
        verify(holidayEntryStatuses, times(1)).findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 1)), eq(LocalDate.of(2026, 9, 30)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void schedulePerformanceExposesOnTimeCompletedAndDelayedStartMetrics() {
        AppUser u = user(userB);
        LocalDate d = LocalDate.of(2026, 9, 15);
        TimetableMonth tm = new TimetableMonth(u, "2026-09");

        TimetableEntry onTimeDone = new TimetableEntry(tm, d, "OnTime", "09:00", "10:00", null, null, false);
        onTimeDone.scheduleType = "personal";
        onTimeDone.status = "done";
        onTimeDone.executionTiming = "on_time";

        TimetableEntry delayedAutoDone = new TimetableEntry(tm, d, "DelayedDone", "10:00", "11:00", null, null, false);
        delayedAutoDone.scheduleType = "personal";
        delayedAutoDone.status = "done";
        delayedAutoDone.executionTiming = "delayed";

        TimetableEntry activeDelayed = new TimetableEntry(tm, d, "ActiveDelayed", "11:00", "12:00", null, null, false);
        activeDelayed.scheduleType = "personal";
        activeDelayed.status = "delayed";
        activeDelayed.executionTiming = "delayed";

        TimetableEntry pending = new TimetableEntry(tm, d, "Pending", "13:00", "14:00", null, null, false);
        pending.scheduleType = "personal";
        pending.status = "pending";

        TimetableEntry notDone = new TimetableEntry(tm, d, "Missed", "14:00", "15:00", null, null, false);
        notDone.scheduleType = "personal";
        notDone.status = "not_done";

        tm.entries.addAll(List.of(onTimeDone, delayedAutoDone, activeDelayed, pending, notDone));
        when(months.findByUserIdAndMonthAndType(userB, "2026-09", "normal")).thenReturn(Optional.of(tm));

        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        Map<String, Object> sp = (Map<String, Object>) daily.get("schedulePerformance");
        assertEquals(5, sp.get("totalPersonalActivities"));
        assertEquals(2, sp.get("completedActivities"));
        assertEquals(1, sp.get("delayedActivities"));
        assertEquals(1, sp.get("pendingActivities"));
        assertEquals(1, sp.get("notDoneActivities"));
        assertEquals(1, sp.get("onTimeCompletedActivities"));
        assertEquals(2, sp.get("delayedStartActivities"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void dashboardTaskCountsIncludeOverdueTasksCompletedTodayConsistentWithDaily() {
        AppUser u = user(userB);
        LocalDate today = LocalDate.of(2026, 9, 15);

        Task dueTodayPending = new Task();
        dueTodayPending.id = UUID.randomUUID();
        dueTodayPending.title = "Today task";
        dueTodayPending.date = today;
        dueTodayPending.status = "pending";

        Task overdueCompletedToday = new Task();
        overdueCompletedToday.id = UUID.randomUUID();
        overdueCompletedToday.title = "Overdue done today";
        overdueCompletedToday.date = today.minusDays(2);
        overdueCompletedToday.status = "completed";
        overdueCompletedToday.completedAt = Instant.parse("2026-09-15T06:00:00Z");

        Task overdueStillOpen = new Task();
        overdueStillOpen.id = UUID.randomUUID();
        overdueStillOpen.title = "Still overdue";
        overdueStillOpen.date = today.minusDays(1);
        overdueStillOpen.status = "pending";

        when(tasks.findByUserIdOrderByDateAscTimeAsc(userB))
                .thenReturn(List.of(dueTodayPending, overdueCompletedToday, overdueStillOpen));
        when(tasks.findByUserIdAndDateBetween(eq(userB), eq(today), eq(today)))
                .thenReturn(List.of(dueTodayPending));

        Map<String, Object> dash = insights.dashboard(u, "2026-09-15");
        Map<String, Object> daily = insights.daily(u, "2026-09-15");
        Map<String, Object> dailyTasks = (Map<String, Object>) daily.get("taskPerformance");

        assertEquals(dailyTasks.get("completedTasks"), dash.get("completedTasksCount"));
        assertEquals(dailyTasks.get("totalTasks"), dash.get("totalTasksCount"));
        assertEquals(dailyTasks.get("completionPercentage"), dash.get("completionPercentage"));
        assertEquals(1, dash.get("completedTasksCount"));
        assertEquals(2, dash.get("totalTasksCount"));
        assertEquals(50, dash.get("completionPercentage"));
        assertEquals(1, dash.get("tasksDueTodayCount"));
        assertEquals(1, dash.get("overdueTasksCount"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void weeklyPeriodComparisonComputesWeekOverWeekChangesAndTimezoneTasks() {
        AppUser u = user(userB);
        // Current week: 2026-09-09..2026-09-15; Previous week: 2026-09-02..2026-09-08
        TimetableMonth tm = new TimetableMonth(u, "2026-09");
        TimetableEntry prevAct = new TimetableEntry(tm, LocalDate.of(2026, 9, 5), "Prev Study", "09:00", "10:00", null, null, false);
        prevAct.scheduleType = "personal";
        prevAct.status = "delayed"; // 50% adherence
        TimetableEntry currAct = new TimetableEntry(tm, LocalDate.of(2026, 9, 12), "Curr Study", "09:00", "10:00", null, null, false);
        currAct.scheduleType = "personal";
        currAct.status = "done"; // 100% adherence
        tm.entries.addAll(List.of(prevAct, currAct));
        when(months.findByUserIdAndMonthAndType(userB, "2026-09", "normal")).thenReturn(Optional.of(tm));

        TimeRecord prevRec = rec(120); // 2.0h
        prevRec.date = LocalDate.of(2026, 9, 5);
        TimeRecord currRec = rec(60);  // 1.0h
        currRec.date = LocalDate.of(2026, 9, 12);
        when(records.findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 2)), eq(LocalDate.of(2026, 9, 8))))
                .thenReturn(List.of(prevRec));
        when(records.findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 9)), eq(LocalDate.of(2026, 9, 15))))
                .thenReturn(List.of(currRec));

        // 2026-09-08T19:00:00Z = 2026-09-09T00:30:00+05:30 -> belongs to current week in Asia/Kolkata
        Task currTask = new Task();
        currTask.id = UUID.randomUUID();
        currTask.date = LocalDate.of(2026, 9, 8);
        currTask.status = "completed";
        currTask.completedAt = Instant.parse("2026-09-08T19:00:00Z");

        Task prevTask = new Task();
        prevTask.id = UUID.randomUUID();
        prevTask.date = LocalDate.of(2026, 9, 5);
        prevTask.status = "completed";
        prevTask.completedAt = Instant.parse("2026-09-05T10:00:00Z");

        when(tasks.findByUserIdOrderByDateAscTimeAsc(userB)).thenReturn(List.of(prevTask, currTask));

        Map<String, Object> weekly = insights.weekly(u, "2026-09-15");
        Map<String, Object> pc = (Map<String, Object>) weekly.get("periodComparison");
        assertEquals("week", pc.get("periodType"));
        assertEquals(m("startDate", "2026-09-09", "endDate", "2026-09-15"), pc.get("currentPeriod"));
        assertEquals(m("startDate", "2026-09-02", "endDate", "2026-09-08"), pc.get("previousPeriod"));

        Map<String, Object> adh = (Map<String, Object>) pc.get("scheduleAdherence");
        assertEquals(100.0, adh.get("current"));
        assertEquals(50.0, adh.get("previous"));
        assertEquals(50.0, adh.get("absoluteChange"));
        assertEquals(100.0, adh.get("percentageChange"));
        assertEquals("up", adh.get("direction"));

        Map<String, Object> hrs = (Map<String, Object>) pc.get("actualTrackedHours");
        assertEquals(1.0, hrs.get("current"));
        assertEquals(2.0, hrs.get("previous"));
        assertEquals(-1.0, hrs.get("absoluteChange"));
        assertEquals(-50.0, hrs.get("percentageChange"));
        assertEquals("down", hrs.get("direction"));

        Map<String, Object> tcomp = (Map<String, Object>) pc.get("taskCompletion");
        assertEquals(100.0, tcomp.get("current"));
        assertEquals(100.0, tcomp.get("previous"));
        assertEquals(0.0, tcomp.get("absoluteChange"));
        assertEquals("neutral", tcomp.get("direction"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void monthlyPeriodComparisonHandlesMonthBoundariesAndZeroOrUnavailablePeriods() {
        AppUser u = user(userB);
        // Current month: 2026-09 (30 days); Previous month: 2026-08 (31 days)
        TimetableMonth aug = new TimetableMonth(u, "2026-08"); // no personal activities
        TimetableMonth sep = new TimetableMonth(u, "2026-09");
        TimetableEntry sepAct = new TimetableEntry(sep, LocalDate.of(2026, 9, 10), "Sep Study", "09:00", "10:00", null, null, false);
        sepAct.scheduleType = "personal";
        sepAct.status = "done";
        sep.entries.add(sepAct);
        when(months.findByUserIdAndMonthAndType(userB, "2026-08", "normal")).thenReturn(Optional.of(aug));
        when(months.findByUserIdAndMonthAndType(userB, "2026-09", "normal")).thenReturn(Optional.of(sep));

        TimeRecord sepRec = rec(90); // 1.5h, while August has 0 tracked hours
        sepRec.date = LocalDate.of(2026, 9, 10);
        when(records.findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 8, 1)), eq(LocalDate.of(2026, 8, 31))))
                .thenReturn(List.of());
        when(records.findByUserIdAndDateBetween(eq(userB), eq(LocalDate.of(2026, 9, 1)), eq(LocalDate.of(2026, 9, 30))))
                .thenReturn(List.of(sepRec));

        Map<String, Object> monthly = insights.monthly(u, "2026-09");
        Map<String, Object> pc = (Map<String, Object>) monthly.get("periodComparison");
        assertEquals("month", pc.get("periodType"));
        assertEquals(m("startDate", "2026-09-01", "endDate", "2026-09-30"), pc.get("currentPeriod"));
        assertEquals(m("startDate", "2026-08-01", "endDate", "2026-08-31"), pc.get("previousPeriod"));

        // Previous period has no personal activities -> scheduleAdherence comparison unavailable
        Map<String, Object> adh = (Map<String, Object>) pc.get("scheduleAdherence");
        assertEquals(false, adh.get("available"));
        assertEquals("unavailable", adh.get("direction"));
        assertNull(adh.get("percentageChange"));

        // Previous tracked hours is 0 -> absoluteChange is +1.5h, percentageChange is null (no div by zero)
        Map<String, Object> hrs = (Map<String, Object>) pc.get("actualTrackedHours");
        assertEquals(true, hrs.get("available"));
        assertEquals(1.5, hrs.get("absoluteChange"));
        assertNull(hrs.get("percentageChange"));
        assertEquals("up", hrs.get("direction"));

        // Both months have 0 tasks -> unavailable
        Map<String, Object> tcomp = (Map<String, Object>) pc.get("taskCompletion");
        assertEquals(false, tcomp.get("available"));
        assertEquals("unavailable", tcomp.get("direction"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void plannedTimeDiagnosticsSeparatesMissedAndDelayedAcrossCategoriesTimeOfDayAndHolidays() {
        AppUser u = user(userB);
        LocalDate normalDay = LocalDate.of(2026, 9, 14);
        LocalDate holidayDay = LocalDate.of(2026, 9, 15);

        Category study = new Category(u, "Study", "#4a54d8", "book");
        study.id = UUID.randomUUID();

        TimetableMonth tm = new TimetableMonth(u, "2026-09");
        // 1. Not Done (morning, Study) -> missed = 1, missedPlannedMinutes = 60, delayedStart = 0
        TimetableEntry missedMorning = new TimetableEntry(tm, normalDay, "Missed Study", "08:00", "09:00", study, null, false);
        missedMorning.scheduleType = "personal";
        missedMorning.status = "not_done";

        // 2. Delayed start eventually done (afternoon, Study) -> missed = 0, delayedStart = 1
        TimetableEntry delayedDone = new TimetableEntry(tm, normalDay, "Late Done", "13:00", "14:30", study, null, false);
        delayedDone.scheduleType = "personal";
        delayedDone.status = "done";
        delayedDone.executionTiming = "delayed";

        // 3. Delayed start still delayed (evening, Uncategorized) -> missed = 0, delayedStart = 1
        TimetableEntry delayedOpen = new TimetableEntry(tm, normalDay, "Still Delayed", "18:00", "19:00", null, null, false);
        delayedOpen.scheduleType = "personal";
        delayedOpen.status = "delayed";
        delayedOpen.executionTiming = "delayed";

        // 4. On-time done (night, Study) -> neither missed nor delayed
        TimetableEntry onTimeDone = new TimetableEntry(tm, normalDay, "On Time", "21:30", "22:00", study, null, false);
        onTimeDone.scheduleType = "personal";
        onTimeDone.status = "done";
        onTimeDone.executionTiming = "on_time";

        // 5. Fixed & Break must be excluded
        TimetableEntry fixed = new TimetableEntry(tm, normalDay, "College", "10:00", "12:00", study, null, false);
        fixed.scheduleType = "fixed";
        fixed.status = "not_done";
        TimetableEntry brk = new TimetableEntry(tm, normalDay, "Break", "12:00", "13:00", null, null, false);
        brk.scheduleType = "break";
        brk.status = "not_done";

        tm.entries.addAll(List.of(missedMorning, delayedDone, delayedOpen, onTimeDone, fixed, brk));
        when(months.findByUserIdAndMonthAndType(userB, "2026-09", "normal")).thenReturn(Optional.of(tm));

        // Holiday override on Sept 15 with 1 Not Done entry (30m)
        HolidaySchedule hs = new HolidaySchedule(u);
        HolidayScheduleEntry heMissed = new HolidayScheduleEntry(hs, "Holiday Reading", "09:00", "09:30", study, null);
        heMissed.id = UUID.randomUUID();
        heMissed.scheduleType = "personal";
        HolidayScheduleEntry heFixed = new HolidayScheduleEntry(hs, "Holiday Fixed", "10:00", "11:00", study, null);
        heFixed.id = UUID.randomUUID();
        heFixed.scheduleType = "fixed";
        hs.entries.addAll(List.of(heMissed, heFixed));
        when(holidays.findByUserId(userB)).thenReturn(Optional.of(hs));

        HolidayOverride ov = new HolidayOverride(u, holidayDay, true);
        ov.promptAnswered = true;
        when(overrides.findByUserIdAndDateBetween(eq(userB), any(), any())).thenReturn(List.of(ov));
        HolidayEntryStatus hesMissed = new HolidayEntryStatus(u, heMissed, holidayDay, "not_done");
        when(holidayEntryStatuses.findByUserIdAndDateBetween(eq(userB), any(), any())).thenReturn(List.of(hesMissed));

        Map<String, Object> weekly = insights.weekly(u, "2026-09-15");
        Map<String, Object> diag = (Map<String, Object>) weekly.get("plannedTimeDiagnostics");

        assertEquals(5, diag.get("totalPersonalActivities"));
        assertEquals(270, diag.get("totalPlannedMinutes")); // 60 + 90 + 60 + 30 + 30
        assertEquals(2, diag.get("missedActivities"));
        assertEquals(90, diag.get("missedPlannedMinutes")); // 60 + 30 (delayed starts NOT lost)
        assertEquals(2, diag.get("delayedStartActivities"));

        List<Map<String, Object>> byCat = (List<Map<String, Object>>) diag.get("byCategory");
        assertEquals(2, byCat.size());
        assertEquals("Study", byCat.get(0).get("label"));
        assertEquals(4, byCat.get(0).get("activityCount"));
        assertEquals(2, byCat.get(0).get("missedCount"));
        assertEquals(90, byCat.get(0).get("missedPlannedMinutes"));
        assertEquals(1, byCat.get(0).get("delayedStartCount"));
        assertEquals("Uncategorized", byCat.get(1).get("label"));
        assertEquals(1, byCat.get(1).get("delayedStartCount"));

        List<Map<String, Object>> byTod = (List<Map<String, Object>>) diag.get("byTimeOfDay");
        assertEquals(List.of("morning", "afternoon", "evening", "night"), byTod.stream().map(x -> x.get("key")).toList());
        assertEquals(2, byTod.get(0).get("missedCount")); // morning: normalDay + holidayDay
        assertEquals(1, byTod.get(1).get("delayedStartCount")); // afternoon
        assertEquals(1, byTod.get(2).get("delayedStartCount")); // evening
        assertEquals(0, byTod.get(3).get("missedCount")); // night
        assertEquals(0, byTod.get(3).get("delayedStartCount"));

        // Regression check: schedulePerformance remains consistent
        Map<String, Object> sp = (Map<String, Object>) weekly.get("schedulePerformance");
        assertEquals(5, sp.get("totalPersonalActivities"));
        assertEquals(2, sp.get("completedActivities"));
        assertEquals(2, sp.get("notDoneActivities"));
        assertEquals(1, sp.get("delayedActivities"));
    }

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    @Test
    @SuppressWarnings("unchecked")
    void rangeAnalyticsValidatesDatesAndComputesAcrossMonthAndYearBoundaries() {
        AppUser u = user(userB);
        // Cross-year range: 2025-12-30 to 2026-01-02 (4 days)
        LocalDate start = LocalDate.of(2025, 12, 30);
        LocalDate end = LocalDate.of(2026, 1, 2);

        TimetableMonth dec = new TimetableMonth(u, "2025-12");
        TimetableEntry e1 = new TimetableEntry(dec, LocalDate.of(2025, 12, 31), "Year End Review", "10:00", "11:00", null, null, false);
        e1.scheduleType = "personal";
        e1.status = "done";
        TimetableEntry outBefore = new TimetableEntry(dec, LocalDate.of(2025, 12, 29), "Outside Before", "10:00", "11:00", null, null, false);
        outBefore.scheduleType = "personal";
        outBefore.status = "done";
        dec.entries.addAll(List.of(e1, outBefore));

        TimetableMonth jan = new TimetableMonth(u, "2026-01");
        TimetableEntry e2 = new TimetableEntry(jan, LocalDate.of(2026, 1, 1), "New Year Plan", "09:00", "10:30", null, null, false);
        e2.scheduleType = "personal";
        e2.status = "not_done";
        jan.entries.add(e2);

        when(months.findByUserIdAndMonthAndType(userB, "2025-12", "normal")).thenReturn(Optional.of(dec));
        when(months.findByUserIdAndMonthAndType(userB, "2026-01", "normal")).thenReturn(Optional.of(jan));

        TimeRecord recIn = rec(45);
        recIn.date = LocalDate.of(2026, 1, 1);
        when(records.findByUserIdAndDateBetween(eq(userB), eq(start), eq(end))).thenReturn(List.of(recIn));

        Map<String, Object> rangeRes = insights.range(u, "2025-12-30", "2026-01-02");
        assertEquals("2025-12-30", rangeRes.get("startDate"));
        assertEquals("2026-01-02", rangeRes.get("endDate"));
        assertEquals(4L, rangeRes.get("dayCount"));
        assertEquals("Asia/Kolkata", rangeRes.get("timezone"));
        assertEquals(150, rangeRes.get("plannedMinutes")); // 60 + 90 (outBefore excluded)
        assertEquals(45, rangeRes.get("actualMinutes"));

        Map<String, Object> sp = (Map<String, Object>) rangeRes.get("schedulePerformance");
        assertEquals(2, sp.get("totalPersonalActivities"));
        assertEquals(1, sp.get("completedActivities"));
        assertEquals(1, sp.get("notDoneActivities"));

        // Single-day empty range
        Map<String, Object> emptySingle = insights.range(u, "2025-11-05", "2025-11-05");
        assertEquals(1L, emptySingle.get("dayCount"));
        assertEquals(0, emptySingle.get("plannedMinutes"));
        assertEquals(0, emptySingle.get("actualMinutes"));

        // Validation: start > end, future endDate, malformed date
        assertThrows(IllegalArgumentException.class, () -> insights.range(u, "2026-01-05", "2026-01-01"));
        String futureDate = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(2).toString();
        assertThrows(IllegalArgumentException.class, () -> insights.range(u, "2026-01-01", futureDate));
        assertThrows(IllegalArgumentException.class, () -> insights.range(u, "not-a-date", "2026-01-01"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void scheduleStreakIncludesThirtyDayHistoryWithInProgressAndThresholdStates() {
        AppUser u = user(userB);
        LocalDate today = LocalDate.of(2026, 9, 15);
        TimetableMonth tm = new TimetableMonth(u, "2026-09");

        // Exact 80% day (4/5 done) on Sept 12
        LocalDate d80 = LocalDate.of(2026, 9, 12);
        for (int i = 0; i < 5; i++) {
            TimetableEntry e = new TimetableEntry(tm, d80, "Act " + i, "08:0" + i, "09:0" + i, null, null, false);
            e.scheduleType = "personal";
            e.status = i < 4 ? "done" : "not_done";
            tm.entries.add(e);
        }

        // Unsuccessful day (1/2 = 50%) on Sept 13
        LocalDate dFail = LocalDate.of(2026, 9, 13);
        TimetableEntry f1 = new TimetableEntry(tm, dFail, "Fail 1", "09:00", "10:00", null, null, false);
        f1.scheduleType = "personal";
        f1.status = "done";
        TimetableEntry f2 = new TimetableEntry(tm, dFail, "Fail 2", "10:00", "11:00", null, null, false);
        f2.scheduleType = "personal";
        f2.status = "not_done";
        tm.entries.addAll(List.of(f1, f2));

        // Sept 14: 0 eligible personal activities (only a Break) -> must NOT break streak
        TimetableEntry brk = new TimetableEntry(tm, LocalDate.of(2026, 9, 14), "Break", "12:00", "13:00", null, null, false);
        brk.scheduleType = "break";
        tm.entries.add(brk);

        // Sept 15 (today): in progress (1/2 done, 1 pending) -> isTodayInProgress = true, does not break streak
        TimetableEntry t1 = new TimetableEntry(tm, today, "T1", "09:00", "10:00", null, null, false);
        t1.scheduleType = "personal";
        t1.status = "done";
        TimetableEntry t2 = new TimetableEntry(tm, today, "T2", "10:00", "11:00", null, null, false);
        t2.scheduleType = "personal";
        t2.status = "pending";
        tm.entries.addAll(List.of(t1, t2));

        when(months.findByUserId(userB)).thenReturn(List.of(tm));

        Map<String, Object> streak = insights.scheduleStreak(u, "2026-09-15");
        assertEquals(0, streak.get("currentStreak"));
        assertEquals(1, streak.get("longestStreak"));
        assertEquals(1, streak.get("totalSuccessfulDays"));

        List<Map<String, Object>> thirty = (List<Map<String, Object>>) streak.get("thirtyDayHistory");
        assertEquals(30, thirty.size());
        assertEquals("2026-08-17", thirty.get(0).get("date"));
        assertEquals("2026-09-15", thirty.get(29).get("date"));

        Map<String, Object> day80 = thirty.stream().filter(x -> "2026-09-12".equals(x.get("date"))).findFirst().orElseThrow();
        assertEquals(80, day80.get("completionPercentage"));
        assertEquals(true, day80.get("isSuccessful"));

        Map<String, Object> dayFail = thirty.stream().filter(x -> "2026-09-13".equals(x.get("date"))).findFirst().orElseThrow();
        assertEquals(50, dayFail.get("completionPercentage"));
        assertEquals(false, dayFail.get("isSuccessful"));

        Map<String, Object> dayZero = thirty.stream().filter(x -> "2026-09-14".equals(x.get("date"))).findFirst().orElseThrow();
        assertEquals(false, dayZero.get("hasEligibleActivities"));

        Map<String, Object> dayToday = thirty.get(29);
        assertEquals(true, dayToday.get("isTodayInProgress"));
        assertEquals(false, dayToday.get("isFuture"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void dashboardConsolidatesQueriesAvoidsFullHistoryLoadsAndPreservesMetrics() {
        AppUser u = user(userB);
        LocalDate today = LocalDate.of(2026, 9, 15);
        TimetableEntryRepository timetableEntriesMock = mock(TimetableEntryRepository.class);
        InsightsController consolidated = new InsightsController(
                tasks, records, months, categories, roadmaps, holidays,
                holidayEntryStatuses, overrides, holidayDates, learningAreas, "Asia/Kolkata"
        );
        consolidated.timetableEntries = timetableEntriesMock;

        Task todayTask = new Task();
        todayTask.id = UUID.randomUUID();
        todayTask.title = "Today task";
        todayTask.date = today;
        todayTask.status = "pending";

        Task completedFromYesterday = new Task();
        completedFromYesterday.id = UUID.randomUUID();
        completedFromYesterday.title = "Yesterday done today";
        completedFromYesterday.date = today.minusDays(1);
        completedFromYesterday.status = "completed";
        completedFromYesterday.completedAt = Instant.parse("2026-09-15T06:00:00Z");

        TimeRecord todayRec = rec(60);
        todayRec.id = UUID.randomUUID();
        todayRec.title = "Deep work";
        todayRec.date = today;
        todayRec.startTime = Instant.parse("2026-09-15T04:00:00Z");
        todayRec.endTime = Instant.parse("2026-09-15T05:00:00Z");

        TimetableMonth tm = new TimetableMonth(u, "2026-09");
        TimetableEntry entry = new TimetableEntry(tm, today, "Focus", "09:00", "11:00", null, null, false);
        entry.id = UUID.randomUUID();
        entry.scheduleType = "personal";
        entry.status = "done";

        when(tasks.findByUserIdAndDateBetween(userB, today, today)).thenReturn(List.of(todayTask));
        when(tasks.findCompletedOutsideDateRangeByUserIdAndCompletedAtBetween(eq(userB), any(), any(), eq(today), eq(today)))
                .thenReturn(List.of(completedFromYesterday));
        when(tasks.countOverdueByUserIdAndDateBefore(userB, today)).thenReturn(2L);
        when(tasks.countDailyTaskStatsByUserIdAndDateBetween(eq(userB), any(), any()))
                .thenReturn(List.<Object[]>of(
                        new Object[]{today.minusDays(1), 3L, 2L},
                        new Object[]{today, 1L, 0L}
                ));

        when(records.findByUserIdAndDateBetween(userB, today, today)).thenReturn(List.of(todayRec));
        when(records.sumActualMinutesByUserIdAndDateBetween(eq(userB), any(), any())).thenReturn(240L);
        when(records.sumActualMinutesByDateForUser(userB))
                .thenReturn(List.<Object[]>of(
                        new Object[]{today.minusDays(2), 45L},
                        new Object[]{today.minusDays(1), 60L},
                        new Object[]{today, 60L}
                ));

        when(timetableEntriesMock.findNormalEntriesWithCategoryByUserIdAndDate(userB, today))
                .thenReturn(List.of(entry));
        when(timetableEntriesMock.findStreakEntryDataByUserIdAndDateUpTo(userB, today))
                .thenReturn(List.<Object[]>of(
                        new Object[]{today.minusDays(1), "personal", "done", null},
                        new Object[]{today, "personal", "done", null}
                ));
        when(overrides.findHolidayDatesByUserIdUpTo(userB, today)).thenReturn(List.of());

        Map<String, Object> dash = consolidated.dashboard(u, "2026-09-15");

        assertEquals(1, dash.get("completedTasksCount"));
        assertEquals(2, dash.get("totalTasksCount"));
        assertEquals(1, dash.get("tasksDueTodayCount"));
        assertEquals(2, dash.get("overdueTasksCount"));
        assertEquals(50, dash.get("completionPercentage"));
        assertEquals(120, dash.get("plannedTimeMinutes"));
        assertEquals(60, dash.get("actualTimeMinutes"));

        Map<String, Object> monthly = (Map<String, Object>) dash.get("monthlyProductivity");
        assertEquals(4.0, monthly.get("totalHours"));
        assertEquals(2, monthly.get("completedTasks"));
        assertEquals(50, monthly.get("completionPercentage"));

        Map<String, Object> consistency = (Map<String, Object>) dash.get("consistency");
        assertEquals(3L, consistency.get("totalDaysTracked"));
        assertEquals(3, consistency.get("currentStreak"));

        Map<String, Object> scheduleStreak = (Map<String, Object>) dash.get("scheduleStreak");
        assertEquals(2, scheduleStreak.get("currentStreak"));
        assertEquals(2, scheduleStreak.get("longestStreak"));
        assertEquals(2, scheduleStreak.get("totalSuccessfulDays"));

        // Verify no full-history entity-loading queries or duplicate lookups occurred
        verify(tasks, never()).findByUserIdOrderByDateAscTimeAsc(any());
        verify(records, never()).findByUserIdOrderByDateDescStartTimeDesc(any());
        verify(months, never()).findByUserId(any());
        verify(overrides, never()).findByUserId(any());
        verify(holidayEntryStatuses, never()).findByUserId(any());
        verify(overrides, times(1)).findByUserIdAndDate(userB, today);
        verify(roadmaps, times(1)).findByUserIdOrderByCreatedAtDesc(userB);
        verify(holidays, never()).findByUserId(any());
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
