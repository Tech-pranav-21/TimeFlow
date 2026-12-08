package com.timeflow.controller;

import com.timeflow.admin.AdminSystemHealth;
import com.timeflow.admin.HikariPoolMetricsService;
import com.timeflow.admin.SystemHealthService;
import com.timeflow.audit.AuditLogEntry;
import com.timeflow.audit.AuditLogPage;
import com.timeflow.audit.AuditLogQuery;
import com.timeflow.audit.AuditLogService;
import com.timeflow.audit.AuditResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * TIMEFLOW-FIX-30 Stage 9: Admin System Health - one read-only endpoint, {@code GET /api/admin/system-health}.
 *
 * <p>Protected entirely by the Stage 1 filter chain, exactly like the other admin controllers: everything under
 * {@code /api/admin/**} except {@code POST /api/admin/auth/login} requires {@code ROLE_ADMIN}, which only a valid
 * admin JWT grants. A normal user's JWT, a demo session's JWT, a missing, expired or forged token are all rejected
 * with 401 before this code runs. No security configuration changed, and there is no public variant: the existing
 * public {@code GET /api/health} is untouched and still reports nothing about the database.
 *
 * <h3>Why this is a {@code @Controller + @ResponseBody}, not a {@code @RestController}</h3>
 * {@link com.timeflow.config.ControllerTransactionsConfig} wraps <em>every</em> {@code @RestController} method in a
 * database transaction, which needs a pooled connection before the method body runs. For a health endpoint that
 * is exactly backwards: with the database down the transaction could not start, the request would wait out the
 * pool's connection timeout and end in a 500 - the endpoint would fail at the very moment it has something to say.
 * {@code @Controller + @ResponseBody} is the same thing to Spring MVC (JSON body, same exception advice) but does
 * not match that advisor, so the handler runs without touching the database; only {@link SystemHealthService}
 * does, on its own bounded thread. A test pins this (see {@code SystemHealthTransactionIsolationTest}).
 *
 * <p>The response is always {@code 200} when the check ran, including when the database is down - the body says
 * what is wrong. A non-2xx status is reserved for "the request itself failed" (401 not signed in), so the page can
 * tell "the system is unhealthy" from "I could not ask". Not audited: it is a read-only view like the Users list
 * and the Dashboard, and writing an audit row needs the database - the very thing being checked.
 */
@Controller
@ResponseBody
@RequestMapping("/api/admin/system-health")
public class AdminSystemHealthController {

  private final SystemHealthService health;

  @Autowired(required = false)
  private AuditLogService audit;

  @Autowired(required = false)
  private HikariPoolMetricsService poolMetrics;

  public AdminSystemHealthController(SystemHealthService health) {
    this.health = health;
  }

  public void setAuditLogService(AuditLogService audit) {
    this.audit = audit;
  }

  public void setPoolMetricsService(HikariPoolMetricsService poolMetrics) {
    this.poolMetrics = poolMetrics;
  }

  @GetMapping
  public ResponseEntity<AdminSystemHealth> systemHealth() {
    // no-store: a health reading is only true at the moment it was taken, so no browser or proxy may replay it.
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(health.check());
  }

  @GetMapping("/metrics")
  public ResponseEntity<Map<String, Object>> metrics() {
    long failedLogins = 0;
    long failedActions = 0;
    List<Map<String, String>> recentErrors = new ArrayList<>();
    if (audit != null) {
      AuditLogPage failures = audit.search(AuditLogQuery.of(null, AuditResult.FAILURE, null, 0, 10));
      if (failures != null && failures.items() != null) {
        for (AuditLogEntry entry : failures.items()) {
          if (entry.action() != null && entry.action().contains("LOGIN")) {
            failedLogins++;
          } else {
            failedActions++;
          }
          recentErrors.add(Map.of(
              "timestamp", entry.timestamp() != null ? entry.timestamp() : "",
              "action", entry.action() != null ? entry.action() : "",
              "details", entry.details() != null ? entry.details() : "Operation rejected"
          ));
        }
      }
    }
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(Map.of(
            "failedLogins", failedLogins,
            "failedActions", failedActions,
            "recentErrors", recentErrors
        ));
  }

  /**
   * Read-only HikariCP connection pool metrics (admin-only, no DB queries executed).
   */
  @GetMapping("/pool")
  public ResponseEntity<Map<String, Object>> poolMetrics() {
    Map<String, Object> body = poolMetrics != null
        ? poolMetrics.snapshot()
        : Map.of("available", false);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(body);
  }
}
