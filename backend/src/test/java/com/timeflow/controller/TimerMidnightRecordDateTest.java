package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Issue 27: a timer-generated TimeRecord must be dated with the calendar day
 * the timer was STARTED on, in the app's configured timezone, even when the
 * timer is stopped after midnight.
 *
 * Before this fix TimeTrackingController.stop() took the record's date from
 * LocalDate.now(zone) at the moment of stopping. A timer started at 23:50 and
 * stopped at 00:20 was therefore stored with a startTime on day N but a date of
 * N+1 - the same date/startTime contradiction Issue 15 removed for manual
 * records - and analytics (which buckets by the date column) attributed the
 * whole session to the wrong day.
 *
 * About the clock: stop() reads Instant.now() directly, so a test cannot pin
 * the stop instant. Instead each test pins the START instant - either relative
 * to the zone's own midnight or as a fixed calendar instant - which fixes the
 * expected outcome whatever time of day the suite runs at. The stop instant is
 * only ever compared with the endTime the record itself reports.
 */
class TimerMidnightRecordDateTest {

    /** The same fixed, non-UTC, non-machine-local zone the rest of the suite uses. */
    static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    TimeRecordRepository records;
    ActiveTimerRepository timers;
    CategoryRepository categories;
    TaskRepository tasks;
    TimetableEntryRepository entries;
    TimeTrackingController controller;
    AppUser user;

    @BeforeEach
    void setup() {
        records = mock(TimeRecordRepository.class);
        timers = mock(ActiveTimerRepository.class);
        categories = mock(CategoryRepository.class);
        tasks = mock(TaskRepository.class);
        entries = mock(TimetableEntryRepository.class);
        controller = controllerFor(ZONE);

        user = new AppUser("timer@example.com", "timeruser", "hash");
        user.id = UUID.randomUUID();

        when(records.save(any())).thenAnswer(inv -> {
            TimeRecord r = inv.getArgument(0);
            if (r.id == null) r.id = UUID.randomUUID();
            return r;
        });
        when(timers.save(any())).thenAnswer(inv -> {
            ActiveTimer t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
    }

    // ---------- helpers ----------

    TimeTrackingController controllerFor(ZoneId zone) {
        return new TimeTrackingController(records, timers, categories, tasks, entries, zone.getId());
    }

    /** Registers an active timer for {@link #user} that started at the given instant. */
    ActiveTimer runningTimerStartedAt(Instant startedAt) {
        ActiveTimer t = new ActiveTimer();
        t.id = UUID.randomUUID();
        t.user = user;
        t.title = "Deep work";
        t.plannedMinutes = 60;
        t.startTime = startedAt;
        when(timers.findByUserId(user.id)).thenReturn(Optional.of(t));
        return t;
    }

    /** The first instant of the current calendar day in the given zone. */
    static Instant startOfToday(ZoneId zone) {
        return LocalDate.now(zone).atStartOfDay(zone).toInstant();
    }

    /**
     * A fixed-offset zone in which the wall clock currently reads about 12:00.
     * A timer that starts "now" and stops moments later can never straddle that
     * zone's midnight, so the same-day test is deterministic whatever time of
     * day the suite runs at.
     */
    static ZoneId zoneWhereItIsNowMidday() {
        int secondsOfDayUtc = LocalTime.now(ZoneOffset.UTC).toSecondOfDay();
        return ZoneOffset.ofTotalSeconds(LocalTime.NOON.toSecondOfDay() - secondsOfDayUtc);
    }

    static LocalDate dayOf(Object isoInstant, ZoneId zone) {
        return Instant.parse((String) isoInstant).atZone(zone).toLocalDate();
    }

    // ---------- A. Same-day timer ----------

    @Test
    void sameDayTimerIsDatedWithItsStartDate() {
        ZoneId zone = zoneWhereItIsNowMidday();
        TimeTrackingController midday = controllerFor(zone);
        when(timers.findByUserId(user.id)).thenReturn(Optional.empty());

        Map<String, Object> started = midday.start(user, Map.of("title", "Reading", "plannedMinutes", 25));
        ArgumentCaptor<ActiveTimer> savedTimer = ArgumentCaptor.forClass(ActiveTimer.class);
        verify(timers).save(savedTimer.capture());
        when(timers.findByUserId(user.id)).thenReturn(Optional.of(savedTimer.getValue()));

        Map<String, Object> stopped = midday.stop(user, null);

        LocalDate startDate = dayOf(started.get("startTime"), zone);
        assertEquals(startDate, dayOf(stopped.get("endTime"), zone), "precondition: started and stopped on the same day");
        assertEquals(startDate.toString(), stopped.get("date"));
        assertEquals(started.get("startTime"), stopped.get("startTime"));
    }

    // ---------- B. Timer crossing midnight ----------

    @Test
    void timerCrossingMidnightIsDatedWithItsStartDateNotItsStopDate() {
        // Started 10 minutes before today began in the app zone (23:50 yesterday), stopped now.
        Instant startedAt = startOfToday(ZONE).minus(Duration.ofMinutes(10));
        runningTimerStartedAt(startedAt);

        Map<String, Object> out = controller.stop(user, null);

        LocalDate startDate = startedAt.atZone(ZONE).toLocalDate();
        LocalDate stopDate = dayOf(out.get("endTime"), ZONE);
        assertTrue(stopDate.isAfter(startDate), "precondition: the timer really crossed midnight");
        assertEquals(startDate.toString(), out.get("date"), "date must be the day the timer started");
        assertNotEquals(stopDate.toString(), out.get("date"), "date must not follow the day the timer was stopped");
    }

    @Test
    void timerRunningAcrossSeveralMidnightsIsStillDatedWithItsStartDate() {
        LocalDate startDay = LocalDate.now(ZONE).minusDays(3);
        runningTimerStartedAt(startDay.atTime(23, 30).atZone(ZONE).toInstant());

        Map<String, Object> out = controller.stop(user, null);

        assertEquals(startDay.toString(), out.get("date"));
    }

    @Test
    void midnightCrossingTimerKeepsItsRealStartAndEndTimestamps() {
        Instant startedAt = startOfToday(ZONE).minus(Duration.ofMinutes(10));
        runningTimerStartedAt(startedAt);

        Instant before = Instant.now();
        Map<String, Object> out = controller.stop(user, null);
        Instant after = Instant.now();

        ArgumentCaptor<TimeRecord> saved = ArgumentCaptor.forClass(TimeRecord.class);
        verify(records).save(saved.capture());
        TimeRecord record = saved.getValue();

        assertEquals(startedAt, record.startTime, "startTime must stay the real start instant");
        assertEquals(startedAt.toString(), out.get("startTime"));
        assertTrue(!record.endTime.isBefore(before) && !record.endTime.isAfter(after),
                "endTime must stay the real stop instant, not be clamped to midnight");
        assertEquals(record.startTime.atZone(ZONE).toLocalDate().toString(), out.get("date"),
                "date and startTime must agree, as they do for manual records");
    }

    // ---------- C. Duration across midnight ----------

    @Test
    void durationAcrossMidnightIsTheFullElapsedTime() {
        Instant startedAt = startOfToday(ZONE).minus(Duration.ofMinutes(90));
        runningTimerStartedAt(startedAt);

        Map<String, Object> out = controller.stop(user, null);

        Instant endedAt = Instant.parse((String) out.get("endTime"));
        long expectedMinutes = Duration.between(startedAt, endedAt).toMinutes();
        assertEquals((int) expectedMinutes, out.get("actualMinutes"));
        assertTrue(expectedMinutes >= 90, "the 90 minutes before midnight must be counted, not just the time after it");
        assertEquals(60, out.get("plannedMinutes"));
    }

    @Test
    void timerWithAStartTimeInTheFutureNeverProducesNegativeMinutes() {
        runningTimerStartedAt(Instant.now().plus(Duration.ofMinutes(10)));

        Map<String, Object> out = controller.stop(user, null);

        assertEquals(0, out.get("actualMinutes"));
    }

    // ---------- D. Configured application timezone ----------

    @Test
    void dateFollowsTheConfiguredApplicationTimezone() {
        // {configured zone, timer start instant, expected record date}. The same instant falls on a
        // different calendar day depending on the zone, so a date taken from UTC or from the JVM's
        // default zone would fail at least one of these rows.
        String[][] cases = {
                {"Asia/Kolkata", "2026-09-10T19:00:00Z", "2026-09-11"}, // 00:30 IST: already the next day
                {"UTC", "2026-09-10T19:00:00Z", "2026-09-10"},
                {"America/Los_Angeles", "2026-09-10T19:00:00Z", "2026-09-10"}, // 12:00 PDT
                {"Asia/Kolkata", "2026-09-11T03:00:00Z", "2026-09-11"}, // 08:30 IST
                {"UTC", "2026-09-11T03:00:00Z", "2026-09-11"},
                {"America/Los_Angeles", "2026-09-11T03:00:00Z", "2026-09-10"}, // 20:00 PDT: still the previous day
        };
        for (String[] c : cases) {
            runningTimerStartedAt(Instant.parse(c[1]));

            Map<String, Object> out = controllerFor(ZoneId.of(c[0])).stop(user, null);

            assertEquals(c[2], out.get("date"), "zone=" + c[0] + " start=" + c[1]);
            assertEquals(c[1], out.get("startTime"), "startTime must not be shifted by the zone");
        }
    }

    @Test
    void localMidnightBoundaryDecidesTheDate() {
        Instant atMidnight = LocalDate.parse("2026-09-10").atStartOfDay(ZONE).toInstant(); // 2026-09-09T18:30:00Z
        Instant justBefore = atMidnight.minusNanos(1); // 23:59:59.999999999 IST on 2026-09-09

        runningTimerStartedAt(atMidnight);
        assertEquals("2026-09-10", controller.stop(user, null).get("date"));

        runningTimerStartedAt(justBefore);
        assertEquals("2026-09-09", controller.stop(user, null).get("date"));
    }

    // ---------- E. Existing timer behavior ----------

    @Test
    void stoppingATimerStillCopiesItsDetailsIntoTheRecordAndRemovesTheTimer() {
        UUID taskId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        Category category = new Category(user, "Study", "#3366ff", null);
        category.id = UUID.randomUUID();
        ActiveTimer timer = runningTimerStartedAt(Instant.now().minus(Duration.ofMinutes(5)));
        timer.taskId = taskId;
        timer.timetableEntryId = entryId;
        timer.category = category;
        timer.plannedMinutes = 45;

        Map<String, Object> out = controller.stop(user, Map.of("notes", "Finished chapter 3"));

        assertNotNull(out.get("id"));
        assertEquals(user.id.toString(), out.get("userId"));
        assertEquals("Deep work", out.get("title"));
        assertEquals(taskId.toString(), out.get("taskId"));
        assertEquals(entryId.toString(), out.get("timetableEntryId"));
        assertEquals(category.id.toString(), out.get("categoryId"));
        assertEquals(45, out.get("plannedMinutes"));
        assertEquals("Finished chapter 3", out.get("notes"));
        assertTrue((int) out.get("actualMinutes") >= 5);
        verify(timers).delete(timer);
        verify(records, times(1)).save(any());
    }

    @Test
    void stoppingWithoutABodyLeavesNotesEmpty() {
        runningTimerStartedAt(Instant.now().minus(Duration.ofMinutes(1)));

        Map<String, Object> out = controller.stop(user, null);

        assertFalse(out.containsKey("notes"));
    }

    @Test
    void stoppingWithNoActiveTimerFailsAndCreatesNothing() {
        when(timers.findByUserId(user.id)).thenReturn(Optional.empty());

        NoSuchElementException ex = assertThrows(NoSuchElementException.class, () -> controller.stop(user, null));

        assertEquals("No active timer found to stop", ex.getMessage());
        verify(records, never()).save(any());
        verify(timers, never()).delete(any());
    }

    // ---------- F. Server-side pause / resume accounting ----------

    @Test
    void pauseAndResumeAreIdempotentAndTrackPausedState() {
        Instant startedAt = Instant.now().minus(Duration.ofMinutes(10));
        ActiveTimer timer = runningTimerStartedAt(startedAt);

        // First pause transitions to paused
        Map<String, Object> paused1 = controller.pause(user);
        assertEquals(true, paused1.get("isPaused"));
        assertNotNull(paused1.get("pausedAt"));
        Instant firstPausedAt = timer.pausedAt;

        // Duplicate pause is a no-op
        Map<String, Object> paused2 = controller.pause(user);
        assertEquals(true, paused2.get("isPaused"));
        assertEquals(firstPausedAt, timer.pausedAt);

        // Simulate 4 minutes paused
        timer.pausedAt = Instant.now().minus(Duration.ofMinutes(4));
        Map<String, Object> resumed1 = controller.resume(user);
        assertEquals(false, resumed1.get("isPaused"));
        assertNull(resumed1.get("pausedAt"));
        long acc = ((Number) resumed1.get("accumulatedPausedSeconds")).longValue();
        assertTrue(acc >= 240 && acc <= 245);

        // Duplicate resume is a no-op
        Map<String, Object> resumed2 = controller.resume(user);
        assertEquals(false, resumed2.get("isPaused"));
        assertEquals(acc, ((Number) resumed2.get("accumulatedPausedSeconds")).longValue());
    }

    @Test
    void stopExcludesAccumulatedAndActivePausedDuration() {
        // Timer started 20 minutes ago, accumulated 12 minutes paused, currently paused for 3 more minutes -> ~5m active
        Instant startedAt = Instant.now().minus(Duration.ofMinutes(20));
        ActiveTimer timer = runningTimerStartedAt(startedAt);
        timer.accumulatedPausedSeconds = 12 * 60L;
        timer.isPaused = true;
        timer.pausedAt = Instant.now().minus(Duration.ofMinutes(3));

        Map<String, Object> stopped = controller.stop(user, null);
        int actual = ((Number) stopped.get("actualMinutes")).intValue();
        assertTrue(actual >= 4 && actual <= 5, "Expected ~5 active minutes, got " + actual);
    }

    @Test
    void stopAfterMultiplePauseCyclesCrossingMidnightUsesStartDateAndExcludesPausedTime() {
        Instant startedAt = startOfToday(ZONE).minus(Duration.ofMinutes(30));
        ActiveTimer timer = runningTimerStartedAt(startedAt);
        long totalWallMinutes = Duration.between(startedAt, Instant.now()).toMinutes();
        timer.accumulatedPausedSeconds = 20 * 60L;

        Map<String, Object> stopped = controller.stop(user, null);
        assertEquals(startedAt.atZone(ZONE).toLocalDate().toString(), stopped.get("date"));
        int actual = ((Number) stopped.get("actualMinutes")).intValue();
        assertTrue(actual <= totalWallMinutes - 19, "Paused minutes must be excluded from actualMinutes");
    }

    @Test
    void pauseAndResumeRequireAuthentication() {
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> controller.pause(null));
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> controller.resume(null));
    }
}
