package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.*;

import com.timeflow.entity.AppUser;
import com.timeflow.entity.CustomReminder;
import com.timeflow.entity.Notification;
import com.timeflow.entity.NotificationDelivery;
import com.timeflow.entity.NotificationPreference;
import com.timeflow.notification.NotificationDeliveryService;
import com.timeflow.notification.NotificationSchedulerService;
import com.timeflow.notification.NotificationService;
import com.timeflow.repository.CustomReminderRepository;
import com.timeflow.repository.NotificationDeliveryRepository;
import com.timeflow.repository.NotificationPreferenceRepository;
import com.timeflow.repository.NotificationRepository;
import com.timeflow.repository.UserRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Phase 6 PostgreSQL Integration Verification:
 * Validates Flyway migrations V14-V16, JPA entity schema mappings, notification filtering
 * and pagination, delivery lifecycle persistence, and custom reminder persistence and missed-reminder recovery.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-integration-test-secret-0123456789-abcdefghijklmnop",
        "app.jwt.expiry-minutes=60"
})
class PostgresNotificationIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationDeliveryRepository deliveryRepository;

    @Autowired
    private CustomReminderRepository reminderRepository;

    @Autowired
    private NotificationPreferenceRepository preferenceRepository;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private NotificationDeliveryService deliveryService;

    @Autowired
    private NotificationSchedulerService schedulerService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate tx;
    private AppUser testUser;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::url);
        registry.add("spring.datasource.username", PostgresTestDatabase::username);
        registry.add("spring.datasource.password", PostgresTestDatabase::password);
    }

    @BeforeAll
    static void initDatabase() throws SQLException {
        PostgresTestDatabase.wipe();
        Flyway.configure()
                .dataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.exec("TRUNCATE TABLE users, scheduler_job_leases CASCADE");
        tx = new TransactionTemplate(transactionManager);
        tx.execute(status -> {
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            AppUser user = new AppUser("phase6_" + suffix + "@example.test", "user_" + suffix, "$2a$10$hashedpasswordfore2etestingonly");
            user.emailVerified = true;
            testUser = userRepository.save(user);
            return null;
        });
    }

    // ---------------------------------------------------------------- Schema & Tables

    @Test
    void expectedTablesAndConstraintsExistInPostgres() throws SQLException {
        List<String> tables = PostgresTestDatabase.column(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' "
                        + "AND table_name IN ('notifications', 'notification_preferences', 'custom_reminders', "
                        + "'notification_deliveries', 'push_subscriptions', 'scheduler_job_leases') ORDER BY table_name");
        assertEquals(List.of(
                "custom_reminders",
                "notification_deliveries",
                "notification_preferences",
                "notifications",
                "push_subscriptions",
                "scheduler_job_leases"
        ), tables);

        // Verify unique constraints
        assertEquals(1, PostgresTestDatabase.count(
                "SELECT count(*) FROM pg_constraint WHERE conname = 'uq_notifications_user_dedup'"));
        assertEquals(1, PostgresTestDatabase.count(
                "SELECT count(*) FROM pg_constraint WHERE conname = 'uq_delivery_channel_dedup'"));
        assertEquals(1, PostgresTestDatabase.count(
                "SELECT count(*) FROM pg_constraint WHERE conname = 'uq_push_endpoint'"));

        // Verify V15 email lifecycle columns on notification_deliveries
        List<String> deliveryColumns = PostgresTestDatabase.column(
                "SELECT column_name FROM information_schema.columns "
                        + "WHERE table_schema = 'public' AND table_name = 'notification_deliveries' "
                        + "AND column_name IN ('recipient_email', 'subject', 'body_text', 'body_html', 'provider_message_id', 'claimed_at') "
                        + "ORDER BY column_name");
        assertEquals(List.of("body_html", "body_text", "claimed_at", "provider_message_id", "recipient_email", "subject"), deliveryColumns);
    }

    // ---------------------------------------------------------------- Notification Filtering & Pagination

    @Test
    void notificationFilteringAndPaginationOperatesCorrectlyInPostgres() {
        tx.execute(status -> {
            // Seed 25 notifications with varying categories and read statuses
            for (int i = 1; i <= 25; i++) {
                String cat = (i % 3 == 0) ? "CUSTOM" : (i % 2 == 0 ? "TASK" : "SYSTEM");
                Notification n = new Notification(testUser, "Title " + i, "Message " + i, cat, "NORMAL", "task", String.valueOf(i), "dedup_" + i);
                if (i <= 10) {
                    n.read = true;
                    n.readAt = Instant.now().minus(Duration.ofMinutes(i));
                }
                notificationRepository.save(n);
            }
            return null;
        });

        // 1. Pagination: 25 items total, page size 10
        Page<Notification> page0 = notificationRepository.findByUserIdOrderByCreatedAtDesc(
                testUser.id, PageRequest.of(0, 10));
        assertEquals(25, page0.getTotalElements());
        assertEquals(3, page0.getTotalPages());
        assertEquals(10, page0.getContent().size());

        Page<Notification> page1 = notificationRepository.findByUserIdOrderByCreatedAtDesc(
                testUser.id, PageRequest.of(1, 10));
        assertEquals(10, page1.getContent().size());

        Page<Notification> page2 = notificationRepository.findByUserIdOrderByCreatedAtDesc(
                testUser.id, PageRequest.of(2, 10));
        assertEquals(5, page2.getContent().size());

        // 2. Unread filtering: 15 unread
        long unreadCount = notificationRepository.countByUserIdAndReadFalse(testUser.id);
        assertEquals(15, unreadCount);

        Page<Notification> unreadPage = notificationRepository.findByUserIdAndReadFalseOrderByCreatedAtDesc(
                testUser.id, PageRequest.of(0, 10));
        assertEquals(15, unreadPage.getTotalElements());
        assertEquals(10, unreadPage.getContent().size());
        assertTrue(unreadPage.getContent().stream().noneMatch(n -> n.read));

        // 3. Category filtering
        Page<Notification> taskPage = notificationRepository.findByUserIdAndCategoryOrderByCreatedAtDesc(
                testUser.id, "TASK", PageRequest.of(0, 50));
        assertTrue(taskPage.getTotalElements() > 0);
        assertTrue(taskPage.getContent().stream().allMatch(n -> "TASK".equals(n.category)));

        // 4. Mark all as read
        tx.execute(status -> {
            int marked = notificationRepository.markAllAsReadForUser(testUser.id, Instant.now());
            assertEquals(15, marked);
            return null;
        });
        assertEquals(0, notificationRepository.countByUserIdAndReadFalse(testUser.id));

        // 5. Dedup constraint enforcement
        assertThrows(DataIntegrityViolationException.class, () -> tx.execute(status -> {
            Notification dup = new Notification(testUser, "Dup Title", "Dup Msg", "TASK", "NORMAL", "task", "1", "dedup_1");
            notificationRepository.saveAndFlush(dup);
            return null;
        }));
    }

    // ---------------------------------------------------------------- Delivery Lifecycle Persistence

    @Test
    void deliveryLifecyclePersistenceTracksTransitionsAndPayloads() {
        String dedupKey = "EMAIL:task-123:" + Instant.now().toEpochMilli();

        // 1. Initial Claim (creates delivery in SENDING state with payload)
        Optional<NotificationDelivery> claimedOpt = deliveryService.claimDelivery(
                testUser, "EMAIL", dedupKey, "user@example.test", "Test Task Reminder",
                "<p>Due soon</p>", "Due soon");
        assertTrue(claimedOpt.isPresent());
        NotificationDelivery delivery = claimedOpt.get();
        assertNotNull(delivery.id);
        assertEquals(NotificationDelivery.STATUS_SENDING, delivery.status);
        assertNotNull(delivery.claimedAt);
        assertEquals("user@example.test", delivery.recipientEmail);
        assertEquals("Test Task Reminder", delivery.subject);
        assertEquals("<p>Due soon</p>", delivery.bodyHtml);

        // 2. Concurrent duplicate claim on same channel + dedupKey is blocked
        Optional<NotificationDelivery> duplicateClaim = deliveryService.claimDelivery(
                testUser, "EMAIL", dedupKey, "user@example.test", "Test Task Reminder",
                "<p>Due soon</p>", "Due soon");
        assertTrue(duplicateClaim.isEmpty(), "Concurrent claim with duplicate dedupKey must be rejected");

        // 3. Transient Failure transition -> RETRY_PENDING with backoff
        deliveryService.recordOutcome(delivery.id, new com.timeflow.email.EmailService.EmailSendResult(false, null, "Resend 503 Service Unavailable", 503));
        NotificationDelivery failedAttempt = deliveryRepository.findById(delivery.id).orElseThrow();
        assertEquals(NotificationDelivery.STATUS_RETRY_PENDING, failedAttempt.status);
        assertEquals(1, failedAttempt.retryCount);
        assertNotNull(failedAttempt.nextRetryAt);
        assertTrue(failedAttempt.errorMessage.contains("503"));

        // 4. Query retry-ready deliveries
        List<NotificationDelivery> retryReady = deliveryRepository.findByChannelAndStatusAndNextRetryAtLessThanEqual(
                "EMAIL", NotificationDelivery.STATUS_RETRY_PENDING, Instant.now().plus(Duration.ofMinutes(5)));
        assertEquals(1, retryReady.size());

        // 5. Final Success transition -> DELIVERED with provider message id
        deliveryService.recordOutcome(delivery.id, new com.timeflow.email.EmailService.EmailSendResult(true, "msg_test_provider_id_999", null, 200));
        NotificationDelivery delivered = deliveryRepository.findById(delivery.id).orElseThrow();
        assertEquals(NotificationDelivery.STATUS_DELIVERED, delivered.status);
        assertEquals("msg_test_provider_id_999", delivered.providerMessageId);

        // 6. Hard Failure transition after MAX_RETRIES
        String hardFailKey = "EMAIL:fail-test:" + Instant.now().toEpochMilli();
        NotificationDelivery hardFail = deliveryService.claimDelivery(
                testUser, "EMAIL", hardFailKey, "bad@example.test", "Hard Fail", "Text", "Text").orElseThrow();
        for (int i = 0; i < NotificationDeliveryService.MAX_RETRIES; i++) {
            deliveryService.recordOutcome(hardFail.id, new com.timeflow.email.EmailService.EmailSendResult(false, null, "Connection timed out attempt " + (i + 1), 500));
        }
        NotificationDelivery exhausted = deliveryRepository.findById(hardFail.id).orElseThrow();
        assertEquals(NotificationDelivery.STATUS_FAILED, exhausted.status);
        assertEquals(NotificationDeliveryService.MAX_RETRIES, exhausted.retryCount);

        // 7. Stuck SENDING reclaim
        String stuckKey = "EMAIL:stuck-test:" + Instant.now().toEpochMilli();
        NotificationDelivery stuck = deliveryService.claimDelivery(
                testUser, "EMAIL", stuckKey, "stuck@example.test", "Stuck", "Text", "Text").orElseThrow();
        // Artificially age claimed_at past STUCK_TIMEOUT (5 minutes)
        jdbcTemplate.update("UPDATE notification_deliveries SET claimed_at = now() - interval '10 minutes' WHERE id = ?",
                stuck.id);

        int reclaimed = deliveryService.recoverStuckDeliveries(Instant.now());
        assertTrue(reclaimed >= 1);
        NotificationDelivery afterReclaim = deliveryRepository.findById(stuck.id).orElseThrow();
        assertEquals(NotificationDelivery.STATUS_RETRY_PENDING, afterReclaim.status);
    }

    // ---------------------------------------------------------------- Custom Reminder & Recovery

    @Test
    void customReminderPersistenceAndMissedReminderRecovery() {
        Instant now = Instant.now();
        Instant pastDue1 = now.minus(Duration.ofMinutes(40)); // Missed earlier
        Instant pastDue2 = now.minus(Duration.ofMinutes(20)); // Missed later
        Instant futureDue = now.plus(Duration.ofHours(2));

        tx.execute(status -> {
            // One-off reminder in the past (missed)
            CustomReminder r1 = new CustomReminder(testUser, "Missed Meeting Prep", "Check slides", pastDue1, "NONE", "IN_APP");
            // Daily recurring reminder in the past (missed)
            CustomReminder r2 = new CustomReminder(testUser, "Daily Standup Prep", "Write updates", pastDue2, "DAILY", "IN_APP");
            // Future reminder (not due)
            CustomReminder r3 = new CustomReminder(testUser, "Future Planning", "Look ahead", futureDue, "WEEKLY", "IN_APP");

            reminderRepository.saveAll(List.of(r1, r2, r3));
            return null;
        });

        // 1. Query due/missed reminders
        List<CustomReminder> dueReminders = reminderRepository
                .findTop50ByActiveTrueAndRemindAtLessThanEqualOrderByRemindAtAsc(now);
        assertEquals(2, dueReminders.size());
        assertEquals("Missed Meeting Prep", dueReminders.get(0).title);
        assertEquals("Daily Standup Prep", dueReminders.get(1).title);

        // 2. Execute scheduler evaluation to recover missed reminders
        NotificationSchedulerService.EvaluationSummary summary = schedulerService.evaluateReminders(now);
        assertTrue(summary.customRemindersProcessed() >= 2, "Expected at least 2 processed but was: " + summary);

        // 3. Verify notification created in Postgres for missed reminders
        List<Notification> created = notificationRepository.findAll();
        assertTrue(created.stream().anyMatch(n -> "Missed Meeting Prep".equals(n.title)));
        assertTrue(created.stream().anyMatch(n -> "Daily Standup Prep".equals(n.title)));

        // 4. Verify r1 (NONE repeat) was deactivated
        CustomReminder refreshedR1 = reminderRepository.findAll().stream()
                .filter(r -> "Missed Meeting Prep".equals(r.title))
                .findFirst().orElseThrow();
        assertFalse(refreshedR1.active, "Non-repeating reminder must be deactivated after firing");

        // 5. Verify r2 (DAILY repeat) was advanced into the future
        CustomReminder refreshedR2 = reminderRepository.findAll().stream()
                .filter(r -> "Daily Standup Prep".equals(r.title))
                .findFirst().orElseThrow();
        assertTrue(refreshedR2.active, "Daily reminder must remain active");
        assertTrue(refreshedR2.remindAt.isAfter(now), "Daily reminder remindAt must be advanced past current time");
    }
}
