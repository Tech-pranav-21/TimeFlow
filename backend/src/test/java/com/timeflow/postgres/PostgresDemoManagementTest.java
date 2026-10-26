package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditEvent;
import com.timeflow.audit.AuditLogQuery;
import com.timeflow.audit.AuditLogService;
import com.timeflow.audit.JdbcAuditLogStore;
import com.timeflow.repository.UserRepository;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TIMEFLOW-FIX-30 Stage 8: Admin Demo Management on a real PostgreSQL database - everything below the controller:
 * that <b>no new migration was needed</b>, that the guarded "end one demo session" statement removes exactly a demo
 * session (cascading its data) and can never remove a normal account, and how it behaves under real transactions and
 * real concurrent writers, including together with the Stage 7 audit record.
 *
 * <p>This test has no Hibernate: it runs the <em>SQL</em> that {@link UserRepository#deleteDemoSessionById}'s JPQL
 * denotes ({@code delete from AppUser u where u.id = :id and u.isDemo = true} -> {@code DELETE FROM users WHERE id = ?
 * AND is_demo = TRUE}), and a test pins the JPQL text so the two cannot drift apart unnoticed. That Hibernate
 * translates it that way, and that the application's JPA transaction shares the audit store's connection, are proven by
 * PostgresAdminDemoManagementTest, which runs the whole application.
 *
 * <p>Opt-in like the other PostgreSQL tests: skipped unless {@code TIMEFLOW_TEST_DATABASE_URL} is set (see
 * {@link PostgresTestDatabase}; the database name must end in {@code _it} or {@code _test} because the schema is
 * dropped and re-created). All data is synthetic.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
class PostgresDemoManagementTest {

    private static final String GUARDED_DELETE = "DELETE FROM users WHERE id = ?::uuid AND is_demo = TRUE";

    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static AuditLogService audit;
    private static JdbcAuditLogStore auditStore;
    private static TransactionTemplate requestTransaction;

    @BeforeAll
    static void migrateAnEmptyDatabase() throws SQLException {
        PostgresTestDatabase.wipe();
        Flyway.configure()
                .dataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        dataSource = new DriverManagerDataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password());
        jdbc = new JdbcTemplate(dataSource);
        auditStore = new JdbcAuditLogStore(new NamedParameterJdbcTemplate(dataSource));
        DataSourceTransactionManager transactions = new DataSourceTransactionManager(dataSource);
        audit = new AuditLogService(auditStore, transactions, "demo-it-admin@example.com");
        requestTransaction = new TransactionTemplate(transactions); // stands in for the controller's own transaction
    }

    @BeforeEach
    void clean() {
        jdbc.execute("DELETE FROM admin_audit_logs");
        jdbc.execute("DELETE FROM users");
    }

    // ---------------------------------------------------------------- helpers

    private static UUID insertDemo(Instant createdAt, Instant lastActivityAt, Instant expiresAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email, username, password_hash, created_at, is_demo, demo_expires_at, demo_last_activity_at) "
                        + "VALUES (?::uuid, ?, ?, 'unusable-demo-hash', ?, TRUE, ?, ?)",
                id.toString(), "demo-" + id + "@timeflow.demo", "demo-" + id, Timestamp.from(createdAt), Timestamp.from(expiresAt), Timestamp.from(lastActivityAt));
        return id;
    }

    private static UUID insertDemo() {
        Instant now = Instant.now();
        return insertDemo(now.minus(Duration.ofMinutes(5)), now.minus(Duration.ofMinutes(1)), now.plus(Duration.ofMinutes(115)));
    }

    private static UUID insertNormalUser(String email) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email, username, password_hash, created_at) VALUES (?::uuid, ?, ?, 'a-normal-password-hash', now())",
                id.toString(), email, "u" + id.toString().substring(0, 8));
        return id;
    }

    /** Gives the user some data in two different tables, so a cascade has something to remove. */
    private static void giveData(UUID user) {
        UUID category = UUID.randomUUID();
        jdbc.update("INSERT INTO categories (id, user_id, name, color, created_at) VALUES (?::uuid, ?::uuid, 'Work', '#fff', now())", category.toString(), user.toString());
        jdbc.update("INSERT INTO tasks (id, user_id, title, task_date, created_at) VALUES (?::uuid, ?::uuid, 'A task', CURRENT_DATE, now())",
                UUID.randomUUID().toString(), user.toString());
    }

    private static int guardedDelete(UUID id) {
        return jdbc.update(GUARDED_DELETE, id.toString());
    }

    private static long users(UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM users WHERE id = ?::uuid", Long.class, id.toString());
    }

    private static long dataOf(UUID user) {
        return jdbc.queryForObject("SELECT (SELECT count(*) FROM categories WHERE user_id = ?::uuid) + (SELECT count(*) FROM tasks WHERE user_id = ?::uuid)",
                Long.class, user.toString(), user.toString());
    }

    private static long auditRows(String where) {
        return jdbc.queryForObject("SELECT count(*) FROM admin_audit_logs " + where, Long.class);
    }

    // ---------------------------------------------------------------- no schema change was needed

    @Test
    void stage8AddedNoMigrationOfItsOwnV1ToV10AreAllAppliedAndStage10AddedOnlyV11() throws SQLException {
        // Stage 10 (Admin Settings) added V11. What this test has always pinned still holds: the migrations up to V10 -
        // everything Stage 8 started from - are all applied, and Stage 8 itself contributed none of them.
        assertEquals("10", PostgresTestDatabase.scalar(
                "SELECT count(*) FROM flyway_schema_history WHERE success AND version IS NOT NULL AND version::int <= 10"));
        assertEquals("11", PostgresTestDatabase.scalar("SELECT max(version::int) FROM flyway_schema_history"));
        assertEquals("11", PostgresTestDatabase.scalar("SELECT count(*) FROM flyway_schema_history WHERE success AND version IS NOT NULL"));
    }

    @Test
    void theDemoSessionDataAlreadyLivesOnTheUsersTableWithItsDemoIndex() throws SQLException {
        List<String> columns = PostgresTestDatabase.column("SELECT column_name FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = 'users' AND column_name IN "
                + "('is_demo', 'demo_expires_at', 'demo_last_activity_at', 'created_at') ORDER BY column_name");
        assertEquals(List.of("created_at", "demo_expires_at", "demo_last_activity_at", "is_demo"), columns);
        assertEquals("1", PostgresTestDatabase.scalar("SELECT count(*) FROM pg_indexes WHERE tablename = 'users' AND indexname = 'idx_users_is_demo'"));
    }

    @Test
    void thereIsNoSeparateDemoSessionTable() throws SQLException {
        assertEquals("0", PostgresTestDatabase.scalar("SELECT count(*) FROM information_schema.tables "
                + "WHERE table_schema = 'public' AND table_name LIKE '%demo%'"));
    }

    @Test
    void theGuardedDeleteSqlHereIsTheStatementTheRepositoryMethodDeclares() throws Exception {
        Method method = UserRepository.class.getMethod("deleteDemoSessionById", UUID.class);
        assertEquals("delete from AppUser u where u.id = :id and u.isDemo = true", method.getAnnotation(Query.class).value(),
                "if this JPQL changes, GUARDED_DELETE above must change with it");
        assertEquals(int.class, method.getReturnType(), "the row count is what tells 'ended' from 'nothing to end'");
    }

    // ---------------------------------------------------------------- the guarded delete

    @Test
    void itEndsADemoSessionAndRemovesItsDataWithIt() {
        UUID demo = insertDemo();
        giveData(demo);
        assertEquals(2, dataOf(demo));

        assertEquals(1, guardedDelete(demo));

        assertEquals(0, users(demo), "the session is gone");
        assertEquals(0, dataOf(demo), "and so is everything it owned (ON DELETE CASCADE)");
    }

    @Test
    void itCanNeverRemoveARegisteredUserWhateverIdItIsGiven() {
        UUID registered = insertNormalUser("real-person@example.com");
        giveData(registered);

        assertEquals(0, guardedDelete(registered), "the is_demo test is part of the statement itself");

        assertEquals(1, users(registered));
        assertEquals(2, dataOf(registered), "and none of its data was touched");
    }

    @Test
    void itLeavesEveryOtherSessionAndUserUntouched() {
        UUID target = insertDemo();
        UUID otherDemo = insertDemo();
        UUID registered = insertNormalUser("bystander@example.com");
        giveData(otherDemo);
        giveData(registered);

        assertEquals(1, guardedDelete(target));

        assertEquals(1, users(otherDemo));
        assertEquals(1, users(registered));
        assertEquals(2, dataOf(otherDemo));
        assertEquals(2, dataOf(registered));
    }

    @Test
    void anUnknownIdAndAnAlreadyEndedSessionBothRemoveNothing() {
        UUID demo = insertDemo();
        assertEquals(0, guardedDelete(UUID.randomUUID()));
        assertEquals(1, guardedDelete(demo));
        assertEquals(0, guardedDelete(demo), "ending it a second time finds nothing");
    }

    @Test
    void twoAdministratorsEndingTheSameSessionAtTheSameTimeRemoveItExactlyOnce() throws Exception {
        UUID demo = insertDemo();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch bothReady = new CountDownLatch(2);
            Callable<Integer> admin = () -> {
                TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
                return tx.execute(status -> {
                    bothReady.countDown();
                    try {
                        bothReady.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    return guardedDelete(demo);
                });
            };
            Future<Integer> a = pool.submit(admin);
            Future<Integer> b = pool.submit(admin);
            assertEquals(1, a.get(15, TimeUnit.SECONDS) + b.get(15, TimeUnit.SECONDS), "exactly one of them removed the row");
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, users(demo));
    }

    // ---------------------------------------------------------------- racing a live demo request

    @Test
    void endingASessionWaitsForAnInFlightRequestsWriteAndThenRemovesItAfterwards() throws Exception {
        // A demo request is mid-flight: its transaction has updated the session's last-activity row but not committed.
        UUID demo = insertDemo();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch requestHoldsTheRow = new CountDownLatch(1);
            CountDownLatch requestMayCommit = new CountDownLatch(1);
            Future<?> inFlightRequest = pool.submit(() -> new TransactionTemplate(new DataSourceTransactionManager(dataSource)).execute(status -> {
                // inside the transaction template, this JdbcTemplate (same DataSource) uses the transaction's connection
                jdbc.update("UPDATE users SET demo_last_activity_at = now() WHERE id = ?::uuid", demo.toString());
                requestHoldsTheRow.countDown();
                try {
                    requestMayCommit.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return null;
            }));
            assertTrue(requestHoldsTheRow.await(5, TimeUnit.SECONDS));

            // The administrator ends the session now: it must wait for the row, not race past it.
            Future<Integer> admin = pool.submit(() -> guardedDelete(demo));
            Thread.sleep(400);
            assertFalse(admin.isDone(), "the delete is serialised behind the in-flight write by the row lock");

            requestMayCommit.countDown();
            inFlightRequest.get(10, TimeUnit.SECONDS);
            assertEquals(1, admin.get(10, TimeUnit.SECONDS), "once the request has committed, the session is removed");
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, users(demo));
    }

    @Test
    void aWriteThatArrivesAfterTheSessionWasEndedFindsNothingToWriteAndCannotReviveIt() {
        UUID demo = insertDemo();
        assertEquals(1, guardedDelete(demo));

        // the late request writes its (stale) copy of the row back
        int touched = jdbc.update("UPDATE users SET demo_last_activity_at = now(), demo_expires_at = ? WHERE id = ?::uuid",
                Timestamp.from(Instant.now().plus(Duration.ofHours(2))), demo.toString());

        assertEquals(0, touched, "nothing is there to update");
        assertEquals(0, users(demo), "and nothing was re-created under the old id");
    }

    @Test
    void whyTheSessionIsDeletedAndNotMerelyMarkedExpired() {
        // The JWT filter re-saves the whole (stale) row on every demo request. If ending a session only set
        // demo_expires_at to now, that write-back would restore the old expiry and revive it:
        Instant now = Instant.now();
        Instant originalExpiry = now.plus(Duration.ofMinutes(115));
        UUID demo = insertDemo(now.minus(Duration.ofMinutes(5)), now.minus(Duration.ofMinutes(1)), originalExpiry);

        jdbc.update("UPDATE users SET demo_expires_at = ? WHERE id = ?::uuid", Timestamp.from(now), demo.toString()); // "mark expired"
        jdbc.update("UPDATE users SET demo_expires_at = ? WHERE id = ?::uuid", Timestamp.from(originalExpiry), demo.toString()); // stale write-back

        Instant restored = jdbc.queryForObject("SELECT demo_expires_at FROM users WHERE id = ?::uuid", Timestamp.class, demo.toString()).toInstant();
        assertTrue(restored.isAfter(now.plus(Duration.ofMinutes(100))), "a marker can be silently undone - which is why a row is deleted instead");
    }

    // ---------------------------------------------------------------- with the audit record, in real transactions

    @Test
    void theDeletionAndItsAuditRecordCommitTogether() {
        UUID demo = insertDemo();
        String email = "demo-" + demo + "@timeflow.demo";

        requestTransaction.execute(status -> {
            assertEquals(1, guardedDelete(demo));
            audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.DEMO_SESSION_TERMINATED)
                    .withTarget(demo, email).withDetails("Demo session ended (status was ACTIVE)"));
            return null;
        });

        assertEquals(0, users(demo));
        assertEquals(1, auditRows("WHERE action = 'DEMO_SESSION_TERMINATED' AND result = 'SUCCESS' AND target_user_id = '" + demo + "'"));
    }

    @Test
    void ifTheRequestFailsAfterTheDeleteNeitherTheDeletionNorItsRecordSurvives() {
        UUID demo = insertDemo();
        giveData(demo);

        assertThrows(IllegalStateException.class, () -> requestTransaction.execute(status -> {
            guardedDelete(demo);
            audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.DEMO_SESSION_TERMINATED).withTarget(demo, "x@timeflow.demo"));
            throw new IllegalStateException("commit-time failure");
        }));

        assertEquals(1, users(demo), "the session is still there");
        assertEquals(2, dataOf(demo), "with its data");
        assertEquals(0, auditRows(""), "and nothing claims it was ended");
    }

    @Test
    void ifTheAuditRecordCannotBeWrittenTheSessionIsNotEnded() {
        UUID demo = insertDemo();
        jdbc.execute("ALTER TABLE admin_audit_logs RENAME TO admin_audit_logs_broken");
        try {
            assertThrows(RuntimeException.class, () -> requestTransaction.execute(status -> {
                guardedDelete(demo);
                audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.DEMO_SESSION_TERMINATED).withTarget(demo, "x@timeflow.demo"));
                return null;
            }));
            assertEquals(1, users(demo), "an ending is never unrecorded: the delete was rolled back");
        } finally {
            jdbc.execute("ALTER TABLE admin_audit_logs_broken RENAME TO admin_audit_logs");
        }
    }

    @Test
    void aFailureRecordSurvivesTheRollbackOfTheRequestThatCausedIt() {
        UUID missing = UUID.randomUUID();

        assertThrows(IllegalStateException.class, () -> requestTransaction.execute(status -> {
            audit.record(AuditEvent.failure(AuditAction.DEMO_SESSION_TERMINATED).withTarget(missing, null).withDetails("Demo session not found"));
            throw new IllegalStateException("the controller then answers 404");
        }));

        assertEquals(1, auditRows("WHERE result = 'FAILURE' AND target_user_id = '" + missing + "'"));
    }

    @Test
    void theAuditRecordOutlivesTheSessionAndIsFoundByItsIdAndSyntheticEmail() {
        UUID demo = insertDemo();
        String email = "demo-" + demo + "@timeflow.demo";
        requestTransaction.execute(status -> {
            guardedDelete(demo);
            audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.DEMO_SESSION_TERMINATED).withTarget(demo, email));
            return null;
        });

        assertEquals(1, auditStore.search(AuditLogQuery.of(AuditAction.DEMO_SESSION_TERMINATED, null, demo.toString(), null, null)).totalItems());
        assertEquals(1, auditStore.search(AuditLogQuery.of(null, null, "timeflow.demo", null, null)).totalItems());
    }

    @Test
    void theCleanedRecordHoldsTheCountAndNothingElse() {
        audit.record(AuditEvent.success(AuditAction.DEMO_SESSIONS_CLEANED).withDetails("Removed 3 expired demo sessions"));

        assertEquals(1, auditRows("WHERE action = 'DEMO_SESSIONS_CLEANED' AND result = 'SUCCESS' AND target_user_id IS NULL "
                + "AND target_user_identifier IS NULL AND details = 'Removed 3 expired demo sessions'"));
    }

    // ---------------------------------------------------------------- reading the sessions

    @Test
    void theDemoSessionQueryReturnsOnlyDemoRowsAndTheColumnsTheViewNeeds() {
        UUID demo = insertDemo();
        insertNormalUser("registered@example.com");

        List<String> ids = jdbc.queryForList("SELECT id::text FROM users WHERE is_demo = TRUE", String.class);

        assertEquals(List.of(demo.toString()), ids, "a registered user is never part of the demo list");
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM users WHERE is_demo = TRUE AND demo_expires_at IS NOT NULL "
                + "AND demo_last_activity_at IS NOT NULL AND created_at IS NOT NULL", Long.class));
    }

    @Test
    void theDemoSessionQueryIsServedByThePartialDemoIndex() throws SQLException {
        for (int i = 0; i < 400; i++) {
            insertNormalUser("bulk" + i + "@example.com");
        }
        insertDemo();
        jdbc.execute("ANALYZE users");

        try (Connection c = PostgresTestDatabase.connect(); PreparedStatement ps = c.prepareStatement("SET enable_seqscan = off")) {
            ps.execute();
            StringBuilder plan = new StringBuilder();
            try (var rs = c.createStatement().executeQuery("EXPLAIN SELECT * FROM users WHERE is_demo = TRUE")) {
                while (rs.next()) {
                    plan.append(rs.getString(1)).append('\n');
                }
            }
            assertTrue(plan.toString().contains("idx_users_is_demo"), plan.toString());
        }
    }
}
