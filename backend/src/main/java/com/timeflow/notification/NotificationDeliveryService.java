package com.timeflow.notification;

import com.timeflow.email.EmailService;
import com.timeflow.email.EmailService.EmailSendResult;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.NotificationDelivery;
import com.timeflow.repository.NotificationDeliveryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class NotificationDeliveryService {
    private static final Logger log = LoggerFactory.getLogger(NotificationDeliveryService.class);

    public static final int MAX_RETRIES = 3;
    public static final Duration STUCK_TIMEOUT = Duration.ofMinutes(5);

    private final NotificationDeliveryRepository deliveryRepo;
    private final EmailService emailService;
    private final String frontendUrl;

    @Autowired
    public NotificationDeliveryService(
            NotificationDeliveryRepository deliveryRepo,
            EmailService emailService,
            @Value("${app.frontend.url:${TIMEFLOW_APP_URL:${FRONTEND_URL:https://time-flow-jade.vercel.app}}}") String frontendUrl) {
        this.deliveryRepo = deliveryRepo;
        this.emailService = emailService;
        this.frontendUrl = frontendUrl != null ? frontendUrl.trim().replaceAll("/+$", "") : "https://time-flow-jade.vercel.app";
    }

    /**
     * Top-level email delivery pipeline.
     * Transaction boundary guarantees:
     * 1. Delivery is claimed and committed in a separate transaction.
     * 2. Slow external HTTP call to Resend occurs outside any DB transaction.
     * 3. Delivery outcome is recorded and committed in a separate transaction.
     */
    public boolean queueAndSendEmail(AppUser user, String dedupKey, String toEmail, String subject,
                                    String bodyHtml, String bodyText) {
        if (toEmail == null || toEmail.isBlank()) {
            log.warn("Cannot send email: user {} has no email address", user != null ? user.id : "null");
            return false;
        }

        if ((user != null && user.isDemo) || toEmail.toLowerCase().endsWith("@timeflow.demo")) {
            log.debug("Skipping email delivery for demo user/account: {}", toEmail);
            return false;
        }

        Optional<NotificationDelivery> claimed = claimDelivery(user, "EMAIL", dedupKey, toEmail, subject, bodyHtml, bodyText);
        if (claimed.isEmpty()) {
            return false;
        }

        NotificationDelivery delivery = claimed.get();
        EmailSendResult result;
        try {
            // Send outside of database transaction with Resend Idempotency-Key
            result = emailService.sendEmailSync(toEmail, subject, bodyHtml, bodyText, dedupKey);
        } catch (Exception e) {
            log.error("Unexpected error in email dispatch for delivery {}: {}", delivery.id, e.getMessage());
            result = EmailSendResult.failure("Internal dispatch error: " + e.getMessage(), 500);
        }

        recordOutcome(delivery.id, result);
        return result.success();
    }

    /**
     * Step 1: Claim delivery in its own isolated transaction and commit immediately.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<NotificationDelivery> claimDelivery(AppUser user, String channel, String dedupKey,
                                                        String toEmail, String subject, String bodyHtml, String bodyText) {
        if ((user != null && user.isDemo) || (toEmail != null && toEmail.toLowerCase().endsWith("@timeflow.demo"))) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        Optional<NotificationDelivery> existingOpt = deliveryRepo.findByUserIdAndChannelAndDedupKey(user.id, channel, dedupKey);

        if (existingOpt.isPresent()) {
            NotificationDelivery existing = existingOpt.get();

            // Already delivered
            if (NotificationDelivery.STATUS_DELIVERED.equalsIgnoreCase(existing.status)) {
                return Optional.empty();
            }

            // Permanently failed
            if (NotificationDelivery.STATUS_FAILED.equalsIgnoreCase(existing.status)) {
                return Optional.empty();
            }

            // Currently sending: check if stuck (backend crashed mid-flight)
            if (NotificationDelivery.STATUS_SENDING.equalsIgnoreCase(existing.status)) {
                if (existing.claimedAt != null && existing.claimedAt.isBefore(now.minus(STUCK_TIMEOUT))) {
                    log.warn("Reclaiming stuck {} delivery {} for user {} (claimed at {})", channel, existing.id, user.id, existing.claimedAt);
                    existing.claimedAt = now;
                    existing.updatedAt = now;
                    return Optional.of(deliveryRepo.save(existing));
                }
                return Optional.empty(); // In progress, do not duplicate
            }

            // Pending or retry pending
            if (NotificationDelivery.STATUS_PENDING.equalsIgnoreCase(existing.status)
                    || NotificationDelivery.STATUS_RETRY_PENDING.equalsIgnoreCase(existing.status)) {
                if (existing.nextRetryAt != null && existing.nextRetryAt.isAfter(now)) {
                    return Optional.empty(); // Waiting for backoff
                }
                existing.status = NotificationDelivery.STATUS_SENDING;
                existing.claimedAt = now;
                existing.updatedAt = now;
                return Optional.of(deliveryRepo.save(existing));
            }

            return Optional.empty();
        }

        // New delivery claim
        try {
            NotificationDelivery delivery = new NotificationDelivery(
                    user, channel, dedupKey, toEmail, subject, bodyHtml, bodyText, NotificationDelivery.STATUS_SENDING
            );
            delivery.claimedAt = now;
            delivery.retryCount = 0;
            return Optional.of(deliveryRepo.save(delivery));
        } catch (Exception e) {
            log.warn("Concurrent delivery claim detected for dedupKey {}: {}", dedupKey, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Step 2: Record delivery outcome in its own isolated transaction and commit immediately.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordOutcome(UUID deliveryId, EmailSendResult result) {
        Optional<NotificationDelivery> opt = deliveryRepo.findById(deliveryId);
        if (opt.isEmpty()) return;

        NotificationDelivery delivery = opt.get();
        Instant now = Instant.now();

        if (result.success()) {
            delivery.status = NotificationDelivery.STATUS_DELIVERED;
            delivery.providerMessageId = result.messageId();
            delivery.errorMessage = null;
            delivery.nextRetryAt = null;
            delivery.updatedAt = now;
            log.info("Email delivery {} confirmed DELIVERED by provider (messageId: {})", deliveryId, result.messageId());
        } else {
            delivery.errorMessage = result.errorMessage() != null
                    ? result.errorMessage().substring(0, Math.min(result.errorMessage().length(), 950))
                    : "Provider failure";
            delivery.updatedAt = now;

            if (isPermanentFailure(result.statusCode(), result.errorMessage())) {
                delivery.status = NotificationDelivery.STATUS_FAILED;
                delivery.nextRetryAt = null;
                log.warn("Email delivery {} permanently FAILED without retries (non-retryable provider status {}): {}",
                        deliveryId, result.statusCode(), delivery.errorMessage);
            } else {
                delivery.retryCount += 1;
                if (delivery.retryCount >= MAX_RETRIES) {
                    delivery.status = NotificationDelivery.STATUS_FAILED;
                    delivery.nextRetryAt = null;
                    log.warn("Email delivery {} permanently FAILED after {} retries: {}", deliveryId, delivery.retryCount, delivery.errorMessage);
                } else {
                    delivery.status = NotificationDelivery.STATUS_RETRY_PENDING;
                    long backoffMinutes = (long) Math.pow(2, delivery.retryCount);
                    delivery.nextRetryAt = now.plus(Duration.ofMinutes(backoffMinutes));
                    log.info("Email delivery {} set to RETRY_PENDING (attempt {}/{}, next retry in {}m)",
                            deliveryId, delivery.retryCount, MAX_RETRIES, backoffMinutes);
                }
            }
        }

        deliveryRepo.save(delivery);
    }

    public static boolean isPermanentFailure(int statusCode, String errorMessage) {
        if (statusCode == 403) return true;
        if (errorMessage != null && (errorMessage.contains("403")
                || errorMessage.contains("Forbidden")
                || errorMessage.contains("testing emails to your own email address"))) {
            return true;
        }
        return false;
    }

    /**
     * Recovers deliveries that were in SENDING state when the backend died or restarted.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int recoverStuckDeliveries(Instant now) {
        Instant threshold = now.minus(STUCK_TIMEOUT);
        List<NotificationDelivery> stuck = deliveryRepo.findByChannelAndStatusAndClaimedAtLessThanEqual(
                "EMAIL", NotificationDelivery.STATUS_SENDING, threshold
        );

        for (NotificationDelivery d : stuck) {
            log.warn("Recovering stuck delivery {} (claimed at {}) to RETRY_PENDING", d.id, d.claimedAt);
            d.status = NotificationDelivery.STATUS_RETRY_PENDING;
            d.nextRetryAt = now;
            d.updatedAt = now;
            deliveryRepo.save(d);
        }
        return stuck.size();
    }

    /**
     * Sweeps and executes retries for pending email deliveries whose backoff has passed.
     */
    public int retryPendingAndFailedDeliveries(Instant now) {
        // First recover any crashed SENDING records
        recoverStuckDeliveries(now);

        List<NotificationDelivery> ready = deliveryRepo.findByChannelAndStatusAndNextRetryAtLessThanEqual(
                "EMAIL", NotificationDelivery.STATUS_RETRY_PENDING, now
        );

        int processed = 0;
        for (NotificationDelivery d : ready) {
            // Claim retry in new transaction
            Optional<NotificationDelivery> claimed = claimRetry(d.id, now);
            if (claimed.isEmpty()) continue;

            NotificationDelivery current = claimed.get();
            EmailSendResult result;
            try {
                result = emailService.sendEmailSync(
                        current.recipientEmail, current.subject, current.bodyHtml, current.bodyText, current.dedupKey
                );
            } catch (Exception e) {
                log.warn("Retry dispatch failed for delivery {}: {}", current.id, e.getMessage());
                result = EmailSendResult.failure("Retry dispatch error: " + e.getMessage(), 500);
            }

            recordOutcome(current.id, result);
            processed++;
        }
        return processed;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<NotificationDelivery> claimRetry(UUID deliveryId, Instant now) {
        Optional<NotificationDelivery> opt = deliveryRepo.findById(deliveryId);
        if (opt.isEmpty()) return Optional.empty();

        NotificationDelivery d = opt.get();
        if (!NotificationDelivery.STATUS_RETRY_PENDING.equalsIgnoreCase(d.status)) {
            return Optional.empty();
        }

        d.status = NotificationDelivery.STATUS_SENDING;
        d.claimedAt = now;
        d.updatedAt = now;
        return Optional.of(deliveryRepo.save(d));
    }

    // --- High-level template helpers ---

    public boolean sendTaskReminderEmail(AppUser user, String dedupKey, String taskTitle,
                                         String taskTime, String deadline, String priority, boolean isOverdue) {
        String displayName = (user.username != null && !user.username.isBlank()) ? user.username : "there";
        String statusLabel = isOverdue ? "Overdue Task Alert" : "Upcoming Task Reminder";
        String color = isOverdue ? "#e11d48" : "#1677f2";
        String subject = (isOverdue ? "[Overdue] " : "[Reminder] ") + taskTitle + " - TimeFlow";

        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6; background-color: #ffffff; border: 1px solid #e4e7ef; border-radius: 12px;">
              <h2 style="color: %s; margin-bottom: 16px;">%s</h2>
              <p>Hello %s,</p>
              <p>%s:</p>
              <div style="background: #f8fafc; border-left: 4px solid %s; border-radius: 4px; padding: 16px; margin: 20px 0;">
                <h3 style="margin: 0 0 8px 0; color: #0f172a; font-size: 18px;">%s</h3>
                <p style="margin: 4px 0; font-size: 14px; color: #475569;"><strong>Scheduled Time:</strong> %s</p>
                <p style="margin: 4px 0; font-size: 14px; color: #475569;"><strong>Deadline:</strong> %s</p>
                <p style="margin: 4px 0; font-size: 14px; color: #475569;"><strong>Priority:</strong> %s</p>
              </div>
              <p><a href="%s" style="display: inline-block; background: %s; color: #ffffff; padding: 10px 20px; border-radius: 6px; text-decoration: none; font-weight: 600;">View in TimeFlow</a></p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(color, statusLabel, escapeHtml(displayName),
                isOverdue ? "You have a task that is currently overdue" : "Here is a reminder for your upcoming task",
                color, escapeHtml(taskTitle),
                taskTime != null ? escapeHtml(taskTime) : "Today",
                deadline != null ? escapeHtml(deadline) : "None specified",
                escapeHtml(priority != null ? priority.toUpperCase() : "MEDIUM"),
                frontendUrl, color);

        String text = "Hello " + displayName + ",\n\n"
                + (isOverdue ? "Overdue Task Alert: " : "Upcoming Task Reminder: ") + taskTitle + "\n"
                + "Scheduled: " + (taskTime != null ? taskTime : "Today") + "\n"
                + "Deadline: " + (deadline != null ? deadline : "None") + "\n"
                + "Priority: " + (priority != null ? priority : "medium") + "\n\n"
                + "View your task: " + frontendUrl + "\n\n"
                + "TimeFlow - Personal Productivity";

        return queueAndSendEmail(user, dedupKey, user.email, subject, html, text);
    }

    public boolean sendTimetableReminderEmail(AppUser user, String dedupKey, String eventTitle,
                                             String startTime, String endTime) {
        String displayName = (user.username != null && !user.username.isBlank()) ? user.username : "there";
        String subject = "[Timetable] Upcoming: " + eventTitle + " (" + startTime + ") - TimeFlow";

        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6; background-color: #ffffff; border: 1px solid #e4e7ef; border-radius: 12px;">
              <h2 style="color: #1677f2; margin-bottom: 16px;">Upcoming Timetable Block</h2>
              <p>Hello %s,</p>
              <p>Your scheduled block is starting soon:</p>
              <div style="background: #f8fafc; border-left: 4px solid #1677f2; border-radius: 4px; padding: 16px; margin: 20px 0;">
                <h3 style="margin: 0 0 8px 0; color: #0f172a; font-size: 18px;">%s</h3>
                <p style="margin: 4px 0; font-size: 14px; color: #475569;"><strong>Time:</strong> %s - %s</p>
              </div>
              <p><a href="%s" style="display: inline-block; background: #1677f2; color: #ffffff; padding: 10px 20px; border-radius: 6px; text-decoration: none; font-weight: 600;">Open Timetable</a></p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(escapeHtml(displayName), escapeHtml(eventTitle),
                escapeHtml(startTime), escapeHtml(endTime != null ? endTime : ""), frontendUrl);

        String text = "Hello " + displayName + ",\n\n"
                + "Upcoming Timetable Block: " + eventTitle + "\n"
                + "Time: " + startTime + (endTime != null ? " - " + endTime : "") + "\n\n"
                + "Open Timetable: " + frontendUrl;

        return queueAndSendEmail(user, dedupKey, user.email, subject, html, text);
    }

    public boolean sendDailyDigestEmail(AppUser user, String dedupKey, int pendingCount, int eventCount) {
        String displayName = (user.username != null && !user.username.isBlank()) ? user.username : "there";
        String subject = "Your Daily Productivity Briefing - TimeFlow";

        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6; background-color: #ffffff; border: 1px solid #e4e7ef; border-radius: 12px;">
              <h2 style="color: #1677f2; margin-bottom: 16px;">Good Morning, %s!</h2>
              <p>Here is your daily productivity summary for today:</p>
              <div style="display: flex; gap: 16px; margin: 20px 0;">
                <div style="flex: 1; background: #eff6ff; border-radius: 8px; padding: 16px; text-align: center;">
                  <span style="font-size: 28px; font-weight: 700; color: #1677f2;">%d</span>
                  <p style="margin: 4px 0 0 0; font-size: 13px; color: #1e40af; font-weight: 600;">Pending Tasks</p>
                </div>
                <div style="flex: 1; background: #f0fdf4; border-radius: 8px; padding: 16px; text-align: center;">
                  <span style="font-size: 28px; font-weight: 700; color: #16a34a;">%d</span>
                  <p style="margin: 4px 0 0 0; font-size: 13px; color: #166534; font-weight: 600;">Scheduled Events</p>
                </div>
              </div>
              <p>Take a few moments to review your schedule and set your focus for the day.</p>
              <p><a href="%s" style="display: inline-block; background: #1677f2; color: #ffffff; padding: 10px 20px; border-radius: 6px; text-decoration: none; font-weight: 600;">Plan Your Day</a></p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(escapeHtml(displayName), pendingCount, eventCount, frontendUrl);

        String text = "Good Morning " + displayName + "!\n\n"
                + "Today's Productivity Briefing:\n"
                + "- " + pendingCount + " pending tasks\n"
                + "- " + eventCount + " scheduled events\n\n"
                + "Plan your day: " + frontendUrl;

        return queueAndSendEmail(user, dedupKey, user.email, subject, html, text);
    }

    public boolean sendCustomReminderEmail(AppUser user, String dedupKey, String reminderTitle, String reminderDescription) {
        String displayName = (user.username != null && !user.username.isBlank()) ? user.username : "there";
        String subject = "[Reminder] " + reminderTitle + " - TimeFlow";

        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6; background-color: #ffffff; border: 1px solid #e4e7ef; border-radius: 12px;">
              <h2 style="color: #1677f2; margin-bottom: 16px;">Reminder: %s</h2>
              <p>Hello %s,</p>
              <p>This is a reminder you scheduled in TimeFlow:</p>
              <div style="background: #f8fafc; border-left: 4px solid #1677f2; border-radius: 4px; padding: 16px; margin: 20px 0;">
                <h3 style="margin: 0 0 8px 0; color: #0f172a; font-size: 18px;">%s</h3>
                %s
              </div>
              <p><a href="%s" style="display: inline-block; background: #1677f2; color: #ffffff; padding: 10px 20px; border-radius: 6px; text-decoration: none; font-weight: 600;">Open TimeFlow</a></p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(escapeHtml(reminderTitle), escapeHtml(displayName), escapeHtml(reminderTitle),
                reminderDescription != null && !reminderDescription.isBlank()
                    ? "<p style=\"margin: 4px 0; font-size: 14px; color: #475569;\">" + escapeHtml(reminderDescription) + "</p>"
                    : "",
                frontendUrl);

        String text = "Hello " + displayName + ",\n\n"
                + "Reminder: " + reminderTitle + "\n"
                + (reminderDescription != null ? reminderDescription + "\n\n" : "\n")
                + "Open TimeFlow: " + frontendUrl;

        return queueAndSendEmail(user, dedupKey, user.email, subject, html, text);
    }

    private String escapeHtml(String input) {
        if (input == null) return "";
        return input.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#x27;");
    }
}
