package com.timeflow.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.PushSubscription;
import com.timeflow.repository.PushSubscriptionRepository;
import com.timeflow.repository.NotificationDeliveryRepository;
import com.timeflow.entity.NotificationDelivery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PushNotificationServiceTest {

    private static final String PUBLIC_KEY = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[65]);
    private static final String PRIVATE_KEY = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);

    private PushSubscriptionRepository subscriptions;
    private NotificationDeliveryRepository deliveries;
    private ObjectMapper mapper;
    private PushNotificationService service;
    private AppUser user;

    @BeforeEach
    void setUp() {
        subscriptions = mock(PushSubscriptionRepository.class);
        deliveries = mock(NotificationDeliveryRepository.class);
        mapper = new ObjectMapper();
        service = new PushNotificationService(subscriptions, deliveries, mapper, PUBLIC_KEY, PRIVATE_KEY, "mailto:test@timeflow.app", (sub, payload) -> 201);

        user = new AppUser("push@example.com", "pushuser", "pass");
        user.id = UUID.randomUUID();
    }

    @Test
    void isConfigured_trueWhenKeysPresent() {
        assertTrue(service.isConfigured());
        assertEquals(PUBLIC_KEY, service.getPublicKey());
    }

    @Test
    void subscribe_createsNewSubscription() {
        when(subscriptions.findByEndpoint("https://push.example.com/sub/1")).thenReturn(Optional.empty());
        when(subscriptions.save(any(PushSubscription.class))).thenAnswer(inv -> inv.getArgument(0));

        PushSubscription sub = service.subscribe(user, "https://push.example.com/sub/1", "p256dh_key", "auth_secret");

        assertNotNull(sub);
        assertEquals("https://push.example.com/sub/1", sub.endpoint);
        assertEquals("p256dh_key", sub.p256dh);
        assertEquals("auth_secret", sub.auth);
        verify(subscriptions).save(any(PushSubscription.class));
    }

    @Test
    void subscribe_updatesExistingSubscription() {
        PushSubscription existing = new PushSubscription(user, "https://push.example.com/sub/1", "old_p256dh", "old_auth");
        when(subscriptions.findByEndpoint("https://push.example.com/sub/1")).thenReturn(Optional.of(existing));
        when(subscriptions.save(any(PushSubscription.class))).thenAnswer(inv -> inv.getArgument(0));

        PushSubscription sub = service.subscribe(user, "https://push.example.com/sub/1", "new_p256dh", "new_auth");

        assertEquals("new_p256dh", sub.p256dh);
        assertEquals("new_auth", sub.auth);
        verify(subscriptions).save(existing);
    }

    @Test
    void subscribe_rejectsAnotherUsersEndpoint() {
        AppUser other = new AppUser("other@example.com", "other", "pass");
        other.id = UUID.randomUUID();
        PushSubscription existing = new PushSubscription(other, "https://push.example.com/sub/1", "old", "old");
        when(subscriptions.findByEndpoint(existing.endpoint)).thenReturn(Optional.of(existing));

        assertThrows(IllegalArgumentException.class, () -> service.subscribe(user, existing.endpoint, "new", "new"));
        verify(subscriptions, never()).save(existing);
    }

    @Test
    void unsubscribe_deletesSubscription() {
        service.unsubscribe(user, "https://push.example.com/sub/1");
        verify(subscriptions).deleteByEndpointAndUserId("https://push.example.com/sub/1", user.id);
    }

    @Test
    void sendPush_tracksSuccessfulDelivery() {
        PushSubscription sub = new PushSubscription(user, "https://push.example.com/sub/1", "key", "auth");
        sub.id = UUID.randomUUID();
        when(subscriptions.findByUserId(user.id)).thenReturn(java.util.List.of(sub));
        when(deliveries.findByUserIdAndChannelAndDedupKey(eq(user.id), eq("PUSH"), anyString())).thenReturn(Optional.empty());
        when(deliveries.save(any(NotificationDelivery.class))).thenAnswer(inv -> inv.getArgument(0));

        service.sendPushToUser(user.id, "Title", "Body", "/dashboard", "task-1");

        verify(deliveries, atLeast(2)).save(argThat(d -> NotificationDelivery.STATUS_DELIVERED.equals(d.status)));
    }

    @Test
    void sendPush_removesExpiredSubscription() {
        service = new PushNotificationService(subscriptions, deliveries, mapper, PUBLIC_KEY, PRIVATE_KEY, "mailto:test@timeflow.app", (sub, payload) -> 410);
        PushSubscription sub = new PushSubscription(user, "https://push.example.com/sub/1", "key", "auth");
        sub.id = UUID.randomUUID();
        when(subscriptions.findByUserId(user.id)).thenReturn(java.util.List.of(sub));
        when(deliveries.findByUserIdAndChannelAndDedupKey(eq(user.id), eq("PUSH"), anyString())).thenReturn(Optional.empty());
        when(deliveries.save(any(NotificationDelivery.class))).thenAnswer(inv -> inv.getArgument(0));

        service.sendPushToUser(user.id, "Title", "Body", "/dashboard", "task-1");

        verify(subscriptions).deleteByEndpointAndUserId(sub.endpoint, user.id);
        verify(deliveries, atLeast(2)).save(argThat(d -> NotificationDelivery.STATUS_FAILED.equals(d.status)));
    }

    @Test
    void sendPush_retriesTemporaryFailure() {
        service = new PushNotificationService(subscriptions, deliveries, mapper, PUBLIC_KEY, PRIVATE_KEY, "mailto:test@timeflow.app", (sub, payload) -> 503);
        PushSubscription sub = new PushSubscription(user, "https://push.example.com/sub/1", "key", "auth");
        sub.id = UUID.randomUUID();
        when(subscriptions.findByUserId(user.id)).thenReturn(java.util.List.of(sub));
        when(deliveries.findByUserIdAndChannelAndDedupKey(eq(user.id), eq("PUSH"), anyString())).thenReturn(Optional.empty());
        when(deliveries.save(any(NotificationDelivery.class))).thenAnswer(inv -> inv.getArgument(0));

        service.sendPushToUser(user.id, "Title", "Body", "/dashboard", "task-1");

        verify(deliveries, atLeast(2)).save(argThat(d -> NotificationDelivery.STATUS_RETRY_PENDING.equals(d.status)
                && d.retryCount == 1 && d.nextRetryAt != null));
    }
}
