package com.timeflow.admin;

import static org.junit.jupiter.api.Assertions.*;

import com.timeflow.admin.AdminDashboardStatsCalculator.AdminDashboardStats;
import com.timeflow.entity.AppUser;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 5: pure unit tests for the Admin Dashboard statistics - no Spring
 * context, no database, a fixed clock. Same style as AppUserStatusTest / DemoSessionPolicyTest.
 *
 * <p>Fixed reference point: NOW = 2026-10-02T09:30:00Z = 15:00 on 2 Oct 2026 in Asia/Kolkata
 * (UTC+05:30, no DST). In that zone the window starts are therefore:
 * <ul>
 *   <li>today        = 2 Oct 00:00 IST = 2026-10-01T18:30:00Z</li>
 *   <li>last 7 days  = 26 Sep 00:00 IST = 2026-09-25T18:30:00Z (today + 6 preceding days)</li>
 *   <li>last 30 days = 3 Sep 00:00 IST = 2026-09-02T18:30:00Z (today + 29 preceding days)</li>
 * </ul>
 */
class AdminDashboardStatsCalculatorTest {

    private static final ZoneId KOLKATA = ZoneId.of("Asia/Kolkata");
    private static final Instant NOW = Instant.parse("2026-10-02T09:30:00Z");
    private static final Instant START_OF_TODAY = Instant.parse("2026-10-01T18:30:00Z");
    private static final Instant START_OF_7_DAYS = Instant.parse("2026-09-25T18:30:00Z");
    private static final Instant START_OF_30_DAYS = Instant.parse("2026-09-02T18:30:00Z");

    private static final Instant LONG_AGO = NOW.minus(Duration.ofDays(200));

    // ---- builders ------------------------------------------------------------------------------

    private static AppUser user(Instant createdAt) {
        AppUser u = new AppUser("u" + System.nanoTime() + "@example.com", "u" + System.nanoTime(), "hash");
        u.createdAt = createdAt;
        return u;
    }

    private static AppUser bannedUntil(Instant createdAt, Instant until) {
        AppUser u = user(createdAt);
        u.bannedUntil = until;
        return u;
    }

    private static AppUser disabledUser(Instant createdAt) {
        AppUser u = user(createdAt);
        u.disabled = true;
        return u;
    }

    private static AppUser demo(Instant createdAt, Instant expiresAt, Instant lastActivity) {
        AppUser u = user(createdAt);
        u.isDemo = true;
        u.demoExpiresAt = expiresAt;
        u.demoLastActivityAt = lastActivity;
        return u;
    }

    /** A demo session started {@code age} ago, with the real Stage 3 lifetime (2 h) and active just now. */
    private static AppUser liveDemoStartedAgo(Duration age) {
        Instant started = NOW.minus(age);
        return demo(started, started.plus(Duration.ofHours(2)), NOW.minus(Duration.ofMinutes(1)));
    }

    private static AdminDashboardStats stats(AppUser... users) {
        return AdminDashboardStatsCalculator.calculate(List.of(users), NOW, KOLKATA);
    }

    // ---- empty / zero state --------------------------------------------------------------------

    @Test
    void noUsersAtAllGivesZeroForEveryStatistic() {
        AdminDashboardStats s = AdminDashboardStatsCalculator.calculate(List.of(), NOW, KOLKATA);
        assertEquals(new AdminDashboardStats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), s);
    }

    // ---- user statistics -----------------------------------------------------------------------

    @Test
    void totalUserCountIsEveryRegisteredAccountRegardlessOfStatus() {
        AdminDashboardStats s = stats(
                user(LONG_AGO),
                user(LONG_AGO),
                bannedUntil(LONG_AGO, NOW.plus(Duration.ofDays(1))),
                disabledUser(LONG_AGO));
        assertEquals(4, s.totalUsers());
    }

    @Test
    void activeUserCountExcludesBannedAndDisabledUsers() {
        AdminDashboardStats s = stats(
                user(LONG_AGO),
                user(LONG_AGO),
                user(LONG_AGO),
                bannedUntil(LONG_AGO, NOW.plus(Duration.ofHours(1))),
                disabledUser(LONG_AGO));
        assertEquals(3, s.activeUsers());
    }

    @Test
    void temporarilyBannedCountIncludesOnlyCurrentlyActiveBans() {
        AdminDashboardStats s = stats(
                bannedUntil(LONG_AGO, NOW.plus(Duration.ofMinutes(1))),
                bannedUntil(LONG_AGO, NOW.plus(Duration.ofDays(30))),
                user(LONG_AGO));
        assertEquals(2, s.temporarilyBannedUsers());
    }

    @Test
    void disabledCountIncludesDisabledUsers() {
        AdminDashboardStats s = stats(disabledUser(LONG_AGO), disabledUser(LONG_AGO), user(LONG_AGO));
        assertEquals(2, s.disabledUsers());
    }

    @Test
    void expiredBanIsNotCountedAsBannedAndTheUserIsCountedActiveAgain() {
        AdminDashboardStats s = stats(
                bannedUntil(LONG_AGO, NOW.minus(Duration.ofHours(1))),
                bannedUntil(LONG_AGO, NOW.minus(Duration.ofDays(30))));
        assertEquals(0, s.temporarilyBannedUsers());
        assertEquals(2, s.activeUsers());
        assertEquals(2, s.totalUsers());
    }

    @Test
    void banExpiringExactlyNowIsAlreadyOverAndNotCounted() {
        // Same boundary as AppUser#effectiveStatus / isBlocked: bannedUntil == now has taken effect.
        AdminDashboardStats s = stats(bannedUntil(LONG_AGO, NOW));
        assertEquals(0, s.temporarilyBannedUsers());
        assertEquals(1, s.activeUsers());
    }

    @Test
    void disabledAccountWithAStaleBanTimestampIsCountedOnlyAsDisabled() {
        AppUser u = disabledUser(LONG_AGO);
        u.bannedUntil = NOW.plus(Duration.ofDays(1));
        AdminDashboardStats s = stats(u);
        assertEquals(1, s.disabledUsers());
        assertEquals(0, s.temporarilyBannedUsers());
        assertEquals(0, s.activeUsers());
    }

    @Test
    void activeBannedAndDisabledAlwaysSumToTotal() {
        AdminDashboardStats s = stats(
                user(LONG_AGO),
                user(NOW),
                bannedUntil(LONG_AGO, NOW.plus(Duration.ofDays(1))),
                bannedUntil(LONG_AGO, NOW.minus(Duration.ofDays(1))),
                bannedUntil(LONG_AGO, NOW),
                disabledUser(LONG_AGO),
                liveDemoStartedAgo(Duration.ofMinutes(10)));
        assertEquals(s.totalUsers(), s.activeUsers() + s.temporarilyBannedUsers() + s.disabledUsers());
        assertEquals(6, s.totalUsers());
    }

    // ---- registration statistics ---------------------------------------------------------------

    @Test
    void newUsersTodayCountsAccountsCreatedSinceStartOfTheCurrentDay() {
        AdminDashboardStats s = stats(
                user(NOW),
                user(NOW.minus(Duration.ofHours(5))),
                user(START_OF_TODAY),
                user(NOW.minus(Duration.ofDays(1))),
                user(LONG_AGO));
        assertEquals(3, s.newUsersToday());
    }

    @Test
    void todayBoundaryIsInclusiveAtMidnightAndExcludesTheInstantBefore() {
        assertEquals(1, stats(user(START_OF_TODAY)).newUsersToday());
        assertEquals(0, stats(user(START_OF_TODAY.minusNanos(1))).newUsersToday());
    }

    @Test
    void newUsersLast7DaysIsTodayPlusTheSixPrecedingCalendarDays() {
        AdminDashboardStats s = stats(
                user(NOW),
                user(NOW.minus(Duration.ofDays(3))),
                user(START_OF_7_DAYS),
                user(START_OF_7_DAYS.minusNanos(1)),
                user(NOW.minus(Duration.ofDays(20))));
        assertEquals(3, s.newUsersLast7Days());
    }

    @Test
    void newUsersLast30DaysIsTodayPlusTheTwentyNinePrecedingCalendarDays() {
        AdminDashboardStats s = stats(
                user(NOW),
                user(NOW.minus(Duration.ofDays(15))),
                user(START_OF_30_DAYS),
                user(START_OF_30_DAYS.minusNanos(1)),
                user(NOW.minus(Duration.ofDays(90))));
        assertEquals(3, s.newUsersLast30Days());
    }

    @Test
    void registrationWindowsAreNested() {
        AdminDashboardStats s = stats(
                user(NOW),
                user(NOW.minus(Duration.ofDays(2))),
                user(NOW.minus(Duration.ofDays(10))),
                user(NOW.minus(Duration.ofDays(100))));
        assertEquals(1, s.newUsersToday());
        assertEquals(2, s.newUsersLast7Days());
        assertEquals(3, s.newUsersLast30Days());
        assertEquals(4, s.totalUsers());
        assertTrue(s.newUsersToday() <= s.newUsersLast7Days());
        assertTrue(s.newUsersLast7Days() <= s.newUsersLast30Days());
    }

    @Test
    void registrationCountsIncludeBannedAndDisabledAccountsAndExcludeDemoSessions() {
        AdminDashboardStats s = stats(
                user(NOW),
                bannedUntil(NOW, NOW.plus(Duration.ofDays(1))),
                disabledUser(NOW),
                liveDemoStartedAgo(Duration.ofMinutes(5)));
        assertEquals(3, s.newUsersToday());
        assertEquals(3, s.newUsersLast7Days());
        assertEquals(3, s.newUsersLast30Days());
    }

    @Test
    void todayFollowsTheApplicationTimeZoneNotUtc() {
        // 2026-10-01T20:00Z is still 1 Oct in UTC, but already 01:30 on 2 Oct in Asia/Kolkata. NOW is
        // 2 Oct in both zones, so only the application time zone makes this account "new today".
        AppUser lateUtcEvening = user(Instant.parse("2026-10-01T20:00:00Z"));

        assertEquals(1, AdminDashboardStatsCalculator.calculate(List.of(lateUtcEvening), NOW, KOLKATA).newUsersToday());
        assertEquals(0, AdminDashboardStatsCalculator.calculate(List.of(lateUtcEvening), NOW, ZoneId.of("UTC")).newUsersToday());
    }

    // ---- demo statistics -----------------------------------------------------------------------

    @Test
    void activeDemoSessionsCountsOnlyNonExpiredSessions() {
        AdminDashboardStats s = stats(
                liveDemoStartedAgo(Duration.ofMinutes(5)),
                liveDemoStartedAgo(Duration.ofMinutes(90)),
                user(LONG_AGO));
        assertEquals(2, s.activeDemoSessions());
    }

    @Test
    void demoSessionPastItsMaximumLifetimeIsNotActive() {
        Instant started = NOW.minus(Duration.ofHours(3));
        // Recent activity, but the fixed 2-hour lifetime ended an hour ago.
        AppUser expired = demo(started, started.plus(Duration.ofHours(2)), NOW.minus(Duration.ofMinutes(1)));
        AdminDashboardStats s = stats(expired);
        assertEquals(0, s.activeDemoSessions());
    }

    @Test
    void demoSessionIdleLongerThanTheInactivityTimeoutIsNotActive() {
        Instant started = NOW.minus(Duration.ofHours(1));
        // Still inside its 2-hour lifetime, but idle for 31 minutes (limit is 30).
        AppUser idle = demo(started, started.plus(Duration.ofHours(2)), NOW.minus(Duration.ofMinutes(31)));
        assertEquals(0, stats(idle).activeDemoSessions());
    }

    @Test
    void demoSessionIdleForLessThanTheInactivityTimeoutIsStillActive() {
        Instant started = NOW.minus(Duration.ofHours(1));
        AppUser idle = demo(started, started.plus(Duration.ofHours(2)), NOW.minus(Duration.ofMinutes(29)));
        assertEquals(1, stats(idle).activeDemoSessions());
    }

    @Test
    void demoSessionWhoseLifetimeEndsExactlyNowIsNotActive() {
        AppUser u = demo(NOW.minus(Duration.ofHours(2)), NOW, NOW.minus(Duration.ofMinutes(1)));
        assertEquals(0, stats(u).activeDemoSessions());
    }

    @Test
    void demoSessionsTodayCountsSessionsStartedSinceStartOfTheCurrentDay() {
        AdminDashboardStats s = stats(
                liveDemoStartedAgo(Duration.ofMinutes(5)),
                liveDemoStartedAgo(Duration.ofHours(1)),
                demo(START_OF_TODAY, START_OF_TODAY.plus(Duration.ofHours(2)), START_OF_TODAY),
                demo(START_OF_TODAY.minusNanos(1), START_OF_TODAY.plus(Duration.ofHours(2)), START_OF_TODAY),
                user(NOW));
        assertEquals(3, s.demoSessionsToday());
    }

    @Test
    void demoSessionsThisWeekUsesTheSameSevenDayWindowAsRegistrations() {
        Instant old = NOW.minus(Duration.ofDays(10));
        AdminDashboardStats s = stats(
                liveDemoStartedAgo(Duration.ofMinutes(5)),
                demo(NOW.minus(Duration.ofDays(3)), NOW.minus(Duration.ofDays(3)).plus(Duration.ofHours(2)), NOW.minus(Duration.ofDays(3))),
                demo(START_OF_7_DAYS, START_OF_7_DAYS.plus(Duration.ofHours(2)), START_OF_7_DAYS),
                demo(START_OF_7_DAYS.minusNanos(1), START_OF_7_DAYS.plus(Duration.ofHours(2)), START_OF_7_DAYS),
                demo(old, old.plus(Duration.ofHours(2)), old));
        assertEquals(3, s.demoSessionsThisWeek());
        assertTrue(s.demoSessionsToday() <= s.demoSessionsThisWeek());
    }

    @Test
    void expiredButNotYetCleanedUpSessionsStillCountAsStartedButNotAsActive() {
        Instant started = NOW.minus(Duration.ofHours(4));
        AppUser expired = demo(started, started.plus(Duration.ofHours(2)), started.plus(Duration.ofHours(1)));
        AdminDashboardStats s = stats(expired);
        assertEquals(0, s.activeDemoSessions());
        assertEquals(1, s.demoSessionsToday());
        assertEquals(1, s.demoSessionsThisWeek());
    }

    @Test
    void demoSessionsDoNotAffectAnyUserStatistic() {
        AdminDashboardStats s = stats(
                liveDemoStartedAgo(Duration.ofMinutes(1)),
                liveDemoStartedAgo(Duration.ofMinutes(2)),
                liveDemoStartedAgo(Duration.ofMinutes(3)));
        assertEquals(0, s.totalUsers());
        assertEquals(0, s.activeUsers());
        assertEquals(0, s.temporarilyBannedUsers());
        assertEquals(0, s.disabledUsers());
        assertEquals(0, s.newUsersToday());
        assertEquals(3, s.activeDemoSessions());
    }

    @Test
    void ordinaryAccountCarryingStrayDemoFieldsIsNeverCountedAsADemoSession() {
        AppUser u = user(NOW);
        u.demoExpiresAt = NOW.plus(Duration.ofHours(1)); // isDemo stays false
        u.demoLastActivityAt = NOW;
        AdminDashboardStats s = stats(u);
        assertEquals(0, s.activeDemoSessions());
        assertEquals(0, s.demoSessionsToday());
        assertEquals(1, s.totalUsers());
    }

    @Test
    void demoSessionStatisticsAreIndependentOfTheNumberOfRegisteredUsers() {
        List<AppUser> all = new ArrayList<>();
        for (int i = 0; i < 50; i++) all.add(user(LONG_AGO));
        all.add(liveDemoStartedAgo(Duration.ofMinutes(10)));
        AdminDashboardStats s = AdminDashboardStatsCalculator.calculate(all, NOW, KOLKATA);
        assertEquals(50, s.totalUsers());
        assertEquals(1, s.activeDemoSessions());
    }
}
