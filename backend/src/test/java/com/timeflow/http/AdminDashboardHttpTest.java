package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminDashboardController;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * TIMEFLOW-FIX-30 Stage 5: Admin Dashboard statistics HTTP tests. Same style as
 * AdminUserManagementHttpTest (Stage 2): a real {@code @WebMvcTest} slice with the real Stage 1
 * security chain wired in - proving the new endpoint is protected by it with no configuration of
 * its own - and the repository mocked, no database involved.
 *
 * <p>Exact boundary behaviour (midnight edges, ban expiry instants, demo timeouts, time zones)
 * is covered with a fixed clock in AdminDashboardStatsCalculatorTest. The data here is built from
 * timestamps that are unambiguous whenever the suite runs: "today" is {@code Instant.now()}, and
 * every other age is a whole number of days far enough from a window edge that it cannot flip.
 */
@WebMvcTest(controllers = {AdminDashboardController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-dashboard-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com",
        "app.timezone=Asia/Kolkata"
})
class AdminDashboardHttpTest {

    private static final String STATS_URL = "/api/admin/dashboard/stats";

    private static final Set<String> EXPECTED_KEYS = new TreeSet<>(Set.of(
            "totalUsers", "activeUsers", "temporarilyBannedUsers", "disabledUsers",
            "newUsersToday", "newUsersLast7Days", "newUsersLast30Days",
            "activeDemoSessions", "demoSessionsToday", "demoSessionsThisWeek"));

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminJwtService adminJwtService;

    @Autowired
    JwtService jwtService;

    @MockBean
    UserRepository users;

    private String adminAuthHeader() {
        return "Bearer " + adminJwtService.issue();
    }

    private static AppUser user(Instant createdAt) {
        AppUser u = new AppUser(UUID.randomUUID() + "@example.com", "u" + UUID.randomUUID().toString().substring(0, 8), "secret-hash");
        u.id = UUID.randomUUID();
        u.createdAt = createdAt;
        return u;
    }

    private static AppUser demo(Instant createdAt, Instant expiresAt, Instant lastActivity) {
        AppUser u = user(createdAt);
        u.isDemo = true;
        u.demoExpiresAt = expiresAt;
        u.demoLastActivityAt = lastActivity;
        return u;
    }

    private static Instant daysAgo(long days) {
        return Instant.now().minus(Duration.ofDays(days));
    }

    // ---- Authorization -------------------------------------------------------------------------

    @Test
    void unauthenticatedRequestCannotReadDashboardStatistics() throws Exception {
        mvc.perform(get(STATS_URL))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(users);
    }

    @Test
    void normalAuthenticatedUserCannotReadDashboardStatistics() throws Exception {
        String normalUserToken = jwtService.issue(UUID.randomUUID());

        mvc.perform(get(STATS_URL).header("Authorization", "Bearer " + normalUserToken))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(users);
    }

    @Test
    void garbageBearerTokenCannotReadDashboardStatistics() throws Exception {
        mvc.perform(get(STATS_URL).header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(users);
    }

    @Test
    void adminCanReadDashboardStatistics() throws Exception {
        when(users.findAll()).thenReturn(List.of(user(Instant.now())));

        mvc.perform(get(STATS_URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalUsers").value(1));
    }

    // ---- Response shape ------------------------------------------------------------------------

    @Test
    void responseContainsExactlyTheTenDashboardCountsAndNothingElse() throws Exception {
        when(users.findAll()).thenReturn(List.of(user(Instant.now())));

        String body = mvc.perform(get(STATS_URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode json = new ObjectMapper().readTree(body);
        Set<String> actualKeys = new TreeSet<>();
        json.fieldNames().forEachRemaining(actualKeys::add);
        assertEquals(EXPECTED_KEYS, actualKeys);
        json.fields().forEachRemaining(e -> assertTrue(e.getValue().isIntegralNumber(), e.getKey() + " must be a whole number"));
    }

    @Test
    void responseNeverExposesPasswordsHashesTokensOrAccountDetails() throws Exception {
        AppUser u = user(Instant.now());
        when(users.findAll()).thenReturn(List.of(u));

        String body = mvc.perform(get(STATS_URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.users").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        assertFalse(body.contains("secret-hash"));
        assertFalse(body.contains(u.email));
        assertFalse(body.contains(u.username));
    }

    // ---- Empty state ---------------------------------------------------------------------------

    @Test
    void emptyDatabaseReturnsZeroForEveryStatistic() throws Exception {
        when(users.findAll()).thenReturn(List.of());

        mvc.perform(get(STATS_URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalUsers").value(0))
                .andExpect(jsonPath("$.activeUsers").value(0))
                .andExpect(jsonPath("$.temporarilyBannedUsers").value(0))
                .andExpect(jsonPath("$.disabledUsers").value(0))
                .andExpect(jsonPath("$.newUsersToday").value(0))
                .andExpect(jsonPath("$.newUsersLast7Days").value(0))
                .andExpect(jsonPath("$.newUsersLast30Days").value(0))
                .andExpect(jsonPath("$.activeDemoSessions").value(0))
                .andExpect(jsonPath("$.demoSessionsToday").value(0))
                .andExpect(jsonPath("$.demoSessionsThisWeek").value(0));
    }

    // ---- Counts, end to end through the controller ---------------------------------------------

    @Test
    void userAndRegistrationCountsAreCorrect() throws Exception {
        AppUser createdNow = user(Instant.now());
        AppUser created3DaysAgo = user(daysAgo(3));
        AppUser created15DaysAgo = user(daysAgo(15));
        AppUser created100DaysAgoActive = user(daysAgo(100));

        AppUser currentlyBanned = user(daysAgo(100));
        currentlyBanned.bannedUntil = Instant.now().plus(Duration.ofDays(2));

        AppUser expiredBan = user(daysAgo(100));
        expiredBan.bannedUntil = Instant.now().minus(Duration.ofDays(2));

        AppUser disabled = user(daysAgo(100));
        disabled.disabled = true;

        when(users.findAll()).thenReturn(new ArrayList<>(List.of(
                createdNow, created3DaysAgo, created15DaysAgo, created100DaysAgoActive,
                currentlyBanned, expiredBan, disabled)));

        mvc.perform(get(STATS_URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalUsers").value(7))
                // active: the four ordinary accounts + the one whose ban has already expired
                .andExpect(jsonPath("$.activeUsers").value(5))
                .andExpect(jsonPath("$.temporarilyBannedUsers").value(1))
                .andExpect(jsonPath("$.disabledUsers").value(1))
                .andExpect(jsonPath("$.newUsersToday").value(1))
                .andExpect(jsonPath("$.newUsersLast7Days").value(2))
                .andExpect(jsonPath("$.newUsersLast30Days").value(3));
    }

    @Test
    void expiredTemporaryBanIsNotCountedAsBannedThroughTheEndpoint() throws Exception {
        AppUser expiredBan = user(daysAgo(40));
        expiredBan.bannedUntil = Instant.now().minus(Duration.ofMinutes(1));
        when(users.findAll()).thenReturn(List.of(expiredBan));

        mvc.perform(get(STATS_URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.temporarilyBannedUsers").value(0))
                .andExpect(jsonPath("$.activeUsers").value(1));
    }

    @Test
    void demoSessionCountsAreCorrectAndExpiredSessionsAreNotActive() throws Exception {
        Instant now = Instant.now();
        AppUser liveA = demo(now, now.plus(Duration.ofHours(2)), now);
        AppUser liveB = demo(now, now.plus(Duration.ofHours(2)), now);
        // Started 3 days ago: expired (well past 2 h), but still stored - counts as "this week" only.
        AppUser expired3d = demo(daysAgo(3), daysAgo(3).plus(Duration.ofHours(2)), daysAgo(3));
        // Started 10 days ago: outside every window and expired.
        AppUser expired10d = demo(daysAgo(10), daysAgo(10).plus(Duration.ofHours(2)), daysAgo(10));

        when(users.findAll()).thenReturn(List.of(liveA, liveB, expired3d, expired10d, user(now)));

        mvc.perform(get(STATS_URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeDemoSessions").value(2))
                .andExpect(jsonPath("$.demoSessionsToday").value(2))
                .andExpect(jsonPath("$.demoSessionsThisWeek").value(3))
                // demo rows are not users: only the single ordinary account is counted
                .andExpect(jsonPath("$.totalUsers").value(1))
                .andExpect(jsonPath("$.newUsersToday").value(1));
    }

    @Test
    void demoSessionIdleBeyondTheInactivityTimeoutIsNotActiveThroughTheEndpoint() throws Exception {
        Instant now = Instant.now();
        AppUser idle = demo(now.minus(Duration.ofHours(1)), now.plus(Duration.ofHours(1)), now.minus(Duration.ofMinutes(45)));
        when(users.findAll()).thenReturn(List.of(idle));

        mvc.perform(get(STATS_URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeDemoSessions").value(0));
    }

    @Test
    void dashboardEndpointRejectsAnyWriteMethod() throws Exception {
        mvc.perform(post(STATS_URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(delete(STATS_URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(users);
    }
}
