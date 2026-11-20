package com.timeflow.security;

import com.timeflow.email.EmailDeliveryException;
import com.timeflow.email.EmailService;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.OtpVerification;
import com.timeflow.entity.PasswordResetToken;
import com.timeflow.repository.OtpVerificationRepository;
import com.timeflow.repository.PasswordResetTokenRepository;
import com.timeflow.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OtpServiceTest {

    private UserRepository userRepository;
    private OtpVerificationRepository otpRepository;
    private PasswordResetTokenRepository tokenRepository;
    private PasswordEncoder passwordEncoder;
    private EmailService emailService;
    private OtpService otpService;

    @BeforeEach
    void setup() {
        userRepository = mock(UserRepository.class);
        otpRepository = mock(OtpVerificationRepository.class);
        tokenRepository = mock(PasswordResetTokenRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        emailService = mock(EmailService.class);
        otpService = new OtpService(userRepository, otpRepository, tokenRepository, passwordEncoder, emailService);
    }

    // =========================================================================
    // Registration OTP Tests
    // =========================================================================

    @Test
    void requestRegistrationOtp_generatesHashedOtpAndSendsEmail() {
        when(otpRepository.findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(any(), any()))
                .thenReturn(Optional.empty());

        otpService.requestRegistrationOtp("test@example.com", "testuser", "192.168.1.10");

        verify(otpRepository).deleteByEmailIgnoreCaseAndPurpose("test@example.com", OtpVerification.Purpose.REGISTRATION);

        ArgumentCaptor<OtpVerification> captor = ArgumentCaptor.forClass(OtpVerification.class);
        verify(otpRepository).save(captor.capture());

        OtpVerification saved = captor.getValue();
        assertEquals("test@example.com", saved.email);
        assertEquals(OtpVerification.Purpose.REGISTRATION, saved.purpose);
        assertNotNull(saved.otpHash);
        assertEquals(64, saved.otpHash.length()); // SHA-256 hash length
        assertTrue(saved.expiresAt.isAfter(Instant.now()));
        assertTrue(saved.resendAvailableAt.isAfter(Instant.now()));
        assertEquals(5, saved.maxAttempts);
        assertEquals(0, saved.attempts);

        verify(emailService).sendRegistrationOtpEmail(eq("test@example.com"), eq("testuser"), anyString());
    }

    @Test
    void requestRegistrationOtp_cooldownPreventsImmediateResend() {
        Instant now = Instant.now();
        OtpVerification recentOtp = new OtpVerification(
                "cooldown@example.com",
                OtpVerification.Purpose.REGISTRATION,
                "somehash",
                null,
                now.plusSeconds(600),
                now.plusSeconds(45), // 45 seconds remaining in cooldown
                5
        );

        when(otpRepository.findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc("cooldown@example.com", OtpVerification.Purpose.REGISTRATION))
                .thenReturn(Optional.of(recentOtp));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                otpService.requestRegistrationOtp("cooldown@example.com", "user", "10.0.0.1")
        );

        assertTrue(ex.getMessage().contains("Please wait"));
        verify(emailService, never()).sendRegistrationOtpEmail(any(), any(), any());
    }

    @Test
    void requestRegistrationOtp_allowsResendAfterCooldownExpires() {
        Instant now = Instant.now();
        OtpVerification expiredCooldownOtp = new OtpVerification(
                "resend@example.com",
                OtpVerification.Purpose.REGISTRATION,
                "somehash",
                null,
                now.plusSeconds(500),
                now.minusSeconds(10), // Cooldown passed
                5
        );

        when(otpRepository.findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc("resend@example.com", OtpVerification.Purpose.REGISTRATION))
                .thenReturn(Optional.of(expiredCooldownOtp));

        assertDoesNotThrow(() ->
                otpService.requestRegistrationOtp("resend@example.com", "user", "10.0.0.2")
        );

        verify(emailService).sendRegistrationOtpEmail(eq("resend@example.com"), eq("user"), anyString());
    }

    @Test
    void requestRegistrationOtp_emailFailureThrowsEmailDeliveryExceptionAndCleansUpOtp() {
        when(emailService.sendRegistrationOtpEmail(anyString(), anyString(), anyString()))
                .thenReturn(EmailService.EmailSendResult.failure("Resend HTTP 403: restricted", 403));

        EmailDeliveryException ex = assertThrows(EmailDeliveryException.class, () ->
                otpService.requestRegistrationOtp("fail@example.com", "user", "10.0.0.9")
        );

        assertEquals(403, ex.getStatusCode());
        assertTrue(ex.getUserMessage().contains("Email delivery restricted"));
        // Verification record is saved and then deleted upon delivery failure
        verify(otpRepository).delete(any(OtpVerification.class));
    }

    @Test
    void verifyRegistrationOtp_validOtpMarksVerified() {
        String rawOtp = "123456";
        String email = "verify@example.com";
        String hashedOtp = otpService.hashOtp(rawOtp, email);
        Instant now = Instant.now();

        OtpVerification otp = new OtpVerification(
                email,
                OtpVerification.Purpose.REGISTRATION,
                hashedOtp,
                null,
                now.plusSeconds(600),
                now.plusSeconds(60),
                5
        );

        when(otpRepository.findTopForUpdate(email, OtpVerification.Purpose.REGISTRATION))
                .thenReturn(java.util.List.of(otp));

        otpService.verifyRegistrationOtp(email, rawOtp);

        assertNotNull(otp.verifiedAt);
        verify(otpRepository).save(otp);
    }

    @Test
    void verifyRegistrationOtp_incorrectOtpIncrementsAttemptsAndRejects() {
        String correctOtp = "123456";
        String email = "wrong@example.com";
        String hashedOtp = otpService.hashOtp(correctOtp, email);
        Instant now = Instant.now();

        OtpVerification otp = new OtpVerification(
                email,
                OtpVerification.Purpose.REGISTRATION,
                hashedOtp,
                null,
                now.plusSeconds(600),
                now.plusSeconds(60),
                5
        );

        when(otpRepository.findTopForUpdate(email, OtpVerification.Purpose.REGISTRATION))
                .thenReturn(java.util.List.of(otp));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                otpService.verifyRegistrationOtp(email, "999999")
        );

        assertEquals(1, otp.attempts);
        assertTrue(ex.getMessage().contains("Invalid verification code"));
        assertTrue(ex.getMessage().contains("4 attempts remaining"));
        assertNull(otp.verifiedAt);
        verify(otpRepository).save(otp);
    }

    @Test
    void verifyRegistrationOtp_tooManyAttemptsLocksOtp() {
        String correctOtp = "123456";
        String email = "locked@example.com";
        String hashedOtp = otpService.hashOtp(correctOtp, email);
        Instant now = Instant.now();

        OtpVerification otp = new OtpVerification(
                email,
                OtpVerification.Purpose.REGISTRATION,
                hashedOtp,
                null,
                now.plusSeconds(600),
                now.plusSeconds(60),
                5
        );
        otp.attempts = 5; // Max reached

        when(otpRepository.findTopForUpdate(email, OtpVerification.Purpose.REGISTRATION))
                .thenReturn(java.util.List.of(otp));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                otpService.verifyRegistrationOtp(email, correctOtp)
        );

        assertTrue(ex.getMessage().contains("Maximum verification attempts exceeded"));
    }

    @Test
    void verifyRegistrationOtp_expiredOtpRejects() {
        String correctOtp = "123456";
        String email = "expired@example.com";
        String hashedOtp = otpService.hashOtp(correctOtp, email);
        Instant past = Instant.now().minusSeconds(100);

        OtpVerification otp = new OtpVerification(
                email,
                OtpVerification.Purpose.REGISTRATION,
                hashedOtp,
                null,
                past, // expired
                past.plusSeconds(60),
                5
        );

        when(otpRepository.findTopForUpdate(email, OtpVerification.Purpose.REGISTRATION))
                .thenReturn(java.util.List.of(otp));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                otpService.verifyRegistrationOtp(email, correctOtp)
        );

        assertTrue(ex.getMessage().contains("expired"));
    }

    @Test
    void verifyRegistrationOtp_alreadyUsedOtpRejects() {
        String correctOtp = "123456";
        String email = "reused@example.com";
        String hashedOtp = otpService.hashOtp(correctOtp, email);
        Instant now = Instant.now();

        OtpVerification otp = new OtpVerification(
                email,
                OtpVerification.Purpose.REGISTRATION,
                hashedOtp,
                null,
                now.plusSeconds(600),
                now.plusSeconds(60),
                5
        );
        otp.verifiedAt = now.minusSeconds(30); // already used

        when(otpRepository.findTopForUpdate(email, OtpVerification.Purpose.REGISTRATION))
                .thenReturn(java.util.List.of(otp));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                otpService.verifyRegistrationOtp(email, correctOtp)
        );

        assertTrue(ex.getMessage().contains("already been used"));
    }

    // =========================================================================
    // Password Reset OTP Tests
    // =========================================================================

    @Test
    void requestPasswordResetOtp_registeredUserGeneratesOtp() {
        AppUser user = new AppUser("user@example.com", "user", "hash");
        user.id = UUID.randomUUID();

        when(userRepository.findByEmailIgnoreCase("user@example.com")).thenReturn(Optional.of(user));
        when(otpRepository.findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(any(), any()))
                .thenReturn(Optional.empty());

        otpService.requestPasswordResetOtp("user@example.com", "127.0.0.1");

        verify(otpRepository).deleteByEmailIgnoreCaseAndPurpose("user@example.com", OtpVerification.Purpose.PASSWORD_RESET);
        verify(emailService).sendPasswordResetOtpEmail(eq("user@example.com"), eq("user"), anyString());
    }

    @Test
    void requestPasswordResetOtp_unregisteredUserDoesNotThrowOrSend() {
        when(userRepository.findByEmailIgnoreCase("unknown@example.com")).thenReturn(Optional.empty());

        assertDoesNotThrow(() ->
                otpService.requestPasswordResetOtp("unknown@example.com", "127.0.0.1")
        );

        verify(otpRepository, never()).save(any());
        verify(emailService, never()).sendPasswordResetOtpEmail(any(), any(), any());
    }

    @Test
    void verifyPasswordResetOtp_validOtpGeneratesResetToken() {
        String rawOtp = "654321";
        String email = "reset@example.com";
        String hashedOtp = otpService.hashOtp(rawOtp, email);
        Instant now = Instant.now();

        AppUser user = new AppUser(email, "resetuser", "hash");
        user.id = UUID.randomUUID();

        OtpVerification otp = new OtpVerification(
                email,
                OtpVerification.Purpose.PASSWORD_RESET,
                hashedOtp,
                null,
                now.plusSeconds(600),
                now.plusSeconds(60),
                5
        );

        when(otpRepository.findTopForUpdate(email, OtpVerification.Purpose.PASSWORD_RESET))
                .thenReturn(java.util.List.of(otp));
        when(userRepository.findByEmailIgnoreCase(email)).thenReturn(Optional.of(user));

        String resetToken = otpService.verifyPasswordResetOtp(email, rawOtp);

        assertNotNull(resetToken);
        assertEquals(64, resetToken.length()); // 32 bytes hex = 64 characters
        assertNotNull(otp.verifiedAt);
        verify(otpRepository).save(otp);
        verify(tokenRepository).deleteByUserId(user.id);
        verify(tokenRepository).save(any(PasswordResetToken.class));
    }

    @Test
    void hashOtp_usesHmacWithServerSecretAndEmailSalting() {
        String otp = "123456";
        String hash1 = otpService.hashOtp(otp, "user1@example.com");
        String hash2 = otpService.hashOtp(otp, "user2@example.com");
        String hashSameAgain = otpService.hashOtp(otp, "user1@example.com");

        assertNotNull(hash1);
        assertEquals(64, hash1.length());
        assertEquals(hash1, hashSameAgain);
        assertNotEquals(hash1, hash2, "Different emails must produce distinct hashes for the same OTP (salting)");

        OtpService differentSecretService = new OtpService(
                userRepository, otpRepository, tokenRepository, passwordEncoder, emailService, "a-completely-different-otp-secret-key-32b"
        );
        String hashDifferentSecret = differentSecretService.hashOtp(otp, "user1@example.com");
        assertNotEquals(hash1, hashDifferentSecret, "Different server secrets must produce distinct hashes (HMAC defense)");
    }
}
