package com.timeflow.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "custom_reminders")
public class CustomReminder {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    public AppUser user;

    @Column(nullable = false, length = 255)
    public String title;

    @Column(length = 2000)
    public String description;

    @Column(name = "remind_at", nullable = false)
    public Instant remindAt;

    @Column(name = "repeat_option", nullable = false, length = 16)
    public String repeatOption = "NONE"; // NONE, DAILY, WEEKLY, MONTHLY

    @Column(nullable = false)
    public boolean active = true;

    @Column(name = "delivery_preference", nullable = false, length = 16)
    public String deliveryPreference = "IN_APP"; // IN_APP, EMAIL, BOTH, PUSH

    @Column(name = "created_at", nullable = false)
    public Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt = Instant.now();

    public CustomReminder() {}

    public CustomReminder(AppUser user, String title, String description, Instant remindAt,
                          String repeatOption, String deliveryPreference) {
        this.user = user;
        this.title = title;
        this.description = description;
        this.remindAt = remindAt;
        this.repeatOption = repeatOption != null ? repeatOption : "NONE";
        this.deliveryPreference = deliveryPreference != null ? deliveryPreference : "IN_APP";
        this.active = true;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }
}
