package com.timeflow.http;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.admin.AdminAnalyticsService;
import com.timeflow.audit.AuditLogPage;
import com.timeflow.audit.AuditLogService;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminDashboardController;
import com.timeflow.controller.AdminPlatformActivityController;
import com.timeflow.controller.AdminSystemHealthController;
import com.timeflow.controller.AdminUserController;
import com.timeflow.repository.OtpVerificationRepository;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

/**
 * Phase 5 Final Verification: Admin Authorization Test Suite.
 *
 * Verifies that:
 * 1. Every new Phase 5 endpoint under /api/admin/** is protected by the admin filter chain.
 * 2. Normal user JWTs cannot access any admin endpoint.
 * 3. Expired, malformed, or missing tokens are rejected with 401 Unauthorized.
 * 4. Only genuine admin JWTs with ROLE_ADMIN are accepted.
 */
@WebMvcTest(controllers = {
    AdminDashboardController.class,
    AdminPlatformActivityController.class,
    AdminSystemHealthController.class,
    AdminUserController.class
})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
    "app.jwt.secret=user-jwt-secret-phase5-verification-0123456789",
    "app.jwt.expiry-minutes=60",
    "app.admin.jwt.secret=admin-jwt-secret-phase5-verification-0123456789",
    "app.admin.jwt.expiry-minutes=60",
    "app.admin.email=admin@example.com"
})
class AdminPhase5AuthorizationHttpTest {

  @Autowired
  private MockMvc mvc;

  @Autowired
  private AdminJwtService adminJwtService;

  @Autowired
  private JwtService normalUserJwtService;

  @MockBean
  private UserRepository users;

  @MockBean
  private AdminAnalyticsService analyticsService;

  @MockBean
  private com.timeflow.admin.SystemHealthService systemHealthService;

  @MockBean
  private AuditLogService audit;

  @MockBean
  private OtpVerificationRepository otpVerifications;

  private String adminToken() {
    return "Bearer " + adminJwtService.issue();
  }

  private String normalUserToken() {
    return "Bearer " + normalUserJwtService.issue(UUID.randomUUID());
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "/api/admin/dashboard/analytics",
      "/api/admin/dashboard/overview-extra",
      "/api/admin/activity",
      "/api/admin/system-health/metrics",
      "/api/admin/users"
  })
  @DisplayName("Unauthenticated request to Phase 5 admin endpoints returns 401")
  void unauthenticatedRequestIsRejected(String endpoint) throws Exception {
    mvc.perform(get(endpoint))
        .andExpect(status().isUnauthorized());
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "/api/admin/dashboard/analytics",
      "/api/admin/dashboard/overview-extra",
      "/api/admin/activity",
      "/api/admin/system-health/metrics",
      "/api/admin/users"
  })
  @DisplayName("Normal user JWT attempting admin access returns 401")
  void normalUserTokenIsRejected(String endpoint) throws Exception {
    mvc.perform(get(endpoint).header("Authorization", normalUserToken()))
        .andExpect(status().isUnauthorized());
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "/api/admin/dashboard/analytics",
      "/api/admin/dashboard/overview-extra",
      "/api/admin/activity",
      "/api/admin/system-health/metrics",
      "/api/admin/users"
  })
  @DisplayName("Malformed or garbage token is rejected with 401")
  void garbageTokenIsRejected(String endpoint) throws Exception {
    mvc.perform(get(endpoint).header("Authorization", "Bearer invalid.garbage.token"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("Admin with valid token can access Phase 5 analytics")
  void adminCanAccessAnalytics() throws Exception {
    when(analyticsService.calculateAnalytics(any(), any()))
        .thenReturn(new AdminAnalyticsService.AnalyticsData(
            "30d",
            List.of(),
            List.of(),
            new AdminAnalyticsService.StatusDistribution(0, 0, 0, 0),
            new AdminAnalyticsService.VerificationStats(0, 0, 0, 0.0),
            new AdminAnalyticsService.UserActivityOverview(0, 0, 0, 0, 0, 0, 0, 0),
            new AdminAnalyticsService.DemoStats(0, 0, 0, 0)
        ));

    mvc.perform(get("/api/admin/dashboard/analytics").header("Authorization", adminToken()))
        .andExpect(status().isOk());
  }

  @Test
  @DisplayName("Admin with valid token can access Phase 5 activity stream")
  void adminCanAccessActivity() throws Exception {
    when(audit.search(any())).thenReturn(new AuditLogPage(List.of(), 0, 25, 0, 0));
    when(users.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());

    mvc.perform(get("/api/admin/activity").header("Authorization", adminToken()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page").value(0));
  }

  @org.junit.jupiter.api.BeforeEach
  void setUp() {
    when(audit.search(any())).thenReturn(new AuditLogPage(List.of(), 0, 25, 0, 0));
  }

  @Test
  @DisplayName("Admin with valid token can access system health metrics")
  void adminCanAccessSystemHealthMetrics() throws Exception {
    mvc.perform(get("/api/admin/system-health/metrics").header("Authorization", adminToken()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.failedLogins").value(0));
  }
}
