package com.timeflow.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.admin.AdminSystemHealth.Reason;
import com.timeflow.admin.AdminSystemHealth.Status;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 9: the System Health check's behaviour - healthy, unhealthy, slow, hung and stuck databases, and
 * that nothing sensitive ever leaves it. The real {@link SystemHealthService} runs against a hand-written fake
 * {@link DataSource} (no Spring, no Mockito, no database), so every outcome - including a database that never
 * answers - can be produced on demand and every clock can be controlled. (The real database, real pool and real
 * transactions are PostgresAdminSystemHealthTest's.)
 */
class SystemHealthServiceTest {

    /** Fragments of the kind a real JDBC failure message carries. None of them may ever reach a result. */
    private static final String SECRET_MESSAGE =
            "Connection to db.internal.example:5432 refused. url=jdbc:postgresql://db.internal.example:5432/timeflow_prod "
                    + "user=timeflow_admin password=hunter2-super-secret";
    private static final List<String> SECRET_FRAGMENTS =
            List.of("db.internal", "5432", "jdbc", "timeflow_prod", "timeflow_admin", "hunter2", "password", "refused");

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-10-16T10:00:00Z");

    private final List<SystemHealthService> created = new ArrayList<>();

    @AfterEach
    void stopProbeThreads() {
        created.forEach(SystemHealthService::close);
    }

    // ---- the fake database --------------------------------------------------------------------

    /** What happens when the service asks the pool for a connection. */
    interface Behavior {
        Connection connect(FakeDatabase db) throws SQLException;
    }

    static final class FakeDatabase {
        final AtomicInteger getConnectionCalls = new AtomicInteger();
        final AtomicInteger isValidCalls = new AtomicInteger();
        final AtomicInteger closeCalls = new AtomicInteger();
        final AtomicInteger lastValidationTimeoutSeconds = new AtomicInteger(-1);
        /** The injected nano clock: a "slow" connection simply advances it. */
        final AtomicLong nanos = new AtomicLong(1_000_000_000L);
        volatile Behavior behavior = FakeDatabase::healthy;

        DataSource dataSource() {
            return (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {DataSource.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getConnection":
                        if (args != null && args.length > 0) {
                            throw new AssertionError("the health check must use the pool's own credentials");
                        }
                        getConnectionCalls.incrementAndGet();
                        return behavior.connect(this);
                    case "toString":
                        return "FakeDataSource";
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == args[0];
                    default:
                        throw new UnsupportedOperationException("the health check must not call DataSource." + method.getName());
                }
            });
        }

        /** A connection that answers isValid with {@code valid} after {@code takes} of (fake) time. */
        Connection connection(boolean valid, long takesMillis) {
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "isValid":
                        isValidCalls.incrementAndGet();
                        lastValidationTimeoutSeconds.set((Integer) args[0]);
                        nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(takesMillis));
                        return valid;
                    case "close":
                        closeCalls.incrementAndGet();
                        return null;
                    case "toString":
                        return "FakeConnection";
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == args[0];
                    default:
                        // A health check must not run SQL or touch any table: anything but isValid/close is a failure.
                        throw new UnsupportedOperationException("the health check must not call Connection." + method.getName());
                }
            });
        }

        static Connection healthy(FakeDatabase db) {
            return db.connection(true, 3);
        }
    }

    private SystemHealthService service(FakeDatabase db, long timeoutMs, long slowMs) {
        return service(db, () -> "1.2.3", timeoutMs, slowMs);
    }

    private SystemHealthService service(FakeDatabase db, java.util.function.Supplier<String> version, long timeoutMs, long slowMs) {
        SystemHealthService service = new SystemHealthService(db.dataSource(), version, timeoutMs, slowMs, () -> NOW, db.nanos::get, () -> 125_999L);
        created.add(service);
        return service;
    }

    // ---- healthy ------------------------------------------------------------------------------

    @Test
    void aReachableDatabaseIsUpAndTheWholeSystemIsHealthy() {
        FakeDatabase db = new FakeDatabase();

        AdminSystemHealth health = service(db, 2000, 1000).check();

        assertEquals(Status.UP, health.status());
        assertEquals(Status.UP, health.backend().status());
        assertEquals(Status.UP, health.database().status());
        assertNull(health.database().reason());
        assertEquals(3L, health.database().responseTimeMs());
    }

    @Test
    void theResultIsAlwaysEvaluatedForBothComponents() {
        AdminSystemHealth health = service(new FakeDatabase(), 2000, 1000).check();

        assertNotNull(health.backend());
        assertNotNull(health.database());
        assertEquals(AdminSystemHealth.overall(health.backend(), health.database()), health.status());
    }

    @Test
    void theCheckTimeUptimeAndVersionComeFromTheirSources() {
        AdminSystemHealth health = service(new FakeDatabase(), 2000, 1000).check();

        assertEquals("2026-10-16T10:00:00Z", health.checkedAt());
        assertEquals(125L, health.uptimeSeconds());   // 125 999 ms, rounded down
        assertEquals("1.2.3", health.version());
    }

    @Test
    void aMissingOrBlankVersionIsOmittedNotInvented() {
        assertNull(service(new FakeDatabase(), () -> null, 2000, 1000).check().version());
        assertNull(service(new FakeDatabase(), () -> "   ", 2000, 1000).check().version());
    }

    @Test
    void aVersionSourceThatFailsDoesNotBreakTheCheck() {
        AdminSystemHealth health = service(new FakeDatabase(), () -> { throw new IllegalStateException("no build info"); }, 2000, 1000).check();

        assertNull(health.version());
        assertEquals(Status.UP, health.status());
    }

    @Test
    void everyCallIsAFreshCheckNothingIsCached() {
        FakeDatabase db = new FakeDatabase();
        SystemHealthService service = service(db, 2000, 1000);

        service.check();
        service.check();
        service.check();

        assertEquals(3, db.getConnectionCalls.get());
    }

    // ---- as light as a check can be -----------------------------------------------------------

    @Test
    void onlyTheJdbcValidityCallIsMadeNoStatementIsPrepared() {
        // The fake connection throws on anything except isValid and close; a healthy result proves nothing else was called.
        FakeDatabase db = new FakeDatabase();

        AdminSystemHealth health = service(db, 2000, 1000).check();

        assertEquals(Status.UP, health.status());
        assertEquals(1, db.isValidCalls.get());
    }

    @Test
    void theConnectionIsGivenBackToThePoolWhateverTheOutcome() {
        FakeDatabase ok = new FakeDatabase();
        service(ok, 2000, 1000).check();
        assertEquals(ok.getConnectionCalls.get(), ok.closeCalls.get());

        FakeDatabase invalid = new FakeDatabase();
        invalid.behavior = d -> d.connection(false, 1);
        service(invalid, 2000, 1000).check();
        assertEquals(invalid.getConnectionCalls.get(), invalid.closeCalls.get());

        FakeDatabase throwing = new FakeDatabase();
        throwing.behavior = d -> (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class}, (p, m, a) -> {
            if (m.getName().equals("close")) {
                throwing.closeCalls.incrementAndGet();
                return null;
            }
            throw new SQLException(SECRET_MESSAGE);
        });
        service(throwing, 2000, 1000).check();
        assertEquals(1, throwing.closeCalls.get());
    }

    @Test
    void theValidationTimeoutIsDerivedFromTheConfiguredLimitAndNeverZero() {
        FakeDatabase a = new FakeDatabase();
        service(a, 3000, 1000).check();
        assertEquals(3, a.lastValidationTimeoutSeconds.get());

        FakeDatabase b = new FakeDatabase();
        service(b, 500, 100).check();
        assertEquals(1, b.lastValidationTimeoutSeconds.get(), "0 would mean 'no timeout' to JDBC");

        FakeDatabase c = new FakeDatabase();
        service(c, 3001, 1000).check();
        assertEquals(4, c.lastValidationTimeoutSeconds.get());
    }

    // ---- unhealthy ----------------------------------------------------------------------------

    @Test
    void aConnectionThatDoesNotValidateIsDownAndTheWholeSystemUnhealthy() {
        FakeDatabase db = new FakeDatabase();
        db.behavior = d -> d.connection(false, 1);

        AdminSystemHealth health = service(db, 2000, 1000).check();

        assertEquals(Status.DOWN, health.database().status());
        assertEquals(Reason.CHECK_FAILED, health.database().reason());
        assertNull(health.database().responseTimeMs(), "a failed check has no measured response");
        assertEquals(Status.DOWN, health.status());
        assertEquals(Status.UP, health.backend().status(), "the backend answered, so it is up");
    }

    @Test
    void aFailureToGetAConnectionIsDownWithAFixedReasonAndNoMessage() throws Exception {
        FakeDatabase db = new FakeDatabase();
        db.behavior = d -> { throw new SQLException(SECRET_MESSAGE); };

        AdminSystemHealth health = service(db, 2000, 1000).check();

        assertEquals(Status.DOWN, health.status());
        assertEquals(Status.DOWN, health.database().status());
        assertEquals(Reason.CHECK_FAILED, health.database().reason());
        assertNoSecrets(health);
    }

    @Test
    void anUnexpectedRuntimeFailureIsDownToo() {
        FakeDatabase db = new FakeDatabase();
        db.behavior = d -> { throw new IllegalStateException(SECRET_MESSAGE); };

        AdminSystemHealth health = service(db, 2000, 1000).check();

        assertEquals(Status.DOWN, health.database().status());
        assertEquals(Reason.CHECK_FAILED, health.database().reason());
        assertNoSecrets(health);
    }

    @Test
    void aValidationCallThatThrowsIsDownAndNoSecretEscapes() {
        FakeDatabase db = new FakeDatabase();
        db.behavior = d -> (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class}, (p, m, a) -> {
            if (m.getName().equals("close")) {
                return null;
            }
            throw new SQLException(SECRET_MESSAGE, "08006");
        });

        AdminSystemHealth health = service(db, 2000, 1000).check();

        assertEquals(Status.DOWN, health.database().status());
        assertNoSecrets(health);
    }

    @Test
    void aFailureNeverThrowsOutOfTheCheck() {
        FakeDatabase db = new FakeDatabase();
        db.behavior = d -> { throw new Error("even an Error from the driver must not become a 500"); };

        AdminSystemHealth health = service(db, 2000, 1000).check();

        assertEquals(Status.DOWN, health.database().status());
    }

    @Test
    void theDatabaseRecoversOnTheNextCheck() {
        FakeDatabase db = new FakeDatabase();
        db.behavior = d -> { throw new SQLException(SECRET_MESSAGE); };
        SystemHealthService service = service(db, 2000, 1000);

        assertEquals(Status.DOWN, service.check().status());

        db.behavior = FakeDatabase::healthy;
        assertEquals(Status.UP, service.check().status());
    }

    // ---- slow ---------------------------------------------------------------------------------

    @Test
    void aSuccessfulButSlowCheckIsDegradedNotDownAndReportsItsTime() {
        FakeDatabase db = new FakeDatabase();
        db.behavior = d -> d.connection(true, 1500);

        AdminSystemHealth health = service(db, 5000, 1000).check();

        assertEquals(Status.DEGRADED, health.database().status());
        assertEquals(Reason.SLOW_RESPONSE, health.database().reason());
        assertEquals(1500L, health.database().responseTimeMs());
        assertEquals(Status.DEGRADED, health.status());
    }

    @Test
    void theSlowThresholdIsExclusive() {
        FakeDatabase atThreshold = new FakeDatabase();
        atThreshold.behavior = d -> d.connection(true, 1000);
        assertEquals(Status.UP, service(atThreshold, 5000, 1000).check().database().status());

        FakeDatabase above = new FakeDatabase();
        above.behavior = d -> d.connection(true, 1001);
        assertEquals(Status.DEGRADED, service(above, 5000, 1000).check().database().status());
    }

    @Test
    void waitingForABusyPoolCountsTowardTheMeasuredTime() {
        // Obtaining the connection takes 1500 ms (every connection is in use), the validation itself 3 ms. The page reports
        // what an administrator would feel - the whole wait - so this is slow, not "3 ms, healthy".
        FakeDatabase db = new FakeDatabase();
        db.behavior = d -> {
            d.nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(1500));
            return d.connection(true, 3);
        };

        AdminSystemHealth health = service(db, 5000, 1000).check();

        assertEquals(Status.DEGRADED, health.database().status());
        assertEquals(Reason.SLOW_RESPONSE, health.database().reason());
        assertEquals(1503L, health.database().responseTimeMs());
    }

    // ---- hung ---------------------------------------------------------------------------------

    @Test
    void aDatabaseThatNeverAnswersIsDownAsATimeoutAndTheRequestIsNotHeldUp() throws Exception {
        FakeDatabase db = new FakeDatabase();
        CountDownLatch neverReleased = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        CountDownLatch probeEnded = new CountDownLatch(1);
        db.behavior = d -> {
            try {
                neverReleased.await();
            } catch (InterruptedException e) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
                throw new SQLException("Interrupted during connection acquisition");
            } finally {
                probeEnded.countDown();
            }
            return d.connection(true, 1);
        };
        SystemHealthService service = service(db, 150, 100);

        long started = System.nanoTime();
        AdminSystemHealth health = service.check();
        long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertEquals(Status.DOWN, health.database().status());
        assertEquals(Reason.TIMEOUT, health.database().reason());
        assertEquals(Status.DOWN, health.status());
        assertTrue(tookMs < 5000, "the request waited " + tookMs + " ms for a database that never answers");
        assertTrue(probeEnded.await(5, TimeUnit.SECONDS), "the stuck probe was not interrupted");
        assertTrue(interrupted.get());
    }

    @Test
    void afterATimeoutTheNextCheckStartsFreshAndCanSucceed() throws Exception {
        FakeDatabase db = new FakeDatabase();
        CountDownLatch neverReleased = new CountDownLatch(1);
        db.behavior = d -> {
            try {
                neverReleased.await();
            } catch (InterruptedException e) {
                throw new SQLException("Interrupted");
            }
            return d.connection(true, 1);
        };
        SystemHealthService service = service(db, 150, 100);
        assertEquals(Reason.TIMEOUT, service.check().database().reason());

        db.behavior = FakeDatabase::healthy;
        AdminSystemHealth health = eventually(service, Status.UP);

        assertEquals(Status.UP, health.status());
    }

    // ---- one check at a time, and bounded -----------------------------------------------------

    @Test
    void callersThatArriveDuringACheckShareItInsteadOfStartingAnother() throws Exception {
        FakeDatabase db = new FakeDatabase();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch probeStarted = new CountDownLatch(1);
        db.behavior = d -> {
            probeStarted.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                throw new SQLException("Interrupted");
            }
            return d.connection(true, 2);
        };
        SystemHealthService service = service(db, 10_000, 5_000);

        int callers = 6;
        List<AtomicReference<AdminSystemHealth>> results = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            AtomicReference<AdminSystemHealth> slot = new AtomicReference<>();
            results.add(slot);
            Thread thread = new Thread(() -> slot.set(service.check()), "caller-" + i);
            threads.add(thread);
        }
        threads.get(0).start();
        assertTrue(probeStarted.await(5, TimeUnit.SECONDS));
        for (int i = 1; i < callers; i++) {
            threads.get(i).start();
        }
        // Wait until every caller is parked waiting for the one shared probe, then let it finish.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!allWaiting(threads) && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertTrue(allWaiting(threads), "callers did not all reach the shared wait");
        release.countDown();
        for (Thread thread : threads) {
            thread.join(5000);
        }

        assertEquals(1, db.getConnectionCalls.get(), "concurrent callers must share one database check");
        for (AtomicReference<AdminSystemHealth> slot : results) {
            assertNotNull(slot.get());
            assertEquals(Status.UP, slot.get().status());
        }
    }

    @Test
    void aProbeStuckInACallThatIgnoresInterruptsDoesNotMakeThreadsOrTasksPileUp() throws Exception {
        FakeDatabase db = new FakeDatabase();
        AtomicBoolean unstick = new AtomicBoolean();
        db.behavior = d -> {
            // Deliberately ignores interrupts, like a driver stuck in a socket read.
            while (!unstick.get()) {
                Thread.onSpinWait();
            }
            return d.connection(true, 1);
        };
        SystemHealthService service = service(db, 100, 50);

        for (int i = 0; i < 6; i++) {
            AdminSystemHealth health = service.check();
            assertEquals(Status.DOWN, health.database().status(), "check " + i);
            assertEquals(Reason.TIMEOUT, health.database().reason(), "check " + i);
        }
        assertEquals(1, db.getConnectionCalls.get(), "only the stuck probe ever reached the database");

        unstick.set(true);
        AdminSystemHealth recovered = eventually(service, Status.UP);
        assertEquals(Status.UP, recovered.status());
    }

    @Test
    void afterShutdownACheckStillAnswersAndNeverThrows() {
        SystemHealthService service = service(new FakeDatabase(), 2000, 1000);
        service.close();

        AdminSystemHealth health = service.check();

        assertEquals(Status.DOWN, health.database().status(), "no check could run, so it must not read as healthy");
    }

    // ---- settings -----------------------------------------------------------------------------

    @Test
    void aNonPositiveLimitStopsStartupInsteadOfDisablingTheCheck() {
        FakeDatabase db = new FakeDatabase();
        assertThrows(IllegalArgumentException.class, () -> new SystemHealthService(db.dataSource(), () -> null, 0, 1000, () -> NOW, db.nanos::get, () -> 0));
        assertThrows(IllegalArgumentException.class, () -> new SystemHealthService(db.dataSource(), () -> null, 1000, 0, () -> NOW, db.nanos::get, () -> 0));
        assertThrows(IllegalArgumentException.class, () -> new SystemHealthService(db.dataSource(), () -> null, -5, 1000, () -> NOW, db.nanos::get, () -> 0));
    }

    // ---- helpers ------------------------------------------------------------------------------

    private static boolean allWaiting(List<Thread> threads) {
        for (int i = 0; i < threads.size(); i++) {
            Thread.State state = threads.get(i).getState();
            if (state != Thread.State.TIMED_WAITING && state != Thread.State.WAITING) {
                return false;
            }
        }
        return true;
    }

    /** Checks until the database reads {@code expected} (a stuck or recovering probe needs a moment), up to 5 seconds. */
    private static AdminSystemHealth eventually(SystemHealthService service, Status expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        AdminSystemHealth health = service.check();
        while (health.database().status() != expected && System.nanoTime() < deadline) {
            Thread.sleep(25);
            health = service.check();
        }
        return health;
    }

    private static void assertNoSecrets(AdminSystemHealth health) {
        String json;
        try {
            json = MAPPER.writeValueAsString(health);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        String text = (json + " " + health).toLowerCase();
        for (String fragment : SECRET_FRAGMENTS) {
            assertFalse(text.contains(fragment.toLowerCase()), "result mentions '" + fragment + "': " + text);
        }
    }
}
