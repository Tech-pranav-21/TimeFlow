package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Stage2BCCorrectiveTest {
    final UUID userAId = UUID.randomUUID();
    final UUID userBId = UUID.randomUUID();
    AppUser userA;
    AppUser userB;

    RoadmapRepository roadmaps;
    RoadmapTopicRepository topics;
    MonthlyRoadmapSelectionRepository selections;
    CategoryRepository categories;
    LearningAreaRepository areas;
    TimeRecordRepository records;
    ActiveTimerRepository timers;
    TaskRepository tasks;
    TimetableEntryRepository entries;

    RoadmapController roadmapCtrl;
    TimeTrackingController trackingCtrl;

    @BeforeEach
    void setup() {
        userA = new AppUser("a@example.com", "usera", "hash");
        userA.id = userAId;
        userB = new AppUser("b@example.com", "userb", "hash");
        userB.id = userBId;

        roadmaps = mock(RoadmapRepository.class);
        topics = mock(RoadmapTopicRepository.class);
        selections = mock(MonthlyRoadmapSelectionRepository.class);
        categories = mock(CategoryRepository.class);
        areas = mock(LearningAreaRepository.class);
        records = mock(TimeRecordRepository.class);
        timers = mock(ActiveTimerRepository.class);
        tasks = mock(TaskRepository.class);
        entries = mock(TimetableEntryRepository.class);

        roadmapCtrl = new RoadmapController(roadmaps, topics, selections, categories, areas);
        trackingCtrl = new TimeTrackingController(records, timers, categories, tasks, entries, areas, topics, "Asia/Kolkata");

        when(roadmaps.save(any())).thenAnswer(inv -> {
            Roadmap rm = inv.getArgument(0);
            if (rm.id == null) rm.id = UUID.randomUUID();
            return rm;
        });
        when(topics.save(any())).thenAnswer(inv -> {
            RoadmapTopic t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(records.save(any())).thenAnswer(inv -> {
            TimeRecord r = inv.getArgument(0);
            if (r.id == null) r.id = UUID.randomUUID();
            return r;
        });
    }

    @Test
    void multipleRoadmapsAreAllReturnedAndReorderingPersistsOrderIndex() {
        Roadmap rm1 = new Roadmap();
        rm1.id = UUID.randomUUID();
        rm1.user = userA;
        rm1.title = "DSA";
        rm1.month = "2026-12";

        Roadmap rm2 = new Roadmap();
        rm2.id = UUID.randomUUID();
        rm2.user = userA;
        rm2.title = "System Design";
        rm2.month = "2026-12";

        RoadmapTopic t1 = new RoadmapTopic();
        t1.id = UUID.randomUUID();
        t1.roadmap = rm1;
        t1.title = "Arrays";
        t1.month = "2026-12";
        t1.originalMonth = "2026-12";
        t1.orderIndex = 0;

        RoadmapTopic t2 = new RoadmapTopic();
        t2.id = UUID.randomUUID();
        t2.roadmap = rm1;
        t2.title = "Graphs";
        t2.month = "2026-12";
        t2.originalMonth = "2026-12";
        t2.orderIndex = 1;

        rm1.topics.add(t1);
        rm1.topics.add(t2);

        when(roadmaps.findByUserIdOrderByCreatedAtDesc(userAId)).thenReturn(List.of(rm2, rm1));
        when(roadmaps.findByIdAndUserId(rm1.id, userAId)).thenReturn(Optional.of(rm1));
        when(roadmaps.findByIdAndUserId(rm1.id, userBId)).thenReturn(Optional.empty());

        List<?> all = roadmapCtrl.list(userA);
        assertEquals(2, all.size());

        // Reorder t2 before t1
        Map<String, Object> reordered = roadmapCtrl.reorderTopics(
                userA, rm1.id, Map.of("topicIds", List.of(t2.id.toString(), t1.id.toString())));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> outTopics = (List<Map<String, Object>>) reordered.get("topics");
        assertEquals(t2.id.toString(), outTopics.get(0).get("id"));
        assertEquals(0, outTopics.get(0).get("orderIndex"));
        assertEquals(t1.id.toString(), outTopics.get(1).get("id"));
        assertEquals(1, outTopics.get(1).get("orderIndex"));

        // Cross-user reorder rejected
        assertThrows(NoSuchElementException.class, () ->
                roadmapCtrl.reorderTopics(userB, rm1.id, Map.of("topicIds", List.of(t1.id.toString()))));
    }

    @Test
    void sequentialLearningToTaskTimerSwitchPreservesPausedElapsedAndPreventsOverlap() {
        UUID areaId = UUID.randomUUID();
        LearningArea area = new LearningArea();
        area.id = areaId;
        area.user = userA;
        area.title = "Algorithms";

        UUID taskId = UUID.randomUUID();
        Task task = new Task();
        task.id = taskId;
        task.user = userA;
        task.title = "Write unit tests";

        ActiveTimer learningActive = new ActiveTimer();
        learningActive.id = UUID.randomUUID();
        learningActive.user = userA;
        learningActive.title = "Algorithms";
        learningActive.learningAreaId = areaId;
        learningActive.startTime = Instant.now().minusSeconds(600);
        learningActive.isPaused = true;
        learningActive.pausedAt = Instant.now().minusSeconds(120);
        learningActive.accumulatedPausedSeconds = 60;

        when(timers.findByUserId(userAId)).thenReturn(Optional.of(learningActive));

        // Stop Learning timer while paused -> excludes paused seconds (600 - 180 = 420s = 7m)
        Map<String, Object> savedLearning = trackingCtrl.stop(userA, Map.of());
        assertEquals(areaId.toString(), savedLearning.get("learningAreaId"));
        assertEquals(7, savedLearning.get("actualMinutes"));

        // Now no active timer -> starting Task timer succeeds
        when(timers.findByUserId(userAId)).thenReturn(Optional.empty());
        when(tasks.findByIdAndUserId(taskId, userAId)).thenReturn(Optional.of(task));
        when(timers.save(any())).thenAnswer(inv -> {
            ActiveTimer t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });

        Map<String, Object> startedTask = trackingCtrl.start(userA, Map.of(
                "title", "Write unit tests",
                "taskId", taskId.toString(),
                "plannedMinutes", 30
        ));
        assertEquals(taskId.toString(), startedTask.get("taskId"));
        assertNull(startedTask.get("learningAreaId"));
    }
}
