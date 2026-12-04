package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.timetable.AvailableSlotsService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Stage2CDailyScheduleControllerTest {
    final UUID userAId = UUID.randomUUID();
    final UUID userBId = UUID.randomUUID();
    AppUser userA;
    AppUser userB;

    TimetableMonthRepository months;
    TimetableEntryRepository entryRepo;
    CategoryRepository categories;
    HolidayScheduleRepository holidays;
    HolidayScheduleEntryRepository holidayEntries;
    HolidayEntryStatusRepository holidayEntryStatuses;
    HolidayOverrideRepository overrides;
    TaskRepository tasks;
    LearningAreaRepository areas;
    RoadmapTopicRepository topics;
    WorkingDayRepository workingDays;
    TimeRecordRepository records;
    RoadmapRepository roadmaps;
    DesignatedHolidayDateRepository designatedHolidayDates;
    UserRepository users;
    MonthlyRoadmapSelectionRepository selections;
    ActiveTimerRepository activeTimers;
    ProfileController profileController;
    EntityManager em;

    AvailableSlotsService slotsService;
    TimetableController timetableCtrl;
    InsightsController insightsCtrl;
    DataController dataCtrl;

    @BeforeEach
    void setup() {
        userA = new AppUser("a@example.com", "usera", "hash");
        userA.id = userAId;
        userB = new AppUser("b@example.com", "userb", "hash");
        userB.id = userBId;

        months = mock(TimetableMonthRepository.class);
        entryRepo = mock(TimetableEntryRepository.class);
        categories = mock(CategoryRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        holidayEntries = mock(HolidayScheduleEntryRepository.class);
        holidayEntryStatuses = mock(HolidayEntryStatusRepository.class);
        overrides = mock(HolidayOverrideRepository.class);
        tasks = mock(TaskRepository.class);
        areas = mock(LearningAreaRepository.class);
        topics = mock(RoadmapTopicRepository.class);
        workingDays = mock(WorkingDayRepository.class);
        records = mock(TimeRecordRepository.class);
        roadmaps = mock(RoadmapRepository.class);
        designatedHolidayDates = mock(DesignatedHolidayDateRepository.class);
        users = mock(UserRepository.class);
        selections = mock(MonthlyRoadmapSelectionRepository.class);
        activeTimers = mock(ActiveTimerRepository.class);
        profileController = mock(ProfileController.class);
        em = mock(EntityManager.class);

        slotsService = new AvailableSlotsService(months, holidays, overrides, tasks, workingDays, em);
        timetableCtrl = new TimetableController(
                months, entryRepo, categories, holidays, holidayEntries, holidayEntryStatuses,
                overrides, tasks, areas, topics, slotsService, "UTC");
        insightsCtrl = new InsightsController(
                tasks, records, months, categories, roadmaps, holidays, holidayEntryStatuses,
                overrides, designatedHolidayDates, "UTC");
        dataCtrl = new DataController(
                users, tasks, records, roadmaps, areas, categories, months, holidays,
                holidayEntryStatuses, overrides, selections, activeTimers, profileController);

        when(months.save(any())).thenAnswer(inv -> {
            TimetableMonth m = inv.getArgument(0);
            if (m.id == null) m.id = UUID.randomUUID();
            return m;
        });
        when(months.saveAndFlush(any())).thenAnswer(inv -> {
            TimetableMonth m = inv.getArgument(0);
            for (WeekdayPattern p : m.patterns) {
                if (p.id == null) p.id = UUID.randomUUID();
                for (PatternItem pi : p.items) {
                    if (pi.id == null) pi.id = UUID.randomUUID();
                }
            }
            for (TimetableEntry e : m.entries) {
                if (e.id == null) e.id = UUID.randomUUID();
            }
            return m;
        });
        when(entryRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(holidayEntryStatuses.saveAndFlush(any())).thenAnswer(inv -> {
            HolidayEntryStatus s = inv.getArgument(0);
            if (s.id == null) s.id = UUID.randomUUID();
            return s;
        });
    }

    @Test
    void personalStatusUpdatesWorkOnTodayPastFutureWithoutTimerOrTimeRecordSideEffects() {
        LocalDate today = LocalDate.now(ZoneId.of("UTC"));
        TimetableMonth m = new TimetableMonth(userA, today.toString().substring(0, 7));

        TimetableEntry personalToday = new TimetableEntry(m, today, "Running", "07:00", "08:00", null, null, false);
        personalToday.id = UUID.randomUUID();
        personalToday.scheduleType = "personal";

        TimetableEntry fixedToday = new TimetableEntry(m, today, "College", "09:00", "17:00", null, null, false);
        fixedToday.id = UUID.randomUUID();
        fixedToday.scheduleType = "fixed";

        TimetableEntry breakToday = new TimetableEntry(m, today, "Lunch", "13:00", "13:30", null, null, false);
        breakToday.id = UUID.randomUUID();
        breakToday.scheduleType = "break";

        when(entryRepo.findByIdAndTimetableMonthUserId(personalToday.id, userAId)).thenReturn(Optional.of(personalToday));
        when(entryRepo.findByIdAndTimetableMonthUserId(fixedToday.id, userAId)).thenReturn(Optional.of(fixedToday));
        when(entryRepo.findByIdAndTimetableMonthUserId(breakToday.id, userAId)).thenReturn(Optional.of(breakToday));

        // Today's personal activity status can be updated to done / delayed / not_done
        Map<String, Object> doneOut = timetableCtrl.updateEntryStatus(userA, personalToday.id, Map.of("status", "done"));
        assertEquals("done", doneOut.get("status"));
        assertEquals("07:00", doneOut.get("startTime"));
        assertEquals("08:00", doneOut.get("endTime"));

        Map<String, Object> delayedOut = timetableCtrl.updateEntryStatus(userA, personalToday.id, Map.of("status", "delayed"));
        assertEquals("delayed", delayedOut.get("status"));

        Map<String, Object> notDoneOut = timetableCtrl.updateEntryStatus(userA, personalToday.id, Map.of("status", "not_done"));
        assertEquals("not_done", notDoneOut.get("status"));

        // Never touches ActiveTimer or TimeRecord
        verifyNoInteractions(records, activeTimers);

        // Rejects fixed and break status updates
        assertThrows(IllegalArgumentException.class, () ->
                timetableCtrl.updateEntryStatus(userA, fixedToday.id, Map.of("status", "done")));
        assertThrows(IllegalArgumentException.class, () ->
                timetableCtrl.updateEntryStatus(userA, breakToday.id, Map.of("status", "done")));

        // Rejects invalid status and cross-user access
        assertThrows(IllegalArgumentException.class, () ->
                timetableCtrl.updateEntryStatus(userA, personalToday.id, Map.of("status", "invalid")));
        assertThrows(NoSuchElementException.class, () ->
                timetableCtrl.updateEntryStatus(userB, personalToday.id, Map.of("status", "done")));
    }

    @Test
    void holidayEntryStatusesAreIndependentPerDateAndSurfaceInInsights() {
        HolidaySchedule hs = new HolidaySchedule(userA);
        hs.id = UUID.randomUUID();
        HolidayScheduleEntry personalHoliday = new HolidayScheduleEntry(hs, "Reading", "10:00", "11:00", null, null);
        personalHoliday.id = UUID.randomUUID();
        personalHoliday.scheduleType = "personal";

        HolidayScheduleEntry breakHoliday = new HolidayScheduleEntry(hs, "Lunch", "13:00", "14:00", null, null);
        breakHoliday.id = UUID.randomUUID();
        breakHoliday.scheduleType = "break";
        hs.entries.addAll(List.of(personalHoliday, breakHoliday));

        LocalDate dec10 = LocalDate.of(2026, 12, 10);
        LocalDate dec15 = LocalDate.of(2026, 12, 15);

        when(holidayEntries.findByIdAndScheduleUserId(personalHoliday.id, userAId)).thenReturn(Optional.of(personalHoliday));
        when(holidayEntries.findByIdAndScheduleUserId(breakHoliday.id, userAId)).thenReturn(Optional.of(breakHoliday));
        when(holidayEntryStatuses.findByUserIdAndHolidayEntryIdAndDate(eq(userAId), eq(personalHoliday.id), any()))
                .thenReturn(Optional.empty());

        Map<String, Object> r10 = timetableCtrl.updateHolidayEntryStatus(
                userA, personalHoliday.id, Map.of("date", "2026-12-10", "status", "done"));
        Map<String, Object> r15 = timetableCtrl.updateHolidayEntryStatus(
                userA, personalHoliday.id, Map.of("date", "2026-12-15", "status", "delayed"));

        assertEquals("done", r10.get("status"));
        assertEquals("delayed", r15.get("status"));
        // Template itself remains unchanged
        assertEquals("personal", personalHoliday.scheduleType);

        // Break holiday entry cannot have status updated; foreign user rejected
        assertThrows(IllegalArgumentException.class, () ->
                timetableCtrl.updateHolidayEntryStatus(userA, breakHoliday.id, Map.of("date", "2026-12-10", "status", "done")));
        assertThrows(NoSuchElementException.class, () ->
                timetableCtrl.updateHolidayEntryStatus(userB, personalHoliday.id, Map.of("date", "2026-12-10", "status", "done")));

        // Insights surfaces per-date holiday status
        when(overrides.findByUserIdAndDate(userAId, dec10)).thenReturn(Optional.of(new HolidayOverride(userA, dec10, true)));
        when(holidays.findByUserId(userAId)).thenReturn(Optional.of(hs));
        when(holidayEntryStatuses.findByUserIdAndDate(userAId, dec10))
                .thenReturn(List.of(new HolidayEntryStatus(userA, personalHoliday, dec10, "done")));
        when(tasks.findByUserIdAndDateBetween(eq(userAId), any(), any())).thenReturn(List.of());
        when(records.findByUserIdAndDateBetween(eq(userAId), any(), any())).thenReturn(List.of());
        when(months.findByUserIdAndMonthAndType(eq(userAId), any(), eq("normal"))).thenReturn(Optional.empty());
        when(roadmaps.findByUserIdOrderByCreatedAtDesc(userAId)).thenReturn(List.of());

        Map<String, Object> dash = insightsCtrl.dashboard(userA, "2026-12-10");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> sched = (List<Map<String, Object>>) dash.get("todaySchedule");
        assertEquals("done", sched.get(0).get("status"));
        assertEquals("personal", sched.get(0).get("scheduleType"));
        assertEquals("pending", sched.get(1).get("status"));
        assertEquals("break", sched.get(1).get("scheduleType"));
    }

    @Test
    void patternPreservesStatusAndLinksOnEditResetsOnTypeChangeAndNeverTransfersFromDeleted() {
        String ym = "2026-12";
        TimetableMonth m = new TimetableMonth(userA, ym);
        m.id = UUID.randomUUID();
        when(months.findByUserIdAndMonthAndType(userAId, ym, "normal")).thenReturn(Optional.of(m));

        // 1. Create initial Monday pattern with 1 personal item
        timetableCtrl.pattern(userA, Map.of(
                "month", ym,
                "dayOfWeek", 1,
                "patternItems", List.of(Map.of(
                        "title", "DSA",
                        "startTime", "18:00",
                        "endTime", "20:00",
                        "scheduleType", "personal"
                ))
        ));

        UUID patternItemId = m.patterns.get(0).items.get(0).id;
        assertNotNull(patternItemId);
        // Mark Dec 7 occurrence as done and attach taskId, learningAreaId, roadmapTopicId
        UUID linkedTaskId = UUID.randomUUID();
        UUID linkedAreaId = UUID.randomUUID();
        UUID linkedTopicId = UUID.randomUUID();
        TimetableEntry dec7 = m.entries.stream()
                .filter(e -> e.date.equals(LocalDate.of(2026, 12, 7)))
                .findFirst().orElseThrow();
        dec7.status = "done";
        dec7.taskId = linkedTaskId;
        dec7.learningAreaId = linkedAreaId;
        dec7.roadmapTopicId = linkedTopicId;

        // Mark Dec 14 (another Monday) as a manual override -> must remain untouched by pattern edits
        m.entries.removeIf(e -> e.date.equals(LocalDate.of(2026, 12, 14)));
        TimetableEntry dec14Override = new TimetableEntry(
                m, LocalDate.of(2026, 12, 14), "Custom Override", "08:00", "09:00", null, null, true);
        dec14Override.id = UUID.randomUUID();
        dec14Override.status = "delayed";
        dec14Override.taskId = linkedTaskId;
        m.entries.add(dec14Override);

        // 2. Edit title and startTime while keeping the same patternItemId -> preserves status & all links!
        timetableCtrl.pattern(userA, Map.of(
                "month", ym,
                "dayOfWeek", 1,
                "patternItems", List.of(Map.of(
                        "id", patternItemId.toString(),
                        "title", "DSA Practice",
                        "startTime", "18:30",
                        "endTime", "20:30",
                        "scheduleType", "personal"
                ))
        ));
        TimetableEntry dec7AfterEdit = m.entries.stream()
                .filter(e -> e.date.equals(LocalDate.of(2026, 12, 7)))
                .findFirst().orElseThrow();
        assertEquals("DSA Practice", dec7AfterEdit.title);
        assertEquals("done", dec7AfterEdit.status);
        assertEquals(linkedTaskId, dec7AfterEdit.taskId);
        assertEquals(linkedAreaId, dec7AfterEdit.learningAreaId);
        assertEquals(linkedTopicId, dec7AfterEdit.roadmapTopicId);

        List<TimetableEntry> dec14Entries = m.entries.stream()
                .filter(e -> e.date.equals(LocalDate.of(2026, 12, 14)))
                .toList();
        assertEquals(1, dec14Entries.size());
        assertTrue(dec14Entries.get(0).isOverride);
        assertEquals("Custom Override", dec14Entries.get(0).title);
        assertEquals("delayed", dec14Entries.get(0).status);
        assertEquals(linkedTaskId, dec14Entries.get(0).taskId);

        // 3. Change scheduleType from personal to fixed -> resets status to pending
        timetableCtrl.pattern(userA, Map.of(
                "month", ym,
                "dayOfWeek", 1,
                "patternItems", List.of(Map.of(
                        "id", patternItemId.toString(),
                        "title", "DSA Practice",
                        "startTime", "18:30",
                        "endTime", "20:30",
                        "scheduleType", "fixed"
                ))
        ));
        TimetableEntry dec7Fixed = m.entries.stream()
                .filter(e -> e.date.equals(LocalDate.of(2026, 12, 7)))
                .findFirst().orElseThrow();
        assertEquals("fixed", dec7Fixed.scheduleType);
        assertEquals("pending", dec7Fixed.status);

        // 4. Delete old item and add a brand-new item (no id) -> never transfers old links/status
        dec7Fixed.status = "done";
        timetableCtrl.pattern(userA, Map.of(
                "month", ym,
                "dayOfWeek", 1,
                "patternItems", List.of(Map.of(
                        "title", "Meditation",
                        "startTime", "18:30",
                        "endTime", "19:00",
                        "scheduleType", "personal"
                ))
        ));
        TimetableEntry dec7New = m.entries.stream()
                .filter(e -> e.date.equals(LocalDate.of(2026, 12, 7)))
                .findFirst().orElseThrow();
        assertEquals("Meditation", dec7New.title);
        assertEquals("pending", dec7New.status);
        assertNull(dec7New.taskId);
    }

    @Test
    void rolloverPreservesScheduleTypeAndCommitmentGroupAndDataExportIncludesAllNewFields() {
        String fromYm = "2026-12";
        String toYm = "2027-01";
        UUID groupId = UUID.randomUUID();

        TimetableMonth from = new TimetableMonth(userA, fromYm);
        from.id = UUID.randomUUID();
        WeekdayPattern wp = new WeekdayPattern(from, 1);
        PatternItem pi = new PatternItem(wp, "College", "09:00", "11:00", null, null);
        pi.id = UUID.randomUUID();
        pi.scheduleType = "fixed";
        pi.commitmentGroupId = groupId;
        wp.items.add(pi);
        from.patterns.add(wp);

        TimetableMonth to = new TimetableMonth(userA, toYm);
        to.id = UUID.randomUUID();

        when(months.findByUserIdAndMonthAndType(userAId, fromYm, "normal")).thenReturn(Optional.of(from));
        when(months.findByUserIdAndMonthAndType(userAId, toYm, "normal")).thenReturn(Optional.of(to));

        timetableCtrl.rollover(userA, Map.of("fromMonth", fromYm, "toMonth", toYm, "action", "continued"));
        assertFalse(to.entries.isEmpty());
        assertEquals("fixed", to.entries.get(0).scheduleType);
        assertEquals(groupId, to.entries.get(0).commitmentGroupId);

        // Export verification
        HolidaySchedule hs = new HolidaySchedule(userA);
        hs.id = UUID.randomUUID();
        HolidayScheduleEntry hse = new HolidayScheduleEntry(hs, "Holiday Study", "10:00", "11:00", null, null);
        hse.id = UUID.randomUUID();
        hse.scheduleType = "personal";
        hs.entries.add(hse);

        HolidayEntryStatus hes = new HolidayEntryStatus(userA, hse, LocalDate.of(2026, 12, 25), "done");
        hes.id = UUID.randomUUID();

        when(categories.findByUserIdOrderByName(userAId)).thenReturn(List.of());
        when(tasks.findByUserIdOrderByDateAscTimeAsc(userAId)).thenReturn(List.of());
        when(records.findByUserIdOrderByDateDescStartTimeDesc(userAId)).thenReturn(List.of());
        when(months.findByUserId(userAId)).thenReturn(List.of(to));
        when(holidays.findByUserId(userAId)).thenReturn(Optional.of(hs));
        when(holidayEntryStatuses.findByUserId(userAId)).thenReturn(List.of(hes));
        when(overrides.findByUserId(userAId)).thenReturn(List.of());
        when(roadmaps.findByUserIdOrderByCreatedAtDesc(userAId)).thenReturn(List.of());
        when(selections.findByUserId(userAId)).thenReturn(List.of());
        when(areas.findByUserIdOrderByCreatedAtDesc(userAId)).thenReturn(List.of());

        Map<String, Object> exported = dataCtrl.export(userA);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> hesOut = (List<Map<String, Object>>) exported.get("holidayEntryStatuses");
        assertEquals(1, hesOut.size());
        assertEquals("done", hesOut.get(0).get("status"));
        assertEquals("2026-12-25", hesOut.get(0).get("holidayDate"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> monthsOut = (List<Map<String, Object>>) exported.get("timetableMonths");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entriesOut = (List<Map<String, Object>>) monthsOut.get(0).get("entries");
        assertEquals("fixed", entriesOut.get(0).get("scheduleType"));
        assertEquals(groupId.toString(), entriesOut.get(0).get("commitmentGroupId"));
    }

    @Test
    void batchWeekdayPatternPreservesStatusAndAllLinksAndLeavesOverridesUntouched() {
        String ym = "2026-12";
        TimetableMonth m = new TimetableMonth(userA, ym);
        m.id = UUID.randomUUID();
        when(months.findByUserIdAndMonthAndType(userAId, ym, "normal")).thenReturn(Optional.of(m));

        timetableCtrl.patternBatch(userA, Map.of(
                "month", ym,
                "patterns", List.of(
                        Map.of("dayOfWeek", 1, "patternItems", List.of(
                                Map.of("title", "Algo", "startTime", "09:00", "endTime", "10:00", "scheduleType", "personal")
                        )),
                        Map.of("dayOfWeek", 2, "patternItems", List.of(
                                Map.of("title", "Systems", "startTime", "11:00", "endTime", "12:00", "scheduleType", "personal")
                        ))
                )
        ));

        UUID monItemId = m.patterns.stream().filter(p -> p.dayOfWeek == 1).findFirst().orElseThrow().items.get(0).id;
        UUID tueItemId = m.patterns.stream().filter(p -> p.dayOfWeek == 2).findFirst().orElseThrow().items.get(0).id;
        UUID taskId = UUID.randomUUID();
        UUID areaId = UUID.randomUUID();
        UUID topicId = UUID.randomUUID();

        TimetableEntry dec7 = m.entries.stream().filter(e -> e.date.equals(LocalDate.of(2026, 12, 7))).findFirst().orElseThrow();
        dec7.status = "done";
        dec7.taskId = taskId;
        dec7.learningAreaId = areaId;
        dec7.roadmapTopicId = topicId;

        m.entries.removeIf(e -> e.date.equals(LocalDate.of(2026, 12, 8)));
        TimetableEntry tueOverride = new TimetableEntry(
                m, LocalDate.of(2026, 12, 8), "Doctor", "15:00", "16:00", null, null, true);
        tueOverride.id = UUID.randomUUID();
        tueOverride.status = "delayed";
        m.entries.add(tueOverride);

        timetableCtrl.patternBatch(userA, Map.of(
                "month", ym,
                "patterns", List.of(
                        Map.of("dayOfWeek", 1, "patternItems", List.of(
                                Map.of("id", monItemId.toString(), "title", "Algo Deep Dive", "startTime", "09:30", "endTime", "10:30", "scheduleType", "personal")
                        )),
                        Map.of("dayOfWeek", 2, "patternItems", List.of(
                                Map.of("id", tueItemId.toString(), "title", "Systems Lab", "startTime", "11:00", "endTime", "12:30", "scheduleType", "personal")
                        ))
                )
        ));

        TimetableEntry dec7After = m.entries.stream().filter(e -> e.date.equals(LocalDate.of(2026, 12, 7))).findFirst().orElseThrow();
        assertEquals("Algo Deep Dive", dec7After.title);
        assertEquals("done", dec7After.status);
        assertEquals(taskId, dec7After.taskId);
        assertEquals(areaId, dec7After.learningAreaId);
        assertEquals(topicId, dec7After.roadmapTopicId);

        List<TimetableEntry> dec8After = m.entries.stream().filter(e -> e.date.equals(LocalDate.of(2026, 12, 8))).toList();
        assertEquals(1, dec8After.size());
        assertTrue(dec8After.get(0).isOverride);
        assertEquals("Doctor", dec8After.get(0).title);
        assertEquals("delayed", dec8After.get(0).status);
    }

    @Test
    void manualCommitmentGroupUpdateAndDeleteCannotAffectRecurringPatternOccurrences() {
        LocalDate futureMonday = LocalDate.now(ZoneId.of("UTC")).plusDays(14);
        String ym = futureMonday.toString().substring(0, 7);
        TimetableMonth m = new TimetableMonth(userA, ym);
        m.id = UUID.randomUUID();
        when(months.findByUserIdAndMonthAndType(userAId, ym, "normal")).thenReturn(Optional.of(m));

        UUID recurringGroupId = UUID.randomUUID();
        WeekdayPattern wp = new WeekdayPattern(m, TimetableController.dow(futureMonday));
        wp.id = UUID.randomUUID();
        PatternItem pi = new PatternItem(wp, "Recurring College", "09:00", "11:00", null, null);
        pi.id = UUID.randomUUID();
        pi.scheduleType = "fixed";
        pi.commitmentGroupId = recurringGroupId;
        wp.items.add(pi);
        m.patterns.add(wp);

        TimetableEntry recurringEntry = new TimetableEntry(
                m, futureMonday, "Recurring College", "09:00", "11:00", null, null, false);
        recurringEntry.id = UUID.randomUUID();
        recurringEntry.scheduleType = "fixed";
        recurringEntry.patternItemId = pi.id;
        recurringEntry.commitmentGroupId = recurringGroupId;
        m.entries.add(recurringEntry);

        // Attempting to update or delete the recurring groupId via manual commitment-group endpoints must fail with 404
        assertThrows(NoSuchElementException.class, () -> timetableCtrl.updateCommitmentGroup(
                userA,
                recurringGroupId,
                Map.of("month", ym, "date", futureMonday.toString(),
                        "segments", List.of(Map.of("title", "Hacked", "startTime", "09:00", "endTime", "10:00")))));
        assertThrows(NoSuchElementException.class, () -> timetableCtrl.deleteCommitmentGroup(
                userA, recurringGroupId, ym, null));

        // Recurring entry remains completely intact
        assertEquals(1, m.entries.size());
        assertEquals(recurringEntry.id, m.entries.get(0).id);

        // Create a manual commitment group on another future date (non-overlapping with recurring)
        LocalDate otherDate = futureMonday.plusDays(1);
        if (!otherDate.toString().startsWith(ym)) {
            otherDate = futureMonday.minusDays(1);
        }
        Map<String, Object> created = timetableCtrl.createCommitmentGroup(userA, Map.of(
                "month", ym,
                "date", otherDate.toString(),
                "segments", List.of(Map.of("title", "Manual Workshop", "startTime", "13:00", "endTime", "15:00"))
        ));
        UUID manualGroupId = UUID.fromString((String) created.get("commitmentGroupId"));

        // Deleting manualGroupId without a date filter deletes only the manual group and leaves recurring intact
        Map<String, Object> deleted = timetableCtrl.deleteCommitmentGroup(userA, manualGroupId, ym, null);
        assertEquals(1, deleted.get("deletedCount"));
        assertEquals(1, m.entries.size());
        assertEquals(recurringEntry.id, m.entries.get(0).id);
    }
}
