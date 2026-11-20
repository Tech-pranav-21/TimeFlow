package com.timeflow.postgres;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Connection settings, a safety guard and small JDBC helpers for the opt-in real-PostgreSQL tests
 * ({@link PostgresMigrationTest} and {@link PostgresApplicationFlowTest}).
 *
 * <p>These tests only run when {@value #URL_ENV} is set, so a normal {@code mvn test} on a machine
 * without a scratch PostgreSQL database is unaffected. Nothing here is used by production code and no
 * credentials are stored in the repository: everything comes from environment variables.
 *
 * <pre>
 *   TIMEFLOW_TEST_DATABASE_URL       jdbc:postgresql://localhost:5432/timeflow_it
 *   TIMEFLOW_TEST_DATABASE_USERNAME  (database user, must own the database)
 *   TIMEFLOW_TEST_DATABASE_PASSWORD  (its password)
 * </pre>
 *
 * <p>The tests start from an empty database by dropping and re-creating the {@code public} schema, so
 * {@link #requireDisposableDatabase()} refuses to run unless the database name ends in {@code _test} or
 * {@code _it}. A misconfigured URL therefore fails loudly instead of wiping a development database.
 */
final class PostgresTestDatabase {

    static final String URL_ENV = "TIMEFLOW_TEST_DATABASE_URL";
    static final String USERNAME_ENV = "TIMEFLOW_TEST_DATABASE_USERNAME";
    static final String PASSWORD_ENV = "TIMEFLOW_TEST_DATABASE_PASSWORD";

    /**
     * Generates one probe query per foreign key. Each probe counts child rows whose non-null reference
     * points at a parent row that does not exist (an "orphan"). Plain string: the {@code %} characters are
     * PostgreSQL {@code format()} placeholders, not Java ones.
     */
    private static final String ORPHAN_PROBES_SQL =
            "SELECT format('SELECT count(*) FROM %s ch WHERE ch.%I IS NOT NULL AND NOT EXISTS "
                    + "(SELECT 1 FROM %s p WHERE p.%I = ch.%I)', "
                    + "c.conrelid::regclass, a.attname, c.confrelid::regclass, pa.attname, a.attname) "
                    + "FROM pg_constraint c "
                    + "JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1] "
                    + "JOIN pg_attribute pa ON pa.attrelid = c.confrelid AND pa.attnum = c.confkey[1] "
                    + "WHERE c.contype = 'f' AND c.connamespace = 'public'::regnamespace";

    private PostgresTestDatabase() {
    }

    static String url() {
        return requiredEnv(URL_ENV).trim();
    }

    static String username() {
        return requiredEnv(USERNAME_ENV).trim();
    }

    static String password() {
        return requiredEnv(PASSWORD_ENV);
    }

    /** Present, non-blank process environment value; never returns a secret in the exception text. */
    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is missing or blank. The PostgreSQL integration tests read it "
                    + "from the Maven JVM process environment via System.getenv; a PowerShell $env: value in another "
                    + "window is not visible here, and a missing variable is not used as an empty password.");
        }
        return value;
    }

    /** Database name taken from the JDBC URL (the part after the last '/', without query parameters). */
    static String databaseName() {
        String url = url();
        if (url == null || !url.startsWith("jdbc:postgresql:")) {
            throw new IllegalStateException(URL_ENV + " must be a jdbc:postgresql: URL");
        }
        int query = url.indexOf('?');
        String base = query >= 0 ? url.substring(0, query) : url;
        return base.substring(base.lastIndexOf('/') + 1);
    }

    /** Fails unless the configured database is clearly a throw-away test database. */
    static void requireDisposableDatabase() {
        String name = databaseName().toLowerCase(Locale.ROOT);
        if (!(name.endsWith("_test") || name.endsWith("_it"))) {
            throw new IllegalStateException("Refusing to wipe database '" + name + "': the PostgreSQL integration "
                    + "tests DROP and re-create the public schema, so the database name must end with _test or _it "
                    + "(for example timeflow_it). Create an empty scratch database and point " + URL_ENV + " at it.");
        }
    }

    /** Empties the database so Flyway starts from scratch. Guarded by {@link #requireDisposableDatabase()}. */
    static void wipe() throws SQLException {
        requireDisposableDatabase();
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS public CASCADE");
            statement.execute("CREATE SCHEMA public");
        }
    }

    /** New auto-commit connection: every statement is committed on its own, like separate requests. */
    static Connection connect() throws SQLException {
        String url = url();
        String username = username();
        String password = password();
        return DriverManager.getConnection(url, username, password);
    }

    static void exec(String sql) throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** First column of the first row as text, or {@code null} when there is no row or the value is NULL. */
    static String scalar(String sql) throws SQLException {
        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getString(1) : null;
        }
    }

    static long count(String sql) throws SQLException {
        String value = scalar(sql);
        return value == null ? 0L : Long.parseLong(value);
    }

    static List<String> column(String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                values.add(rows.getString(1));
            }
        }
        return values;
    }

    /** Sum of rows over every application table (Flyway's own history table excluded). */
    static long totalRowCount() throws SQLException {
        long total = 0;
        List<String> tables = column("SELECT table_name FROM information_schema.tables "
                + "WHERE table_schema = 'public' AND table_type = 'BASE TABLE' "
                + "AND table_name <> 'flyway_schema_history' ORDER BY table_name");
        for (String table : tables) {
            total += count("SELECT count(*) FROM public." + table);
        }
        return total;
    }

    /** Number of child rows, across every foreign key, whose reference points at a missing parent row. */
    static long orphanRowCount() throws SQLException {
        long total = 0;
        for (String probe : column(ORPHAN_PROBES_SQL)) {
            total += count(probe);
        }
        return total;
    }
}
