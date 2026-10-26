package com.timeflow.ratelimit;

import java.time.Duration;
import java.time.Instant;

/**
 * TIMEFLOW-FIX-30 Stage 4: storage for fixed-window counters. The production implementation is
 * {@link JdbcRateLimitStore} (the application's own PostgreSQL database, shared by every backend
 * instance); tests use an in-memory implementation.
 *
 * <p>Implementations must make {@link #acquire} atomic: two concurrent calls for the same
 * (bucket, client) must never both be granted the last remaining slot.
 */
public interface RateLimitStore {

    /**
     * Atomically reserves one slot for {@code clientKey} in {@code bucket}.
     * <ul>
     *   <li>No live window: a new window of length {@code window} starts now, count = 1, granted.</li>
     *   <li>Live window with count &lt; {@code limit}: count is incremented, granted.</li>
     *   <li>Live window with count &gt;= {@code limit}: nothing is changed (a denied request never
     *       extends or re-arms the window), denied.</li>
     * </ul>
     */
    Acquisition acquire(RateLimitBucket bucket, String clientKey, int limit, Duration window);

    /**
     * Hands back a slot previously granted by {@link #acquire}. Only applies if the window that
     * granted it is still the current one - a slot from an already-expired window is never
     * subtracted from a newer window.
     */
    void release(RateLimitBucket bucket, String clientKey, Instant windowStart);

    /** Deletes counters whose window has expired. Returns the number of rows removed. */
    int purgeExpired();

    /**
     * @param allowed           whether the slot was granted
     * @param windowStart       identifies the window that granted the slot (null when denied)
     * @param retryAfterSeconds when denied: whole seconds until the current window ends (at least 1)
     */
    record Acquisition(boolean allowed, Instant windowStart, long retryAfterSeconds) {
        public static Acquisition granted(Instant windowStart) {
            return new Acquisition(true, windowStart, 0);
        }

        public static Acquisition denied(long retryAfterSeconds) {
            return new Acquisition(false, null, Math.max(1, retryAfterSeconds));
        }
    }
}
