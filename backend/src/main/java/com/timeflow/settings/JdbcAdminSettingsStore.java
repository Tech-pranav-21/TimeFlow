package com.timeflow.settings;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * TIMEFLOW-FIX-30 Stage 10: PostgreSQL-backed settings ({@code admin_settings}, migration V11).
 *
 * <p>Plain JDBC, like {@code JdbcAuditLogStore} and {@code JdbcRateLimitStore}: one fixed row, no entity lifecycle,
 * and it takes part in the transaction already open around the request (the connection is the transaction
 * manager's, never a private one). Every value reaches the SQL as a bind parameter; the statements are constants.
 *
 * <p><b>Upsert.</b> {@link #save} is a single {@code INSERT ... ON CONFLICT (id) DO UPDATE}: it works whether or not
 * the row exists yet (a fresh or upgraded database has none until the first save) and cannot create a second row,
 * because the key is pinned to 1. {@code updated_at} is set by the database, never supplied by a caller.
 */
@Repository
public class JdbcAdminSettingsStore implements AdminSettingsStore {

    private static final String COLUMNS =
            "demo_enabled, demo_max_lifetime_minutes, demo_inactivity_timeout_minutes, updated_at";

    private static final String SELECT_SQL = "SELECT " + COLUMNS + " FROM admin_settings WHERE id = 1";

    private static final String UPSERT_SQL = """
            INSERT INTO admin_settings
                (id, demo_enabled, demo_max_lifetime_minutes, demo_inactivity_timeout_minutes, updated_at)
            VALUES
                (1, :demoEnabled, :maxLifetime, :inactivity, now())
            ON CONFLICT (id) DO UPDATE SET
                demo_enabled                    = EXCLUDED.demo_enabled,
                demo_max_lifetime_minutes       = EXCLUDED.demo_max_lifetime_minutes,
                demo_inactivity_timeout_minutes = EXCLUDED.demo_inactivity_timeout_minutes,
                updated_at                      = EXCLUDED.updated_at
            """ + "RETURNING " + COLUMNS;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcAdminSettingsStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<AdminSettingsSnapshot> find() {
        List<AdminSettingsSnapshot> rows = jdbc.query(SELECT_SQL, new MapSqlParameterSource(), JdbcAdminSettingsStore::map);
        return rows.stream().findFirst();
    }

    @Override
    public AdminSettingsSnapshot save(AdminSettings settings) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("demoEnabled", settings.demoEnabled())
                .addValue("maxLifetime", settings.demoMaxLifetimeMinutes())
                .addValue("inactivity", settings.demoInactivityTimeoutMinutes());
        return jdbc.queryForObject(UPSERT_SQL, params, JdbcAdminSettingsStore::map);
    }

    private static AdminSettingsSnapshot map(ResultSet rs, int rowNumber) throws SQLException {
        return new AdminSettingsSnapshot(
                new AdminSettings(
                        rs.getBoolean("demo_enabled"),
                        rs.getInt("demo_max_lifetime_minutes"),
                        rs.getInt("demo_inactivity_timeout_minutes")),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
