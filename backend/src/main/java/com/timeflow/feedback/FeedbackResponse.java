package com.timeflow.feedback;

import com.timeflow.entity.Feedback;
import java.time.Instant;
import java.util.UUID;

public record FeedbackResponse(
        String id,
        FeedbackCategory category,
        String subject,
        String description,
        FeedbackStatus status,
        String userEmail,
        String userName,
        String attachmentName,
        Long attachmentSize,
        String attachmentType,
        String adminNotes,
        Instant createdAt,
        Instant updatedAt
) {
    public static FeedbackResponse forUser(Feedback f) {
        return new FeedbackResponse(
                f.id.toString(),
                f.category,
                f.subject,
                f.description,
                f.status,
                maskEmail(f.userEmail),
                f.userName,
                f.attachmentName,
                f.attachmentSize,
                f.attachmentType,
                null, // Never exposed to normal users
                f.createdAt,
                f.updatedAt
        );
    }

    public static FeedbackResponse forAdmin(Feedback f) {
        return new FeedbackResponse(
                f.id.toString(),
                f.category,
                f.subject,
                f.description,
                f.status,
                f.userEmail,
                f.userName,
                f.attachmentName,
                f.attachmentSize,
                f.attachmentType,
                f.adminNotes, // Visible only to administrators
                f.createdAt,
                f.updatedAt
        );
    }

    private static String maskEmail(String email) {
        if (email == null || !email.contains("@")) return email;
        int atIdx = email.indexOf('@');
        String name = email.substring(0, atIdx);
        String domain = email.substring(atIdx);
        if (name.length() <= 2) {
            return name.charAt(0) + "*" + domain;
        }
        return name.charAt(0) + "***" + name.charAt(name.length() - 1) + domain;
    }
}
