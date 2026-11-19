package com.timeflow.security;

import com.timeflow.email.EmailService;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.PasswordResetToken;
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

class PasswordResetServiceTest {

    private UserRepository userRepository;
    private PasswordResetTokenRepository tokenRepository;
    private PasswordEncoder passwordEncoder;
    private EmailService emailService;
    private PasswordResetService service;

    @BeforeEach
    void setup() {
        userRepository = mock(UserRepository.class);
        tokenRepository = mock(PasswordResetTokenRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        emailService = mock(EmailService.class);
        service = new PasswordResetService(userRepository, tokenRepository, passwordEncoder, emailService);
    }

    @Test
    void requestPasswordReset_generatesHashedTokenAndSendsEmail() {
        AppUser user = new AppUser("alice@example.com", "alice", "old-hash");
        user.id = UUID.randomUUID();

        when(userRepository.findByEmailIgnoreCase("alice@example.com")).thenReturn(Optional.of(user));

        service.requestPasswordReset("alice@example.com", "192.168.1.1");

        verify(tokenRepository).deleteByUserId(user.id);
        ArgumentCaptor<PasswordResetToken> tokenCaptor = ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(tokenRepository).save(tokenCaptor.capture());

        PasswordResetToken savedToken = tokenCaptor.getValue();
        assertEquals(user.id, savedToken.userId);
        assertNotNull(savedToken.tokenHash);
        assertEquals(64, savedToken.tokenHash.length()); // SHA-256 hex is 64 chars
        assertTrue(savedToken.expiresAt.isAfter(Instant.now()));

        verify(emailService).sendPasswordResetEmail(eq("alice@example.com"), eq("alice"), anyString());
    }

    @Test
    void requestPasswordReset_unregisteredEmailDoesNotThrowOrSend() {
        when(userRepository.findByEmailIgnoreCase("unknown@example.com")).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> service.requestPasswordReset("unknown@example.com", "192.168.1.2"));

        verify(tokenRepository, never()).save(any());
        verify(emailService, never()).sendPasswordResetEmail(any(), any(), any());
    }

    @Test
    void requestPasswordReset_rateLimitsByEmailToPreventFlooding() {
        when(userRepository.findByEmailIgnoreCase(any())).thenReturn(Optional.empty());

        // 3 requests allowed within window for the same email
        service.requestPasswordReset("flood-target@example.com", "10.0.0.1");
        service.requestPasswordReset("flood-target@example.com", "10.0.0.2");
        service.requestPasswordReset("flood-target@example.com", "10.0.0.3");

        // 4th request throws PasswordResetRateLimitException
        PasswordResetRateLimitException ex = assertThrows(PasswordResetRateLimitException.class, () ->
                service.requestPasswordReset("flood-target@example.com", "10.0.0.4")
        );
        assertTrue(ex.getMessage().contains("Too many password reset requests for this email"));
    }

    @Test
    void requestPasswordReset_rateLimitsByIp() {
        when(userRepository.findByEmailIgnoreCase(any())).thenReturn(Optional.empty());

        // 5 requests from same IP allowed
        for (int i = 1; i <= 5; i++) {
            service.requestPasswordReset("user" + i + "@example.com", "198.51.100.5");
        }

        // 6th request from same IP throws
        PasswordResetRateLimitException ex = assertThrows(PasswordResetRateLimitException.class, () ->
                service.requestPasswordReset("user6@example.com", "198.51.100.5")
        );
        assertTrue(ex.getMessage().contains("Too many password reset requests from this IP"));
    }

    @Test
    void resetPassword_updatesPasswordAndMarksTokenUsed() {
        UUID userId = UUID.randomUUID();
        AppUser user = new AppUser("bob@example.com", "bob", "old-hash");
        user.id = userId;

        String rawToken = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        String hashedToken = PasswordResetService.hashToken(rawToken);

        PasswordResetToken token = new PasswordResetToken(userId, hashedToken, Instant.now().plusSeconds(1800));

        when(tokenRepository.findByTokenHash(hashedToken)).thenReturn(Optional.of(token));
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(passwordEncoder.encode("new-secret-password")).thenReturn("new-hash");

        service.resetPassword(rawToken, "new-secret-password");

        assertEquals("new-hash", user.passwordHash);
        assertNotNull(token.usedAt);
        verify(userRepository).save(user);
        verify(tokenRepository).save(token);
        verify(emailService).sendPasswordChangedEmail("bob@example.com", "bob");
    }

    @Test
    void resetPassword_rejectsExpiredToken() {
        UUID userId = UUID.randomUUID();
        String rawToken = "expired-token-12345";
        String hashed = PasswordResetService.hashToken(rawToken);

        // Expired in the past
        PasswordResetToken token = new PasswordResetToken(userId, hashed, Instant.now().minusSeconds(60));

        when(tokenRepository.findByTokenHash(hashed)).thenReturn(Optional.of(token));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                service.resetPassword(rawToken, "new-password-123")
        );
        assertTrue(ex.getMessage().contains("expired"));
    }

    @Test
    void resetPassword_rejectsAlreadyUsedToken() {
        UUID userId = UUID.randomUUID();
        String rawToken = "already-used-token";
        String hashed = PasswordResetService.hashToken(rawToken);

        PasswordResetToken token = new PasswordResetToken(userId, hashed, Instant.now().plusSeconds(1800));
        token.usedAt = Instant.now().minusSeconds(300);

        when(tokenRepository.findByTokenHash(hashed)).thenReturn(Optional.of(token));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                service.resetPassword(rawToken, "new-password-123")
        );
        assertTrue(ex.getMessage().contains("expired"));
    }
}
