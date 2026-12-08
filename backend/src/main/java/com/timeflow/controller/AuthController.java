package com.timeflow.controller;

import com.timeflow.email.EmailDeliveryException;
import com.timeflow.email.EmailService;
import com.timeflow.entity.*;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.JwtService;
import com.timeflow.security.PasswordResetService;
import jakarta.validation.constraints.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController extends ApiSupport {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    final UserRepository users;
    final PasswordEncoder passwords;
    final JwtService jwt;
    final boolean demoLoginEnabled;
    final boolean registrationOtpEnabled;

    @Autowired(required = false)
    private PasswordResetService passwordResetService;

    @Autowired(required = false)
    private com.timeflow.security.OtpService otpService;

    @Autowired(required = false)
    private EmailService emailService;

    @Autowired(required = false)
    private com.timeflow.ratelimit.ClientIpResolver clientIpResolver;

    @Autowired
    public AuthController(
            UserRepository u,
            PasswordEncoder p,
            JwtService j,
            @Value("${app.demo-login.enabled:false}") boolean demoLoginEnabled,
            @Value("${app.registration.otp-enabled:false}") boolean registrationOtpEnabled) {
        this.users = u;
        this.passwords = p;
        this.jwt = j;
        this.demoLoginEnabled = demoLoginEnabled;
        this.registrationOtpEnabled = registrationOtpEnabled;
    }

    public AuthController(
            UserRepository u,
            PasswordEncoder p,
            JwtService j,
            boolean demoLoginEnabled) {
        this(u, p, j, demoLoginEnabled, false);
    }

    // Setter for testing or programmatic wiring
    public void setPasswordResetService(PasswordResetService passwordResetService) {
        this.passwordResetService = passwordResetService;
    }

    public void setOtpService(com.timeflow.security.OtpService otpService) {
        this.otpService = otpService;
    }

    public void setEmailService(EmailService emailService) {
        this.emailService = emailService;
    }

    public record Signup(
            @Email(message = "Please provide a valid email address") String email,
            @NotBlank @Size(max = 64) String username,
            @NotBlank @Size(min = 8, max = 128) String password
    ) {}

    public record Login(
            @NotBlank String emailOrUsername,
            @NotBlank String password
    ) {}

    public record RegisterOtpRequest(
            @Email(message = "Please provide a valid email address") @NotBlank(message = "Email is required") String email,
            @NotBlank(message = "Username is required") @Size(max = 64, message = "Username must not exceed 64 characters") String username,
            @NotBlank(message = "Password is required") @Size(min = 8, max = 128, message = "Password must be between 8 and 128 characters") String password
    ) {}

    public record VerifyOtpRequest(
            @NotBlank(message = "Email is required") @Email(message = "Please provide a valid email address") String email,
            @NotBlank(message = "Verification code is required") @Pattern(regexp = "^[0-9]{6}$", message = "Verification code must be 6 digits") String otp
    ) {}

    public record ResendOtpRequest(
            @NotBlank(message = "Email is required") @Email(message = "Please provide a valid email address") String email
    ) {}

    public record ForgotPasswordRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Please provide a valid email address")
            String email
    ) {}

    public record ResetPasswordRequest(
            @NotBlank(message = "Token is required")
            String token,
            @NotBlank(message = "New password is required")
            @Size(min = 8, max = 128, message = "Password must be between 8 and 128 characters")
            String newPassword
    ) {}

    private void rejectKnownDemoCredentials(String emailOrUsername, String password) {
        if (!demoLoginEnabled && "alex@example.com".equalsIgnoreCase(emailOrUsername) && "password123".equals(password)) {
            throw new IllegalArgumentException("The shared demo account is disabled in this environment.");
        }
    }

    private void rejectIfBlocked(AppUser u) {
        java.time.Instant now = java.time.Instant.now();
        if (u.disabled) {
            throw new IllegalArgumentException("This account has been disabled. Contact support if you believe this is a mistake.");
        }
        if (u.bannedUntil != null && u.bannedUntil.isAfter(now)) {
            throw new IllegalArgumentException("This account is temporarily banned until " + u.bannedUntil + ".");
        }
    }

    @GetMapping({"/config", "/register/config"})
    public ResponseEntity<?> getRegistrationConfig() {
        return ResponseEntity.ok(Map.of(
                "registrationOtpEnabled", registrationOtpEnabled
        ));
    }

    @PostMapping("/signup")
    ResponseEntity<?> signup(@RequestBody @jakarta.validation.Valid Signup r, jakarta.servlet.http.HttpServletRequest req) {
        if (!registrationOtpEnabled) {
            return directRegister(r.email(), r.username(), r.password(), req);
        }
        return requestRegistrationOtp(new RegisterOtpRequest(r.email(), r.username(), r.password()), req);
    }

    private ResponseEntity<?> directRegister(String rawEmail, String rawUsername, String rawPassword, jakarta.servlet.http.HttpServletRequest req) {
        rejectKnownDemoCredentials(rawEmail, rawPassword);
        String email = rawEmail.trim().toLowerCase();
        String username = rawUsername.trim();

        // Check if an account already exists with this email
        Optional<AppUser> existingEmailUser = users.findByEmailIgnoreCase(email);
        if (existingEmailUser.isPresent()) {
            throw new IllegalArgumentException("Email or username is already in use");
        }

        // Check username availability before creating an account (conflicting username returns HTTP 409)
        Optional<AppUser> existingNameUser = users.findByUsernameIgnoreCase(username);
        if (existingNameUser.isPresent()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Username is already in use"));
        }

        // Create user with emailVerified = false (accurately reflects unverified email)
        AppUser u = new AppUser(email, username, passwords.encode(rawPassword), false);
        try {
            users.save(u);
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
                users.flush();
            }
        } catch (DataIntegrityViolationException e) {
            log.warn("Database constraint violation during direct registration for username '{}': {}", username, e.getMessage());
            String msg = e.getMessage() != null ? e.getMessage().toLowerCase() : "";
            if (msg.contains("users_username_key") || msg.contains("username")) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("error", "Username is already in use"));
            }
            if (msg.contains("users_email_key") || msg.contains("email")) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("error", "Email is already in use"));
            }
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Email or username is already in use"));
        }

        if (emailService != null) {
            emailService.sendWelcomeEmail(u.email, u.username);
        }

        return ResponseEntity.ok(Map.of(
                "user", user(u),
                "token", jwt.issue(u.id),
                "message", "Registration successful."
        ));
    }

    @PostMapping("/login")
    Map<String, Object> login(@RequestBody @jakarta.validation.Valid Login r) {
        rejectKnownDemoCredentials(r.emailOrUsername(), r.password());
        AppUser u = users.findByEmailIgnoreCaseOrUsernameIgnoreCase(r.emailOrUsername(), r.emailOrUsername())
                .orElseThrow(() -> new IllegalArgumentException("Invalid email or password. Please check your details and try again."));
        if (!passwords.matches(r.password(), u.passwordHash)) {
            throw new IllegalArgumentException("Invalid email or password. Please check your details and try again.");
        }
        rejectIfBlocked(u);
        if (registrationOtpEnabled && !u.emailVerified) {
            throw new IllegalArgumentException("Email is not verified. Please verify your email before logging in.");
        }
        u.lastLoginAt = java.time.Instant.now();
        users.save(u);
        return m("user", user(u), "token", jwt.issue(u.id));
    }

    @GetMapping({"/check-username", "/register/check-username"})
    public ResponseEntity<?> checkUsername(@RequestParam(name = "username", required = false) String username) {
        if (username == null || username.trim().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Username is required"));
        }
        String clean = username.trim();
        boolean available = users.findByUsernameIgnoreCase(clean).isEmpty();
        if (!available) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "available", false,
                    "error", "Username is already in use"
            ));
        }
        return ResponseEntity.ok(Map.of(
                "available", true,
                "message", "Username is available"
        ));
    }

    @PostMapping("/register/send-otp")
    ResponseEntity<?> requestRegistrationOtp(
            @RequestBody @jakarta.validation.Valid RegisterOtpRequest r,
            jakarta.servlet.http.HttpServletRequest req) {
        if (!registrationOtpEnabled) {
            return directRegister(r.email(), r.username(), r.password(), req);
        }
        rejectKnownDemoCredentials(r.email(), r.password());
        String email = r.email().trim().toLowerCase();
        String username = r.username().trim();

        // Check if an account already exists with this email
        Optional<AppUser> existingEmailUser = users.findByEmailIgnoreCase(email);
        if (existingEmailUser.isPresent()) {
            throw new IllegalArgumentException("Email or username is already in use");
        }

        // Check username availability before creating an account (conflicting username returns HTTP 409)
        Optional<AppUser> existingNameUser = users.findByUsernameIgnoreCase(username);
        if (existingNameUser.isPresent()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Username is already in use"));
        }

        String clientIp = clientIpResolver != null
                ? clientIpResolver.resolve(req.getRemoteAddr(), java.util.Collections.list(req.getHeaders("X-Forwarded-For")))
                : req.getRemoteAddr();

        // Hash password securely - NO AppUser is created or saved to the users table at this stage!
        String passwordHash = passwords.encode(r.password());

        if (otpService != null) {
            otpService.requestRegistrationOtp(email, username, passwordHash, clientIp);
        }

        return ResponseEntity.ok(Map.of(
                "message", "Verification code sent to your email.",
                "email", email,
                "cooldownSeconds", 60
        ));
    }

    @PostMapping(path = {"/register/verify-otp", "/verify-registration-otp"})
    ResponseEntity<?> verifyRegistrationOtp(@RequestBody @jakarta.validation.Valid VerifyOtpRequest r) {
        String email = r.email().trim().toLowerCase();

        // If the user was already created/verified, return their session
        Optional<AppUser> existing = users.findByEmailIgnoreCase(email);
        if (existing.isPresent()) {
            AppUser u = existing.get();
            return ResponseEntity.ok(Map.of(
                    "message", "Email is already verified. You can log in.",
                    "user", user(u),
                    "token", jwt.issue(u.id)
            ));
        }

        if (!registrationOtpEnabled) {
            throw new IllegalArgumentException("Registration OTP verification is currently disabled.");
        }

        com.timeflow.security.OtpService.PendingRegistration pending = null;
        if (otpService != null) {
            try {
                pending = otpService.verifyAndConsumeRegistrationOtp(email, r.otp().trim());
            } catch (IllegalArgumentException e) {
                // If concurrent request created user while waiting for lock, return that user
                Optional<AppUser> concurrentUser = users.findByEmailIgnoreCase(email);
                if (concurrentUser.isPresent()) {
                    AppUser u = concurrentUser.get();
                    return ResponseEntity.ok(Map.of(
                            "message", "Email is already verified. You can log in.",
                            "user", user(u),
                            "token", jwt.issue(u.id)
                    ));
                }
                throw e;
            }
        }

        if (pending == null || pending.username() == null || pending.username().isBlank()) {
            throw new IllegalArgumentException("No pending registration found for this email.");
        }

        // Check if username became taken during the pending verification window
        Optional<AppUser> existingNameUser = users.findByUsernameIgnoreCase(pending.username());
        if (existingNameUser.isPresent()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Username is already in use"));
        }

        // Create the registered user account only after OTP verification succeeds
        AppUser u = new AppUser(email, pending.username(), pending.passwordHash(), true);
        try {
            users.save(u);
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
                users.flush();
            }
        } catch (DataIntegrityViolationException e) {
            log.warn("Database constraint violation during user creation for '{}': {}", pending.username(), e.getMessage());
            String msg = e.getMessage() != null ? e.getMessage().toLowerCase() : "";
            if (msg.contains("users_username_key") || msg.contains("username")) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("error", "Username is already in use"));
            }
            if (msg.contains("users_email_key") || msg.contains("email")) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("error", "Email is already in use"));
            }
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Email or username is already in use"));
        }

        if (emailService != null) {
            emailService.sendWelcomeEmail(u.email, u.username);
        }

        return ResponseEntity.ok(Map.of(
                "message", "Email verified successfully! Registration is complete.",
                "user", user(u),
                "token", jwt.issue(u.id)
        ));
    }

    @PostMapping("/register/resend-otp")
    ResponseEntity<?> resendRegistrationOtp(
            @RequestBody @jakarta.validation.Valid ResendOtpRequest r,
            jakarta.servlet.http.HttpServletRequest req) {
        if (!registrationOtpEnabled) {
            throw new IllegalArgumentException("Registration OTP verification is currently disabled.");
        }

        String email = r.email().trim().toLowerCase();

        if (users.findByEmailIgnoreCase(email).isPresent()) {
            throw new IllegalArgumentException("This email is already verified. Please sign in.");
        }

        String clientIp = clientIpResolver != null
                ? clientIpResolver.resolve(req.getRemoteAddr(), java.util.Collections.list(req.getHeaders("X-Forwarded-For")))
                : req.getRemoteAddr();

        if (otpService != null) {
            otpService.resendRegistrationOtp(email, clientIp);
        }

        return ResponseEntity.ok(Map.of(
                "message", "A new verification code has been sent to your email.",
                "email", email,
                "cooldownSeconds", 60
        ));
    }

    @PostMapping("/forgot-password")
    ResponseEntity<?> forgotPassword(
            @RequestBody @jakarta.validation.Valid ForgotPasswordRequest r,
            jakarta.servlet.http.HttpServletRequest req) {
        String clientIp = clientIpResolver != null
                ? clientIpResolver.resolve(req.getRemoteAddr(), java.util.Collections.list(req.getHeaders("X-Forwarded-For")))
                : req.getRemoteAddr();

        if (otpService != null) {
            otpService.requestPasswordResetOtp(r.email(), clientIp);
        } else if (passwordResetService != null) {
            passwordResetService.requestPasswordReset(r.email(), clientIp);
        }

        // Always return the exact same generic message to prevent account enumeration
        return ResponseEntity.ok(Map.of(
                "message", "If that email is registered, a password reset code has been sent.",
                "cooldownSeconds", 60
        ));
    }

    @PostMapping("/forgot-password/verify-otp")
    ResponseEntity<?> verifyPasswordResetOtp(@RequestBody @jakarta.validation.Valid VerifyOtpRequest r) {
        String resetToken = "";
        if (otpService != null) {
            resetToken = otpService.verifyPasswordResetOtp(r.email(), r.otp());
        }
        return ResponseEntity.ok(Map.of(
                "message", "Code verified successfully.",
                "resetToken", resetToken
        ));
    }

    @PostMapping("/forgot-password/resend-otp")
    ResponseEntity<?> resendPasswordResetOtp(
            @RequestBody @jakarta.validation.Valid ResendOtpRequest r,
            jakarta.servlet.http.HttpServletRequest req) {
        String clientIp = clientIpResolver != null
                ? clientIpResolver.resolve(req.getRemoteAddr(), java.util.Collections.list(req.getHeaders("X-Forwarded-For")))
                : req.getRemoteAddr();

        if (otpService != null) {
            otpService.requestPasswordResetOtp(r.email(), clientIp);
        }

        return ResponseEntity.ok(Map.of(
                "message", "If that email is registered, a new password reset code has been sent.",
                "cooldownSeconds", 60
        ));
    }

    @PostMapping("/reset-password")
    ResponseEntity<?> resetPassword(@RequestBody @jakarta.validation.Valid ResetPasswordRequest r) {
        if (passwordResetService != null) {
            passwordResetService.resetPassword(r.token(), r.newPassword());
        }
        return ResponseEntity.ok(Map.of("message", "Password has been successfully reset. You may now log in with your new password."));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout() {
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    Map<String, Object> meEndpoint(@AuthenticationPrincipal AppUser u) {
        return m("user", user(me(u)));
    }

    static Map<String, Object> user(AppUser u) {
        return m("id", id(u.id), "email", u.email, "username", u.username, "createdAt", iso(u.createdAt), "isDemo", u.isDemo, "demoExpiresAt", iso(u.demoExpiresAt), "emailVerified", u.emailVerified);
    }
}
