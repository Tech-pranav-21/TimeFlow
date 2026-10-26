package com.timeflow.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.timeflow.demo.DemoSessionPolicy;
import com.timeflow.entity.AppUser;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * TIMEFLOW-FIX-30 Stage 8: one public demo session as the Admin Demo Management page sees it - and the
 * whole list response ({@link Response}).
 *
 * <p>A demo session is a {@code users} row with {@code is_demo = true} (Stage 3), so its id <em>is</em> the
 * session id. Everything here is derived from that row; nothing is stored or computed anywhere else.
 *
 * <h3>One source of truth for "expired"</h3>
 * The status and the remaining time come from {@link DemoSessionPolicy} - the very rule the JWT filter uses
 * to refuse an expired demo token and the cleanup sweep uses to delete it - so what the administrator sees
 * cannot disagree with what is enforced. Nothing in this class re-derives either limit. The summary's
 * {@code active} count is {@code !isExpired}, exactly as the Stage 5 dashboard's "Active Demo Sessions".
 *
 * <h3>Statuses</h3>
 * <ul>
 *   <li>{@code ACTIVE} - valid, more than {@link DemoSessionPolicy#EXPIRING_SOON_THRESHOLD} left;</li>
 *   <li>{@code EXPIRING_SOON} - valid, within that threshold of its end;</li>
 *   <li>{@code EXPIRED} - past a limit but not yet deleted: a cleanup candidate. The periodic sweep
 *       (Stage 3) removes these within minutes, so they do not stay listed.</li>
 * </ul>
 *
 * <h3>What is deliberately NOT here</h3>
 * No email, username, password hash, token or any other column of the row - a demo's email and username are
 * just {@code demo-<id>} and add nothing - and none of the session's data. The id is the only identifier, and
 * it is not a credential: a token is only valid with the server's signature.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdminDemoSession(
    String id,
    /** When the session started. */
    String createdAt,
    /** The last authenticated request (starts equal to createdAt). */
    String lastActivityAt,
    /** The fixed 2-hour maximum lifetime: the latest the session can ever end. */
    String maxLifetimeExpiresAt,
    /** When it will actually end: the earlier of the maximum lifetime and last activity + 30 minutes. */
    String expiresAt,
    /** Seconds from the moment of the response to {@code expiresAt}, never negative. */
    Long remainingSeconds,
    Status status) {

  public enum Status {
    ACTIVE,
    EXPIRING_SOON,
    EXPIRED
  }

  /** Counts over <em>all</em> demo sessions, however many of them the list is capped to. */
  public record Summary(
      /** Every demo session still stored. */
      long total,
      /** Not expired - includes the expiring-soon ones. Equals the dashboard's "Active Demo Sessions". */
      long active,
      /** The still-valid sessions within five minutes of their end (a subset of {@code active}). */
      long expiringSoon,
      /** Past a limit but not yet swept: what "Clean up expired" would remove. */
      long expired) {}

  /**
   * The list endpoint's body. {@code sessions} holds at most {@link #MAX_LISTED} (the newest); {@code
   * truncated} says whether more exist. The summary always covers every session.
   */
  public record Response(Summary summary, List<AdminDemoSession> sessions, boolean truncated) {}

  /** A hard cap so a burst of demo starts can never make this response unbounded. */
  public static final int MAX_LISTED = 200;

  public static Status statusOf(AppUser u, Instant now) {
    if (DemoSessionPolicy.isExpired(u, now)) {
      return Status.EXPIRED;
    }
    return DemoSessionPolicy.isExpiringSoon(u, now) ? Status.EXPIRING_SOON : Status.ACTIVE;
  }

  public static AdminDemoSession of(AppUser u, Instant now) {
    Instant end = DemoSessionPolicy.expiresAt(u);
    Duration left = DemoSessionPolicy.remaining(u, now);
    return new AdminDemoSession(
        u.id == null ? null : u.id.toString(),
        iso(u.createdAt),
        iso(u.demoLastActivityAt),
        iso(u.demoExpiresAt),
        iso(end),
        left == null ? null : left.toSeconds(),
        statusOf(u, now));
  }

  /**
   * Builds the list response from the demo rows. Rows that are not demo sessions are ignored (the caller
   * only ever passes demo rows; this keeps the class safe on its own). Newest first, the id breaking ties.
   */
  public static Response responseFor(List<AppUser> rows, Instant now) {
    List<AppUser> demos = rows.stream().filter(u -> u != null && u.isDemo).toList();

    long active = 0, expiringSoon = 0, expired = 0;
    for (AppUser u : demos) {
      switch (statusOf(u, now)) {
        case EXPIRED -> expired++;
        case EXPIRING_SOON -> {
          active++;
          expiringSoon++;
        }
        case ACTIVE -> active++;
      }
    }

    List<AdminDemoSession> listed = demos.stream()
        .sorted(Comparator.comparing((AppUser u) -> u.createdAt, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(u -> String.valueOf(u.id)))
        .limit(MAX_LISTED)
        .map(u -> of(u, now))
        .toList();

    return new Response(new Summary(demos.size(), active, expiringSoon, expired), listed, demos.size() > MAX_LISTED);
  }

  private static String iso(Instant instant) {
    return instant == null ? null : instant.toString();
  }
}
