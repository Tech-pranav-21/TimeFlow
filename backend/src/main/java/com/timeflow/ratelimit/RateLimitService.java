package com.timeflow.ratelimit;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;

/**
 * TIMEFLOW-FIX-30 Stage 4: applies the per-bucket {@link RateLimitPolicy} to a
 * {@link RateLimitStore}.
 *
 * <p><b>Strategy: fixed window, reserve-then-refund.</b> The first counted request from a client
 * opens a window of the bucket's length; up to {@code limit} requests are granted inside it; the
 * next ones get HTTP 429 until the window ends, after which the counter starts over. A slot is
 * reserved <em>before</em> the request runs and handed back afterwards when the policy says that
 * outcome should not count (see {@link RefundMode}) - reserving first is what stops a burst of
 * parallel requests from all passing a "below the limit?" check before any of them is counted.
 */
public class RateLimitService {

    private final RateLimitStore store;
    private final Map<RateLimitBucket, RateLimitPolicy> policies;

    public RateLimitService(RateLimitStore store, Map<RateLimitBucket, RateLimitPolicy> policies) {
        this.store = store;
        this.policies = new EnumMap<>(policies);
        for (RateLimitBucket b : RateLimitBucket.values()) {
            if (!this.policies.containsKey(b)) {
                throw new IllegalArgumentException("No rate-limit policy configured for " + b);
            }
        }
    }

    public RateLimitPolicy policy(RateLimitBucket bucket) {
        return policies.get(bucket);
    }

    /** Reserves one slot for this client. Store failures propagate (fail closed). */
    public Decision acquire(RateLimitBucket bucket, String clientKey) {
        RateLimitPolicy p = policies.get(bucket);
        RateLimitStore.Acquisition a = store.acquire(bucket, clientKey, p.limit(), p.window());
        return new Decision(bucket, clientKey, a.allowed(), a.retryAfterSeconds(), a.windowStart());
    }

    /** Hands back a previously granted slot. No-op for a denied decision. */
    public void release(Decision decision) {
        if (decision.allowed() && decision.windowStart() != null) {
            store.release(decision.bucket(), decision.clientKey(), decision.windowStart());
        }
    }

    public record Decision(RateLimitBucket bucket, String clientKey, boolean allowed,
                           long retryAfterSeconds, Instant windowStart) {
    }
}
