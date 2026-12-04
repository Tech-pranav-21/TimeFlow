package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.timetable.AvailableSlotsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Phase2BLearningIntegrationTest {
    final UUID userId = UUID.randomUUID();
    final UUID foreignAreaId = UUID.randomUUID();

    AppUser user;
    LearningAreaRepository areas;
    CategoryRepository categories;
    TimeRecordRepository records;
    ActiveTimerRepository timers;
    TaskRepository tasks;
    RoadmapRepository roadmaps;
    RoadmapTopicRepository topics;
    TimetableEntryRepository entries;
    TimetableMonthRepository months;
    HolidayScheduleRepository holidays;
    HolidayOverrideRepository overrides;
    AvailableSlotsService slots;

    LearningController learningCtrl;
    TimeTrackingController trackingCtrl;
    TimetableController timetableCtrl;

    @BeforeEach
    void setup() {
        user = new AppUser("learn@example.com", "learner", "hash");
        user.id = userId;

        areas = mock(LearningAreaRepository.class);
        categories = mock(CategoryRepository.class);
        records = mock(TimeRecordRepository.class);
        timers = mock(ActiveTimerRepository.class);
        tasks = mock(TaskRepository.class);
        roadmaps = mock(RoadmapRepository.class);
        topics = mock(RoadmapTopicRepository.class);
        entries = mock(TimetableEntryRepository.class);
        months = mock(TimetableMonthRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        overrides = mock(HolidayOverrideRepository.class);
        slots = mock(AvailableSlotsService.class);

        learningCtrl = new LearningController(areas, categories, records, tasks, roadmaps);
        trackingCtrl = new TimeTrackingController(records, timers, categories, tasks, entries, areas, topics, "Asia/Kolkata");
        timetableCtrl = new TimetableController(months, categories, holidays, overrides, tasks, areas, topics, slots, "Asia/Kolkata");
    }

    @Test
    void learningTrackedMinutesAggregatesDistinctRecordsAcrossDirectTopicAndLegacyTaskPaths() {
        UUID areaId = UUID.randomUUID();
        LearningArea area = new LearningArea();
        area.id = areaId;
        area.user = user;
        area.title = "System Design";
        area.totalHoursSpent = 4.5; // manual baseline preserved

        UUID roadmapId = UUID.randomUUID();
        Roadmap rm = new Roadmap();
        rm.id = roadmapId;
        rm.user = user;
        rm.learningAreaId = areaId;

        UUID topicId = UUID.randomUUID();
        RoadmapTopic topic = new RoadmapTopic();
        topic.id = topicId;
        topic.roadmap = rm;
        topic.title = "Caching";
        rm.topics.add(topic);

        UUID directTaskId = UUID.randomUUID();
        Task directTask = new Task();
        directTask.id = directTaskId;
        directTask.user = user;
        directTask.learningAreaId = areaId;

        UUID topicTaskId = UUID.randomUUID();
        Task topicTask = new Task();
        topicTask.id = topicTaskId;
        topicTask.user = user;
        topicTask.roadmapTopicId = topicId;

        // 1) Direct learningAreaId (40m)
        TimeRecord r1 = rec(40);
        r1.learningAreaId = areaId;

        // 2) Linked via roadmapTopicId (30m)
        TimeRecord r2 = rec(30);
        r2.roadmapTopicId = topicId;

        // 3) Legacy task.learningAreaId fallback (25m)
        TimeRecord r3 = rec(25);
        r3.taskId = directTaskId;

        // 4) Legacy task.roadmapTopicId fallback (20m)
        TimeRecord r4 = rec(20);
        r4.taskId = topicTaskId;

        // 5) Matches ALL paths simultaneously -> MUST be counted only ONCE (50m, not 150m!)
        TimeRecord r5 = rec(50);
        r5.learningAreaId = areaId;
        r5.roadmapTopicId = topicId;
        r5.taskId = directTaskId;

        when(areas.findByUserIdOrderByCreatedAtDesc(userId)).thenReturn(List.of(area));
        when(records.findByUserIdOrderByDateDescStartTimeDesc(userId)).thenReturn(List.of(r1, r2, r3, r4, r5));
        when(roadmaps.findByUserIdOrderByCreatedAtDesc(userId)).thenReturn(List.of(rm));
        when(tasks.findByUserIdOrderByDateAscTimeAsc(userId)).thenReturn(List.of(directTask, topicTask));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> result = (List<Map<String, Object>>) learningCtrl.list(user);
        assertEquals(1, result.size());
        assertEquals(165, result.get(0).get("trackedMinutes")); // 40 + 30 + 25 + 20 + 50
        assertEquals(4.5, result.get(0).get("totalHoursSpent")); // manual baseline untouched
    }

    @Test
    void timeRecordsAndTimetableEntriesIncludeLinkedLearningAndTopicTitles() {
        UUID areaId = UUID.randomUUID();
        LearningArea area = new LearningArea();
        area.id = areaId;
        area.user = user;
        area.title = "Distributed Systems";

        UUID topicId = UUID.randomUUID();
        Roadmap rm = new Roadmap();
        rm.id = UUID.randomUUID();
        rm.user = user;
        rm.learningAreaId = areaId;
        RoadmapTopic topic = new RoadmapTopic();
        topic.id = topicId;
        topic.roadmap = rm;
        topic.title = "Consensus";

        TimeRecord rec = rec(60);
        rec.learningAreaId = areaId;
        rec.roadmapTopicId = topicId;

        when(records.findByUserIdOrderByDateDescStartTimeDesc(userId)).thenReturn(List.of(rec));
        when(areas.findByUserIdOrderByCreatedAtDesc(userId)).thenReturn(List.of(area));
        when(topics.findByIdAndRoadmapUserId(topicId, userId)).thenReturn(Optional.of(topic));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> recList = (List<Map<String, Object>>) trackingCtrl.list(user);
        assertEquals("Distributed Systems", recList.get(0).get("learningAreaTitle"));
        assertEquals("Consensus", recList.get(0).get("roadmapTopicTitle"));

        TimetableMonth tm = new TimetableMonth(user, "2026-12");
        TimetableEntry entry = new TimetableEntry(tm, LocalDate.of(2026, 12, 10), "Study", "09:00", "10:00", null, null, true);
        entry.id = UUID.randomUUID();
        entry.learningAreaId = areaId;
        entry.roadmapTopicId = topicId;
        tm.entries.add(entry);
        when(months.findByUserIdAndMonthAndType(userId, "2026-12", "normal")).thenReturn(Optional.of(tm));

        Map<String, Object> tt = timetableCtrl.get(user, "2026-12");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entriesOut = (List<Map<String, Object>>) tt.get("entries");
        assertEquals("Distributed Systems", entriesOut.get(0).get("learningAreaTitle"));
        assertEquals("Consensus", entriesOut.get(0).get("roadmapTopicTitle"));
    }

    @Test
    void timetableRejectsUnauthorizedLearningAreaReference() {
        LocalDate future = LocalDate.now().plusDays(2);
        String monthStr = future.toString().substring(0, 7);
        when(months.findByUserIdAndMonthAndType(userId, monthStr, "normal"))
                .thenReturn(Optional.of(new TimetableMonth(user, monthStr)));
        when(areas.findByIdAndUserId(foreignAreaId, userId)).thenReturn(Optional.empty());

        assertThrows(NoSuchElementException.class, () ->
                timetableCtrl.add(user, Map.of(
                        "month", monthStr,
                        "targetDateOnly", future.toString(),
                        "entry", Map.of(
                                "title", "Unauthorized Study",
                                "startTime", "10:00",
                                "endTime", "11:00",
                                "learningAreaId", foreignAreaId.toString()
                        )
                )));
    }

    private TimeRecord rec(int minutes) {
        TimeRecord r = new TimeRecord();
        r.id = UUID.randomUUID();
        r.user = user;
        r.title = "Session";
        r.actualMinutes = minutes;
        r.plannedMinutes = minutes;
        r.date = LocalDate.of(2026, 12, 4);
        r.startTime = Instant.parse("2026-12-04T09:00:00Z");
        r.endTime = Instant.parse("2026-12-04T10:00:00Z");
        return r;
    }
}
