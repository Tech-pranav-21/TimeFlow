package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Stage2CPhase1IntegrationTest {
    final UUID userAId = UUID.randomUUID();
    final UUID userBId = UUID.randomUUID();
    AppUser userA;
    AppUser userB;

    TaskRepository tasks;
    CategoryRepository categories;
    RoadmapRepository roadmaps;
    RoadmapTopicRepository topics;
    LearningAreaRepository areas;
    MonthlyRoadmapSelectionRepository selections;
    TimeRecordRepository records;
    TimetableMonthRepository months;
    HolidayScheduleRepository holidays;
    HolidayOverrideRepository holidayOverrides;
    DesignatedHolidayDateRepository designatedHolidayDates;
    UserRepository users;
    ActiveTimerRepository activeTimers;
    ProfileController profileController;

    TaskController taskCtrl;
    RoadmapController roadmapCtrl;
    InsightsController insightsCtrl;
    DataController dataCtrl;

    @BeforeEach
    void setup() {
        userA = new AppUser("a@example.com", "usera", "hash");
        userA.id = userAId;
        userB = new AppUser("b@example.com", "userb", "hash");
        userB.id = userBId;

        tasks = mock(TaskRepository.class);
        categories = mock(CategoryRepository.class);
        roadmaps = mock(RoadmapRepository.class);
        topics = mock(RoadmapTopicRepository.class);
        areas = mock(LearningAreaRepository.class);
        selections = mock(MonthlyRoadmapSelectionRepository.class);
        records = mock(TimeRecordRepository.class);
        months = mock(TimetableMonthRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        holidayOverrides = mock(HolidayOverrideRepository.class);
        designatedHolidayDates = mock(DesignatedHolidayDateRepository.class);
        users = mock(UserRepository.class);
        activeTimers = mock(ActiveTimerRepository.class);
        profileController = mock(ProfileController.class);

        taskCtrl = new TaskController(tasks, categories, topics, areas);
        roadmapCtrl = new RoadmapController(roadmaps, topics, selections, categories, areas);
        insightsCtrl = new InsightsController(
                tasks, records, months, categories, roadmaps,
                holidays, holidayOverrides, designatedHolidayDates, "UTC");
        dataCtrl = new DataController(
                users, tasks, records, roadmaps, areas, categories,
                months, holidays, holidayOverrides, selections, activeTimers, profileController);

        when(tasks.save(any())).thenAnswer(inv -> {
            Task t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(topics.save(any())).thenAnswer(inv -> {
            RoadmapTopic t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
    }

    @Test
    void insightsDistinguishesHolidayFromNormalEntriesAndIncludesCurrentActivityLinks() {
        LocalDate today = LocalDate.now(ZoneId.of("UTC"));
        String ym = today.toString().substring(0, 7);

        UUID areaId = UUID.randomUUID();
        UUID topicId = UUID.randomUUID();

        TimetableMonth month = new TimetableMonth(userA, ym);
        month.id = UUID.randomUUID();
        TimetableEntry normalEntry = new TimetableEntry(month, today, "Deep Work", "00:00", "23:59", null, null, false);
        normalEntry.id = UUID.randomUUID();
        normalEntry.learningAreaId = areaId;
        normalEntry.roadmapTopicId = topicId;
        month.entries.add(normalEntry);

        when(tasks.findByUserIdAndDateBetween(eq(userAId), any(), any())).thenReturn(List.of());
        when(records.findByUserIdAndDateBetween(eq(userAId), any(), any())).thenReturn(List.of());
        when(months.findByUserIdAndMonthAndType(userAId, ym, "normal")).thenReturn(Optional.of(month));
        when(holidayOverrides.findByUserIdAndDate(userAId, today)).thenReturn(Optional.empty());
        when(roadmaps.findByUserIdOrderByCreatedAtDesc(userAId)).thenReturn(List.of());

        Map<String, Object> normalDash = insightsCtrl.dashboard(userA, today.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> normalCurrent = (Map<String, Object>) normalDash.get("currentActivity");
        assertNotNull(normalCurrent);
        assertEquals(false, normalCurrent.get("isHolidayEntry"));
        assertEquals(normalEntry.id.toString(), normalCurrent.get("timetableEntryId"));
        assertEquals(areaId.toString(), normalCurrent.get("learningAreaId"));
        assertEquals(topicId.toString(), normalCurrent.get("roadmapTopicId"));

        // Now enable holiday schedule for today
        HolidaySchedule hs = new HolidaySchedule(userA);
        hs.id = UUID.randomUUID();
        HolidayScheduleEntry hse = new HolidayScheduleEntry(hs, "Holiday Rest", "00:00", "23:59", null, null);
        hse.id = UUID.randomUUID();
        hs.entries.add(hse);

        HolidayOverride ho = new HolidayOverride(userA, today, true);
        when(holidayOverrides.findByUserIdAndDate(userAId, today)).thenReturn(Optional.of(ho));
        when(holidays.findByUserId(userAId)).thenReturn(Optional.of(hs));

        Map<String, Object> holidayDash = insightsCtrl.dashboard(userA, today.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> holidayCurrent = (Map<String, Object>) holidayDash.get("currentActivity");
        assertNotNull(holidayCurrent);
        assertEquals(true, holidayCurrent.get("isHolidayEntry"));
        assertEquals(true, holidayCurrent.get("isHolidaySchedule"));
        assertNull(holidayCurrent.get("timetableEntryId"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> schedule = (List<Map<String, Object>>) holidayDash.get("todaySchedule");
        assertEquals(1, schedule.size());
        assertEquals(true, schedule.get(0).get("isHolidayEntry"));
    }

    @Test
    void dataExportIncludesCrossModuleLinks() {
        UUID taskId = UUID.randomUUID();
        UUID areaId = UUID.randomUUID();
        UUID topicId = UUID.randomUUID();
        UUID prereqId = UUID.randomUUID();

        TimeRecord rec = new TimeRecord();
        rec.id = UUID.randomUUID();
        rec.user = userA;
        rec.title = "Study";
        rec.taskId = taskId;
        rec.learningAreaId = areaId;
        rec.roadmapTopicId = topicId;
        rec.plannedMinutes = 30;
        rec.actualMinutes = 25;
        rec.startTime = Instant.now().minusSeconds(1500);
        rec.endTime = Instant.now();
        rec.date = LocalDate.now();

        TimetableMonth tm = new TimetableMonth(userA, "2026-12");
        tm.id = UUID.randomUUID();
        TimetableEntry entry = new TimetableEntry(tm, LocalDate.of(2026, 12, 5), "Session", "09:00", "10:00", null, null, true);
        entry.id = UUID.randomUUID();
        entry.taskId = taskId;
        entry.learningAreaId = areaId;
        entry.roadmapTopicId = topicId;
        tm.entries.add(entry);

        Roadmap rm = new Roadmap();
        rm.id = UUID.randomUUID();
        rm.user = userA;
        rm.title = "Roadmap";
        RoadmapTopic topic = new RoadmapTopic();
        topic.id = topicId;
        topic.roadmap = rm;
        topic.title = "Topic 2";
        topic.month = "2026-12";
        topic.originalMonth = "2026-12";
        topic.prerequisiteTopicId = prereqId;
        rm.topics.add(topic);

        when(categories.findByUserIdOrderByName(userAId)).thenReturn(List.of());
        when(tasks.findByUserIdOrderByDateAscTimeAsc(userAId)).thenReturn(List.of());
        when(records.findByUserIdOrderByDateDescStartTimeDesc(userAId)).thenReturn(List.of(rec));
        when(timetableMonthsHelper(tm)).thenReturn(List.of(tm));
        when(holidays.findByUserId(userAId)).thenReturn(Optional.empty());
        when(holidayOverrides.findByUserId(userAId)).thenReturn(List.of());
        when(roadmaps.findByUserIdOrderByCreatedAtDesc(userAId)).thenReturn(List.of(rm));
        when(selections.findByUserId(userAId)).thenReturn(List.of());
        when(areas.findByUserIdOrderByCreatedAtDesc(userAId)).thenReturn(List.of());

        Map<String, Object> exported = dataCtrl.export(userA);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> recsOut = (List<Map<String, Object>>) exported.get("timeRecords");
        assertEquals(areaId.toString(), recsOut.get(0).get("learningAreaId"));
        assertEquals(topicId.toString(), recsOut.get(0).get("roadmapTopicId"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> monthsOut = (List<Map<String, Object>>) exported.get("timetableMonths");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entriesOut = (List<Map<String, Object>>) monthsOut.get(0).get("entries");
        assertEquals(taskId.toString(), entriesOut.get(0).get("taskId"));
        assertEquals(areaId.toString(), entriesOut.get(0).get("learningAreaId"));
        assertEquals(topicId.toString(), entriesOut.get(0).get("roadmapTopicId"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rmsOut = (List<Map<String, Object>>) exported.get("roadmaps");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> topicsOut = (List<Map<String, Object>>) rmsOut.get(0).get("topics");
        assertEquals(prereqId.toString(), topicsOut.get(0).get("prerequisiteTopicId"));
    }

    private List<TimetableMonth> timetableMonthsHelper(TimetableMonth tm) {
        return months.findByUserId(userAId);
    }

    @Test
    void taskControllerInheritsLearningAreaAndRejectsContradictions() {
        LearningArea areaA = new LearningArea();
        areaA.id = UUID.randomUUID();
        areaA.user = userA;

        LearningArea areaB = new LearningArea();
        areaB.id = UUID.randomUUID();
        areaB.user = userA;

        Roadmap rm = new Roadmap();
        rm.id = UUID.randomUUID();
        rm.user = userA;
        rm.learningAreaId = areaA.id;

        RoadmapTopic topic = new RoadmapTopic();
        topic.id = UUID.randomUUID();
        topic.roadmap = rm;
        topic.title = "Trees";
        topic.month = "2026-12";
        topic.originalMonth = "2026-12";

        when(topics.findByIdAndRoadmapUserId(topic.id, userAId)).thenReturn(Optional.of(topic));
        when(areas.findByIdAndUserId(areaA.id, userAId)).thenReturn(Optional.of(areaA));
        when(areas.findByIdAndUserId(areaB.id, userAId)).thenReturn(Optional.of(areaB));

        // Inherit learningAreaId from roadmapTopicId
        Map<String, Object> created = (Map<String, Object>) taskCtrl.create(userA, Map.of(
                "title", "Practice Trees",
                "date", "2026-12-05",
                "roadmapTopicId", topic.id.toString()
        )).getBody();
        assertNotNull(created);
        assertEquals(areaA.id.toString(), created.get("learningAreaId"));
        assertEquals(topic.id.toString(), created.get("roadmapTopicId"));

        // Contradictory learningAreaId rejected with IllegalArgumentException (HTTP 400)
        assertThrows(IllegalArgumentException.class, () -> taskCtrl.create(userA, Map.of(
                "title", "Conflict Task",
                "date", "2026-12-05",
                "roadmapTopicId", topic.id.toString(),
                "learningAreaId", areaB.id.toString()
        )));

        // Cross-user topic rejected with NoSuchElementException (HTTP 404)
        assertThrows(NoSuchElementException.class, () -> taskCtrl.create(userB, Map.of(
                "title", "Foreign Task",
                "date", "2026-12-05",
                "roadmapTopicId", topic.id.toString()
        )));
    }

    @Test
    void roadmapControllerEnforcesPrerequisiteCompletionBeforeDependentCompletion() {
        Roadmap rm = new Roadmap();
        rm.id = UUID.randomUUID();
        rm.user = userA;
        rm.title = "DSA";

        RoadmapTopic prereq = new RoadmapTopic();
        prereq.id = UUID.randomUUID();
        prereq.roadmap = rm;
        prereq.title = "Arrays";
        prereq.month = "2026-12";
        prereq.originalMonth = "2026-12";
        prereq.status = "pending";

        RoadmapTopic dependent = new RoadmapTopic();
        dependent.id = UUID.randomUUID();
        dependent.roadmap = rm;
        dependent.title = "Trees";
        dependent.month = "2026-12";
        dependent.originalMonth = "2026-12";
        dependent.status = "pending";
        dependent.prerequisiteTopicId = prereq.id;

        when(topics.findByIdAndRoadmapUserId(prereq.id, userAId)).thenReturn(Optional.of(prereq));
        when(topics.findByIdAndRoadmapUserId(dependent.id, userAId)).thenReturn(Optional.of(dependent));

        // Cannot complete dependent while prerequisite is pending
        assertThrows(IllegalArgumentException.class, () ->
                roadmapCtrl.updateTopic(userA, dependent.id, Map.of("status", "completed")));

        // Editing title still works while prerequisite is incomplete
        Map<String, Object> edited = roadmapCtrl.updateTopic(userA, dependent.id, Map.of("title", "Binary Trees"));
        assertEquals("Binary Trees", edited.get("title"));

        // Complete prerequisite first
        roadmapCtrl.updateTopic(userA, prereq.id, Map.of("status", "completed"));
        assertEquals("completed", prereq.status);

        // Now dependent can be completed
        Map<String, Object> completed = roadmapCtrl.updateTopic(userA, dependent.id, Map.of("status", "completed"));
        assertEquals("completed", completed.get("status"));
    }
}
