package com.timeflow.controller;

import com.timeflow.email.EmailService;
import com.timeflow.entity.*;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.JwtService;
import com.timeflow.security.PasswordResetService;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController extends ApiSupport {

    final UserRepository users;
    final PasswordEncoder passwords;
    final JwtService jwt;
    final boolean demoLoginEnabled;

    @Autowired(required = false)
    private PasswordResetService passwordResetService;

    @Autowired(required = false)
    private EmailService emailService;

    @Autowired(required = false)
    private com.timeflow.ratelimit.ClientIpResolver clientIpResolver;

    public AuthController(
            UserRepository u,
            PasswordEncoder p,
            JwtService j,
            @Value("${app.demo-login.enabled:false}") boolean demoLoginEnabled) {
        this.users = u;
        this.passwords = p;
        this.jwt = j;
        this.demoLoginEnabled = demoLoginEnabled;
    }

    // Setter for testing or programmatic wiring
    public void setPasswordResetService(PasswordResetService passwordResetService) {
        this.passwordResetService = passwordResetService;
    }

    public void setEmailService(EmailService emailService) {
        this.emailService = emailService;
    }

    record Signup(
            @Email(message = "Please provide a valid email address") String email,
            @NotBlank @Size(max = 64) String username,
            @NotBlank @Size(min = 8, max = 128) String password
    ) {}

    record Login(
            @NotBlank String emailOrUsername,
            @NotBlank String password
    ) {}

    record ForgotPasswordRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Please provide a valid email address")
            String email
    ) {}

    record ResetPasswordRequest(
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

    @PostMapping("/signup")
    ResponseEntity<?> signup(@RequestBody @jakarta.validation.Valid Signup r) {
        rejectKnownDemoCredentials(r.email(), r.password());
        String email = r.email().trim().toLowerCase();
        if (users.findByEmailIgnoreCase(email).isPresent() || users.findByUsernameIgnoreCase(r.username().trim()).isPresent()) {
            throw new IllegalArgumentException("Email or username is already in use");
        }
        AppUser u = users.save(new AppUser(email, r.username().trim(), passwords.encode(r.password())));

        // Trigger welcome email asynchronously
        if (emailService != null) {
            emailService.sendWelcomeEmail(u.email, u.username);
        }

        return ResponseEntity.status(HttpStatus.CREATED).body(m("user", user(u), "token", jwt.issue(u.id)));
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
        u.lastLoginAt = java.time.Instant.now();
        users.save(u);
        return m("user", user(u), "token", jwt.issue(u.id));
    }

    @PostMapping("/forgot-password")
    ResponseEntity<?> forgotPassword(
            @RequestBody @jakarta.validation.Valid ForgotPasswordRequest r,
            jakarta.servlet.http.HttpServletRequest req) {
        if (passwordResetService != null) {
            String clientIp = clientIpResolver != null
                    ? clientIpResolver.resolve(req.getRemoteAddr(), java.util.Collections.list(req.getHeaders("X-Forwarded-For")))
                    : req.getRemoteAddr();
            passwordResetService.requestPasswordReset(r.email(), clientIp);
        }
        // Always return the exact same generic message to prevent account enumeration
        return ResponseEntity.ok(Map.of("message", "If that email is registered, a password reset link has been sent."));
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
        return m("id", id(u.id), "email", u.email, "username", u.username, "createdAt", iso(u.createdAt), "isDemo", u.isDemo, "demoExpiresAt", iso(u.demoExpiresAt));
    }
}
