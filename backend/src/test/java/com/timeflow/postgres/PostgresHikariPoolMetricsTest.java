package com.timeflow.postgres;

import com.timeflow.admin.HikariPoolMetricsService;
import com.timeflow.security.AdminJwtService;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-hikari-metrics-test-secret-0123456789-abcdef",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
@AutoConfigureMockMvc
class PostgresHikariPoolMetricsTest {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private HikariPoolMetricsService poolMetrics;

    @Autowired
    private AdminJwtService adminJwtService;

    @Autowired
    private MockMvc mvc;

    @BeforeAll
    static void wipeDatabase() throws Exception {
        PostgresTestDatabase.wipe();
    }

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::url);
        registry.add("spring.datasource.username", PostgresTestDatabase::username);
        registry.add("spring.datasource.password", PostgresTestDatabase::password);
    }

    @Test
    void attachesBeforePoolInitAndRecordsRealAcquisitionUsageCreationAndAdminEndpoint() throws Exception {
        HikariDataSource hikari = assertInstanceOf(HikariDataSource.class, dataSource);
        assertSame(poolMetrics, hikari.getMetricsTrackerFactory());
        assertTrue(hikari.isRunning(), "HikariPool should be initialized by Flyway/JPA during boot");

        // Acquire and close a real PostgreSQL connection so acquisition, usage, and creation callbacks fire
        try (Connection conn = hikari.getConnection()) {
            assertTrue(conn.isValid(5));
        }

        Map<String, Object> snap = poolMetrics.snapshot();
        assertEquals(true, snap.get("available"));
        assertEquals(6, snap.get("maximumPoolSize"));
        assertEquals(2, snap.get("minimumIdle"));
        assertNotNull(snap.get("utilizationPercent"));
        assertNotNull(snap.get("slowAcquisitionCount"));
        assertEquals(1000L, snap.get("slowAcquisitionThresholdMs"));
        assertTrue(((Integer) snap.get("totalConnections")) >= 1);
        assertTrue(((Integer) snap.get("idleConnections")) >= 1);

        @SuppressWarnings("unchecked")
        Map<String, Object> acq = (Map<String, Object>) snap.get("acquisitionTimeMs");
        @SuppressWarnings("unchecked")
        Map<String, Object> usage = (Map<String, Object>) snap.get("usageTimeMs");
        @SuppressWarnings("unchecked")
        Map<String, Object> creation = (Map<String, Object>) snap.get("creationTimeMs");

        assertTrue(((Long) acq.get("count")) >= 1L, "Real acquisition count must be > 0");
        assertTrue(((Long) usage.get("count")) >= 1L, "Real usage count must be > 0");
        assertTrue(((Long) creation.get("count")) >= 1L, "Real creation count must be > 0");

        // Verify live admin endpoint returns real pool values and requires admin auth
        mvc.perform(get("/api/admin/system-health/pool"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/admin/system-health/pool")
                        .header("Authorization", "Bearer " + adminJwtService.issue()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.maximumPoolSize").value(6))
                .andExpect(jsonPath("$.minimumIdle").value(2))
                .andExpect(jsonPath("$.utilizationPercent").isNumber())
                .andExpect(jsonPath("$.slowAcquisitionCount").isNumber())
                .andExpect(jsonPath("$.config.keepaliveTimeMs").value(0))
                .andExpect(jsonPath("$.config.maxLifetimeMs").value(600000))
                .andExpect(jsonPath("$.acquisitionTimeMs.count").isNumber())
                .andExpect(jsonPath("$.jdbcUrl").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist());
    }
}
