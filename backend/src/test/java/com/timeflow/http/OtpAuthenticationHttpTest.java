package com.timeflow.http;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AuthController;
import com.timeflow.controller.HealthController;
import com.timeflow.controller.TaskController;
import com.timeflow.email.EmailService;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.*;
import com.timeflow.security.JwtAuthenticationFilter;
import com.timeflow.security.JwtService;
import com.timeflow.security.OtpService;
import com.timeflow.security.PasswordResetService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {TaskController.class, AuthController.class, HealthController.class})
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=http-test-jwt-secret-value-0123456789ABCDEF",
        "app.jwt.expiry-minutes=60"
})
class OtpAuthenticationHttpTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtService jwtService;

    @Autowired
    PasswordEncoder passwordEncoder;

    @MockBean
    UserRepository users;

    @MockBean
    TaskRepository tasks;

    @MockBean
    CategoryRepository categories;

    @MockBean
    RoadmapTopicRepository topics;

    @MockBean
    LearningAreaRepository areas;

    @MockBean
    OtpService otpService;

    @MockBean
    PasswordResetService passwordResetService;

    @MockBean
    EmailService emailService;

    // -------------------------------------------------------------------------
    // Registration OTP Flow
    // -------------------------------------------------------------------------

    @Test
    void requestRegistrationOtp_createsUnverifiedUserAndDispatchesOtp() throws Exception {
        when(users.findByEmailIgnoreCase("new@example.com")).thenReturn(Optional.empty());
        when(users.findByUsernameIgnoreCase("newuser")).thenReturn(Optional.empty());

        AppUser savedUser = new AppUser("new@example.com", "newuser", "hash", false);
        savedUser.id = UUID.randomUUID();
        when(users.save(any(AppUser.class))).thenReturn(savedUser);

        mvc.perform(post("/api/auth/register/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@example.com\",\"username\":\"newuser\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Verification code sent to your email."))
                .andExpect(jsonPath("$.email").value("new@example.com"))
                .andExpect(jsonPath("$.cooldownSeconds").value(60));

        verify(otpService).requestRegistrationOtp(eq("new@example.com"), eq("newuser"), any());
        verify(users).save(argThat(u -> !u.emailVerified && "new@example.com".equals(u.email)));
    }

    @Test
    void legacySignupEndpoint_doesNotBypassOtpAndSendsVerificationCode() throws Exception {
        when(users.findByEmailIgnoreCase("legacy@example.com")).thenReturn(Optional.empty());
        when(users.findByUsernameIgnoreCase("legacyuser")).thenReturn(Optional.empty());

        AppUser savedUser = new AppUser("legacy@example.com", "legacyuser", "hash", false);
        savedUser.id = UUID.randomUUID();
        when(users.save(any(AppUser.class))).thenReturn(savedUser);

        mvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"legacy@example.com\",\"username\":\"legacyuser\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Verification code sent to your email."))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andExpect(jsonPath("$.cooldownSeconds").value(60));

        verify(otpService).requestRegistrationOtp(eq("legacy@example.com"), eq("legacyuser"), any());
        verify(users).save(argThat(u -> !u.emailVerified && "legacy@example.com".equals(u.email)));
    }

    @Test
    void requestRegistrationOtp_rejectsDuplicateVerifiedEmail() throws Exception {
        AppUser existing = new AppUser("existing@example.com", "existinguser", "hash", true);
        when(users.findByEmailIgnoreCase("existing@example.com")).thenReturn(Optional.of(existing));

        mvc.perform(post("/api/auth/register/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"existing@example.com\",\"username\":\"otheruser\",\"password\":\"password123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Email or username is already in use"));

        verify(otpService, never()).requestRegistrationOtp(any(), any(), any());
    }

    @Test
    void verifyRegistrationOtp_validOtpMarksEmailVerifiedAndIssuesToken() throws Exception {
        AppUser user = new AppUser("pending@example.com", "pendinguser", "hash", false);
        user.id = UUID.randomUUID();

        when(users.findByEmailIgnoreCase("pending@example.com")).thenReturn(Optional.of(user));

        mvc.perform(post("/api/auth/register/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"pending@example.com\",\"otp\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Email verified successfully! Registration is complete."))
                .andExpect(jsonPath("$.token").exists())
                .andExpect(jsonPath("$.user.emailVerified").value(true));

        verify(otpService).verifyRegistrationOtp("pending@example.com", "123456");
        assertTrue(user.emailVerified);
        verify(users).save(user);
        verify(emailService).sendWelcomeEmail("pending@example.com", "pendinguser");
    }

    @Test
    void verifyRegistrationOtp_invalidOtpFails() throws Exception {
        AppUser user = new AppUser("pending@example.com", "pendinguser", "hash", false);
        when(users.findByEmailIgnoreCase("pending@example.com")).thenReturn(Optional.of(user));

        doThrow(new IllegalArgumentException("Invalid verification code. 4 attempts remaining."))
                .when(otpService).verifyRegistrationOtp("pending@example.com", "000000");

        mvc.perform(post("/api/auth/register/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"pending@example.com\",\"otp\":\"000000\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid verification code. 4 attempts remaining."));

        assertFalse(user.emailVerified);
    }

    @Test
    void login_rejectsUnverifiedAccount() throws Exception {
        String encoded = passwordEncoder.encode("secretpass");
        AppUser unverified = new AppUser("unverified@example.com", "unverifieduser", encoded, false);

        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase("unverified@example.com", "unverified@example.com"))
                .thenReturn(Optional.of(unverified));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emailOrUsername\":\"unverified@example.com\",\"password\":\"secretpass\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Email is not verified. Please verify your email before logging in."));
    }

    @Test
    void login_succeedsForVerifiedAccount() throws Exception {
        String encoded = passwordEncoder.encode("secretpass");
        AppUser verified = new AppUser("verified@example.com", "verifieduser", encoded, true);
        verified.id = UUID.randomUUID();

        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase("verified@example.com", "verified@example.com"))
                .thenReturn(Optional.of(verified));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emailOrUsername\":\"verified@example.com\",\"password\":\"secretpass\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").exists())
                .andExpect(jsonPath("$.user.emailVerified").value(true));
    }

    // -------------------------------------------------------------------------
    // Forgot Password OTP Flow
    // -------------------------------------------------------------------------

    @Test
    void forgotPassword_requestsOtpAndReturnsGenericMessage() throws Exception {
        mvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"someone@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("If that email is registered, a password reset code has been sent."))
                .andExpect(jsonPath("$.cooldownSeconds").value(60));

        verify(otpService).requestPasswordResetOtp(eq("someone@example.com"), any());
    }

    @Test
    void verifyPasswordResetOtp_returnsResetToken() throws Exception {
        when(otpService.verifyPasswordResetOtp("reset@example.com", "654321"))
                .thenReturn("sample-reset-token-64-hex-characters-long-sample-sample-sample-12");

        mvc.perform(post("/api/auth/forgot-password/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"reset@example.com\",\"otp\":\"654321\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Code verified successfully."))
                .andExpect(jsonPath("$.resetToken").value("sample-reset-token-64-hex-characters-long-sample-sample-sample-12"));
    }

    @Test
    void resetPassword_callsPasswordResetService() throws Exception {
        mvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"valid-token\",\"newPassword\":\"newSecretPassword123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Password has been successfully reset. You may now log in with your new password."));

        verify(passwordResetService).resetPassword("valid-token", "newSecretPassword123");
    }
}
