package com.timeflow.email;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TransactionalEmailServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void unconfiguredService_runsInMockModeWithoutFailing() {
        TransactionalEmailService service = new TransactionalEmailService(
                "", // empty API key
                "TimeFlow <noreply@timeflow.app>",
                "https://time-flow-jade.vercel.app",
                mapper
        );

        assertFalse(service.isConfigured());

        // None of these should throw in mock mode
        assertDoesNotThrow(() -> service.sendWelcomeEmail("user@example.com", "User"));
        assertDoesNotThrow(() -> service.sendPasswordResetEmail("user@example.com", "User", "raw-token-123"));
        assertDoesNotThrow(() -> service.sendPasswordChangedEmail("user@example.com", "User"));
        assertDoesNotThrow(() -> service.sendFeedbackConfirmationEmail("user@example.com", "User", "12345678-1234", "BUG_REPORT", "Bug title"));
        assertDoesNotThrow(() -> service.sendSecurityAlertEmail("user@example.com", "User", "Account locked"));
    }

    @Test
    void configuredService_reportsConfigured() {
        TransactionalEmailService service = new TransactionalEmailService(
                "re_test_dummy_key_12345",
                "TimeFlow <noreply@timeflow.app>",
                "https://time-flow-jade.vercel.app",
                mapper
        );

        assertTrue(service.isConfigured());
        assertFalse(service.isProduction());
    }

    @Test
    void productionEnvironment_detectedAndFlagged() {
        Environment env = mock(Environment.class);
        when(env.acceptsProfiles(any(Profiles.class))).thenReturn(true);

        TransactionalEmailService service = new TransactionalEmailService(
                "",
                "TimeFlow <noreply@timeflow.app>",
                "https://time-flow-jade.vercel.app",
                mapper,
                env
        );

        assertTrue(service.isProduction());
        assertFalse(service.isConfigured());
    }
}
