package com.timeflow.controller;

import com.timeflow.admin.AdminAnalyticsService;
import com.timeflow.admin.AdminDashboardStatsCalculator;
import com.timeflow.admin.AdminDashboardStatsCalculator.AdminDashboardStats;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/**
 * TIMEFLOW-FIX-30 Stage 5: Admin Dashboard statistics.
 *
 * <p>Protected entirely by the Stage 1 filter chain, exactly like {@link AdminUserController}:
 * every {@code /api/admin/**} route other than {@code POST /api/admin/auth/login} requires
 * {@code ROLE_ADMIN} there (AdminSecurityConfig), which only a valid admin JWT can grant. So this
 * controller needs no security annotations and no security configuration change - an
 * unauthenticated request, and a normal user's own JWT, are both rejected with 401 before this
 * method is reached. It is deliberately not reachable from any public path.
 *
 * <p>The response is the {@link AdminDashboardStats} record and nothing else: ten counts, no
 * user rows, emails, password hashes, tokens or configuration.
 *
 * <p>All figures come from the existing {@code users} table (Stage 2 status fields, Stage 3 demo
 * fields) - no new table, column, migration or tracking. The statistics rules, including every
 * time-boundary decision, are documented on {@link AdminDashboardStatsCalculator}.
 */
@RestController
@RequestMapping("/api/admin/dashboard")
public class AdminDashboardController extends ApiSupport {

  private final UserRepository users;
  private final ZoneId zone;

  @Autowired(required = false)
  private AdminAnalyticsService analyticsService;

  public AdminDashboardController(UserRepository users, @Value("${app.timezone}") String timezone) {
    this.users = users;
    this.zone = ZoneId.of(timezone);
  }

  public void setAnalyticsService(AdminAnalyticsService analyticsService) {
    this.analyticsService = analyticsService;
  }

  @GetMapping("/stats")
  AdminDashboardStats stats() {
    return AdminDashboardStatsCalculator.calculate(users.findAll(), Instant.now(), zone);
  }

  @GetMapping("/analytics")
  ResponseEntity<?> analytics(@RequestParam(name = "range", required = false, defaultValue = "30d") String range) {
    if (analyticsService == null) {
      return ResponseEntity.ok(Map.of());
    }
    return ResponseEntity.ok(analyticsService.calculateAnalytics(range, Instant.now()));
  }

  @GetMapping("/overview-extra")
  Map<String, Object> overviewExtra() {
    Instant now = Instant.now();
    List<AppUser> allUsers = users.findAll();
    Instant inactiveThreshold = now.minus(30, ChronoUnit.DAYS);
    long inactiveUsers = 0;
    long blockedUsers = 0;
    long verifiedUsers = 0;
    long totalUsers = 0;
    for (AppUser u : allUsers) {
      if (u.isDemo) continue;
      totalUsers++;
      if (u.isBlocked(now)) blockedUsers++;
      if (u.lastLoginAt == null || u.lastLoginAt.isBefore(inactiveThreshold)) inactiveUsers++;
      if (u.emailVerified) verifiedUsers++;
    }
    return Map.of(
        "inactiveUsers", inactiveUsers,
        "blockedUsers", blockedUsers,
        "verifiedUsers", verifiedUsers,
        "totalUsers", totalUsers
    );
  }
}
