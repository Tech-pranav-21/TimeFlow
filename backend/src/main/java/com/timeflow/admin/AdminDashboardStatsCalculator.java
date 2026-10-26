package com.timeflow.admin;

import com.timeflow.demo.DemoSessionPolicy;
import com.timeflow.entity.AppUser;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;

/**
 * TIMEFLOW-FIX-30 Stage 5: the numbers shown on the Admin Dashboard.
 *
 * <p>Pure and dependency-free (like {@link com.timeflow.insights.AnalyticsCalculator}): it takes
 * the already-loaded {@code users} rows plus an explicit {@code now} and time zone, so every
 * boundary can be tested with a fixed instant and nothing here reads a clock or a database.
 *
 * <h3>Nothing is re-implemented</h3>
 * <ul>
 *   <li>Account status is {@link AppUser#effectiveStatus(Instant)} - the exact Stage 2 rule that
 *       Admin User Management displays. No status is stored, so a ban that has expired is simply
 *       ACTIVE again here, with no job or flag involved.</li>
 *   <li>"Active demo session" is {@code !}{@link DemoSessionPolicy#isExpired} - the exact Stage 3
 *       rule that gates demo requests and drives the cleanup sweep (30-minute inactivity or
 *       2-hour maximum lifetime, whichever comes first).</li>
 * </ul>
 *
 * <h3>Demo rows are not users</h3>
 * A demo session is a real {@code users} row flagged {@code isDemo} (Stage 3). Counting those as
 * users would inflate Total / Active Users and "New Users" with anonymous visitors that vanish
 * within two hours, so the user and registration statistics cover only {@code isDemo == false}
 * rows, and demo rows are reported only in the demo statistics. Consequently
 * {@code totalUsers == activeUsers + temporarilyBannedUsers + disabledUsers} always holds.
 *
 * <h3>Time conventions</h3>
 * "Today" is the current calendar day in the application time zone ({@code app.timezone}, the
 * same zone the timetable today-lock and Insights use), starting at 00:00 in that zone and
 * <em>inclusive</em>. "Last 7 days" / "this week" is today plus the six preceding calendar days,
 * and "last 30 days" is today plus the 29 preceding calendar days - the same
 * {@code end.minusDays(6)} convention {@code InsightsController} uses for its 7-day windows. Every
 * window start is inclusive (a row created exactly at 00:00 counts) and ends at {@code now}.
 * Calendar-day windows (rather than rolling 168/720 hours) mean the figures change only at local
 * midnight and always satisfy {@code today <= last 7 days <= last 30 days}.
 *
 * <h3>Known limit of "started" demo counts</h3>
 * They count the demo rows that still exist. {@code DemoSessionCleanupService} deletes an expired
 * demo session (and its data) within minutes of expiry and no per-session history is kept
 * (Stage 3 deliberately has no second tracking store), so "started today / this week" can only
 * cover sessions that have not yet been cleaned up. See STAGE5_REPORT.md.
 */
public final class AdminDashboardStatsCalculator {

    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_BANNED = "TEMPORARILY_BANNED";
    private static final String STATUS_DISABLED = "DISABLED";

    private AdminDashboardStatsCalculator() {}

    /** The exact response body of {@code GET /api/admin/dashboard/stats} - counts only, nothing else. */
    public record AdminDashboardStats(
            long totalUsers,
            long activeUsers,
            long temporarilyBannedUsers,
            long disabledUsers,
            long newUsersToday,
            long newUsersLast7Days,
            long newUsersLast30Days,
            long activeDemoSessions,
            long demoSessionsToday,
            long demoSessionsThisWeek) {}

    public static AdminDashboardStats calculate(Collection<AppUser> allUsers, Instant now, ZoneId zone) {
        LocalDate today = now.atZone(zone).toLocalDate();
        Instant startOfToday = today.atStartOfDay(zone).toInstant();
        Instant startOf7Days = today.minusDays(6).atStartOfDay(zone).toInstant();
        Instant startOf30Days = today.minusDays(29).atStartOfDay(zone).toInstant();

        long total = 0, active = 0, banned = 0, disabled = 0;
        long newToday = 0, new7 = 0, new30 = 0;
        long activeDemo = 0, demoToday = 0, demoWeek = 0;

        for (AppUser u : allUsers) {
            if (u.isDemo) {
                if (!DemoSessionPolicy.isExpired(u, now)) {
                    activeDemo++;
                }
                if (startedOnOrAfter(u, startOfToday)) {
                    demoToday++;
                }
                if (startedOnOrAfter(u, startOf7Days)) {
                    demoWeek++;
                }
                continue;
            }

            total++;
            switch (u.effectiveStatus(now)) {
                case STATUS_DISABLED -> disabled++;
                case STATUS_BANNED -> banned++;
                case STATUS_ACTIVE -> active++;
                default -> throw new IllegalStateException("Unknown account status: " + u.effectiveStatus(now));
            }
            if (startedOnOrAfter(u, startOfToday)) {
                newToday++;
            }
            if (startedOnOrAfter(u, startOf7Days)) {
                new7++;
            }
            if (startedOnOrAfter(u, startOf30Days)) {
                new30++;
            }
        }

        return new AdminDashboardStats(total, active, banned, disabled, newToday, new7, new30, activeDemo, demoToday, demoWeek);
    }

    private static boolean startedOnOrAfter(AppUser u, Instant windowStart) {
        return u.createdAt != null && !u.createdAt.isBefore(windowStart);
    }
}
