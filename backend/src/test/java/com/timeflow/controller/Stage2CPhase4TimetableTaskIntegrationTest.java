package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.timetable.AvailableSlotsService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Stage2CPhase4TimetableTaskIntegrationTest {
    final UUID userAId = UUID.randomUUID();
    final UUID userBId = UUID.randomUUID();
    AppUser userA;
    AppUser userB;

    TimetableMonthRepository months;
    CategoryRepository categories;
    HolidayScheduleRepository holidays;
    HolidayOverrideRepository overrides;
    TaskRepository tasks;
    LearningAreaRepository areas;
    RoadmapTopicRepository topics;
    WorkingDayRepository workingDays;
    EntityManager em;

    AvailableSlotsService slotsService;
    TimetableController timetableCtrl;

    @BeforeEach
    void setup() {
        userA = new AppUser("a@example.com", "usera", "hash");
        userA.id = userAId;
        userB = new AppUser("b@example.com", "userb", "hash");
        userB.id = userBId;

        months = mock(TimetableMonthRepository.class);
        categories = mock(CategoryRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        overrides = mock(HolidayOverrideRepository.class);
        tasks = mock(TaskRepository.class);
        areas = mock(LearningAreaRepository.class);
        topics = mock(RoadmapTopicRepository.class);
        workingDays = mock(WorkingDayRepository.class);
        em = mock(EntityManager.class);

        slotsService = new AvailableSlotsService(months, holidays, overrides, tasks, workingDays, em);
        timetableCtrl = new TimetableController(
                months, categories, holidays, overrides, tasks, areas, topics, slotsService, "UTC");

        when(months.save(any())).thenAnswer(inv -> {
            TimetableMonth m = inv.getArgument(0);
            if (m.id == null) m.id = UUID.randomUUID();
            return m;
        });
        when(months.saveAndFlush(any())).thenAnswer(inv -> {
            TimetableMonth m = inv.getArgument(0);
            for (TimetableEntry e : m.entries) {
                if (e.id == null) e.id = UUID.randomUUID();
            }
            return m;
        });
    }

    @Test
    void pinsUnpinsAndDeletesTimetableEntryWithoutDeletingTaskAndValidatesOwnership() {
        LocalDate tomorrow = LocalDate.now(java.time.ZoneId.of("UTC")).plusDays(1);
        String ym = tomorrow.toString().substring(0, 7);

        TimetableMonth month = new TimetableMonth(userA, ym);
        month.id = UUID.randomUUID();

        UUID areaId = UUID.randomUUID();
        LearningArea area = new LearningArea();
        area.id = areaId;
        area.user = userA;

        Task taskA = new Task();
        taskA.id = UUID.randomUUID();
        taskA.user = userA;
        taskA.title = "Finish Graphs";
        taskA.date = tomorrow;
        taskA.time = "10:00";
        taskA.learningAreaId = areaId;

        when(months.findByUserIdAndMonthAndType(userAId, ym, "normal")).thenReturn(Optional.of(month));
        when(tasks.findByIdAndUserId(taskA.id, userAId)).thenReturn(Optional.of(taskA));
        when(areas.findByIdAndUserId(areaId, userAId)).thenReturn(Optional.of(area));

        // Pin taskA to a new timetable entry (inherits learningAreaId)
        Map<String, Object> added = timetableCtrl.add(userA, Map.of(
                "month", ym,
                "targetDateOnly", tomorrow.toString(),
                "entry", Map.of(
                        "title", "Graphs Session",
                        "startTime", "10:00",
                        "endTime", "11:00",
                        "taskId", taskA.id.toString()
                )
        ));
        assertEquals(taskA.id.toString(), added.get("taskId"));
        assertEquals(areaId.toString(), added.get("learningAreaId"));

        UUID entryId = UUID.fromString((String) added.get("id"));

        // Foreign user cannot pin userA's task
        TimetableMonth monthB = new TimetableMonth(userB, ym);
        monthB.id = UUID.randomUUID();
        when(months.findByUserIdAndMonthAndType(userBId, ym, "normal")).thenReturn(Optional.of(monthB));
        assertThrows(NoSuchElementException.class, () -> timetableCtrl.add(userB, Map.of(
                "month", ym,
                "targetDateOnly", tomorrow.toString(),
                "entry", Map.of(
                        "title", "Steal Task",
                        "startTime", "10:00",
                        "endTime", "11:00",
                        "taskId", taskA.id.toString()
                )
        )));

        // Unpin taskA via updateEntry(taskId = null)
        Map<String, Object> updates = new HashMap<>();
        updates.put("taskId", null);
        Map<String, Object> unpinned = timetableCtrl.updateEntry(userA, entryId, Map.of(
                "month", ym,
                "updates", updates
        ));
        assertNull(unpinned.get("taskId"));

        // Delete timetable entry never deletes taskA
        Map<String, Object> deleted = timetableCtrl.deleteEntry(userA, entryId, ym);
        assertEquals(true, deleted.get("success"));
        verify(tasks, never()).delete(any());
        verify(tasks, never()).deleteById(any());
    }

    @Test
    void availableSlotsDoesNotDoubleCountPinnedTask() {
        LocalDate date = LocalDate.of(2026, 12, 10);
        String ym = "2026-12";

        Task pinnedTask = new Task();
        pinnedTask.id = UUID.randomUUID();
        pinnedTask.user = userA;
        pinnedTask.title = "Pinned Study";
        pinnedTask.date = date;
        pinnedTask.time = "09:00";
        pinnedTask.estimatedTimeMinutes = 60;

        Task unpinnedTask = new Task();
        unpinnedTask.id = UUID.randomUUID();
        unpinnedTask.user = userA;
        unpinnedTask.title = "Standalone Task";
        unpinnedTask.date = date;
        unpinnedTask.time = "14:00";
        unpinnedTask.estimatedTimeMinutes = 30;

        TimetableMonth month = new TimetableMonth(userA, ym);
        month.id = UUID.randomUUID();
        TimetableEntry pinnedEntry = new TimetableEntry(month, date, "Pinned Study", "09:00", "10:00", null, null, true);
        pinnedEntry.id = UUID.randomUUID();
        pinnedEntry.taskId = pinnedTask.id;
        month.entries.add(pinnedEntry);

        when(overrides.findByUserIdAndDate(userAId, date)).thenReturn(Optional.empty());
        when(months.findByUserIdAndMonthAndType(userAId, ym, "normal")).thenReturn(Optional.of(month));
        when(tasks.findByUserIdAndDateBetween(userAId, date, date)).thenReturn(List.of(pinnedTask, unpinnedTask));

        Map<String, Object> res = slotsService.availableSlots(userA, date);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> occupied = (List<Map<String, Object>>) res.get("occupiedSlots");
        assertEquals(2, occupied.size()); // 1 pinnedEntry + 1 unpinnedTask (pinnedTask is NOT double-counted)
        assertEquals(90, res.get("totalOccupiedMinutes"));
    }
}
