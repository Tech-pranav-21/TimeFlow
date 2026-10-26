package com.timeflow.demo;

import com.timeflow.entity.AppUser;
import com.timeflow.settings.AdminSettings;

import java.time.Duration;
import java.time.Instant;

/**
 * TIMEFLOW-FIX-30 Stage 3: fixed expiration rules for a public demo session.
 *
 * <p>The spec calls for "automatic expiration only" with exactly two fixed thresholds - a
 * 30-minute inactivity timeout and a 2-hour maximum lifetime, whichever is hit first - so these
 * are plain constants here rather than a configurable {@code app.*} property, matching how
 * {@link com.timeflow.controller.AdminUserController#MAX_BAN_MINUTES} is also a fixed constant
 * rather than a setting.
 *
 * <p>TIMEFLOW-FIX-30 Stage 10: the two thresholds are still these constants for any session that does not carry its
 * own, but an administrator can now choose the values that <em>new</em> sessions are given (see {@link
 * AdminSettings}). The lifetime was already stored per session ({@code demoExpiresAt}); the inactivity timeout is now
 * stored per session too ({@code demoInactivityTimeoutMinutes}), and {@link #inactivityTimeout} reads it. Because each
 * session carries the value it was created with, changing a setting can never extend - or shorten - a session that
 * already exists, and this class stays the single place that decides when a session is over.
 *
 * <p>Kept as its own pure, dependency-free class (like {@link
 * com.timeflow.insights.AnalyticsCalculator}) so both call sites - {@code
 * JwtAuthenticationFilter} (per-request access check) and {@code DemoSessionCleanupService}
 * (periodic data deletion) - evaluate the exact same rule with no risk of drifting apart.
 */
public final class DemoSessionPolicy {

    /** The inactivity timeout of a session that carries none of its own (every session created before Stage 10). */
    public static final Duration INACTIVITY_TIMEOUT = Duration.ofMinutes(30);
    /** The default maximum lifetime; the lifetime actually given to a new session comes from the admin settings. */
    public static final Duration MAX_LIFETIME = Duration.ofHours(2);

    /**
     * TIMEFLOW-FIX-30 Stage 8: how close to its end a still-valid session must be to be flagged
     * "expiring soon" in Admin Demo Management. A display threshold only - it never changes when a
     * session actually expires.
     */
    public static final Duration EXPIRING_SOON_THRESHOLD = Duration.ofMinutes(5);

    private DemoSessionPolicy() {}

    /**
     * The inactivity timeout that applies to this particular session: the value it was created with, or the
     * {@link #INACTIVITY_TIMEOUT} default when it has none (all sessions that predate Stage 10). A stored value is
     * additionally held inside {@code [0, AdminSettings.MAX_INACTIVITY_TIMEOUT_MINUTES]}, so no stored number -
     * however it got there - can make a session outlive what an administrator is allowed to configure.
     */
    public static Duration inactivityTimeout(AppUser u) {
        if (u == null || u.demoInactivityTimeoutMinutes == null) {
            return INACTIVITY_TIMEOUT;
        }
        int minutes = Math.max(0, Math.min(u.demoInactivityTimeoutMinutes, AdminSettings.MAX_INACTIVITY_TIMEOUT_MINUTES));
        return Duration.ofMinutes(minutes);
    }

    /**
     * True once either limit has been reached as of {@code now}. Always false for a non-demo
     * account, regardless of what its (normally-null) demo fields happen to contain.
     *
     * <p>Boundary convention mirrors {@link AppUser#isBlocked(Instant)}'s treatment of {@code
     * bannedUntil}: a limit expressed as "until/expires at X" has already taken effect at the
     * exact instant X, not only strictly after it.
     */
    public static boolean isExpired(AppUser u, Instant now) {
        if (u == null || !u.isDemo) {
            return false;
        }
        if (u.demoExpiresAt != null && !u.demoExpiresAt.isAfter(now)) {
            return true;
        }
        return u.demoLastActivityAt != null && u.demoLastActivityAt.plus(inactivityTimeout(u)).isBefore(now);
    }

    // ---- TIMEFLOW-FIX-30 Stage 8: read-only views of the same two limits, for Admin Demo Management ----
    //
    // These three methods only *describe* the rule above using the same two constants and the same two
    // fields; they decide nothing about access or cleanup. They live here, next to isExpired, so there is
    // exactly one definition of "when does a demo session end" - the admin page cannot drift from what the
    // JWT filter and the cleanup sweep actually enforce.

    /**
     * The instant this session's <em>earlier</em> limit is reached - the fixed maximum lifetime or the
     * last activity plus the inactivity timeout, whichever is sooner. {@code null} for a non-demo account
     * (or a demo row with neither field set, which the seeder never produces).
     */
    public static Instant expiresAt(AppUser u) {
        if (u == null || !u.isDemo) {
            return null;
        }
        Instant byInactivity = u.demoLastActivityAt == null ? null : u.demoLastActivityAt.plus(inactivityTimeout(u));
        if (u.demoExpiresAt == null) {
            return byInactivity;
        }
        if (byInactivity == null) {
            return u.demoExpiresAt;
        }
        return u.demoExpiresAt.isBefore(byInactivity) ? u.demoExpiresAt : byInactivity;
    }

    /** Time left until {@link #expiresAt}, never negative; {@code null} when there is no deadline. */
    public static Duration remaining(AppUser u, Instant now) {
        Instant end = expiresAt(u);
        if (end == null) {
            return null;
        }
        Duration left = Duration.between(now, end);
        return left.isNegative() ? Duration.ZERO : left;
    }

    /** Still valid (per {@link #isExpired}) but within {@link #EXPIRING_SOON_THRESHOLD} of its end. */
    public static boolean isExpiringSoon(AppUser u, Instant now) {
        if (u == null || !u.isDemo || isExpired(u, now)) {
            return false;
        }
        Duration left = remaining(u, now);
        return left != null && left.compareTo(EXPIRING_SOON_THRESHOLD) <= 0;
    }
}
