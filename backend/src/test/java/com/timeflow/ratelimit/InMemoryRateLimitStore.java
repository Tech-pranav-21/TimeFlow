package com.timeflow.ratelimit;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Test-only {@link RateLimitStore} with exactly the contract of {@link JdbcRateLimitStore}
 * (fixed window opened by the first counted request, denied calls change nothing, release only
 * applies to the window that granted the slot), driven by a {@link TestClock}. The real SQL is
 * covered separately by the opt-in PostgreSQL tests; this lets the service, interceptor and HTTP
 * behaviour be tested deterministically with no database.
 */
public class InMemoryRateLimitStore implements RateLimitStore {

    private record Key(RateLimitBucket bucket, String client) {
    }

    private static final class Counter {
        Instant windowStart;
        Instant expiresAt;
        int count;
    }

    private final TestClock clock;
    private final Map<Key, Counter> counters = new HashMap<>();

    public InMemoryRateLimitStore(TestClock clock) {
        this.clock = clock;
    }

    @Override
    public synchronized Acquisition acquire(RateLimitBucket bucket, String clientKey, int limit, Duration window) {
        Instant now = clock.now();
        Key key = new Key(bucket, clientKey);
        Counter c = counters.get(key);
        if (c == null || !c.expiresAt.isAfter(now)) {
            c = new Counter();
            c.windowStart = now;
            c.expiresAt = now.plus(window);
            c.count = 1;
            counters.put(key, c);
            return Acquisition.granted(c.windowStart);
        }
        if (c.count < limit) {
            c.count++;
            return Acquisition.granted(c.windowStart);
        }
        long seconds = (long) Math.ceil(Duration.between(now, c.expiresAt).toMillis() / 1000.0);
        return Acquisition.denied(seconds);
    }

    @Override
    public synchronized void release(RateLimitBucket bucket, String clientKey, Instant windowStart) {
        Counter c = counters.get(new Key(bucket, clientKey));
        if (c != null && c.windowStart.equals(windowStart)) {
            c.count = Math.max(0, c.count - 1);
        }
    }

    @Override
    public synchronized int purgeExpired() {
        Instant now = clock.now();
        int before = counters.size();
        counters.values().removeIf(c -> !c.expiresAt.isAfter(now));
        return before - counters.size();
    }

    public synchronized int count(RateLimitBucket bucket, String clientKey) {
        Counter c = counters.get(new Key(bucket, clientKey));
        return c == null ? 0 : c.count;
    }

    public synchronized void reset() {
        counters.clear();
    }
}
