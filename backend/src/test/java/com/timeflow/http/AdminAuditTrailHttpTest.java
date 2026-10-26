package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditLogService;
import com.timeflow.audit.AuditResult;
import com.timeflow.audit.InMemoryAuditLogStore;
import com.timeflow.audit.InMemoryAuditLogStore.Row;
import com.timeflow.audit.RecordingTransactionManager;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminAuditLogController;
import com.timeflow.controller.AdminAuthController;
import com.timeflow.controller.AdminUserActivityController;
import com.timeflow.controller.AdminUserController;
import com.timeflow.entity.AppUser;
import com.timeflow.ratelimit.InMemoryRateLimitStore;
import com.timeflow.ratelimit.RateLimitConfig;
import com.timeflow.ratelimit.TestClock;
import com.timeflow.repository.LearningAreaRepository;
import com.timeflow.repository.RoadmapTopicRepository;
import com.timeflow.repository.TaskRepository;
import com.timeflow.repository.TimeRecordRepository;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * TIMEFLOW-FIX-30 Stage 7: the audit trail an administrator leaves, observed through real HTTP. Real MVC,
 * real Spring Security chains (user + admin), real controllers, the real {@link AuditLogService} and the real
 * Stage 4 rate limiter - only storage is swapped for in-memory ones (audit rows, rate-limit counters) and the
 * user repositories are mocks. So everything here is the production wiring except the database; the SQL
 * itself is PostgresAuditLogTest's, and the application end to end on PostgreSQL is PostgresAdminAuditLogTest's.
 */
@WebMvcTest(controllers = {AdminAuthController.class, AdminUserController.class, AdminUserActivityController.class, AdminAuditLogController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class, RateLimitConfig.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-audit-trail-http-test-jwt-secret-012345",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class AdminAuditTrailHttpTest {

    static final String ADMIN_EMAIL = "admin@example.com";
    static final String ADMIN_PASSWORD = "admin-correct-horse-battery";
    /** Computed once, so the test can check the stored rows do not contain the very hash the controller holds. */
    static final String ADMIN_PASSWORD_HASH = new BCryptPasswordEncoder().encode(ADMIN_PASSWORD);
    static final String BAD_CREDENTIALS = "Invalid email or password. Please check your details and try again.";

    @DynamicPropertySource
    static void adminCredentials(DynamicPropertyRegistry registry) {
        registry.add("app.admin.password-hash", () -> ADMIN_PASSWORD_HASH);
    }

    /** Production wiring for the audit service; only its storage and transaction manager are test doubles. */
    @TestConfiguration
    static class TestBeans {
        @Bean
        TestClock testClock() {
            return new TestClock();
        }

        @Bean
        InMemoryRateLimitStore rateLimitStore(TestClock clock) {
            return new InMemoryRateLimitStore(clock);
        }

        @Bean
        InMemoryAuditLogStore auditLogStore() {
            return new InMemoryAuditLogStore();
        }

        @Bean
        RecordingTransactionManager transactionManager() {
            return new RecordingTransactionManager();
        }

        @Bean
        AuditLogService auditLogService(InMemoryAuditLogStore store, RecordingTransactionManager tx, @Value("${app.admin.email}") String adminEmail) {
            return new AuditLogService(store, tx, adminEmail);
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminJwtService adminJwtService;

    @Autowired
    JwtService jwtService;

    @Autowired
    InMemoryAuditLogStore auditStore;

    @Autowired
    InMemoryRateLimitStore rateLimitStore;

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

    @BeforeEach
    void freshState() {
        auditStore.clear();
        auditStore.failInserts = false;
        auditStore.onInsert = row -> {};
        rateLimitStore.reset();
    }

    // ---------------------------------------------------------------- helpers

    private String adminAuth() {
        return "Bearer " + adminJwtService.issue();
    }

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private ResultActions adminLogin(String ip, String email, String password) throws Exception {
        return mvc.perform(post("/api/admin/auth/login").with(from(ip)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"));
    }

    private ResultActions adminPost(String path, String json) throws Exception {
        return mvc.perform(post(path).header("Authorization", adminAuth()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private AppUser existingUser(String email) {
        AppUser u = new AppUser(email, email.substring(0, email.indexOf('@')), "stored-password-hash");
        u.id = UUID.randomUUID();
        when(users.findById(u.id)).thenReturn(Optional.of(u));
        when(users.save(any(AppUser.class))).thenAnswer(inv -> inv.getArgument(0));
        return u;
    }

    private Row onlyRow(AuditAction action, AuditResult result) {
        Row row = auditStore.only();
        assertEquals(action, row.event().action());
        assertEquals(result, row.event().result());
        assertEquals(ADMIN_EMAIL, row.adminIdentity());
        return row;
    }

    private static void assertContainsNone(Row row, String... secrets) {
        String everything = row.toString().toLowerCase();
        for (String secret : secrets) {
            assertFalse(everything.contains(secret.toLowerCase()), "audit row must not contain '" + secret + "': " + row);
        }
    }

    // ---------------------------------------------------------------- admin login

    @Test
    void successfulAdminLoginIsAuditedAndNeverStoresTheTokenPasswordOrHash() throws Exception {
        String body = adminLogin("203.0.113.50", ADMIN_EMAIL, ADMIN_PASSWORD).andExpect(status().isOk())
                .andExpect(jsonPath("$.token").exists()).andReturn().getResponse().getContentAsString();
        String token = body.replaceAll(".*\"token\"\\s*:\\s*\"([^\"]+)\".*", "$1");

        Row row = onlyRow(AuditAction.ADMIN_LOGIN_SUCCESS, AuditResult.SUCCESS);
        assertNull(row.event().targetUserId());
        assertContainsNone(row, token, ADMIN_PASSWORD, ADMIN_PASSWORD_HASH);
    }

    @Test
    void failedAdminLoginIsAuditedGenericallyAndNeverStoresWhatWasSubmitted() throws Exception {
        adminLogin("203.0.113.51", ADMIN_EMAIL, "wrong-password-xyz").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(BAD_CREDENTIALS));

        Row row = onlyRow(AuditAction.ADMIN_LOGIN_FAILURE, AuditResult.FAILURE);
        assertEquals("Invalid admin credentials", row.event().details());
        assertContainsNone(row, "wrong-password-xyz", ADMIN_PASSWORD, ADMIN_PASSWORD_HASH);
    }

    @Test
    void aWrongEmailIsAuditedExactlyLikeAWrongPasswordAndTheEmailIsNotStored() throws Exception {
        adminLogin("203.0.113.52", "someone-else@example.com", ADMIN_PASSWORD).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(BAD_CREDENTIALS));

        Row row = onlyRow(AuditAction.ADMIN_LOGIN_FAILURE, AuditResult.FAILURE);
        assertEquals("Invalid admin credentials", row.event().details());
        assertEquals(ADMIN_EMAIL, row.adminIdentity());
        assertContainsNone(row, "someone-else@example.com", ADMIN_PASSWORD);
    }

    @Test
    void aBlankLoginRequestIsStillA400AndIsAuditedAsAFailedAttempt() throws Exception {
        mvc.perform(post("/api/admin/auth/login").with(from("203.0.113.53")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid request"));

        Row row = onlyRow(AuditAction.ADMIN_LOGIN_FAILURE, AuditResult.FAILURE);
        assertEquals("Invalid admin login request", row.event().details());
    }

    @Test
    void rateLimitedAdminLoginsAreStillRefusedAndAreNotAudited() throws Exception {
        String ip = "203.0.113.54";
        for (int i = 1; i <= 5; i++) {
            adminLogin(ip, ADMIN_EMAIL, "wrong-" + i).andExpect(status().isBadRequest());
        }
        assertEquals(5, auditStore.rows().size(), "each attempt that reached the controller and failed is recorded");

        adminLogin(ip, ADMIN_EMAIL, "wrong-6").andExpect(status().isTooManyRequests());
        adminLogin(ip, ADMIN_EMAIL, ADMIN_PASSWORD).andExpect(status().isTooManyRequests()); // the correct password does not bypass it

        assertEquals(5, auditStore.rows().size(), "a request the limiter refused does no database work, so writes no audit row");
        assertTrue(auditStore.rows().stream().allMatch(r -> r.event().action() == AuditAction.ADMIN_LOGIN_FAILURE));
    }

    @Test
    void anAuditFailureNeverBlocksAdminLogin() throws Exception {
        auditStore.failInserts = true;

        adminLogin("203.0.113.55", ADMIN_EMAIL, ADMIN_PASSWORD).andExpect(status().isOk()).andExpect(jsonPath("$.token").exists());
        adminLogin("203.0.113.55", ADMIN_EMAIL, "nope-nope-nope").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(BAD_CREDENTIALS));
    }

    // ---------------------------------------------------------------- successful user actions

    @Test
    void banIsAuditedWithTheDuration() throws Exception {
        AppUser alice = existingUser("alice@example.com");

        adminPost("/api/admin/users/" + alice.id + "/ban", "{\"minutes\":10080}").andExpect(status().isOk());

        Row row = onlyRow(AuditAction.USER_BANNED, AuditResult.SUCCESS);
        assertEquals(alice.id, row.event().targetUserId());
        assertEquals("alice@example.com", row.event().targetUserIdentifier());
        assertEquals("Temporary ban: 7 days", row.event().details());
    }

    @Test
    void unbanIsAudited() throws Exception {
        AppUser bob = existingUser("bob@example.com");
        bob.bannedUntil = Instant.now().plusSeconds(3600);

        adminPost("/api/admin/users/" + bob.id + "/unban", "").andExpect(status().isOk());

        Row row = onlyRow(AuditAction.USER_UNBANNED, AuditResult.SUCCESS);
        assertEquals(bob.id, row.event().targetUserId());
    }

    @Test
    void disableAndEnableAreEachAudited() throws Exception {
        AppUser carol = existingUser("carol@example.com");

        adminPost("/api/admin/users/" + carol.id + "/disable", "").andExpect(status().isOk());
        adminPost("/api/admin/users/" + carol.id + "/enable", "").andExpect(status().isOk());

        List<Row> rows = auditStore.rows();
        assertEquals(2, rows.size());
        assertEquals(AuditAction.USER_DISABLED, rows.get(0).event().action());
        assertEquals(AuditAction.USER_ENABLED, rows.get(1).event().action());
        assertTrue(rows.stream().allMatch(r -> r.event().result() == AuditResult.SUCCESS && carol.id.equals(r.event().targetUserId())));
    }

    @Test
    void deleteIsAuditedBeforeTheUserIsDeleted() throws Exception {
        AppUser dave = existingUser("dave@example.com");
        List<String> order = new ArrayList<>();
        auditStore.onInsert = row -> order.add("audit:" + row.event().action());
        doAnswer(inv -> {
            order.add("delete");
            return null;
        }).when(users).delete(any(AppUser.class));

        mvc.perform(delete("/api/admin/users/" + dave.id).header("Authorization", adminAuth())).andExpect(status().isNoContent());

        assertEquals(List.of("audit:USER_DELETED", "delete"), order);
        Row row = onlyRow(AuditAction.USER_DELETED, AuditResult.SUCCESS);
        assertEquals(dave.id, row.event().targetUserId());
        assertEquals("dave@example.com", row.event().targetUserIdentifier());
    }

    @Test
    void ifTheDeleteRecordCannotBeWrittenNothingIsDeleted() throws Exception {
        AppUser erin = existingUser("erin@example.com");
        auditStore.failInserts = true;

        mvc.perform(delete("/api/admin/users/" + erin.id).header("Authorization", adminAuth())).andExpect(status().isInternalServerError());

        verify(users, never()).delete(any(AppUser.class));
    }

    @Test
    void anAuditFailureNeverBlocksBanUnbanDisableOrEnable() throws Exception {
        auditStore.failInserts = true;
        AppUser frank = existingUser("frank@example.com");

        adminPost("/api/admin/users/" + frank.id + "/ban", "{\"minutes\":60}").andExpect(status().isOk());
        assertTrue(frank.bannedUntil != null);
        adminPost("/api/admin/users/" + frank.id + "/unban", "").andExpect(status().isOk());
        adminPost("/api/admin/users/" + frank.id + "/disable", "").andExpect(status().isOk());
        adminPost("/api/admin/users/" + frank.id + "/enable", "").andExpect(status().isOk());
        assertTrue(auditStore.rows().isEmpty());
    }

    @Test
    void viewingUserActivityIsAuditedAndDoesNotWriteTheUser() throws Exception {
        AppUser iris = existingUser("iris@example.com");

        mvc.perform(get("/api/admin/users/" + iris.id + "/activity").header("Authorization", adminAuth())).andExpect(status().isOk());

        Row row = onlyRow(AuditAction.USER_ACTIVITY_VIEWED, AuditResult.SUCCESS);
        assertEquals(iris.id, row.event().targetUserId());
        assertEquals("iris@example.com", row.event().targetUserIdentifier());
        verify(users, never()).save(any(AppUser.class));
    }

    // ---------------------------------------------------------------- failed actions

    @Test
    void actionsOnAnUnknownUserAre404AndAreAuditedAsFailures() throws Exception {
        UUID missing = UUID.randomUUID(); // the mocked repository returns Optional.empty() for it
        String base = "/api/admin/users/" + missing;
        List<AuditAction> expected = List.of(AuditAction.USER_BANNED, AuditAction.USER_UNBANNED, AuditAction.USER_DISABLED,
                AuditAction.USER_ENABLED, AuditAction.USER_DELETED, AuditAction.USER_ACTIVITY_VIEWED);

        adminPost(base + "/ban", "{\"minutes\":60}").andExpect(status().isNotFound());
        adminPost(base + "/unban", "").andExpect(status().isNotFound());
        adminPost(base + "/disable", "").andExpect(status().isNotFound());
        adminPost(base + "/enable", "").andExpect(status().isNotFound());
        mvc.perform(delete(base).header("Authorization", adminAuth())).andExpect(status().isNotFound());
        mvc.perform(get(base + "/activity").header("Authorization", adminAuth())).andExpect(status().isNotFound());

        List<Row> rows = auditStore.rows();
        assertEquals(expected, rows.stream().map(r -> r.event().action()).toList());
        for (Row row : rows) {
            assertEquals(AuditResult.FAILURE, row.event().result());
            assertEquals(missing, row.event().targetUserId());
            assertNull(row.event().targetUserIdentifier());
            assertEquals("User not found", row.event().details());
            assertEquals(ADMIN_EMAIL, row.adminIdentity());
        }
    }

    @Test
    void anInvalidBanDurationIs400AndAuditedAsAFailureWithoutTouchingTheUser() throws Exception {
        AppUser gina = existingUser("gina@example.com");
        for (String body : List.of("{\"minutes\":0}", "{\"minutes\":-5}", "{\"minutes\":999999999}", "{}", "{\"minutes\":null}")) {
            auditStore.clear();
            adminPost("/api/admin/users/" + gina.id + "/ban", body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("Invalid request"));

            Row row = onlyRow(AuditAction.USER_BANNED, AuditResult.FAILURE);
            assertEquals("Invalid ban duration", row.event().details());
            assertEquals(gina.id, row.event().targetUserId());
        }
        verify(users, never()).save(any(AppUser.class));
        assertNull(gina.bannedUntil);
    }

    @Test
    void rejectedStateChangesAre400AndAuditedWithTheReason() throws Exception {
        AppUser banned = existingUser("banned@example.com");
        banned.bannedUntil = Instant.now().plusSeconds(3600);
        AppUser plain = existingUser("plain@example.com");

        adminPost("/api/admin/users/" + banned.id + "/ban", "{\"minutes\":60}").andExpect(status().isBadRequest());
        assertEquals("User is already temporarily banned.", onlyRow(AuditAction.USER_BANNED, AuditResult.FAILURE).event().details());

        auditStore.clear();
        adminPost("/api/admin/users/" + plain.id + "/unban", "").andExpect(status().isBadRequest());
        assertEquals("User is not currently banned.", onlyRow(AuditAction.USER_UNBANNED, AuditResult.FAILURE).event().details());

        auditStore.clear();
        adminPost("/api/admin/users/" + plain.id + "/enable", "").andExpect(status().isBadRequest());
        assertEquals("User is not currently disabled.", onlyRow(AuditAction.USER_ENABLED, AuditResult.FAILURE).event().details());
    }

    @Test
    void theAdministratorAccountCannotBeDeletedAndTheAttemptIsAudited() throws Exception {
        AppUser sneaky = existingUser(ADMIN_EMAIL);

        mvc.perform(delete("/api/admin/users/" + sneaky.id).header("Authorization", adminAuth())).andExpect(status().isBadRequest());

        Row row = onlyRow(AuditAction.USER_DELETED, AuditResult.FAILURE);
        assertEquals("The administrator account cannot be managed here.", row.event().details());
        verify(users, never()).delete(any(AppUser.class));
    }

    // ---------------------------------------------------------------- only a real admin leaves a trail

    @Test
    void aNormalUserAndAnAnonymousCallerAreRefusedAndLeaveNoAuditRecords() throws Exception {
        UUID id = UUID.randomUUID();
        String normal = "Bearer " + jwtService.issue(UUID.randomUUID());

        mvc.perform(post("/api/admin/users/" + id + "/ban").header("Authorization", normal).contentType(MediaType.APPLICATION_JSON)
                .content("{\"minutes\":60}")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/admin/users/" + id).header("Authorization", normal)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/users/" + id + "/activity").header("Authorization", normal)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/admin/users/" + id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/users/" + id + "/activity")).andExpect(status().isUnauthorized());

        assertTrue(auditStore.rows().isEmpty());
        verifyNoInteractions(users);
    }

    @Test
    void theClientCannotChooseTheAdminIdentityOrTheTimestamp() throws Exception {
        AppUser hank = existingUser("hank@example.com");

        adminPost("/api/admin/users/" + hank.id + "/ban",
                "{\"minutes\":60,\"admin\":\"evil@example.com\",\"adminIdentity\":\"evil@example.com\","
                        + "\"timestamp\":\"2000-01-01T00:00:00Z\",\"occurredAt\":\"2000-01-01T00:00:00Z\"}")
                .andExpect(status().isOk());

        Row row = onlyRow(AuditAction.USER_BANNED, AuditResult.SUCCESS);
        assertEquals(ADMIN_EMAIL, row.adminIdentity());
        assertNotEquals(Instant.parse("2000-01-01T00:00:00Z"), row.occurredAt());
        assertContainsNone(row, "evil@example.com");
    }

    // ---------------------------------------------------------------- reading it back, end to end

    @Test
    void whatWasDoneCanBeReadBackNewestFirstFilteredAndPaged() throws Exception {
        AppUser alice = existingUser("alice@example.com");
        adminPost("/api/admin/users/" + alice.id + "/ban", "{\"minutes\":60}").andExpect(status().isOk());
        adminPost("/api/admin/users/" + alice.id + "/unban", "").andExpect(status().isOk());
        adminPost("/api/admin/users/" + alice.id + "/unban", "").andExpect(status().isBadRequest()); // not banned any more
        int rowsBeforeReading = auditStore.rows().size();
        String auth = adminAuth();

        mvc.perform(get("/api/admin/audit-logs").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(3))
                .andExpect(jsonPath("$.items[0].action").value("USER_UNBANNED"))
                .andExpect(jsonPath("$.items[0].result").value("FAILURE"))
                .andExpect(jsonPath("$.items[1].action").value("USER_UNBANNED"))
                .andExpect(jsonPath("$.items[1].result").value("SUCCESS"))
                .andExpect(jsonPath("$.items[2].action").value("USER_BANNED"))
                .andExpect(jsonPath("$.items[2].details").value("Temporary ban: 1 hour"))
                .andExpect(jsonPath("$.items[2].admin").value(ADMIN_EMAIL))
                .andExpect(jsonPath("$.items[2].targetUser").value("alice@example.com"))
                .andExpect(jsonPath("$.items[2].targetUserId").value(alice.id.toString()));

        mvc.perform(get("/api/admin/audit-logs").param("action", "USER_UNBANNED").param("result", "FAILURE").header("Authorization", auth))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].details").value("User is not currently banned."));
        mvc.perform(get("/api/admin/audit-logs").param("result", "SUCCESS").header("Authorization", auth))
                .andExpect(jsonPath("$.totalItems").value(2));
        mvc.perform(get("/api/admin/audit-logs").param("target", "ALICE").header("Authorization", auth))
                .andExpect(jsonPath("$.totalItems").value(3));
        mvc.perform(get("/api/admin/audit-logs").param("target", alice.id.toString()).header("Authorization", auth))
                .andExpect(jsonPath("$.totalItems").value(3));
        mvc.perform(get("/api/admin/audit-logs").param("target", "nobody").header("Authorization", auth))
                .andExpect(jsonPath("$.totalItems").value(0))
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get("/api/admin/audit-logs").param("size", "1").param("page", "1").header("Authorization", auth))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].result").value("SUCCESS"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.totalItems").value(3))
                .andExpect(jsonPath("$.totalPages").value(3));

        assertEquals(rowsBeforeReading, auditStore.rows().size(), "reading the audit log is not itself audited");
    }
}
