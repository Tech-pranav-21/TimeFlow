package com.timeflow.entity;

import com.timeflow.feedback.FeedbackCategory;
import com.timeflow.feedback.FeedbackStatus;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "feedbacks")
public class Feedback {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(name = "user_id")
    public UUID userId;

    @Column(name = "user_email", nullable = false, length = 254)
    public String userEmail;

    @Column(name = "user_name", length = 64)
    public String userName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    public FeedbackCategory category;

    @Column(nullable = false, length = 150)
    public String subject;

    @Column(nullable = false, columnDefinition = "TEXT")
    public String description;

    @Column(name = "attachment_name", length = 255)
    public String attachmentName;

    @Column(name = "attachment_type", length = 100)
    public String attachmentType;

    @Column(name = "attachment_size")
    public Long attachmentSize;

    @Column(name = "attachment_data", columnDefinition = "TEXT")
    public String attachmentData;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    public FeedbackStatus status = FeedbackStatus.NEW;

    @Column(name = "admin_notes", columnDefinition = "TEXT")
    public String adminNotes;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt = Instant.now();

    public Feedback() {}

    public Feedback(UUID userId, String userEmail, String userName, FeedbackCategory category, String subject, String description) {
        this.userId = userId;
        this.userEmail = userEmail;
        this.userName = userName;
        this.category = category;
        this.subject = subject;
        this.description = description;
        this.status = FeedbackStatus.NEW;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }
}
