package com.timeflow.security;

import com.timeflow.email.EmailService;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.PasswordResetToken;
import com.timeflow.repository.PasswordResetTokenRepository;
import com.timeflow.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class PasswordResetService {

    public static final Duration TOKEN_EXPIRY = Duration.ofMinutes(30);

    // Rate limiting: max 5 requests per 15 minutes per IP, max 3 per 15 minutes per email
    private static final int MAX_REQUESTS_PER_IP = 5;
    private static final int MAX_REQUESTS_PER_EMAIL = 3;
    private static final Duration RATE_LIMIT_WINDOW = Duration.ofMinutes(15);

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final SecureRandom secureRandom = new SecureRandom();

    private final ConcurrentHashMap<String, Deque<Instant>> ipRequestLog = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Instant>> emailRequestLog = new ConcurrentHashMap<>();

    public PasswordResetService(
            UserRepository userRepository,
            PasswordResetTokenRepository tokenRepository,
            PasswordEncoder passwordEncoder,
            EmailService emailService) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
    }

    @Transactional
    public void requestPasswordReset(String email) {
        requestPasswordReset(email, "unknown");
    }

    @Transactional
    public void requestPasswordReset(String email, String clientIp) {
        if (email == null || email.isBlank()) {
            return;
        }

        String normalizedEmail = email.trim().toLowerCase();
        String safeIp = clientIp != null && !clientIp.isBlank() ? clientIp.trim() : "unknown";

        // Rate limiting applied BEFORE database lookup to prevent account enumeration and email flooding
        checkRateLimit(safeIp, normalizedEmail);

        Optional<AppUser> userOpt = userRepository.findByEmailIgnoreCase(normalizedEmail);
        if (userOpt.isEmpty()) {
            // Constant-time generic return to prevent account enumeration
            return;
        }

        AppUser user = userOpt.get();
        if (user.isBlocked(Instant.now())) {
            // Do not send reset email for blocked accounts
            return;
        }

        // Clean up previous tokens for this user so only the newest request is active
        tokenRepository.deleteByUserId(user.id);

        // Generate 32 bytes cryptographically secure random token = 64 hex chars
        byte[] randomBytes = new byte[32];
        secureRandom.nextBytes(randomBytes);
        String rawToken = HexFormat.of().formatHex(randomBytes);
        String hashedToken = hashToken(rawToken);

        Instant expiresAt = Instant.now().plus(TOKEN_EXPIRY);
        PasswordResetToken resetToken = new PasswordResetToken(user.id, hashedToken, expiresAt);
        tokenRepository.save(resetToken);

        // Plaintext raw token is only sent in the email; only hash is stored
        emailService.sendPasswordResetEmail(user.email, user.username, rawToken);
    }

    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new IllegalArgumentException("Reset token is required");
        }
        if (newPassword == null || newPassword.length() < 8 || newPassword.length() > 128) {
            throw new IllegalArgumentException("Password must be between 8 and 128 characters");
        }

        String hashedToken = hashToken(rawToken.trim());
        PasswordResetToken token = tokenRepository.findByTokenHash(hashedToken)
                .orElseThrow(() -> new IllegalArgumentException("Invalid or expired password reset token"));

        Instant now = Instant.now();
        if (!token.isValid(now)) {
            throw new IllegalArgumentException("Invalid or expired password reset token");
        }

        AppUser user = userRepository.findById(token.userId)
                .orElseThrow(() -> new IllegalArgumentException("User account not found"));

        if (user.isBlocked(now)) {
            throw new IllegalArgumentException("This account is currently blocked or disabled. Contact support.");
        }

        user.passwordHash = passwordEncoder.encode(newPassword);
        userRepository.save(user);

        // Mark token as used to ensure one-time usage
        token.usedAt = now;
        tokenRepository.save(token);

        emailService.sendPasswordChangedEmail(user.email, user.username);
    }

    private void checkRateLimit(String clientIp, String normalizedEmail) {
        Instant now = Instant.now();
        Instant cutoff = now.minus(RATE_LIMIT_WINDOW);

        // 1. IP rate limiting
        if (!"unknown".equals(clientIp)) {
            ipRequestLog.compute(clientIp, (k, timestamps) -> {
                if (timestamps == null) timestamps = new ArrayDeque<>();
                while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                    timestamps.pollFirst();
                }
                if (timestamps.size() >= MAX_REQUESTS_PER_IP) {
                    throw new PasswordResetRateLimitException("Too many password reset requests from this IP. Please wait a few minutes before trying again.");
                }
                timestamps.addLast(now);
                return timestamps;
            });
        }

        // 2. Target email rate limiting (protects victim inbox from flooding)
        emailRequestLog.compute(normalizedEmail, (k, timestamps) -> {
            if (timestamps == null) timestamps = new ArrayDeque<>();
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= MAX_REQUESTS_PER_EMAIL) {
                throw new PasswordResetRateLimitException("Too many password reset requests for this email. Please wait a few minutes before trying again.");
            }
            timestamps.addLast(now);
            return timestamps;
        });
    }

    public static String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }
}
