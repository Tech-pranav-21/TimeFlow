package com.timeflow.notification;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NotificationServiceTest {

    private NotificationRepository notifRepo;
    private NotificationPreferenceRepository prefRepo;
    private CustomReminderRepository reminderRepo;
    private NotificationDeliveryRepository deliveryRepo;
    private NotificationService service;

    private AppUser user;

    @BeforeEach
    void setUp() {
        notifRepo = mock(NotificationRepository.class);
        prefRepo = mock(NotificationPreferenceRepository.class);
        reminderRepo = mock(CustomReminderRepository.class);
        deliveryRepo = mock(NotificationDeliveryRepository.class);

        service = new NotificationService(notifRepo, prefRepo, reminderRepo, deliveryRepo);

        user = new AppUser("test@example.com", "testuser", "hashedpass");
        user.id = UUID.randomUUID();
    }

    @Test
    void getOrCreatePreferences_createsDefaultWhenNoneExists() {
        when(prefRepo.findByUserId(user.id)).thenReturn(Optional.empty());
        when(prefRepo.save(any(NotificationPreference.class))).thenAnswer(inv -> inv.getArgument(0));

        NotificationPreference pref = service.getOrCreatePreferences(user);

        assertNotNull(pref);
        assertTrue(pref.inAppEnabled);
        assertTrue(pref.emailEnabled);
        assertTrue(pref.taskReminders);
        assertEquals("Asia/Kolkata", pref.timezone);
        verify(prefRepo).save(any(NotificationPreference.class));
    }

    @Test
    void updatePreferences_updatesFieldsCorrectly() {
        NotificationPreference existing = new NotificationPreference(user);
        when(prefRepo.findByUserId(user.id)).thenReturn(Optional.of(existing));
        when(prefRepo.save(any(NotificationPreference.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> req = Map.of(
                "inAppEnabled", false,
                "emailEnabled", false,
                "reminderLeadTimeMinutes", 30,
                "timezone", "America/New_York"
        );

        NotificationPreference updated = service.updatePreferences(user, req);

        assertFalse(updated.inAppEnabled);
        assertFalse(updated.emailEnabled);
        assertEquals(30, updated.reminderLeadTimeMinutes);
        assertEquals("America/New_York", updated.timezone);
    }

    @Test
    void createNotification_respectsDisabledPreference() {
        NotificationPreference pref = new NotificationPreference(user);
        pref.inAppEnabled = false;
        when(prefRepo.findByUserId(user.id)).thenReturn(Optional.of(pref));

        Optional<Notification> result = service.createNotification(
                user, "Test Title", "Test Message", "TASK", "NORMAL", "task", "123", "dedup_1"
        );

        assertTrue(result.isEmpty());
        verify(notifRepo, never()).save(any());
    }

    @Test
    void createNotification_respectsCategoryPreference() {
        NotificationPreference pref = new NotificationPreference(user);
        pref.inAppEnabled = true;
        pref.taskReminders = false;
        when(prefRepo.findByUserId(user.id)).thenReturn(Optional.of(pref));

        Optional<Notification> result = service.createNotification(
                user, "Task Due", "Message", "TASK", "NORMAL", "task", "123", "dedup_1"
        );

        assertTrue(result.isEmpty());
        verify(notifRepo, never()).save(any());
    }

    @Test
    void createNotification_preventsDuplicatesWithDedupKey() {
        NotificationPreference pref = new NotificationPreference(user);
        when(prefRepo.findByUserId(user.id)).thenReturn(Optional.of(pref));
        when(notifRepo.existsByUserIdAndDedupKey(user.id, "dedup_123")).thenReturn(true);

        Optional<Notification> result = service.createNotification(
                user, "Title", "Message", "TASK", "NORMAL", null, null, "dedup_123"
        );

        assertTrue(result.isEmpty());
        verify(notifRepo, never()).save(any());
    }

    @Test
    void createNotification_savesWhenValid() {
        NotificationPreference pref = new NotificationPreference(user);
        when(prefRepo.findByUserId(user.id)).thenReturn(Optional.of(pref));
        when(notifRepo.existsByUserIdAndDedupKey(user.id, "dedup_new")).thenReturn(false);
        when(notifRepo.save(any(Notification.class))).thenAnswer(inv -> inv.getArgument(0));

        Optional<Notification> result = service.createNotification(
                user, "Title", "Message", "TASK", "HIGH", "task", "ref1", "dedup_new"
        );

        assertTrue(result.isPresent());
        assertEquals("Title", result.get().title);
        assertEquals("HIGH", result.get().priority);
        verify(notifRepo).save(any(Notification.class));
        verify(deliveryRepo).save(any(NotificationDelivery.class));
    }

    @Test
    void getNotifications_returnsPaginatedList() {
        Notification n = new Notification(user, "T", "M", "TASK", "NORMAL", null, null, null);
        Page<Notification> p = new PageImpl<>(List.of(n));
        when(notifRepo.findByUserIdOrderByCreatedAtDesc(eq(user.id), any())).thenReturn(p);

        Page<Notification> result = service.getNotifications(user.id, false, null, PageRequest.of(0, 10));

        assertEquals(1, result.getTotalElements());
        assertEquals("T", result.getContent().get(0).title);
    }

    @Test
    void markAsRead_marksAndUpdatesTimestamp() {
        Notification n = new Notification(user, "T", "M", "TASK", "NORMAL", null, null, null);
        n.id = UUID.randomUUID();
        n.read = false;

        when(notifRepo.findByIdAndUserId(n.id, user.id)).thenReturn(Optional.of(n));

        boolean res = service.markAsRead(user.id, n.id);

        assertTrue(res);
        assertTrue(n.read);
        assertNotNull(n.readAt);
        verify(notifRepo).save(n);
    }

    @Test
    void markAllAsRead_updatesAll() {
        when(notifRepo.markAllAsReadForUser(eq(user.id), any(Instant.class))).thenReturn(5);

        int count = service.markAllAsRead(user.id);

        assertEquals(5, count);
        verify(notifRepo).markAllAsReadForUser(eq(user.id), any(Instant.class));
    }

    @Test
    void deleteNotification_deletesOwnedNotification() {
        Notification n = new Notification(user, "T", "M", "TASK", "NORMAL", null, null, null);
        n.id = UUID.randomUUID();
        when(notifRepo.findByIdAndUserId(n.id, user.id)).thenReturn(Optional.of(n));

        boolean res = service.deleteNotification(user.id, n.id);

        assertTrue(res);
        verify(notifRepo).delete(n);
    }

    @Test
    void customReminders_crudLifecycle() {
        when(reminderRepo.save(any(CustomReminder.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> req = Map.of(
                "title", "Doctor appointment",
                "description", "Bring test reports",
                "remindAt", Instant.now().plusSeconds(3600).toString(),
                "repeatOption", "DAILY",
                "deliveryPreference", "BOTH"
        );

        CustomReminder created = service.createCustomReminder(user, req);

        assertNotNull(created);
        assertEquals("Doctor appointment", created.title);
        assertEquals("DAILY", created.repeatOption);
        assertEquals("BOTH", created.deliveryPreference);
        assertTrue(created.active);

        // Update
        created.id = UUID.randomUUID();
        when(reminderRepo.findByIdAndUserId(created.id, user.id)).thenReturn(Optional.of(created));

        CustomReminder updated = service.updateCustomReminder(user.id, created.id, Map.of("title", "Dentist appointment", "active", false));
        assertEquals("Dentist appointment", updated.title);
        assertFalse(updated.active);

        // Delete
        boolean deleted = service.deleteCustomReminder(user.id, created.id);
        assertTrue(deleted);
        verify(reminderRepo).delete(created);
    }

    @Test
    void customReminders_rejectInvalidInput() {
        assertThrows(IllegalArgumentException.class, () -> service.createCustomReminder(user, Map.of(
                "title", "", "remindAt", Instant.now().plusSeconds(60).toString())));
        assertThrows(IllegalArgumentException.class, () -> service.createCustomReminder(user, Map.of(
                "title", "Valid", "remindAt", "not-a-timestamp")));
        assertThrows(IllegalArgumentException.class, () -> service.createCustomReminder(user, Map.of(
                "title", "Valid", "remindAt", Instant.now().plusSeconds(60).toString(), "repeatOption", "YEARLY")));
    }

    @Test
    void updatePreferences_rejectsInvalidTimezoneAndLeadTime() {
        when(prefRepo.findByUserId(user.id)).thenReturn(Optional.of(new NotificationPreference(user)));
        assertThrows(IllegalArgumentException.class, () -> service.updatePreferences(user, Map.of("timezone", "Mars/Olympus")));
        assertThrows(IllegalArgumentException.class, () -> service.updatePreferences(user, Map.of("reminderLeadTimeMinutes", 0)));
    }
}
