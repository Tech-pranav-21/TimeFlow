package com.timeflow.demo;

import static org.junit.jupiter.api.Assertions.*;

import com.timeflow.entity.AppUser;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 3: pure unit tests for DemoSessionPolicy - no Spring context, same style
 * as AppUserStatusTest for Stage 2's isBlocked/effectiveStatus.
 */
class DemoSessionPolicyTest {

    private AppUser demoUser(Instant now, Instant expiresAt, Instant lastActivity) {
        AppUser u = new AppUser("demo-x@timeflow.demo", "demo-x", "hash");
        u.isDemo = true;
        u.demoExpiresAt = expiresAt;
        u.demoLastActivityAt = lastActivity;
        return u;
    }

    @Test
    void freshlyCreatedDemoSessionIsNotExpired() {
        Instant now = Instant.now();
        AppUser u = demoUser(now, now.plus(2, ChronoUnit.HOURS), now);
        assertFalse(DemoSessionPolicy.isExpired(u, now));
    }

    @Test
    void nonDemoAccountIsNeverExpiredRegardlessOfDemoFields() {
        AppUser u = new AppUser("real@example.com", "real", "hash");
        Instant now = Instant.now();
        u.demoExpiresAt = now.minus(1, ChronoUnit.HOURS); // would be "expired" if isDemo were true
        u.demoLastActivityAt = now.minus(1, ChronoUnit.HOURS);
        assertFalse(DemoSessionPolicy.isExpired(u, now));
    }

    @Test
    void maxLifetimeElapsedExpiresEvenWithRecentActivity() {
        Instant now = Instant.now();
        AppUser u = demoUser(now, now.minus(1, ChronoUnit.MINUTES), now);
        assertTrue(DemoSessionPolicy.isExpired(u, now));
    }

    @Test
    void maxLifetimeExpiringExactlyNowIsExpired() {
        Instant now = Instant.now();
        AppUser u = demoUser(now, now, now);
        assertTrue(DemoSessionPolicy.isExpired(u, now));
    }

    @Test
    void inactivityOverThirtyMinutesExpiresEvenWithLifetimeRemaining() {
        Instant now = Instant.now();
        AppUser u = demoUser(now, now.plus(1, ChronoUnit.HOURS), now.minus(31, ChronoUnit.MINUTES));
        assertTrue(DemoSessionPolicy.isExpired(u, now));
    }

    @Test
    void inactivityExactlyThirtyMinutesIsNotYetExpired() {
        Instant now = Instant.now();
        AppUser u = demoUser(now, now.plus(1, ChronoUnit.HOURS), now.minus(30, ChronoUnit.MINUTES));
        assertFalse(DemoSessionPolicy.isExpired(u, now));
    }

    @Test
    void inactivityJustUnderThirtyMinutesIsNotExpired() {
        Instant now = Instant.now();
        AppUser u = demoUser(now, now.plus(1, ChronoUnit.HOURS), now.minus(29, ChronoUnit.MINUTES));
        assertFalse(DemoSessionPolicy.isExpired(u, now));
    }
}
