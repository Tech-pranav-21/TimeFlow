package com.timeflow.controller;

import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditEvent;
import com.timeflow.audit.AuditLogService;
import com.timeflow.demo.DemoSessionCleanupScheduler;
import com.timeflow.demo.DemoSessionPolicy;
import com.timeflow.ratelimit.RateLimitBucket;
import com.timeflow.ratelimit.RateLimitPolicy;
import com.timeflow.ratelimit.RateLimitService;
import com.timeflow.settings.AdminSettings;
import com.timeflow.settings.AdminSettingsResponse;
import com.timeflow.settings.AdminSettingsService;
import com.timeflow.settings.AdminSettingsSnapshot;
import com.timeflow.settings.SettingsValidationException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * TIMEFLOW-FIX-30 Stage 10: Admin Settings - {@code GET} and {@code PATCH /api/admin/settings}.
 *
 * <p>Protected entirely by the Stage 1 filter chain, exactly like the other admin controllers: everything under
 * {@code /api/admin/**} except {@code POST /api/admin/auth/login} requires {@code ROLE_ADMIN}, which only a valid admin
 * JWT grants. A normal user's JWT, a demo session's JWT, and a missing, expired or forged token are all rejected with
 * 401 before this code runs. No security configuration changed.
 *
 * <p>The surface is deliberately two operations on one resource. There is no endpoint that takes a setting name from the
 * caller, reads the environment, or writes configuration: {@link AdminSettingsService} knows exactly three settings and
 * rejects anything else.
 *
 * <h3>Audit</h3>
 * A change that actually alters a setting is recorded through Stage 7's {@link AuditLogService} as {@code
 * ADMIN_SETTINGS_UPDATED}, in the request's own transaction ({@link AuditLogService#recordInCurrentTransaction}) - like
 * deleting a user, the change and its record commit or roll back together, so a setting is never changed without a
 * record and a SUCCESS record never exists for a change that was not saved. A refused or failed update is recorded
 * independently as a FAILURE (it has to outlive this request's rolled-back transaction). A valid update that changes
 * nothing writes nothing and records nothing. The details name the settings and their old and new values - fixed names
 * and validated numbers/booleans only, never the request body.
 */
@RestController
@RequestMapping("/api/admin/settings")
public class AdminSettingsController {

  private final AdminSettingsService settings;
  private final AuditLogService audit;
  private final RateLimitService rateLimits;

  public AdminSettingsController(AdminSettingsService settings, AuditLogService audit, RateLimitService rateLimits) {
    this.settings = settings;
    this.audit = audit;
    this.rateLimits = rateLimits;
  }

  /** The settings in force, their limits, and the read-only facts. Not audited (a read-only view, like the Users list). */
  @GetMapping
  ResponseEntity<AdminSettingsResponse> get() {
    return respond(settings.snapshot());
  }

  /**
   * Partial update: a key that is present replaces that setting, an absent key leaves it alone. The body is read as a
   * plain map and validated by {@link com.timeflow.settings.AdminSettingsValidator} - see its notes on strictness.
   * Answers 200 with the settings as now persisted, 400 with a message (and a per-setting {@code fields} map) for an
   * unacceptable body, 401 for no/invalid admin token.
   */
  @PatchMapping
  @Transactional
  ResponseEntity<AdminSettingsResponse> update(@RequestBody Map<String, Object> patch) {
    AdminSettingsService.UpdateResult result;
    try {
      result = settings.update(patch);
      if (!result.changes().isEmpty()) {
        audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.ADMIN_SETTINGS_UPDATED)
            .withDetails("Changed " + result.changes().stream()
                .map(AdminSettings.Change::toString).collect(Collectors.joining("; "))));
      }
    } catch (SettingsValidationException e) {
      audit.record(AuditEvent.failure(AuditAction.ADMIN_SETTINGS_UPDATED).withDetails(refusedDetails(e)));
      throw e;
    } catch (RuntimeException e) {
      // Persistence or audit failure: the transaction rolls back (so nothing half-applied remains) and the generic
      // handler answers 500. Nothing about the failure beyond that fact is written to the record.
      audit.record(AuditEvent.failure(AuditAction.ADMIN_SETTINGS_UPDATED).withDetails("Settings could not be saved"));
      throw e;
    }
    return respond(result.snapshot());
  }

  /** Names which settings were refused - never their submitted values. */
  private static String refusedDetails(SettingsValidationException e) {
    List<String> names = List.copyOf(e.fieldErrors().keySet());
    return names.isEmpty() ? "Update refused: no settings provided" : "Update refused: invalid " + String.join(", ", names);
  }

  private ResponseEntity<AdminSettingsResponse> respond(AdminSettingsSnapshot snapshot) {
    // no-store: the page must always show what the server holds now, never a cached copy.
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(AdminSettingsResponse.of(snapshot, readOnly()));
  }

  private AdminSettingsResponse.ReadOnly readOnly() {
    RateLimitPolicy demoStart = rateLimits.policy(RateLimitBucket.DEMO_START);
    return new AdminSettingsResponse.ReadOnly(
        (int) (DemoSessionCleanupScheduler.FIXED_RATE_MILLIS / 60_000),
        (int) DemoSessionPolicy.EXPIRING_SOON_THRESHOLD.toMinutes(),
        demoStart.limit(),
        (int) demoStart.window().toMinutes());
  }
}
