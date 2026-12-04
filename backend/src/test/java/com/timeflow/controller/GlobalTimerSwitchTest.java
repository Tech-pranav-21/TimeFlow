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

class GlobalTimerSwitchTest {
    final UUID userId = UUID.randomUUID();
    final UUID foreignTaskId = UUID.randomUUID();
    AppUser user;

    TimeRecordRepository records;
    ActiveTimerRepository timers;
    CategoryRepository categories;
    TaskRepository tasks;
    TimetableEntryRepository entries;
    LearningAreaRepository areas;
    RoadmapTopicRepository topics;

    TimeTrackingController controller;

    @BeforeEach
    void setup() {
        user = new AppUser("timer@example.com", "timeruser", "hash");
        user.id = userId;

        records = mock(TimeRecordRepository.class);
        timers = mock(ActiveTimerRepository.class);
        categories = mock(CategoryRepository.class);
        tasks = mock(TaskRepository.class);
        entries = mock(TimetableEntryRepository.class);
        areas = mock(LearningAreaRepository.class);
        topics = mock(RoadmapTopicRepository.class);

        controller = new TimeTrackingController(records, timers, categories, tasks, entries, areas, topics, "Asia/Kolkata");

        when(timers.save(any())).thenAnswer(inv -> {
            ActiveTimer t = inv.getArgument(0);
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
    void switchStartsDirectlyWhenNoTimerIsActive() {
        UUID taskId = UUID.randomUUID();
        Task task = new Task();
        task.id = taskId;
        task.user = user;
        task.title = "Implement Bubble";

        when(timers.findByUserId(userId)).thenReturn(Optional.empty());
        when(tasks.findByIdAndUserId(taskId, userId)).thenReturn(Optional.of(task));

        Map<String, Object> out = controller.switchTimer(user, Map.of(
                "title", "Implement Bubble",
                "taskId", taskId.toString(),
                "plannedMinutes", 45
        ));

        assertNull(out.get("stoppedRecord"));
        @SuppressWarnings("unchecked")
        Map<String, Object> active = (Map<String, Object>) out.get("active");
        assertEquals("Implement Bubble", active.get("title"));
        assertEquals(taskId.toString(), active.get("taskId"));
        verify(timers, never()).delete(any());
    }

    @Test
    void switchFromPausedLearningToTaskExcludesPausedDurationAndSavesLearningRecord() {
        UUID areaId = UUID.randomUUID();
        LearningArea area = new LearningArea();
        area.id = areaId;
        area.user = user;
        area.title = "Java DSA";

        UUID taskId = UUID.randomUUID();
        Task task = new Task();
        task.id = taskId;
        task.user = user;
        task.title = "Solve LeetCode";

        ActiveTimer learningActive = new ActiveTimer();
        learningActive.id = UUID.randomUUID();
        learningActive.user = user;
        learningActive.title = "Java DSA";
        learningActive.learningAreaId = areaId;
        learningActive.startTime = Instant.now().minusSeconds(900); // 15m wall-clock
        learningActive.isPaused = true;
        learningActive.pausedAt = Instant.now().minusSeconds(180); // 3m current pause
        learningActive.accumulatedPausedSeconds = 120; // 2m prior pause -> 10m active

        when(timers.findByUserId(userId)).thenReturn(Optional.of(learningActive));
        when(tasks.findByIdAndUserId(taskId, userId)).thenReturn(Optional.of(task));
        when(areas.findByIdAndUserId(areaId, userId)).thenReturn(Optional.of(area));

        Map<String, Object> out = controller.switchTimer(user, Map.of(
                "title", "Solve LeetCode",
                "taskId", taskId.toString(),
                "plannedMinutes", 30
        ));

        @SuppressWarnings("unchecked")
        Map<String, Object> stopped = (Map<String, Object>) out.get("stoppedRecord");
        assertNotNull(stopped);
        assertEquals("Java DSA", stopped.get("title"));
        assertEquals(areaId.toString(), stopped.get("learningAreaId"));
        assertEquals(10, stopped.get("actualMinutes"));

        @SuppressWarnings("unchecked")
        Map<String, Object> active = (Map<String, Object>) out.get("active");
        assertEquals("Solve LeetCode", active.get("title"));
        assertEquals(taskId.toString(), active.get("taskId"));
        assertNull(active.get("learningAreaId"));

        verify(timers).delete(learningActive);
        verify(timers).flush();
    }

    @Test
    void switchValidatesNewTimerBeforeStoppingExistingSession() {
        ActiveTimer existing = new ActiveTimer();
        existing.id = UUID.randomUUID();
        existing.user = user;
        existing.title = "Running Session";
        existing.startTime = Instant.now().minusSeconds(300);

        when(timers.findByUserId(userId)).thenReturn(Optional.of(existing));
        when(tasks.findByIdAndUserId(foreignTaskId, userId)).thenReturn(Optional.empty());

        // Foreign taskId fails ownership BEFORE existing timer is deleted or saved
        assertThrows(NoSuchElementException.class, () ->
                controller.switchTimer(user, Map.of(
                        "title", "Hijack",
                        "taskId", foreignTaskId.toString(),
                        "plannedMinutes", 30
                )));

        verify(timers, never()).delete(any());
        verify(records, never()).save(any());
    }
}
