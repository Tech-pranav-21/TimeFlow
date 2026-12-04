package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.notification.NotificationService;
import com.timeflow.notification.PushNotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NotificationControllerTest {

    private NotificationService notificationService;
    private PushNotificationService pushService;
    private NotificationController controller;

    private AppUser user1;
    private AppUser user2;

    @BeforeEach
    void setUp() {
        notificationService = mock(NotificationService.class);
        pushService = mock(PushNotificationService.class);
        controller = new NotificationController(notificationService, pushService);

        user1 = new AppUser("user1@example.com", "user1", "hash1");
        user1.id = UUID.randomUUID();

        user2 = new AppUser("user2@example.com", "user2", "hash2");
        user2.id = UUID.randomUUID();
    }

    @Test
    void unauthenticatedAccess_throwsAccessDenied() {
        assertThrows(AccessDeniedException.class, () -> controller.listNotifications(null, false, null, 0, 20));
        assertThrows(AccessDeniedException.class, () -> controller.getUnreadCount(null));
        assertThrows(AccessDeniedException.class, () -> controller.markAsRead(null, UUID.randomUUID()));
        assertThrows(AccessDeniedException.class, () -> controller.clearAllNotifications(null));
        assertThrows(AccessDeniedException.class, () -> controller.getPreferences(null));
    }

    @Test
    void clearAllNotifications_deletesOnlyAuthenticatedUsersNotifications() {
        when(notificationService.clearAllNotifications(user1.id)).thenReturn(4);

        Map<String, Object> res = controller.clearAllNotifications(user1);

        assertTrue((Boolean) res.get("success"));
        assertEquals(4, res.get("deletedCount"));
        assertEquals(0L, res.get("unreadCount"));
        verify(notificationService).clearAllNotifications(user1.id);
        verify(notificationService, never()).clearAllNotifications(user2.id);
    }

    @Test
    void listNotifications_returnsPaginatedMetadata() {
        Notification n = new Notification(user1, "Title", "Message", "TASK", "NORMAL", "task", "123", "k1");
        n.id = UUID.randomUUID();
        Page<Notification> page = new PageImpl<>(List.of(n), PageRequest.of(0, 10), 1);

        when(notificationService.getNotifications(eq(user1.id), eq(false), isNull(), any())).thenReturn(page);
        when(notificationService.getUnreadCount(user1.id)).thenReturn(1L);

        Map<String, Object> res = controller.listNotifications(user1, false, null, 0, 10);

        assertNotNull(res);
        assertEquals(1L, res.get("totalElements"));
        assertEquals(1, res.get("totalPages"));
        assertEquals(1L, res.get("unreadCount"));
        List<?> items = (List<?>) res.get("items");
        assertEquals(1, items.size());
    }

    @Test
    void markAsRead_returnsUpdatedCount() {
        UUID notifId = UUID.randomUUID();
        when(notificationService.markAsRead(user1.id, notifId)).thenReturn(true);
        when(notificationService.getUnreadCount(user1.id)).thenReturn(0L);

        Map<String, Object> res = controller.markAsRead(user1, notifId);

        assertTrue((Boolean) res.get("success"));
        assertEquals(0L, res.get("unreadCount"));
        verify(notificationService).markAsRead(user1.id, notifId);
    }

    @Test
    void preferences_getAndUpdate() {
        NotificationPreference p = new NotificationPreference(user1);
        when(notificationService.getOrCreatePreferences(user1)).thenReturn(p);
        when(notificationService.updatePreferences(eq(user1), anyMap())).thenReturn(p);

        Map<String, Object> getRes = controller.getPreferences(user1);
        assertEquals(user1.id.toString(), getRes.get("userId"));
        assertTrue((Boolean) getRes.get("inAppEnabled"));

        Map<String, Object> updateReq = Map.of("emailEnabled", false);
        Map<String, Object> putRes = controller.updatePreferences(user1, updateReq);
        assertNotNull(putRes);
        verify(notificationService).updatePreferences(eq(user1), eq(updateReq));
    }

    @Test
    void reminders_crudOwnership() {
        CustomReminder r = new CustomReminder(user1, "Review PR", "Check Phase 6 PR", Instant.now().plusSeconds(600), "NONE", "IN_APP");
        r.id = UUID.randomUUID();

        when(notificationService.listCustomReminders(user1.id)).thenReturn(List.of(r));
        when(notificationService.createCustomReminder(eq(user1), anyMap())).thenReturn(r);
        when(notificationService.deleteCustomReminder(user1.id, r.id)).thenReturn(true);

        List<Map<String, Object>> list = controller.listReminders(user1);
        assertEquals(1, list.size());
        assertEquals("Review PR", list.get(0).get("title"));

        ResponseEntity<Map<String, Object>> created = controller.createReminder(user1, Map.of("title", "Review PR"));
        assertEquals(201, created.getStatusCode().value());

        Map<String, Object> deleted = controller.deleteReminder(user1, r.id);
        assertTrue((Boolean) deleted.get("success"));
    }
}
