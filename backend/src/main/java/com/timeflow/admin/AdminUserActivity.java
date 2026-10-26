package com.timeflow.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.timeflow.entity.AppUser;

import java.time.Instant;

/**
 * TIMEFLOW-FIX-30 Stage 6: the response of {@code GET /api/admin/users/{id}/activity} - one user's
 * account information and usage counts, as the Admin User Activity view shows them.
 *
 * <p>A pure value type with one factory, {@link #of}: every rule about what the response says is
 * here, with no Spring, no repository and no clock of its own ({@code now} is passed in, the same
 * style as {@link AdminDashboardStatsCalculator}), so each rule is unit tested directly.
 *
 * <p><b>What is deliberately not here.</b> The record has no component for a password, a password
 * hash, a token or any configuration - there is nothing to leak because nothing of the kind is
 * ever copied in (AdminUserActivityTest asserts the component list). There is also no
 * "last activity": TimeFlow stores no per-request activity timestamp for an ordinary account (only
 * a demo session has one, {@code demo_last_activity_at}); {@code created_at} on tasks / records
 * only says when a row was made, not that the user did anything recently. Rather than present
 * an unrelated timestamp as activity, it is omitted - the spec asks for exactly that.
 */
public record AdminUserActivity(UserInfo user, Usage usage) {

  /**
   * Account information. {@code status} is {@link AppUser#effectiveStatus} - the same Stage 2 rule
   * User Management shows, never a second status - so a temporary ban that has already expired
   * reads ACTIVE here too. Null fields are left out of the JSON, as in the Admin User Management
   * list ({@code lastLoginAt} is absent for an account that never signed in; {@code bannedUntil}
   * is absent unless a ban is in force).
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record UserInfo(
      String id,
      String username,
      String email,
      String createdAt,
      String lastLoginAt,
      String status,
      String bannedUntil,
      // True for a Stage 3 public demo session (a users row with is_demo = true). Lets the admin
      // see that this "user" is a temporary visitor whose data is deleted automatically.
      boolean demoSession) {}

  /**
   * Usage counts. Every figure is computed from the user's existing rows on each request; none is
   * stored. {@code pendingTasks} is every task that is not completed ({@code pending} and
   * {@code in_progress}), so {@code completedTasks + pendingTasks == totalTasks}.
   * {@code totalTrackedMinutes} is the sum of {@code time_records.actual_minutes} - the project's
   * existing definition of actual time (see AnalyticsCalculator); the frontend formats it as "42h 15m".
   */
  public record Usage(
      long totalTasks,
      long completedTasks,
      long pendingTasks,
      long learningAreas,
      long roadmapTopics,
      long timeRecords,
      long totalTrackedMinutes) {}

  /**
   * @param trackedMinutes the SUM query's result; null (SQL's SUM over no rows is NULL) is zero,
   *                       never an error and never a made-up value
   */
  public static AdminUserActivity of(
      AppUser u,
      Instant now,
      long totalTasks,
      long completedTasks,
      long learningAreas,
      long roadmapTopics,
      long timeRecords,
      Long trackedMinutes) {
    String status = u.effectiveStatus(now);
    // Ban expiry only while a ban is actually in force. effectiveStatus == TEMPORARILY_BANNED
    // implies bannedUntil is non-null and in the future; an expired ban (status ACTIVE) or a
    // disabled account (which clears bannedUntil) has no "ban expiry" to report.
    Instant banExpiry = "TEMPORARILY_BANNED".equals(status) ? u.bannedUntil : null;

    UserInfo info = new UserInfo(
        u.id == null ? null : u.id.toString(),
        u.username,
        u.email,
        u.createdAt == null ? null : u.createdAt.toString(),
        u.lastLoginAt == null ? null : u.lastLoginAt.toString(),
        status,
        banExpiry == null ? null : banExpiry.toString(),
        u.isDemo);

    // Completed and total come from two separate COUNT queries, so a row written between them could
    // in theory make completed exceed total by one; clamp so "pending" can never be negative.
    long pending = Math.max(0L, totalTasks - completedTasks);

    return new AdminUserActivity(
        info,
        new Usage(totalTasks, completedTasks, pending, learningAreas, roadmapTopics, timeRecords,
            trackedMinutes == null ? 0L : trackedMinutes));
  }
}
