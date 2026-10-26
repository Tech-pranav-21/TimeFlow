package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.audit.AuditLogService;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminUserActivityController;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.LearningAreaRepository;
import com.timeflow.repository.RoadmapTopicRepository;
import com.timeflow.repository.TaskRepository;
import com.timeflow.repository.TimeRecordRepository;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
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
 * TIMEFLOW-FIX-30 Stage 6: Admin User Activity &amp; Usage HTTP tests. Same style as
 * AdminDashboardHttpTest (Stage 5) and AdminUserManagementHttpTest (Stage 2): a real
 * {@code @WebMvcTest} slice with the real Stage 1 security chain wired in - proving the new
 * endpoint is protected by it with no configuration of its own - and every repository mocked, no
 * database involved.
 *
 * <p>What a mocked slice cannot prove is that the repository queries themselves count the right rows.
 * That is covered separately against a real PostgreSQL database (PostgresAdminUserActivityTest,
 * opt-in). What this file proves is the controller contract: who may call it, which user it reads,
 * that it asks the repositories only about that user, and exactly what it returns.
 *
 * <p>Fixed counts are returned by the mocks, so "the count is correct" here means the endpoint
 * reports each repository figure faithfully and derives pending/total-time correctly.
 */
@WebMvcTest(controllers = {AdminUserActivityController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-activity-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class AdminUserActivityHttpTest {

    private static final Set<String> USER_KEYS = new TreeSet<>(Set.of(
            "id", "username", "email", "createdAt", "lastLoginAt", "status", "bannedUntil", "demoSession"));
    private static final Set<String> USAGE_KEYS = new TreeSet<>(Set.of(
            "totalTasks", "completedTasks", "pendingTasks", "learningAreas", "roadmapTopics", "timeRecords",
            "totalTrackedMinutes"));

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminJwtService adminJwtService;

    @Autowired
    JwtService jwtService;

    // TIMEFLOW-FIX-30 Stage 7: the controller under test now records audit events. This slice has no
    // database, so the audit service is a mock here; what it records is covered by
    // AdminAuditControllersTest and AdminAuditTrailHttpTest, and the SQL by PostgresAuditLogTest.
    @MockBean
    AuditLogService audit;

    @MockBean
    UserRepository users;

    @MockBean
    TaskRepository tasks;

    @MockBean
    LearningAreaRepository learningAreas;

    @MockBean
    RoadmapTopicRepository roadmapTopics;

    @MockBean
    TimeRecordRepository timeRecords;

    private String adminAuthHeader() {
        return "Bearer " + adminJwtService.issue();
    }

    private static String url(UUID id) {
        return "/api/admin/users/" + id + "/activity";
    }

    private static AppUser user(String username) {
        AppUser u = new AppUser(username + "@example.com", username, "secret-hash-value");
        u.id = UUID.randomUUID();
        u.createdAt = Instant.parse("2026-01-15T08:00:00Z");
        return u;
    }

    private AppUser stored(AppUser u) {
        when(users.findById(u.id)).thenReturn(Optional.of(u));
        return u;
    }

    private void verifyNothingWasRead() {
        verifyNoInteractions(users, tasks, learningAreas, roadmapTopics, timeRecords);
    }

    private static Set<String> keys(JsonNode node) {
        Set<String> keys = new TreeSet<>();
        node.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    // ---- Authorization -------------------------------------------------------------------------

    @Test
    void unauthenticatedRequestCannotReadUserActivity() throws Exception {
        mvc.perform(get(url(UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
        verifyNothingWasRead();
    }

    @Test
    void normalAuthenticatedUserCannotReadUserActivity() throws Exception {
        String normalUserToken = jwtService.issue(UUID.randomUUID());

        mvc.perform(get(url(UUID.randomUUID())).header("Authorization", "Bearer " + normalUserToken))
                .andExpect(status().isUnauthorized());
        verifyNothingWasRead();
    }

    @Test
    void aUserCannotReadTheirOwnActivityThroughTheAdminEndpoint() throws Exception {
        AppUser self = user("selfie"); // deliberately not stubbed: nothing may be read at all
        String ownToken = jwtService.issue(self.id);

        mvc.perform(get(url(self.id)).header("Authorization", "Bearer " + ownToken))
                .andExpect(status().isUnauthorized());
        verifyNothingWasRead();
    }

    @Test
    void garbageBearerTokenCannotReadUserActivity() throws Exception {
        mvc.perform(get(url(UUID.randomUUID())).header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());
        verifyNothingWasRead();
    }

    // ---- An admin can read a valid user ---------------------------------------------------------

    @Test
    void adminCanRetrieveAUsersActivityAndUsage() throws Exception {
        AppUser target = stored(user("alice"));
        when(tasks.countByUserId(target.id)).thenReturn(10L);
        when(tasks.countByUserIdAndStatus(target.id, "completed")).thenReturn(4L);
        when(learningAreas.countByUserId(target.id)).thenReturn(3L);
        when(roadmapTopics.countByRoadmapUserId(target.id)).thenReturn(7L);
        when(timeRecords.countByUserId(target.id)).thenReturn(12L);
        when(timeRecords.sumActualMinutesByUserId(target.id)).thenReturn(2535L);

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value(target.id.toString()))
                .andExpect(jsonPath("$.user.username").value("alice"))
                .andExpect(jsonPath("$.usage.totalTasks").value(10));
    }

    // ---- Account information --------------------------------------------------------------------

    @Test
    void usernameEmailAndCreationDateAreReturnedCorrectly() throws Exception {
        AppUser target = stored(user("bob"));

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("bob"))
                .andExpect(jsonPath("$.user.email").value("bob@example.com"))
                .andExpect(jsonPath("$.user.createdAt").value("2026-01-15T08:00:00Z"));
    }

    @Test
    void lastLoginIsReturnedWhenAvailableAndAbsentWhenTheUserNeverSignedIn() throws Exception {
        AppUser withLogin = stored(user("has-login"));
        withLogin.lastLoginAt = Instant.parse("2026-10-01T18:45:00Z");
        AppUser neverLoggedIn = stored(user("no-login"));

        mvc.perform(get(url(withLogin.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.lastLoginAt").value("2026-10-01T18:45:00Z"));

        mvc.perform(get(url(neverLoggedIn.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.lastLoginAt").doesNotExist());
    }

    @Test
    void activeAccountHasStatusActiveAndNoBanExpiry() throws Exception {
        AppUser target = stored(user("active"));

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.status").value("ACTIVE"))
                .andExpect(jsonPath("$.user.bannedUntil").doesNotExist());
    }

    @Test
    void temporarilyBannedAccountReportsItsStatusAndBanExpiry() throws Exception {
        AppUser target = stored(user("banned"));
        Instant until = Instant.now().plus(Duration.ofDays(2));
        target.bannedUntil = until;

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.status").value("TEMPORARILY_BANNED"))
                .andExpect(jsonPath("$.user.bannedUntil").value(until.toString()));
    }

    @Test
    void expiredBanReadsActiveWithoutAnyAdminActionAndShowsNoBanExpiry() throws Exception {
        AppUser target = stored(user("was-banned"));
        target.bannedUntil = Instant.now().minus(Duration.ofMinutes(1));

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.status").value("ACTIVE"))
                .andExpect(jsonPath("$.user.bannedUntil").doesNotExist());
    }

    @Test
    void disabledAccountReportsDisabled() throws Exception {
        AppUser target = stored(user("disabled"));
        target.disabled = true;

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.status").value("DISABLED"))
                .andExpect(jsonPath("$.user.bannedUntil").doesNotExist());
    }

    @Test
    void statusMatchesTheStatusAdminUserManagementShowsForTheSameAccount() throws Exception {
        // User Management renders AppUser#effectiveStatus; this endpoint must say the same thing.
        AppUser banned = stored(user("same-1"));
        banned.bannedUntil = Instant.now().plus(Duration.ofHours(3));
        AppUser disabled = stored(user("same-2"));
        disabled.disabled = true;
        AppUser active = stored(user("same-3"));

        for (AppUser u : new AppUser[] {banned, disabled, active}) {
            mvc.perform(get(url(u.id)).header("Authorization", adminAuthHeader()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.user.status").value(u.effectiveStatus(Instant.now())));
        }
    }

    // ---- Usage counts ---------------------------------------------------------------------------

    @Test
    void totalCompletedAndPendingTaskCountsAreCorrect() throws Exception {
        AppUser target = stored(user("tasks"));
        when(tasks.countByUserId(target.id)).thenReturn(10L);
        when(tasks.countByUserIdAndStatus(target.id, "completed")).thenReturn(4L);

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usage.totalTasks").value(10))
                .andExpect(jsonPath("$.usage.completedTasks").value(4))
                // pending = everything not completed (pending + in_progress)
                .andExpect(jsonPath("$.usage.pendingTasks").value(6));
    }

    @Test
    void learningAreaAndRoadmapTopicCountsAreCorrect() throws Exception {
        AppUser target = stored(user("learner"));
        when(learningAreas.countByUserId(target.id)).thenReturn(3L);
        when(roadmapTopics.countByRoadmapUserId(target.id)).thenReturn(7L);

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usage.learningAreas").value(3))
                .andExpect(jsonPath("$.usage.roadmapTopics").value(7));
    }

    @Test
    void timeRecordCountAndTotalTrackedTimeAreCorrect() throws Exception {
        AppUser target = stored(user("tracker"));
        when(timeRecords.countByUserId(target.id)).thenReturn(12L);
        when(timeRecords.sumActualMinutesByUserId(target.id)).thenReturn(2535L); // 42h 15m

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usage.timeRecords").value(12))
                .andExpect(jsonPath("$.usage.totalTrackedMinutes").value(2535));
    }

    @Test
    void totalTrackedTimeBeyondTheIntRangeIsReportedWithoutOverflow() throws Exception {
        AppUser target = stored(user("marathon"));
        long beyondInt = (long) Integer.MAX_VALUE + 10;
        when(timeRecords.sumActualMinutesByUserId(target.id)).thenReturn(beyondInt);

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usage.totalTrackedMinutes").value(beyondInt));
    }

    @Test
    void userWithNoDataGetsZeroForEveryFigureNotAnError() throws Exception {
        // Nothing is stubbed, so every mock answers 0 - what an empty database gives for the counts. (The
        // SUM's real null-for-no-rows is covered by AdminUserActivityTest.nullTrackedMinutesFromAnEmptySumIsZero.)
        AppUser target = stored(user("empty"));

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usage.totalTasks").value(0))
                .andExpect(jsonPath("$.usage.completedTasks").value(0))
                .andExpect(jsonPath("$.usage.pendingTasks").value(0))
                .andExpect(jsonPath("$.usage.learningAreas").value(0))
                .andExpect(jsonPath("$.usage.roadmapTopics").value(0))
                .andExpect(jsonPath("$.usage.timeRecords").value(0))
                .andExpect(jsonPath("$.usage.totalTrackedMinutes").value(0));
    }

    // ---- Ownership: one user's data is never mixed with another's -------------------------------

    @Test
    void figuresBelongToTheRequestedUserAndNobodyElse() throws Exception {
        AppUser requested = stored(user("requested"));
        AppUser other = stored(user("other"));

        when(tasks.countByUserId(requested.id)).thenReturn(5L);
        when(tasks.countByUserIdAndStatus(requested.id, "completed")).thenReturn(2L);
        when(learningAreas.countByUserId(requested.id)).thenReturn(1L);
        when(roadmapTopics.countByRoadmapUserId(requested.id)).thenReturn(2L);
        when(timeRecords.countByUserId(requested.id)).thenReturn(3L);
        when(timeRecords.sumActualMinutesByUserId(requested.id)).thenReturn(90L);

        when(tasks.countByUserId(other.id)).thenReturn(500L);
        when(tasks.countByUserIdAndStatus(other.id, "completed")).thenReturn(400L);
        when(learningAreas.countByUserId(other.id)).thenReturn(100L);
        when(roadmapTopics.countByRoadmapUserId(other.id)).thenReturn(200L);
        when(timeRecords.countByUserId(other.id)).thenReturn(300L);
        when(timeRecords.sumActualMinutesByUserId(other.id)).thenReturn(9000L);

        mvc.perform(get(url(requested.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("requested"))
                .andExpect(jsonPath("$.usage.totalTasks").value(5))
                .andExpect(jsonPath("$.usage.completedTasks").value(2))
                .andExpect(jsonPath("$.usage.pendingTasks").value(3))
                .andExpect(jsonPath("$.usage.learningAreas").value(1))
                .andExpect(jsonPath("$.usage.roadmapTopics").value(2))
                .andExpect(jsonPath("$.usage.timeRecords").value(3))
                .andExpect(jsonPath("$.usage.totalTrackedMinutes").value(90));

        // Every repository was asked about the requested user only - the other user's id never appears.
        verify(users).findById(requested.id);
        verify(users, never()).findById(other.id);
        verify(tasks).countByUserId(requested.id);
        verify(tasks).countByUserIdAndStatus(requested.id, "completed");
        verify(learningAreas).countByUserId(requested.id);
        verify(roadmapTopics).countByRoadmapUserId(requested.id);
        verify(timeRecords).countByUserId(requested.id);
        verify(timeRecords).sumActualMinutesByUserId(requested.id);
        verify(tasks, never()).countByUserId(other.id);
        verify(learningAreas, never()).countByUserId(other.id);
        verify(roadmapTopics, never()).countByRoadmapUserId(other.id);
        verify(timeRecords, never()).countByUserId(other.id);
        verify(timeRecords, never()).sumActualMinutesByUserId(other.id);
    }

    // ---- Invalid / unknown user ------------------------------------------------------------------

    @Test
    void unknownUserIdIsNotFoundAndNothingElseIsQueried() throws Exception {
        UUID missing = UUID.randomUUID();
        when(users.findById(missing)).thenReturn(Optional.empty());

        mvc.perform(get(url(missing)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Not found"));
        verifyNoInteractions(tasks, learningAreas, roadmapTopics, timeRecords);
    }

    @Test
    void malformedUserIdIsABadRequestNotAServerError() throws Exception {
        mvc.perform(get("/api/admin/users/not-a-uuid/activity").header("Authorization", adminAuthHeader()))
                .andExpect(status().isBadRequest());
        verifyNothingWasRead();
    }

    // ---- What the response contains --------------------------------------------------------------

    @Test
    void responseHasExactlyTheDocumentedFieldsAndNothingElse() throws Exception {
        AppUser target = stored(user("shape"));
        target.lastLoginAt = Instant.parse("2026-10-01T18:45:00Z");
        target.bannedUntil = Instant.now().plus(Duration.ofHours(1));

        String body = mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode json = new ObjectMapper().readTree(body);
        assertEquals(new TreeSet<>(Set.of("user", "usage")), keys(json));
        assertEquals(USER_KEYS, keys(json.get("user")));
        assertEquals(USAGE_KEYS, keys(json.get("usage")));
        json.get("usage").fields().forEachRemaining(e -> assertTrue(e.getValue().isIntegralNumber(), e.getKey() + " must be a whole number"));
    }

    @Test
    void responseNeverExposesPasswordsHashesTokensOrSecrets() throws Exception {
        AppUser target = stored(user("leaky"));
        target.lastLoginAt = Instant.now();

        String body = mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.user.password").doesNotExist())
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andExpect(jsonPath("$.user.token").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        assertFalse(body.contains("secret-hash-value"));
        assertFalse(body.toLowerCase().contains("password"));
        assertFalse(body.toLowerCase().contains("token"));
        assertFalse(body.toLowerCase().contains("secret"));
    }

    @Test
    void noLastActivityValueIsInventedForAnOrdinaryUser() throws Exception {
        AppUser target = stored(user("quiet"));

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.lastActivity").doesNotExist())
                .andExpect(jsonPath("$.user.lastActivityAt").doesNotExist())
                .andExpect(jsonPath("$.lastActivity").doesNotExist());
    }

    // ---- Demo sessions ---------------------------------------------------------------------------

    @Test
    void demoSessionIsReadableAndFlaggedAndViewingItDoesNotTouchIt() throws Exception {
        AppUser demo = stored(user("demo-visitor"));
        demo.isDemo = true;
        Instant lastActivity = Instant.now().minus(Duration.ofMinutes(10));
        demo.demoLastActivityAt = lastActivity;
        demo.demoExpiresAt = Instant.now().plus(Duration.ofHours(1));
        when(tasks.countByUserId(demo.id)).thenReturn(6L);

        mvc.perform(get(url(demo.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.demoSession").value(true))
                .andExpect(jsonPath("$.usage.totalTasks").value(6));

        // An admin looking at a demo session must not count as the visitor's activity (that would
        // postpone its 30-minute inactivity expiry) or change the row in any other way.
        assertEquals(lastActivity, demo.demoLastActivityAt);
        verify(users, never()).save(any());
    }

    @Test
    void ordinaryAccountIsNotFlaggedAsADemoSession() throws Exception {
        AppUser target = stored(user("regular"));

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.demoSession").value(false));
    }

    // ---- Read-only / efficiency ---------------------------------------------------------------------

    @Test
    void viewingAUserNeverChangesItAndNeverLoadsAllUsersOrAnyUsersRows() throws Exception {
        AppUser target = stored(user("readonly"));
        target.lastLoginAt = Instant.parse("2026-10-01T18:45:00Z");

        mvc.perform(get(url(target.id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk());

        assertEquals(Instant.parse("2026-10-01T18:45:00Z"), target.lastLoginAt);
        verify(users, never()).save(any());
        verify(users, never()).delete(any());
        verify(users, never()).findAll();
        verify(users, never()).findAllByOrderByCreatedAtDesc();
        // Counts and a sum only - never a list of the user's rows.
        verify(tasks, never()).findByUserIdOrderByDateAscTimeAsc(any());
        verify(timeRecords, never()).findByUserIdOrderByDateDescStartTimeDesc(any());
        verify(learningAreas, never()).findByUserIdOrderByCreatedAtDesc(any());
        verify(tasks, never()).save(any());
        verify(timeRecords, never()).save(any());
    }

    @Test
    void activityEndpointRejectsAnyWriteMethod() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(post(url(id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(put(url(id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(delete(url(id)).header("Authorization", adminAuthHeader()))
                .andExpect(status().isMethodNotAllowed());
        verifyNothingWasRead();
    }
}
