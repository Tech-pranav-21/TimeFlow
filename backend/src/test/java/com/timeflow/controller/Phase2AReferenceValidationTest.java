package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.notification.NotificationService;
import com.timeflow.repository.*;
import com.timeflow.timetable.AvailableSlotsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Phase2AReferenceValidationTest {
    final UUID userId = UUID.randomUUID();
    final UUID foreignId = UUID.randomUUID();

    AppUser user;
    TaskRepository tasks;
    TimetableEntryRepository entries;
    TimetableMonthRepository months;
    LearningAreaRepository areas;
    RoadmapRepository roadmaps;
    RoadmapTopicRepository topics;
    MonthlyRoadmapSelectionRepository selections;
    CategoryRepository categories;
    TimeRecordRepository records;
    ActiveTimerRepository timers;
    HolidayScheduleRepository holidays;
    HolidayOverrideRepository overrides;
    AvailableSlotsService slots;

    TimeTrackingController tracking;
    TimetableController timetable;
    RoadmapController roadmapCtrl;

    @BeforeEach
    void setup() {
        user = new AppUser("user@example.com", "user1", "hash");
        user.id = userId;

        tasks = mock(TaskRepository.class);
        entries = mock(TimetableEntryRepository.class);
        months = mock(TimetableMonthRepository.class);
        areas = mock(LearningAreaRepository.class);
        roadmaps = mock(RoadmapRepository.class);
        topics = mock(RoadmapTopicRepository.class);
        selections = mock(MonthlyRoadmapSelectionRepository.class);
        categories = mock(CategoryRepository.class);
        records = mock(TimeRecordRepository.class);
        timers = mock(ActiveTimerRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        overrides = mock(HolidayOverrideRepository.class);
        slots = mock(AvailableSlotsService.class);

        tracking = new TimeTrackingController(records, timers, categories, tasks, entries, areas, topics, "Asia/Kolkata");
        timetable = new TimetableController(months, categories, holidays, overrides, tasks, areas, topics, slots, "Asia/Kolkata");
        roadmapCtrl = new RoadmapController(roadmaps, topics, selections, categories, areas);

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
        when(topics.save(any())).thenAnswer(inv -> {
            RoadmapTopic t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(months.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void trackingInheritsLearningAndRoadmapFromTaskAndCopiesOnStop() {
        UUID areaId = UUID.randomUUID();
        UUID topicId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();

        LearningArea area = new LearningArea();
        area.id = areaId;
        area.user = user;

        Roadmap rm = new Roadmap();
        rm.id = UUID.randomUUID();
        rm.user = user;
        rm.learningAreaId = areaId;

        RoadmapTopic topic = new RoadmapTopic();
        topic.id = topicId;
        topic.roadmap = rm;

        Task task = new Task();
        task.id = taskId;
        task.user = user;
        task.learningAreaId = areaId;
        task.roadmapTopicId = topicId;

        when(timers.findByUserId(userId)).thenReturn(Optional.empty());
        when(tasks.findByIdAndUserId(taskId, userId)).thenReturn(Optional.of(task));
        when(topics.findByIdAndRoadmapUserId(topicId, userId)).thenReturn(Optional.of(topic));

        Map<String, Object> started = tracking.start(user, Map.of("title", "Study task", "taskId", taskId.toString()));
        assertEquals(taskId.toString(), started.get("taskId"));
        assertEquals(areaId.toString(), started.get("learningAreaId"));
        assertEquals(topicId.toString(), started.get("roadmapTopicId"));

        ActiveTimer active = new ActiveTimer();
        active.id = UUID.randomUUID();
        active.user = user;
        active.title = "Study task";
        active.taskId = taskId;
        active.learningAreaId = areaId;
        active.roadmapTopicId = topicId;
        when(timers.findByUserId(userId)).thenReturn(Optional.of(active));

        Map<String, Object> stopped = tracking.stop(user, Map.of());
        assertEquals(areaId.toString(), stopped.get("learningAreaId"));
        assertEquals(topicId.toString(), stopped.get("roadmapTopicId"));
    }

    @Test
    void trackingRejectsContradictoryLearningAreaWithBadRequest() {
        UUID taskAreaId = UUID.randomUUID();
        UUID otherAreaId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();

        Task task = new Task();
        task.id = taskId;
        task.user = user;
        task.learningAreaId = taskAreaId;

        LearningArea otherArea = new LearningArea();
        otherArea.id = otherAreaId;
        otherArea.user = user;

        when(timers.findByUserId(userId)).thenReturn(Optional.empty());
        when(tasks.findByIdAndUserId(taskId, userId)).thenReturn(Optional.of(task));
        when(areas.findByIdAndUserId(otherAreaId, userId)).thenReturn(Optional.of(otherArea));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                tracking.start(user, Map.of(
                        "title", "Conflict",
                        "taskId", taskId.toString(),
                        "learningAreaId", otherAreaId.toString()
                )));
        assertTrue(ex.getMessage().contains("conflicts"));
    }

    @Test
    void trackingRejectsForeignLearningArea() {
        when(timers.findByUserId(userId)).thenReturn(Optional.empty());
        when(areas.findByIdAndUserId(foreignId, userId)).thenReturn(Optional.empty());

        assertThrows(NoSuchElementException.class, () ->
                tracking.start(user, Map.of("title", "Foreign", "learningAreaId", foreignId.toString())));
    }

    @Test
    void timetableEntryInheritsAndValidatesReferences() {
        LocalDate future = LocalDate.now().plusDays(3);
        String monthStr = future.toString().substring(0, 7);
        TimetableMonth tm = new TimetableMonth(user, monthStr);

        UUID areaId = UUID.randomUUID();
        UUID topicId = UUID.randomUUID();
        Roadmap rm = new Roadmap();
        rm.id = UUID.randomUUID();
        rm.user = user;
        rm.learningAreaId = areaId;
        RoadmapTopic topic = new RoadmapTopic();
        topic.id = topicId;
        topic.roadmap = rm;

        UUID otherAreaId = UUID.randomUUID();
        LearningArea otherArea = new LearningArea();
        otherArea.id = otherAreaId;
        otherArea.user = user;

        when(months.findByUserIdAndMonthAndType(userId, monthStr, "normal")).thenReturn(Optional.of(tm));
        when(topics.findByIdAndRoadmapUserId(topicId, userId)).thenReturn(Optional.of(topic));
        when(areas.findByIdAndUserId(otherAreaId, userId)).thenReturn(Optional.of(otherArea));

        // Inherits learningAreaId from roadmapTopic
        Map<String, Object> created = timetable.add(user, Map.of(
                "month", monthStr,
                "targetDateOnly", future.toString(),
                "entry", Map.of(
                        "title", "Study Topic",
                        "startTime", "10:00",
                        "endTime", "11:00",
                        "roadmapTopicId", topicId.toString()
                )
        ));
        assertEquals(topicId.toString(), created.get("roadmapTopicId"));
        assertEquals(areaId.toString(), created.get("learningAreaId"));

        // Rejects conflicting learningAreaId
        assertThrows(IllegalArgumentException.class, () ->
                timetable.add(user, Map.of(
                        "month", monthStr,
                        "targetDateOnly", future.toString(),
                        "entry", Map.of(
                                "title", "Conflict Topic",
                                "startTime", "12:00",
                                "endTime", "13:00",
                                "roadmapTopicId", topicId.toString(),
                                "learningAreaId", otherAreaId.toString()
                        )
                )));
    }

    @Test
    void roadmapPrerequisiteRejectsSelfCrossRoadmapAndCyclesAndReturnsStatus() {
        Roadmap rm1 = new Roadmap();
        rm1.id = UUID.randomUUID();
        rm1.user = user;
        Roadmap rm2 = new Roadmap();
        rm2.id = UUID.randomUUID();
        rm2.user = user;

        RoadmapTopic t1 = new RoadmapTopic();
        t1.id = UUID.randomUUID();
        t1.roadmap = rm1;
        t1.title = "Topic 1";
        t1.month = "2026-12";
        t1.originalMonth = "2026-12";
        t1.status = "pending";

        RoadmapTopic t2 = new RoadmapTopic();
        t2.id = UUID.randomUUID();
        t2.roadmap = rm1;
        t2.title = "Topic 2";
        t2.month = "2026-12";
        t2.originalMonth = "2026-12";
        t2.prerequisiteTopicId = t1.id;

        RoadmapTopic foreignRmTopic = new RoadmapTopic();
        foreignRmTopic.id = UUID.randomUUID();
        foreignRmTopic.roadmap = rm2;

        rm1.topics.add(t1);
        rm1.topics.add(t2);

        when(topics.findByIdAndRoadmapUserId(t1.id, userId)).thenReturn(Optional.of(t1));
        when(topics.findByIdAndRoadmapUserId(t2.id, userId)).thenReturn(Optional.of(t2));
        when(topics.findByIdAndRoadmapUserId(foreignRmTopic.id, userId)).thenReturn(Optional.of(foreignRmTopic));

        // Self-reference rejected
        assertThrows(IllegalArgumentException.class, () ->
                roadmapCtrl.updateTopic(user, t1.id, Map.of("prerequisiteTopicId", t1.id.toString())));

        // Cross-roadmap rejected
        assertThrows(IllegalArgumentException.class, () ->
                roadmapCtrl.updateTopic(user, t1.id, Map.of("prerequisiteTopicId", foreignRmTopic.id.toString())));

        // Cycle t1 -> t2 -> t1 rejected
        assertThrows(IllegalArgumentException.class, () ->
                roadmapCtrl.updateTopic(user, t1.id, Map.of("prerequisiteTopicId", t2.id.toString())));

        // Topic DTO includes prerequisiteTitle & prerequisiteStatus
        Map<String, Object> t2Out = roadmapCtrl.topic(t2);
        assertEquals(t1.id.toString(), t2Out.get("prerequisiteTopicId"));
        assertEquals("Topic 1", t2Out.get("prerequisiteTitle"));
        assertEquals("pending", t2Out.get("prerequisiteStatus"));
    }

    @Test
    void notificationPreferenceDefaultsAndUpdatesLearningReminders() {
        NotificationPreferenceRepository prefRepo = mock(NotificationPreferenceRepository.class);
        NotificationRepository notifRepo = mock(NotificationRepository.class);
        CustomReminderRepository remRepo = mock(CustomReminderRepository.class);
        NotificationDeliveryRepository deliveryRepo = mock(NotificationDeliveryRepository.class);
        NotificationPreference pref = new NotificationPreference(user);
        assertTrue(pref.learningReminders);

        when(prefRepo.findByUserId(userId)).thenReturn(Optional.of(pref));
        when(prefRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        NotificationService svc = new NotificationService(notifRepo, prefRepo, remRepo, deliveryRepo);
        NotificationPreference updated = svc.updatePreferences(user, Map.of("learningReminders", false));
        assertFalse(updated.learningReminders);
    }
}
