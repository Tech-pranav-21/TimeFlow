package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.timeflow.ratelimit.JdbcRateLimitStore;
import com.timeflow.ratelimit.RateLimitBucket;
import com.timeflow.ratelimit.RateLimitStore.Acquisition;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * TIMEFLOW-FIX-30 Stage 4: runs {@link JdbcRateLimitStore}'s real SQL against a real PostgreSQL
 * database - in particular the atomic upsert under genuinely concurrent connections, which no mock or
 * in-memory store can prove. Opt-in exactly like the other Postgres tests: skipped unless
 * {@code TIMEFLOW_TEST_DATABASE_URL} is set (see {@link PostgresTestDatabase}; the database name must end
 * in {@code _it} or {@code _test} because the schema is dropped and re-created).
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
class PostgresRateLimitStoreTest {

    private static JdbcRateLimitStore store;

    @BeforeAll
    static void migrateAnEmptyDatabase() throws SQLException {
        PostgresTestDatabase.wipe();
        Flyway.configure()
                .dataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        // DriverManagerDataSource opens a fresh connection per call: concurrent callers really are separate sessions.
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password());
        store = new JdbcRateLimitStore(new NamedParameterJdbcTemplate(dataSource));
    }

    @BeforeEach
    void emptyCounters() throws SQLException {
        PostgresTestDatabase.exec("DELETE FROM rate_limit_counters");
    }

    private static final Duration FIFTEEN_MINUTES = Duration.ofMinutes(15);

    private static long storedCount(RateLimitBucket bucket, String client) throws SQLException {
        return PostgresTestDatabase.count("SELECT attempt_count FROM rate_limit_counters WHERE bucket = '"
                + bucket.name() + "' AND client_key = '" + client + "'");
    }

    @Test
    void grantsExactlyTheLimitThenDeniesWithARetryAfter() {
        for (int i = 1; i <= 5; i++) {
            assertTrue(store.acquire(RateLimitBucket.LOGIN, "203.0.113.1", 5, FIFTEEN_MINUTES).allowed(), "attempt " + i);
        }
        Acquisition sixth = store.acquire(RateLimitBucket.LOGIN, "203.0.113.1", 5, FIFTEEN_MINUTES);
        assertFalse(sixth.allowed());
        assertTrue(sixth.retryAfterSeconds() >= 1 && sixth.retryAfterSeconds() <= 15 * 60,
                "retryAfter " + sixth.retryAfterSeconds());
    }

    @Test
    void aDeniedCallChangesNothingAndDoesNotExtendTheWindow() throws SQLException {
        for (int i = 0; i < 5; i++) {
            store.acquire(RateLimitBucket.LOGIN, "203.0.113.2", 5, FIFTEEN_MINUTES);
        }
        String expiresBefore = PostgresTestDatabase.scalar("SELECT expires_at FROM rate_limit_counters WHERE client_key = '203.0.113.2'");
        for (int i = 0; i < 10; i++) {
            assertFalse(store.acquire(RateLimitBucket.LOGIN, "203.0.113.2", 5, FIFTEEN_MINUTES).allowed());
        }
        assertEquals(5, storedCount(RateLimitBucket.LOGIN, "203.0.113.2"));
        assertEquals(expiresBefore, PostgresTestDatabase.scalar("SELECT expires_at FROM rate_limit_counters WHERE client_key = '203.0.113.2'"));
    }

    @Test
    void concurrentCallsFromSeparateConnectionsNeverOvershootTheLimit() throws Exception {
        int threads = 40;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return store.acquire(RateLimitBucket.LOGIN, "203.0.113.3", 5, FIFTEEN_MINUTES).allowed();
            }));
        }
        start.countDown();
        int granted = 0;
        for (Future<Boolean> f : results) {
            if (f.get(30, TimeUnit.SECONDS)) {
                granted++;
            }
        }
        pool.shutdownNow();
        assertEquals(5, granted, "exactly the limit may be granted, however many callers race");
        assertEquals(5, storedCount(RateLimitBucket.LOGIN, "203.0.113.3"));
        assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM rate_limit_counters WHERE client_key = '203.0.113.3'"));
    }

    @Test
    void anExpiredWindowIsResetInPlaceByTheNextCall() throws SQLException {
        for (int i = 0; i < 5; i++) {
            store.acquire(RateLimitBucket.LOGIN, "203.0.113.4", 5, FIFTEEN_MINUTES);
        }
        assertFalse(store.acquire(RateLimitBucket.LOGIN, "203.0.113.4", 5, FIFTEEN_MINUTES).allowed());

        // Simulate the window having ended (no sleeping): only the stored deadline moves.
        PostgresTestDatabase.exec("UPDATE rate_limit_counters SET expires_at = now() - interval '1 second' WHERE client_key = '203.0.113.4'");

        assertTrue(store.acquire(RateLimitBucket.LOGIN, "203.0.113.4", 5, FIFTEEN_MINUTES).allowed());
        assertEquals(1, storedCount(RateLimitBucket.LOGIN, "203.0.113.4"));
    }

    @Test
    void releaseGivesBackTheSlotOfTheCurrentWindowOnly() throws SQLException {
        Acquisition first = store.acquire(RateLimitBucket.LOGIN, "203.0.113.5", 5, FIFTEEN_MINUTES);
        store.acquire(RateLimitBucket.LOGIN, "203.0.113.5", 5, FIFTEEN_MINUTES);
        assertEquals(2, storedCount(RateLimitBucket.LOGIN, "203.0.113.5"));

        store.release(RateLimitBucket.LOGIN, "203.0.113.5", first.windowStart());
        assertEquals(1, storedCount(RateLimitBucket.LOGIN, "203.0.113.5"));

        // New window: a release that refers to the old one must be ignored.
        PostgresTestDatabase.exec("UPDATE rate_limit_counters SET expires_at = now() - interval '1 second' WHERE client_key = '203.0.113.5'");
        Acquisition next = store.acquire(RateLimitBucket.LOGIN, "203.0.113.5", 5, FIFTEEN_MINUTES);
        assertNotEquals(first.windowStart(), next.windowStart());
        store.release(RateLimitBucket.LOGIN, "203.0.113.5", first.windowStart());
        assertEquals(1, storedCount(RateLimitBucket.LOGIN, "203.0.113.5"));
    }

    @Test
    void releaseNeverGoesBelowZero() throws SQLException {
        Acquisition a = store.acquire(RateLimitBucket.LOGIN, "203.0.113.6", 5, FIFTEEN_MINUTES);
        store.release(RateLimitBucket.LOGIN, "203.0.113.6", a.windowStart());
        store.release(RateLimitBucket.LOGIN, "203.0.113.6", a.windowStart());
        assertEquals(0, storedCount(RateLimitBucket.LOGIN, "203.0.113.6"));
    }

    @Test
    void bucketsAndClientsHaveSeparateCounters() {
        for (int i = 0; i < 5; i++) {
            store.acquire(RateLimitBucket.LOGIN, "203.0.113.7", 5, FIFTEEN_MINUTES);
        }
        assertFalse(store.acquire(RateLimitBucket.LOGIN, "203.0.113.7", 5, FIFTEEN_MINUTES).allowed());
        assertTrue(store.acquire(RateLimitBucket.LOGIN, "203.0.113.8", 5, FIFTEEN_MINUTES).allowed());
        assertTrue(store.acquire(RateLimitBucket.SIGNUP, "203.0.113.7", 5, Duration.ofHours(1)).allowed());
        assertTrue(store.acquire(RateLimitBucket.ADMIN_LOGIN, "203.0.113.7", 5, Duration.ofHours(24)).allowed());
    }

    @Test
    void purgeDeletesOnlyExpiredCounters() throws SQLException {
        store.acquire(RateLimitBucket.LOGIN, "203.0.113.9", 5, FIFTEEN_MINUTES);
        store.acquire(RateLimitBucket.LOGIN, "203.0.113.10", 5, FIFTEEN_MINUTES);
        PostgresTestDatabase.exec("UPDATE rate_limit_counters SET expires_at = now() - interval '1 minute' WHERE client_key = '203.0.113.9'");
        assertEquals(1, store.purgeExpired());
        assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM rate_limit_counters"));
        assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM rate_limit_counters WHERE client_key = '203.0.113.9'"));
    }

    @Test
    void theLongAdminWindowIsStoredAsTwentyFourHours() throws SQLException {
        store.acquire(RateLimitBucket.ADMIN_LOGIN, "203.0.113.11", 5, Duration.ofHours(24));
        assertEquals(24 * 3600, PostgresTestDatabase.count(
                "SELECT round(extract(epoch FROM (expires_at - window_start)))::bigint FROM rate_limit_counters WHERE client_key = '203.0.113.11'"));
    }
}
