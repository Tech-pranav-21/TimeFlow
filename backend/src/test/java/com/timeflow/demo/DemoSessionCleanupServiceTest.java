package com.timeflow.demo;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 3: DemoSessionCleanupService against a mocked UserRepository - same
 * mock-based unit-test style already used elsewhere in this suite (e.g.
 * AdminUserManagementHttpTest, OwnershipValidationTest), no database involved.
 */
class DemoSessionCleanupServiceTest {

    UserRepository users;
    DemoSessionCleanupService cleanup;

    @BeforeEach
    void setup() {
        users = mock(UserRepository.class);
        cleanup = new DemoSessionCleanupService(users);
    }

    private AppUser demoUser(Instant expiresAt, Instant lastActivity) {
        AppUser u = new AppUser("demo-" + java.util.UUID.randomUUID() + "@timeflow.demo", "demo-" + java.util.UUID.randomUUID(), "hash");
        u.isDemo = true;
        u.demoExpiresAt = expiresAt;
        u.demoLastActivityAt = lastActivity;
        return u;
    }

    @Test
    void deletesOnlySessionsThatHaveActuallyExpired() {
        Instant now = Instant.now();
        AppUser expiredByLifetime = demoUser(now.minus(1, ChronoUnit.MINUTES), now);
        AppUser expiredByInactivity = demoUser(now.plus(1, ChronoUnit.HOURS), now.minus(31, ChronoUnit.MINUTES));
        AppUser stillValid = demoUser(now.plus(1, ChronoUnit.HOURS), now.minus(5, ChronoUnit.MINUTES));
        when(users.findByIsDemoTrue()).thenReturn(List.of(expiredByLifetime, expiredByInactivity, stillValid));

        int removed = cleanup.cleanupExpiredDemoSessions(now);

        assertEquals(2, removed);
        verify(users).delete(expiredByLifetime);
        verify(users).delete(expiredByInactivity);
        verify(users, never()).delete(stillValid);
    }

    @Test
    void noExpiredSessionsDeletesNothing() {
        Instant now = Instant.now();
        AppUser stillValid = demoUser(now.plus(1, ChronoUnit.HOURS), now);
        when(users.findByIsDemoTrue()).thenReturn(List.of(stillValid));

        int removed = cleanup.cleanupExpiredDemoSessions(now);

        assertEquals(0, removed);
        verify(users, never()).delete(any());
    }

    @Test
    void noDemoSessionsAtAllIsANoOp() {
        when(users.findByIsDemoTrue()).thenReturn(List.of());
        assertEquals(0, cleanup.cleanupExpiredDemoSessions(Instant.now()));
        verify(users, never()).delete(any());
    }
}
