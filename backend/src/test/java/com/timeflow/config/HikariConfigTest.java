package com.timeflow.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.*;

class HikariConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
            .withPropertyValues(
                    "DATABASE_URL=jdbc:postgresql://localhost:5432/timeflow",
                    "DATABASE_USERNAME=timeflow",
                    "DATABASE_PASSWORD=test-only"
            );

    @Test
    void loadsApprovedHikariDefaultsFromApplicationYml() {
        contextRunner.run(context -> {
            assertNull(context.getStartupFailure());
            HikariDataSource ds = context.getBean(HikariDataSource.class);
            assertEquals(2, ds.getMinimumIdle());
            assertEquals(6, ds.getMaximumPoolSize());
            assertEquals(15_000L, ds.getConnectionTimeout());
            assertEquals(300_000L, ds.getIdleTimeout());
            assertEquals(600_000L, ds.getMaxLifetime());
            assertEquals(5_000L, ds.getValidationTimeout());
            assertEquals(10_000L, ds.getLeakDetectionThreshold());
            assertEquals(0L, ds.getKeepaliveTime());
            assertEquals("10", String.valueOf(ds.getDataSourceProperties().get("connectTimeout")));
            assertEquals("30", String.valueOf(ds.getDataSourceProperties().get("socketTimeout")));
            assertEquals("-c statement_timeout=15000", String.valueOf(ds.getDataSourceProperties().get("options")));
        });
    }

    @Test
    void environmentVariablesOverrideHikariDefaults() {
        contextRunner
                .withPropertyValues(
                        "HIKARI_MINIMUM_IDLE=1",
                        "HIKARI_MAXIMUM_POOL_SIZE=4",
                        "HIKARI_CONNECTION_TIMEOUT_MS=20000",
                        "HIKARI_IDLE_TIMEOUT_MS=180000",
                        "HIKARI_MAX_LIFETIME_MS=900000",
                        "HIKARI_VALIDATION_TIMEOUT_MS=3000",
                        "HIKARI_LEAK_DETECTION_THRESHOLD_MS=0",
                        "HIKARI_KEEPALIVE_TIME_MS=120000",
                        "DB_CONNECT_TIMEOUT_SECONDS=5",
                        "DB_SOCKET_TIMEOUT_SECONDS=20",
                        "DB_STATEMENT_TIMEOUT_MS=8000"
                )
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    HikariDataSource ds = context.getBean(HikariDataSource.class);
                    assertEquals(1, ds.getMinimumIdle());
                    assertEquals(4, ds.getMaximumPoolSize());
                    assertEquals(20_000L, ds.getConnectionTimeout());
                    assertEquals(180_000L, ds.getIdleTimeout());
                    assertEquals(900_000L, ds.getMaxLifetime());
                    assertEquals(3_000L, ds.getValidationTimeout());
                    assertEquals(0L, ds.getLeakDetectionThreshold());
                    assertEquals(120_000L, ds.getKeepaliveTime());
                    assertEquals("5", String.valueOf(ds.getDataSourceProperties().get("connectTimeout")));
                    assertEquals("20", String.valueOf(ds.getDataSourceProperties().get("socketTimeout")));
                    assertEquals("-c statement_timeout=8000", String.valueOf(ds.getDataSourceProperties().get("options")));
                });
    }

    @Test
    void invalidOrInconsistentPoolSettingsAreRejectedOrClampedSafely() {
        // 1. maximumPoolSize <= 0 is rejected by HikariConfig and by Spring Boot binding
        HikariConfig zeroMax = baseHikariConfig();
        assertThrows(IllegalArgumentException.class, () -> zeroMax.setMaximumPoolSize(0));
        contextRunner
                .withPropertyValues("HIKARI_MAXIMUM_POOL_SIZE=0")
                .run(context -> assertNotNull(context.getStartupFailure()));

        // 2. minimumIdle > maximumPoolSize: HikariConfig.validate() clamps minimumIdle to maximumPoolSize
        HikariConfig minExceedsMax = baseHikariConfig();
        minExceedsMax.setMaximumPoolSize(4);
        minExceedsMax.setMinimumIdle(8);
        minExceedsMax.validate();
        assertEquals(4, minExceedsMax.getMinimumIdle());

        // 3. maxLifetime < 30000 ms (non-zero) is clamped safely to default 1800000 ms by HikariConfig.validate()
        HikariConfig tooShortLifetime = baseHikariConfig();
        tooShortLifetime.setMaxLifetime(10_000L);
        tooShortLifetime.validate();
        assertEquals(1_800_000L, tooShortLifetime.getMaxLifetime());

        // 4. keepaliveTime >= maxLifetime is disabled safely by HikariConfig.validate()
        HikariConfig keepaliveExceedsLifetime = baseHikariConfig();
        keepaliveExceedsLifetime.setMaxLifetime(600_000L);
        keepaliveExceedsLifetime.setKeepaliveTime(600_000L);
        keepaliveExceedsLifetime.validate();
        assertEquals(0L, keepaliveExceedsLifetime.getKeepaliveTime());
    }

    private static HikariConfig baseHikariConfig() {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl("jdbc:postgresql://localhost:5432/timeflow");
        cfg.setUsername("timeflow");
        cfg.setPassword("test-only");
        cfg.setMinimumIdle(2);
        cfg.setMaximumPoolSize(6);
        cfg.setConnectionTimeout(15_000L);
        cfg.setIdleTimeout(300_000L);
        cfg.setMaxLifetime(600_000L);
        cfg.setValidationTimeout(5_000L);
        cfg.setLeakDetectionThreshold(10_000L);
        cfg.setKeepaliveTime(0L);
        return cfg;
    }
}
