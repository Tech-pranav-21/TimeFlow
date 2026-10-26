package com.timeflow.admin;

import com.timeflow.admin.AdminSystemHealth.Component;
import com.timeflow.admin.AdminSystemHealth.Reason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * TIMEFLOW-FIX-30 Stage 9: the System Health check behind {@code GET /api/admin/system-health}.
 *
 * <h3>The database check is real, and as light as a check can be</h3>
 * It takes one connection from the application's own pool, asks the JDBC driver whether that connection is still
 * valid ({@link Connection#isValid}) and gives it back. That is the standard JDBC liveness call: it round-trips to
 * the database, but runs no SQL statement of ours and reads no table. Nothing is cached - every call is a new
 * check - so a result is never older than the request that asked for it.
 *
 * <h3>It cannot hang the request</h3>
 * When the database is unreachable, the pool's {@code getConnection()} would block for the pool's own connection
 * timeout (Hikari: 30 seconds), long past any useful health answer. So the probe runs on its own small thread and
 * the caller waits at most {@code app.health.database-timeout-ms} (default 3000). On timeout the probe is
 * interrupted and the database is reported {@code DOWN} / {@code TIMEOUT}. Safeguards:
 * <ul>
 *   <li><b>One check at a time.</b> Callers that arrive while a check is running share it instead of starting
 *       another, so repeated refreshes can never multiply load on a struggling database.</li>
 *   <li><b>Bounded.</b> One worker thread and a queue of one. If a probe is stuck in a call that ignores
 *       interruption, further checks are refused immediately (reported as {@code TIMEOUT}) rather than piling up
 *       threads or tasks.</li>
 * </ul>
 *
 * <h3>Never throws, never leaks</h3>
 * Every failure becomes a fixed {@link Reason} code. The exception text - which for JDBC can contain a host, port,
 * database name or user - is not returned and not logged at WARN; the log line names only the exception class (the
 * full exception is at DEBUG, server-side). Callers get a result for every outcome, so the controller cannot
 * produce a 500 from a failing database.
 *
 * <h3>Slow is not the same as down</h3>
 * A check that succeeds but took longer than {@code app.health.database-slow-ms} (default 1000) is
 * {@code DEGRADED} / {@code SLOW_RESPONSE}; the measured time is reported. The measurement covers obtaining the
 * connection (so waiting for a busy pool counts) and the validation.
 *
 * <p>The backend component is {@code UP} because this method ran: the request reached the application, passed
 * authentication and was answered. It is not a second, invented check.
 */
@Service
public class SystemHealthService implements AutoCloseable {

  private static final Logger log = LoggerFactory.getLogger(SystemHealthService.class);

  static final long DEFAULT_TIMEOUT_MS = 3000;
  static final long DEFAULT_SLOW_MS = 1000;

  private final DataSource dataSource;
  private final Supplier<String> version;
  private final long timeoutMs;
  private final long slowMs;
  private final int validationTimeoutSeconds;
  private final Supplier<Instant> now;
  private final LongSupplier nanoTime;
  private final LongSupplier uptimeMillis;
  private final ExecutorService executor;

  /** The check currently running (or finished) - guarded by {@code this}. Shared by concurrent callers. */
  private Future<Probe> inFlight;

  @Autowired
  public SystemHealthService(
      DataSource dataSource,
      ObjectProvider<BuildProperties> buildProperties,
      @Value("${app.health.database-timeout-ms:3000}") long timeoutMs,
      @Value("${app.health.database-slow-ms:1000}") long slowMs) {
    this(
        dataSource,
        () -> {
          BuildProperties build = buildProperties.getIfAvailable();
          return build == null ? null : build.getVersion();
        },
        timeoutMs,
        slowMs,
        Instant::now,
        System::nanoTime,
        () -> ManagementFactory.getRuntimeMXBean().getUptime());
  }

  /** For tests: every clock is injectable, so timing rules are tested without sleeping. */
  SystemHealthService(
      DataSource dataSource,
      Supplier<String> version,
      long timeoutMs,
      long slowMs,
      Supplier<Instant> now,
      LongSupplier nanoTime,
      LongSupplier uptimeMillis) {
    if (timeoutMs < 1 || slowMs < 1) {
      // Same rule as the rate-limit settings: a nonsensical value stops startup instead of silently disabling the check.
      throw new IllegalArgumentException("app.health.database-timeout-ms and app.health.database-slow-ms must be at least 1");
    }
    this.dataSource = dataSource;
    this.version = version;
    this.timeoutMs = timeoutMs;
    this.slowMs = slowMs;
    this.validationTimeoutSeconds = (int) Math.max(1, Math.min(Integer.MAX_VALUE, (timeoutMs + 999) / 1000));
    this.now = now;
    this.nanoTime = nanoTime;
    this.uptimeMillis = uptimeMillis;
    this.executor = new ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(1),
        runnable -> {
          Thread thread = new Thread(runnable, "system-health-db-check");
          thread.setDaemon(true);
          return thread;
        },
        new ThreadPoolExecutor.AbortPolicy());
  }

  /** Runs one health check now and reports it. Never throws. */
  public AdminSystemHealth check() {
    Component backend = Component.up();
    Component database = checkDatabase();
    return new AdminSystemHealth(
        AdminSystemHealth.overall(backend, database),
        now.get().toString(),
        safeVersion(),
        Math.max(0L, uptimeMillis.getAsLong()) / 1000,
        backend,
        database);
  }

  private String safeVersion() {
    try {
      String v = version.get();
      return v == null || v.isBlank() ? null : v;
    } catch (RuntimeException e) {
      return null;
    }
  }

  private Component checkDatabase() {
    Future<Probe> attempt;
    try {
      synchronized (this) {
        if (inFlight == null || inFlight.isDone()) {
          inFlight = executor.submit(this::probe);
        }
        attempt = inFlight;
      }
    } catch (RejectedExecutionException e) {
      // A previous probe is still stuck in a call that ignored its interrupt: refuse rather than queue more work.
      log.warn("Database health check not started: an earlier check has not finished");
      return Component.down(Reason.TIMEOUT);
    }

    try {
      Probe probe = attempt.get(timeoutMs, TimeUnit.MILLISECONDS);
      if (!probe.valid()) {
        log.warn("Database health check failed: the connection did not validate");
        return Component.down(Reason.CHECK_FAILED);
      }
      long responseMs = probe.elapsedNanos() / 1_000_000L;
      return responseMs > slowMs ? Component.degraded(Reason.SLOW_RESPONSE, responseMs) : Component.up(responseMs);
    } catch (TimeoutException | CancellationException e) {
      // CancellationException: a concurrent caller sharing this probe hit its own timeout and cancelled it.
      attempt.cancel(true);
      log.warn("Database health check timed out after {} ms", timeoutMs);
      return Component.down(Reason.TIMEOUT);
    } catch (ExecutionException e) {
      Throwable cause = e.getCause() == null ? e : e.getCause();
      // Class name only: a JDBC message can carry the host, port, database or user.
      log.warn("Database health check failed: {}", cause.getClass().getSimpleName());
      log.debug("Database health check failure detail", cause);
      return Component.down(Reason.CHECK_FAILED);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Component.down(Reason.CHECK_FAILED);
    }
  }

  /** Runs on the probe thread. Throws on any failure; the caller turns that into a fixed reason code. */
  private Probe probe() throws SQLException {
    long start = nanoTime.getAsLong();
    try (Connection connection = dataSource.getConnection()) {
      boolean valid = connection.isValid(validationTimeoutSeconds);
      return new Probe(valid, nanoTime.getAsLong() - start);
    }
  }

  private record Probe(boolean valid, long elapsedNanos) {}

  /** Releases the probe thread on application shutdown (Spring calls close() on singleton beans). */
  @Override
  public void close() {
    executor.shutdownNow();
  }
}
