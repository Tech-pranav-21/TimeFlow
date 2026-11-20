package com.timeflow.postgres;

import com.timeflow.notification.SchedulerLeaseService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/** Proves PostgreSQL's ON CONFLICT row locking, not an H2 approximation. */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
class PostgresSchedulerLeaseServiceTest {
    private static SchedulerLeaseService firstInstance;
    private static SchedulerLeaseService secondInstance;

    @BeforeAll
    static void migrate() throws Exception {
        PostgresTestDatabase.wipe();
        Flyway.configure()
                .dataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password())
                .locations("classpath:db/migration")
                .load().migrate();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password());
        firstInstance = new SchedulerLeaseService(new NamedParameterJdbcTemplate(dataSource), 30);
        secondInstance = new SchedulerLeaseService(new NamedParameterJdbcTemplate(dataSource), 30);
    }

    @BeforeEach
    void clearLeases() throws Exception {
        PostgresTestDatabase.exec("DELETE FROM scheduler_job_leases");
    }

    @Test
    void concurrentInstancesCanClaimOnlyOneExecution() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            Future<Optional<SchedulerLeaseService.Lease>> first = workers.submit(() -> claimWhenStarted(firstInstance, ready, start));
            Future<Optional<SchedulerLeaseService.Lease>> second = workers.submit(() -> claimWhenStarted(secondInstance, ready, start));
            ready.await();
            start.countDown();

            Optional<SchedulerLeaseService.Lease> firstLease = first.get();
            Optional<SchedulerLeaseService.Lease> secondLease = second.get();
            assertEquals(1, (firstLease.isPresent() ? 1 : 0) + (secondLease.isPresent() ? 1 : 0));
            assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM scheduler_job_leases WHERE job_name = 'notification-reminder-evaluation'"));
        }
    }

    @Test
    void expiredLeaseIsRecoveredByANewInstance() throws Exception {
        SchedulerLeaseService.Lease crashedWorker = firstInstance.claim("notification-reminder-evaluation").orElseThrow();
        PostgresTestDatabase.exec("UPDATE scheduler_job_leases SET locked_until = clock_timestamp() - interval '1 second'");

        SchedulerLeaseService.Lease recovered = secondInstance.claim("notification-reminder-evaluation").orElseThrow();

        assertNotEquals(crashedWorker.token(), recovered.token());
        assertTrue(secondInstance.complete(recovered));
    }

    @Test
    void staleWorkerCannotCompleteAReclaimedLease() throws Exception {
        SchedulerLeaseService.Lease stale = firstInstance.claim("notification-reminder-evaluation").orElseThrow();
        PostgresTestDatabase.exec("UPDATE scheduler_job_leases SET locked_until = clock_timestamp() - interval '1 second'");
        SchedulerLeaseService.Lease current = secondInstance.claim("notification-reminder-evaluation").orElseThrow();

        assertFalse(firstInstance.complete(stale));
        assertTrue(secondInstance.complete(current));
        assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM scheduler_job_leases"));
    }

    @Test
    void restartCanRecoverAnExpiredLeaseAndCompletionIsIdempotent() throws Exception {
        SchedulerLeaseService.Lease beforeRestart = firstInstance.claim("notification-reminder-evaluation").orElseThrow();
        assertFalse(secondInstance.claim("notification-reminder-evaluation").isPresent());
        PostgresTestDatabase.exec("UPDATE scheduler_job_leases SET locked_until = clock_timestamp() - interval '1 second'");

        SchedulerLeaseService.Lease afterRestart = secondInstance.claim("notification-reminder-evaluation").orElseThrow();
        assertNotEquals(beforeRestart.token(), afterRestart.token());
        assertTrue(secondInstance.complete(afterRestart));
        assertFalse(secondInstance.complete(afterRestart));
    }

    private Optional<SchedulerLeaseService.Lease> claimWhenStarted(SchedulerLeaseService service,
                                                                    CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        start.await();
        return service.claim("notification-reminder-evaluation");
    }
}
