package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.demo.DemoDisabledException;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import com.timeflow.settings.AdminSettings;
import com.timeflow.settings.AdminSettingsService;
import com.timeflow.settings.JdbcAdminSettingsStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * TIMEFLOW-FIX-30 Stage 10: Admin Settings against a real PostgreSQL database - the whole application (Flyway schema
 * including V11, Hibernate with {@code ddl-auto: validate}, the real JPA transaction manager, the real
 * {@code ControllerTransactionsConfig}, the real security chains and JWT filters, the real rate limiter, the real
 * audit store). Nothing is mocked.
 *
 * <p>It proves what the narrower tests cannot:
 * <ul>
 *   <li>The settings really are stored in, and read back from, {@code admin_settings} by the real SQL, and a brand-new
 *       store/service over the same database (what a restart is) sees them.</li>
 *   <li><b>Runtime behaviour really changes</b>: with the demo disabled the public {@code POST /api/demo/start} is
 *       refused and creates no user; re-enabled it works; a new session carries the saved lifetime and inactivity
 *       timeout, and the real {@code JwtAuthenticationFilter} enforces <em>that session's own</em> inactivity timeout.</li>
 *   <li><b>Existing sessions are never touched</b> by a later change.</li>
 *   <li>The setting change and its SUCCESS audit record are one transaction: if the audit row cannot be written, the
 *       setting change is rolled back and the visitor-facing behaviour is unchanged.</li>
 *   <li>A refused update writes nothing and is recorded as a FAILURE only.</li>
 *   <li>Normal-user and demo tokens are refused by the real admin security chain, and nothing secret reaches a response
 *       or an audit record.</li>
 * </ul>
 *
 * <p>Opt-in like the other PostgreSQL tests: skipped unless {@code TIMEFLOW_TEST_DATABASE_URL} is set (see
 * {@link PostgresTestDatabase}). It does not wipe the schema, so it can share a database with them whatever the class
 * order; it uses its own admin identity and removes what it creates, including the settings row.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-admin-settings-secret-0123456789-abcdefghijklmnopqrstu",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=settings-it-admin@example.com"
})
@AutoConfigureMockMvc
class PostgresAdminSettingsTest {

    static final String ADMIN_EMAIL = "settings-it-admin@example.com";
    static final String ADMIN_PASSWORD = "settings-it-correct-horse-battery";
    static final String ADMIN_PASSWORD_HASH = new BCryptPasswordEncoder().encode(ADMIN_PASSWORD);
    static final String JWT_SECRET = "postgres-admin-settings-secret-0123456789-abcdefghijklmnopqrstu";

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
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    AdminJwtService adminJwt;

    @Autowired
    JwtService jwt;

    private final List<UUID> createdUsers = new ArrayList<>();

    @BeforeEach
    void startFromAnUnconfiguredInstallation() {
        jdbc.update("DELETE FROM admin_settings");
        jdbc.update("DELETE FROM admin_audit_logs WHERE admin_identity = ?", ADMIN_EMAIL);
    }

    @AfterEach
    void removeWhatThisTestCreated() {
        jdbc.execute("ALTER TABLE admin_audit_logs DROP CONSTRAINT IF EXISTS zz_it_block_settings_success");
        for (UUID id : createdUsers) {
            jdbc.update("DELETE FROM users WHERE id = ?::uuid", id.toString());
        }
        createdUsers.clear();
        jdbc.update("DELETE FROM admin_settings");
        jdbc.update("DELETE FROM admin_audit_logs WHERE admin_identity = ?", ADMIN_EMAIL);
    }

    // ---------------------------------------------------------------- helpers

    private String adminAuth() {
        return "Bearer " + adminJwt.issue();
    }

    private ResultActions patchSettings(String body) throws Exception {
        return mvc.perform(patch("/api/admin/settings").header("Authorization", adminAuth())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode readSettings() throws Exception {
        return mapper.readTree(mvc.perform(get("/api/admin/settings").header("Authorization", adminAuth()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static MockHttpServletRequestBuilder from(MockHttpServletRequestBuilder request, String ip) {
        return request.with(r -> {
            r.setRemoteAddr(ip);
            return r;
        });
    }

    private static String randomIp() {
        return "203.0.113." + (1 + ThreadLocalRandom.current().nextInt(250));
    }

    private ResultActions startDemo() throws Exception {
        return mvc.perform(from(post("/api/demo/start"), randomIp()));
    }

    /** Starts a demo through the public endpoint and returns {id, token}. */
    private String[] startDemoSession() throws Exception {
        String body = startDemo().andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode json = mapper.readTree(body);
        UUID id = UUID.fromString(json.get("user").get("id").asText());
        createdUsers.add(id);
        return new String[] {id.toString(), json.get("token").asText()};
    }

    private ResultActions me(String token) throws Exception {
        return mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token));
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private List<Map<String, Object>> auditRows() {
        return jdbc.queryForList("SELECT action, result, target_user_id::text AS target_user_id, details FROM admin_audit_logs "
                + "WHERE admin_identity = ? AND action = 'ADMIN_SETTINGS_UPDATED' ORDER BY occurred_at, id", ADMIN_EMAIL);
    }

    // ---------------------------------------------------------------- defaults and persistence

    @Test
    void anInstallationThatNeverSavedAnythingHasNoRowAndReadsAsTheDefaultsWithoutCreatingOne() throws Exception {
        JsonNode body = readSettings();

        assertTrue(body.get("settings").get("demoEnabled").asBoolean());
        assertEquals(120, body.get("settings").get("demoMaxLifetimeMinutes").asInt());
        assertEquals(30, body.get("settings").get("demoInactivityTimeoutMinutes").asInt());
        assertTrue(body.get("updatedAt").isNull());
        assertEquals(0, count("SELECT count(*) FROM admin_settings"), "reading must not create the row");
    }

    @Test
    void savedSettingsAreStoredInTheTableAndSurviveARestartModelledAsABrandNewStoreOverTheSameDatabase() throws Exception {
        patchSettings("{\"demoEnabled\":false,\"demoMaxLifetimeMinutes\":90,\"demoInactivityTimeoutMinutes\":20}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.demoEnabled").value(false))
                .andExpect(jsonPath("$.settings.demoMaxLifetimeMinutes").value(90))
                .andExpect(jsonPath("$.settings.demoInactivityTimeoutMinutes").value(20));

        Map<String, Object> row = jdbc.queryForMap("SELECT demo_enabled, demo_max_lifetime_minutes, demo_inactivity_timeout_minutes, "
                + "updated_at IS NOT NULL AS stamped FROM admin_settings WHERE id = 1");
        assertEquals(false, row.get("demo_enabled"));
        assertEquals(90, ((Number) row.get("demo_max_lifetime_minutes")).intValue());
        assertEquals(20, ((Number) row.get("demo_inactivity_timeout_minutes")).intValue());
        assertEquals(true, row.get("stamped"));
        assertEquals(1, count("SELECT count(*) FROM admin_settings"));

        // "Restart": nothing from the running application is reused - a new JDBC store and a new service.
        AdminSettingsService afterRestart = new AdminSettingsService(new JdbcAdminSettingsStore(new NamedParameterJdbcTemplate(dataSource)));
        assertEquals(new AdminSettings(false, 90, 20), afterRestart.current());
        assertEquals(false, readSettings().get("settings").get("demoEnabled").asBoolean());
    }

    @Test
    void laterSavesUpdateTheSingleRowInPlace() throws Exception {
        patchSettings("{\"demoMaxLifetimeMinutes\":60}").andExpect(status().isOk());
        String firstStamp = jdbc.queryForObject("SELECT updated_at::text FROM admin_settings", String.class);

        patchSettings("{\"demoMaxLifetimeMinutes\":240}").andExpect(status().isOk());

        assertEquals(1, count("SELECT count(*) FROM admin_settings"));
        assertEquals(240, count("SELECT demo_max_lifetime_minutes FROM admin_settings"));
        assertNotEquals(firstStamp, jdbc.queryForObject("SELECT updated_at::text FROM admin_settings", String.class));
    }

    @Test
    void theBoundaryValuesRoundTripThroughTheRealTable() throws Exception {
        patchSettings("{\"demoMaxLifetimeMinutes\":15,\"demoInactivityTimeoutMinutes\":5}").andExpect(status().isOk());
        assertEquals(new AdminSettings(true, 15, 5), currentFromTable());

        patchSettings("{\"demoMaxLifetimeMinutes\":480,\"demoInactivityTimeoutMinutes\":120}").andExpect(status().isOk());
        assertEquals(new AdminSettings(true, 480, 120), currentFromTable());
    }

    private AdminSettings currentFromTable() {
        return new AdminSettingsService(new JdbcAdminSettingsStore(new NamedParameterJdbcTemplate(dataSource))).current();
    }

    // ---------------------------------------------------------------- the settings really change behaviour

    @Test
    void aDisabledDemoIsRefusedByThePublicEndpointCreatesNoUserAndWorksAgainWhenReEnabled() throws Exception {
        long demoUsersBefore = count("SELECT count(*) FROM users WHERE is_demo");

        patchSettings("{\"demoEnabled\":false}").andExpect(status().isOk());

        for (int i = 0; i < 3; i++) {
            startDemo().andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value(DemoDisabledException.MESSAGE))
                    .andExpect(jsonPath("$.token").doesNotExist());
        }
        assertEquals(demoUsersBefore, count("SELECT count(*) FROM users WHERE is_demo"), "a refused start created nothing");

        patchSettings("{\"demoEnabled\":true}").andExpect(status().isOk());
        String[] session = startDemoSession();
        me(session[1]).andExpect(status().isOk());
    }

    @Test
    void aNewSessionCarriesTheSavedLimitsAndTheRealFilterEnforcesItsOwnInactivityTimeout() throws Exception {
        String[] defaultSession = startDemoSession();                 // created before any change: 2 h / 30 min
        patchSettings("{\"demoMaxLifetimeMinutes\":60,\"demoInactivityTimeoutMinutes\":10}").andExpect(status().isOk());
        String[] tunedSession = startDemoSession();                   // created after: 60 min / 10 min

        assertEquals(60L, count("SELECT round(EXTRACT(EPOCH FROM (demo_expires_at - demo_last_activity_at)) / 60) FROM users WHERE id = ?::uuid", tunedSession[0]));
        assertEquals(10L, count("SELECT demo_inactivity_timeout_minutes FROM users WHERE id = ?::uuid", tunedSession[0]));
        assertEquals(120L, count("SELECT round(EXTRACT(EPOCH FROM (demo_expires_at - demo_last_activity_at)) / 60) FROM users WHERE id = ?::uuid", defaultSession[0]));
        assertEquals(30L, count("SELECT demo_inactivity_timeout_minutes FROM users WHERE id = ?::uuid", defaultSession[0]));

        // Both have been idle for 11 minutes. Under the one rule that applies to each session:
        jdbc.update("UPDATE users SET demo_last_activity_at = now() - interval '11 minutes' WHERE id IN (?::uuid, ?::uuid)", defaultSession[0], tunedSession[0]);
        me(tunedSession[1]).andExpect(status().isUnauthorized());     // 11 > its own 10 minutes -> expired
        me(defaultSession[1]).andExpect(status().isOk());             // 11 < its own 30 minutes -> still valid, though the setting now says 10
    }

    @Test
    void changingTheSettingsNeverExtendsOrShortensASessionThatAlreadyExists() throws Exception {
        String[] existing = startDemoSession();
        String expiryBefore = jdbc.queryForObject("SELECT demo_expires_at::text FROM users WHERE id = ?::uuid", String.class, existing[0]);

        patchSettings("{\"demoMaxLifetimeMinutes\":480,\"demoInactivityTimeoutMinutes\":120}").andExpect(status().isOk());

        assertEquals(expiryBefore, jdbc.queryForObject("SELECT demo_expires_at::text FROM users WHERE id = ?::uuid", String.class, existing[0]));
        assertEquals(30L, count("SELECT demo_inactivity_timeout_minutes FROM users WHERE id = ?::uuid", existing[0]));

        // Idle for 31 minutes: expired under ITS 30-minute rule although new sessions now get 120.
        jdbc.update("UPDATE users SET demo_last_activity_at = now() - interval '31 minutes' WHERE id = ?::uuid", existing[0]);
        me(existing[1]).andExpect(status().isUnauthorized());
    }

    @Test
    void aSessionFromBeforeThisStageWithNoStoredTimeoutStillExpiresAfterTheOriginalThirtyMinutes() throws Exception {
        String[] legacy = startDemoSession();
        jdbc.update("UPDATE users SET demo_inactivity_timeout_minutes = NULL WHERE id = ?::uuid", legacy[0]);   // how every pre-Stage-10 session looks
        patchSettings("{\"demoMaxLifetimeMinutes\":480,\"demoInactivityTimeoutMinutes\":120}").andExpect(status().isOk());

        jdbc.update("UPDATE users SET demo_last_activity_at = now() - interval '29 minutes' WHERE id = ?::uuid", legacy[0]);
        me(legacy[1]).andExpect(status().isOk());
        jdbc.update("UPDATE users SET demo_last_activity_at = now() - interval '31 minutes' WHERE id = ?::uuid", legacy[0]);
        me(legacy[1]).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- audit and transactions

    @Test
    void aSuccessfulChangeIsRecordedOnceAsASuccessWithNoTargetAndOnlySafeDetails() throws Exception {
        patchSettings("{\"demoEnabled\":false,\"demoMaxLifetimeMinutes\":90}").andExpect(status().isOk());

        List<Map<String, Object>> rows = auditRows();
        assertEquals(1, rows.size());
        assertEquals("SUCCESS", rows.get(0).get("result"));
        assertNull(rows.get(0).get("target_user_id"));
        assertEquals("Changed demoEnabled: true -> false; demoMaxLifetimeMinutes: 120 -> 90", rows.get(0).get("details"));
    }

    @Test
    void aRefusedUpdateWritesNothingAndIsRecordedOnlyAsAFailure() throws Exception {
        patchSettings("{\"demoMaxLifetimeMinutes\":99999}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.demoMaxLifetimeMinutes").isString());

        assertEquals(0, count("SELECT count(*) FROM admin_settings"));
        List<Map<String, Object>> rows = auditRows();
        assertEquals(1, rows.size());
        assertEquals("FAILURE", rows.get(0).get("result"));
        assertEquals("Update refused: invalid demoMaxLifetimeMinutes", rows.get(0).get("details"));
        assertEquals(0, count("SELECT count(*) FROM admin_audit_logs WHERE admin_identity = ? AND result = 'SUCCESS'", ADMIN_EMAIL));
    }

    @Test
    void anUpdateThatChangesNothingWritesNoRowAndNoAuditRecord() throws Exception {
        patchSettings("{\"demoEnabled\":true,\"demoMaxLifetimeMinutes\":120,\"demoInactivityTimeoutMinutes\":30}").andExpect(status().isOk());

        assertEquals(0, count("SELECT count(*) FROM admin_settings"));
        assertEquals(0, auditRows().size());
    }

    @Test
    void ifTheSuccessRecordCannotBeWrittenTheSettingChangeIsRolledBackAndOnlyAFailureIsRecorded() throws Exception {
        patchSettings("{\"demoMaxLifetimeMinutes\":60}").andExpect(status().isOk());      // a known starting point
        jdbc.update("DELETE FROM admin_audit_logs WHERE admin_identity = ?", ADMIN_EMAIL);
        // Make the database refuse exactly one kind of row: a SUCCESS record of a settings update. A FAILURE record
        // (written in its own transaction) is still accepted.
        jdbc.execute("ALTER TABLE admin_audit_logs ADD CONSTRAINT zz_it_block_settings_success "
                + "CHECK (NOT (action = 'ADMIN_SETTINGS_UPDATED' AND result = 'SUCCESS'))");

        patchSettings("{\"demoEnabled\":false,\"demoMaxLifetimeMinutes\":300}")
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Unexpected server error"));

        jdbc.execute("ALTER TABLE admin_audit_logs DROP CONSTRAINT zz_it_block_settings_success");
        assertEquals(new AdminSettings(true, 60, 30), currentFromTable(), "the setting change was rolled back together with its audit record");
        List<Map<String, Object>> rows = auditRows();
        assertEquals(1, rows.size());
        assertEquals("FAILURE", rows.get(0).get("result"));
        assertEquals("Settings could not be saved", rows.get(0).get("details"));
        startDemoSession();   // and the visitor-facing behaviour is unchanged: the demo is still enabled
    }

    // ---------------------------------------------------------------- security

    @Test
    void aNormalUsersTokenAndADemoSessionsTokenAreRefusedByTheRealAdminSecurityChain() throws Exception {
        String[] demo = startDemoSession();
        UUID normalUserId = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email, username, password_hash, created_at) VALUES (?::uuid, ?, ?, 'not-a-real-hash', now())",
                normalUserId.toString(), "settings-it-" + normalUserId + "@example.com", "u" + normalUserId.toString().substring(0, 8));
        createdUsers.add(normalUserId);
        String normalToken = jwt.issue(normalUserId);

        for (String token : List.of(normalToken, demo[1], "garbage")) {
            mvc.perform(get("/api/admin/settings").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
            mvc.perform(patch("/api/admin/settings").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"demoEnabled\":false}")).andExpect(status().isUnauthorized());
        }
        mvc.perform(get("/api/admin/settings")).andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/admin/settings").contentType(MediaType.APPLICATION_JSON).content("{\"demoEnabled\":false}"))
                .andExpect(status().isUnauthorized());

        assertEquals(0, count("SELECT count(*) FROM admin_settings"), "none of those calls changed anything");
        assertEquals(0, auditRows().size());
    }

    @Test
    void noSecretOrCredentialReachesAResponseOrAnAuditRecord() throws Exception {
        String update = patchSettings("{\"demoEnabled\":false}").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String refused = patchSettings("{\"JWT_SECRET\":\"x\",\"spring.datasource.password\":\"y\"}").andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        String read = mvc.perform(get("/api/admin/settings").header("Authorization", adminAuth()))
                .andReturn().getResponse().getContentAsString();
        StringBuilder audit = new StringBuilder();
        for (Map<String, Object> row : auditRows()) {
            audit.append(row.get("details")).append(' ').append(row.get("action"));
        }

        for (String secret : List.of(JWT_SECRET, ADMIN_PASSWORD, ADMIN_PASSWORD_HASH, PostgresTestDatabase.password())) {
            assertFalse(update.contains(secret), "update response");
            assertFalse(refused.contains(secret), "refused response");
            assertFalse(read.contains(secret), "read response");
            assertFalse(audit.toString().contains(secret), "audit records");
        }
    }
}
