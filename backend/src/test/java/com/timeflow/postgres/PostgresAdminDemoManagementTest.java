package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditEvent;
import com.timeflow.audit.AuditLogService;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TIMEFLOW-FIX-30 Stage 8: Admin Demo Management against a real PostgreSQL database - the whole application (Flyway
 * schema, Hibernate with {@code ddl-auto: validate}, the real JPA transaction manager, the real
 * {@code ControllerTransactionsConfig}, the real security chains and JWT filter, the real rate limiter, real
 * repositories). Nothing is mocked.
 *
 * <p>It proves what the narrower tests cannot:
 * <ul>
 *   <li>The new {@code @Modifying} JPQL delete really runs under Hibernate, removes exactly a demo session and
 *       cascades its data, and never touches a registered user.</li>
 *   <li><b>A terminated demo cannot continue to be used</b>: its token worked a moment ago and is rejected the moment
 *       the administrator ends it, while another demo and a registered user are unaffected.</li>
 *   <li>The deletion and its audit record are one JPA transaction (the audit store's connection is the transaction's).</li>
 *   <li>A stale copy of an ended session, saved back late the way the JWT filter saves it, never brings it back under
 *       its old id.</li>
 *   <li>Existing Demo Mode (start, use, rate limit) still works alongside.</li>
 * </ul>
 *
 * <p>Opt-in like the other PostgreSQL tests: skipped unless {@code TIMEFLOW_TEST_DATABASE_URL} is set (see
 * {@link PostgresTestDatabase}). It does not wipe the schema, so it can share a database with them whatever the class
 * order; it uses its own admin identity and removes what it creates.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-admin-demo-secret-0123456789-abcdefghijklmnopqrstu",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=demo-it-admin@example.com"
})
@AutoConfigureMockMvc
class PostgresAdminDemoManagementTest {

    static final String ADMIN_EMAIL = "demo-it-admin@example.com";
    static final String ADMIN_PASSWORD_HASH = new BCryptPasswordEncoder().encode("demo-it-correct-horse-battery");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::url);
        registry.add("spring.datasource.username", PostgresTestDatabase::username);
        registry.add("spring.datasource.password", PostgresTestDatabase::password);
        registry.add("app.admin.password-hash", () -> ADMIN_PASSWORD_HASH);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    UserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AuditLogService audit;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    AdminJwtService adminJwt;

    @Autowired
    JwtService jwt;

    /** Everything this test creates, removed afterwards (a no-op for rows the tests already ended). */
    private final List<UUID> createdUsers = new ArrayList<>();
    private final List<String> createdEmails = new ArrayList<>();

    @BeforeEach
    void startWithoutThisTestsAuditRows() {
        jdbc.update("DELETE FROM admin_audit_logs WHERE admin_identity = ?", ADMIN_EMAIL);
    }

    @AfterEach
    void removeWhatThisTestCreated() {
        for (UUID id : createdUsers) {
            jdbc.update("DELETE FROM users WHERE id = ?::uuid", id.toString());
        }
        for (String email : createdEmails) {
            jdbc.update("DELETE FROM users WHERE email = ?", email);
        }
        createdUsers.clear();
        createdEmails.clear();
        jdbc.update("DELETE FROM admin_audit_logs WHERE admin_identity = ?", ADMIN_EMAIL);
    }

    // ---------------------------------------------------------------- helpers

    private static String randomIp() {
        return "198.51.100." + (1 + ThreadLocalRandom.current().nextInt(250));
    }

    private static MockHttpServletRequestBuilder from(MockHttpServletRequestBuilder request, String ip) {
        return request.with(r -> {
            r.setRemoteAddr(ip);
            return r;
        });
    }

    /** A demo session started the way a visitor starts one: through the public endpoint. Returns {id, token}. */
    private String[] startDemo() throws Exception {
        String body = mvc.perform(from(post("/api/demo/start"), randomIp())).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode json = mapper.readTree(body);
        UUID id = UUID.fromString(json.get("user").get("id").asText());
        createdUsers.add(id);
        return new String[] {id.toString(), json.get("token").asText()};
    }

    private AppUser registeredUser(String label) {
        String unique = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        AppUser u = users.save(new AppUser(unique + "@example.com", unique, "not-a-real-hash"));
        createdUsers.add(u.id);
        return u;
    }

    private String adminAuth() {
        return "Bearer " + adminJwt.issue();
    }

    private ResultActions asAdminPost(String path) throws Exception {
        return mvc.perform(post(path).header("Authorization", adminAuth()));
    }

    private ResultActions me(String token) throws Exception {
        return mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token));
    }

    private JsonNode adminList() throws Exception {
        return mapper.readTree(mvc.perform(get("/api/admin/demos").header("Authorization", adminAuth()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode sessionInList(String id) throws Exception {
        for (JsonNode session : adminList().get("sessions")) {
            if (id.equals(session.get("id").asText())) {
                return session;
            }
        }
        return null;
    }

    private List<Map<String, Object>> auditRows(String condition, Object... args) {
        List<Object> params = new ArrayList<>();
        params.add(ADMIN_EMAIL);
        params.addAll(List.of(args));
        return jdbc.queryForList("SELECT action, result, target_user_id::text AS target_user_id, target_user_identifier, details "
                + "FROM admin_audit_logs WHERE admin_identity = ? AND " + condition + " ORDER BY occurred_at, id", params.toArray());
    }

    private long rows(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    // ---------------------------------------------------------------- listing

    @Test
    void aDemoStartedThroughThePublicEndpointAppearsInTheAdminListAsActive() throws Exception {
        String[] demo = startDemo();

        JsonNode session = sessionInList(demo[0]);

        assertTrue(session != null, "the new session is listed");
        assertEquals("ACTIVE", session.get("status").asText());
        long left = session.get("remainingSeconds").asLong();
        assertTrue(left > 0 && left <= 1800, "about 30 minutes of inactivity left, was " + left);
        assertTrue(adminList().get("summary").get("active").asLong() >= 1);
    }

    @Test
    void theListNeverExposesSecretsOrPersonalData() throws Exception {
        startDemo();

        String body = mvc.perform(get("/api/admin/demos").header("Authorization", adminAuth()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString().toLowerCase();

        for (String forbidden : List.of("password", "hash", "token", "jwt", "secret", "cookie", "bearer", "email", "username", "@timeflow.demo")) {
            assertFalse(body.contains(forbidden), "list mentions '" + forbidden + "'");
        }
    }

    // ---------------------------------------------------------------- ending a session

    @Test
    void endingADemoStopsItsTokenAtOnceAndLeavesEveryoneElseUntouched() throws Exception {
        String[] target = startDemo();
        String[] bystanderDemo = startDemo();
        AppUser registered = registeredUser("bystander");
        String registeredToken = jwt.issue(registered.id);

        me(target[1]).andExpect(status().isOk());
        me(bystanderDemo[1]).andExpect(status().isOk());
        me(registeredToken).andExpect(status().isOk());

        asAdminPost("/api/admin/demos/" + target[0] + "/terminate")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.terminated").value(true));

        me(target[1]).andExpect(status().isUnauthorized());               // the ended session's token is dead immediately
        me(bystanderDemo[1]).andExpect(status().isOk());                  // another demo is unaffected
        me(registeredToken).andExpect(status().isOk());                   // a registered user is unaffected
        assertTrue(users.findById(UUID.fromString(target[0])).isEmpty());
        assertTrue(users.findById(UUID.fromString(bystanderDemo[0])).isPresent());
        assertTrue(users.findById(registered.id).isPresent());

        asAdminPost("/api/admin/demos/" + target[0] + "/terminate").andExpect(status().isNotFound()); // already ended
        assertEquals(List.of("SUCCESS", "FAILURE"), auditRows("target_user_id = ?::uuid", target[0]).stream().map(r -> r.get("result")).toList());
    }

    @Test
    void endingADemoRemovesItsDataThroughTheRealHibernateDelete() throws Exception {
        String[] demo = startDemo();
        jdbc.update("INSERT INTO tasks (id, user_id, title, task_date, created_at) VALUES (?::uuid, ?::uuid, 'Demo task', CURRENT_DATE, now())",
                UUID.randomUUID().toString(), demo[0]);
        assertTrue(rows("SELECT count(*) FROM tasks WHERE user_id = ?::uuid", demo[0]) >= 1);

        asAdminPost("/api/admin/demos/" + demo[0] + "/terminate").andExpect(status().isOk());

        assertEquals(0, rows("SELECT count(*) FROM tasks WHERE user_id = ?::uuid", demo[0]));
        assertEquals(0, rows("SELECT count(*) FROM categories WHERE user_id = ?::uuid", demo[0]), "the seeded demo data went with it");
        assertEquals(0, rows("SELECT count(*) FROM users WHERE id = ?::uuid", demo[0]));
    }

    @Test
    void theEndpointRefusesToEndARegisteredAccount() throws Exception {
        AppUser registered = registeredUser("not-a-demo");
        String token = jwt.issue(registered.id);

        asAdminPost("/api/admin/demos/" + registered.id + "/terminate").andExpect(status().isNotFound());

        assertTrue(users.findById(registered.id).isPresent(), "the account is still there");
        me(token).andExpect(status().isOk());
        List<Map<String, Object>> record = auditRows("target_user_id = ?::uuid", registered.id.toString());
        assertEquals(1, record.size());
        assertEquals("FAILURE", record.get(0).get("result"));
        assertEquals("Not a demo session", record.get(0).get("details"));
    }

    @Test
    void anUnknownSessionIsA404AndAMalformedIdIsA400() throws Exception {
        asAdminPost("/api/admin/demos/" + UUID.randomUUID() + "/terminate").andExpect(status().isNotFound());
        asAdminPost("/api/admin/demos/not-a-uuid/terminate").andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- authorization, with real tokens

    @Test
    void onlyAnAdministratorCanManageDemoSessions() throws Exception {
        String[] demo = startDemo();
        AppUser registered = registeredUser("curious");
        String registeredToken = "Bearer " + jwt.issue(registered.id);
        String demoToken = "Bearer " + demo[1];

        for (String auth : new String[] {null, registeredToken, demoToken, "Bearer garbage"}) {
            for (MockHttpServletRequestBuilder request : List.of(get("/api/admin/demos"), post("/api/admin/demos/" + demo[0] + "/terminate"),
                    post("/api/admin/demos/cleanup"))) {
                mvc.perform(auth == null ? request : request.header("Authorization", auth)).andExpect(status().isUnauthorized());
            }
        }

        assertTrue(users.findById(UUID.fromString(demo[0])).isPresent(), "the demo was not ended by any of them");
        assertEquals(0, auditRows("true").size(), "a refused request is not an administrative action");
    }

    // ---------------------------------------------------------------- cleanup

    @Test
    void cleanupRemovesTheExpiredSessionsAndNothingElse() throws Exception {
        String[] active = startDemo();
        AppUser registered = registeredUser("keeper");

        AppUser expired = new AppUser("demo-expired-" + UUID.randomUUID() + "@timeflow.demo", "demo-expired-" + UUID.randomUUID().toString().substring(0, 8), "unusable");
        expired.isDemo = true;
        expired.demoExpiresAt = Instant.now().minus(Duration.ofMinutes(1));
        expired.demoLastActivityAt = Instant.now().minus(Duration.ofMinutes(45));
        expired = users.save(expired);
        createdUsers.add(expired.id);

        String body = asAdminPost("/api/admin/demos/cleanup").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertTrue(mapper.readTree(body).get("removed").asInt() >= 1, "at least our expired session (others in a shared database may be swept too)");
        assertTrue(users.findById(expired.id).isEmpty(), "the expired session is gone");
        assertTrue(users.findById(UUID.fromString(active[0])).isPresent(), "a still-valid session is never removed");
        assertTrue(users.findById(registered.id).isPresent(), "a registered user is never removed");
        List<Map<String, Object>> record = auditRows("action = 'DEMO_SESSIONS_CLEANED'");
        assertEquals(1, record.size());
        assertEquals("SUCCESS", record.get(0).get("result"));
        assertTrue(((String) record.get(0).get("details")).startsWith("Removed "));
    }

    // ---------------------------------------------------------------- transactions and races, under real Hibernate

    @Test
    void theDeleteAndItsAuditRecordAreOneJpaTransaction() throws Exception {
        String[] demo = startDemo();
        UUID id = UUID.fromString(demo[0]);
        TransactionTemplate request = new TransactionTemplate(transactionManager);

        assertThrows(IllegalStateException.class, () -> request.execute(status -> {
            assertEquals(1, users.deleteDemoSessionById(id));
            audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.DEMO_SESSION_TERMINATED).withTarget(id, "x@timeflow.demo"));
            throw new IllegalStateException("the request fails after both were written");
        }));

        assertTrue(users.findById(id).isPresent(),
                "if this fails the bulk delete is not part of the JPA transaction, so an ending would not roll back");
        assertEquals(0, auditRows("target_user_id = ?::uuid", id.toString()).size(), "and no record claims it was ended");
        me(demo[1]).andExpect(status().isOk());
    }

    @Test
    void aLateSaveOfAStaleCopyNeverBringsAnEndedSessionBackUnderItsOldId() throws Exception {
        // The JWT filter loads the user, then saves that (by now stale) copy back with a new last-activity time. If the
        // administrator ends the session between those two steps, that save must not revive it.
        String[] demo = startDemo();
        UUID id = UUID.fromString(demo[0]);
        AppUser stale = users.findById(id).orElseThrow();

        asAdminPost("/api/admin/demos/" + demo[0] + "/terminate").andExpect(status().isOk());
        stale.demoLastActivityAt = Instant.now();
        try {
            AppUser saved = users.save(stale);
            if (saved.id != null) {
                createdUsers.add(saved.id); // whatever Hibernate did with it, make sure it is cleaned up
            }
        } catch (RuntimeException expected) {
            // Hibernate may also refuse the stale save outright - equally fine: the point is the old id stays dead
        }
        createdEmails.add(stale.email);

        assertTrue(users.findById(id).isEmpty(), "the ended session's id must not exist again");
        me(demo[1]).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- existing demo mode, unchanged

    @Test
    void existingDemoModeStillWorks() throws Exception {
        String[] demo = startDemo();

        me(demo[1]).andExpect(status().isOk());
        assertTrue(mapper.readTree(me(demo[1]).andReturn().getResponse().getContentAsString()).get("user").get("isDemo").asBoolean());

        // an expired demo is still refused by the JWT filter, exactly as in Stage 3
        jdbc.update("UPDATE users SET demo_expires_at = ? WHERE id = ?::uuid", java.sql.Timestamp.from(Instant.now().minusSeconds(5)), demo[0]);
        me(demo[1]).andExpect(status().isUnauthorized());
        JsonNode listed = sessionInList(demo[0]);
        assertTrue(listed != null && "EXPIRED".equals(listed.get("status").asText()), "and the admin list shows it as a cleanup candidate");
    }
}
