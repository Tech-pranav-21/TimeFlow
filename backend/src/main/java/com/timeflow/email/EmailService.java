package com.timeflow.email;

public interface EmailService {
    void sendWelcomeEmail(String toEmail, String username);
    void sendPasswordResetEmail(String toEmail, String username, String resetToken);
    void sendPasswordChangedEmail(String toEmail, String username);
    void sendFeedbackConfirmationEmail(String toEmail, String name, String feedbackId, String category, String subject);
    void sendSecurityAlertEmail(String toEmail, String username, String message);
    void sendRegistrationOtpEmail(String toEmail, String username, String otpCode);
    void sendPasswordResetOtpEmail(String toEmail, String username, String otpCode);
}
