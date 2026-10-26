package com.timeflow.ratelimit;

/**
 * TIMEFLOW-FIX-30 Stage 4: a request always reserves one slot <em>before</em> it is processed
 * (so concurrent requests cannot all slip past a check-then-count race). This says when that
 * slot is handed back once the real outcome of the request is known.
 */
public enum RefundMode {
    /** Login: only <em>failed</em> attempts count, so a successful (2xx) login gives its slot back. */
    ON_SUCCESS,
    /** Demo start: only <em>successful</em> session creations count, so a non-2xx outcome gives its slot back. */
    ON_FAILURE,
    /** Signup: every request counts, whatever the outcome. */
    NEVER
}
