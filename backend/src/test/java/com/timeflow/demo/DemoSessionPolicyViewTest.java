package com.timeflow.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.timeflow.entity.AppUser;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 8: the read-only views of the Stage 3 expiry rule that Admin Demo Management uses
 * ({@code expiresAt}, {@code remaining}, {@code isExpiringSoon}). Their one job is to agree with
 * {@link DemoSessionPolicy#isExpired}, which is unchanged - several tests here pin that agreement, including at the
 * exact boundaries.
 */
class DemoSessionPolicyViewTest {

    private static final Instant NOW = Instant.parse("2026-10-06T12:00:00Z");

    /** A demo session whose last activity was {@code idle} ago and whose fixed end is {@code untilMaxLifetime} from now. */
    private static AppUser demo(Duration idle, Duration untilMaxLifetime) {
        AppUser u = new AppUser("demo-x@timeflow.demo", "demo-x", "unusable-hash");
        u.id = UUID.randomUUID();
        u.isDemo = true;
        u.demoLastActivityAt = NOW.minus(idle);
        u.demoExpiresAt = NOW.plus(untilMaxLifetime);
        return u;
    }

    @Test
    void theExpiryIsTheEarlierOfTheMaximumLifetimeAndTheInactivityDeadline() {
        // 10 minutes idle -> inactivity deadline in 20 minutes; maximum lifetime in 90 minutes: inactivity is sooner
        AppUser byInactivity = demo(Duration.ofMinutes(10), Duration.ofMinutes(90));
        assertEquals(NOW.plus(Duration.ofMinutes(20)), DemoSessionPolicy.expiresAt(byInactivity));

        // 1 minute idle -> inactivity deadline in 29 minutes; maximum lifetime in 3 minutes: the lifetime is sooner
        AppUser byLifetime = demo(Duration.ofMinutes(1), Duration.ofMinutes(3));
        assertEquals(NOW.plus(Duration.ofMinutes(3)), DemoSessionPolicy.expiresAt(byLifetime));
    }

    @Test
    void whenBothLimitsFallOnTheSameInstantThatInstantIsTheExpiry() {
        AppUser u = demo(Duration.ofMinutes(10), Duration.ofMinutes(20));
        assertEquals(NOW.plus(Duration.ofMinutes(20)), DemoSessionPolicy.expiresAt(u));
    }

    @Test
    void aRowWithOnlyOneLimitUsesThatOne() {
        AppUser onlyLifetime = demo(Duration.ZERO, Duration.ofMinutes(50));
        onlyLifetime.demoLastActivityAt = null;
        assertEquals(NOW.plus(Duration.ofMinutes(50)), DemoSessionPolicy.expiresAt(onlyLifetime));

        AppUser onlyActivity = demo(Duration.ofMinutes(5), Duration.ZERO);
        onlyActivity.demoExpiresAt = null;
        assertEquals(NOW.plus(Duration.ofMinutes(25)), DemoSessionPolicy.expiresAt(onlyActivity));

        AppUser neither = demo(Duration.ZERO, Duration.ZERO);
        neither.demoLastActivityAt = null;
        neither.demoExpiresAt = null;
        assertNull(DemoSessionPolicy.expiresAt(neither));
        assertNull(DemoSessionPolicy.remaining(neither, NOW));
        assertFalse(DemoSessionPolicy.isExpiringSoon(neither, NOW));
    }

    @Test
    void aNormalAccountOrNullHasNoDemoExpiry() {
        AppUser normal = demo(Duration.ofMinutes(1), Duration.ofMinutes(60));
        normal.isDemo = false;
        assertNull(DemoSessionPolicy.expiresAt(normal));
        assertNull(DemoSessionPolicy.remaining(normal, NOW));
        assertFalse(DemoSessionPolicy.isExpiringSoon(normal, NOW));
        assertNull(DemoSessionPolicy.expiresAt(null));
        assertFalse(DemoSessionPolicy.isExpiringSoon(null, NOW));
    }

    @Test
    void remainingTimeIsTheDistanceToTheExpiryAndNeverNegative() {
        assertEquals(Duration.ofMinutes(20), DemoSessionPolicy.remaining(demo(Duration.ofMinutes(10), Duration.ofMinutes(90)), NOW));
        // 45 minutes idle: the inactivity deadline passed 15 minutes ago
        assertEquals(Duration.ZERO, DemoSessionPolicy.remaining(demo(Duration.ofMinutes(45), Duration.ofMinutes(60)), NOW));
        // lifetime ended 1 second ago
        assertEquals(Duration.ZERO, DemoSessionPolicy.remaining(demo(Duration.ofMinutes(1), Duration.ofSeconds(-1)), NOW));
    }

    @Test
    void expiringSoonMeansValidButWithinFiveMinutesOfTheEnd() {
        assertEquals(Duration.ofMinutes(5), DemoSessionPolicy.EXPIRING_SOON_THRESHOLD);
        assertTrue(DemoSessionPolicy.isExpiringSoon(demo(Duration.ofMinutes(1), Duration.ofMinutes(4)), NOW));
        assertTrue(DemoSessionPolicy.isExpiringSoon(demo(Duration.ofMinutes(1), Duration.ofMinutes(5)), NOW), "exactly five minutes left counts");
        assertFalse(DemoSessionPolicy.isExpiringSoon(demo(Duration.ofMinutes(1), Duration.ofMinutes(5).plusSeconds(1)), NOW));
        // the inactivity side too: 26 minutes idle -> 4 minutes left
        assertTrue(DemoSessionPolicy.isExpiringSoon(demo(Duration.ofMinutes(26), Duration.ofMinutes(90)), NOW));
        assertFalse(DemoSessionPolicy.isExpiringSoon(demo(Duration.ofMinutes(10), Duration.ofMinutes(90)), NOW));
    }

    @Test
    void anExpiredSessionIsNeverExpiringSoon() {
        AppUser pastInactivity = demo(Duration.ofMinutes(31), Duration.ofMinutes(60));
        AppUser pastLifetime = demo(Duration.ofMinutes(1), Duration.ofSeconds(-1));
        assertTrue(DemoSessionPolicy.isExpired(pastInactivity, NOW));
        assertTrue(DemoSessionPolicy.isExpired(pastLifetime, NOW));
        assertFalse(DemoSessionPolicy.isExpiringSoon(pastInactivity, NOW));
        assertFalse(DemoSessionPolicy.isExpiringSoon(pastLifetime, NOW));
    }

    @Test
    void theExistingExpiryRuleIsUnchangedIncludingItsExactBoundaries() {
        // These pin Stage 3's behaviour, which Stage 8 must not move.
        AppUser lifetimeAtTheInstant = demo(Duration.ofMinutes(1), Duration.ZERO);
        assertTrue(DemoSessionPolicy.isExpired(lifetimeAtTheInstant, NOW), "the maximum lifetime ends AT its instant");
        AppUser inactivityExactly30 = demo(Duration.ofMinutes(30), Duration.ofMinutes(60));
        assertFalse(DemoSessionPolicy.isExpired(inactivityExactly30, NOW), "30 minutes idle exactly is still valid");
        assertTrue(DemoSessionPolicy.isExpired(demo(Duration.ofMinutes(30).plusSeconds(1), Duration.ofMinutes(60)), NOW));
    }

    @Test
    void theViewsAgreeWithIsExpiredAcrossAGridOfSessionsIncludingTheBoundaries() {
        long[] idleSeconds = {0, 60, 1500, 1799, 1800, 1801, 2400, 7200};
        long[] untilLifetimeSeconds = {-3600, -1, 0, 1, 299, 300, 301, 1800, 7200};
        for (long idle : idleSeconds) {
            for (long untilMax : untilLifetimeSeconds) {
                AppUser u = demo(Duration.ofSeconds(idle), Duration.ofSeconds(untilMax));
                String ctx = "idle=" + idle + "s untilLifetime=" + untilMax + "s";
                boolean expired = DemoSessionPolicy.isExpired(u, NOW);
                Duration left = DemoSessionPolicy.remaining(u, NOW);

                assertFalse(left.isNegative(), ctx);
                if (expired) {
                    assertEquals(Duration.ZERO, left, "an expired session has nothing left: " + ctx);
                    assertFalse(DemoSessionPolicy.isExpiringSoon(u, NOW), ctx);
                } else if (left.isZero()) {
                    // the only valid-with-nothing-left case is the inactivity boundary itself
                    assertEquals(1800, idle, "only exactly 30 minutes idle can be valid with zero left: " + ctx);
                }
                if (DemoSessionPolicy.isExpiringSoon(u, NOW)) {
                    assertFalse(expired, ctx);
                    assertTrue(left.compareTo(DemoSessionPolicy.EXPIRING_SOON_THRESHOLD) <= 0, ctx);
                }
                if (!expired && left.compareTo(DemoSessionPolicy.EXPIRING_SOON_THRESHOLD) <= 0) {
                    assertTrue(DemoSessionPolicy.isExpiringSoon(u, NOW), ctx);
                }
            }
        }
    }
}
