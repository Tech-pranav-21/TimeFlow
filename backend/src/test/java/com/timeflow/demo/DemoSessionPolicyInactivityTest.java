package com.timeflow.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.timeflow.entity.AppUser;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 10: the per-session inactivity timeout of DemoSessionPolicy. Pure unit tests, in the same style
 * as DemoSessionPolicyTest (which is unchanged and still pins the original 30-minute behaviour for sessions that carry
 * no timeout of their own).
 */
class DemoSessionPolicyInactivityTest {

    private static final Instant NOW = Instant.parse("2026-10-16T12:00:00Z");

    private static AppUser demo(Integer ownTimeoutMinutes, Duration idleFor, Duration lifetimeLeft) {
        AppUser u = new AppUser("demo-x@timeflow.demo", "demo-x", "hash");
        u.isDemo = true;
        u.demoInactivityTimeoutMinutes = ownTimeoutMinutes;
        u.demoLastActivityAt = NOW.minus(idleFor);
        u.demoExpiresAt = NOW.plus(lifetimeLeft);
        return u;
    }

    @Test
    void aSessionWithNoTimeoutOfItsOwnUsesTheOriginalThirtyMinutes() {
        AppUser legacy = demo(null, Duration.ofMinutes(29), Duration.ofHours(1));
        assertEquals(Duration.ofMinutes(30), DemoSessionPolicy.inactivityTimeout(legacy));
        assertFalse(DemoSessionPolicy.isExpired(legacy, NOW));

        AppUser legacyIdle = demo(null, Duration.ofMinutes(31), Duration.ofHours(1));
        assertTrue(DemoSessionPolicy.isExpired(legacyIdle, NOW));
    }

    @Test
    void aShorterOwnTimeoutExpiresTheSessionSoonerThanTheDefaultWould() {
        AppUser s = demo(10, Duration.ofMinutes(11), Duration.ofHours(1));
        assertEquals(Duration.ofMinutes(10), DemoSessionPolicy.inactivityTimeout(s));
        assertTrue(DemoSessionPolicy.isExpired(s, NOW));
        // The same idle time on a session without its own timeout is still alive.
        assertFalse(DemoSessionPolicy.isExpired(demo(null, Duration.ofMinutes(11), Duration.ofHours(1)), NOW));
    }

    @Test
    void aLongerOwnTimeoutKeepsTheSessionAliveLongerThanTheDefaultWould() {
        AppUser s = demo(90, Duration.ofMinutes(45), Duration.ofHours(1));
        assertFalse(DemoSessionPolicy.isExpired(s, NOW));
        assertTrue(DemoSessionPolicy.isExpired(demo(null, Duration.ofMinutes(45), Duration.ofHours(1)), NOW));
    }

    @Test
    void theBoundaryMatchesTheExistingConventionExactlyAtTheTimeoutIsStillValidAfterItIsExpired() {
        assertFalse(DemoSessionPolicy.isExpired(demo(10, Duration.ofMinutes(10), Duration.ofHours(1)), NOW));
        assertTrue(DemoSessionPolicy.isExpired(demo(10, Duration.ofMinutes(10).plusSeconds(1), Duration.ofHours(1)), NOW));
    }

    @Test
    void theMaximumLifetimeStillEndsASessionWhateverItsInactivityTimeoutIs() {
        AppUser s = demo(120, Duration.ofMinutes(1), Duration.ZERO.minusMinutes(1)); // lifetime ended a minute ago
        assertTrue(DemoSessionPolicy.isExpired(s, NOW));
    }

    @Test
    void expiresAtRemainingAndExpiringSoonUseThePerSessionTimeout() {
        // Own timeout 10 min, idle 6 min -> inactivity deadline in 4 minutes; lifetime has 1 hour left.
        AppUser s = demo(10, Duration.ofMinutes(6), Duration.ofHours(1));

        assertEquals(NOW.plus(Duration.ofMinutes(4)), DemoSessionPolicy.expiresAt(s));
        assertEquals(Duration.ofMinutes(4), DemoSessionPolicy.remaining(s, NOW));
        assertTrue(DemoSessionPolicy.isExpiringSoon(s, NOW));

        // The same session viewed as if it had the 30-minute default would have 24 minutes left and not be "soon".
        AppUser legacy = demo(null, Duration.ofMinutes(6), Duration.ofHours(1));
        assertEquals(Duration.ofMinutes(24), DemoSessionPolicy.remaining(legacy, NOW));
        assertFalse(DemoSessionPolicy.isExpiringSoon(legacy, NOW));
    }

    @Test
    void expiresAtIsTheEarlierOfLifetimeAndInactivityForASessionWithItsOwnTimeout() {
        AppUser inactivityFirst = demo(10, Duration.ofMinutes(5), Duration.ofHours(1));
        assertEquals(NOW.plus(Duration.ofMinutes(5)), DemoSessionPolicy.expiresAt(inactivityFirst));

        AppUser lifetimeFirst = demo(120, Duration.ofMinutes(1), Duration.ofMinutes(3));
        assertEquals(NOW.plus(Duration.ofMinutes(3)), DemoSessionPolicy.expiresAt(lifetimeFirst));
    }

    @Test
    void aStoredTimeoutAboveWhatAnAdministratorMayConfigureIsCappedNeverHonoured() {
        AppUser s = demo(1_000_000, Duration.ofMinutes(121), Duration.ofHours(1));
        assertEquals(Duration.ofMinutes(120), DemoSessionPolicy.inactivityTimeout(s));
        assertTrue(DemoSessionPolicy.isExpired(s, NOW), "121 idle minutes exceeds the 120-minute ceiling");
        assertFalse(DemoSessionPolicy.isExpired(demo(1_000_000, Duration.ofMinutes(119), Duration.ofHours(1)), NOW));
    }

    @Test
    void aNegativeStoredTimeoutNeverExtendsASessionItCanOnlyShortenIt() {
        AppUser s = demo(-500, Duration.ofSeconds(1), Duration.ofHours(1));
        assertEquals(Duration.ZERO, DemoSessionPolicy.inactivityTimeout(s));
        assertTrue(DemoSessionPolicy.isExpired(s, NOW));
    }

    @Test
    void aNonDemoAccountIsUnaffectedWhateverItHoldsInTheNewField() {
        AppUser real = new AppUser("real@example.com", "real", "hash");
        real.demoInactivityTimeoutMinutes = 1;
        real.demoLastActivityAt = NOW.minus(Duration.ofDays(1));

        assertFalse(DemoSessionPolicy.isExpired(real, NOW));
        assertNull(DemoSessionPolicy.expiresAt(real));
    }

    @Test
    void theDefaultConstantsAreUnchanged() {
        assertEquals(Duration.ofMinutes(30), DemoSessionPolicy.INACTIVITY_TIMEOUT);
        assertEquals(Duration.ofHours(2), DemoSessionPolicy.MAX_LIFETIME);
        assertEquals(Duration.ofMinutes(5), DemoSessionPolicy.EXPIRING_SOON_THRESHOLD);
    }
}
