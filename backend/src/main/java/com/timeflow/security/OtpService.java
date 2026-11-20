package com.timeflow.security;

import com.timeflow.email.EmailService;
import com.timeflow.email.TransactionalEmailService;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.OtpVerification;
import com.timeflow.entity.PasswordResetToken;
import com.timeflow.repository.OtpVerificationRepository;
import com.timeflow.repository.PasswordResetTokenRepository;
import com.timeflow.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class OtpService {

    private static final Logger log = LoggerFactory.getLogger(OtpService.class);

    public static final Duration OTP_EXPIRY = Duration.ofMinutes(10);
    public static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
    public static final int MAX_ATTEMPTS = 5;

    // Rate limiting: max 5 requests per 15 minutes per IP, max 3 per 15 minutes per email
    private static final int MAX_REQUESTS_PER_IP = 5;
    private static final int MAX_REQUESTS_PER_EMAIL = 3;
    private static final Duration RATE_LIMIT_WINDOW = Duration.ofMinutes(15);

    private final UserRepository userRepository;
    private final OtpVerificationRepository otpRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final String otpSecretKey;
    private final SecureRandom secureRandom = new SecureRandom();

    private final ConcurrentHashMap<String, Deque<Instant>> ipRequestLog = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Instant>> emailRequestLog = new ConcurrentHashMap<>();

    // Constructor for testing without Spring context
    public OtpService(
            UserRepository userRepository,
            OtpVerificationRepository otpRepository,
            PasswordResetTokenRepository tokenRepository,
            PasswordEncoder passwordEncoder,
            EmailService emailService) {
        this(userRepository, otpRepository, tokenRepository, passwordEncoder, emailService, "test-otp-secret-key-at-least-32-bytes");
    }

    @Autowired
    public OtpService(
            UserRepository userRepository,
            OtpVerificationRepository otpRepository,
            PasswordResetTokenRepository tokenRepository,
            PasswordEncoder passwordEncoder,
            @Autowired(required = false) EmailService emailService,
            @Value("${app.otp.secret:${app.jwt.secret:timeflow-default-otp-secret-key-at-least-32-bytes}}") String otpSecretKey) {
        this.userRepository = userRepository;
        this.otpRepository = otpRepository;
        this.tokenRepository = tokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
        this.otpSecretKey = (otpSecretKey != null && !otpSecretKey.isBlank())
                ? otpSecretKey.trim()
                : "timeflow-default-otp-secret-key-at-least-32-bytes";
    }

    // -------------------------------------------------------------------------
    // Registration OTP
    // -------------------------------------------------------------------------

    @Transactional
    public void requestRegistrationOtp(String email, String username, String clientIp) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email is required");
        }
        String normalizedEmail = email.trim().toLowerCase();
        String safeIp = clientIp != null && !clientIp.isBlank() ? clientIp.trim() : "unknown";

        verifyEmailDeliveryCapability();
        checkRateLimit(safeIp, normalizedEmail);

        Instant now = Instant.now();
        Optional<OtpVerification> existingOtp = otpRepository
                .findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(normalizedEmail, OtpVerification.Purpose.REGISTRATION);

        if (existingOtp.isPresent() && !existingOtp.get().isResendAllowed(now) && !existingOtp.get().isExpired(now) && !existingOtp.get().isVerified()) {
            long remainingSecs = Duration.between(now, existingOtp.get().resendAvailableAt).toSeconds();
            long wait = Math.max(1, remainingSecs);
            throw new IllegalArgumentException("Please wait " + wait + " second" + (wait == 1 ? "" : "s") + " before requesting a new code.");
        }

        // Invalidate previous OTPs for this email and purpose
        otpRepository.deleteByEmailIgnoreCaseAndPurpose(normalizedEmail, OtpVerification.Purpose.REGISTRATION);

        String otpCode = generateOtpCode();
        String hashedOtp = hashOtp(otpCode, normalizedEmail);

        Instant expiresAt = now.plus(OTP_EXPIRY);
        Instant resendAvailableAt = now.plus(RESEND_COOLDOWN);

        OtpVerification verification = new OtpVerification(
                normalizedEmail,
                OtpVerification.Purpose.REGISTRATION,
                hashedOtp,
                null,
                expiresAt,
                resendAvailableAt,
                MAX_ATTEMPTS
        );
        otpRepository.save(verification);

        if (emailService != null) {
            emailService.sendRegistrationOtpEmail(normalizedEmail, username, otpCode);
        }
    }

    @Transactional
    public void verifyRegistrationOtp(String email, String rawOtp) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email is required");
        }
        if (rawOtp == null || rawOtp.isBlank()) {
            throw new IllegalArgumentException("Verification code is required");
        }

        String normalizedEmail = email.trim().toLowerCase();
        String cleanOtp = rawOtp.trim();

        // Pessimistic lock to prevent race conditions during concurrent verification attempts
        List<OtpVerification> list = otpRepository.findTopForUpdate(normalizedEmail, OtpVerification.Purpose.REGISTRATION);
        if (list == null || list.isEmpty()) {
            throw new IllegalArgumentException("No verification code found. Please request a new code.");
        }
        OtpVerification otp = list.get(0);

        Instant now = Instant.now();

        if (otp.isVerified()) {
            throw new IllegalArgumentException("This verification code has already been used.");
        }

        if (otp.isExpired(now)) {
            throw new IllegalArgumentException("Verification code has expired. Please request a new code.");
        }

        if (otp.hasExceededAttempts()) {
            throw new IllegalArgumentException("Maximum verification attempts exceeded. Please request a new code.");
        }

        String candidateHash = hashOtp(cleanOtp, normalizedEmail);
        boolean matches = MessageDigest.isEqual(
                candidateHash.getBytes(StandardCharsets.UTF_8),
                otp.otpHash.getBytes(StandardCharsets.UTF_8)
        );

        if (!matches) {
            otp.attempts++;
            otpRepository.save(otp);
            int remaining = otp.maxAttempts - otp.attempts;
            if (remaining <= 0) {
                throw new IllegalArgumentException("Maximum verification attempts exceeded. Please request a new code.");
            }
            throw new IllegalArgumentException("Invalid verification code. " + remaining + " attempt" + (remaining == 1 ? "" : "s") + " remaining.");
        }

        otp.verifiedAt = now;
        otpRepository.save(otp);
    }

    // -------------------------------------------------------------------------
    // Password Recovery OTP
    // -------------------------------------------------------------------------

    @Transactional
    public void requestPasswordResetOtp(String email, String clientIp) {
        if (email == null || email.isBlank()) {
            return;
        }

        String normalizedEmail = email.trim().toLowerCase();
        String safeIp = clientIp != null && !clientIp.isBlank() ? clientIp.trim() : "unknown";

        verifyEmailDeliveryCapability();
        checkRateLimit(safeIp, normalizedEmail);

        Instant now = Instant.now();
        Optional<OtpVerification> existingOtp = otpRepository
                .findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(normalizedEmail, OtpVerification.Purpose.PASSWORD_RESET);

        if (existingOtp.isPresent() && !existingOtp.get().isResendAllowed(now) && !existingOtp.get().isExpired(now) && !existingOtp.get().isVerified()) {
            long remainingSecs = Duration.between(now, existingOtp.get().resendAvailableAt).toSeconds();
            long wait = Math.max(1, remainingSecs);
            throw new IllegalArgumentException("Please wait " + wait + " second" + (wait == 1 ? "" : "s") + " before requesting a new code.");
        }

        Optional<AppUser> userOpt = userRepository.findByEmailIgnoreCase(normalizedEmail);
        if (userOpt.isEmpty()) {
            // Constant-time generic return to prevent account enumeration
            return;
        }

        AppUser user = userOpt.get();
        if (user.isBlocked(now)) {
            // Blocked accounts do not receive password reset OTPs
            return;
        }

        // Invalidate previous OTPs for this email and purpose
        otpRepository.deleteByEmailIgnoreCaseAndPurpose(normalizedEmail, OtpVerification.Purpose.PASSWORD_RESET);

        String otpCode = generateOtpCode();
        String hashedOtp = hashOtp(otpCode, normalizedEmail);

        Instant expiresAt = now.plus(OTP_EXPIRY);
        Instant resendAvailableAt = now.plus(RESEND_COOLDOWN);

        OtpVerification verification = new OtpVerification(
                normalizedEmail,
                OtpVerification.Purpose.PASSWORD_RESET,
                hashedOtp,
                null,
                expiresAt,
                resendAvailableAt,
                MAX_ATTEMPTS
        );
        otpRepository.save(verification);

        if (emailService != null) {
            emailService.sendPasswordResetOtpEmail(user.email, user.username, otpCode);
        }
    }

    @Transactional
    public String verifyPasswordResetOtp(String email, String rawOtp) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email is required");
        }
        if (rawOtp == null || rawOtp.isBlank()) {
            throw new IllegalArgumentException("Verification code is required");
        }

        String normalizedEmail = email.trim().toLowerCase();
        String cleanOtp = rawOtp.trim();

        // Pessimistic lock to prevent race conditions during concurrent verification attempts
        List<OtpVerification> list = otpRepository.findTopForUpdate(normalizedEmail, OtpVerification.Purpose.PASSWORD_RESET);
        if (list == null || list.isEmpty()) {
            throw new IllegalArgumentException("No verification code found. Please request a new code.");
        }
        OtpVerification otp = list.get(0);

        Instant now = Instant.now();

        if (otp.isVerified()) {
            throw new IllegalArgumentException("This verification code has already been used.");
        }

        if (otp.isExpired(now)) {
            throw new IllegalArgumentException("Verification code has expired. Please request a new code.");
        }

        if (otp.hasExceededAttempts()) {
            throw new IllegalArgumentException("Maximum verification attempts exceeded. Please request a new code.");
        }

        String candidateHash = hashOtp(cleanOtp, normalizedEmail);
        boolean matches = MessageDigest.isEqual(
                candidateHash.getBytes(StandardCharsets.UTF_8),
                otp.otpHash.getBytes(StandardCharsets.UTF_8)
        );

        if (!matches) {
            otp.attempts++;
            otpRepository.save(otp);
            int remaining = otp.maxAttempts - otp.attempts;
            if (remaining <= 0) {
                throw new IllegalArgumentException("Maximum verification attempts exceeded. Please request a new code.");
            }
            throw new IllegalArgumentException("Invalid verification code. " + remaining + " attempt" + (remaining == 1 ? "" : "s") + " remaining.");
        }

        otp.verifiedAt = now;
        otpRepository.save(otp);

        AppUser user = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("User account not found"));

        if (user.isBlocked(now)) {
            throw new IllegalArgumentException("This account is currently blocked or disabled.");
        }

        // Delete any existing reset tokens for this user
        tokenRepository.deleteByUserId(user.id);

        // Generate a 32-byte secure random reset token (64 hex characters) valid for 15 minutes
        byte[] randomBytes = new byte[32];
        secureRandom.nextBytes(randomBytes);
        String rawToken = HexFormat.of().formatHex(randomBytes);
        String hashedToken = hashToken(rawToken);

        PasswordResetToken resetToken = new PasswordResetToken(user.id, hashedToken, now.plus(Duration.ofMinutes(15)));
        tokenRepository.save(resetToken);

        return rawToken;
    }

    // -------------------------------------------------------------------------
    // Utilities & Security
    // -------------------------------------------------------------------------

    private void verifyEmailDeliveryCapability() {
        if (emailService instanceof TransactionalEmailService tes) {
            if (tes.isProduction() && !tes.isConfigured()) {
                throw new IllegalStateException("Email delivery service is currently unconfigured in this production environment. Please configure RESEND_API_KEY.");
            }
        }
    }

    private void checkRateLimit(String clientIp, String normalizedEmail) {
        Instant now = Instant.now();
        Instant cutoff = now.minus(RATE_LIMIT_WINDOW);

        if (!"unknown".equals(clientIp)) {
            ipRequestLog.compute(clientIp, (k, timestamps) -> {
                if (timestamps == null) timestamps = new ArrayDeque<>();
                while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                    timestamps.pollFirst();
                }
                if (timestamps.size() >= MAX_REQUESTS_PER_IP) {
                    throw new PasswordResetRateLimitException("Too many verification code requests from this IP. Please wait a few minutes before trying again.");
                }
                timestamps.addLast(now);
                return timestamps;
            });
        }

        emailRequestLog.compute(normalizedEmail, (k, timestamps) -> {
            if (timestamps == null) timestamps = new ArrayDeque<>();
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= MAX_REQUESTS_PER_EMAIL) {
                throw new PasswordResetRateLimitException("Too many verification code requests for this email. Please wait a few minutes before trying again.");
            }
            timestamps.addLast(now);
            return timestamps;
        });
    }

    private String generateOtpCode() {
        int code = 100000 + secureRandom.nextInt(900000);
        return String.valueOf(code);
    }

    public String hashOtp(String rawOtp, String email) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            byte[] keyBytes = otpSecretKey.getBytes(StandardCharsets.UTF_8);
            SecretKeySpec secretKeySpec = new SecretKeySpec(keyBytes, "HmacSHA256");
            mac.init(secretKeySpec);
            String payload = (email != null ? email.trim().toLowerCase() : "") + ":" + rawOtp.trim();
            byte[] hmac = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hmac);
        } catch (Exception e) {
            throw new RuntimeException("HMAC-SHA256 hashing failed", e);
        }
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
