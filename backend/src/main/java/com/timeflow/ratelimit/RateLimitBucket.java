package com.timeflow.ratelimit;

/**
 * TIMEFLOW-FIX-30 Stage 4: the four independently-counted limits. Each bucket has its own
 * counter per client, so e.g. a burst of signups never uses up someone's login allowance.
 * The {@link #name()} is also the {@code bucket} value stored in {@code rate_limit_counters}.
 */
public enum RateLimitBucket {
    /** POST /api/auth/login - normal user login. */
    LOGIN,
    /** POST /api/admin/auth/login - administrator login. */
    ADMIN_LOGIN,
    /** POST /api/auth/signup. */
    SIGNUP,
    /** POST /api/demo/start - public demo session creation. */
    DEMO_START
}
