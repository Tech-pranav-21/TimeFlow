package com.timeflow.email;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Service
public class TransactionalEmailService implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(TransactionalEmailService.class);

    private final String apiKey;
    private final String fromEmail;
    private final String frontendUrl;
    private final ObjectMapper mapper;
    private final HttpClient httpClient;
    private final boolean isProduction;

    // Constructor for testing without Spring context
    public TransactionalEmailService(
            String apiKey,
            String fromEmail,
            String frontendUrl,
            ObjectMapper mapper) {
        this(apiKey, fromEmail, frontendUrl, mapper, null);
    }

    @Autowired
    public TransactionalEmailService(
            @Value("${app.email.api-key:${RESEND_API_KEY:${EMAIL_API_KEY:}}}") String apiKey,
            @Value("${app.email.from:${TIMEFLOW_EMAIL_FROM:${EMAIL_FROM:TimeFlow <onboarding@resend.dev>}}}") String fromEmail,
            @Value("${app.frontend.url:${TIMEFLOW_APP_URL:${FRONTEND_URL:https://time-flow-jade.vercel.app}}}") String frontendUrl,
            ObjectMapper mapper,
            @Autowired(required = false) Environment env) {
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.fromEmail = fromEmail != null ? fromEmail.trim() : "TimeFlow <onboarding@resend.dev>";
        this.frontendUrl = frontendUrl != null ? frontendUrl.trim().replaceAll("/+$", "") : "https://time-flow-jade.vercel.app";
        this.mapper = mapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        this.isProduction = (env != null && env.acceptsProfiles(Profiles.of("prod", "production")))
                || "production".equalsIgnoreCase(System.getenv("ENVIRONMENT"))
                || System.getenv("RENDER") != null;

        if (this.apiKey.isEmpty()) {
            if (isProduction) {
                log.error("CRITICAL PRODUCTION MISCONFIGURATION: Transactional email is NOT configured (missing RESEND_API_KEY). Password recovery and account security notifications will not be delivered!");
            } else {
                log.info("Transactional email initialized in mock/log mode (no API key configured). Emails will be logged safely.");
            }
        } else {
            log.info("Transactional email configured with provider API key (from: {})", this.fromEmail);
        }
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    public boolean isProduction() {
        return isProduction;
    }

    @Override
    public void sendWelcomeEmail(String toEmail, String username) {
        String subject = "Welcome to TimeFlow!";
        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6;">
              <h2 style="color: #1677f2; margin-bottom: 16px;">Welcome to TimeFlow, %s!</h2>
              <p>We're thrilled to have you onboard. TimeFlow helps you plan your time, track your work, and improve your daily productivity.</p>
              <div style="background: #f4f5fa; border-radius: 8px; padding: 16px; margin: 24px 0;">
                <h4 style="margin: 0 0 8px 0; color: #1677f2;">Getting Started:</h4>
                <ul style="margin: 0; padding-left: 20px;">
                  <li>Set up your categories & working days in Settings</li>
                  <li>Schedule your day in Timetable</li>
                  <li>Track real focus sessions with Zero-Fake Tracking</li>
                </ul>
              </div>
              <p><a href="%s" style="display: inline-block; background: #1677f2; color: #ffffff; padding: 10px 20px; border-radius: 6px; text-decoration: none; font-weight: 600;">Open TimeFlow</a></p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(escapeHtml(username), frontendUrl);

        String text = "Welcome to TimeFlow, " + username + "!\n\n"
                + "We're thrilled to have you onboard. Access your account at: " + frontendUrl + "\n\n"
                + "TimeFlow - Personal Productivity & Time-Management System";

        sendAsync(toEmail, subject, html, text);
    }

    @Override
    public void sendPasswordResetEmail(String toEmail, String username, String resetToken) {
        String resetLink = frontendUrl + "/?resetToken=" + resetToken;
        String subject = "TimeFlow - Reset Your Password";
        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6;">
              <h2 style="color: #1677f2; margin-bottom: 16px;">Password Reset Request</h2>
              <p>Hello %s,</p>
              <p>We received a request to reset your password for your TimeFlow account. Click the button below to choose a new password:</p>
              <p style="margin: 24px 0;">
                <a href="%s" style="display: inline-block; background: #1677f2; color: #ffffff; padding: 12px 24px; border-radius: 6px; text-decoration: none; font-weight: 600;">Reset Password</a>
              </p>
              <p style="font-size: 13px; color: #4a5568;">This link will expire in 30 minutes. If you did not request a password reset, you can safely ignore this email.</p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(escapeHtml(username), resetLink);

        String text = "Hello " + username + ",\n\n"
                + "We received a request to reset your password for your TimeFlow account.\n\n"
                + "Reset your password using this link (expires in 30 minutes):\n"
                + resetLink + "\n\n"
                + "If you did not request this, please ignore this email.";

        sendAsync(toEmail, subject, html, text);
    }

    @Override
    public void sendPasswordChangedEmail(String toEmail, String username) {
        String subject = "TimeFlow - Your Password Has Been Changed";
        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6;">
              <h2 style="color: #1677f2; margin-bottom: 16px;">Password Changed Successfully</h2>
              <p>Hello %s,</p>
              <p>The password for your TimeFlow account was recently changed.</p>
              <p>If you made this change, no further action is required.</p>
              <p style="color: #ea580c; font-weight: 500;">If you did not change your password, please contact support immediately to secure your account.</p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(escapeHtml(username));

        String text = "Hello " + username + ",\n\n"
                + "The password for your TimeFlow account was recently changed.\n\n"
                + "If you did not make this change, please contact support immediately.";

        sendAsync(toEmail, subject, html, text);
    }

    @Override
    public void sendFeedbackConfirmationEmail(String toEmail, String name, String feedbackId, String category, String subjectTitle) {
        String subject = "TimeFlow - Feedback Received [" + feedbackId.substring(0, Math.min(8, feedbackId.length())) + "]";
        String displayName = name != null && !name.isBlank() ? name : "there";
        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6;">
              <h2 style="color: #1677f2; margin-bottom: 16px;">Thank You for Your Feedback!</h2>
              <p>Hello %s,</p>
              <p>We've received your feedback and our team has been notified. Here are your submission details:</p>
              <div style="background: #f4f5fa; border: 1px solid #e4e7ef; border-radius: 8px; padding: 16px; margin: 20px 0;">
                <p style="margin: 4px 0;"><strong>Reference ID:</strong> <code>%s</code></p>
                <p style="margin: 4px 0;"><strong>Category:</strong> %s</p>
                <p style="margin: 4px 0;"><strong>Subject:</strong> %s</p>
                <p style="margin: 4px 0;"><strong>Status:</strong> New</p>
              </div>
              <p>We review every submission carefully to continuously improve TimeFlow.</p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(escapeHtml(displayName), escapeHtml(feedbackId), escapeHtml(category), escapeHtml(subjectTitle));

        String text = "Hello " + displayName + ",\n\n"
                + "Thank you for contacting TimeFlow. We have received your feedback.\n\n"
                + "Reference ID: " + feedbackId + "\n"
                + "Category: " + category + "\n"
                + "Subject: " + subjectTitle + "\n\n"
                + "We appreciate your contribution to making TimeFlow better!";

        sendAsync(toEmail, subject, html, text);
    }

    @Override
    public void sendSecurityAlertEmail(String toEmail, String username, String message) {
        String subject = "TimeFlow - Important Security Notice";
        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6;">
              <h2 style="color: #ea580c; margin-bottom: 16px;">Security Notice</h2>
              <p>Hello %s,</p>
              <p>%s</p>
              <p>If you have questions regarding your account status, please reach out via our contact page.</p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(escapeHtml(username), escapeHtml(message));

        String text = "Hello " + username + ",\n\n" + message + "\n\nTimeFlow Security";

        sendAsync(toEmail, subject, html, text);
    }

    @Override
    public EmailSendResult sendRegistrationOtpEmail(String toEmail, String username, String otpCode) {
        String subject = "TimeFlow - Verify Your Email Address";
        String displayName = username != null && !username.isBlank() ? username : "there";
        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6; background-color: #ffffff; border: 1px solid #e4e7ef; border-radius: 12px;">
              <h2 style="color: #1677f2; margin-bottom: 16px;">Verify Your Email Address</h2>
              <p>Hello %s,</p>
              <p>Thank you for signing up for TimeFlow! Please use the 6-digit verification code below to complete your registration:</p>
              <div style="background: #f4f5fa; border: 1px solid #d0d7e5; border-radius: 8px; padding: 20px; text-align: center; margin: 24px 0;">
                <span style="font-family: 'Courier New', Courier, monospace; font-size: 32px; font-weight: 700; letter-spacing: 8px; color: #1677f2;">%s</span>
              </div>
              <p style="font-size: 13px; color: #5e6f84; margin-bottom: 8px;">&bull; This code is valid for <strong>10 minutes</strong>.</p>
              <p style="font-size: 13px; color: #5e6f84; margin-bottom: 24px;">&bull; If you did not create a TimeFlow account, you can safely ignore this email.</p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(escapeHtml(displayName), escapeHtml(otpCode));

        String text = "Hello " + displayName + ",\n\n"
                + "Thank you for signing up for TimeFlow! Please use the following 6-digit verification code to complete your registration:\n\n"
                + otpCode + "\n\n"
                + "This code is valid for 10 minutes.\n"
                + "If you did not create a TimeFlow account, please ignore this email.\n\n"
                + "TimeFlow - Personal Productivity & Time-Management System";

        return sendEmailSync(toEmail, subject, html, text, "REG_OTP:" + toEmail + ":" + otpCode);
    }

    @Override
    public void sendPasswordResetOtpEmail(String toEmail, String username, String otpCode) {
        String subject = "TimeFlow - Password Reset Verification Code";
        String displayName = username != null && !username.isBlank() ? username : "there";
        String html = """
            <div style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; max-width: 560px; margin: 0 auto; padding: 24px; color: #0d1526; line-height: 1.6; background-color: #ffffff; border: 1px solid #e4e7ef; border-radius: 12px;">
              <h2 style="color: #1677f2; margin-bottom: 16px;">Password Recovery Code</h2>
              <p>Hello %s,</p>
              <p>We received a request to reset your TimeFlow account password. Enter the 6-digit verification code below to proceed:</p>
              <div style="background: #f4f5fa; border: 1px solid #d0d7e5; border-radius: 8px; padding: 20px; text-align: center; margin: 24px 0;">
                <span style="font-family: 'Courier New', Courier, monospace; font-size: 32px; font-weight: 700; letter-spacing: 8px; color: #1677f2;">%s</span>
              </div>
              <p style="font-size: 13px; color: #5e6f84; margin-bottom: 8px;">&bull; This code is valid for <strong>10 minutes</strong>.</p>
              <p style="font-size: 13px; color: #5e6f84; margin-bottom: 24px;">&bull; If you did not request a password reset, please secure your account immediately or contact support.</p>
              <hr style="border: none; border-top: 1px solid #e4e7ef; margin: 32px 0 16px 0;" />
              <p style="font-size: 12px; color: #5e6f84;">TimeFlow &middot; Personal Productivity & Time-Management System</p>
            </div>
            """.formatted(escapeHtml(displayName), escapeHtml(otpCode));

        String text = "Hello " + displayName + ",\n\n"
                + "We received a request to reset your TimeFlow account password. Enter the 6-digit verification code below:\n\n"
                + otpCode + "\n\n"
                + "This code is valid for 10 minutes.\n"
                + "If you did not request a password reset, please secure your account immediately.\n\n"
                + "TimeFlow - Personal Productivity & Time-Management System";

        sendAsync(toEmail, subject, html, text);
    }

    @Override
    public void sendTaskReminderEmail(String toEmail, String username, String taskTitle, String taskTime, String deadline, String priority, boolean isOverdue) {
        String displayName = (username != null && !username.isBlank()) ? username : "there";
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

        sendAsync(toEmail, subject, html, text);
    }

    @Override
    public void sendTimetableReminderEmail(String toEmail, String username, String eventTitle, String startTime, String endTime) {
        String displayName = (username != null && !username.isBlank()) ? username : "there";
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

        sendAsync(toEmail, subject, html, text);
    }

    @Override
    public void sendDailyDigestEmail(String toEmail, String username, int pendingTasksCount, int todayEventsCount) {
        String displayName = (username != null && !username.isBlank()) ? username : "there";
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
            """.formatted(escapeHtml(displayName), pendingTasksCount, todayEventsCount, frontendUrl);

        String text = "Good Morning " + displayName + "!\n\n"
                + "Today's Productivity Briefing:\n"
                + "- " + pendingTasksCount + " pending tasks\n"
                + "- " + todayEventsCount + " scheduled events\n\n"
                + "Plan your day: " + frontendUrl;

        sendAsync(toEmail, subject, html, text);
    }

    @Override
    public void sendCustomReminderEmail(String toEmail, String username, String reminderTitle, String reminderDescription) {
        String displayName = (username != null && !username.isBlank()) ? username : "there";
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

        sendAsync(toEmail, subject, html, text);
    }

    @Override
    public EmailSendResult sendEmailSync(String toEmail, String subject, String html, String text, String idempotencyKey) {
        if (!isConfigured()) {
            if (isProduction) {
                log.error("CRITICAL: Cannot send transactional email '{}' to {}: RESEND_API_KEY is not configured in production.", subject, toEmail);
                return EmailSendResult.failure("RESEND_API_KEY is not configured in production", 500);
            } else {
                log.info("[MOCK EMAIL] To: {} | Subject: {} | Length: {} chars | Idempotency-Key: {}",
                        toEmail, subject, text != null ? text.length() : 0, idempotencyKey);
                return EmailSendResult.success("mock-resend-" + UUID.randomUUID(), 200);
            }
        }

        try {
            Map<String, Object> body = Map.of(
                    "from", fromEmail,
                    "to", List.of(toEmail),
                    "subject", subject,
                    "html", html != null ? html : "",
                    "text", text != null ? text : ""
            );

            String jsonBody = mapper.writeValueAsString(body);

            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.resend.com/emails"))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(10))
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody));

            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                builder.header("Idempotency-Key", idempotencyKey);
            }

            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();

            if (status >= 200 && status < 300) {
                String messageId = extractMessageId(response.body());
                log.info("Transactional email accepted by Resend for {} (id: {}, status: {})", toEmail, messageId, status);
                return EmailSendResult.success(messageId, status);
            } else {
                String cleanDetail = extractErrorMessage(response.body(), status);
                String errorMsg = "Resend rejected email to " + toEmail + " with status " + status + ": " + cleanDetail;
                log.warn("Transactional email provider rejected message to {}: status={}, body={}", toEmail, status, response.body());
                return EmailSendResult.failure(errorMsg, status);
            }
        } catch (java.net.http.HttpTimeoutException e) {
            String errorMsg = "Resend request timed out after 10s: " + e.getMessage();
            log.warn("Network timeout sending email to {}: {}", toEmail, e.getMessage());
            return EmailSendResult.failure(errorMsg, 504);
        } catch (Exception e) {
            String errorMsg = "Failed to send email to " + toEmail + ": " + e.getMessage();
            log.error("Unexpected error sending email to {}: {}", toEmail, e.getMessage());
            return EmailSendResult.failure(errorMsg, 500);
        }
    }

    private String extractErrorMessage(String responseBody, int status) {
        if (responseBody == null || responseBody.isBlank()) return "HTTP " + status;
        try {
            var node = mapper.readTree(responseBody);
            if (node.has("message") && !node.get("message").asText().isBlank()) {
                return node.get("message").asText();
            }
        } catch (Exception ignored) {}
        return responseBody;
    }

    private String extractMessageId(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) return "resend-msg";
        try {
            var node = mapper.readTree(responseBody);
            if (node.has("id")) {
                return node.get("id").asText();
            }
        } catch (Exception ignored) {}
        return "resend-msg";
    }

    private void sendAsync(String toEmail, String subject, String html, String text) {
        CompletableFuture.runAsync(() -> {
            try {
                sendEmailSync(toEmail, subject, html, text, null);
            } catch (Exception e) {
                log.error("Failed to send async email to {}: {}", toEmail, e.getMessage());
            }
        });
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
