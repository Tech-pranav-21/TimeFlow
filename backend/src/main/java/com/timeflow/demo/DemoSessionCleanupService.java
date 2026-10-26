package com.timeflow.demo;

import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/**
 * TIMEFLOW-FIX-30 Stage 3: actually removes an expired demo session's data.
 *
 * <p>{@code JwtAuthenticationFilter}'s per-request check (see {@link DemoSessionPolicy}) only
 * ever *denies access* the moment an expired demo token is presented again - it never deletes
 * anything. This service is what performs the deletion, so a demo session's temporary data does
 * not linger forever if that visitor's browser is simply closed and no further request ever
 * arrives (the spec explicitly rules out relying on browser/tab-close detection for this).
 *
 * <p>Deletion reuses the same mechanism {@code AdminUserController}/{@code
 * DataController#account} already use for a normal account: a single {@code users.delete(...)}.
 * Every user-owned table's {@code user_id} foreign key is {@code ON DELETE CASCADE} (see
 * V1__initial_timeflow_schema.sql, V6__fk_constraints_for_soft_references.sql), so this removes
 * exactly that one session's owned data - categories, tasks, timetable, learning areas,
 * roadmaps, time records, profile, settings - and nothing belonging to any other session or
 * real user.
 */
@Service
public class DemoSessionCleanupService {

    private final UserRepository users;

    public DemoSessionCleanupService(UserRepository users) {
        this.users = users;
    }

    /**
     * Deletes every demo session whose maximum lifetime or inactivity window has elapsed as of
     * {@code now}. A still-valid demo session is left completely untouched. Returns the number
     * of sessions removed, so callers (the scheduled sweep, and tests) can observe the effect
     * without re-querying.
     */
    @Transactional
    public int cleanupExpiredDemoSessions(Instant now) {
        List<AppUser> demoUsers = users.findByIsDemoTrue();
        int removed = 0;
        for (AppUser u : demoUsers) {
            if (DemoSessionPolicy.isExpired(u, now)) {
                users.delete(u);
                removed++;
            }
        }
        return removed;
    }
}
