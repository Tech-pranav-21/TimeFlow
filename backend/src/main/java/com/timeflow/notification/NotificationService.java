package com.timeflow.notification;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;

@Service
@Transactional
public class NotificationService {
    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final Set<String> REMINDER_REPEATS = Set.of("NONE", "DAILY", "WEEKLY", "MONTHLY");
    private static final Set<String> REMINDER_CHANNELS = Set.of("IN_APP", "EMAIL", "BOTH", "PUSH");
    private static final int MAX_CUSTOM_REMINDERS = 100;

    private final NotificationRepository notificationRepo;
    private final NotificationPreferenceRepository preferenceRepo;
    private final CustomReminderRepository reminderRepo;
    private final NotificationDeliveryRepository deliveryRepo;

    @PersistenceContext
    private EntityManager entityManager;

    public NotificationService(
            NotificationRepository notificationRepo,
            NotificationPreferenceRepository preferenceRepo,
            CustomReminderRepository reminderRepo,
            NotificationDeliveryRepository deliveryRepo) {
        this.notificationRepo = notificationRepo;
        this.preferenceRepo = preferenceRepo;
        this.reminderRepo = reminderRepo;
        this.deliveryRepo = deliveryRepo;
    }

    @Transactional
    public NotificationPreference getOrCreatePreferences(AppUser user) {
        return preferenceRepo.findByUserId(user.id).orElseGet(() -> {
            AppUser targetUser = user;
            if (entityManager != null && user.id != null) {
                AppUser managed = entityManager.find(AppUser.class, user.id);
                if (managed != null) {
                    targetUser = managed;
                }
            }
            NotificationPreference np = new NotificationPreference(targetUser);
            if (targetUser.isDemo) {
                np.emailEnabled = false;
            }
            return preferenceRepo.save(np);
        });
    }

    public NotificationPreference getPreferences(UUID userId) {
        return preferenceRepo.findByUserId(userId).orElse(null);
    }

    public NotificationPreference updatePreferences(AppUser user, Map<String, Object> req) {
        NotificationPreference pref = getOrCreatePreferences(user);

        if (req.containsKey("inAppEnabled")) pref.inAppEnabled = bool(req.get("inAppEnabled"), pref.inAppEnabled);
        if (req.containsKey("emailEnabled")) pref.emailEnabled = bool(req.get("emailEnabled"), pref.emailEnabled);
        if (req.containsKey("pushEnabled")) pref.pushEnabled = bool(req.get("pushEnabled"), pref.pushEnabled);
        if (req.containsKey("taskReminders")) pref.taskReminders = bool(req.get("taskReminders"), pref.taskReminders);
        if (req.containsKey("deadlineReminders")) pref.deadlineReminders = bool(req.get("deadlineReminders"), pref.deadlineReminders);
        if (req.containsKey("overdueReminders")) pref.overdueReminders = bool(req.get("overdueReminders"), pref.overdueReminders);
        if (req.containsKey("timetableReminders")) pref.timetableReminders = bool(req.get("timetableReminders"), pref.timetableReminders);
        if (req.containsKey("roadmapReminders")) pref.roadmapReminders = bool(req.get("roadmapReminders"), pref.roadmapReminders);
        if (req.containsKey("learningReminders")) pref.learningReminders = bool(req.get("learningReminders"), pref.learningReminders);
        if (req.containsKey("dailyDigestEnabled")) pref.dailyDigestEnabled = bool(req.get("dailyDigestEnabled"), pref.dailyDigestEnabled);
        if (req.containsKey("dailyDigestTime")) pref.dailyDigestTime = validTime(str(req.get("dailyDigestTime"), null));
        if (req.containsKey("customRemindersEnabled")) pref.customRemindersEnabled = bool(req.get("customRemindersEnabled"), pref.customRemindersEnabled);
        if (req.containsKey("reminderLeadTimeMinutes")) {
            int lead = number(req.get("reminderLeadTimeMinutes"), -1);
            if (lead < 1 || lead > 1440) throw new IllegalArgumentException("Reminder lead time must be between 1 and 1440 minutes");
            pref.reminderLeadTimeMinutes = lead;
        }
        if (req.containsKey("timezone")) pref.timezone = validTimezone(str(req.get("timezone"), null));

        pref.updatedAt = Instant.now();
        return preferenceRepo.save(pref);
    }

    public Optional<Notification> createNotification(
            AppUser user, String title, String message, String category,
            String priority, String refType, String refId, String dedupKey) {
        NotificationPreference pref = getOrCreatePreferences(user);
        if (!pref.inAppEnabled) {
            log.debug("In-app notifications disabled for user {}", user.id);
            return Optional.empty();
        }

        // Category-level preference checks
        if ("TASK".equalsIgnoreCase(category) && !pref.taskReminders) return Optional.empty();
        if ("TIMETABLE".equalsIgnoreCase(category) && !pref.timetableReminders) return Optional.empty();
        if ("ROADMAP".equalsIgnoreCase(category) && !pref.roadmapReminders) return Optional.empty();
        if ("LEARNING".equalsIgnoreCase(category) && !pref.learningReminders) return Optional.empty();
        if ("DAILY".equalsIgnoreCase(category) && !pref.dailyDigestEnabled) return Optional.empty();
        if ("CUSTOM".equalsIgnoreCase(category) && !pref.customRemindersEnabled) return Optional.empty();

        if (dedupKey != null && !dedupKey.isBlank()) {
            if (notificationRepo.existsByUserIdAndDedupKey(user.id, dedupKey)) {
                log.debug("Notification with dedupKey {} already exists for user {}", dedupKey, user.id);
                return Optional.empty();
            }
        }

        Notification notification = new Notification(user, title, message, category, priority, refType, refId, dedupKey);
        Notification saved = notificationRepo.save(notification);

        // Record delivery
        if (dedupKey != null && !dedupKey.isBlank()) {
            try {
                NotificationDelivery delivery = new NotificationDelivery(user, "IN_APP", dedupKey, "DELIVERED");
                deliveryRepo.save(delivery);
            } catch (Exception e) {
                log.warn("Could not record delivery log: {}", e.getMessage());
            }
        }

        return Optional.of(saved);
    }

    public Page<Notification> getNotifications(UUID userId, boolean unreadOnly, String category, Pageable pageable) {
        if (category != null && !category.isBlank()) {
            String normalized = category.trim().toUpperCase(Locale.ROOT);
            if (!Set.of("TASK", "TIMETABLE", "ROADMAP", "DAILY", "CUSTOM", "SYSTEM").contains(normalized)) {
                throw new IllegalArgumentException("Unknown notification category");
            }
            return unreadOnly
                    ? notificationRepo.findByUserIdAndCategoryAndReadFalseOrderByCreatedAtDesc(userId, normalized, pageable)
                    : notificationRepo.findByUserIdAndCategoryOrderByCreatedAtDesc(userId, normalized, pageable);
        }
        if (unreadOnly) {
            return notificationRepo.findByUserIdAndReadFalseOrderByCreatedAtDesc(userId, pageable);
        }
        return notificationRepo.findByUserIdOrderByCreatedAtDesc(userId, pageable);
    }

    public long getUnreadCount(UUID userId) {
        return notificationRepo.countByUserIdAndReadFalse(userId);
    }

    public boolean markAsRead(UUID userId, UUID notificationId) {
        Optional<Notification> opt = notificationRepo.findByIdAndUserId(notificationId, userId);
        if (opt.isPresent()) {
            Notification n = opt.get();
            if (!n.read) {
                n.read = true;
                n.readAt = Instant.now();
                notificationRepo.save(n);
            }
            return true;
        }
        return false;
    }

    public int markAllAsRead(UUID userId) {
        return notificationRepo.markAllAsReadForUser(userId, Instant.now());
    }

    public boolean deleteNotification(UUID userId, UUID notificationId) {
        Optional<Notification> opt = notificationRepo.findByIdAndUserId(notificationId, userId);
        if (opt.isPresent()) {
            notificationRepo.delete(opt.get());
            return true;
        }
        return false;
    }

    public int clearAllNotifications(UUID userId) {
        return notificationRepo.deleteAllForUser(userId);
    }

    // Custom Reminders CRUD
    public List<CustomReminder> listCustomReminders(UUID userId) {
        return reminderRepo.findByUserIdOrderByRemindAtAsc(userId);
    }

    public CustomReminder createCustomReminder(AppUser user, Map<String, Object> req) {
        if (reminderRepo.countByUserId(user.id) >= MAX_CUSTOM_REMINDERS) throw new IllegalArgumentException("Maximum of 100 custom reminders reached");
        String title = validTitle(str(req.get("title"), null));
        String description = validDescription(str(req.get("description"), ""));
        Instant remindAt = validRemindAt(str(req.get("remindAt"), null));
        String repeatOption = validRepeat(str(req.get("repeatOption"), "NONE"));
        String deliveryPreference = validDeliveryChannel(str(req.get("deliveryPreference"), "IN_APP"));

        CustomReminder reminder = new CustomReminder(user, title, description, remindAt, repeatOption, deliveryPreference);
        return reminderRepo.save(reminder);
    }

    public CustomReminder updateCustomReminder(UUID userId, UUID reminderId, Map<String, Object> req) {
        CustomReminder reminder = reminderRepo.findByIdAndUserId(reminderId, userId)
                .orElseThrow(() -> new NoSuchElementException("Custom reminder not found"));

        if (req.containsKey("title")) {
            reminder.title = validTitle(str(req.get("title"), null));
        }
        if (req.containsKey("description")) reminder.description = validDescription(str(req.get("description"), ""));
        if (req.containsKey("remindAt")) reminder.remindAt = validRemindAt(str(req.get("remindAt"), null));
        if (req.containsKey("repeatOption")) reminder.repeatOption = validRepeat(str(req.get("repeatOption"), "NONE"));
        if (req.containsKey("deliveryPreference")) reminder.deliveryPreference = validDeliveryChannel(str(req.get("deliveryPreference"), "IN_APP"));
        if (req.containsKey("active")) reminder.active = bool(req.get("active"), reminder.active);

        reminder.updatedAt = Instant.now();
        return reminderRepo.save(reminder);
    }

    public boolean deleteCustomReminder(UUID userId, UUID reminderId) {
        Optional<CustomReminder> opt = reminderRepo.findByIdAndUserId(reminderId, userId);
        if (opt.isPresent()) {
            reminderRepo.delete(opt.get());
            return true;
        }
        return false;
    }

    private static boolean bool(Object v, boolean d) {
        if (v instanceof Boolean b) return b;
        return v != null ? Boolean.parseBoolean(v.toString()) : d;
    }

    private static String str(Object v, String d) {
        return (v != null && !v.toString().isBlank()) ? v.toString().trim() : d;
    }

    private static int number(Object v, int d) {
        if (v instanceof Number n) return n.intValue();
        if (v != null) {
            try { return Integer.parseInt(v.toString()); } catch (Exception ignored) {}
        }
        return d;
    }

    private static String validTitle(String value) {
        if (value == null || value.isBlank() || value.length() > 255) throw new IllegalArgumentException("Reminder title must be 1 to 255 characters");
        return value;
    }
    private static String validDescription(String value) {
        if (value.length() > 2000) throw new IllegalArgumentException("Reminder description must be at most 2000 characters");
        return value;
    }
    private static Instant validRemindAt(String value) {
        try {
            Instant parsed = Instant.parse(value);
            if (parsed.isBefore(Instant.now().minusSeconds(300))) throw new IllegalArgumentException("Reminder time cannot be more than five minutes in the past");
            return parsed;
        } catch (RuntimeException e) { throw new IllegalArgumentException("Invalid reminder timestamp"); }
    }
    private static String validRepeat(String value) {
        String normalized = value == null ? "NONE" : value.toUpperCase(Locale.ROOT);
        if (!REMINDER_REPEATS.contains(normalized)) throw new IllegalArgumentException("Invalid reminder recurrence");
        return normalized;
    }
    private static String validDeliveryChannel(String value) {
        String normalized = value == null ? "IN_APP" : value.toUpperCase(Locale.ROOT);
        if (!REMINDER_CHANNELS.contains(normalized)) throw new IllegalArgumentException("Invalid reminder delivery channel");
        return normalized;
    }
    private static String validTimezone(String value) {
        try { return ZoneId.of(value).getId(); } catch (Exception e) { throw new IllegalArgumentException("Invalid timezone"); }
    }
    private static String validTime(String value) {
        try { return LocalTime.parse(value).toString(); } catch (Exception e) { throw new IllegalArgumentException("Invalid daily digest time"); }
    }
}
