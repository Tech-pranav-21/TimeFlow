package com.timeflow.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notifications", uniqueConstraints = {
    @UniqueConstraint(name = "uq_notifications_user_dedup", columnNames = {"user_id", "dedup_key"})
})
public class Notification {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    public AppUser user;

    @Column(nullable = false, length = 255)
    public String title;

    @Column(nullable = false, length = 2000)
    public String message;

    @Column(nullable = false, length = 32)
    public String category; // TASK, TIMETABLE, ROADMAP, DAILY, CUSTOM, SYSTEM

    @Column(nullable = false, length = 16)
    public String priority = "NORMAL"; // LOW, NORMAL, HIGH, URGENT

    @Column(nullable = false)
    public boolean read = false;

    @Column(name = "read_at")
    public Instant readAt;

    @Column(name = "reference_type", length = 32)
    public String referenceType; // task, timetable, roadmap, custom_reminder

    @Column(name = "reference_id", length = 64)
    public String referenceId;

    @Column(name = "dedup_key", length = 128)
    public String dedupKey;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt = Instant.now();

    public Notification() {}

    public Notification(AppUser user, String title, String message, String category, String priority,
                        String referenceType, String referenceId, String dedupKey) {
        this.user = user;
        this.title = title;
        this.message = message;
        this.category = category;
        this.priority = priority != null ? priority : "NORMAL";
        this.referenceType = referenceType;
        this.referenceId = referenceId;
        this.dedupKey = dedupKey;
        this.read = false;
        this.createdAt = Instant.now();
    }
}
