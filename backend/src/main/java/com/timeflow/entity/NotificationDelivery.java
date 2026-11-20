package com.timeflow.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification_deliveries", uniqueConstraints = {
    @UniqueConstraint(name = "uq_delivery_channel_dedup", columnNames = {"user_id", "channel", "dedup_key"})
})
public class NotificationDelivery {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_SENDING = "SENDING";
    public static final String STATUS_DELIVERED = "DELIVERED";
    public static final String STATUS_RETRY_PENDING = "RETRY_PENDING";
    public static final String STATUS_FAILED = "FAILED";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    public AppUser user;

    @Column(nullable = false, length = 16)
    public String channel; // IN_APP, EMAIL, PUSH

    @Column(name = "dedup_key", nullable = false, length = 128)
    public String dedupKey;

    @Column(nullable = false, length = 16)
    public String status; // PENDING, SENDING, DELIVERED, RETRY_PENDING, FAILED

    @Column(name = "retry_count", nullable = false)
    public int retryCount = 0;

    @Column(name = "next_retry_at")
    public Instant nextRetryAt;

    @Column(name = "error_message", length = 1000)
    public String errorMessage;

    @Column(name = "recipient_email", length = 255)
    public String recipientEmail;

    @Column(name = "subject", length = 255)
    public String subject;

    @Column(name = "body_text", columnDefinition = "TEXT")
    public String bodyText;

    @Column(name = "body_html", columnDefinition = "TEXT")
    public String bodyHtml;

    @Column(name = "provider_message_id", length = 128)
    public String providerMessageId;

    @Column(name = "claimed_at")
    public Instant claimedAt;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt = Instant.now();

    public NotificationDelivery() {}

    public NotificationDelivery(AppUser user, String channel, String dedupKey, String status) {
        this.user = user;
        this.channel = channel;
        this.dedupKey = dedupKey;
        this.status = status;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public NotificationDelivery(AppUser user, String channel, String dedupKey, String recipientEmail,
                                String subject, String bodyHtml, String bodyText, String status) {
        this.user = user;
        this.channel = channel;
        this.dedupKey = dedupKey;
        this.recipientEmail = recipientEmail;
        this.subject = subject;
        this.bodyHtml = bodyHtml;
        this.bodyText = bodyText;
        this.status = status;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }
}
