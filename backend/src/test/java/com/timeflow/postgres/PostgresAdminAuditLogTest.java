package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TIMEFLOW-FIX-30 Stage 7: the Admin Audit Log against a real PostgreSQL database - the whole application
 * (real Flyway schema including V10, Hibernate {@code ddl-auto: validate}, the real JPA transaction manager,
 * the real {@code ControllerTransactionsConfig}, real security chains, real rate limiter, real repositories).
 * Nothing is mocked.
 *
 * <p>This is the test that proves what no slice test can:
 * <ul>
 *   <li><b>The JPA transaction and the audit store share one connection</b> - the premise of "the delete and
 *       its audit record commit or roll back together". {@link #aJoinedAuditRecordRollsBackWithTheJpaTransaction}
 *       fails if the JDBC insert were on a different connection.</li>
 *   <li>An independent ({@code REQUIRES_NEW}) record outlives the rollback of the controller's own transaction,
 *       so a FAILURE record really persists when the request errors.</li>
 *   <li>Every audited action, through real HTTP, leaves the right row; a deleted user's record stays; and the
 *       viewer endpoint reads it all back, filtered and paged, by SQL.</li>
 * </ul>
 *
 * <p>Opt-in like the other PostgreSQL tests: skipped unless {@code TIMEFLOW_TEST_DATABASE_URL} is set (see
 * {@link PostgresTestDatabase}). It does not wipe the schema, so it can share a database with them whatever the
 * class order: it uses uniquely named users, and removes its own audit rows afterwards (every row it creates carries
 * the admin identity below - the application itself never deletes audit rows).
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-admin-audit-secret-0123456789-abcdefghijklmnopqrst",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=audit-it-admin@example.com"
})
@AutoConfigureMockMvc
class PostgresAdminAuditLogTest {

    static final String ADMIN_EMAIL = "audit-it-admin@example.com";
    static final String ADMIN_PASSWORD = "audit-it-correct-horse-battery";
    static final String ADMIN_PASSWORD_HASH = new BCryptPasswordEncoder().encode(ADMIN_PASSWORD);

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

    private final List<AppUser> created = new ArrayList<>();

    @BeforeEach
    void startWithoutThisTestsAuditRows() {
        jdbc.update("DELETE FROM admin_audit_logs WHERE admin_identity = ?", ADMIN_EMAIL);
    }

    @AfterEach
    void removeThisTestsUsersAndAuditRows() {
        users.deleteAll(created);
        created.clear();
        jdbc.update("DELETE FROM admin_audit_logs WHERE admin_identity = ?", ADMIN_EMAIL);
    }

    // ---------------------------------------------------------------- helpers

    private AppUser newUser(String label) {
        String unique = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        AppUser u = users.save(new AppUser(unique + "@example.com", unique, "not-a-real-hash"));
        created.add(u);
        return u;
    }

    private String adminAuth() {
        return "Bearer " + adminJwt.issue();
    }

    private ResultActions adminPost(String path, String json) throws Exception {
        return mvc.perform(post(path).header("Authorization", adminAuth()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions adminLogin(String ip, String email, String password) throws Exception {
        RequestPostProcessor from = request -> {
            request.setRemoteAddr(ip);
            return request;
        };
        return mvc.perform(post("/api/admin/auth/login").with(from).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"));
    }

    private static String randomIp() {
        return "198.51.100." + (1 + ThreadLocalRandom.current().nextInt(250));
    }

    /** This test's audit rows matching an extra condition, oldest first. */
    private List<Map<String, Object>> rows(String extraCondition, Object... args) {
        List<Object> params = new ArrayList<>();
        params.add(ADMIN_EMAIL);
        params.addAll(List.of(args));
        return jdbc.queryForList("SELECT action, result, admin_identity, target_user_id::text AS target_user_id, "
                + "target_user_identifier, details FROM admin_audit_logs WHERE admin_identity = ? AND " + extraCondition
                + " ORDER BY occurred_at, id", params.toArray());
    }

    private List<Map<String, Object>> rowsFor(UUID target) {
        return rows("target_user_id = ?::uuid", target.toString());
    }

    private static List<Object> column(List<Map<String, Object>> rows, String name) {
        return rows.stream().map(r -> r.get(name)).toList();
    }

    // ---------------------------------------------------------------- the premise: one transaction, one connection

    @Test
    void aJoinedAuditRecordRollsBackWithTheJpaTransaction() {
        UUID marker = UUID.randomUUID();
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        assertThrows(IllegalStateException.class, () -> outer.execute(status -> {
            audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED).withTarget(marker, "joined@example.com"));
            throw new IllegalStateException("the delete failed after its record was written");
        }));

        assertEquals(0, rowsFor(marker).size(),
                "if this fails, the audit insert is NOT on the JPA transaction's connection and a delete is not atomic with its record");
    }

    @Test
    void aJoinedAuditRecordAndAJpaDeleteCommitTogether() {
        AppUser doomed = newUser("together");
        UUID id = doomed.id;
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        outer.execute(status -> {
            audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED).withTarget(id, doomed.email));
            users.delete(doomed);
            users.flush();
            return null;
        });

        created.clear();
        assertTrue(users.findById(id).isEmpty(), "the user is deleted");
        assertEquals(List.of("USER_DELETED"), column(rowsFor(id), "action"), "and its record is there");
    }

    @Test
    void ifTheJpaDeleteIsRolledBackNeitherTheUserNorItsRecordChanges() {
        AppUser survivor = newUser("rollback");
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        assertThrows(IllegalStateException.class, () -> outer.execute(status -> {
            audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED).withTarget(survivor.id, survivor.email));
            users.delete(survivor);
            users.flush();
            throw new IllegalStateException("commit-time failure");
        }));

        assertTrue(users.findById(survivor.id).isPresent(), "the user is still there");
        assertEquals(0, rowsFor(survivor.id).size(), "and nothing claims it was deleted");
    }

    @Test
    void anIndependentRecordSurvivesTheRollbackOfAJpaTransaction() {
        UUID marker = UUID.randomUUID();
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        assertThrows(IllegalStateException.class, () -> outer.execute(status -> {
            audit.record(AuditEvent.failure(AuditAction.USER_BANNED).withTarget(marker, null).withDetails("User not found"));
            throw new IllegalStateException("the request then fails");
        }));

        assertEquals(List.of("FAILURE"), column(rowsFor(marker), "result"));
    }

    // ---------------------------------------------------------------- admin login, over HTTP

    @Test
    void adminLoginSuccessAndFailureAreRecordedAndHoldNoSecret() throws Exception {
        String ip = randomIp();

        adminLogin(ip, ADMIN_EMAIL, "wrong-password-xyz").andExpect(status().isBadRequest());
        String body = adminLogin(ip, ADMIN_EMAIL, ADMIN_PASSWORD).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = mapper.readTree(body).get("token").asText();

        List<Map<String, Object>> rows = rows("target_user_id IS NULL");
        assertEquals(List.of("ADMIN_LOGIN_FAILURE", "ADMIN_LOGIN_SUCCESS"), column(rows, "action"));
        assertEquals(List.of("FAILURE", "SUCCESS"), column(rows, "result"));
        assertEquals("Invalid admin credentials", rows.get(0).get("details"));
        String everything = rows.toString();
        for (String secret : List.of("wrong-password-xyz", ADMIN_PASSWORD, ADMIN_PASSWORD_HASH, token)) {
            assertFalse(everything.contains(secret), "audit rows must not contain a secret: " + everything);
        }
    }

    // ---------------------------------------------------------------- user actions, over HTTP

    @Test
    void everyAuditedUserActionLeavesItsRowAndADeletedUsersRecordsStay() throws Exception {
        AppUser alice = newUser("alice");
        UUID id = alice.id;
        String email = alice.email;
        String base = "/api/admin/users/" + id;

        adminPost(base + "/ban", "{\"minutes\":10080}").andExpect(status().isOk());
        adminPost(base + "/unban", "").andExpect(status().isOk());
        adminPost(base + "/disable", "").andExpect(status().isOk());
        adminPost(base + "/enable", "").andExpect(status().isOk());
        mvc.perform(get(base + "/activity").header("Authorization", adminAuth())).andExpect(status().isOk());
        mvc.perform(delete(base).header("Authorization", adminAuth())).andExpect(status().isNoContent());
        created.clear();

        assertTrue(users.findById(id).isEmpty(), "the user is deleted");
        List<Map<String, Object>> rows = rowsFor(id);
        assertEquals(List.of("USER_BANNED", "USER_UNBANNED", "USER_DISABLED", "USER_ENABLED", "USER_ACTIVITY_VIEWED", "USER_DELETED"),
                column(rows, "action"));
        assertTrue(column(rows, "result").stream().allMatch("SUCCESS"::equals));
        assertEquals("Temporary ban: 7 days", rows.get(0).get("details"));
        for (Map<String, Object> row : rows) {
            assertEquals(email, row.get("target_user_identifier"), "the email as it was at the time, kept after deletion");
            assertEquals(ADMIN_EMAIL, row.get("admin_identity"));
        }
    }

    @Test
    void aFailedActionRecordsAFailureThatSurvivesTheControllersRolledBackTransaction() throws Exception {
        UUID missing = UUID.randomUUID();

        adminPost("/api/admin/users/" + missing + "/ban", "{\"minutes\":60}").andExpect(status().isNotFound());
        mvc.perform(delete("/api/admin/users/" + missing).header("Authorization", adminAuth())).andExpect(status().isNotFound());

        List<Map<String, Object>> rows = rowsFor(missing);
        assertEquals(List.of("USER_BANNED", "USER_DELETED"), column(rows, "action"));
        assertTrue(column(rows, "result").stream().allMatch("FAILURE"::equals));
        assertTrue(column(rows, "details").stream().allMatch("User not found"::equals));
        assertTrue(column(rows, "target_user_identifier").stream().allMatch(v -> v == null));
    }

    @Test
    void anInvalidBanAndAnAlreadyBannedUserAreRecordedAsFailuresAndChangeNothing() throws Exception {
        AppUser bob = newUser("bob");
        String base = "/api/admin/users/" + bob.id;

        adminPost(base + "/ban", "{\"minutes\":0}").andExpect(status().isBadRequest());
        adminPost(base + "/ban", "{\"minutes\":60}").andExpect(status().isOk());
        adminPost(base + "/ban", "{\"minutes\":120}").andExpect(status().isBadRequest());

        assertEquals(List.of("FAILURE", "SUCCESS", "FAILURE"), column(rowsFor(bob.id), "result"));
        assertEquals(List.of("Invalid ban duration", "Temporary ban: 1 hour", "User is already temporarily banned."),
                column(rowsFor(bob.id), "details"));
    }

    @Test
    void viewingAnActivityPageNeverTouchesADemoUsersInactivityTimer() throws Exception {
        AppUser demo = newUser("demo");
        Instant lastActivity = Instant.parse("2026-01-01T00:00:00Z");
        demo.isDemo = true;
        demo.demoExpiresAt = Instant.now().plusSeconds(7200);
        demo.demoLastActivityAt = lastActivity;
        users.save(demo);

        mvc.perform(get("/api/admin/users/" + demo.id + "/activity").header("Authorization", adminAuth())).andExpect(status().isOk());

        assertEquals(1, rowsFor(demo.id).size());
        assertEquals(lastActivity, users.findById(demo.id).orElseThrow().demoLastActivityAt);
    }

    // ---------------------------------------------------------------- the viewer endpoint, on real SQL

    @Test
    void theViewerEndpointReadsTheRecordsBackNewestFirstFilteredAndPaged() throws Exception {
        AppUser carol = newUser("carol");
        String needle = carol.username; // unique to this test run, so other tests' rows cannot interfere
        String base = "/api/admin/users/" + carol.id;
        adminPost(base + "/ban", "{\"minutes\":60}").andExpect(status().isOk());
        adminPost(base + "/unban", "").andExpect(status().isOk());
        adminPost(base + "/unban", "").andExpect(status().isBadRequest());
        mvc.perform(delete(base).header("Authorization", adminAuth())).andExpect(status().isNoContent());
        created.clear();
        String auth = adminAuth();

        JsonNode all = json(mvc.perform(get("/api/admin/audit-logs").param("target", needle).header("Authorization", auth)));
        assertEquals(4, all.get("totalItems").asInt());
        assertEquals(List.of("USER_DELETED", "USER_UNBANNED", "USER_UNBANNED", "USER_BANNED"), texts(all.get("items"), "action"));
        assertEquals(List.of("SUCCESS", "FAILURE", "SUCCESS", "SUCCESS"), texts(all.get("items"), "result"));
        assertNotNull(Instant.parse(all.get("items").get(0).get("timestamp").asText()));

        assertEquals(1, json(mvc.perform(get("/api/admin/audit-logs").param("target", needle).param("result", "FAILURE")
                .header("Authorization", auth))).get("totalItems").asInt());
        assertEquals(1, json(mvc.perform(get("/api/admin/audit-logs").param("target", needle).param("action", "USER_DELETED")
                .header("Authorization", auth))).get("totalItems").asInt());
        assertEquals(4, json(mvc.perform(get("/api/admin/audit-logs").param("target", needle.toUpperCase())
                .header("Authorization", auth))).get("totalItems").asInt(), "case-insensitive");
        assertEquals(4, json(mvc.perform(get("/api/admin/audit-logs").param("target", carol.id.toString())
                .header("Authorization", auth))).get("totalItems").asInt(), "by the deleted user's historical id");

        JsonNode second = json(mvc.perform(get("/api/admin/audit-logs").param("target", needle).param("size", "2").param("page", "1")
                .header("Authorization", auth)));
        assertEquals(2, second.get("items").size());
        assertEquals(4, second.get("totalItems").asInt());
        assertEquals(2, second.get("totalPages").asInt());
        assertEquals(List.of("USER_UNBANNED", "USER_BANNED"), texts(second.get("items"), "action"));

        JsonNode none = json(mvc.perform(get("/api/admin/audit-logs").param("target", "no-such-" + UUID.randomUUID()).header("Authorization", auth)));
        assertEquals(0, none.get("totalItems").asInt());
        assertEquals(0, none.get("items").size());
    }

    @Test
    void theViewerEndpointRefusesAnonymousAndNormalUsers() throws Exception {
        AppUser normal = newUser("normal");
        String normalToken = jwt.issue(normal.id);

        mvc.perform(get("/api/admin/audit-logs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/audit-logs").header("Authorization", "Bearer " + normalToken)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/audit-logs").header("Authorization", "Bearer garbage")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/audit-logs").header("Authorization", adminAuth())).andExpect(status().isOk());
        assertEquals(0, rows("true").size(), "a refused request is not an administrative action and writes no audit row");
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static List<String> texts(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.get(field).asText()));
        return out;
    }
}
