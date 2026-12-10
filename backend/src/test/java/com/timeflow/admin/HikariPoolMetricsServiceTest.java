package com.timeflow.admin;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import com.zaxxer.hikari.metrics.IMetricsTracker;
import com.zaxxer.hikari.metrics.PoolStats;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HikariPoolMetricsServiceTest {

    @Test
    void attachesToAutoConfiguredHikariDataSourceWithoutCustomDataSourceBean() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
                .withBean(HikariPoolMetricsService.class)
                .withPropertyValues(
                        "DATABASE_URL=jdbc:postgresql://localhost:5432/timeflow",
                        "DATABASE_USERNAME=timeflow",
                        "DATABASE_PASSWORD=test-only"
                )
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    HikariDataSource ds = context.getBean(HikariDataSource.class);
                    HikariPoolMetricsService metrics = context.getBean(HikariPoolMetricsService.class);

                    assertSame(metrics, ds.getMetricsTrackerFactory());
                    Map<String, Object> snap = metrics.snapshot();
                    assertEquals(true, snap.get("available"));
                    assertEquals(6, snap.get("maximumPoolSize"));
                    assertEquals(2, snap.get("minimumIdle"));
                });
    }

    @Test
    void reportsPoolMxBeanCountsAndRecordedTimingMetricsWithoutSensitiveFields() {
        HikariPoolMetricsService service = new HikariPoolMetricsService(2L);
        HikariDataSource ds = mock(HikariDataSource.class);
        HikariPoolMXBean mxBean = mock(HikariPoolMXBean.class);
        when(ds.isRunning()).thenReturn(true);
        when(ds.getMaximumPoolSize()).thenReturn(6);
        when(ds.getMinimumIdle()).thenReturn(2);
        when(ds.getKeepaliveTime()).thenReturn(0L);
        when(ds.getMaxLifetime()).thenReturn(600_000L);
        when(ds.getConnectionTimeout()).thenReturn(15_000L);
        when(ds.getLeakDetectionThreshold()).thenReturn(10_000L);
        when(ds.getHikariPoolMXBean()).thenReturn(mxBean);
        when(mxBean.getActiveConnections()).thenReturn(3);
        when(mxBean.getIdleConnections()).thenReturn(2);
        when(mxBean.getThreadsAwaitingConnection()).thenReturn(1);
        when(mxBean.getTotalConnections()).thenReturn(5);

        service.postProcessBeforeInitialization(ds, "dataSource");
        IMetricsTracker tracker = service.create("HikariPool-1", mock(PoolStats.class));

        tracker.recordConnectionCreatedMillis(24);
        tracker.recordConnectionAcquiredNanos(1_500_000L);
        tracker.recordConnectionAcquiredNanos(3_500_000L);
        tracker.recordConnectionUsageMillis(12);
        tracker.recordConnectionTimeout();

        Map<String, Object> snap = service.snapshot();
        assertEquals(true, snap.get("available"));
        assertEquals(3, snap.get("activeConnections"));
        assertEquals(2, snap.get("idleConnections"));
        assertEquals(1, snap.get("pendingThreads"));
        assertEquals(5, snap.get("totalConnections"));
        assertEquals(6, snap.get("maximumPoolSize"));
        assertEquals(2, snap.get("minimumIdle"));
        assertEquals(50.0, (Double) snap.get("utilizationPercent"), 0.01);
        assertEquals(1L, snap.get("connectionTimeoutCount"));
        assertEquals(1L, snap.get("slowAcquisitionCount"));
        assertEquals(2L, snap.get("slowAcquisitionThresholdMs"));

        @SuppressWarnings("unchecked")
        Map<String, Object> cfg = (Map<String, Object>) snap.get("config");
        assertEquals(0L, cfg.get("keepaliveTimeMs"));
        assertEquals(600_000L, cfg.get("maxLifetimeMs"));
        assertEquals(15_000L, cfg.get("connectionTimeoutMs"));
        assertEquals(10_000L, cfg.get("leakDetectionThresholdMs"));

        @SuppressWarnings("unchecked")
        Map<String, Object> acq = (Map<String, Object>) snap.get("acquisitionTimeMs");
        assertEquals(2L, acq.get("count"));
        assertEquals(2.5, (Double) acq.get("avgMs"), 0.01);
        assertEquals(3.5, (Double) acq.get("maxMs"), 0.01);

        @SuppressWarnings("unchecked")
        Map<String, Object> usage = (Map<String, Object>) snap.get("usageTimeMs");
        assertEquals(1L, usage.get("count"));
        assertEquals(12.0, (Double) usage.get("maxMs"), 0.01);

        @SuppressWarnings("unchecked")
        Map<String, Object> creation = (Map<String, Object>) snap.get("creationTimeMs");
        assertEquals(1L, creation.get("count"));
        assertEquals(24.0, (Double) creation.get("maxMs"), 0.01);

        // Must never expose credentials or connection strings
        assertFalse(snap.containsKey("jdbcUrl"));
        assertFalse(snap.containsKey("url"));
        assertFalse(snap.containsKey("username"));
        assertFalse(snap.containsKey("password"));
    }

    @Test
    void recordsRealConnectionTimeoutWhenPoolIsExhausted() throws Exception {
        String url = System.getenv("TIMEFLOW_TEST_DATABASE_URL");
        if (url == null || url.isBlank()) {
            return; // Opt-in when test PostgreSQL is configured
        }
        HikariPoolMetricsService service = new HikariPoolMetricsService();
        try (HikariDataSource ds = new HikariDataSource()) {
            ds.setJdbcUrl(url);
            ds.setUsername(System.getenv("TIMEFLOW_TEST_DATABASE_USERNAME"));
            ds.setPassword(System.getenv("TIMEFLOW_TEST_DATABASE_PASSWORD"));
            ds.setMaximumPoolSize(1);
            ds.setMinimumIdle(1);
            ds.setConnectionTimeout(250);
            service.postProcessBeforeInitialization(ds, "testDataSource");

            try (var held = ds.getConnection()) {
                assertTrue(held.isValid(2));
                assertThrows(java.sql.SQLTransientConnectionException.class, ds::getConnection);
            }

            Map<String, Object> snap = service.snapshot();
            assertEquals(1L, snap.get("connectionTimeoutCount"));
        }
    }
}
