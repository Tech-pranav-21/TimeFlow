package com.timeflow.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "otp_verifications")
public class OtpVerification {

    public enum Purpose {
        REGISTRATION,
        PASSWORD_RESET
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(nullable = false, length = 254)
    public String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    public Purpose purpose;

    @Column(name = "otp_hash", nullable = false, length = 64)
    public String otpHash;

    @Column(name = "metadata", columnDefinition = "TEXT")
    public String metadata;

    @Column(name = "expires_at", nullable = false)
    public Instant expiresAt;

    @Column(name = "resend_available_at", nullable = false)
    public Instant resendAvailableAt;

    @Column(nullable = false)
    public int attempts = 0;

    @Column(name = "max_attempts", nullable = false)
    public int maxAttempts = 5;

    @Column(name = "verified_at")
    public Instant verifiedAt;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt = Instant.now();

    public OtpVerification() {}

    public OtpVerification(
            String email,
            Purpose purpose,
            String otpHash,
            String metadata,
            Instant expiresAt,
            Instant resendAvailableAt,
            int maxAttempts) {
        this.email = email;
        this.purpose = purpose;
        this.otpHash = otpHash;
        this.metadata = metadata;
        this.expiresAt = expiresAt;
        this.resendAvailableAt = resendAvailableAt;
        this.maxAttempts = maxAttempts;
        this.attempts = 0;
        this.createdAt = Instant.now();
    }

    public boolean isExpired(Instant now) {
        return expiresAt.isBefore(now);
    }

    public boolean isVerified() {
        return verifiedAt != null;
    }

    public boolean hasExceededAttempts() {
        return attempts >= maxAttempts;
    }

    public boolean isResendAllowed(Instant now) {
        return resendAvailableAt.isBefore(now) || resendAvailableAt.equals(now);
    }
}
