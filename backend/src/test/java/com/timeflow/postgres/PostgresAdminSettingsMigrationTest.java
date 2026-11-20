package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * TIMEFLOW-FIX-30 Stage 10: migration V11 (Admin Settings) on a real PostgreSQL database - above all that an
 * <b>upgrade from Stage 9</b> (a database already at V10 and holding real rows) keeps every row and value, that the
 * new structure is exactly what is documented, that no settings row is invented, and that the database itself refuses
 * every value the application would refuse.
 *
 * <p>Opt-in like the other PostgreSQL tests: skipped unless {@code TIMEFLOW_TEST_DATABASE_URL} is set (see {@link
 * PostgresTestDatabase}; the database name must end in {@code _it} or {@code _test} because the schema is dropped and
 * re-created). All data is synthetic. This test leaves the database fully migrated.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
class PostgresAdminSettingsMigrationTest {

    private static final UUID NORMAL = UUID.randomUUID();
    private static final UUID DEMO = UUID.randomUUID();

    private static String usersFingerprint;
    private static long categoriesBefore;
    private static long auditBefore;

    private static Flyway flyway() {
        return Flyway.configure()
                .dataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password())
                .locations("classpath:db/migration")
                .target("11")
                .load();
    }

    /** The schema exactly as Stage 9 left it: migrations V1..V10 only. */
    private static Flyway flywayUpToV10() {
        return Flyway.configure()
                .dataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password())
                .locations("classpath:db/migration")
                .target("10")
                .load();
    }

    private static String fingerprintOfExistingUserColumns() throws SQLException {
        return PostgresTestDatabase.scalar("SELECT md5(string_agg(concat_ws('|', id, email, username, password_hash, created_at, disabled, "
                + "banned_until, last_login_at, is_demo, demo_expires_at, demo_last_activity_at), ';' ORDER BY id)) FROM users");
    }

    /** Builds a Stage 9 database (V1..V10) with real rows, then applies the rest - once, for every test below. */
    @BeforeAll
    static void upgradeAStageNineDatabase() throws SQLException {
        PostgresTestDatabase.wipe();
        flywayUpToV10().migrate();

        PostgresTestDatabase.exec("INSERT INTO users (id, email, username, password_hash, created_at) VALUES ('" + NORMAL
                + "', 'upgrade-normal@example.com', 'upgrade-normal', 'a-normal-password-hash', now())");
        PostgresTestDatabase.exec("INSERT INTO users (id, email, username, password_hash, created_at, is_demo, demo_expires_at, demo_last_activity_at) "
                + "VALUES ('" + DEMO + "', 'demo-" + DEMO + "@timeflow.demo', 'demo-" + DEMO + "', 'unusable-demo-hash', now(), TRUE, "
                + "now() + interval '2 hours', now())");
        PostgresTestDatabase.exec("INSERT INTO categories (id, user_id, name, color, created_at) VALUES ('" + UUID.randomUUID()
                + "', '" + NORMAL + "', 'Work', '#fff', now())");
        PostgresTestDatabase.exec("INSERT INTO admin_audit_logs (id, action, result, admin_identity, details) VALUES ('" + UUID.randomUUID()
                + "', 'USER_BANNED', 'SUCCESS', 'upgrade-admin@example.com', 'Temporary ban: 7 days')");

        usersFingerprint = fingerprintOfExistingUserColumns();
        categoriesBefore = PostgresTestDatabase.count("SELECT count(*) FROM categories");
        auditBefore = PostgresTestDatabase.count("SELECT count(*) FROM admin_audit_logs");
        assertEquals("10", PostgresTestDatabase.scalar("SELECT max(version::int) FROM flyway_schema_history"), "the starting point is Stage 9's schema");

        flyway().migrate();   // V11
    }

    // ---------------------------------------------------------------- the upgrade

    @Test
    void v11AppliedSuccessfullyOnTopOfV10() throws SQLException {
        assertEquals("true", PostgresTestDatabase.scalar("SELECT success::text FROM flyway_schema_history WHERE version = '11'"));
        assertEquals("admin settings", PostgresTestDatabase.scalar("SELECT description FROM flyway_schema_history WHERE version = '11'"));
        assertEquals("11", PostgresTestDatabase.scalar("SELECT max(version::int) FROM flyway_schema_history"));
    }

    @Test
    void everyExistingRowAndValueIsUnchangedByTheUpgrade() throws SQLException {
        assertEquals(usersFingerprint, fingerprintOfExistingUserColumns());
        assertEquals(2, PostgresTestDatabase.count("SELECT count(*) FROM users"));
        assertEquals(categoriesBefore, PostgresTestDatabase.count("SELECT count(*) FROM categories"));
        assertEquals(auditBefore, PostgresTestDatabase.count("SELECT count(*) FROM admin_audit_logs"));
    }

    @Test
    void existingSessionsAndAccountsGetNoPerSessionTimeoutSoTheyKeepTheOriginalThirtyMinutes() throws SQLException {
        assertEquals(2, PostgresTestDatabase.count("SELECT count(*) FROM users WHERE demo_inactivity_timeout_minutes IS NULL"));
    }

    @Test
    void noSettingsRowIsInventedSoAnUpgradedInstallationUsesTheCodeDefaults() throws SQLException {
        assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM admin_settings"));
    }

    @Test
    void migrateIsNowANoOpAndFlywayAcceptsTheChecksums() {
        MigrateResult again = flyway().migrate();
        assertEquals(0, again.migrationsExecuted);
        flyway().validate();
    }

    // ---------------------------------------------------------------- the structure

    @Test
    void theSettingsTableHasExactlyTheDocumentedColumnsAndNothingThatCouldHoldASecret() throws SQLException {
        assertEquals(List.of("id", "demo_enabled", "demo_max_lifetime_minutes", "demo_inactivity_timeout_minutes", "updated_at"),
                PostgresTestDatabase.column("SELECT column_name FROM information_schema.columns "
                        + "WHERE table_schema = 'public' AND table_name = 'admin_settings' ORDER BY ordinal_position"));
        assertEquals(List.of("id:smallint:NO", "demo_enabled:boolean:NO", "demo_max_lifetime_minutes:integer:NO",
                        "demo_inactivity_timeout_minutes:integer:NO", "updated_at:timestamp with time zone:NO"),
                PostgresTestDatabase.column("SELECT column_name || ':' || data_type || ':' || is_nullable FROM information_schema.columns "
                        + "WHERE table_schema = 'public' AND table_name = 'admin_settings' ORDER BY ordinal_position"));
    }

    @Test
    void theUsersTableGainedExactlyOneNullableIntegerColumn() throws SQLException {
        assertEquals(List.of("demo_inactivity_timeout_minutes:integer:YES"),
                PostgresTestDatabase.column("SELECT column_name || ':' || data_type || ':' || is_nullable FROM information_schema.columns "
                        + "WHERE table_schema = 'public' AND table_name = 'users' AND column_name = 'demo_inactivity_timeout_minutes'"));
    }

    @Test
    void theColumnDefaultsAreTheOriginalStageThreeLimits() throws SQLException {
        PostgresTestDatabase.exec("INSERT INTO admin_settings DEFAULT VALUES");
        try {
            assertEquals("true|120|30", PostgresTestDatabase.scalar(
                    "SELECT demo_enabled || '|' || demo_max_lifetime_minutes || '|' || demo_inactivity_timeout_minutes FROM admin_settings"));
        } finally {
            PostgresTestDatabase.exec("DELETE FROM admin_settings");
        }
    }

    // ---------------------------------------------------------------- the database refuses what the application refuses

    private static void assertRejected(String insert) {
        assertThrows(SQLException.class, () -> PostgresTestDatabase.exec(insert), insert);
        // Nothing was stored by the refused statement.
        try {
            assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM admin_settings"), insert);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void theConstraintsRejectEveryOutOfRangeValueAndAnyRowButTheOne() {
        assertRejected("INSERT INTO admin_settings (id) VALUES (2)");
        assertRejected("INSERT INTO admin_settings (demo_max_lifetime_minutes, demo_inactivity_timeout_minutes) VALUES (14, 5)");
        assertRejected("INSERT INTO admin_settings (demo_max_lifetime_minutes) VALUES (481)");
        assertRejected("INSERT INTO admin_settings (demo_inactivity_timeout_minutes) VALUES (4)");
        assertRejected("INSERT INTO admin_settings (demo_inactivity_timeout_minutes) VALUES (121)");
        assertRejected("INSERT INTO admin_settings (demo_max_lifetime_minutes, demo_inactivity_timeout_minutes) VALUES (20, 30)");
        assertRejected("INSERT INTO admin_settings (demo_max_lifetime_minutes) VALUES (0)");
        assertRejected("INSERT INTO admin_settings (demo_max_lifetime_minutes) VALUES (-120)");
        assertRejected("INSERT INTO admin_settings (demo_enabled) VALUES (NULL)");
    }

    @Test
    void theConstraintsAcceptBothBoundariesAndRefuseASecondRow() throws SQLException {
        try {
            PostgresTestDatabase.exec("INSERT INTO admin_settings (demo_max_lifetime_minutes, demo_inactivity_timeout_minutes) VALUES (15, 5)");
            PostgresTestDatabase.exec("UPDATE admin_settings SET demo_max_lifetime_minutes = 480, demo_inactivity_timeout_minutes = 120");
            PostgresTestDatabase.exec("UPDATE admin_settings SET demo_max_lifetime_minutes = 20, demo_inactivity_timeout_minutes = 20");   // equal is allowed
            assertThrows(SQLException.class, () -> PostgresTestDatabase.exec("INSERT INTO admin_settings DEFAULT VALUES"));   // id 1 again
            assertThrows(SQLException.class, () -> PostgresTestDatabase.exec("UPDATE admin_settings SET demo_inactivity_timeout_minutes = 21"));
            assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM admin_settings"));
        } finally {
            PostgresTestDatabase.exec("DELETE FROM admin_settings");
        }
    }
}
