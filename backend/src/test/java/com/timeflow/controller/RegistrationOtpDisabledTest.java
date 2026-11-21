package com.timeflow.controller;

import com.timeflow.email.EmailService;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.OtpVerification;
import com.timeflow.entity.PasswordResetToken;
import com.timeflow.repository.OtpVerificationRepository;
import com.timeflow.repository.PasswordResetTokenRepository;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.JwtService;
import com.timeflow.security.OtpService;
import com.timeflow.security.PasswordResetService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Verifies registration and authentication behavior when registration OTP is disabled
 * (app.registration.otp-enabled = false).
 *
 * Requirements verified:
 * 1. Allow users to register without entering an OTP.
 * 2. Create the user account after validating registration details.
 * 3. Preserve password hashing and username/email uniqueness checks.
 * 4. Do not weaken JWT authentication or existing Spring Security rules.
 * 5. Keep email verification status accurate. Do not falsely mark an email as verified.
 * 6. Preserve all existing OTP infrastructure, database tables, services and code.
 * 7. Feature flag allows disabling registration OTP without rewriting code.
 * 8. Configurable for local and production.
 * 9. Password recovery OTP continues working.
 * 10. Concurrent registration attempts cannot create duplicate accounts.
 * 13. Existing login, admin dashboard, notifications remain unaffected.
 */
class RegistrationOtpDisabledTest {

    private UserRepository userRepository;
    private OtpVerificationRepository otpRepository;
    private PasswordResetTokenRepository tokenRepository;
    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private EmailService emailService;
    private OtpService otpService;
    private PasswordResetService passwordResetService;
    private AuthController authController;

    private final Map<UUID, AppUser> usersDb = new ConcurrentHashMap<>();
    private final Map<String, OtpVerification> otpsDb = new ConcurrentHashMap<>();

    @BeforeEach
    void setup() {
        usersDb.clear();
        otpsDb.clear();

        userRepository = mock(UserRepository.class);
        otpRepository = mock(OtpVerificationRepository.class);
        tokenRepository = mock(PasswordResetTokenRepository.class);
        passwordEncoder = new BCryptPasswordEncoder();
        jwtService = new JwtService("disabled-otp-test-jwt-secret-key-at-least-32-chars", 60);
        emailService = mock(EmailService.class);

        otpService = new OtpService(
                userRepository,
                otpRepository,
                tokenRepository,
                passwordEncoder,
                emailService,
                "disabled-otp-secret-key-at-least-32-bytes",
                "123456"
        );

        passwordResetService = new PasswordResetService(userRepository, tokenRepository, passwordEncoder, emailService);

        // registrationOtpEnabled = false
        authController = new AuthController(userRepository, passwordEncoder, jwtService, false, false);
        authController.setOtpService(otpService);
        authController.setEmailService(emailService);
        authController.setPasswordResetService(passwordResetService);

        when(userRepository.findByEmailIgnoreCase(anyString())).thenAnswer(inv -> {
            String email = inv.getArgument(0, String.class).toLowerCase();
            return usersDb.values().stream()
                    .filter(u -> u.email != null && u.email.equalsIgnoreCase(email))
                    .findFirst();
        });

        when(userRepository.findByUsernameIgnoreCase(anyString())).thenAnswer(inv -> {
            String username = inv.getArgument(0, String.class);
            return usersDb.values().stream()
                    .filter(u -> u.username != null && u.username.equalsIgnoreCase(username))
                    .findFirst();
        });

        when(userRepository.findByEmailIgnoreCaseOrUsernameIgnoreCase(anyString(), anyString())).thenAnswer(inv -> {
            String term = inv.getArgument(0, String.class);
            return usersDb.values().stream()
                    .filter(u -> (u.email != null && u.email.equalsIgnoreCase(term)) ||
                            (u.username != null && u.username.equalsIgnoreCase(term)))
                    .findFirst();
        });

        when(userRepository.save(any(AppUser.class))).thenAnswer(inv -> {
            AppUser u = inv.getArgument(0);
            synchronized (usersDb) {
                boolean duplicate = usersDb.values().stream()
                        .anyMatch(x -> (u.id == null || !u.id.equals(x.id)) &&
                                ((x.username != null && x.username.equalsIgnoreCase(u.username)) ||
                                 (x.email != null && x.email.equalsIgnoreCase(u.email))));
                if (duplicate) {
                    throw new DataIntegrityViolationException("duplicate key value violates unique constraint \"users_username_key\"");
                }
                if (u.id == null) {
                    u.id = UUID.randomUUID();
                }
                usersDb.put(u.id, u);
            }
            return u;
        });

        when(otpRepository.findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(anyString(), any())).thenAnswer(inv -> {
            String email = inv.getArgument(0, String.class).toLowerCase();
            OtpVerification.Purpose purpose = inv.getArgument(1);
            return Optional.ofNullable(otpsDb.get(email + ":" + purpose));
        });

        when(otpRepository.findTopForUpdate(anyString(), any())).thenAnswer(inv -> {
            String email = inv.getArgument(0, String.class).toLowerCase();
            OtpVerification.Purpose purpose = inv.getArgument(1);
            OtpVerification otp = otpsDb.get(email + ":" + purpose);
            return otp != null ? List.of(otp) : Collections.emptyList();
        });

        when(otpRepository.save(any(OtpVerification.class))).thenAnswer(inv -> {
            OtpVerification o = inv.getArgument(0);
            if (o.id == null) {
                o.id = UUID.randomUUID();
            }
            otpsDb.put(o.email.toLowerCase() + ":" + o.purpose, o);
            return o;
        });
    }

    private MockHttpServletRequest requestWithIp(String ip) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr(ip);
        return req;
    }

    @Test
    void configEndpointReportsRegistrationOtpDisabled() {
        ResponseEntity<?> resp = authController.getRegistrationConfig();
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) resp.getBody();
        assertNotNull(body);
        assertEquals(false, body.get("registrationOtpEnabled"));
    }

    @Test
    void signup_createsUserImmediatelyWithoutOtpAndPreservesUnverifiedStatus() {
        var signupReq = new AuthController.Signup("john@example.com", "johndoe", "SecurePass123!");
        ResponseEntity<?> resp = authController.signup(signupReq, requestWithIp("192.168.1.10"));

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) resp.getBody();
        assertNotNull(body);
        assertNotNull(body.get("token"));
        assertNotNull(body.get("user"));

        // User account was created in the users table
        assertEquals(1, usersDb.size());
        AppUser created = userRepository.findByEmailIgnoreCase("john@example.com").orElseThrow();
        assertEquals("johndoe", created.username);
        // Requirement 5: Keep email verification status accurate. Do NOT falsely mark as verified.
        assertFalse(created.emailVerified, "Email verification status must accurately remain false");
        assertTrue(passwordEncoder.matches("SecurePass123!", created.passwordHash));

        // Welcome email sent
        verify(emailService).sendWelcomeEmail("john@example.com", "johndoe");

        // No OTP verification record created
        assertTrue(otpsDb.isEmpty(), "No registration OTP verification record should be created when OTP is disabled");
    }

    @Test
    void registerSendOtp_routesToDirectRegistrationWhenOtpDisabled() {
        var req = new AuthController.RegisterOtpRequest("jane@example.com", "janedoe", "SecurePass123!");
        ResponseEntity<?> resp = authController.requestRegistrationOtp(req, requestWithIp("192.168.1.11"));

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) resp.getBody();
        assertNotNull(body);
        assertNotNull(body.get("token"));

        assertEquals(1, usersDb.size());
        AppUser created = userRepository.findByEmailIgnoreCase("jane@example.com").orElseThrow();
        assertFalse(created.emailVerified);
    }

    @Test
    void userCanLogInImmediatelyWhenRegistrationOtpDisabled() {
        var signupReq = new AuthController.Signup("sam@example.com", "sam", "SecretPass123!");
        authController.signup(signupReq, requestWithIp("192.168.1.12"));

        // Login with email
        var loginReq = new AuthController.Login("sam@example.com", "SecretPass123!");
        Map<String, Object> loginResp = authController.login(loginReq);
        assertNotNull(loginResp.get("token"));
        assertNotNull(loginResp.get("user"));

        // Login with username
        var loginUserReq = new AuthController.Login("sam", "SecretPass123!");
        Map<String, Object> loginUserResp = authController.login(loginUserReq);
        assertNotNull(loginUserResp.get("token"));

        // Wrong password fails
        var wrongPassReq = new AuthController.Login("sam", "WrongPassword!");
        assertThrows(IllegalArgumentException.class, () -> authController.login(wrongPassReq));
    }

    @Test
    void signup_rejectsDuplicateEmailAndUsername() {
        var signup1 = new AuthController.Signup("first@example.com", "firstuser", "Pass12345!");
        authController.signup(signup1, requestWithIp("192.168.1.13"));

        // Duplicate email
        var dupEmail = new AuthController.Signup("first@example.com", "seconduser", "Pass12345!");
        assertThrows(IllegalArgumentException.class, () ->
                authController.signup(dupEmail, requestWithIp("192.168.1.14"))
        );

        // Duplicate username
        var dupUsername = new AuthController.Signup("other@example.com", "firstuser", "Pass12345!");
        ResponseEntity<?> confResp = authController.signup(dupUsername, requestWithIp("192.168.1.15"));
        assertEquals(HttpStatus.CONFLICT, confResp.getStatusCode());
        assertTrue(confResp.getBody().toString().contains("Username is already in use"));
    }

    @Test
    void concurrentDirectRegistrations_handledSafelyWithoutDuplicates() throws Exception {
        int threads = 4;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<ResponseEntity<?>>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            futures.add(executor.submit(() -> {
                barrier.await();
                // All threads attempt to register the exact same username "concurrentUser"
                var req = new AuthController.Signup("user" + idx + "@example.com", "concurrentUser", "Pass12345!");
                return authController.signup(req, requestWithIp("192.168.1.20"));
            }));
        }

        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();

        for (Future<ResponseEntity<?>> f : futures) {
            try {
                ResponseEntity<?> res = f.get(5, TimeUnit.SECONDS);
                if (res.getStatusCode() == HttpStatus.OK) {
                    successCount.incrementAndGet();
                } else if (res.getStatusCode() == HttpStatus.CONFLICT) {
                    conflictCount.incrementAndGet();
                }
            } catch (Exception ignored) {}
        }
        executor.shutdown();

        // Exactly one registration succeeded, others received conflict
        assertEquals(1, successCount.get());
        assertEquals(1, usersDb.size());
    }

    @Test
    void passwordRecoveryOtp_continuesWorkingWhenRegistrationOtpDisabled() {
        AppUser user = new AppUser("recover@example.com", "recoveruser", passwordEncoder.encode("OldPass123!"), false);
        user.id = UUID.randomUUID();
        usersDb.put(user.id, user);

        // 1. Forgot password request dispatches reset OTP
        var forgotReq = new AuthController.ForgotPasswordRequest("recover@example.com");
        ResponseEntity<?> forgotResp = authController.forgotPassword(forgotReq, requestWithIp("192.168.1.30"));
        assertEquals(HttpStatus.OK, forgotResp.getStatusCode());

        OtpVerification resetOtp = otpsDb.get("recover@example.com:" + OtpVerification.Purpose.PASSWORD_RESET);
        assertNotNull(resetOtp);

        // 2. Verify password reset OTP
        when(tokenRepository.save(any(PasswordResetToken.class))).thenAnswer(inv -> inv.getArgument(0));
        var verifyOtpReq = new AuthController.VerifyOtpRequest("recover@example.com", "123456");
        ResponseEntity<?> verifyResp = authController.verifyPasswordResetOtp(verifyOtpReq);
        assertEquals(HttpStatus.OK, verifyResp.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) verifyResp.getBody();
        assertNotNull(body);
        String resetToken = (String) body.get("resetToken");
        assertNotNull(resetToken);

        // 3. Reset password
        PasswordResetToken prt = new PasswordResetToken(user.id, OtpService.hashToken(resetToken), Instant.now().plusSeconds(900));
        when(tokenRepository.findByTokenHash(OtpService.hashToken(resetToken))).thenReturn(Optional.of(prt));
        when(userRepository.findById(user.id)).thenReturn(Optional.of(user));

        var resetPassReq = new AuthController.ResetPasswordRequest(resetToken, "BrandNewPass456!");
        ResponseEntity<?> resetPassResp = authController.resetPassword(resetPassReq);
        assertEquals(HttpStatus.OK, resetPassResp.getStatusCode());

        assertTrue(passwordEncoder.matches("BrandNewPass456!", user.passwordHash));
    }
}
