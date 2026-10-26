package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.timeflow.admin.AdminDemoSession;
import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditLogService;
import com.timeflow.audit.AuditResult;
import com.timeflow.audit.InMemoryAuditLogStore;
import com.timeflow.audit.InMemoryAuditLogStore.Row;
import com.timeflow.audit.RecordingTransactionManager;
import com.timeflow.demo.DemoSessionCleanupService;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;

/**
 * TIMEFLOW-FIX-30 Stage 8: Admin Demo Management's behaviour - listing, ending one session, cleanup - with the real
 * {@link AdminDemoController}, the real {@link DemoSessionCleanupService} (the code the scheduled sweep runs) and the
 * real {@link AuditLogService}. Only storage is a fake: a small in-memory user "table" behind a hand-written
 * repository that fails the test on any call a controller should not make. (The SQL of the guarded delete, the
 * cascade and the real transactions are PostgresDemoManagementTest's.)
 */
class AdminDemoControllerTest {

    private static final Instant NOW = Instant.now();

    final InMemoryAuditLogStore store = new InMemoryAuditLogStore();
    final RecordingTransactionManager tx = new RecordingTransactionManager();
    final AuditLogService audit = new AuditLogService(store, tx, "admin@example.com");

    /** Repository calls and audit inserts, in the order they happened. */
    final List<String> events = new ArrayList<>();
    final Map<UUID, AppUser> db = new LinkedHashMap<>();
    /** When set, the guarded delete finds nothing even though findById did - another admin / the sweep got there first. */
    boolean endedConcurrently;
    RuntimeException flushFailure;

    final UserRepository users = fakeUsers();
    final AdminDemoController controller = new AdminDemoController(users, new DemoSessionCleanupService(users), audit);

    @BeforeEach
    void observeAuditInserts() {
        store.onInsert = row -> events.add("audit:" + row.event().action() + ":" + row.event().result());
    }

    // ---------------------------------------------------------------- fixtures

    /** A demo session that started {@code age} ago and was last active {@code idle} ago. */
    private AppUser demo(String label, Duration age, Duration idle) {
        AppUser u = new AppUser("demo-" + label + "@timeflow.demo", "demo-" + label, "unusable-hash");
        u.id = UUID.randomUUID();
        u.isDemo = true;
        u.createdAt = NOW.minus(age);
        u.demoLastActivityAt = NOW.minus(idle);
        u.demoExpiresAt = u.createdAt.plus(Duration.ofHours(2));
        db.put(u.id, u);
        return u;
    }

    private AppUser activeDemo(String label) {
        return demo(label, Duration.ofMinutes(5), Duration.ofMinutes(1));
    }

    private AppUser expiredDemo(String label) {
        return demo(label, Duration.ofMinutes(90), Duration.ofMinutes(45));
    }

    private AppUser normalUser(String email) {
        AppUser u = new AppUser(email, email.substring(0, email.indexOf('@')), "stored-password-hash");
        u.id = UUID.randomUUID();
        u.createdAt = NOW.minus(Duration.ofDays(2));
        db.put(u.id, u);
        return u;
    }

    private UserRepository fakeUsers() {
        return (UserRepository) Proxy.newProxyInstance(UserRepository.class.getClassLoader(), new Class<?>[] {UserRepository.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "findById":
                            events.add("findById");
                            return Optional.ofNullable(db.get(args[0]));
                        case "findByIsDemoTrue":
                            events.add("findByIsDemoTrue");
                            return db.values().stream().filter(u -> u.isDemo).toList();
                        case "deleteDemoSessionById": {
                            events.add("deleteDemoSessionById");
                            UUID id = (UUID) args[0];
                            AppUser row = db.get(id);
                            if (endedConcurrently) {
                                db.remove(id);
                                return 0;
                            }
                            // what the real statement does: delete only if the row exists AND is a demo session
                            if (row != null && row.isDemo) {
                                db.remove(id);
                                return 1;
                            }
                            return 0;
                        }
                        case "delete":
                            events.add("delete");
                            db.remove(((AppUser) args[0]).id);
                            return null;
                        case "flush":
                            events.add("flush");
                            if (flushFailure != null) {
                                throw flushFailure;
                            }
                            return null;
                        case "toString":
                            return "FakeUsers";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        default:
                            throw new UnsupportedOperationException("unexpected repository call: " + method.getName());
                    }
                });
    }

    private Row onlyRow(AuditAction action, AuditResult result) {
        Row row = store.only();
        assertEquals(action, row.event().action());
        assertEquals(result, row.event().result());
        assertEquals("admin@example.com", row.adminIdentity());
        return row;
    }

    // ---------------------------------------------------------------- listing

    @Test
    void listShowsEverySessionWithItsStatusAndSummary() {
        activeDemo("a");
        activeDemo("b");
        demo("soon", Duration.ofMinutes(40), Duration.ofMinutes(27));
        expiredDemo("old");

        AdminDemoSession.Response r = controller.list();

        assertEquals(new AdminDemoSession.Summary(4, 3, 1, 1), r.summary());
        assertEquals(4, r.sessions().size());
        assertFalse(r.truncated());
    }

    @Test
    void listNeverIncludesRegisteredUsers() {
        AppUser registered = normalUser("registered@example.com");
        AppUser demo = activeDemo("only");

        AdminDemoSession.Response r = controller.list();

        assertEquals(List.of(demo.id.toString()), r.sessions().stream().map(AdminDemoSession::id).toList());
        assertEquals(1, r.summary().total());
        assertFalse(r.sessions().stream().anyMatch(s -> s.id().equals(registered.id.toString())));
    }

    @Test
    void listIsReadOnlyAndNotAudited() {
        activeDemo("a");
        events.clear();

        controller.list();

        assertEquals(List.of("findByIsDemoTrue"), events, "only a read - no delete, save or audit");
        assertTrue(store.rows().isEmpty(), "listing is not audited, like the Users list and the Dashboard");
    }

    @Test
    void anEmptyListIsAnEmptyListNotAnError() {
        AdminDemoSession.Response r = controller.list();
        assertTrue(r.sessions().isEmpty());
        assertEquals(new AdminDemoSession.Summary(0, 0, 0, 0), r.summary());
    }

    // ---------------------------------------------------------------- ending one session

    @Test
    void endingASessionDeletesItAndRecordsDemoSessionTerminated() {
        AppUser demo = activeDemo("target");
        AppUser other = activeDemo("other");

        Map<String, Object> response = controller.terminate(demo.id);

        assertEquals(Map.of("id", demo.id.toString(), "terminated", true), response);
        assertFalse(db.containsKey(demo.id), "the session is gone");
        assertTrue(db.containsKey(other.id), "other demo sessions are untouched");
        Row row = onlyRow(AuditAction.DEMO_SESSION_TERMINATED, AuditResult.SUCCESS);
        assertEquals(demo.id, row.event().targetUserId());
        assertEquals("demo-target@timeflow.demo", row.event().targetUserIdentifier());
        assertEquals("Demo session ended (status was ACTIVE)", row.event().details());
    }

    @Test
    void endingASessionAlsoWorksOnAnExpiredNotYetSweptOneAndSaysSo() {
        AppUser expired = expiredDemo("late");

        controller.terminate(expired.id);

        assertFalse(db.containsKey(expired.id));
        assertEquals("Demo session ended (status was EXPIRED)", onlyRow(AuditAction.DEMO_SESSION_TERMINATED, AuditResult.SUCCESS).event().details());
    }

    @Test
    void theEndRecordJoinsTheRequestsOwnTransactionAndIsWrittenOnlyAfterTheDeleteRemovedARow() {
        AppUser demo = activeDemo("order");
        events.clear();

        controller.terminate(demo.id);

        assertEquals(List.of("findById", "deleteDemoSessionById", "audit:DEMO_SESSION_TERMINATED:SUCCESS"), events);
        assertEquals(List.of(TransactionDefinition.PROPAGATION_MANDATORY), tx.propagationsSnapshot(),
                "joined, so the deletion and its record commit or roll back together");
    }

    @Test
    void endingASessionNeverTouchesARegisteredUserAndSaysNothingAboutWhetherTheIdIsOne() {
        AppUser registered = normalUser("real-person@example.com");
        events.clear();

        NoSuchElementException e = assertThrows(NoSuchElementException.class, () -> controller.terminate(registered.id));

        assertEquals("Demo session not found", e.getMessage());
        assertTrue(db.containsKey(registered.id), "a normal account is never deleted");
        assertFalse(events.contains("deleteDemoSessionById"), "the delete is not even attempted: " + events);
        assertFalse(events.contains("delete"));
        Row row = onlyRow(AuditAction.DEMO_SESSION_TERMINATED, AuditResult.FAILURE);
        assertEquals("Not a demo session", row.event().details());
        assertEquals(registered.id, row.event().targetUserId());
    }

    @Test
    void anUnknownIdAndARegisteredUsersIdGetTheIdenticalResponse() {
        AppUser registered = normalUser("real-person@example.com");

        NoSuchElementException unknown = assertThrows(NoSuchElementException.class, () -> controller.terminate(UUID.randomUUID()));
        NoSuchElementException normal = assertThrows(NoSuchElementException.class, () -> controller.terminate(registered.id));

        assertEquals(unknown.getMessage(), normal.getMessage(), "the endpoint must not reveal which ids are registered users");
    }

    @Test
    void anUnknownSessionIsNotFoundAndRecordedAsAFailureWithItsId() {
        UUID missing = UUID.randomUUID();

        NoSuchElementException e = assertThrows(NoSuchElementException.class, () -> controller.terminate(missing));

        assertEquals("Demo session not found", e.getMessage());
        Row row = onlyRow(AuditAction.DEMO_SESSION_TERMINATED, AuditResult.FAILURE);
        assertEquals(missing, row.event().targetUserId());
        assertNull(row.event().targetUserIdentifier());
        assertEquals("Demo session not found", row.event().details());
        assertEquals(List.of(TransactionDefinition.PROPAGATION_REQUIRES_NEW), tx.propagationsSnapshot(),
                "a FAILURE is independent, so it survives the rollback this request's exception causes");
    }

    @Test
    void endingASessionTwiceSucceedsOnceAndThenIsNotFound() {
        AppUser demo = activeDemo("twice");

        controller.terminate(demo.id);
        assertThrows(NoSuchElementException.class, () -> controller.terminate(demo.id));

        List<Row> rows = store.rows();
        assertEquals(2, rows.size());
        assertEquals(AuditResult.SUCCESS, rows.get(0).event().result());
        assertEquals(AuditResult.FAILURE, rows.get(1).event().result());
    }

    @Test
    void ifTheSessionWasEndedByAnotherAdminOrTheSweepInTheMeantimeItIsAFailureNotASecondSuccess() {
        AppUser demo = activeDemo("race");
        endedConcurrently = true;

        assertThrows(NoSuchElementException.class, () -> controller.terminate(demo.id));

        Row row = onlyRow(AuditAction.DEMO_SESSION_TERMINATED, AuditResult.FAILURE);
        assertEquals("Demo session was already ended", row.event().details());
        assertEquals(List.of(TransactionDefinition.PROPAGATION_REQUIRES_NEW), tx.propagationsSnapshot(), "no joined SUCCESS record was written");
    }

    @Test
    void ifTheEndRecordCannotBeWrittenTheExceptionPropagatesSoTheDeleteRollsBack() {
        AppUser demo = activeDemo("audit-down");
        store.failInserts = true;

        assertThrows(IllegalStateException.class, () -> controller.terminate(demo.id));
        // (the in-memory fake cannot roll back; PostgresDemoManagementTest proves the delete is undone on real PostgreSQL)
        assertTrue(store.rows().isEmpty());
    }

    // ---------------------------------------------------------------- cleanup

    @Test
    void cleanupRemovesExactlyTheExpiredSessionsAndRecordsHowMany() {
        AppUser expired1 = expiredDemo("e1");
        AppUser expired2 = demo("e2", Duration.ofMinutes(130), Duration.ofMinutes(1)); // past the 2-hour maximum
        AppUser active = activeDemo("alive");
        AppUser soon = demo("soon", Duration.ofMinutes(40), Duration.ofMinutes(27));  // expiring soon is still valid
        AppUser registered = normalUser("someone@example.com");

        Map<String, Object> response = controller.cleanup();

        assertEquals(Map.of("removed", 2), response);
        assertFalse(db.containsKey(expired1.id));
        assertFalse(db.containsKey(expired2.id));
        assertTrue(db.containsKey(active.id) && db.containsKey(soon.id), "valid sessions are never removed");
        assertTrue(db.containsKey(registered.id), "registered users are never touched");
        Row row = onlyRow(AuditAction.DEMO_SESSIONS_CLEANED, AuditResult.SUCCESS);
        assertEquals("Removed 2 expired demo sessions", row.event().details());
        assertNull(row.event().targetUserId());
        assertNull(row.event().targetUserIdentifier());
    }

    @Test
    void cleanupUsesTheExistingStage3SweepAndNoPolicyOfItsOwn() {
        expiredDemo("e1");
        events.clear();

        controller.cleanup();

        // the sweep's own calls (findByIsDemoTrue + users.delete), then a flush, then the audit record - nothing else
        assertEquals(List.of("findByIsDemoTrue", "delete", "flush", "audit:DEMO_SESSIONS_CLEANED:SUCCESS"), events);
    }

    @Test
    void cleanupWithNothingToRemoveSaysSoAndRemovesNothing() {
        AppUser active = activeDemo("alive");

        Map<String, Object> response = controller.cleanup();

        assertEquals(Map.of("removed", 0), response);
        assertTrue(db.containsKey(active.id));
        assertEquals("Removed 0 expired demo sessions", onlyRow(AuditAction.DEMO_SESSIONS_CLEANED, AuditResult.SUCCESS).event().details());
    }

    @Test
    void cleanupSpeaksInTheSingularForOne() {
        expiredDemo("only");
        controller.cleanup();
        assertEquals("Removed 1 expired demo session", onlyRow(AuditAction.DEMO_SESSIONS_CLEANED, AuditResult.SUCCESS).event().details());
    }

    @Test
    void cleanupIsIdempotent() {
        expiredDemo("e1");
        expiredDemo("e2");

        assertEquals(Map.of("removed", 2), controller.cleanup());
        assertEquals(Map.of("removed", 0), controller.cleanup());
    }

    @Test
    void aFailingCleanupIsRecordedAsAFailureAndTheErrorIsRethrown() {
        expiredDemo("e1");
        flushFailure = new IllegalStateException("simulated database error");

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> controller.cleanup());

        assertSame(flushFailure, thrown);
        Row row = onlyRow(AuditAction.DEMO_SESSIONS_CLEANED, AuditResult.FAILURE);
        assertEquals("Cleanup failed", row.event().details());
        assertEquals(List.of(TransactionDefinition.PROPAGATION_REQUIRES_NEW), tx.propagationsSnapshot());
    }

    @Test
    void anAuditProblemNeverBlocksCleanup() {
        expiredDemo("e1");
        store.failInserts = true;

        assertEquals(Map.of("removed", 1), controller.cleanup());
        assertTrue(store.rows().isEmpty());
    }

    // ---------------------------------------------------------------- privacy

    @Test
    void noAuditRecordOfEitherActionContainsASecretOrTheTokenLikeData() {
        AppUser demo = activeDemo("privacy");
        demo.passwordHash = "$2a$10$ThisHashMustNeverBeStoredAnywhere";
        expiredDemo("old");

        controller.terminate(demo.id);
        controller.cleanup();
        assertThrows(NoSuchElementException.class, () -> controller.terminate(UUID.randomUUID()));

        assertEquals(3, store.rows().size());
        for (Row row : store.rows()) {
            String text = row.toString().toLowerCase();
            for (String forbidden : List.of("thishashmust", "password", "bearer", "authorization", "cookie", "jwt", "secret", "token")) {
                assertFalse(text.contains(forbidden), "audit row must not contain '" + forbidden + "': " + row);
            }
        }
    }
}
