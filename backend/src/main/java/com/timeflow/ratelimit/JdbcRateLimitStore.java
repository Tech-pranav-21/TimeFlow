package com.timeflow.ratelimit;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * TIMEFLOW-FIX-30 Stage 4: PostgreSQL-backed counters ({@code rate_limit_counters}, migration V9).
 *
 * <p>The database every backend instance already shares is the one place all instances agree on,
 * so a limit of "5 per 15 minutes" stays 5 however many Render instances run. No new service is
 * introduced.
 *
 * <p><b>Atomicity.</b> {@link #acquire} is a single {@code INSERT ... ON CONFLICT DO UPDATE ...
 * WHERE ... RETURNING} statement. PostgreSQL row-locks the conflicting row, so concurrent calls
 * for the same (bucket, client) are serialised, and each one re-evaluates the {@code WHERE} against
 * the latest committed row: exactly {@code limit} callers can ever be granted a slot per window.
 * A denied call updates nothing ({@code RETURNING} yields no row). The statement auto-commits on
 * its own connection (this code never runs inside the request's JPA transaction), so a reserved
 * slot is durable before the request is processed.
 *
 * <p><b>Time.</b> All window arithmetic uses the database's {@code now()}, not the JVM clock, so
 * clock skew between backend instances cannot shorten or lengthen a window.
 */
@Repository
public class JdbcRateLimitStore implements RateLimitStore {

    private static final String ACQUIRE_SQL = """
            INSERT INTO rate_limit_counters AS c (bucket, client_key, window_start, expires_at, attempt_count)
            VALUES (:bucket, :clientKey, now(), now() + (CAST(:windowSeconds AS double precision) * INTERVAL '1 second'), 1)
            ON CONFLICT (bucket, client_key) DO UPDATE SET
                window_start  = CASE WHEN c.expires_at <= now() THEN now() ELSE c.window_start END,
                expires_at    = CASE WHEN c.expires_at <= now()
                                     THEN now() + (CAST(:windowSeconds AS double precision) * INTERVAL '1 second')
                                     ELSE c.expires_at END,
                attempt_count = CASE WHEN c.expires_at <= now() THEN 1 ELSE c.attempt_count + 1 END
            WHERE c.expires_at <= now() OR c.attempt_count < :limit
            RETURNING c.window_start
            """;

    private static final String RETRY_AFTER_SQL = """
            SELECT CAST(GREATEST(1, CEIL(EXTRACT(EPOCH FROM (expires_at - now())))) AS bigint)
            FROM rate_limit_counters
            WHERE bucket = :bucket AND client_key = :clientKey
            """;

    private static final String RELEASE_SQL = """
            UPDATE rate_limit_counters
            SET attempt_count = GREATEST(attempt_count - 1, 0)
            WHERE bucket = :bucket AND client_key = :clientKey AND window_start = :windowStart
            """;

    private static final String PURGE_SQL = "DELETE FROM rate_limit_counters WHERE expires_at <= now()";

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcRateLimitStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Acquisition acquire(RateLimitBucket bucket, String clientKey, int limit, Duration window) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("bucket", bucket.name())
                .addValue("clientKey", clientKey)
                .addValue("limit", limit)
                .addValue("windowSeconds", window.toMillis() / 1000.0);
        List<Instant> granted = jdbc.query(ACQUIRE_SQL, p,
                (rs, i) -> rs.getObject("window_start", OffsetDateTime.class).toInstant());
        if (!granted.isEmpty()) {
            return Acquisition.granted(granted.get(0));
        }
        List<Long> retry = jdbc.query(RETRY_AFTER_SQL, p, (rs, i) -> rs.getLong(1));
        return Acquisition.denied(retry.isEmpty() ? 1 : retry.get(0));
    }

    @Override
    public void release(RateLimitBucket bucket, String clientKey, Instant windowStart) {
        jdbc.update(RELEASE_SQL, new MapSqlParameterSource()
                .addValue("bucket", bucket.name())
                .addValue("clientKey", clientKey)
                .addValue("windowStart", OffsetDateTime.ofInstant(windowStart, ZoneOffset.UTC)));
    }

    @Override
    public int purgeExpired() {
        return jdbc.update(PURGE_SQL, new MapSqlParameterSource());
    }
}
