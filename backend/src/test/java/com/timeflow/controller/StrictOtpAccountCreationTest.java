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
 * Verifies strict OTP-based account creation in TimeFlow:
 * A user must NOT be created as a registered account in the main users table
 * until they successfully enter and verify their registration OTP.
 *
 * Test Cases Covered:
 * 1. Submit registration without verifying OTP: no AppUser record.
 * 2. Submit an incorrect OTP: no AppUser record.
 * 3. Submit an expired OTP: no AppUser record.
 * 4. Submit a valid OTP: exactly one AppUser record is created.
 * 5. Reuse a verified OTP: no duplicate account.
 * 6. Submit duplicate email or username: proper conflict response.
 * 7. Resend OTP: pending registration remains valid according to the resend rules.
 * 8. Simulate concurrent verification requests: exactly one account is created.
 * 9. Verify password recovery continues working.
 * 10. Verify existing login continues working.
 */
class StrictOtpAccountCreationTest {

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
        jwtService = new JwtService("strict-otp-test-jwt-secret-key-at-least-32-chars-long", 60);
        emailService = mock(EmailService.class);

        when(emailService.sendRegistrationOtpEmail(any(), any(), any()))
                .thenReturn(EmailService.EmailSendResult.success("msg-id", 200));

        otpService = new OtpService(
                userRepository,
                otpRepository,
                tokenRepository,
                passwordEncoder,
                emailService,
                "strict-otp-secret-key-at-least-32-bytes-long",
                "123456"
        );

        passwordResetService = new PasswordResetService(userRepository, tokenRepository, passwordEncoder, emailService);

        authController = new AuthController(userRepository, passwordEncoder, jwtService, false, true);
        authController.setOtpService(otpService);
        authController.setEmailService(emailService);
        authController.setPasswordResetService(passwordResetService);

        // Setup in-memory backed mock behavior for UserRepository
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

        // Setup in-memory backed mock behavior for OtpVerificationRepository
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

        doAnswer(inv -> {
            String email = inv.getArgument(0, String.class).toLowerCase();
            OtpVerification.Purpose purpose = inv.getArgument(1);
            otpsDb.remove(email + ":" + purpose);
            return null;
        }).when(otpRepository).deleteByEmailIgnoreCaseAndPurpose(anyString(), any());
    }

    private MockHttpServletRequest requestWithIp(String ip) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr(ip);
        return req;
    }

    // -------------------------------------------------------------------------
    // Test Case 1: Submit registration without verifying OTP: no AppUser record.
    // -------------------------------------------------------------------------
    @Test
    void test1_submitRegistrationWithoutVerifyingOtp_createsNoAppUser() {
        var signupReq = new AuthController.RegisterOtpRequest("alice@example.com", "alice", "Password123!");
        ResponseEntity<?> response = authController.requestRegistrationOtp(signupReq, requestWithIp("192.168.1.1"));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        // Verify database contains NO AppUser record
        assertEquals(0, usersDb.size(), "No AppUser record must be created before OTP verification");
        assertTrue(userRepository.findByEmailIgnoreCase("alice@example.com").isEmpty());

        // Verify pending OTP was stored in otp_verifications with pending registration metadata
        OtpVerification pendingOtp = otpsDb.get("alice@example.com:" + OtpVerification.Purpose.REGISTRATION);
        assertNotNull(pendingOtp);
        assertFalse(pendingOtp.isVerified());
        assertNotNull(pendingOtp.metadata);
        assertTrue(pendingOtp.metadata.contains("alice"));
    }

    // -------------------------------------------------------------------------
    // Test Case 2: Submit an incorrect OTP: no AppUser record.
    // -------------------------------------------------------------------------
    @Test
    void test2_submitIncorrectOtp_createsNoAppUser() {
        var signupReq = new AuthController.RegisterOtpRequest("bob@example.com", "bob", "Password123!");
        authController.requestRegistrationOtp(signupReq, requestWithIp("192.168.1.2"));
        assertEquals(0, usersDb.size());

        var verifyReq = new AuthController.VerifyOtpRequest("bob@example.com", "000000");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                authController.verifyRegistrationOtp(verifyReq)
        );

        assertTrue(ex.getMessage().contains("Invalid verification code"));
        assertEquals(0, usersDb.size(), "Incorrect OTP must never create an AppUser record");
        assertTrue(userRepository.findByEmailIgnoreCase("bob@example.com").isEmpty());
    }

    // -------------------------------------------------------------------------
    // Test Case 3: Submit an expired OTP: no AppUser record.
    // -------------------------------------------------------------------------
    @Test
    void test3_submitExpiredOtp_createsNoAppUser() {
        var signupReq = new AuthController.RegisterOtpRequest("carol@example.com", "carol", "Password123!");
        authController.requestRegistrationOtp(signupReq, requestWithIp("192.168.1.3"));

        // Expire the OTP record
        OtpVerification pending = otpsDb.get("carol@example.com:" + OtpVerification.Purpose.REGISTRATION);
        pending.expiresAt = Instant.now().minusSeconds(10);

        var verifyReq = new AuthController.VerifyOtpRequest("carol@example.com", "123456");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                authController.verifyRegistrationOtp(verifyReq)
        );

        assertTrue(ex.getMessage().contains("expired"));
        assertEquals(0, usersDb.size(), "Expired OTP must never create an AppUser record");
        assertTrue(userRepository.findByEmailIgnoreCase("carol@example.com").isEmpty());
    }

    // -------------------------------------------------------------------------
    // Test Case 4: Submit a valid OTP: exactly one AppUser record is created.
    // -------------------------------------------------------------------------
    @Test
    void test4_submitValidOtp_createsExactlyOneAppUser() {
        var signupReq = new AuthController.RegisterOtpRequest("dave@example.com", "dave", "Password123!");
        authController.requestRegistrationOtp(signupReq, requestWithIp("192.168.1.4"));
        assertEquals(0, usersDb.size());

        var verifyReq = new AuthController.VerifyOtpRequest("dave@example.com", "123456");
        ResponseEntity<?> response = authController.verifyRegistrationOtp(verifyReq);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(1, usersDb.size(), "Exactly one AppUser record must be created upon valid OTP");

        AppUser created = userRepository.findByEmailIgnoreCase("dave@example.com").orElseThrow();
        assertEquals("dave@example.com", created.email);
        assertEquals("dave", created.username);
        assertTrue(created.emailVerified);
        assertTrue(passwordEncoder.matches("Password123!", created.passwordHash));

        verify(emailService).sendWelcomeEmail("dave@example.com", "dave");
    }

    // -------------------------------------------------------------------------
    // Test Case 5: Reuse a verified OTP: no duplicate account.
    // -------------------------------------------------------------------------
    @Test
    void test5_reuseVerifiedOtp_noDuplicateAccount() {
        var signupReq = new AuthController.RegisterOtpRequest("eve@example.com", "eve", "Password123!");
        authController.requestRegistrationOtp(signupReq, requestWithIp("192.168.1.5"));

        var verifyReq = new AuthController.VerifyOtpRequest("eve@example.com", "123456");
        ResponseEntity<?> resp1 = authController.verifyRegistrationOtp(verifyReq);
        assertEquals(HttpStatus.OK, resp1.getStatusCode());
        assertEquals(1, usersDb.size());

        // Attempting to verify again with the same OTP
        ResponseEntity<?> resp2 = authController.verifyRegistrationOtp(verifyReq);
        assertEquals(HttpStatus.OK, resp2.getStatusCode());
        assertTrue(resp2.getBody().toString().contains("already verified"));
        assertEquals(1, usersDb.size(), "Reusing verified OTP must not duplicate accounts");
    }

    // -------------------------------------------------------------------------
    // Test Case 6: Submit duplicate email or username: proper conflict response.
    // -------------------------------------------------------------------------
    @Test
    void test6_submitDuplicateEmailOrUsername_returnsConflict() {
        // Pre-create an existing user
        AppUser existing = new AppUser("frank@example.com", "frank", passwordEncoder.encode("Pass123!"), true);
        existing.id = UUID.randomUUID();
        usersDb.put(existing.id, existing);

        // Attempt signup with duplicate email
        var dupEmailReq = new AuthController.RegisterOtpRequest("frank@example.com", "otherfrank", "Password123!");
        assertThrows(IllegalArgumentException.class, () ->
                authController.requestRegistrationOtp(dupEmailReq, requestWithIp("192.168.1.6"))
        );

        // Attempt signup with duplicate username (different email)
        var dupUserReq = new AuthController.RegisterOtpRequest("frank2@example.com", "frank", "Password123!");
        ResponseEntity<?> conflictResp = authController.requestRegistrationOtp(dupUserReq, requestWithIp("192.168.1.7"));
        assertEquals(HttpStatus.CONFLICT, conflictResp.getStatusCode());
        assertTrue(conflictResp.getBody().toString().contains("Username is already in use"));

        // Pre-check endpoint returns 409 for taken username
        ResponseEntity<?> checkResp = authController.checkUsername("frank");
        assertEquals(HttpStatus.CONFLICT, checkResp.getStatusCode());

        // Pre-check endpoint returns 200 for available username
        ResponseEntity<?> checkOkResp = authController.checkUsername("unique_frank");
        assertEquals(HttpStatus.OK, checkOkResp.getStatusCode());
    }

    // -------------------------------------------------------------------------
    // Test Case 7: Resend OTP: pending registration remains valid according to resend rules.
    // -------------------------------------------------------------------------
    @Test
    void test7_resendOtp_preservesPendingRegistration() {
        var signupReq = new AuthController.RegisterOtpRequest("grace@example.com", "grace", "Password123!");
        authController.requestRegistrationOtp(signupReq, requestWithIp("192.168.1.8"));

        OtpVerification otp = otpsDb.get("grace@example.com:" + OtpVerification.Purpose.REGISTRATION);
        assertNotNull(otp);

        // Simulate cooldown expiration
        otp.resendAvailableAt = Instant.now().minusSeconds(1);

        var resendReq = new AuthController.ResendOtpRequest("grace@example.com");
        ResponseEntity<?> resendResp = authController.resendRegistrationOtp(resendReq, requestWithIp("192.168.1.8"));
        assertEquals(HttpStatus.OK, resendResp.getStatusCode());

        // User is still NOT created
        assertEquals(0, usersDb.size(), "Resending OTP must not create an AppUser record");

        // Verify with the test OTP code succeeds
        var verifyReq = new AuthController.VerifyOtpRequest("grace@example.com", "123456");
        ResponseEntity<?> verifyResp = authController.verifyRegistrationOtp(verifyReq);
        assertEquals(HttpStatus.OK, verifyResp.getStatusCode());
        assertEquals(1, usersDb.size());
        assertTrue(userRepository.findByEmailIgnoreCase("grace@example.com").isPresent());
    }

    // -------------------------------------------------------------------------
    // Test Case 8: Simulate concurrent verification requests: exactly one account is created.
    // -------------------------------------------------------------------------
    @Test
    void test8_concurrentVerificationRequests_createsExactlyOneAccount() throws Exception {
        var signupReq = new AuthController.RegisterOtpRequest("heidi@example.com", "heidi", "Password123!");
        authController.requestRegistrationOtp(signupReq, requestWithIp("192.168.1.9"));
        assertEquals(0, usersDb.size());

        int threads = 4;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<ResponseEntity<?>>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(executor.submit(() -> {
                barrier.await();
                var verifyReq = new AuthController.VerifyOtpRequest("heidi@example.com", "123456");
                return authController.verifyRegistrationOtp(verifyReq);
            }));
        }

        AtomicInteger successCount = new AtomicInteger();
        for (Future<ResponseEntity<?>> f : futures) {
            try {
                ResponseEntity<?> res = f.get(5, TimeUnit.SECONDS);
                if (res.getStatusCode() == HttpStatus.OK) {
                    successCount.incrementAndGet();
                }
            } catch (Exception ignored) {}
        }
        executor.shutdown();

        // Exactly one user account exists in the database
        assertEquals(1, usersDb.size(), "Concurrent verification requests must result in exactly one AppUser record");
        AppUser created = userRepository.findByEmailIgnoreCase("heidi@example.com").orElseThrow();
        assertEquals("heidi", created.username);
    }

    // -------------------------------------------------------------------------
    // Test Case 9: Verify password recovery continues working.
    // -------------------------------------------------------------------------
    @Test
    void test9_passwordRecoveryContinuesWorking() {
        AppUser user = new AppUser("ivan@example.com", "ivan", passwordEncoder.encode("OldPass123!"), true);
        user.id = UUID.randomUUID();
        usersDb.put(user.id, user);

        // 1. Request password reset OTP
        var forgotReq = new AuthController.ForgotPasswordRequest("ivan@example.com");
        ResponseEntity<?> forgotResp = authController.forgotPassword(forgotReq, requestWithIp("192.168.1.10"));
        assertEquals(HttpStatus.OK, forgotResp.getStatusCode());

        OtpVerification resetOtp = otpsDb.get("ivan@example.com:" + OtpVerification.Purpose.PASSWORD_RESET);
        assertNotNull(resetOtp);

        // 2. Verify password reset OTP
        when(tokenRepository.save(any(PasswordResetToken.class))).thenAnswer(inv -> inv.getArgument(0));

        var verifyOtpReq = new AuthController.VerifyOtpRequest("ivan@example.com", "123456");
        ResponseEntity<?> verifyResp = authController.verifyPasswordResetOtp(verifyOtpReq);
        assertEquals(HttpStatus.OK, verifyResp.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) verifyResp.getBody();
        assertNotNull(body);
        String resetToken = (String) body.get("resetToken");
        assertNotNull(resetToken);

        // 3. Reset password with token
        PasswordResetToken prt = new PasswordResetToken(user.id, OtpService.hashToken(resetToken), Instant.now().plusSeconds(900));
        when(tokenRepository.findByTokenHash(OtpService.hashToken(resetToken))).thenReturn(Optional.of(prt));
        when(userRepository.findById(user.id)).thenReturn(Optional.of(user));

        var resetPassReq = new AuthController.ResetPasswordRequest(resetToken, "NewPass456!");
        ResponseEntity<?> resetPassResp = authController.resetPassword(resetPassReq);
        assertEquals(HttpStatus.OK, resetPassResp.getStatusCode());

        assertTrue(passwordEncoder.matches("NewPass456!", user.passwordHash));
    }

    // -------------------------------------------------------------------------
    // Test Case 10: Verify existing login continues working.
    // -------------------------------------------------------------------------
    @Test
    void test10_existingLoginContinuesWorking() {
        AppUser user = new AppUser("judy@example.com", "judy", passwordEncoder.encode("SecretPass123!"), true);
        user.id = UUID.randomUUID();
        usersDb.put(user.id, user);

        // Login with email
        var loginEmailReq = new AuthController.Login("judy@example.com", "SecretPass123!");
        Map<String, Object> emailLoginResult = authController.login(loginEmailReq);
        assertNotNull(emailLoginResult.get("token"));
        assertNotNull(emailLoginResult.get("user"));

        // Login with username
        var loginUserReq = new AuthController.Login("judy", "SecretPass123!");
        Map<String, Object> userLoginResult = authController.login(loginUserReq);
        assertNotNull(userLoginResult.get("token"));
        assertNotNull(userLoginResult.get("user"));

        // Invalid password rejected
        var invalidPassReq = new AuthController.Login("judy@example.com", "WrongPassword!");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                authController.login(invalidPassReq)
        );
        assertTrue(ex.getMessage().contains("Invalid email or password"));
    }
}
