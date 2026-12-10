package com.timeflow.http;

import com.timeflow.admin.AdminSystemHealth;
import com.timeflow.admin.HikariPoolMetricsService;
import com.timeflow.admin.SystemHealthService;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminSystemHealthController;
import com.timeflow.controller.HealthController;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {AdminSystemHealthController.class, HealthController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-pool-metrics-http-test-secret-0123456789",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class AdminPoolMetricsHttpTest {

    private static final String POOL_PATH = "/api/admin/system-health/pool";

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminJwtService adminJwtService;

    @Autowired
    JwtService jwtService;

    @MockBean
    UserRepository users;

    @MockBean
    SystemHealthService health;

    @MockBean
    HikariPoolMetricsService poolMetrics;

    @Test
    void unauthenticatedCallerCannotAccessPoolMetrics() throws Exception {
        mvc.perform(get(POOL_PATH))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ordinaryUserCannotAccessPoolMetrics() throws Exception {
        AppUser normalUser = new AppUser("user@example.com", "user", "hash");
        normalUser.id = UUID.randomUUID();
        when(users.findById(normalUser.id)).thenReturn(Optional.of(normalUser));
        String userToken = "Bearer " + jwtService.issue(normalUser.id);

        mvc.perform(get(POOL_PATH).header("Authorization", userToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void authorizedAdminCanAccessPoolMetricsWithoutSensitiveFields() throws Exception {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("available", true);
        snapshot.put("activeConnections", 1);
        snapshot.put("idleConnections", 2);
        snapshot.put("pendingThreads", 0);
        snapshot.put("totalConnections", 3);
        snapshot.put("maximumPoolSize", 6);
        snapshot.put("minimumIdle", 2);
        snapshot.put("utilizationPercent", 16.67);
        snapshot.put("connectionTimeoutCount", 0L);
        snapshot.put("slowAcquisitionCount", 0L);
        snapshot.put("slowAcquisitionThresholdMs", 1000L);
        snapshot.put("acquisitionTimeMs", Map.of("count", 4L, "avgMs", 1.25, "maxMs", 3.1, "totalMs", 5.0));
        snapshot.put("usageTimeMs", Map.of("count", 4L, "avgMs", 2.0, "maxMs", 5.0, "totalMs", 8.0));
        snapshot.put("creationTimeMs", Map.of("count", 3L, "avgMs", 15.0, "maxMs", 22.0, "totalMs", 45.0));
        snapshot.put("config", Map.of(
                "keepaliveTimeMs", 0L,
                "maxLifetimeMs", 600000L,
                "connectionTimeoutMs", 15000L,
                "leakDetectionThresholdMs", 10000L
        ));
        when(poolMetrics.snapshot()).thenReturn(snapshot);

        mvc.perform(get(POOL_PATH).header("Authorization", "Bearer " + adminJwtService.issue()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.activeConnections").value(1))
                .andExpect(jsonPath("$.idleConnections").value(2))
                .andExpect(jsonPath("$.pendingThreads").value(0))
                .andExpect(jsonPath("$.maximumPoolSize").value(6))
                .andExpect(jsonPath("$.minimumIdle").value(2))
                .andExpect(jsonPath("$.utilizationPercent").value(16.67))
                .andExpect(jsonPath("$.connectionTimeoutCount").value(0))
                .andExpect(jsonPath("$.slowAcquisitionCount").value(0))
                .andExpect(jsonPath("$.slowAcquisitionThresholdMs").value(1000))
                .andExpect(jsonPath("$.config.keepaliveTimeMs").value(0))
                .andExpect(jsonPath("$.config.maxLifetimeMs").value(600000))
                .andExpect(jsonPath("$.config.connectionTimeoutMs").value(15000))
                .andExpect(jsonPath("$.config.leakDetectionThresholdMs").value(10000))
                .andExpect(jsonPath("$.acquisitionTimeMs.count").value(4))
                .andExpect(jsonPath("$.usageTimeMs.count").value(4))
                .andExpect(jsonPath("$.creationTimeMs.count").value(3))
                .andExpect(jsonPath("$.jdbcUrl").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.username").doesNotExist());
    }

    @Test
    void publicHealthAndAdminSystemHealthRemainIntact() throws Exception {
        when(health.check()).thenReturn(new AdminSystemHealth(
                AdminSystemHealth.Status.UP, "2026-12-08T00:00:00Z", "1.0.0", 10L,
                AdminSystemHealth.Component.up(), AdminSystemHealth.Component.up(2L)
        ));

        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));

        mvc.perform(get("/api/admin/system-health")
                        .header("Authorization", "Bearer " + adminJwtService.issue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
