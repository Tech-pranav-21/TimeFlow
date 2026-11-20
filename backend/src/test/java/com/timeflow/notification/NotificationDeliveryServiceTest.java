package com.timeflow.notification;

import com.timeflow.email.EmailService;
import com.timeflow.email.EmailService.EmailSendResult;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.NotificationDelivery;
import com.timeflow.repository.NotificationDeliveryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NotificationDeliveryServiceTest {

    private NotificationDeliveryRepository deliveryRepo;
    private EmailService emailService;
    private NotificationDeliveryService deliveryService;

    private AppUser user;
    private UUID deliveryId;

    @BeforeEach
    void setUp() {
        deliveryRepo = mock(NotificationDeliveryRepository.class);
        emailService = mock(EmailService.class);
        deliveryService = new NotificationDeliveryService(deliveryRepo, emailService, "https://timeflow.app");

        user = new AppUser("test@example.com", "testuser", "hashedpwd");
        user.id = UUID.randomUUID();
        deliveryId = UUID.randomUUID();
    }

    @Test
    void claimDelivery_newDelivery_createsRecordWithStatusSending() {
        String dedupKey = "TASK_DUE:123";
        when(deliveryRepo.findByUserIdAndChannelAndDedupKey(user.id, "EMAIL", dedupKey))
                .thenReturn(Optional.empty());

        when(deliveryRepo.save(any(NotificationDelivery.class))).thenAnswer(inv -> {
            NotificationDelivery d = inv.getArgument(0);
            d.id = deliveryId;
            return d;
        });

        Optional<NotificationDelivery> claimed = deliveryService.claimDelivery(
                user, "EMAIL", dedupKey, "test@example.com", "Subject", "<p>Html</p>", "Text"
        );

        assertTrue(claimed.isPresent());
        NotificationDelivery d = claimed.get();
        assertEquals(NotificationDelivery.STATUS_SENDING, d.status);
        assertEquals(0, d.retryCount);
        assertNotNull(d.claimedAt);
        verify(deliveryRepo).save(any(NotificationDelivery.class));
    }

    @Test
    void claimDelivery_alreadyDelivered_returnsEmptyToPreventDuplicates() {
        String dedupKey = "TASK_DUE:123";
        NotificationDelivery existing = new NotificationDelivery(user, "EMAIL", dedupKey, NotificationDelivery.STATUS_DELIVERED);
        when(deliveryRepo.findByUserIdAndChannelAndDedupKey(user.id, "EMAIL", dedupKey))
                .thenReturn(Optional.of(existing));

        Optional<NotificationDelivery> claimed = deliveryService.claimDelivery(
                user, "EMAIL", dedupKey, "test@example.com", "Subject", "<p>Html</p>", "Text"
        );

        assertTrue(claimed.isEmpty());
        verify(deliveryRepo, never()).save(any());
    }

    @Test
    void claimDelivery_permanentlyFailed_returnsEmpty() {
        String dedupKey = "TASK_DUE:123";
        NotificationDelivery existing = new NotificationDelivery(user, "EMAIL", dedupKey, NotificationDelivery.STATUS_FAILED);
        when(deliveryRepo.findByUserIdAndChannelAndDedupKey(user.id, "EMAIL", dedupKey))
                .thenReturn(Optional.of(existing));

        Optional<NotificationDelivery> claimed = deliveryService.claimDelivery(
                user, "EMAIL", dedupKey, "test@example.com", "Subject", "<p>Html</p>", "Text"
        );

        assertTrue(claimed.isEmpty());
        verify(deliveryRepo, never()).save(any());
    }

    @Test
    void recordOutcome_successfulResendResponse_transitionsToDelivered() {
        NotificationDelivery delivery = new NotificationDelivery(user, "EMAIL", "dedup-1", NotificationDelivery.STATUS_SENDING);
        delivery.id = deliveryId;
        when(deliveryRepo.findById(deliveryId)).thenReturn(Optional.of(delivery));

        EmailSendResult result = EmailSendResult.success("resend-msg-abc-123");
        deliveryService.recordOutcome(deliveryId, result);

        assertEquals(NotificationDelivery.STATUS_DELIVERED, delivery.status);
        assertEquals("resend-msg-abc-123", delivery.providerMessageId);
        assertNull(delivery.errorMessage);
        assertNull(delivery.nextRetryAt);
        verify(deliveryRepo).save(delivery);
    }

    @Test
    void recordOutcome_providerRejection_transitionsToRetryPendingWithBackoff() {
        NotificationDelivery delivery = new NotificationDelivery(user, "EMAIL", "dedup-1", NotificationDelivery.STATUS_SENDING);
        delivery.id = deliveryId;
        delivery.retryCount = 0;
        when(deliveryRepo.findById(deliveryId)).thenReturn(Optional.of(delivery));

        EmailSendResult failureResult = EmailSendResult.failure("Resend 422: Unprocessable Entity", 422);
        deliveryService.recordOutcome(deliveryId, failureResult);

        assertEquals(NotificationDelivery.STATUS_RETRY_PENDING, delivery.status);
        assertEquals(1, delivery.retryCount);
        assertTrue(delivery.errorMessage.contains("Resend 422"));
        assertNotNull(delivery.nextRetryAt);
        // Exponential backoff: 2^1 = 2 minutes from now
        assertTrue(delivery.nextRetryAt.isAfter(Instant.now().plus(Duration.ofSeconds(60))));
        verify(deliveryRepo).save(delivery);
    }

    @Test
    void recordOutcome_maxRetriesExceeded_transitionsToFailed() {
        NotificationDelivery delivery = new NotificationDelivery(user, "EMAIL", "dedup-1", NotificationDelivery.STATUS_SENDING);
        delivery.id = deliveryId;
        delivery.retryCount = 2; // Next failure will make it 3 (MAX_RETRIES)
        when(deliveryRepo.findById(deliveryId)).thenReturn(Optional.of(delivery));

        EmailSendResult failureResult = EmailSendResult.failure("Resend 500: Internal Server Error", 500);
        deliveryService.recordOutcome(deliveryId, failureResult);

        assertEquals(NotificationDelivery.STATUS_FAILED, delivery.status);
        assertEquals(3, delivery.retryCount);
        assertNull(delivery.nextRetryAt);
        assertTrue(delivery.errorMessage.contains("Resend 500"));
        verify(deliveryRepo).save(delivery);
    }

    @Test
    void recoverStuckDeliveries_detectsBackendCrashMidFlight() {
        Instant now = Instant.now();
        Instant crashedTime = now.minus(Duration.ofMinutes(10)); // > 5 minutes ago

        NotificationDelivery stuck = new NotificationDelivery(user, "EMAIL", "crashed-mid-flight", NotificationDelivery.STATUS_SENDING);
        stuck.id = UUID.randomUUID();
        stuck.claimedAt = crashedTime;

        when(deliveryRepo.findByChannelAndStatusAndClaimedAtLessThanEqual(
                eq("EMAIL"), eq(NotificationDelivery.STATUS_SENDING), any(Instant.class)
        )).thenReturn(List.of(stuck));

        int recovered = deliveryService.recoverStuckDeliveries(now);

        assertEquals(1, recovered);
        assertEquals(NotificationDelivery.STATUS_RETRY_PENDING, stuck.status);
        assertEquals(now, stuck.nextRetryAt);
        verify(deliveryRepo).save(stuck);
    }

    @Test
    void retryPendingAndFailedDeliveries_dispatchesRetryWithIdempotencyKey() {
        Instant now = Instant.now();
        String dedupKey = "RETRY_DEDUP:456";

        NotificationDelivery ready = new NotificationDelivery(
                user, "EMAIL", dedupKey, "to@example.com", "Subject", "<p>Body</p>", "Body", NotificationDelivery.STATUS_RETRY_PENDING
        );
        ready.id = deliveryId;
        ready.retryCount = 1;
        ready.nextRetryAt = now.minusSeconds(10); // Ready for retry

        when(deliveryRepo.findByChannelAndStatusAndClaimedAtLessThanEqual(any(), any(), any()))
                .thenReturn(List.of());
        when(deliveryRepo.findByChannelAndStatusAndNextRetryAtLessThanEqual("EMAIL", NotificationDelivery.STATUS_RETRY_PENDING, now))
                .thenReturn(List.of(ready));
        when(deliveryRepo.findById(deliveryId)).thenReturn(Optional.of(ready));
        when(deliveryRepo.save(any(NotificationDelivery.class))).thenAnswer(inv -> inv.getArgument(0));

        // Provider succeeds on retry
        when(emailService.sendEmailSync("to@example.com", "Subject", "<p>Body</p>", "Body", dedupKey))
                .thenReturn(EmailSendResult.success("resend-retry-id-789"));

        int retriedCount = deliveryService.retryPendingAndFailedDeliveries(now);

        assertEquals(1, retriedCount);
        // Delivery is marked DELIVERED and message ID is stored
        assertEquals(NotificationDelivery.STATUS_DELIVERED, ready.status);
        assertEquals("resend-retry-id-789", ready.providerMessageId);

        // Verify idempotencyKey was passed as the dedupKey
        verify(emailService).sendEmailSync("to@example.com", "Subject", "<p>Body</p>", "Body", dedupKey);
    }

    @Test
    void queueAndSendEmail_networkTimeout_recordsFailureSafely() {
        String dedupKey = "TIMEOUT_KEY:789";

        when(deliveryRepo.findByUserIdAndChannelAndDedupKey(user.id, "EMAIL", dedupKey))
                .thenReturn(Optional.empty());
        NotificationDelivery delivery = new NotificationDelivery(
                user, "EMAIL", dedupKey, "test@example.com", "Subject", "html", "text", NotificationDelivery.STATUS_SENDING
        );
        delivery.id = deliveryId;
        when(deliveryRepo.save(any(NotificationDelivery.class))).thenReturn(delivery);
        when(deliveryRepo.findById(deliveryId)).thenReturn(Optional.of(delivery));

        // Simulate network timeout or HTTP client exception
        when(emailService.sendEmailSync(any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("Connect timed out to api.resend.com:443"));

        boolean result = deliveryService.queueAndSendEmail(
                user, dedupKey, "test@example.com", "Subject", "html", "text"
        );

        assertFalse(result);
        assertEquals(NotificationDelivery.STATUS_RETRY_PENDING, delivery.status);
        assertEquals(1, delivery.retryCount);
        assertTrue(delivery.errorMessage.contains("Connect timed out"));
    }

    @Test
    void recordOutcome_http403Forbidden_transitionsToFailedImmediatelyWithoutRetries() {
        NotificationDelivery delivery = new NotificationDelivery(user, "EMAIL", "dedup-403", NotificationDelivery.STATUS_SENDING);
        delivery.id = deliveryId;
        delivery.retryCount = 0;
        when(deliveryRepo.findById(deliveryId)).thenReturn(Optional.of(delivery));

        EmailSendResult failureResult = EmailSendResult.failure(
                "Resend rejected email with status 403: You can only send testing emails to your own email address", 403
        );
        deliveryService.recordOutcome(deliveryId, failureResult);

        // Immediately marked FAILED without any retry
        assertEquals(NotificationDelivery.STATUS_FAILED, delivery.status);
        assertEquals(0, delivery.retryCount);
        assertNull(delivery.nextRetryAt);
        assertTrue(delivery.errorMessage.contains("403"));
        verify(deliveryRepo).save(delivery);
    }

    @Test
    void queueAndSendEmail_demoUser_skippedWithoutDeliveryClaim() {
        AppUser demoUser = new AppUser("demo-123@timeflow.demo", "demo-123", "hash");
        demoUser.id = UUID.randomUUID();
        demoUser.isDemo = true;

        boolean result = deliveryService.queueAndSendEmail(
                demoUser, "DEDUP:demo", "demo-123@timeflow.demo", "Subject", "<p>Html</p>", "Text"
        );

        assertFalse(result);
        // Never saved to delivery repository
        verify(deliveryRepo, never()).save(any());
        // Never sent to email provider
        verify(emailService, never()).sendEmailSync(any(), any(), any(), any(), any());
    }
}
