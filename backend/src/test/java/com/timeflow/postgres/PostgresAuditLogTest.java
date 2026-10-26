package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditEvent;
import com.timeflow.audit.AuditLogEntry;
import com.timeflow.audit.AuditLogPage;
import com.timeflow.audit.AuditLogQuery;
import com.timeflow.audit.AuditLogService;
import com.timeflow.audit.AuditResult;
import com.timeflow.audit.JdbcAuditLogStore;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TIMEFLOW-FIX-30 Stage 7: runs the audit-log migration (V10), {@link JdbcAuditLogStore}'s real SQL and
 * {@link AuditLogService}'s real transaction behaviour against a real PostgreSQL database. Nothing a mock or
 * an in-memory store can prove is left to them: that the table, constraints and indexes exist, that records
 * survive the deletion of the user they describe, that filtering / ordering / paging really happen in SQL,
 * and that an independent record outlives a rolled-back caller while a joined one rolls back with it.
 *
 * <p>Opt-in exactly like the other Postgres tests: skipped unless {@code TIMEFLOW_TEST_DATABASE_URL} is set
 * (see {@link PostgresTestDatabase}; the database name must end in {@code _it} or {@code _test} because the
 * schema is dropped and re-created). All data is synthetic.
 *
 * <p>The transaction tests use Spring's {@link DataSourceTransactionManager}: it has the same propagation
 * semantics as the application's JPA transaction manager. That the application's own JPA transaction really
 * shares its connection with this store (so the delete and its audit record are one database transaction) is
 * proven end to end by PostgresAdminAuditLogTest, which runs the whole application.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
class PostgresAuditLogTest {

    private static final String ADMIN = "pg-audit-admin@example.com";

    private static DriverManagerDataSource dataSource;
    private static NamedParameterJdbcTemplate jdbc;
    private static JdbcAuditLogStore store;
    private static AuditLogService service;
    private static TransactionTemplate outerTransaction;

    @BeforeAll
    static void migrateAnEmptyDatabase() throws SQLException {
        PostgresTestDatabase.wipe();
        Flyway.configure()
                .dataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        // DriverManagerDataSource opens a fresh connection per call, so a REQUIRES_NEW transaction really is a separate session.
        dataSource = new DriverManagerDataSource(
                PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password());
        jdbc = new NamedParameterJdbcTemplate(dataSource);
        store = new JdbcAuditLogStore(jdbc);
        DataSourceTransactionManager transactions = new DataSourceTransactionManager(dataSource);
        service = new AuditLogService(store, transactions, ADMIN);
        outerTransaction = new TransactionTemplate(transactions); // stands in for the controller's own transaction
    }

    @BeforeEach
    void emptyAuditTable() throws SQLException {
        PostgresTestDatabase.exec("DELETE FROM admin_audit_logs");
    }

    // ---------------------------------------------------------------- helpers

    private static AuditLogPage page(AuditAction action, AuditResult result, String target, int page, int size) {
        return store.search(AuditLogQuery.of(action, result, target, page, size));
    }

    private static List<String> details(AuditLogPage p) {
        return p.items().stream().map(AuditLogEntry::details).toList();
    }

    private static void insert(AuditAction action, AuditResult result, UUID target, String identifier, String details) {
        store.insert(ADMIN, new AuditEvent(action, result, target, identifier, details));
    }

    private static UUID insertUserRow(String email) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = PostgresTestDatabase.connect();
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO users (id, email, username, password_hash, created_at) VALUES (?::uuid, ?, ?, 'not-a-real-hash', now())")) {
            ps.setString(1, id.toString());
            ps.setString(2, email);
            ps.setString(3, "u" + id.toString().substring(0, 8));
            ps.executeUpdate();
        }
        return id;
    }

    private static long auditRows(String where) throws SQLException {
        return PostgresTestDatabase.count("SELECT count(*) FROM admin_audit_logs " + where);
    }

    // ---------------------------------------------------------------- migration and schema

    @Test
    void migrationV10AppliedSuccessfullyAndTheTableExistsWithTheExpectedColumns() throws SQLException {
        assertEquals("true", PostgresTestDatabase.scalar("SELECT success::text FROM flyway_schema_history WHERE version = '10'"));
        assertEquals("1", PostgresTestDatabase.scalar("SELECT count(*) FROM information_schema.tables "
                + "WHERE table_schema = 'public' AND table_name = 'admin_audit_logs'"));

        List<String> columns = PostgresTestDatabase.column("SELECT column_name || ':' || data_type || ':' || "
                + "coalesce(character_maximum_length::text, '-') || ':' || is_nullable FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = 'admin_audit_logs' ORDER BY ordinal_position");
        assertEquals(List.of(
                "id:uuid:-:NO",
                "occurred_at:timestamp with time zone:-:NO",
                "action:character varying:40:NO",
                "result:character varying:10:NO",
                "admin_identity:character varying:254:NO",
                "target_user_id:uuid:-:YES",
                "target_user_identifier:character varying:254:YES",
                "details:character varying:500:YES"), columns);
    }

    @Test
    void theTableHasNoColumnThatCouldHoldASecret() throws SQLException {
        List<String> columns = PostgresTestDatabase.column("SELECT column_name FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = 'admin_audit_logs'");
        for (String column : columns) {
            for (String forbidden : List.of("password", "hash", "token", "jwt", "secret", "key", "header", "cookie", "body", "request")) {
                assertFalse(column.contains(forbidden), column + " looks like it could hold " + forbidden);
            }
        }
    }

    @Test
    void thereIsNoForeignKeyFromTheAuditLogToAnythingSoItCanNeverCascadeOrBlock() throws SQLException {
        assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM pg_constraint "
                + "WHERE contype = 'f' AND (conrelid = 'admin_audit_logs'::regclass OR confrelid = 'admin_audit_logs'::regclass)"));
    }

    @Test
    void theExpectedIndexesExistAndNothingMore() throws SQLException {
        Set<String> indexes = new HashSet<>(PostgresTestDatabase.column(
                "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = 'admin_audit_logs'"));
        assertEquals(Set.of(
                "admin_audit_logs_pkey",
                "idx_admin_audit_logs_occurred_at",
                "idx_admin_audit_logs_action",
                "idx_admin_audit_logs_result",
                "idx_admin_audit_logs_target_user"), indexes);
    }

    @Test
    void theResultColumnRejectsAnythingButSuccessOrFailure() {
        SQLException e = assertThrows(SQLException.class, () -> PostgresTestDatabase.exec(
                "INSERT INTO admin_audit_logs (id, action, result, admin_identity) "
                        + "VALUES ('" + UUID.randomUUID() + "', 'USER_BANNED', 'MAYBE', 'a@example.com')"));
        assertEquals("23514", e.getSQLState(), "check_violation");
    }

    // ---------------------------------------------------------------- inserting and mapping

    @Test
    void anInsertedRecordIsReadBackWithEveryField() {
        UUID target = UUID.randomUUID();
        insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, target, "alice@example.com", "Temporary ban: 7 days");

        AuditLogEntry e = page(null, null, null, 0, 10).items().get(0);

        assertNotNull(UUID.fromString(e.id()));
        assertEquals("USER_BANNED", e.action());
        assertEquals("SUCCESS", e.result());
        assertEquals(ADMIN, e.admin());
        assertEquals(target.toString(), e.targetUserId());
        assertEquals("alice@example.com", e.targetUser());
        assertEquals("Temporary ban: 7 days", e.details());
        assertNotNull(Instant.parse(e.timestamp()));
    }

    @Test
    void aRecordWithoutATargetOrDetailsStoresNulls() throws SQLException {
        store.insert(ADMIN, AuditEvent.success(AuditAction.ADMIN_LOGIN_SUCCESS));

        AuditLogEntry e = page(null, null, null, 0, 10).items().get(0);

        assertNull(e.targetUserId());
        assertNull(e.targetUser());
        assertNull(e.details());
        assertEquals(1, auditRows("WHERE target_user_id IS NULL AND target_user_identifier IS NULL AND details IS NULL"));
    }

    @Test
    void theTimestampComesFromTheDatabaseClockAtInsertTime() throws SQLException {
        String before = PostgresTestDatabase.scalar("SELECT clock_timestamp()");
        store.insert(ADMIN, AuditEvent.success(AuditAction.ADMIN_LOGIN_SUCCESS));
        String after = PostgresTestDatabase.scalar("SELECT clock_timestamp()");

        assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM admin_audit_logs "
                + "WHERE occurred_at BETWEEN '" + before + "'::timestamptz AND '" + after + "'::timestamptz"));
    }

    @Test
    void recordsWrittenInOneTransactionStillGetIncreasingTimes() {
        outerTransaction.execute(status -> {
            insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, null, null, "first");
            insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, null, null, "second");
            return null;
        });

        assertEquals(List.of("second", "first"), details(page(null, null, null, 0, 10)), "newest first, even within one transaction");
    }

    @Test
    void overLongTextIsCutByTheEventSoTheInsertNeverFails() {
        insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, null, "e".repeat(1000), "d".repeat(5000));

        AuditLogEntry e = page(null, null, null, 0, 10).items().get(0);
        assertEquals(254, e.targetUser().length());
        assertEquals(500, e.details().length());
    }

    @Test
    void aTextWithQuotesAndSqlIsStoredAndReturnedVerbatimAndHarmlessly() throws SQLException {
        String nasty = "x'); DROP TABLE admin_audit_logs; --";
        insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, null, "o'brien@example.com", nasty);

        assertEquals(nasty, page(null, null, null, 0, 10).items().get(0).details());
        assertEquals(1, auditRows(""));
    }

    @Test
    void aRowWithAnActionThisVersionDoesNotKnowIsStillReadable() throws SQLException {
        PostgresTestDatabase.exec("INSERT INTO admin_audit_logs (id, action, result, admin_identity) VALUES ('"
                + UUID.randomUUID() + "', 'SOME_FUTURE_ACTION', 'SUCCESS', 'a@example.com')");

        assertEquals("SOME_FUTURE_ACTION", page(null, null, null, 0, 10).items().get(0).action());
    }

    // ---------------------------------------------------------------- the audit record survives the user

    @Test
    void theDeletedUserRecordSurvivesTheDeletionOfTheUserAndStaysSearchable() throws SQLException {
        UUID user = insertUserRow("doomed@example.com");
        service.record(AuditEvent.success(AuditAction.USER_BANNED).withTarget(user, "doomed@example.com").withDetails("Temporary ban: 1 day"));

        // The delete, exactly as AdminUserController does it: the record first, then the user - one transaction.
        outerTransaction.execute(status -> {
            service.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED).withTarget(user, "doomed@example.com"));
            jdbc.getJdbcOperations().update("DELETE FROM users WHERE id = ?::uuid", user.toString());
            return null;
        });

        assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM users WHERE id = '" + user + "'"), "the user is gone");
        assertEquals(2, auditRows("WHERE target_user_id = '" + user + "'"), "...and both of its audit records remain");

        AuditLogEntry deleted = page(AuditAction.USER_DELETED, null, null, 0, 10).items().get(0);
        assertEquals("SUCCESS", deleted.result());
        assertEquals(user.toString(), deleted.targetUserId());
        assertEquals("doomed@example.com", deleted.targetUser(), "the email as it was at the time of the action");
        // still found by what the record shows, with no user to look up
        assertEquals(2, page(null, null, "doomed@example.com", 0, 10).totalItems());
        assertEquals(2, page(null, null, user.toString(), 0, 10).totalItems());
    }

    @Test
    void deletingTheUserDoesNotTouchOtherUsersRecords() throws SQLException {
        UUID a = insertUserRow("a-user@example.com");
        UUID b = insertUserRow("b-user@example.com");
        insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, a, "a-user@example.com", "a");
        insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, b, "b-user@example.com", "b");

        PostgresTestDatabase.exec("DELETE FROM users WHERE id = '" + a + "'");

        assertEquals(2, auditRows(""));
    }

    // ---------------------------------------------------------------- filtering

    private void seedMixedRecords() {
        UUID alice = UUID.fromString("00000000-0000-0000-0000-00000000a11c");
        UUID bob = UUID.fromString("00000000-0000-0000-0000-0000000000b0");
        insert(AuditAction.ADMIN_LOGIN_SUCCESS, AuditResult.SUCCESS, null, null, "login ok");
        insert(AuditAction.ADMIN_LOGIN_FAILURE, AuditResult.FAILURE, null, null, "login bad");
        insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, alice, "Alice@Example.com", "ban alice");
        insert(AuditAction.USER_BANNED, AuditResult.FAILURE, bob, "bob@example.com", "ban bob failed");
        insert(AuditAction.USER_DISABLED, AuditResult.SUCCESS, alice, "Alice@Example.com", "disable alice");
        insert(AuditAction.USER_DELETED, AuditResult.SUCCESS, bob, "bob@example.com", "delete bob");
        insert(AuditAction.USER_DELETED, AuditResult.FAILURE, UUID.randomUUID(), null, "delete ghost");
    }

    @Test
    void actionFilterReturnsOnlyThatAction() {
        seedMixedRecords();
        assertEquals(List.of("ban bob failed", "ban alice"), details(page(AuditAction.USER_BANNED, null, null, 0, 10)));
        assertEquals(List.of("login bad"), details(page(AuditAction.ADMIN_LOGIN_FAILURE, null, null, 0, 10)));
    }

    @Test
    void resultFilterReturnsOnlyThatResult() {
        seedMixedRecords();
        AuditLogPage failures = page(null, AuditResult.FAILURE, null, 0, 10);
        assertEquals(List.of("delete ghost", "ban bob failed", "login bad"), details(failures));
        assertEquals(3, failures.totalItems());
        assertEquals(4, page(null, AuditResult.SUCCESS, null, 0, 10).totalItems());
    }

    @Test
    void targetSearchMatchesTheStoredEmailCaseInsensitivelyAsASubstring() {
        seedMixedRecords();
        assertEquals(List.of("disable alice", "ban alice"), details(page(null, null, "alice", 0, 10)));
        assertEquals(List.of("disable alice", "ban alice"), details(page(null, null, "ALICE@EXAMPLE", 0, 10)));
        assertEquals(4, page(null, null, "example.com", 0, 10).totalItems());
    }

    @Test
    void targetSearchByAFullUserIdMatchesThatUsersRecordsExactly() {
        seedMixedRecords();
        assertEquals(List.of("delete bob", "ban bob failed"),
                details(page(null, null, "00000000-0000-0000-0000-0000000000b0", 0, 10)));
        assertEquals(List.of("delete bob", "ban bob failed"),
                details(page(null, null, "00000000-0000-0000-0000-0000000000B0", 0, 10)), "case does not matter");
    }

    @Test
    void aPartialIdIsJustTextAndMatchesNoUser() {
        seedMixedRecords();
        assertEquals(0, page(null, null, "0000000000b0", 0, 10).totalItems());
    }

    @Test
    void likeWildcardsInTheSearchTextAreOrdinaryCharacters() {
        insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, null, "a_b@example.com", "underscore");
        insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, null, "axb@example.com", "plain");
        insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, null, "100%@example.com", "percent");

        assertEquals(List.of("underscore"), details(page(null, null, "a_b", 0, 10)), "_ must not match any single character");
        assertEquals(List.of("percent"), details(page(null, null, "%", 0, 10)), "% must not match everything");
        assertEquals(0, page(null, null, "\\", 0, 10).totalItems());
        assertEquals(0, page(null, null, "'; DROP TABLE admin_audit_logs; --", 0, 10).totalItems());
    }

    @Test
    void combinedFiltersAreAnded() {
        seedMixedRecords();
        assertEquals(List.of("delete bob"), details(page(AuditAction.USER_DELETED, AuditResult.SUCCESS, "bob", 0, 10)));
        assertEquals(List.of("ban bob failed"), details(page(AuditAction.USER_BANNED, AuditResult.FAILURE, "bob", 0, 10)));
        assertEquals(List.of("delete ghost"), details(page(AuditAction.USER_DELETED, AuditResult.FAILURE, null, 0, 10)));
        assertEquals(0, page(AuditAction.USER_DELETED, AuditResult.FAILURE, "alice", 0, 10).totalItems());
        assertEquals(0, page(AuditAction.ADMIN_LOGIN_SUCCESS, AuditResult.FAILURE, null, 0, 10).totalItems());
    }

    @Test
    void anEmptyResultHasNoItemsZeroTotalsAndZeroPages() {
        seedMixedRecords();
        AuditLogPage none = page(null, null, "nobody-has-this-email", 0, 10);
        assertTrue(none.items().isEmpty());
        assertEquals(0, none.totalItems());
        assertEquals(0, none.totalPages());
        assertEquals(0, none.page());
        assertEquals(10, none.size());
    }

    @Test
    void anEmptyTableIsAnEmptyPage() {
        AuditLogPage none = page(null, null, null, 0, 25);
        assertTrue(none.items().isEmpty());
        assertEquals(0, none.totalItems());
        assertEquals(0, none.totalPages());
    }

    // ---------------------------------------------------------------- ordering and pagination

    private void seedNumberedRecords(int count) {
        for (int i = 0; i < count; i++) {
            insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, null, "user" + i + "@example.com", "event-" + i);
        }
    }

    @Test
    void newestRecordsComeFirst() {
        seedNumberedRecords(5);
        assertEquals(List.of("event-4", "event-3", "event-2", "event-1", "event-0"), details(page(null, null, null, 0, 10)));
    }

    @Test
    void aPageHasExactlyTheRequestedSizeAndTheTotalsAreRight() {
        seedNumberedRecords(30);

        AuditLogPage first = page(null, null, null, 0, 10);
        assertEquals(10, first.items().size());
        assertEquals(30, first.totalItems());
        assertEquals(3, first.totalPages());
        assertEquals(0, first.page());
        assertEquals(10, first.size());
        assertEquals("event-29", first.items().get(0).details());
        assertEquals("event-20", first.items().get(9).details());

        AuditLogPage last = page(null, null, null, 2, 10);
        assertEquals(10, last.items().size());
        assertEquals("event-9", last.items().get(0).details());
        assertEquals("event-0", last.items().get(9).details());
    }

    @Test
    void aShortLastPageHoldsTheRemainder() {
        seedNumberedRecords(23);
        AuditLogPage last = page(null, null, null, 2, 10);
        assertEquals(3, last.items().size());
        assertEquals(3, last.totalPages());
        assertEquals(23, last.totalItems());
    }

    @Test
    void aPageBeyondTheEndIsEmptyButKeepsTheTotals() {
        seedNumberedRecords(5);
        AuditLogPage beyond = page(null, null, null, 7, 10);
        assertTrue(beyond.items().isEmpty());
        assertEquals(5, beyond.totalItems());
        assertEquals(1, beyond.totalPages());
    }

    @Test
    void theDefaultPageSizeIsTwentyFiveAndTheMaximumIsOneHundred() {
        seedNumberedRecords(130);
        assertEquals(25, store.search(AuditLogQuery.of(null, null, null, null, null)).items().size());
        assertEquals(100, page(null, null, null, 0, 100).items().size());
        assertEquals(30, page(null, null, null, 1, 100).items().size());
    }

    @Test
    void pagesPartitionTheResultWithNoGapsOrDuplicatesEvenWhenTimestampsTie() throws SQLException {
        // 12 rows with exactly the same timestamp: only the secondary ordering (id) keeps paging stable.
        Timestamp same = Timestamp.from(Instant.parse("2026-06-01T12:00:00Z"));
        try (Connection c = PostgresTestDatabase.connect();
             PreparedStatement ps = c.prepareStatement("INSERT INTO admin_audit_logs "
                     + "(id, occurred_at, action, result, admin_identity, details) VALUES (?::uuid, ?, 'USER_BANNED', 'SUCCESS', 'a@example.com', ?)")) {
            for (int i = 0; i < 12; i++) {
                ps.setString(1, UUID.randomUUID().toString());
                ps.setTimestamp(2, same);
                ps.setString(3, "tie-" + i);
                ps.executeUpdate();
            }
        }

        List<String> allIds = new ArrayList<>();
        for (int p = 0; p < 4; p++) {
            for (AuditLogEntry e : page(null, null, null, p, 5).items()) {
                allIds.add(e.id());
            }
        }
        assertEquals(12, allIds.size());
        assertEquals(12, new HashSet<>(allIds).size(), "no row appears on two pages");

        // and the order is the same every time it is asked
        List<String> again = new ArrayList<>();
        for (int p = 0; p < 4; p++) {
            for (AuditLogEntry e : page(null, null, null, p, 5).items()) {
                again.add(e.id());
            }
        }
        assertEquals(allIds, again);
        List<String> descending = new ArrayList<>(allIds);
        descending.sort(java.util.Comparator.reverseOrder());
        assertEquals(descending, allIds, "ties are broken by id, descending");
    }

    @Test
    void filteredPagingCountsOnlyTheMatchingRows() {
        for (int i = 0; i < 17; i++) {
            insert(AuditAction.USER_BANNED, AuditResult.SUCCESS, null, "b" + i + "@example.com", "ban-" + i);
            insert(AuditAction.USER_ENABLED, AuditResult.SUCCESS, null, "e" + i + "@example.com", "enable-" + i);
        }
        AuditLogPage bans = page(AuditAction.USER_BANNED, null, null, 1, 10);
        assertEquals(17, bans.totalItems());
        assertEquals(2, bans.totalPages());
        assertEquals(7, bans.items().size());
        assertTrue(bans.items().stream().allMatch(e -> e.action().equals("USER_BANNED")));
    }

    // ---------------------------------------------------------------- the indexes serve the queries

    @Test
    void eachFilterAndTheDefaultOrderingIsServedByItsIndex() throws SQLException {
        UUID target = UUID.randomUUID();
        for (int i = 0; i < 300; i++) {
            insert(AuditAction.values()[i % AuditAction.values().length], i % 5 == 0 ? AuditResult.FAILURE : AuditResult.SUCCESS,
                    i % 3 == 0 ? target : UUID.randomUUID(), "u" + i + "@example.com", "n" + i);
        }
        PostgresTestDatabase.exec("ANALYZE admin_audit_logs");

        String order = " ORDER BY occurred_at DESC, id DESC LIMIT 25";
        assertTrue(plan("SELECT * FROM admin_audit_logs" + order).contains("idx_admin_audit_logs_occurred_at"));
        assertTrue(plan("SELECT * FROM admin_audit_logs WHERE action = 'USER_BANNED'" + order).contains("idx_admin_audit_logs_action"));
        assertTrue(plan("SELECT * FROM admin_audit_logs WHERE result = 'FAILURE'" + order).contains("idx_admin_audit_logs_result"));
        assertTrue(plan("SELECT * FROM admin_audit_logs WHERE target_user_id = '" + target + "'" + order).contains("idx_admin_audit_logs_target_user"));
    }

    /** The query plan with sequential and bitmap scans discouraged, so only the index design is under test. */
    private static String plan(String sql) throws SQLException {
        try (Connection c = PostgresTestDatabase.connect(); Statement s = c.createStatement()) {
            s.execute("SET enable_seqscan = off");
            s.execute("SET enable_bitmapscan = off");
            StringBuilder plan = new StringBuilder();
            try (ResultSet rows = s.executeQuery("EXPLAIN " + sql)) {
                while (rows.next()) {
                    plan.append(rows.getString(1)).append('\n');
                }
            }
            return plan.toString();
        }
    }

    // ---------------------------------------------------------------- transactions, on a real database

    @Test
    void anIndependentRecordSurvivesTheCallersRollback() throws SQLException {
        assertThrows(IllegalStateException.class, () -> outerTransaction.execute(status -> {
            service.record(AuditEvent.failure(AuditAction.USER_BANNED).withDetails("rejected"));
            throw new IllegalStateException("the request fails after the failure was recorded");
        }));

        assertEquals(1, auditRows("WHERE details = 'rejected' AND result = 'FAILURE'"),
                "a FAILURE record must outlive the controller's rolled-back transaction");
    }

    @Test
    void aJoinedRecordRollsBackWithTheCaller() throws SQLException {
        assertThrows(IllegalStateException.class, () -> outerTransaction.execute(status -> {
            service.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED).withDetails("joined"));
            throw new IllegalStateException("the delete fails");
        }));

        assertEquals(0, auditRows(""), "a record of a deletion that did not happen must not exist");
    }

    @Test
    void theDeleteAndItsRecordCommitTogether() throws SQLException {
        UUID user = insertUserRow("together@example.com");

        outerTransaction.execute(status -> {
            service.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED).withTarget(user, "together@example.com"));
            jdbc.getJdbcOperations().update("DELETE FROM users WHERE id = ?::uuid", user.toString());
            return null;
        });

        assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM users WHERE id = '" + user + "'"));
        assertEquals(1, auditRows("WHERE action = 'USER_DELETED' AND target_user_id = '" + user + "'"));
    }

    @Test
    void ifTheDeleteFailsAfterItsRecordNeitherSurvivesAndTheUserStays() throws SQLException {
        UUID user = insertUserRow("rollback@example.com");

        assertThrows(IllegalStateException.class, () -> outerTransaction.execute(status -> {
            service.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED).withTarget(user, "rollback@example.com"));
            jdbc.getJdbcOperations().update("DELETE FROM users WHERE id = ?::uuid", user.toString());
            throw new IllegalStateException("commit-time failure");
        }));

        assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM users WHERE id = '" + user + "'"), "the user was not deleted");
        assertEquals(0, auditRows(""), "and no USER_DELETED record claims it was");
    }

    @Test
    void aJoinedRecordOutsideAnyTransactionIsRefusedAndWritesNothing() throws SQLException {
        assertThrows(IllegalTransactionStateException.class,
                () -> service.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED)));
        assertEquals(0, auditRows(""));
    }

    @Test
    void anIndependentRecordCommitsOnItsOwnWhenThereIsNoCallerTransaction() throws SQLException {
        service.record(AuditEvent.success(AuditAction.ADMIN_LOGIN_SUCCESS));
        assertEquals(1, auditRows("WHERE action = 'ADMIN_LOGIN_SUCCESS' AND admin_identity = '" + ADMIN + "'"));
    }

    @Test
    void anIndependentRecordNeverWaitsOnTheRowLockTheActionItselfHolds() throws Exception {
        // The reason there is no foreign key: while the controller's transaction holds the user row locked
        // (it has just changed it), the independent audit insert for that same user must not block on it.
        UUID user = insertUserRow("locked@example.com");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Callable<Void> work = () -> {
                outerTransaction.execute(status -> {
                    jdbc.getJdbcOperations().update("UPDATE users SET disabled = true WHERE id = ?::uuid", user.toString());
                    service.record(AuditEvent.success(AuditAction.USER_DISABLED).withTarget(user, "locked@example.com"));
                    return null;
                });
                return null;
            };
            Future<Void> done = pool.submit(work);
            done.get(15, TimeUnit.SECONDS); // would time out if the audit insert waited for the user row lock
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, auditRows("WHERE action = 'USER_DISABLED' AND target_user_id = '" + user + "'"));
        assertEquals("true", PostgresTestDatabase.scalar("SELECT disabled::text FROM users WHERE id = '" + user + "'"));
    }
}
