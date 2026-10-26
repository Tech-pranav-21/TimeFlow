package com.timeflow.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * TIMEFLOW-FIX-30 Stage 9: what the Admin System Health page is told - and nothing else. This record is the whole
 * response body of {@code GET /api/admin/system-health}.
 *
 * <h3>Minimum information</h3>
 * Overall status, the time the check finished, two components (the backend and the database), the application
 * version and the process uptime. There is deliberately <em>no</em> free text from the server: a failed check is
 * a fixed {@link Reason} code the page words itself, so no exception message - which for a JDBC failure can carry a
 * host name, port, database name or user - can ever reach the response. There is no database product or version,
 * pool statistics, URL, user name, host name, environment variable, JVM detail or header.
 *
 * <h3>Honest by construction</h3>
 * <ul>
 *   <li>{@link #backend} is {@code UP} because the request was answered at all - that is the check. It is never
 *       built from anything else.</li>
 *   <li>{@link #database} is {@code UP} only when a connection was really obtained and validated in time. A
 *       failure, a timeout or a slow answer is reported as such; nothing defaults to healthy.</li>
 *   <li>{@link #version} is omitted (not guessed) when the build did not record one; {@code responseTimeMs} is
 *       present only on a component whose check completed and was measured.</li>
 * </ul>
 *
 * <h3>Statuses</h3>
 * Components and the overall result share one vocabulary: {@code UP} (healthy), {@code DEGRADED} (working, but
 * not as it should - the database answered slower than the configured threshold) and {@code DOWN} (unhealthy).
 * The overall status is the worst of the components; see {@link #overall}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdminSystemHealth(
    /** Worst of {@link #backend} and {@link #database}. */
    Status status,
    /** When the check finished, ISO-8601 UTC, from the server clock. */
    String checkedAt,
    /** The application version recorded at build time; absent when it is not available. */
    String version,
    /** Seconds the server process has been running. */
    Long uptimeSeconds,
    Component backend,
    Component database) {

  public enum Status {
    UP,
    DEGRADED,
    DOWN
  }

  /**
   * Why a component is not {@code UP}. Fixed codes only - the page turns each into a sentence.
   * <ul>
   *   <li>{@code TIMEOUT} - the database did not answer within the configured limit;</li>
   *   <li>{@code CHECK_FAILED} - a connection could not be obtained or did not validate, or the check could not
   *       be completed;</li>
   *   <li>{@code SLOW_RESPONSE} - the database answered, but slower than the configured threshold.</li>
   * </ul>
   */
  public enum Reason {
    TIMEOUT,
    CHECK_FAILED,
    SLOW_RESPONSE
  }

  /** One checked part of the system. {@code reason} is absent when {@code UP}; {@code responseTimeMs} only when measured. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Component(Status status, Reason reason, Long responseTimeMs) {

    public static Component up() {
      return new Component(Status.UP, null, null);
    }

    public static Component up(long responseTimeMs) {
      return new Component(Status.UP, null, responseTimeMs);
    }

    public static Component degraded(Reason reason, long responseTimeMs) {
      return new Component(Status.DEGRADED, reason, responseTimeMs);
    }

    public static Component down(Reason reason) {
      return new Component(Status.DOWN, reason, null);
    }
  }

  /** The worst status among the components: any {@code DOWN} is {@code DOWN}, else any {@code DEGRADED} is {@code DEGRADED}, else {@code UP}. */
  public static Status overall(Component... components) {
    Status worst = Status.UP;
    for (Component component : components) {
      if (component == null || component.status() == null) {
        // A component that was not evaluated is never "healthy".
        return Status.DOWN;
      }
      if (component.status().ordinal() > worst.ordinal()) {
        worst = component.status();
      }
    }
    return worst;
  }
}
