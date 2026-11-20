package com.timeflow.email;

public interface EmailService {
    void sendWelcomeEmail(String toEmail, String username);
    void sendPasswordResetEmail(String toEmail, String username, String resetToken);
    void sendPasswordChangedEmail(String toEmail, String username);
    void sendFeedbackConfirmationEmail(String toEmail, String name, String feedbackId, String category, String subject);
    void sendSecurityAlertEmail(String toEmail, String username, String message);
    EmailSendResult sendRegistrationOtpEmail(String toEmail, String username, String otpCode);
    void sendPasswordResetOtpEmail(String toEmail, String username, String otpCode);
    void sendTaskReminderEmail(String toEmail, String username, String taskTitle, String taskTime, String deadline, String priority, boolean isOverdue);
    void sendTimetableReminderEmail(String toEmail, String username, String eventTitle, String startTime, String endTime);
    void sendDailyDigestEmail(String toEmail, String username, int pendingTasksCount, int todayEventsCount);
    void sendCustomReminderEmail(String toEmail, String username, String reminderTitle, String reminderDescription);

    EmailSendResult sendEmailSync(String toEmail, String subject, String html, String text, String idempotencyKey);

    record EmailSendResult(boolean success, String messageId, String errorMessage, int statusCode) {
        public static EmailSendResult success(String messageId, int statusCode) {
            return new EmailSendResult(true, messageId, null, statusCode);
        }

        public static EmailSendResult success(String messageId) {
            return new EmailSendResult(true, messageId, null, 200);
        }

        public static EmailSendResult failure(String errorMessage, int statusCode) {
            return new EmailSendResult(false, null, errorMessage, statusCode);
        }
    }
}
