package com.timeflow.postgres;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that PostgreSQL enforces the Hikari-configured {@code statement_timeout}
 * (via {@code DB_STATEMENT_TIMEOUT_MS}) on real pooled connections.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-statement-timeout-test-secret-0123456789-abcdef",
        "app.jwt.expiry-minutes=60",
        "DB_STATEMENT_TIMEOUT_MS=500"
})
class PostgresStatementTimeoutTest {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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
    void enforcesConfiguredStatementTimeoutAndCancelsSlowQueriesWithSqlState57014() {
        HikariDataSource hikari = assertInstanceOf(HikariDataSource.class, dataSource);
        assertEquals("-c statement_timeout=500", hikari.getDataSourceProperties().getProperty("options"));

        // 1. PostgreSQL session confirms statement_timeout=500ms and short queries succeed
        String activeTimeout = jdbcTemplate.queryForObject("SHOW statement_timeout", String.class);
        assertEquals("500ms", activeTimeout);
        assertEquals(1, jdbcTemplate.queryForObject("SELECT 1", Integer.class));

        // 2. Slow query exceeding 500ms is cancelled by PostgreSQL with SQLSTATE 57014
        DataAccessException ex = assertThrows(
                DataAccessException.class,
                () -> jdbcTemplate.execute("SELECT pg_sleep(2)")
        );

        SQLException sqlEx = findSqlException(ex);
        assertNotNull(sqlEx, "Expected underlying SQLException from PostgreSQL cancellation");
        assertEquals("57014", sqlEx.getSQLState(), "Expected PostgreSQL query_canceled SQLSTATE 57014");
    }

    private static SQLException findSqlException(Throwable throwable) {
        Throwable cur = throwable;
        while (cur != null) {
            if (cur instanceof SQLException sqlEx) {
                return sqlEx;
            }
            cur = cur.getCause();
        }
        return null;
    }
}
