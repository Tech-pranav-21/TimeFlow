package com.timeflow.controller;

import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditEvent;
import com.timeflow.audit.AuditLogService;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.AdminPrincipal;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * TIMEFLOW-FIX-30 Stage 1: administrator authentication only.
 *
 * <p>There is exactly one administrator account, configured entirely through backend
 * environment variables ({@code ADMIN_EMAIL}, {@code ADMIN_PASSWORD_HASH} - see
 * backend/.env.example) - never hard-coded, never read from the database, never returned by
 * any API response. There is deliberately no admin signup/registration endpoint.
 *
 * <p>{@code ADMIN_PASSWORD_HASH} must already be a BCrypt hash, not a plaintext password: this
 * controller only ever calls {@link PasswordEncoder#matches}, the same verification approach
 * {@code AuthController} uses for normal users, and never stores or compares a plaintext
 * password anywhere in source.
 *
 * <p>TIMEFLOW-FIX-30 Stage 7 records every admin login attempt that reaches this controller in the
 * audit log (ADMIN_LOGIN_SUCCESS / ADMIN_LOGIN_FAILURE) and changes nothing about how credentials are
 * checked. A record never contains the submitted email or password, the hash, or the token: a failure
 * is the fixed text "Invalid admin credentials" whatever the cause (wrong email, wrong password, or no
 * admin configured), so the audit log cannot be used to tell those cases apart. A request that is
 * rate limited (Stage 4) is answered 429 by the interceptor before this controller runs - it does no
 * database work at all, so it is not recorded here (an attacker could otherwise grow the table without
 * limit); the failures that led up to the limit were each recorded.
 */
@RestController
@RequestMapping("/api/admin/auth")
public class AdminAuthController extends ApiSupport {

  // A fixed, syntactically-valid BCrypt hash of an unusable, never-issued value. Not a secret -
  // it unlocks nothing. Used only so an unmatched email (or an entirely unconfigured admin
  // account) still runs a full BCrypt comparison below, instead of short-circuiting - the two
  // cases take roughly the same time, so a response can't be used to guess a valid admin email.
  private static final String UNUSABLE_HASH = "$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5L5ntBdN.6PpFV/DUuOhaSjWQP5rW";

  private final String adminEmail;
  private final String adminPasswordHash;
  private final PasswordEncoder passwords;
  private final AdminJwtService adminJwt;
  private final AuditLogService audit;

  public AdminAuthController(
      @Value("${app.admin.email:}") String adminEmail,
      @Value("${app.admin.password-hash:}") String adminPasswordHash,
      PasswordEncoder passwords,
      AdminJwtService adminJwt,
      AuditLogService audit) {
    this.adminEmail = adminEmail == null ? "" : adminEmail.trim();
    this.adminPasswordHash = adminPasswordHash == null ? "" : adminPasswordHash.trim();
    this.passwords = passwords;
    this.adminJwt = adminJwt;
    this.audit = audit;
  }

  record Login(@NotBlank String email, @NotBlank String password) {}

  @PostMapping("/login")
  Map<String, Object> login(@RequestBody @jakarta.validation.Valid Login r, BindingResult validation) {
    if (validation.hasErrors()) {
      // A blank email or password: the same 400 "Invalid request" the framework's own validation
      // response gave before (MethodArgumentNotValidException -> ApiExceptionHandler), now recorded as
      // a failed attempt. Nothing about the submitted values is stored.
      audit.record(AuditEvent.failure(AuditAction.ADMIN_LOGIN_FAILURE).withDetails("Invalid admin login request"));
      throw new IllegalArgumentException("Invalid request");
    }
    if (!credentialsAreValid(r.email(), r.password())) {
      // Same message and shape whether the email doesn't match the configured admin account,
      // the password is wrong, or no admin account is configured in this environment at all -
      // never reveals which case it is. The audit record is equally generic, and carries neither
      // the submitted email nor the password.
      audit.record(AuditEvent.failure(AuditAction.ADMIN_LOGIN_FAILURE).withDetails("Invalid admin credentials"));
      throw new IllegalArgumentException("Invalid email or password. Please check your details and try again.");
    }
    String token = adminJwt.issue();
    audit.record(AuditEvent.success(AuditAction.ADMIN_LOGIN_SUCCESS));
    return m("token", token);
  }

  @PostMapping("/logout")
  ResponseEntity<Void> logout() {
    // Stateless JWT, same as AuthController#logout: nothing to invalidate server-side - the
    // frontend discards its stored admin token. Kept only so the admin login page has the same
    // request/response shape as the normal one.
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/me")
  Map<String, Object> me(@AuthenticationPrincipal AdminPrincipal admin) {
    if (admin == null) {
      throw new org.springframework.security.access.AccessDeniedException("Authentication required");
    }
    // Never the password hash, never any other backend configuration - just enough for the
    // admin frontend to show who is signed in and to confirm a stored token is still valid.
    return m("email", adminEmail);
  }

  private boolean credentialsAreValid(String email, String password) {
    boolean configured = !adminEmail.isEmpty() && !adminPasswordHash.isEmpty();
    boolean passwordMatches = passwords.matches(password, configured ? adminPasswordHash : UNUSABLE_HASH);
    boolean emailMatches = configured && adminEmail.equalsIgnoreCase(email.trim());
    return configured && emailMatches && passwordMatches;
  }
}
