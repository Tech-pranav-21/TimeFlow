package com.timeflow.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 4: the fixed-window, reserve-then-refund semantics, independent of HTTP.
 * Uses the in-memory store, which mirrors {@link JdbcRateLimitStore}'s contract; the SQL itself is
 * covered by PostgresRateLimitStoreTest (opt-in).
 */
class RateLimitServiceTest {

    private static final Duration FIFTEEN_MINUTES = Duration.ofMinutes(15);

    private final TestClock clock = new TestClock();
    private final InMemoryRateLimitStore store = new InMemoryRateLimitStore(clock);
    private final RateLimitService service = new RateLimitService(store, policies());

    private static Map<RateLimitBucket, RateLimitPolicy> policies() {
        Map<RateLimitBucket, RateLimitPolicy> m = new EnumMap<>(RateLimitBucket.class);
        m.put(RateLimitBucket.LOGIN, new RateLimitPolicy(5, FIFTEEN_MINUTES, RefundMode.ON_SUCCESS, "login"));
        m.put(RateLimitBucket.ADMIN_LOGIN, new RateLimitPolicy(5, Duration.ofHours(24), RefundMode.ON_SUCCESS, "admin"));
        m.put(RateLimitBucket.SIGNUP, new RateLimitPolicy(5, Duration.ofHours(1), RefundMode.NEVER, "signup"));
        m.put(RateLimitBucket.DEMO_START, new RateLimitPolicy(10, Duration.ofHours(1), RefundMode.ON_FAILURE, "demo"));
        m.put(RateLimitBucket.PASSWORD_RESET_VERIFY, new RateLimitPolicy(5, FIFTEEN_MINUTES, RefundMode.NEVER, "reset"));
        m.put(RateLimitBucket.USERNAME_CHECK, new RateLimitPolicy(30, Duration.ofMinutes(1), RefundMode.NEVER, "username"));
        return m;
    }

    @Test
    void firstFiveAreGrantedAndTheSixthIsDenied() {
        for (int i = 1; i <= 5; i++) {
            assertTrue(service.acquire(RateLimitBucket.LOGIN, "1.1.1.1").allowed(), "attempt " + i);
        }
        RateLimitService.Decision sixth = service.acquire(RateLimitBucket.LOGIN, "1.1.1.1");
        assertFalse(sixth.allowed());
        assertTrue(sixth.retryAfterSeconds() >= 1 && sixth.retryAfterSeconds() <= 15 * 60);
    }

    @Test
    void deniedRequestsDoNotChangeTheCounterOrExtendTheWindow() {
        for (int i = 0; i < 5; i++) {
            service.acquire(RateLimitBucket.LOGIN, "1.1.1.1");
        }
        clock.advance(Duration.ofMinutes(14));
        for (int i = 0; i < 20; i++) {
            assertFalse(service.acquire(RateLimitBucket.LOGIN, "1.1.1.1").allowed());
        }
        assertEquals(5, store.count(RateLimitBucket.LOGIN, "1.1.1.1"));
        clock.advance(Duration.ofMinutes(1)); // the window opened at t=0 ends at t=15, however many denied calls came in between
        assertTrue(service.acquire(RateLimitBucket.LOGIN, "1.1.1.1").allowed());
        assertEquals(1, store.count(RateLimitBucket.LOGIN, "1.1.1.1"));
    }

    @Test
    void theLimitStillAppliesJustBeforeTheWindowEndsAndLiftsAtTheEnd() {
        for (int i = 0; i < 5; i++) {
            service.acquire(RateLimitBucket.LOGIN, "1.1.1.1");
        }
        clock.advance(FIFTEEN_MINUTES.minusSeconds(1));
        assertFalse(service.acquire(RateLimitBucket.LOGIN, "1.1.1.1").allowed());
        clock.advance(Duration.ofSeconds(1));
        assertTrue(service.acquire(RateLimitBucket.LOGIN, "1.1.1.1").allowed());
    }

    @Test
    void clientsAndBucketsAreCountedIndependently() {
        for (int i = 0; i < 5; i++) {
            service.acquire(RateLimitBucket.LOGIN, "1.1.1.1");
        }
        assertFalse(service.acquire(RateLimitBucket.LOGIN, "1.1.1.1").allowed());
        assertTrue(service.acquire(RateLimitBucket.LOGIN, "2.2.2.2").allowed());
        assertTrue(service.acquire(RateLimitBucket.SIGNUP, "1.1.1.1").allowed());
        assertTrue(service.acquire(RateLimitBucket.ADMIN_LOGIN, "1.1.1.1").allowed());
        assertTrue(service.acquire(RateLimitBucket.DEMO_START, "1.1.1.1").allowed());
        assertTrue(service.acquire(RateLimitBucket.PASSWORD_RESET_VERIFY, "1.1.1.1").allowed());
        assertTrue(service.acquire(RateLimitBucket.USERNAME_CHECK, "1.1.1.1").allowed());
    }

    @Test
    void releasingAGrantedSlotGivesItBack() {
        RateLimitService.Decision d = null;
        for (int i = 0; i < 5; i++) {
            d = service.acquire(RateLimitBucket.LOGIN, "1.1.1.1");
        }
        assertFalse(service.acquire(RateLimitBucket.LOGIN, "1.1.1.1").allowed());
        service.release(d);
        assertTrue(service.acquire(RateLimitBucket.LOGIN, "1.1.1.1").allowed());
        assertFalse(service.acquire(RateLimitBucket.LOGIN, "1.1.1.1").allowed());
    }

    @Test
    void releasingADeniedDecisionDoesNothing() {
        for (int i = 0; i < 5; i++) {
            service.acquire(RateLimitBucket.LOGIN, "1.1.1.1");
        }
        RateLimitService.Decision denied = service.acquire(RateLimitBucket.LOGIN, "1.1.1.1");
        service.release(denied);
        assertEquals(5, store.count(RateLimitBucket.LOGIN, "1.1.1.1"));
    }

    @Test
    void aSlotFromAnExpiredWindowIsNeverSubtractedFromTheNewWindow() {
        RateLimitService.Decision old = service.acquire(RateLimitBucket.LOGIN, "1.1.1.1");
        clock.advance(FIFTEEN_MINUTES);
        service.acquire(RateLimitBucket.LOGIN, "1.1.1.1"); // opens a new window, count = 1
        service.release(old);                                // refers to the old window: ignored
        assertEquals(1, store.count(RateLimitBucket.LOGIN, "1.1.1.1"));
    }

    @Test
    void parallelRequestsCannotOvershootTheLimit() throws Exception {
        int threads = 64;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return service.acquire(RateLimitBucket.LOGIN, "1.1.1.1").allowed();
            }));
        }
        start.countDown();
        int granted = 0;
        for (Future<Boolean> f : results) {
            if (f.get(10, TimeUnit.SECONDS)) {
                granted++;
            }
        }
        pool.shutdownNow();
        assertEquals(5, granted);
    }

    @Test
    void theRequiredLimitsAreRepresentable() {
        assertEquals(Duration.ofHours(24), service.policy(RateLimitBucket.ADMIN_LOGIN).window());
        assertEquals(10, service.policy(RateLimitBucket.DEMO_START).limit());
    }

    @Test
    void invalidPoliciesAreRejectedAtStartup() {
        assertThrows(IllegalArgumentException.class, () -> new RateLimitPolicy(0, FIFTEEN_MINUTES, RefundMode.NEVER, "m"));
        assertThrows(IllegalArgumentException.class, () -> new RateLimitPolicy(5, Duration.ZERO, RefundMode.NEVER, "m"));
        assertThrows(IllegalArgumentException.class, () -> new RateLimitPolicy(5, FIFTEEN_MINUTES, RefundMode.NEVER, " "));
        Map<RateLimitBucket, RateLimitPolicy> incomplete = new EnumMap<>(RateLimitBucket.class);
        incomplete.put(RateLimitBucket.LOGIN, new RateLimitPolicy(5, FIFTEEN_MINUTES, RefundMode.NEVER, "m"));
        assertThrows(IllegalArgumentException.class, () -> new RateLimitService(store, incomplete));
    }

    @Test
    void purgeRemovesOnlyExpiredCounters() {
        service.acquire(RateLimitBucket.LOGIN, "1.1.1.1");
        service.acquire(RateLimitBucket.ADMIN_LOGIN, "1.1.1.1");
        clock.advance(Duration.ofHours(1));
        assertEquals(1, store.purgeExpired());
        assertEquals(0, store.count(RateLimitBucket.LOGIN, "1.1.1.1"));
        assertEquals(1, store.count(RateLimitBucket.ADMIN_LOGIN, "1.1.1.1"));
    }
}
