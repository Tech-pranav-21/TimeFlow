package com.timeflow.notification;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NotificationSchedulerServiceTest {

    private UserRepository userRepo;
    private TaskRepository taskRepo;
    private TimetableEntryRepository timetableRepo;
    private RoadmapTopicRepository roadmapRepo;
    private NotificationRepository notificationRepo;
    private NotificationPreferenceRepository preferenceRepo;
    private CustomReminderRepository reminderRepo;
    private NotificationService notificationService;
    private NotificationDeliveryService deliveryService;
    private PushNotificationService pushService;
    private SchedulerLeaseService leaseService;

    private NotificationSchedulerService scheduler;

    private AppUser user;
    private NotificationPreference pref;
    private ZoneId zone;

    @BeforeEach
    void setUp() {
        userRepo = mock(UserRepository.class);
        taskRepo = mock(TaskRepository.class);
        timetableRepo = mock(TimetableEntryRepository.class);
        roadmapRepo = mock(RoadmapTopicRepository.class);
        notificationRepo = mock(NotificationRepository.class);
        preferenceRepo = mock(NotificationPreferenceRepository.class);
        reminderRepo = mock(CustomReminderRepository.class);
        notificationService = mock(NotificationService.class);
        deliveryService = mock(NotificationDeliveryService.class);
        pushService = mock(PushNotificationService.class);
        leaseService = mock(SchedulerLeaseService.class);

        scheduler = new NotificationSchedulerService(
                userRepo, taskRepo, timetableRepo, roadmapRepo,
                notificationRepo, preferenceRepo, reminderRepo,
                notificationService, deliveryService, pushService, leaseService, "Asia/Kolkata"
        );

        user = new AppUser("user@example.com", "user", "hashedpwd");
        user.id = UUID.randomUUID();

        pref = new NotificationPreference(user);
        pref.timezone = "Asia/Kolkata";
        pref.reminderLeadTimeMinutes = 15;
        zone = ZoneId.of(pref.timezone);

        when(notificationService.getOrCreatePreferences(user)).thenReturn(pref);
    }

    @Test
    void evaluateTasks_createsUpcomingTaskReminder() {
        LocalDate today = LocalDate.now(zone);
        LocalTime dueTime = LocalTime.now(zone).plusMinutes(10);
        String timeStr = String.format("%02d:%02d", dueTime.getHour(), dueTime.getMinute());

        Task task = new Task();
        task.id = UUID.randomUUID();
        task.user = user;
        task.title = "Important Review";
        task.date = today;
        task.time = timeStr;
        task.status = "pending";

        when(taskRepo.findByUserIdOrderByDateAscTimeAsc(user.id)).thenReturn(List.of(task));
        when(notificationRepo.existsByUserIdAndDedupKey(eq(user.id), anyString())).thenReturn(false);
        when(notificationService.createNotification(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Optional.of(new Notification(user, "T", "M", "TASK", "NORMAL", "task", task.id.toString(), "k")));

        int count = scheduler.evaluateTasks(Instant.now(), user, pref, zone);

        assertEquals(1, count);
        verify(notificationService).createNotification(
                eq(user),
                contains("Task Due Soon: Important Review"),
                anyString(),
                eq("TASK"),
                eq("NORMAL"),
                eq("task"),
                eq(task.id.toString()),
                contains("TASK_DUE:")
        );
        verify(deliveryService).sendTaskReminderEmail(eq(user), contains("TASK_DUE:"), eq("Important Review"), eq(timeStr), any(), any(), eq(false));
    }

    @Test
    void evaluateReminders_skipsWhenAnotherInstanceHoldsTheLease() {
        when(leaseService.claim("notification-reminder-evaluation")).thenReturn(Optional.empty());

        NotificationSchedulerService.EvaluationSummary summary = scheduler.evaluateReminders(Instant.now());

        assertEquals(new NotificationSchedulerService.EvaluationSummary(0, 0, 0, 0), summary);
        verifyNoInteractions(userRepo);
    }

    @Test
    void evaluateTasks_sendsPushOnlyWhenGloballyEnabled() {
        pref.pushEnabled = true;
        LocalDate today = LocalDate.now(zone);
        LocalTime dueTime = LocalTime.now(zone).plusMinutes(10);
        String timeStr = String.format("%02d:%02d", dueTime.getHour(), dueTime.getMinute());
        Task task = new Task();
        task.id = UUID.randomUUID();
        task.user = user;
        task.title = "Push Task";
        task.date = today;
        task.time = timeStr;
        task.status = "pending";
        when(taskRepo.findByUserIdOrderByDateAscTimeAsc(user.id)).thenReturn(List.of(task));
        when(notificationRepo.existsByUserIdAndDedupKey(eq(user.id), anyString())).thenReturn(false);
        when(notificationService.createNotification(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Optional.of(new Notification(user, "T", "M", "TASK", "NORMAL", "task", task.id.toString(), "k")));

        scheduler.evaluateTasks(Instant.now(), user, pref, zone);

        verify(pushService).sendPushToUser(eq(user.id), contains("Task Due Soon: Push Task"), anyString(), eq("/dashboard"), contains("TASK_DUE:"));
    }

    @Test
    void evaluateTasks_inAppNotificationSucceedsEvenIfEmailFails() {
        LocalDate today = LocalDate.now(zone);
        LocalTime dueTime = LocalTime.now(zone).plusMinutes(10);
        String timeStr = String.format("%02d:%02d", dueTime.getHour(), dueTime.getMinute());

        Task task = new Task();
        task.id = UUID.randomUUID();
        task.user = user;
        task.title = "Review With Email Failure";
        task.date = today;
        task.time = timeStr;
        task.status = "pending";

        when(taskRepo.findByUserIdOrderByDateAscTimeAsc(user.id)).thenReturn(List.of(task));
        when(notificationRepo.existsByUserIdAndDedupKey(eq(user.id), anyString())).thenReturn(false);
        when(notificationService.createNotification(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Optional.of(new Notification(user, "T", "M", "TASK", "NORMAL", "task", task.id.toString(), "k")));
        // Simulate email delivery failure
        when(deliveryService.sendTaskReminderEmail(any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(false);

        int count = scheduler.evaluateTasks(Instant.now(), user, pref, zone);

        // In-app notification creation is independent of email outcome
        assertEquals(1, count);
        verify(notificationService).createNotification(eq(user), contains("Review With Email Failure"), anyString(), eq("TASK"), any(), any(), any(), any());
    }

    @Test
    void evaluateTasks_recoversReminderMissedThirtyMinutesEarlier() {
        Instant now = Instant.parse("2026-11-20T05:30:00Z");
        LocalDate date = now.atZone(zone).toLocalDate();
        Task task = new Task();
        task.id = UUID.randomUUID();
        task.user = user;
        task.title = "Recovered Task";
        task.date = date;
        task.time = now.atZone(zone).minusMinutes(30).toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
        task.status = "pending";
        when(taskRepo.findByUserIdOrderByDateAscTimeAsc(user.id)).thenReturn(List.of(task));
        when(notificationRepo.existsByUserIdAndDedupKey(eq(user.id), anyString())).thenReturn(false);
        when(notificationService.createNotification(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Optional.of(new Notification(user, "T", "M", "TASK", "NORMAL", "task", task.id.toString(), "k")));

        assertEquals(1, scheduler.evaluateTasks(now, user, pref, zone));
        verify(notificationService).createNotification(eq(user), contains("Recovered Task"), anyString(), eq("TASK"), any(), any(), any(), contains("TASK_DUE:"));
    }

    @Test
    void evaluateTasks_detectsOverdueTask() {
        LocalDate yesterday = LocalDate.now(zone).minusDays(1);

        Task task = new Task();
        task.id = UUID.randomUUID();
        task.user = user;
        task.title = "Past Deadline Project";
        task.date = yesterday;
        task.status = "pending";

        when(taskRepo.findByUserIdOrderByDateAscTimeAsc(user.id)).thenReturn(List.of(task));
        when(notificationRepo.existsByUserIdAndDedupKey(eq(user.id), anyString())).thenReturn(false);
        when(notificationService.createNotification(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Optional.of(new Notification(user, "T", "M", "TASK", "URGENT", "task", task.id.toString(), "k")));

        int count = scheduler.evaluateTasks(Instant.now(), user, pref, zone);

        assertEquals(1, count);
        verify(notificationService).createNotification(
                eq(user),
                contains("Task Overdue: Past Deadline Project"),
                anyString(),
                eq("TASK"),
                eq("URGENT"),
                eq("task"),
                eq(task.id.toString()),
                contains("TASK_OVERDUE:")
        );
        verify(deliveryService).sendTaskReminderEmail(eq(user), contains("TASK_OVERDUE:"), eq("Past Deadline Project"), any(), any(), any(), eq(true));
    }

    @Test
    void evaluateTimetable_notifiesUpcomingEvent() {
        LocalDate today = LocalDate.now(zone);
        LocalTime start = LocalTime.now(zone).plusMinutes(10);
        LocalTime end = start.plusHours(1);
        String startStr = String.format("%02d:%02d", start.getHour(), start.getMinute());
        String endStr = String.format("%02d:%02d", end.getHour(), end.getMinute());

        TimetableMonth m = new TimetableMonth(user, today.getYear() + "-" + String.format("%02d", today.getMonthValue()));
        TimetableEntry entry = new TimetableEntry(m, today, "Math Lecture", startStr, endStr, null, "Room 101", false);
        entry.id = UUID.randomUUID();

        when(timetableRepo.findByTimetableMonthUserIdAndDateBetween(eq(user.id), any(), any())).thenReturn(List.of(entry));
        when(notificationRepo.existsByUserIdAndDedupKey(eq(user.id), anyString())).thenReturn(false);
        when(notificationService.createNotification(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Optional.of(new Notification(user, "T", "M", "TIMETABLE", "NORMAL", "timetable", entry.id.toString(), "k")));

        int count = scheduler.evaluateTimetable(Instant.now(), user, pref, zone);

        assertEquals(1, count);
        verify(notificationService).createNotification(
                eq(user),
                contains("Timetable Event Starting Soon: Math Lecture"),
                anyString(),
                eq("TIMETABLE"),
                eq("NORMAL"),
                eq("timetable"),
                eq(entry.id.toString()),
                contains("TIMETABLE_ENTRY:")
        );
        verify(deliveryService).sendTimetableReminderEmail(eq(user), contains("TIMETABLE_ENTRY:"), eq("Math Lecture"), eq(startStr), eq(endStr));
    }

    @Test
    void evaluateCustomReminders_advancesDailyReminder() {
        Instant now = Instant.now();
        Instant pastDue = now.minusSeconds(60);

        CustomReminder r = new CustomReminder(user, "Drink Water", "Stay hydrated", pastDue, "DAILY", "IN_APP");
        r.id = UUID.randomUUID();

        when(reminderRepo.findTop50ByActiveTrueAndRemindAtLessThanEqualOrderByRemindAtAsc(any())).thenReturn(List.of(r));

        int processed = scheduler.evaluateCustomReminders(now);

        assertEquals(1, processed);
        assertTrue(r.active);
        assertTrue(r.remindAt.isAfter(now)); // advanced by 1 day
        verify(reminderRepo).save(r);
        verify(notificationService).createNotification(
                eq(user),
                eq("Drink Water"),
                eq("Stay hydrated"),
                eq("CUSTOM"),
                eq("NORMAL"),
                eq("custom_reminder"),
                eq(r.id.toString()),
                anyString()
        );
    }

    @Test
    void evaluateCustomReminders_coalescesMultipleMissedOccurrencesIntoLatestOne() {
        Instant now = Instant.parse("2026-11-20T20:00:00Z");
        pref.timezone = "America/New_York";
        CustomReminder reminder = new CustomReminder(user, "Daily", "", Instant.parse("2026-11-17T14:00:00Z"), "DAILY", "IN_APP");
        reminder.id = UUID.randomUUID();
        when(reminderRepo.findTop50ByActiveTrueAndRemindAtLessThanEqualOrderByRemindAtAsc(now)).thenReturn(List.of(reminder));

        assertEquals(1, scheduler.evaluateCustomReminders(now));
        assertEquals(Instant.parse("2026-11-21T14:00:00Z"), reminder.remindAt);
        verify(notificationService).createNotification(eq(user), eq("Daily"), anyString(), eq("CUSTOM"), any(), any(), any(),
                contains("CUSTOM_REMINDER:" + reminder.id + ":" + Instant.parse("2026-11-20T14:00:00Z").toEpochMilli()));
    }

    @Test
    void onApplicationWakeup_schedulesCatchupOffMainThreadAndExecutesOnce() throws Exception {
        ThreadPoolTaskScheduler taskScheduler = new ThreadPoolTaskScheduler();
        taskScheduler.setPoolSize(1);
        taskScheduler.setThreadNamePrefix("timeflow-catchup-");
        taskScheduler.initialize();

        try {
            SchedulerLeaseService.Lease activeLease = new SchedulerLeaseService.Lease("notification-reminder-evaluation", UUID.randomUUID());
            CountDownLatch executed = new CountDownLatch(1);
            AtomicReference<String> executionThread = new AtomicReference<>();

            when(leaseService.claim("notification-reminder-evaluation")).thenReturn(Optional.of(activeLease));
            when(leaseService.renew(activeLease)).thenReturn(true);
            when(leaseService.complete(activeLease)).thenReturn(true);
            when(userRepo.findByDisabledFalse()).thenAnswer(inv -> {
                executionThread.set(Thread.currentThread().getName());
                executed.countDown();
                return List.of();
            });
            when(reminderRepo.findTop50ByActiveTrueAndRemindAtLessThanEqualOrderByRemindAtAsc(any())).thenReturn(List.of());

            NotificationSchedulerService asyncScheduler = new NotificationSchedulerService(
                    userRepo, taskRepo, timetableRepo, roadmapRepo,
                    notificationRepo, preferenceRepo, reminderRepo,
                    notificationService, deliveryService, pushService, leaseService,
                    "Asia/Kolkata", taskScheduler, 20L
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

    @Test
    void evaluateReminders_rejectsOverlappingInProcessExecution() throws Exception {
        SchedulerLeaseService.Lease activeLease = new SchedulerLeaseService.Lease("notification-reminder-evaluation", UUID.randomUUID());
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        when(leaseService.claim("notification-reminder-evaluation")).thenReturn(Optional.of(activeLease));
        when(leaseService.renew(activeLease)).thenReturn(true);
        when(leaseService.complete(activeLease)).thenReturn(true);
        when(userRepo.findByDisabledFalse()).thenAnswer(inv -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return List.of();
        });
        when(reminderRepo.findTop50ByActiveTrueAndRemindAtLessThanEqualOrderByRemindAtAsc(any())).thenReturn(List.of());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<NotificationSchedulerService.EvaluationSummary> first =
                    pool.submit(() -> scheduler.evaluateReminders(Instant.now()));
            assertTrue(entered.await(5, TimeUnit.SECONDS));

            // Overlapping call in the same JVM must return immediately without claiming a lease
            var overlapped = scheduler.evaluateReminders(Instant.now());
            assertEquals(0, overlapped.usersEvaluated());
            verify(leaseService, times(1)).claim("notification-reminder-evaluation");

            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            verify(leaseService, times(1)).complete(activeLease);
        } finally {
            pool.shutdownNow();
        }
    }
}
