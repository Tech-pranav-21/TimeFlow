package com.timeflow.entity;

import jakarta.persistence.*;
import org.springframework.data.domain.Persistable;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification_preferences")
public class NotificationPreference implements Persistable<UUID> {
    @Id
    @Column(name = "user_id")
    public UUID userId;

    @OneToOne(fetch = FetchType.LAZY)
    @MapsId
    @JoinColumn(name = "user_id")
    public AppUser user;

    @Transient
    private boolean isNew = true;

    @Override
    public UUID getId() {
        return userId;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    @Column(name = "in_app_enabled", nullable = false)
    public boolean inAppEnabled = true;

    @Column(name = "email_enabled", nullable = false)
    public boolean emailEnabled = true;

    @Column(name = "push_enabled", nullable = false)
    public boolean pushEnabled = false;

    @Column(name = "task_reminders", nullable = false)
    public boolean taskReminders = true;

    @Column(name = "deadline_reminders", nullable = false)
    public boolean deadlineReminders = true;

    @Column(name = "overdue_reminders", nullable = false)
    public boolean overdueReminders = true;

    @Column(name = "timetable_reminders", nullable = false)
    public boolean timetableReminders = true;

    @Column(name = "roadmap_reminders", nullable = false)
    public boolean roadmapReminders = true;

    @Column(name = "learning_reminders", nullable = false)
    public boolean learningReminders = true;

    @Column(name = "daily_digest_enabled", nullable = false)
    public boolean dailyDigestEnabled = true;

    @Column(name = "daily_digest_time", nullable = false, length = 5)
    public String dailyDigestTime = "09:00";

    @Column(name = "custom_reminders_enabled", nullable = false)
    public boolean customRemindersEnabled = true;

    @Column(name = "reminder_lead_time_minutes", nullable = false)
    public int reminderLeadTimeMinutes = 15;

    @Column(nullable = false, length = 64)
    public String timezone = "Asia/Kolkata";

    @Column(name = "created_at", nullable = false)
    public Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt = Instant.now();

    public NotificationPreference() {}

    public NotificationPreference(AppUser user) {
        this.user = user;
        this.userId = user.id;
    }
}
