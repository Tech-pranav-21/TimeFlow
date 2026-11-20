package com.timeflow.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "push_subscriptions", uniqueConstraints = {
    @UniqueConstraint(name = "uq_push_endpoint", columnNames = {"endpoint"})
})
public class PushSubscription {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    public AppUser user;

    @Column(nullable = false, length = 1024)
    public String endpoint;

    @Column(nullable = false, length = 255)
    public String p256dh;

    @Column(nullable = false, length = 255)
    public String auth;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt = Instant.now();

    public PushSubscription() {}

    public PushSubscription(AppUser user, String endpoint, String p256dh, String auth) {
        this.user = user;
        this.endpoint = endpoint;
        this.p256dh = p256dh;
        this.auth = auth;
        this.createdAt = Instant.now();
    }
}
