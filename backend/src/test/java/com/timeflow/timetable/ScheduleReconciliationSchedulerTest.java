package com.timeflow.timetable;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.notification.SchedulerLeaseService;
import com.timeflow.repository.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

class ScheduleReconciliationSchedulerTest {

    private UserRepository userRepo;
    private TimetableEntryRepository entryRepo;
    private HolidayScheduleRepository holidays;
    private HolidayScheduleEntryRepository holidayEntries;
    private HolidayEntryStatusRepository holidayEntryStatuses;
    private HolidayOverrideRepository overrides;
    private SchedulerLeaseService leaseService;
    private ScheduleExecutionService executionService;
    private ScheduleReconciliationScheduler scheduler;

    private AppUser userA;
    private AppUser userB;
    private SchedulerLeaseService.Lease activeLease;

    @BeforeEach
    void setup() {
        userRepo = mock(UserRepository.class);
        entryRepo = mock(TimetableEntryRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        holidayEntries = mock(HolidayScheduleEntryRepository.class);
        holidayEntryStatuses = mock(HolidayEntryStatusRepository.class);
        overrides = mock(HolidayOverrideRepository.class);
        leaseService = mock(SchedulerLeaseService.class);

        executionService = new ScheduleExecutionService(
                entryRepo, holidays, holidayEntries, holidayEntryStatuses, overrides, "Asia/Kolkata"
        );
        scheduler = new ScheduleReconciliationScheduler(userRepo, executionService, leaseService);

        userA = new AppUser("a@example.com", "usera", "hash");
        userA.id = UUID.randomUUID();
        userB = new AppUser("b@example.com", "userb", "hash");
        userB.id = UUID.randomUUID();

        activeLease = new SchedulerLeaseService.Lease(
                ScheduleReconciliationScheduler.RECONCILIATION_JOB, UUID.randomUUID()
        );
        when(leaseService.claim(ScheduleReconciliationScheduler.RECONCILIATION_JOB))
                .thenReturn(Optional.of(activeLease));
        when(leaseService.renew(activeLease)).thenReturn(true);
        when(leaseService.complete(activeLease)).thenReturn(true);

        when(entryRepo.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(holidayEntryStatuses.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(overrides.findHolidayDatesByUserIdUpTo(any(), any())).thenReturn(List.of());
        when(holidayEntries.findPersonalEntriesByUserId(any())).thenReturn(List.of());
    }

    private Instant ist(LocalDate date, String hhmm) {
        return ZonedDateTime.of(date, LocalTime.parse(hhmm), ZoneId.of("Asia/Kolkata")).toInstant();
    }

    @Test
    void processesMultipleEligibleUsersAndSkipsBlockedUsers() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        Instant now = ist(d, "11:05");

        AppUser blocked = new AppUser("blocked@example.com", "blocked", "hash");
        blocked.id = UUID.randomUUID();
        blocked.bannedUntil = now.plusSeconds(3600);

        TimetableMonth tmA = new TimetableMonth(userA, "2026-09");
        TimetableEntry eA = new TimetableEntry(tmA, d, "Study A", "09:00", "10:00", null, null, false);
        eA.id = UUID.randomUUID();
        eA.scheduleType = "personal";
        eA.startedAt = ist(d, "09:00");
        eA.executionTiming = "on_time";

        TimetableMonth tmB = new TimetableMonth(userB, "2026-09");
        TimetableEntry eB = new TimetableEntry(tmB, d, "Study B", "10:00", "11:00", null, null, false);
        eB.id = UUID.randomUUID();
        eB.scheduleType = "personal";

        when(userRepo.findByDisabledFalse()).thenReturn(List.of(userA, blocked, userB));
        when(entryRepo.findReconcilablePersonalEntriesByUserIdUpTo(userA.id, d)).thenReturn(List.of(eA));
        when(entryRepo.findReconcilablePersonalEntriesByUserIdUpTo(userB.id, d)).thenReturn(List.of(eB));

        var summary = scheduler.reconcileAllUsers(now);

        assertEquals(2, summary.usersProcessed());
        assertEquals(0, summary.usersFailed());
        assertEquals(2, summary.entriesUpdated());
        assertEquals("done", eA.status);
        assertEquals("on_time", eA.executionTiming);
        assertEquals("not_done", eB.status);
        verify(entryRepo, never()).findReconcilablePersonalEntriesByUserIdUpTo(eq(blocked.id), any());
        verify(leaseService).complete(activeLease);
    }

    @Test
    void oneUsersFailureDoesNotBlockOtherUsers() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        Instant now = ist(d, "11:05");

        TimetableMonth tmB = new TimetableMonth(userB, "2026-09");
        TimetableEntry eB = new TimetableEntry(tmB, d, "Study B", "09:00", "10:00", null, null, false);
        eB.id = UUID.randomUUID();
        eB.scheduleType = "personal";

        when(userRepo.findByDisabledFalse()).thenReturn(List.of(userA, userB));
        when(entryRepo.findReconcilablePersonalEntriesByUserIdUpTo(userA.id, d)).thenThrow(new RuntimeException("Simulated DB error"));
        when(entryRepo.findReconcilablePersonalEntriesByUserIdUpTo(userB.id, d)).thenReturn(List.of(eB));

        var summary = scheduler.reconcileAllUsers(now);

        assertEquals(1, summary.usersProcessed());
        assertEquals(1, summary.usersFailed());
        assertEquals(1, summary.entriesUpdated());
        assertEquals("not_done", eB.status);
        verify(leaseService).complete(activeLease);
    }

    @Test
    void emptyUserListIsHandledSafely() {
        when(userRepo.findByDisabledFalse()).thenReturn(List.of());

        var summary = scheduler.reconcileAllUsers(Instant.now());

        assertEquals(0, summary.usersProcessed());
        assertEquals(0, summary.usersFailed());
        assertEquals(0, summary.entriesUpdated());
        verify(leaseService).complete(activeLease);
    }

    @Test
    void repeatedReconciliationIsIdempotentAndLeavesFutureAndFinalizedEntriesUntouched() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        Instant now = ist(d, "10:05");

        TimetableMonth tm = new TimetableMonth(userA, "2026-09");
        WeekdayPattern pattern = new WeekdayPattern(tm, 2);
        PatternItem templateItem = new PatternItem(pattern, "Permanent Study", "09:00", "10:00", null, null);
        templateItem.scheduleType = "personal";
        pattern.items.add(templateItem);
        tm.patterns.add(pattern);

        TimetableEntry alreadyDone = new TimetableEntry(tm, d, "Earlier", "07:00", "08:00", null, null, false);
        alreadyDone.status = "done";
        Instant prevCompletedAt = ist(d, "08:00");
        alreadyDone.completedAt = prevCompletedAt;
        alreadyDone.executionTiming = "delayed";

        TimetableEntry pastEnded = new TimetableEntry(tm, d, "Ended", "09:00", "10:00", null, null, false);
        pastEnded.startedAt = ist(d, "09:00");
        pastEnded.executionTiming = "on_time";

        TimetableEntry futureToday = new TimetableEntry(tm, d, "Future", "14:00", "15:00", null, null, false);
        TimetableEntry tomorrow = new TimetableEntry(tm, d.plusDays(1), "Tomorrow", "09:00", "10:00", null, null, false);

        when(userRepo.findByDisabledFalse()).thenReturn(List.of(userA));
        when(entryRepo.findReconcilablePersonalEntriesByUserIdUpTo(userA.id, d))
                .thenReturn(List.of(alreadyDone, pastEnded, futureToday, tomorrow));

        var first = scheduler.reconcileAllUsers(now);
        assertEquals(1, first.entriesUpdated());
        assertEquals("done", pastEnded.status);
        assertEquals("on_time", pastEnded.executionTiming);
        assertEquals("pending", futureToday.status);
        assertEquals("pending", tomorrow.status);
        assertEquals(prevCompletedAt, alreadyDone.completedAt);
        assertEquals("delayed", alreadyDone.executionTiming);
        // Permanent pattern template remains untouched
        assertEquals(1, pattern.items.size());
        assertEquals("Permanent Study", templateItem.title);

        // Second run: 0 updates, idempotent
        var second = scheduler.reconcileAllUsers(now);
        assertEquals(0, second.entriesUpdated());
    }

    @Test
    void holidayReconciliationRunsInBackground() {
        LocalDate d = LocalDate.of(2026, 9, 15);
        Instant now = ist(d, "10:05");

        HolidaySchedule hs = new HolidaySchedule(userA);
        HolidayScheduleEntry hse = new HolidayScheduleEntry(hs, "Holiday Reading", "09:00", "10:00", null, null);
        hse.id = UUID.randomUUID();
        hse.scheduleType = "personal";
        hs.entries.add(hse);

        HolidayOverride ho = new HolidayOverride(userA, d, true);
        HolidayEntryStatus hes = new HolidayEntryStatus(userA, hse, d, "pending");
        hes.startedAt = ist(d, "09:10");
        hes.executionTiming = "delayed";
        hes.status = "delayed";

        when(userRepo.findByDisabledFalse()).thenReturn(List.of(userA));
        when(entryRepo.findReconcilablePersonalEntriesByUserIdUpTo(userA.id, d)).thenReturn(List.of());
        when(overrides.findHolidayDatesByUserIdUpTo(userA.id, d)).thenReturn(List.of(d));
        when(holidayEntries.findPersonalEntriesByUserId(userA.id)).thenReturn(List.of(hse));
        when(holidayEntryStatuses.findByUserIdAndDateIn(eq(userA.id), any())).thenReturn(List.of(hes));

        var summary = scheduler.reconcileAllUsers(now);

        assertEquals(1, summary.entriesUpdated());
        assertEquals("done", hes.status);
        assertEquals("delayed", hes.executionTiming);
    }

    @Test
    void skipsRunWhenAnotherInstanceHoldsLeaseAndRecoversAfterTransientError() {
        when(leaseService.claim(ScheduleReconciliationScheduler.RECONCILIATION_JOB))
                .thenReturn(Optional.empty())
                .thenThrow(new RuntimeException("Transient DB connection error"))
                .thenReturn(Optional.of(activeLease));
        when(userRepo.findByDisabledFalse()).thenReturn(List.of());

        // 1. Another instance holds lease -> skipped safely
        var skipped = scheduler.reconcileAllUsers(Instant.now());
        assertEquals(0, skipped.usersProcessed());
        verify(userRepo, never()).findByDisabledFalse();

        // 2. Transient DB error -> caught safely, does not disable future runs
        var errored = scheduler.reconcileAllUsers(Instant.now());
        assertEquals(0, errored.usersProcessed());

        // 3. Subsequent run succeeds normally
        var recovered = scheduler.reconcileAllUsers(Instant.now());
        assertEquals(0, recovered.usersFailed());
        verify(userRepo, times(1)).findByDisabledFalse();
    }

    @Test
    void overlappingInProcessExecutionIsRejectedSafely() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ScheduleExecutionService slowExecution = mock(ScheduleExecutionService.class);
        when(userRepo.findByDisabledFalse()).thenReturn(List.of(userA));
        when(slowExecution.reconcileUserSchedule(eq(userA), any())).thenAnswer(inv -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return 1;
        });

        ScheduleReconciliationScheduler concurrentScheduler =
                new ScheduleReconciliationScheduler(userRepo, slowExecution, leaseService);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ScheduleReconciliationScheduler.ReconciliationSummary> f1 =
                    pool.submit(() -> concurrentScheduler.reconcileAllUsers(Instant.now()));
            assertTrue(entered.await(5, TimeUnit.SECONDS));

            // Overlapping call while first run is active must return immediately without invoking service
            var overlapped = concurrentScheduler.reconcileAllUsers(Instant.now());
            assertEquals(0, overlapped.usersProcessed());
            assertEquals(0, overlapped.entriesUpdated());

            release.countDown();
            var first = f1.get(5, TimeUnit.SECONDS);
            assertEquals(1, first.usersProcessed());
            assertEquals(1, first.entriesUpdated());
            verify(slowExecution, times(1)).reconcileUserSchedule(eq(userA), any());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void onApplicationWakeup_schedulesCatchupOffMainThreadAndExecutesOnce() throws Exception {
        ThreadPoolTaskScheduler taskScheduler = new ThreadPoolTaskScheduler();
        taskScheduler.setPoolSize(1);
        taskScheduler.setThreadNamePrefix("timeflow-catchup-");
        taskScheduler.initialize();

        try {
            CountDownLatch executed = new CountDownLatch(1);
            AtomicReference<String> executionThread = new AtomicReference<>();

            when(userRepo.findByDisabledFalse()).thenAnswer(inv -> {
                executionThread.set(Thread.currentThread().getName());
                executed.countDown();
                return List.of();
            });

            ScheduleReconciliationScheduler asyncScheduler = new ScheduleReconciliationScheduler(
                    userRepo, executionService, leaseService, taskScheduler, 20L
            );

            String callerThread = Thread.currentThread().getName();
            asyncScheduler.onApplicationWakeup();
            // Duplicate wakeup event must not schedule a second catch-up run
            asyncScheduler.onApplicationWakeup();

            assertTrue(executed.await(5, TimeUnit.SECONDS));
            assertNotNull(executionThread.get());
            assertNotEquals(callerThread, executionThread.get());
            assertTrue(executionThread.get().startsWith("timeflow-catchup-"));
            verify(userRepo, times(1)).findByDisabledFalse();
            verify(leaseService, timeout(2000).times(1)).complete(activeLease);
        } finally {
            taskScheduler.shutdown();
        }
    }
}
