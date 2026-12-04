package com.timeflow.security;

import com.timeflow.repository.OtpVerificationRepository;
import com.timeflow.repository.PasswordResetTokenRepository;
import com.timeflow.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class OtpServiceSecretTest {

    @Test
    void rejectsMissingOrShortOtpSecret() {
        assertThrows(IllegalArgumentException.class, () -> serviceWithSecret(""));
        assertThrows(IllegalArgumentException.class, () -> serviceWithSecret("too-short"));
    }

    @Test
    void acceptsSecurelySizedOtpSecret() {
        assertDoesNotThrow(() -> serviceWithSecret("0123456789abcdef0123456789abcdef"));
    }

    private static OtpService serviceWithSecret(String secret) {
        return new OtpService(mock(UserRepository.class), mock(OtpVerificationRepository.class),
                mock(PasswordResetTokenRepository.class), new BCryptPasswordEncoder(), null, secret);
    }
}
