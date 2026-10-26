package com.timeflow.ratelimit;

import java.time.Duration;

/**
 * TIMEFLOW-FIX-30 Stage 4: one bucket's configuration.
 *
 * @param limit    maximum number of counted requests per window per client
 * @param window   fixed window length; the window starts at the first counted request
 * @param refund   when a reserved slot is returned (see {@link RefundMode})
 * @param message  the exact, human-readable text returned to the caller with HTTP 429
 */
public record RateLimitPolicy(int limit, Duration window, RefundMode refund, String message) {

    public RateLimitPolicy {
        if (limit < 1) {
            throw new IllegalArgumentException("Rate limit must allow at least 1 request per window");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("Rate limit window must be positive");
        }
        if (refund == null || message == null || message.isBlank()) {
            throw new IllegalArgumentException("Rate limit refund mode and message are required");
        }
    }
}
