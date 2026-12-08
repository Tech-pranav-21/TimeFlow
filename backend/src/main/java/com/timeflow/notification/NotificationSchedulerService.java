package com.timeflow.notification;

import com.timeflow.config.SchedulerConfig;
import com.timeflow.entity.*;
import com.timeflow.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

@Service
public class NotificationSchedulerService {
    private static final Logger log = LoggerFactory.getLogger(NotificationSchedulerService.class);
    private static final String REMINDER_EVALUATION_JOB = "notification-reminder-evaluation";
    private static final Duration RECOVERY_WINDOW = Duration.ofHours(24);

    private final UserRepository userRepo;
    private final TaskRepository taskRepo;
    private final TimetableEntryRepository timetableRepo;
    private final RoadmapTopicRepository roadmapRepo;
    private final NotificationRepository notificationRepo;
    private final NotificationPreferenceRepository preferenceRepo;
    private final CustomReminderRepository reminderRepo;
    private final NotificationService notificationService;
    private final NotificationDeliveryService deliveryService;
    private final PushNotificationService pushService;
    private final SchedulerLeaseService leaseService;
    private final String defaultTimezone;
    private final TaskScheduler startupCatchupScheduler;
    private final long startupCatchupDelayMs;
    private final AtomicBoolean inProgress = new AtomicBoolean(false);
    private final AtomicBoolean startupCatchupScheduled = new AtomicBoolean(false);

    public record EvaluationSummary(
            int usersEvaluated,
            int notificationsCreated,
            int emailsDispatched,
            int customRemindersProcessed
    ) {}

    public NotificationSchedulerService(
            UserRepository userRepo,
            TaskRepository taskRepo,
            TimetableEntryRepository timetableRepo,
            RoadmapTopicRepository roadmapRepo,
            NotificationRepository notificationRepo,
            NotificationPreferenceRepository preferenceRepo,
            CustomReminderRepository reminderRepo,
            NotificationService notificationService,
            NotificationDeliveryService deliveryService,
            PushNotificationService pushService,
            SchedulerLeaseService leaseService,
            String defaultTimezone) {
        this(
                userRepo,
                taskRepo,
                timetableRepo,
                roadmapRepo,
                notificationRepo,
                preferenceRepo,
                reminderRepo,
                notificationService,
                deliveryService,
                pushService,
                leaseService,
                defaultTimezone,
                null,
                0L
        );
    }

    @Autowired
    public NotificationSchedulerService(
            UserRepository userRepo,
            TaskRepository taskRepo,
            TimetableEntryRepository timetableRepo,
            RoadmapTopicRepository roadmapRepo,
            NotificationRepository notificationRepo,
            NotificationPreferenceRepository preferenceRepo,
            CustomReminderRepository reminderRepo,
            NotificationService notificationService,
            NotificationDeliveryService deliveryService,
            PushNotificationService pushService,
            SchedulerLeaseService leaseService,
            @Value("${app.timezone:Asia/Kolkata}") String defaultTimezone,
            @Qualifier(SchedulerConfig.STARTUP_CATCHUP_SCHEDULER) TaskScheduler startupCatchupScheduler,
            @Value("${app.scheduler.startup-catchup-delay-ms:5000}") long startupCatchupDelayMs) {
        this.userRepo = userRepo;
        this.taskRepo = taskRepo;
        this.timetableRepo = timetableRepo;
        this.roadmapRepo = roadmapRepo;
        this.notificationRepo = notificationRepo;
        this.preferenceRepo = preferenceRepo;
        this.reminderRepo = reminderRepo;
        this.notificationService = notificationService;
        this.deliveryService = deliveryService;
        this.pushService = pushService;
        this.leaseService = leaseService;
        this.defaultTimezone = defaultTimezone;
        this.startupCatchupScheduler = startupCatchupScheduler;
        this.startupCatchupDelayMs = Math.max(0L, startupCatchupDelayMs);
    }

    /**
     * Recovery Hook: Triggered upon application boot or wake-up from sleep (Render free tier).
     * Schedules the catch-up sweep asynchronously on a bounded background scheduler so
     * ApplicationReadyEvent returns immediately and initial HTTP requests are not blocked.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationWakeup() {
        if (!startupCatchupScheduled.compareAndSet(false, true)) {
            log.debug("Startup notification catch-up already scheduled; skipping duplicate event.");
            return;
        }
        if (startupCatchupScheduler != null) {
            Instant runAt = Instant.now().plusMillis(startupCatchupDelayMs);
            log.info("Backend wake-up detected: scheduling background notification catch-up scan in {} ms.", startupCatchupDelayMs);
            startupCatchupScheduler.schedule(() -> evaluateReminders(Instant.now()), runAt);
        } else {
            log.info("Backend wake-up detected: initiating immediate notification catch-up scan.");
            evaluateReminders(Instant.now());
        }
    }

    /**
     * Periodic evaluation: Runs every 60 seconds after an initial delay while the application is awake.
     */
    @Scheduled(
            initialDelayString = "${app.notifications.scheduler.initial-delay-ms:60000}",
            fixedDelayString = "${app.notifications.scheduler.rate-ms:60000}"
    )
    public void scheduledEvaluation() {
        evaluateReminders(Instant.now());
    }

    /**
     * Evaluates all reminders against durable database entities.
     * Thread-safe, non-blocking, and idempotent.
     */
    public EvaluationSummary evaluateReminders(Instant now) {
        if (!inProgress.compareAndSet(false, true)) {
            log.debug("Notification reminder evaluation already running in this instance; skipping overlapping run.");
            return new EvaluationSummary(0, 0, 0, 0);
        }

        Optional<SchedulerLeaseService.Lease> lease = Optional.empty();
        int usersEvaluated = 0;
        int notificationsCreated = 0;
        int emailsDispatched = 0;
        int customProcessed = 0;

        try {
            lease = leaseService.claim(REMINDER_EVALUATION_JOB);
            if (lease.isEmpty()) {
                log.debug("Reminder evaluation is leased by another application instance.");
                return new EvaluationSummary(0, 0, 0, 0);
            }
            final SchedulerLeaseService.Lease activeLease = lease.get();
            List<AppUser> activeUsers = userRepo.findByDisabledFalse();
            for (AppUser user : activeUsers) {
                if (!leaseService.renew(activeLease)) {
                    log.warn("Reminder evaluation lease was reclaimed; stopping stale worker.");
                    break;
                }
                if (user.isBlocked(now)) continue;

                usersEvaluated++;
                NotificationPreference pref = notificationService.getOrCreatePreferences(user);
                ZoneId zone = resolveZoneId(pref.timezone);

                // 1. Task Reminders
                int taskNotifs = evaluateTasks(now, user, pref, zone);
                notificationsCreated += taskNotifs;

                // 2. Timetable Reminders
                int timetableNotifs = evaluateTimetable(now, user, pref, zone);
                notificationsCreated += timetableNotifs;

                // 3. Roadmap Milestone Reminders
                int roadmapNotifs = evaluateRoadmap(now, user, pref, zone);
                notificationsCreated += roadmapNotifs;

                // 4. Daily Productivity Digest
                int dailyNotifs = evaluateDailyDigest(now, user, pref, zone);
                notificationsCreated += dailyNotifs;
            }

            // 5. Custom Reminders
            if (leaseService.renew(activeLease)) {
                customProcessed = evaluateCustomReminders(now, () -> leaseService.renew(activeLease));
            }

            // 6. Retry Failed Deliveries and recover stuck mid-flight crashes
            if (leaseService.renew(activeLease)) {
                emailsDispatched += retryFailedDeliveries(now);
            }

        } catch (Exception e) {
            log.error("Error during reminder evaluation: {}", e.getMessage(), e);
        } finally {
            lease.ifPresent(l -> {
                try {
                    leaseService.complete(l);
                } catch (Exception ex) {
                    log.warn("Failed to release reminder evaluation lease: {}", ex.getMessage());
                }
            });
            inProgress.set(false);
        }

        return new EvaluationSummary(usersEvaluated, notificationsCreated, emailsDispatched, customProcessed);
    }

    @Transactional
    public int evaluateTasks(Instant now, AppUser user, NotificationPreference pref, ZoneId zone) {
        int count = 0;
        LocalDate today = now.atZone(zone).toLocalDate();
        List<Task> pendingTasks = taskRepo.findByUserIdOrderByDateAscTimeAsc(user.id).stream()
                .filter(t -> !"completed".equalsIgnoreCase(t.status))
                .toList();

        for (Task task : pendingTasks) {
            // Task Due Time check
            if (task.time != null && !task.time.isBlank() && pref.taskReminders) {
                LocalTime taskTime = parseTime(task.time);
                if (taskTime != null) {
                    Instant scheduledInstant = ZonedDateTime.of(task.date, taskTime, zone).toInstant();
                    long minutesUntilDue = Duration.between(now, scheduledInstant).toMinutes();

                    // Recover a missed task occurrence once for 24 hours; older tasks use overdue recovery.
                    if (minutesUntilDue <= pref.reminderLeadTimeMinutes && !scheduledInstant.isBefore(now.minus(RECOVERY_WINDOW))) {
                        String dedupKey = "TASK_DUE:" + task.id + ":" + task.date + ":" + task.time;
                        if (!notificationRepo.existsByUserIdAndDedupKey(user.id, dedupKey)) {
                            Optional<Notification> n = notificationService.createNotification(
                                     user,
                                     "Task Due Soon: " + task.title,
                                     "Your task is scheduled for " + task.time + " today.",
                                     "TASK",
                                     "NORMAL",
                                     "task",
                                     task.id.toString(),
                                     dedupKey
                            );
                            if (n.isPresent()) {
                                count++;
                                if (pref.emailEnabled && !user.isDemo && deliveryService != null) {
                                    deliveryService.sendTaskReminderEmail(user, dedupKey, task.title, task.time, task.deadline, task.priority, false);
                                }
                            }
                            if (pref.pushEnabled) {
                                pushService.sendPushToUser(user.id, "Task Due Soon: " + task.title,
                                        "Your task is scheduled for " + task.time + " today.", "/dashboard", dedupKey);
                            }
                        }
                    }
                }
            }

            // Task Deadline check
            if (task.deadline != null && !task.deadline.isBlank() && pref.deadlineReminders) {
                LocalTime deadlineTime = parseTime(task.deadline);
                if (deadlineTime != null) {
                    Instant deadlineInstant = ZonedDateTime.of(task.date, deadlineTime, zone).toInstant();
                    long minutesUntilDeadline = Duration.between(now, deadlineInstant).toMinutes();

                    if (minutesUntilDeadline <= pref.reminderLeadTimeMinutes && !deadlineInstant.isBefore(now.minus(RECOVERY_WINDOW))) {
                        String dedupKey = "TASK_DEADLINE:" + task.id + ":" + task.date + ":" + task.deadline;
                        if (!notificationRepo.existsByUserIdAndDedupKey(user.id, dedupKey)) {
                            Optional<Notification> n = notificationService.createNotification(
                                     user,
                                     "Deadline Approaching: " + task.title,
                                     "Task deadline is at " + task.deadline + " today.",
                                     "TASK",
                                     "HIGH",
                                     "task",
                                     task.id.toString(),
                                     dedupKey
                            );
                            if (n.isPresent()) {
                                count++;
                                if (pref.emailEnabled && !user.isDemo && deliveryService != null) {
                                    deliveryService.sendTaskReminderEmail(user, dedupKey, task.title, task.time, task.deadline, task.priority, false);
                                }
                            }
                            if (pref.pushEnabled) {
                                pushService.sendPushToUser(user.id, "Deadline Approaching: " + task.title,
                                        "Task deadline is at " + task.deadline + " today.", "/dashboard", dedupKey);
                            }
                        }
                    }
                }
            }

            // Task Overdue check
            if (pref.overdueReminders) {
                boolean isOverdue = false;
                if (task.date.isBefore(today)) {
                    LocalTime taskTime = parseTime(task.time);
                    isOverdue = taskTime == null || now.isAfter(ZonedDateTime.of(task.date, taskTime, zone)
                            .toInstant().plus(RECOVERY_WINDOW));
                } else if (task.date.isEqual(today) && task.time != null && !task.time.isBlank()) {
                    LocalTime tTime = parseTime(task.time);
                    if (tTime != null) {
                        Instant scheduledInstant = ZonedDateTime.of(task.date, tTime, zone).toInstant();
                        if (now.isAfter(scheduledInstant.plus(RECOVERY_WINDOW))) {
                            isOverdue = true;
                        }
                    }
                }

                if (isOverdue) {
                    // Only alert overdue tasks within a 7-day validity window
                    if (task.date.isAfter(today.minusDays(7))) {
                        String dedupKey = "TASK_OVERDUE:" + task.id + ":" + task.date;
                        if (!notificationRepo.existsByUserIdAndDedupKey(user.id, dedupKey)) {
                            Optional<Notification> n = notificationService.createNotification(
                                     user,
                                     "Task Overdue: " + task.title,
                                     "This task was due on " + task.date + (task.time != null ? " at " + task.time : "") + " and remains incomplete.",
                                     "TASK",
                                     "URGENT",
                                     "task",
                                     task.id.toString(),
                                     dedupKey
                            );
                            if (n.isPresent()) {
                                count++;
                                if (pref.emailEnabled && !user.isDemo && deliveryService != null) {
                                    deliveryService.sendTaskReminderEmail(user, dedupKey, task.title, task.time, task.deadline, task.priority, true);
                                }
                            }
                            if (pref.pushEnabled) {
                                pushService.sendPushToUser(user.id, "Task Overdue: " + task.title,
                                        "This task remains incomplete.", "/dashboard", dedupKey);
                            }
                        }
                    }
                }
            }
        }
        return count;
    }

    @Transactional
    public int evaluateTimetable(Instant now, AppUser user, NotificationPreference pref, ZoneId zone) {
        if (!pref.timetableReminders) return 0;
        int count = 0;
        LocalDate today = now.atZone(zone).toLocalDate();
        List<TimetableEntry> entries = timetableRepo.findByTimetableMonthUserIdAndDateBetween(user.id, today.minusDays(1), today);

        for (TimetableEntry entry : entries) {
            LocalTime startTime = parseTime(entry.startTime);
            if (startTime == null) continue;

            Instant eventInstant = ZonedDateTime.of(entry.date, startTime, zone).toInstant();
            long minutesUntilStart = Duration.between(now, eventInstant).toMinutes();

            if (minutesUntilStart <= pref.reminderLeadTimeMinutes && !eventInstant.isBefore(now.minus(RECOVERY_WINDOW))) {
                String dedupKey = "TIMETABLE_ENTRY:" + entry.id + ":" + entry.date + ":" + entry.startTime;
                if (!notificationRepo.existsByUserIdAndDedupKey(user.id, dedupKey)) {
                    Optional<Notification> n = notificationService.createNotification(
                            user,
                            "Timetable Event Starting Soon: " + entry.title,
                            "Your scheduled block starts in " + Math.max(0, minutesUntilStart) + " minutes (" + entry.startTime + " - " + entry.endTime + ").",
                            "TIMETABLE",
                            "NORMAL",
                            "timetable",
                            entry.id.toString(),
                            dedupKey
                    );
                    if (n.isPresent()) {
                        count++;
                        if (pref.emailEnabled && !user.isDemo && deliveryService != null) {
                            deliveryService.sendTimetableReminderEmail(user, dedupKey, entry.title, entry.startTime, entry.endTime);
                        }
                    }
                    if (pref.pushEnabled) {
                        pushService.sendPushToUser(user.id, "Timetable Event Starting Soon: " + entry.title,
                                "Your scheduled block starts in " + Math.max(0, minutesUntilStart) + " minutes.", "/dashboard", dedupKey);
                    }
                }
            }
        }
        return count;
    }

    @Transactional
    public int evaluateRoadmap(Instant now, AppUser user, NotificationPreference pref, ZoneId zone) {
        if (!pref.roadmapReminders) return 0;
        int count = 0;
        YearMonth currentMonth = YearMonth.from(now.atZone(zone));
        String currentMonthStr = currentMonth.toString();
        LocalDate today = now.atZone(zone).toLocalDate();
        int daysUntilMonthEnd = currentMonth.lengthOfMonth() - today.getDayOfMonth();

        List<RoadmapTopic> pendingTopics = roadmapRepo.findByRoadmapUserIdAndStatusNot(user.id, "completed");

        for (RoadmapTopic topic : pendingTopics) {
            // Milestone approaching end of month
            if (currentMonthStr.equals(topic.month) && daysUntilMonthEnd <= 3) {
                String dedupKey = "ROADMAP_DUE_SOON:" + topic.id + ":" + topic.month;
                if (!notificationRepo.existsByUserIdAndDedupKey(user.id, dedupKey)) {
                    Optional<Notification> n = notificationService.createNotification(
                            user,
                            "Roadmap Milestone Due Soon: " + topic.title,
                            "Topic scheduled for " + topic.month + " has only " + daysUntilMonthEnd + " days left this month.",
                            "ROADMAP",
                            "NORMAL",
                            "roadmap",
                            topic.id.toString(),
                            dedupKey
                    );
                    if (n.isPresent()) count++;
                    if (pref.pushEnabled) {
                        pushService.sendPushToUser(user.id, "Roadmap Milestone Due Soon: " + topic.title,
                                "This milestone is due this month.", "/dashboard", dedupKey);
                    }
                }
            }

            // Milestone Overdue from past months
            if (topic.month.compareTo(currentMonthStr) < 0) {
                String dedupKey = "ROADMAP_OVERDUE:" + topic.id + ":" + topic.month;
                if (!notificationRepo.existsByUserIdAndDedupKey(user.id, dedupKey)) {
                    Optional<Notification> n = notificationService.createNotification(
                            user,
                            "Overdue Roadmap Milestone: " + topic.title,
                            "Topic from " + topic.month + " is still pending. Consider updating its schedule or reviewing progress.",
                            "ROADMAP",
                            "HIGH",
                            "roadmap",
                            topic.id.toString(),
                            dedupKey
                    );
                    if (n.isPresent()) count++;
                    if (pref.pushEnabled) {
                        pushService.sendPushToUser(user.id, "Overdue Roadmap Milestone: " + topic.title,
                                "This milestone is still pending.", "/dashboard", dedupKey);
                    }
                }
            }
        }
        return count;
    }

    @Transactional
    public int evaluateDailyDigest(Instant now, AppUser user, NotificationPreference pref, ZoneId zone) {
        if (!pref.dailyDigestEnabled) return 0;
        LocalDate today = now.atZone(zone).toLocalDate();
        LocalTime digestTime = parseTime(pref.dailyDigestTime);
        if (digestTime == null) digestTime = LocalTime.of(9, 0);

        LocalTime currentTime = now.atZone(zone).toLocalTime();
        if (currentTime.isBefore(digestTime)) return 0;

        String dedupKey = "DAILY_DIGEST:" + user.id + ":" + today;
        if (notificationRepo.existsByUserIdAndDedupKey(user.id, dedupKey)) return 0;

        List<Task> todayTasks = taskRepo.findByUserIdOrderByDateAscTimeAsc(user.id).stream()
                .filter(t -> today.equals(t.date) && !"completed".equalsIgnoreCase(t.status))
                .toList();
        List<TimetableEntry> todayEntries = timetableRepo.findByTimetableMonthUserIdAndDate(user.id, today);

        int pendingCount = todayTasks.size();
        int eventCount = todayEntries.size();

        Optional<Notification> n = notificationService.createNotification(
                user,
                "Daily Productivity Briefing",
                "Good day! You have " + pendingCount + " pending task(s) and " + eventCount + " scheduled block(s) today.",
                "DAILY",
                "LOW",
                "dashboard",
                null,
                dedupKey
        );

        if (n.isPresent()) {
            if (pref.emailEnabled && !user.isDemo && deliveryService != null) {
                deliveryService.sendDailyDigestEmail(user, dedupKey, pendingCount, eventCount);
            }
            if (pref.pushEnabled) {
                pushService.sendPushToUser(user.id, "Daily Productivity Briefing",
                        "You have " + pendingCount + " pending task(s) and " + eventCount + " scheduled block(s) today.", "/dashboard", dedupKey);
            }
            return 1;
        }
        if (pref.pushEnabled) {
            pushService.sendPushToUser(user.id, "Daily Productivity Briefing",
                    "You have " + pendingCount + " pending task(s) and " + eventCount + " scheduled block(s) today.", "/dashboard", dedupKey);
        }
        return 0;
    }

    @Transactional
    public int evaluateCustomReminders(Instant now) {
        return evaluateCustomReminders(now, () -> true);
    }

    private int evaluateCustomReminders(Instant now, BooleanSupplier stillOwnsLease) {
        List<CustomReminder> dueReminders = reminderRepo.findTop50ByActiveTrueAndRemindAtLessThanEqualOrderByRemindAtAsc(now);
        int processed = 0;

        for (CustomReminder reminder : dueReminders) {
            if (!stillOwnsLease.getAsBoolean()) {
                log.warn("Reminder recovery lease was reclaimed; stopping before claiming more reminders.");
                break;
            }
            AppUser user = reminder.user;
            NotificationPreference pref = notificationService.getOrCreatePreferences(user);
            ZoneId zone = resolveZoneId(pref.timezone);
            Instant occurrence = latestOccurrenceAtOrBefore(reminder, now, zone);
            String dedupKey = "CUSTOM_REMINDER:" + reminder.id + ":" + occurrence.toEpochMilli();
            String deliveryPref = reminder.deliveryPreference != null ? reminder.deliveryPreference.toUpperCase() : "IN_APP";

            // In-App Notification
            if ("IN_APP".equals(deliveryPref) || "BOTH".equals(deliveryPref)) {
                notificationService.createNotification(
                        user,
                        reminder.title,
                        (reminder.description != null && !reminder.description.isBlank())
                                ? reminder.description
                                : "Custom Reminder scheduled for now",
                        "CUSTOM",
                        "NORMAL",
                        "custom_reminder",
                        reminder.id.toString(),
                        dedupKey
                );
            }

            // Email Delivery
            if (("EMAIL".equals(deliveryPref) || "BOTH".equals(deliveryPref)) && pref.emailEnabled && !user.isDemo && pref.customRemindersEnabled && deliveryService != null) {
                deliveryService.sendCustomReminderEmail(user, dedupKey, reminder.title, reminder.description);
            }

            // Browser Push Delivery
            if ("PUSH".equals(deliveryPref) && pref.pushEnabled && pref.customRemindersEnabled) {
                pushService.sendPushToUser(user.id, reminder.title, reminder.description, "/dashboard", dedupKey);
            }

            // Handle recurring repetition or completion
            advanceOrDeactivateReminder(reminder, occurrence, zone);
            reminderRepo.save(reminder);
            processed++;
        }
        return processed;
    }

    private Instant latestOccurrenceAtOrBefore(CustomReminder reminder, Instant now, ZoneId zone) {
        ZonedDateTime first = reminder.remindAt.atZone(zone);
        ZonedDateTime current = now.atZone(zone);
        String repeat = reminder.repeatOption != null ? reminder.repeatOption.toUpperCase() : "NONE";
        if ("NONE".equals(repeat) || first.toInstant().isAfter(now)) return reminder.remindAt;
        ZonedDateTime candidate = switch (repeat) {
            case "DAILY" -> first.plusDays(Math.max(0, ChronoUnit.DAYS.between(first.toLocalDate(), current.toLocalDate())));
            case "WEEKLY" -> first.plusWeeks(Math.max(0, ChronoUnit.DAYS.between(first.toLocalDate(), current.toLocalDate()) / 7));
            case "MONTHLY" -> first.plusMonths(Math.max(0, ChronoUnit.MONTHS.between(YearMonth.from(first), YearMonth.from(current))));
            default -> first;
        };
        while (candidate.toInstant().isAfter(now)) {
            candidate = switch (repeat) {
                case "DAILY" -> candidate.minusDays(1);
                case "WEEKLY" -> candidate.minusWeeks(1);
                case "MONTHLY" -> candidate.minusMonths(1);
                default -> candidate;
            };
        }
        return candidate.toInstant();
    }

    private void advanceOrDeactivateReminder(CustomReminder reminder, Instant occurrence, ZoneId zone) {
        String rep = reminder.repeatOption != null ? reminder.repeatOption.toUpperCase() : "NONE";
        ZonedDateTime current = occurrence.atZone(zone);

        switch (rep) {
            case "DAILY" -> reminder.remindAt = current.plusDays(1).toInstant();
            case "WEEKLY" -> reminder.remindAt = current.plusWeeks(1).toInstant();
            case "MONTHLY" -> reminder.remindAt = current.plusMonths(1).toInstant();
            default -> reminder.active = false;
        }
        reminder.updatedAt = Instant.now();
    }

    public int retryFailedDeliveries(Instant now) {
        int pushRetries = pushService.retryPendingPushDeliveries(now);
        if (deliveryService != null) {
            return pushRetries + deliveryService.retryPendingAndFailedDeliveries(now);
        }
        return pushRetries;
    }

    private ZoneId resolveZoneId(String tz) {
        if (tz == null || tz.isBlank()) {
            return ZoneId.of(defaultTimezone);
        }
        try {
            return ZoneId.of(tz.trim());
        } catch (Exception e) {
            return ZoneId.of(defaultTimezone);
        }
    }

    private LocalTime parseTime(String timeStr) {
        if (timeStr == null || timeStr.isBlank()) return null;
        String trimmed = timeStr.trim();
        try {
            if (trimmed.length() == 4 && trimmed.indexOf(':') == 1) {
                trimmed = "0" + trimmed;
            }
            return LocalTime.parse(trimmed, DateTimeFormatter.ofPattern("HH:mm"));
        } catch (Exception e) {
            try {
                return LocalTime.parse(trimmed);
            } catch (Exception ignored) {
                return null;
            }
        }
    }
}
