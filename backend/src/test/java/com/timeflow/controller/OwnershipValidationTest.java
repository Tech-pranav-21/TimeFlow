package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OwnershipValidationTest {
    final UUID userB = UUID.randomUUID();
    final UUID foreignId = UUID.randomUUID();
    final UUID ownedId = UUID.randomUUID();

    TaskRepository taskRepo;
    CategoryRepository categories;
    RoadmapTopicRepository topics;
    LearningAreaRepository areas;
    TimeRecordRepository records;
    ActiveTimerRepository timers;
    TimetableEntryRepository entries;
    RoadmapRepository roadmaps;
    MonthlyRoadmapSelectionRepository selections;

    TaskController tasks;
    TimeTrackingController time;
    RoadmapController roadmapCtrl;

    @BeforeEach
    void setup() {
        taskRepo = mock(TaskRepository.class);
        categories = mock(CategoryRepository.class);
        topics = mock(RoadmapTopicRepository.class);
        areas = mock(LearningAreaRepository.class);
        records = mock(TimeRecordRepository.class);
        timers = mock(ActiveTimerRepository.class);
        entries = mock(TimetableEntryRepository.class);
        roadmaps = mock(RoadmapRepository.class);
        selections = mock(MonthlyRoadmapSelectionRepository.class);

        tasks = new TaskController(taskRepo, categories, topics, areas);
        time = new TimeTrackingController(records, timers, categories, taskRepo, entries, "Asia/Kolkata");
        roadmapCtrl = new RoadmapController(roadmaps, topics, selections, categories, areas);

        when(taskRepo.save(any())).thenAnswer(inv -> {
            Task t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(records.save(any())).thenAnswer(inv -> {
            TimeRecord t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(timers.save(any())).thenAnswer(inv -> {
            ActiveTimer t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(roadmaps.save(any())).thenAnswer(inv -> {
            Roadmap t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(timers.findByUserId(any())).thenReturn(Optional.empty());
    }

    @Test
    void taskRejectsForeignLearningAreaAndTopic() {
        AppUser b = user(userB);
        Map<String, Object> areaBody = taskBody();
        areaBody.put("learningAreaId", foreignId.toString());
        when(areas.findByIdAndUserId(foreignId, userB)).thenReturn(Optional.empty());
        assertThrows(NoSuchElementException.class, () -> tasks.create(b, areaBody));

        Map<String, Object> topicBody = taskBody();
        topicBody.put("roadmapTopicId", foreignId.toString());
        when(topics.findByIdAndRoadmapUserId(foreignId, userB)).thenReturn(Optional.empty());
        assertThrows(NoSuchElementException.class, () -> tasks.create(b, topicBody));
    }

    @Test
    void taskAcceptsOwnLearningAreaAndTopic() {
        AppUser b = user(userB);
        when(areas.findByIdAndUserId(ownedId, userB)).thenReturn(Optional.of(new LearningArea()));
        when(topics.findByIdAndRoadmapUserId(ownedId, userB)).thenReturn(Optional.of(new RoadmapTopic()));
        Map<String, Object> body = taskBody();
        body.put("learningAreaId", ownedId.toString());
        body.put("roadmapTopicId", ownedId.toString());
        Map<String, Object> out = (Map<String, Object>) tasks.create(b, body).getBody();
        assertEquals(ownedId.toString(), out.get("learningAreaId"));
        assertEquals(ownedId.toString(), out.get("roadmapTopicId"));
    }

    @Test
    void taskUpdateRejectsForeignIds() {
        AppUser b = user(userB);
        Task existing = new Task();
        existing.id = UUID.randomUUID();
        existing.user = b;
        existing.title = "t";
        existing.date = java.time.LocalDate.parse("2026-09-16");
        when(taskRepo.findByIdAndUserId(existing.id, userB)).thenReturn(Optional.of(existing));
        when(areas.findByIdAndUserId(foreignId, userB)).thenReturn(Optional.empty());
        assertThrows(NoSuchElementException.class, () -> tasks.update(b, existing.id, Map.of("learningAreaId", foreignId.toString())));
    }

    @Test
    void timeRecordAndTimerRejectForeignTaskAndEntry() {
        AppUser b = user(userB);
        when(taskRepo.findByIdAndUserId(foreignId, userB)).thenReturn(Optional.empty());
        when(entries.findByIdAndTimetableMonthUserId(foreignId, userB)).thenReturn(Optional.empty());

        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("title", "work");
        rec.put("actualMinutes", 10);
        rec.put("taskId", foreignId.toString());
        assertThrows(NoSuchElementException.class, () -> time.add(b, rec));

        rec.remove("taskId");
        rec.put("timetableEntryId", foreignId.toString());
        assertThrows(NoSuchElementException.class, () -> time.add(b, rec));

        Map<String, Object> start = Map.of("title", "work", "taskId", foreignId.toString());
        assertThrows(NoSuchElementException.class, () -> time.start(b, start));
        assertThrows(NoSuchElementException.class, () -> time.start(b, Map.of("title", "work", "timetableEntryId", foreignId.toString())));
    }

    @Test
    void timeRecordAndTimerAcceptOwnTaskAndEntry() {
        AppUser b = user(userB);
        when(taskRepo.findByIdAndUserId(ownedId, userB)).thenReturn(Optional.of(new Task()));
        TimetableEntry ownEntry = new TimetableEntry(new TimetableMonth(b, "2026-09"), java.time.LocalDate.parse("2026-09-16"), "t", "09:00", "10:00", null, null, false);
        when(entries.findByIdAndTimetableMonthUserId(ownedId, userB)).thenReturn(Optional.of(ownEntry));

        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("title", "work");
        rec.put("actualMinutes", 10);
        rec.put("taskId", ownedId.toString());
        rec.put("timetableEntryId", ownedId.toString());
        Map<String, Object> saved = (Map<String, Object>) time.add(b, rec).getBody();
        assertEquals(ownedId.toString(), saved.get("taskId"));
        assertEquals(ownedId.toString(), saved.get("timetableEntryId"));

        Map<String, Object> timer = time.start(b, Map.of("title", "work", "taskId", ownedId.toString(), "timetableEntryId", ownedId.toString()));
        assertEquals(ownedId.toString(), timer.get("taskId"));
        assertEquals(ownedId.toString(), timer.get("timetableEntryId"));
    }

    @Test
    void roadmapRejectsForeignLearningAreaAndAcceptsOwn() {
        AppUser b = user(userB);
        when(areas.findByIdAndUserId(foreignId, userB)).thenReturn(Optional.empty());
        assertThrows(NoSuchElementException.class, () -> roadmapCtrl.create(b, Map.of("title", "r", "learningAreaId", foreignId.toString())));

        when(areas.findByIdAndUserId(ownedId, userB)).thenReturn(Optional.of(new LearningArea()));
        Map<String, Object> out = (Map<String, Object>) roadmapCtrl.create(b, Map.of("title", "r", "learningAreaId", ownedId.toString())).getBody();
        assertEquals(ownedId.toString(), out.get("learningAreaId"));

        Roadmap existing = new Roadmap();
        existing.id = UUID.randomUUID();
        existing.user = b;
        existing.title = "r";
        when(roadmaps.findByIdAndUserId(existing.id, userB)).thenReturn(Optional.of(existing));
        when(areas.findByIdAndUserId(foreignId, userB)).thenReturn(Optional.empty());
        assertThrows(NoSuchElementException.class, () -> roadmapCtrl.update(b, existing.id, Map.of("learningAreaId", foreignId.toString())));
    }

    @Test
    void monthlySelectionAlreadyUsesUserScopedRoadmapLookup() {
        AppUser b = user(userB);
        when(roadmaps.findByIdAndUserId(foreignId, userB)).thenReturn(Optional.empty());
        assertThrows(NoSuchElementException.class,
                () -> roadmapCtrl.setSelection(b, Map.of("month", "2026-09", "roadmapId", foreignId.toString())));
    }

    static AppUser user(UUID id) {
        AppUser u = new AppUser(id + "@example.com", "u" + id.toString().substring(0, 8), "hash");
        u.id = id;
        return u;
    }

    static Map<String, Object> taskBody() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("title", "Task");
        r.put("date", "2026-09-16");
        return r;
    }
}
