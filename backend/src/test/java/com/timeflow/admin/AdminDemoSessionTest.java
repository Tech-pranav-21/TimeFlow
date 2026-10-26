package com.timeflow.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.admin.AdminDashboardStatsCalculator.AdminDashboardStats;
import com.timeflow.admin.AdminDemoSession.Status;
import com.timeflow.entity.AppUser;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 8: the Admin Demo Management read model - status calculation, remaining time, the summary
 * counts, ordering and the cap, and (importantly) exactly which fields leave the server.
 */
class AdminDemoSessionTest {

    private static final Instant NOW = Instant.parse("2026-10-06T12:00:00Z");

    private static AppUser demo(String label, Duration age, Duration idle) {
        AppUser u = new AppUser("demo-" + label + "@timeflow.demo", "demo-" + label, "unusable-password-hash");
        u.id = UUID.nameUUIDFromBytes(label.getBytes());
        u.isDemo = true;
        u.createdAt = NOW.minus(age);
        u.demoLastActivityAt = NOW.minus(idle);
        u.demoExpiresAt = u.createdAt.plus(Duration.ofHours(2));
        return u;
    }

    private static AppUser normalUser(String label) {
        AppUser u = new AppUser(label + "@example.com", label, "a-real-looking-password-hash");
        u.id = UUID.nameUUIDFromBytes(label.getBytes());
        u.createdAt = NOW.minus(Duration.ofDays(3));
        return u;
    }

    // ---- status ------------------------------------------------------------------------------------

    @Test
    void aFreshSessionIsActive() {
        AppUser u = demo("fresh", Duration.ofMinutes(2), Duration.ofMinutes(1));
        assertEquals(Status.ACTIVE, AdminDemoSession.statusOf(u, NOW));
    }

    @Test
    void aSessionWithinFiveMinutesOfItsInactivityDeadlineIsExpiringSoon() {
        AppUser u = demo("idle", Duration.ofMinutes(40), Duration.ofMinutes(27)); // 3 minutes of inactivity left
        assertEquals(Status.EXPIRING_SOON, AdminDemoSession.statusOf(u, NOW));
    }

    @Test
    void aSessionWithinFiveMinutesOfItsMaximumLifetimeIsExpiringSoon() {
        AppUser u = demo("old", Duration.ofMinutes(117), Duration.ofSeconds(10)); // active just now, but 3 minutes of lifetime left
        assertEquals(Status.EXPIRING_SOON, AdminDemoSession.statusOf(u, NOW));
    }

    @Test
    void aSessionPastEitherLimitIsExpired() {
        assertEquals(Status.EXPIRED, AdminDemoSession.statusOf(demo("inactive", Duration.ofMinutes(50), Duration.ofMinutes(31)), NOW));
        assertEquals(Status.EXPIRED, AdminDemoSession.statusOf(demo("lifetime", Duration.ofMinutes(121), Duration.ofSeconds(5)), NOW));
    }

    @Test
    void theStatusIsDecidedByTheStage3PolicyAndNothingElse() {
        // Whatever the policy calls expired is EXPIRED here - checked over a grid, boundaries included.
        for (long ageMin = 0; ageMin <= 130; ageMin += 7) {
            for (long idleSec : new long[] {0, 30, 1500, 1799, 1800, 1801, 3000}) {
                AppUser u = demo("g" + ageMin + "-" + idleSec, Duration.ofMinutes(ageMin), Duration.ofSeconds(Math.min(idleSec, ageMin * 60)));
                boolean expired = com.timeflow.demo.DemoSessionPolicy.isExpired(u, NOW);
                assertEquals(expired, AdminDemoSession.statusOf(u, NOW) == Status.EXPIRED, "age=" + ageMin + "m idle=" + idleSec + "s");
            }
        }
    }

    // ---- fields ------------------------------------------------------------------------------------

    @Test
    void theSessionCarriesItsTimesRemainingLifetimeAndStatus() {
        AppUser u = demo("fields", Duration.ofMinutes(40), Duration.ofMinutes(10)); // inactivity deadline in 20 min, lifetime in 80 min

        AdminDemoSession s = AdminDemoSession.of(u, NOW);

        assertEquals(u.id.toString(), s.id());
        assertEquals(NOW.minus(Duration.ofMinutes(40)).toString(), s.createdAt());
        assertEquals(NOW.minus(Duration.ofMinutes(10)).toString(), s.lastActivityAt());
        assertEquals(NOW.plus(Duration.ofMinutes(80)).toString(), s.maxLifetimeExpiresAt());
        assertEquals(NOW.plus(Duration.ofMinutes(20)).toString(), s.expiresAt(), "the earlier limit is when it really ends");
        assertEquals(1200L, s.remainingSeconds());
        assertEquals(Status.ACTIVE, s.status());
    }

    @Test
    void whenTheLifetimeIsTheNearerLimitItIsTheExpiry() {
        AppUser u = demo("lifetime", Duration.ofMinutes(118), Duration.ofMinutes(1)); // lifetime in 2 min, inactivity in 29 min

        AdminDemoSession s = AdminDemoSession.of(u, NOW);

        assertEquals(s.maxLifetimeExpiresAt(), s.expiresAt());
        assertEquals(120L, s.remainingSeconds());
        assertEquals(Status.EXPIRING_SOON, s.status());
    }

    @Test
    void anExpiredSessionHasZeroSecondsLeft() {
        AdminDemoSession s = AdminDemoSession.of(demo("gone", Duration.ofMinutes(50), Duration.ofMinutes(45)), NOW);
        assertEquals(0L, s.remainingSeconds());
        assertEquals(Status.EXPIRED, s.status());
    }

    // ---- what is exposed ---------------------------------------------------------------------------

    @Test
    void aSessionExposesExactlyTheseFieldsAndNothingElse() throws Exception {
        JsonNode json = new ObjectMapper().valueToTree(AdminDemoSession.of(demo("shape", Duration.ofMinutes(5), Duration.ofMinutes(1)), NOW));

        assertEquals(new TreeSet<>(List.of("id", "createdAt", "lastActivityAt", "maxLifetimeExpiresAt", "expiresAt", "remainingSeconds", "status")),
                fieldNames(json));
        assertEquals("ACTIVE", json.get("status").asText());
    }

    @Test
    void noSecretOrPersonalColumnOfTheRowEverReachesTheResponse() throws Exception {
        AppUser u = demo("secrets", Duration.ofMinutes(5), Duration.ofMinutes(1));
        u.passwordHash = "$2a$10$ThisIsAPasswordHashThatMustNeverLeave";
        String json = new ObjectMapper().writeValueAsString(AdminDemoSession.responseFor(List.of(u), NOW)).toLowerCase();

        for (String forbidden : List.of("password", "hash", "token", "jwt", "secret", "cookie", "authorization", "bearer",
                "email", "username", "demo-secrets", "timeflow.demo", "thisisapasswordhash")) {
            assertFalse(json.contains(forbidden), "response must not contain '" + forbidden + "': " + json);
        }
    }

    @Test
    void theTypesHaveNoComponentThatCouldCarryASecret() {
        for (Class<?> type : List.of(AdminDemoSession.class, AdminDemoSession.Summary.class, AdminDemoSession.Response.class)) {
            for (var component : type.getRecordComponents()) {
                String name = component.getName().toLowerCase();
                for (String forbidden : List.of("password", "hash", "token", "jwt", "secret", "cookie", "header", "email", "username")) {
                    assertFalse(name.contains(forbidden), type.getSimpleName() + "." + component.getName());
                }
            }
        }
    }

    // ---- the list response -------------------------------------------------------------------------

    @Test
    void summaryCountsEveryStatusAndActiveIncludesExpiringSoon() {
        List<AppUser> rows = List.of(
                demo("a1", Duration.ofMinutes(5), Duration.ofMinutes(1)),         // active
                demo("a2", Duration.ofMinutes(20), Duration.ofMinutes(10)),       // active
                demo("s1", Duration.ofMinutes(40), Duration.ofMinutes(27)),       // expiring soon
                demo("e1", Duration.ofMinutes(60), Duration.ofMinutes(45)),       // expired
                demo("e2", Duration.ofMinutes(125), Duration.ofMinutes(1)));      // expired (lifetime)

        AdminDemoSession.Response r = AdminDemoSession.responseFor(rows, NOW);

        assertEquals(new AdminDemoSession.Summary(5, 3, 1, 2), r.summary());
        assertEquals(5, r.sessions().size());
        assertFalse(r.truncated());
    }

    @Test
    void theActiveCountEqualsTheStage5DashboardsActiveDemoSessions() {
        List<AppUser> rows = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            rows.add(demo("d" + i, Duration.ofMinutes(i * 3L), Duration.ofSeconds((i * 97L) % (i * 180L + 1))));
        }
        rows.add(normalUser("someone"));

        AdminDashboardStats dashboard = AdminDashboardStatsCalculator.calculate(rows, NOW, ZoneOffset.UTC);
        AdminDemoSession.Summary summary = AdminDemoSession.responseFor(rows, NOW).summary();

        assertEquals(dashboard.activeDemoSessions(), summary.active(), "the two admin pages must never disagree");
    }

    @Test
    void sessionsAreListedNewestFirstWithTheIdBreakingTies() {
        AppUser older = demo("older", Duration.ofMinutes(30), Duration.ofMinutes(1));
        AppUser newer = demo("newer", Duration.ofMinutes(3), Duration.ofMinutes(1));
        AppUser tieA = demo("tie-a", Duration.ofMinutes(10), Duration.ofMinutes(1));
        AppUser tieB = demo("tie-b", Duration.ofMinutes(10), Duration.ofMinutes(1));
        tieA.createdAt = tieB.createdAt;
        tieA.demoExpiresAt = tieB.demoExpiresAt;

        List<String> ids = AdminDemoSession.responseFor(List.of(older, tieB, newer, tieA), NOW).sessions().stream().map(AdminDemoSession::id).toList();

        List<String> tie = Arrays.asList(tieA.id.toString(), tieB.id.toString());
        tie.sort(null);
        assertEquals(newer.id.toString(), ids.get(0));
        assertEquals(tie, ids.subList(1, 3));
        assertEquals(older.id.toString(), ids.get(3));
    }

    @Test
    void rowsThatAreNotDemoSessionsAreNeverListedOrCounted() {
        AppUser normal = normalUser("registered");
        AppUser demo = demo("only", Duration.ofMinutes(5), Duration.ofMinutes(1));

        AdminDemoSession.Response r = AdminDemoSession.responseFor(List.of(normal, demo), NOW);

        assertEquals(1, r.summary().total());
        assertEquals(List.of(demo.id.toString()), r.sessions().stream().map(AdminDemoSession::id).toList());
        assertFalse(r.sessions().stream().anyMatch(s -> s.id().equals(normal.id.toString())));
    }

    @Test
    void noSessionsIsAnEmptyListWithZeroCounts() {
        AdminDemoSession.Response r = AdminDemoSession.responseFor(List.of(), NOW);
        assertEquals(new AdminDemoSession.Summary(0, 0, 0, 0), r.summary());
        assertTrue(r.sessions().isEmpty());
        assertFalse(r.truncated());
    }

    @Test
    void theListIsCappedButTheSummaryStillCountsEverySession() {
        List<AppUser> rows = new ArrayList<>();
        for (int i = 0; i < AdminDemoSession.MAX_LISTED + 5; i++) {
            rows.add(demo("bulk" + i, Duration.ofSeconds(10L + i), Duration.ofSeconds(5)));
        }

        AdminDemoSession.Response r = AdminDemoSession.responseFor(rows, NOW);

        assertEquals(AdminDemoSession.MAX_LISTED, r.sessions().size());
        assertTrue(r.truncated());
        assertEquals(AdminDemoSession.MAX_LISTED + 5, r.summary().total());
        assertEquals(AdminDemoSession.MAX_LISTED + 5, r.summary().active());
    }

    @Test
    void exactlyAtTheCapIsNotTruncated() {
        List<AppUser> rows = new ArrayList<>();
        for (int i = 0; i < AdminDemoSession.MAX_LISTED; i++) {
            rows.add(demo("cap" + i, Duration.ofSeconds(10L + i), Duration.ofSeconds(5)));
        }
        AdminDemoSession.Response r = AdminDemoSession.responseFor(rows, NOW);
        assertEquals(AdminDemoSession.MAX_LISTED, r.sessions().size());
        assertFalse(r.truncated());
    }

    @Test
    void aRowWithNoDeadlineHasNoRemainingTimeAndIsTreatedAsActive() {
        AppUser u = demo("odd", Duration.ofMinutes(5), Duration.ofMinutes(1));
        u.demoExpiresAt = null;
        u.demoLastActivityAt = null;

        AdminDemoSession s = AdminDemoSession.of(u, NOW);

        assertNull(s.remainingSeconds());
        assertNull(s.expiresAt());
        assertEquals(Status.ACTIVE, s.status());
    }

    private static TreeSet<String> fieldNames(JsonNode node) {
        TreeSet<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
