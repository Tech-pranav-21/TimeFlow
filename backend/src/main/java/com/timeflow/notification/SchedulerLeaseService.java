package com.timeflow.notification;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A PostgreSQL-backed, fenced lease for short scheduler runs across application instances. */
@Service
public class SchedulerLeaseService {
    private static final String CLAIM_SQL = """
            INSERT INTO scheduler_job_leases AS l (job_name, lease_token, locked_until, updated_at)
            VALUES (:jobName, :token, clock_timestamp() + (:leaseSeconds * INTERVAL '1 second'), clock_timestamp())
            ON CONFLICT (job_name) DO UPDATE SET
                lease_token = EXCLUDED.lease_token,
                locked_until = clock_timestamp() + (:leaseSeconds * INTERVAL '1 second'),
                updated_at = clock_timestamp()
            WHERE l.locked_until <= clock_timestamp()
            RETURNING l.lease_token
            """;
    private static final String RENEW_SQL = """
            UPDATE scheduler_job_leases
            SET locked_until = clock_timestamp() + (:leaseSeconds * INTERVAL '1 second'), updated_at = clock_timestamp()
            WHERE job_name = :jobName AND lease_token = :token AND locked_until > clock_timestamp()
            """;
    private static final String RELEASE_SQL = "DELETE FROM scheduler_job_leases WHERE job_name = :jobName AND lease_token = :token";

    private final NamedParameterJdbcTemplate jdbc;
    private final double leaseSeconds;

    public SchedulerLeaseService(NamedParameterJdbcTemplate jdbc,
                                 @Value("${app.notifications.scheduler.lease-seconds:600}") long leaseSeconds) {
        if (leaseSeconds < 30) throw new IllegalArgumentException("Scheduler lease must be at least 30 seconds");
        this.jdbc = jdbc;
        this.leaseSeconds = leaseSeconds;
    }

    public Optional<Lease> claim(String jobName) {
        UUID token = UUID.randomUUID();
        MapSqlParameterSource parameters = parameters(jobName, token);
        List<UUID> claimed = jdbc.query(CLAIM_SQL, parameters, (rs, row) -> rs.getObject(1, UUID.class));
        return claimed.isEmpty() ? Optional.empty() : Optional.of(new Lease(jobName, token));
    }

    /** Returns false when another instance has reclaimed this lease. */
    public boolean renew(Lease lease) {
        return jdbc.update(RENEW_SQL, parameters(lease.jobName(), lease.token())) == 1;
    }

    /** Token matching makes repeated completion safe and prevents a stale worker deleting a new lease. */
    public boolean complete(Lease lease) {
        return jdbc.update(RELEASE_SQL, parameters(lease.jobName(), lease.token())) == 1;
    }

    private MapSqlParameterSource parameters(String jobName, UUID token) {
        return new MapSqlParameterSource()
                .addValue("jobName", jobName)
                .addValue("token", token)
                .addValue("leaseSeconds", leaseSeconds);
    }

    public record Lease(String jobName, UUID token) {}
}
