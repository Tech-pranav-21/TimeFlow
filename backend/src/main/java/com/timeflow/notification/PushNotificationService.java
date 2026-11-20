package com.timeflow.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.PushSubscription;
import com.timeflow.repository.PushSubscriptionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import nl.martijndwars.webpush.Subscription;
import org.apache.http.HttpResponse;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import com.timeflow.entity.NotificationDelivery;
import com.timeflow.repository.NotificationDeliveryRepository;
import java.security.Security;

@Service
public class PushNotificationService {
    private static final Logger log = LoggerFactory.getLogger(PushNotificationService.class);

    private final PushSubscriptionRepository subscriptions;
    private final NotificationDeliveryRepository deliveries;
    private final ObjectMapper mapper;
    private final PushTransport transport;
    private final String vapidPublicKey;
    private final String vapidPrivateKey;
    private final String vapidSubject;

    @Autowired
    public PushNotificationService(
            PushSubscriptionRepository subscriptions,
            NotificationDeliveryRepository deliveries,
            ObjectMapper mapper,
            @Value("${app.push.vapid.public-key:${VAPID_PUBLIC_KEY:}}") String vapidPublicKey,
            @Value("${app.push.vapid.private-key:${VAPID_PRIVATE_KEY:}}") String vapidPrivateKey,
            @Value("${app.push.vapid.subject:${VAPID_SUBJECT:mailto:support@timeflow.app}}") String vapidSubject) {
        this.subscriptions = subscriptions;
        this.deliveries = deliveries;
        this.mapper = mapper;
        this.vapidPublicKey = vapidPublicKey != null ? vapidPublicKey.trim() : "";
        this.vapidPrivateKey = vapidPrivateKey != null ? vapidPrivateKey.trim() : "";
        this.vapidSubject = vapidSubject != null ? vapidSubject.trim() : "mailto:support@timeflow.app";
        this.transport = this::sendWithWebPush;
    }

    PushNotificationService(PushSubscriptionRepository subscriptions, NotificationDeliveryRepository deliveries,
                            ObjectMapper mapper, String publicKey, String privateKey, String subject,
                            PushTransport transport) {
        this.subscriptions = subscriptions;
        this.deliveries = deliveries;
        this.mapper = mapper;
        this.vapidPublicKey = publicKey == null ? "" : publicKey.trim();
        this.vapidPrivateKey = privateKey == null ? "" : privateKey.trim();
        this.vapidSubject = subject == null ? "" : subject.trim();
        this.transport = transport;
    }

    public boolean isConfigured() {
        return hasDecodedLength(vapidPublicKey, 65)
                && hasDecodedLength(vapidPrivateKey, 32)
                && (vapidSubject.startsWith("mailto:") || vapidSubject.startsWith("https://"));
    }

    public String getPublicKey() {
        return vapidPublicKey;
    }

    @Transactional
    public PushSubscription subscribe(AppUser user, String endpoint, String p256dh, String auth) {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("Endpoint is required");
        }
        Optional<PushSubscription> existing = subscriptions.findByEndpoint(endpoint);
        if (existing.isPresent()) {
            PushSubscription sub = existing.get();
            if (!sub.user.id.equals(user.id)) {
                throw new IllegalArgumentException("Push subscription belongs to another account");
            }
            sub.p256dh = p256dh;
            sub.auth = auth;
            return subscriptions.save(sub);
        }
        PushSubscription sub = new PushSubscription(user, endpoint, p256dh, auth);
        return subscriptions.save(sub);
    }

    @Transactional
    public void unsubscribe(AppUser user, String endpoint) {
        if (endpoint != null && !endpoint.isBlank()) {
            subscriptions.deleteByEndpointAndUserId(endpoint, user.id);
        }
    }

    public void sendPushToUser(UUID userId, String title, String body, String url) {
        sendPushToUser(userId, title, body, url, "PUSH:" + UUID.randomUUID());
    }

    public void sendPushToUser(UUID userId, String title, String body, String url, String dedupKey) {
        if (!isConfigured()) {
            log.warn("Push delivery skipped because VAPID is not fully configured.");
            return;
        }
        List<PushSubscription> subs = subscriptions.findByUserId(userId);
        if (subs.isEmpty()) return;

        Map<String, Object> payload = Map.of(
                "title", title,
                "body", body != null ? body : "",
                "url", url != null ? url : "/dashboard",
                "timestamp", System.currentTimeMillis()
        );

        for (PushSubscription sub : subs) {
            try {
                String payloadJson = mapper.writeValueAsString(payload);
                deliver(sub, title, body, url, dedupKey + ":" + sub.id, payloadJson);
            } catch (Exception e) {
                log.warn("Could not dispatch push notification: {}", e.getMessage());
            }
        }
    }

    public int retryPendingPushDeliveries(Instant now) {
        int processed = 0;
        for (NotificationDelivery delivery : deliveries.findByChannelAndStatusAndNextRetryAtLessThanEqual(
                "PUSH", NotificationDelivery.STATUS_RETRY_PENDING, now)) {
            subscriptions.findByEndpointAndUserId(delivery.recipientEmail, delivery.user.id).ifPresent(subscription -> {
                deliver(subscription, delivery.subject, delivery.bodyText, delivery.bodyHtml, delivery.dedupKey, delivery.bodyText);
            });
            processed++;
        }
        return processed;
    }

    private void deliver(PushSubscription subscription, String title, String body, String url, String dedupKey, String payload) {
        NotificationDelivery delivery = deliveries.findByUserIdAndChannelAndDedupKey(subscription.user.id, "PUSH", dedupKey)
                .orElseGet(() -> new NotificationDelivery(subscription.user, "PUSH", dedupKey, subscription.endpoint,
                        title, url, payload, NotificationDelivery.STATUS_PENDING));
        if (NotificationDelivery.STATUS_DELIVERED.equals(delivery.status) || NotificationDelivery.STATUS_FAILED.equals(delivery.status)) return;
        Instant now = Instant.now();
        if (NotificationDelivery.STATUS_RETRY_PENDING.equals(delivery.status)
                && delivery.nextRetryAt != null && delivery.nextRetryAt.isAfter(now)) return;
        if (NotificationDelivery.STATUS_SENDING.equals(delivery.status)
                && delivery.claimedAt != null && delivery.claimedAt.isAfter(now.minus(Duration.ofMinutes(5)))) return;
        delivery.status = NotificationDelivery.STATUS_SENDING;
        delivery.claimedAt = now;
        delivery.updatedAt = delivery.claimedAt;
        delivery = deliveries.save(delivery);
        try {
            int status = transport.send(subscription, payload);
            if (status >= 200 && status < 300) {
                delivery.status = NotificationDelivery.STATUS_DELIVERED;
                delivery.errorMessage = null;
                delivery.nextRetryAt = null;
            } else if (status == 404 || status == 410) {
                subscriptions.deleteByEndpointAndUserId(subscription.endpoint, subscription.user.id);
                delivery.status = NotificationDelivery.STATUS_FAILED;
                delivery.errorMessage = "Push subscription expired (HTTP " + status + ")";
            } else if (status == 429 || status >= 500) {
                retry(delivery, "Push service returned HTTP " + status);
            } else {
                delivery.status = NotificationDelivery.STATUS_FAILED;
                delivery.errorMessage = "Push service rejected request (HTTP " + status + ")";
            }
        } catch (Exception e) {
            retry(delivery, "Push dispatch failed: " + e.getMessage());
        }
        delivery.updatedAt = Instant.now();
        deliveries.save(delivery);
    }

    private void retry(NotificationDelivery delivery, String error) {
        delivery.retryCount++;
        delivery.errorMessage = error.substring(0, Math.min(error.length(), 950));
        if (delivery.retryCount >= 3) {
            delivery.status = NotificationDelivery.STATUS_FAILED;
            delivery.nextRetryAt = null;
        } else {
            delivery.status = NotificationDelivery.STATUS_RETRY_PENDING;
            delivery.nextRetryAt = Instant.now().plus(Duration.ofMinutes(1L << delivery.retryCount));
        }
    }

    private int sendWithWebPush(PushSubscription subscription, String payload) throws Exception {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
        Subscription target = new Subscription();
        target.endpoint = subscription.endpoint;
        target.keys = new Subscription.Keys();
        target.keys.p256dh = subscription.p256dh;
        target.keys.auth = subscription.auth;
        HttpResponse response = new PushService(vapidPublicKey, vapidPrivateKey, vapidSubject)
                .send(new Notification(target, payload));
        return response.getStatusLine().getStatusCode();
    }

    private static boolean hasDecodedLength(String value, int expectedLength) {
        try {
            return Base64.getUrlDecoder().decode(value).length == expectedLength;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @FunctionalInterface
    interface PushTransport {
        int send(PushSubscription subscription, String payload) throws Exception;
    }
}
