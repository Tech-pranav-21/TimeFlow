package com.timeflow.timetable;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ScheduleExecutionServiceTest {
    TimetableEntryRepository entryRepo;
    HolidayScheduleRepository holidays;
    HolidayScheduleEntryRepository holidayEntries;
    HolidayEntryStatusRepository holidayEntryStatuses;
    HolidayOverrideRepository overrides;
    ScheduleExecutionService service;

    AppUser userA;
    AppUser userB;

    @BeforeEach
    void setup() {
        entryRepo = mock(TimetableEntryRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        holidayEntries = mock(HolidayScheduleEntryRepository.class);
        holidayEntryStatuses = mock(HolidayEntryStatusRepository.class);
        overrides = mock(HolidayOverrideRepository.class);
        service = new ScheduleExecutionService(
                entryRepo, holidays, holidayEntries, holidayEntryStatuses, overrides, "Asia/Kolkata"
        );

        userA = new AppUser("a@example.com", "usera", "hash");
        userA.id = UUID.randomUUID();
        userB = new AppUser("b@example.com", "userb", "hash");
        userB.id = UUID.randomUUID();

        when(entryRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(entryRepo.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(holidayEntryStatuses.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(holidayEntryStatuses.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(holidays.findByUserId(any())).thenReturn(Optional.empty());
        when(overrides.findByUserId(any())).thenReturn(List.of());
    }

    private TimetableEntry personalEntry(AppUser owner, LocalDate date, String start, String end) {
        TimetableMonth tm = new TimetableMonth(owner, date.toString().substring(0, 7));
        TimetableEntry e = new TimetableEntry(tm, date, "Study Block", start, end, null, null, false);
        e.id = UUID.randomUUID();
        e.scheduleType = "personal";
        e.status = "pending";
        return e;
    }

    private Instant ist(LocalDate date, String hhmm) {
        return ZonedDateTime.of(date, LocalTime.parse(hhmm), ZoneId.of("Asia/Kolkata")).toInstant();
    }

    @Test
    void startBeforeScheduledTimeIsRejected() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        TimetableEntry e = personalEntry(userA, d, "09:00", "10:00");
        when(entryRepo.findByIdAndTimetableMonthUserId(e.id, userA.id)).thenReturn(Optional.of(e));

        assertThrows(IllegalArgumentException.class, () -> service.startEntry(userA, e.id, ist(d, "08:59")));
        assertNull(e.startedAt);
        assertEquals("pending", e.status);
    }

    @Test
    void startAtScheduledTimeRecordsOnTimeExecution() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        TimetableEntry e = personalEntry(userA, d, "09:00", "10:00");
        when(entryRepo.findByIdAndTimetableMonthUserId(e.id, userA.id)).thenReturn(Optional.of(e));

        TimetableEntry started = service.startEntry(userA, e.id, ist(d, "09:00"));
        assertNotNull(started.startedAt);
        assertEquals("on_time", started.executionTiming);
        assertEquals("pending", started.status);
        assertEquals("10:00", started.endTime);
    }

    @Test
    void startAfterScheduledStartRecordsDelayedWithoutExtendingEndTime() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        TimetableEntry e = personalEntry(userA, d, "09:00", "10:00");
        when(entryRepo.findByIdAndTimetableMonthUserId(e.id, userA.id)).thenReturn(Optional.of(e));

        TimetableEntry started = service.startEntry(userA, e.id, ist(d, "09:15"));
        assertNotNull(started.startedAt);
        assertEquals("delayed", started.executionTiming);
        assertEquals("delayed", started.status);
        assertEquals("10:00", started.endTime);
    }

    @Test
    void reconcileMarksStartedOccurrenceDoneAndUnstartedNotDoneWithoutOverwritingExistingDone() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        TimetableEntry startedOnTime = personalEntry(userA, d, "08:00", "09:00");
        startedOnTime.startedAt = ist(d, "08:00");
        startedOnTime.executionTiming = "on_time";

        TimetableEntry startedLate = personalEntry(userA, d, "09:00", "10:00");
        startedLate.startedAt = ist(d, "09:10");
        startedLate.executionTiming = "delayed";
        startedLate.status = "delayed";

        TimetableEntry neverStarted = personalEntry(userA, d, "10:00", "11:00");

        TimetableEntry alreadyDone = personalEntry(userA, d, "07:00", "08:00");
        alreadyDone.status = "done";
        Instant existingCompletedAt = ist(d, "07:50");
        alreadyDone.completedAt = existingCompletedAt;

        when(entryRepo.findByTimetableMonthUserId(userA.id))
                .thenReturn(List.of(startedOnTime, startedLate, neverStarted, alreadyDone));

        int updated = service.reconcileUserSchedule(userA, ist(d, "11:05"));
        assertEquals(3, updated);
        assertEquals("done", startedOnTime.status);
        assertEquals("on_time", startedOnTime.executionTiming);
        assertNotNull(startedOnTime.completedAt);

        assertEquals("done", startedLate.status);
        assertEquals("delayed", startedLate.executionTiming);

        assertEquals("not_done", neverStarted.status);
        assertNull(neverStarted.completedAt);

        assertEquals("done", alreadyDone.status);
        assertEquals(existingCompletedAt, alreadyDone.completedAt);
    }

    @Test
    void userCannotStartAnotherUsersOccurrence() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        TimetableEntry e = personalEntry(userA, d, "09:00", "10:00");
        when(entryRepo.findByIdAndTimetableMonthUserId(e.id, userB.id)).thenReturn(Optional.empty());

        assertThrows(NoSuchElementException.class, () -> service.startEntry(userB, e.id, ist(d, "09:05")));
    }

    @Test
    void holidayEntryStartAndReconcileUsesDateSpecificStatus() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        HolidaySchedule hs = new HolidaySchedule(userA);
        HolidayScheduleEntry hse = new HolidayScheduleEntry(hs, "Reading", "09:00", "10:00", null, null);
        hse.id = UUID.randomUUID();
        hse.scheduleType = "personal";
        hs.entries.add(hse);

        when(holidayEntries.findByIdAndScheduleUserId(hse.id, userA.id)).thenReturn(Optional.of(hse));
        when(holidayEntryStatuses.findByUserIdAndHolidayEntryIdAndDate(userA.id, hse.id, d)).thenReturn(Optional.empty());

        HolidayEntryStatus started = service.startHolidayEntry(userA, hse.id, d, ist(d, "09:00"));
        assertEquals("on_time", started.executionTiming);
        assertEquals("pending", started.status);
        assertNotNull(started.startedAt);
    }

    @Test
    void reconcileHolidayOverridesUsesSingleBulkQueryInsteadOfNPlusOne() {
        LocalDate d1 = LocalDate.of(2026, 9, 14);
        LocalDate d2 = LocalDate.of(2026, 9, 15);
        HolidaySchedule hs = new HolidaySchedule(userA);
        HolidayScheduleEntry hse = new HolidayScheduleEntry(hs, "Reading", "09:00", "10:00", null, null);
        hse.id = UUID.randomUUID();
        hse.scheduleType = "personal";
        hs.entries.add(hse);

        HolidayOverride ho1 = new HolidayOverride(userA, d1, true);
        HolidayOverride ho2 = new HolidayOverride(userA, d2, true);
        HolidayEntryStatus startedD1 = new HolidayEntryStatus(userA, hse, d1, "pending");
        startedD1.startedAt = ist(d1, "09:00");
        startedD1.executionTiming = "on_time";

        when(holidays.findByUserId(userA.id)).thenReturn(Optional.of(hs));
        when(overrides.findByUserId(userA.id)).thenReturn(List.of(ho1, ho2));
        when(holidayEntryStatuses.findByUserId(userA.id)).thenReturn(List.of(startedD1));

        int updated = service.reconcileUserSchedule(userA, ist(d2, "10:05"));
        assertEquals(2, updated);
        assertEquals("done", startedD1.status);
        verify(holidayEntryStatuses, times(1)).findByUserId(userA.id);
        verify(holidayEntryStatuses, never()).findByUserIdAndDate(any(), any());
    }
}
