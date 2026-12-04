package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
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
    HolidayOverrideRepository overrides;
    DesignatedHolidayDateRepository holidayDates;
    InsightsController insights;

    @BeforeEach
    void setup() {
        tasks = mock(TaskRepository.class);
        records = mock(TimeRecordRepository.class);
        months = mock(TimetableMonthRepository.class);
        categories = mock(CategoryRepository.class);
        roadmaps = mock(RoadmapRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        overrides = mock(HolidayOverrideRepository.class);
        holidayDates = mock(DesignatedHolidayDateRepository.class);
        insights = new InsightsController(tasks, records, months, categories, roadmaps, holidays, overrides, holidayDates, "Asia/Kolkata");

        when(tasks.findByUserIdAndDateBetween(any(), any(), any())).thenReturn(List.of());
        when(records.findByUserIdAndDateBetween(any(), any(), any())).thenReturn(List.of());
        when(months.findByUserIdAndMonthAndType(any(), any(), any())).thenReturn(Optional.empty());
        when(overrides.findByUserIdAndDate(any(), any())).thenReturn(Optional.empty());
        when(categories.findByUserIdOrderByName(any())).thenReturn(List.of());
        when(holidays.findByUserId(any())).thenReturn(Optional.empty());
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
