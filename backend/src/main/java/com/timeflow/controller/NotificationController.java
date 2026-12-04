package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.notification.NotificationService;
import com.timeflow.notification.PushNotificationService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api")
@Transactional
public class NotificationController extends ApiSupport {

    private final NotificationService notificationService;
    private final PushNotificationService pushService;

    public NotificationController(NotificationService notificationService, PushNotificationService pushService) {
        this.notificationService = notificationService;
        this.pushService = pushService;
    }

    // ---------------- In-App Notifications Endpoints ----------------

    @GetMapping("/notifications")
    public Map<String, Object> listNotifications(
            @AuthenticationPrincipal AppUser user,
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestParam(required = false) String category,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        AppUser me = me(user);
        int pageSize = Math.min(Math.max(1, size), 100);
        int pageIndex = Math.max(0, page);
        Page<Notification> notifPage = notificationService.getNotifications(me.id, unreadOnly, category, PageRequest.of(pageIndex, pageSize));

        List<Map<String, Object>> items = notifPage.getContent().stream()
                .map(this::outNotification)
                .toList();

        return m(
                "items", items,
                "totalElements", notifPage.getTotalElements(),
                "totalPages", notifPage.getTotalPages(),
                "currentPage", notifPage.getNumber(),
                "pageSize", notifPage.getSize(),
                "unreadCount", notificationService.getUnreadCount(me.id)
        );
    }

    @GetMapping("/notifications/unread-count")
    public Map<String, Object> getUnreadCount(@AuthenticationPrincipal AppUser user) {
        AppUser me = me(user);
        return m("unreadCount", notificationService.getUnreadCount(me.id));
    }

    @PatchMapping("/notifications/{id}/read")
    public Map<String, Object> markAsRead(@AuthenticationPrincipal AppUser user, @PathVariable UUID id) {
        AppUser me = me(user);
        boolean updated = notificationService.markAsRead(me.id, id);
        return m("success", updated, "unreadCount", notificationService.getUnreadCount(me.id));
    }

    @PostMapping("/notifications/mark-all-read")
    public Map<String, Object> markAllAsRead(@AuthenticationPrincipal AppUser user) {
        AppUser me = me(user);
        int count = notificationService.markAllAsRead(me.id);
        return m("success", true, "updatedCount", count, "unreadCount", 0L);
    }

    @DeleteMapping("/notifications/{id}")
    public Map<String, Object> deleteNotification(@AuthenticationPrincipal AppUser user, @PathVariable UUID id) {
        AppUser me = me(user);
        boolean deleted = notificationService.deleteNotification(me.id, id);
        return m("success", deleted, "unreadCount", notificationService.getUnreadCount(me.id));
    }

    @DeleteMapping("/notifications")
    public Map<String, Object> clearAllNotifications(@AuthenticationPrincipal AppUser user) {
        AppUser me = me(user);
        int deletedCount = notificationService.clearAllNotifications(me.id);
        return m("success", true, "deletedCount", deletedCount, "unreadCount", 0L);
    }

    // ---------------- Notification Preferences Endpoints ----------------

    @GetMapping("/notifications/preferences")
    public Map<String, Object> getPreferences(@AuthenticationPrincipal AppUser user) {
        AppUser me = me(user);
        NotificationPreference pref = notificationService.getOrCreatePreferences(me);
        return outPreferences(pref);
    }

    @PutMapping("/notifications/preferences")
    public Map<String, Object> updatePreferences(
            @AuthenticationPrincipal AppUser user,
            @RequestBody Map<String, Object> req) {
        AppUser me = me(user);
        NotificationPreference updated = notificationService.updatePreferences(me, req);
        return outPreferences(updated);
    }

    // ---------------- Custom Reminders Endpoints ----------------

    @GetMapping("/reminders")
    public List<Map<String, Object>> listReminders(@AuthenticationPrincipal AppUser user) {
        AppUser me = me(user);
        return notificationService.listCustomReminders(me.id).stream()
                .map(this::outReminder)
                .toList();
    }

    @PostMapping("/reminders")
    public ResponseEntity<Map<String, Object>> createReminder(
            @AuthenticationPrincipal AppUser user,
            @RequestBody Map<String, Object> req) {
        AppUser me = me(user);
        CustomReminder reminder = notificationService.createCustomReminder(me, req);
        return ResponseEntity.status(201).body(outReminder(reminder));
    }

    @PutMapping("/reminders/{id}")
    public Map<String, Object> updateReminder(
            @AuthenticationPrincipal AppUser user,
            @PathVariable UUID id,
            @RequestBody Map<String, Object> req) {
        AppUser me = me(user);
        CustomReminder reminder = notificationService.updateCustomReminder(me.id, id, req);
        return outReminder(reminder);
    }

    @DeleteMapping("/reminders/{id}")
    public Map<String, Object> deleteReminder(@AuthenticationPrincipal AppUser user, @PathVariable UUID id) {
        AppUser me = me(user);
        boolean deleted = notificationService.deleteCustomReminder(me.id, id);
        return m("success", deleted);
    }

    // ---------------- Web Push Endpoints ----------------

    @GetMapping("/notifications/push/public-key")
    public Map<String, Object> getPushPublicKey() {
        return m("publicKey", pushService.getPublicKey(), "configured", pushService.isConfigured());
    }

    @PostMapping("/notifications/push/subscribe")
    public Map<String, Object> subscribePush(
            @AuthenticationPrincipal AppUser user,
            @RequestBody Map<String, Object> req) {
        AppUser me = me(user);
        String endpoint = Objects.toString(req.get("endpoint"), "");
        String p256dh = Objects.toString(req.get("p256dh"), "");
        String auth = Objects.toString(req.get("auth"), "");
        pushService.subscribe(me, endpoint, p256dh, auth);
        return m("success", true);
    }

    @PostMapping("/notifications/push/unsubscribe")
    public Map<String, Object> unsubscribePush(
            @AuthenticationPrincipal AppUser user,
            @RequestBody Map<String, Object> req) {
        AppUser me = me(user);
        String endpoint = Objects.toString(req.get("endpoint"), "");
        pushService.unsubscribe(me, endpoint);
        return m("success", true);
    }

    // ---------------- Output Serializers ----------------

    private Map<String, Object> outNotification(Notification n) {
        return m(
                "id", id(n.id),
                "userId", id(n.user.id),
                "title", n.title,
                "message", n.message,
                "category", n.category,
                "priority", n.priority,
                "read", n.read,
                "readAt", iso(n.readAt),
                "referenceType", n.referenceType,
                "referenceId", n.referenceId,
                "createdAt", iso(n.createdAt)
        );
    }

    private Map<String, Object> outPreferences(NotificationPreference p) {
        return m(
                "userId", id(p.userId),
                "inAppEnabled", p.inAppEnabled,
                "emailEnabled", p.emailEnabled,
                "pushEnabled", p.pushEnabled,
                "taskReminders", p.taskReminders,
                "deadlineReminders", p.deadlineReminders,
                "overdueReminders", p.overdueReminders,
                "timetableReminders", p.timetableReminders,
                "roadmapReminders", p.roadmapReminders,
                "learningReminders", p.learningReminders,
                "dailyDigestEnabled", p.dailyDigestEnabled,
                "dailyDigestTime", p.dailyDigestTime,
                "customRemindersEnabled", p.customRemindersEnabled,
                "reminderLeadTimeMinutes", p.reminderLeadTimeMinutes,
                "timezone", p.timezone,
                "updatedAt", iso(p.updatedAt)
        );
    }

    private Map<String, Object> outReminder(CustomReminder r) {
        return m(
                "id", id(r.id),
                "userId", id(r.user.id),
                "title", r.title,
                "description", r.description,
                "remindAt", iso(r.remindAt),
                "repeatOption", r.repeatOption,
                "active", r.active,
                "deliveryPreference", r.deliveryPreference,
                "createdAt", iso(r.createdAt),
                "updatedAt", iso(r.updatedAt)
        );
    }
}
