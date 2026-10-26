package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * TIMEFLOW-FIX-30 Stage 9: Admin System Health against a real PostgreSQL database - the whole application (Flyway schema,
 * Hibernate with {@code ddl-auto: validate}, the real connection pool, the real JPA transaction manager, the real
 * {@code ControllerTransactionsConfig} advisor, the real security chains). Nothing is mocked.
 *
 * <p>It proves what the narrower tests cannot:
 * <ul>
 *   <li>Against a real database the check reports it healthy, with a measured response time.</li>
 *   <li><b>A database that stops answering is reported as unhealthy - not as a 500, and not after the pool's long
 *       connection timeout.</b> The pool is suspended (Hikari's supported way to make {@code getConnection()} block,
 *       exactly as it does when the database is unreachable). If the controller were ever wrapped in a controller
 *       transaction again, this request would block on the same pool and fail this test.</li>
 *   <li>The unhealthy answer contains nothing from the connection settings (URL, database name, user, password).</li>
 *   <li>The endpoint recovers by itself once the database answers again.</li>
 *   <li>Real tokens: only an administrator gets in; a registered user's and a demo session's tokens get 401.</li>
 * </ul>
 *
 * <p>Opt-in like the other PostgreSQL tests: skipped unless {@code TIMEFLOW_TEST_DATABASE_URL} is set (see
 * {@link PostgresTestDatabase}). It does not wipe the schema, uses its own admin identity and removes what it creates.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-admin-health-secret-0123456789-abcdefghijklmnopqrstu",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=health-it-admin@example.com",
        // Make a hung database cheap to test: the check gives up after half a second...
        "app.health.database-timeout-ms=500",
        "app.health.database-slow-ms=400",
        // ...and the pool lets the test suspend it (the supported way to make getConnection() block).
        "spring.datasource.hikari.allow-pool-suspension=true",
        // If a regression made the request wait for the pool itself, fail in seconds rather than half a minute.
        "spring.datasource.hikari.connection-timeout=5000"
})
@AutoConfigureMockMvc
class PostgresAdminSystemHealthTest {

    static final String ADMIN_EMAIL = "health-it-admin@example.com";
    static final String ADMIN_PASSWORD_HASH = new BCryptPasswordEncoder().encode("health-it-correct-horse-battery");
    static final String PATH = "/api/admin/system-health";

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
    DataSource dataSource;

    @Autowired
    AdminJwtService adminJwt;

    @Autowired
    JwtService jwt;

    private final List<UUID> createdUsers = new ArrayList<>();

    @AfterEach
    void removeWhatThisTestCreated() throws Exception {
        // Never leave the shared pool suspended for the tests that follow (a no-op when it is not).
        HikariPoolMXBean pool = pool();
        if (pool != null) {
            pool.resumePool();
        }
        for (UUID id : createdUsers) {
            jdbc.update("DELETE FROM users WHERE id = ?::uuid", id.toString());
        }
        createdUsers.clear();
    }

    // ---------------------------------------------------------------- helpers

    private HikariPoolMXBean pool() throws Exception {
        return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
    }

    private String adminAuth() {
        return "Bearer " + adminJwt.issue();
    }

    private static String randomIp() {
        return "198.51.100." + (1 + ThreadLocalRandom.current().nextInt(250));
    }

    private static MockHttpServletRequestBuilder from(MockHttpServletRequestBuilder request, String ip) {
        return request.with(r -> {
            r.setRemoteAddr(ip);
            return r;
        });
    }

    private JsonNode healthAsAdmin() throws Exception {
        return mapper.readTree(mvc.perform(get(PATH).header("Authorization", adminAuth()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    // ---------------------------------------------------------------- healthy

    @Test
    void aRealReachableDatabaseIsReportedHealthyWithAMeasuredResponseTime() throws Exception {
        JsonNode health = healthAsAdmin();

        assertEquals("UP", health.get("status").asText());
        assertEquals("UP", health.get("backend").get("status").asText());
        assertEquals("UP", health.get("database").get("status").asText());
        assertTrue(health.get("database").get("responseTimeMs").isNumber());
        assertFalse(health.get("database").has("reason"));
        assertTrue(health.get("uptimeSeconds").asLong() >= 0);
        assertNotNull(health.get("checkedAt"));
    }

    @Test
    void theCheckLeavesNoConnectionCheckedOut() throws Exception {
        HikariPoolMXBean pool = pool();
        for (int i = 0; i < 20; i++) {
            healthAsAdmin();
        }
        // Every connection the check borrowed was handed back: nothing is left checked out by it.
        assertEquals(0, pool.getActiveConnections(), "a health check left a connection checked out");
        assertEquals(0, pool.getThreadsAwaitingConnection());
    }

    // ---------------------------------------------------------------- unhealthy

    @Test
    void aDatabaseThatStopsAnsweringIsUnhealthyNotAServerErrorAndNothingFromTheConnectionSettingsLeaks() throws Exception {
        HikariPoolMXBean pool = pool();
        pool.suspendPool();
        String body;
        long tookMs;
        try {
            long started = System.nanoTime();
            body = mvc.perform(get(PATH).header("Authorization", adminAuth()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("DOWN"))
                    .andExpect(jsonPath("$.backend.status").value("UP"))
                    .andExpect(jsonPath("$.database.status").value("DOWN"))
                    .andExpect(jsonPath("$.database.reason").value("TIMEOUT"))
                    .andReturn().getResponse().getContentAsString();
            tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        } finally {
            pool.resumePool();
        }

        assertTrue(tookMs < 4000, "the request waited " + tookMs + " ms - it must answer within the configured limit, not the pool's");
        for (String secret : List.of(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password(),
                PostgresTestDatabase.databaseName(), "jdbc", "postgresql", "Hikari", "Exception")) {
            assertFalse(body.contains(secret), "response contains '" + secret + "': " + body);
        }
    }

    @Test
    void theEndpointRecoversByItselfWhenTheDatabaseAnswersAgain() throws Exception {
        HikariPoolMXBean pool = pool();
        pool.suspendPool();
        try {
            assertEquals("DOWN", healthAsAdmin().get("status").asText());
        } finally {
            pool.resumePool();
        }

        // The interrupted probe frees its thread within moments; allow a few seconds for the first healthy answer.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        String status = healthAsAdmin().get("status").asText();
        while (!"UP".equals(status) && System.nanoTime() < deadline) {
            Thread.sleep(50);
            status = healthAsAdmin().get("status").asText();
        }
        assertEquals("UP", status);
    }

    // ---------------------------------------------------------------- authorization with real tokens

    @Test
    void onlyAnAdministratorMayReadSystemHealth() throws Exception {
        AppUser registered = users.save(new AppUser("health-it-" + UUID.randomUUID() + "@example.com", "health-" + UUID.randomUUID().toString().substring(0, 8), "not-a-real-hash"));
        createdUsers.add(registered.id);

        String demoBody = mvc.perform(from(post("/api/demo/start"), randomIp())).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode demo = mapper.readTree(demoBody);
        createdUsers.add(UUID.fromString(demo.get("user").get("id").asText()));

        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).header("Authorization", "Bearer " + jwt.issue(registered.id))).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).header("Authorization", "Bearer " + demo.get("token").asText())).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).header("Authorization", "Bearer garbage")).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).header("Authorization", adminAuth())).andExpect(status().isOk());
    }

    @Test
    void existingPublicAndUserRoutesStillWorkAlongsideTheNewEndpoint() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ok"));

        AppUser registered = users.save(new AppUser("health-it-" + UUID.randomUUID() + "@example.com", "health-" + UUID.randomUUID().toString().substring(0, 8), "not-a-real-hash"));
        createdUsers.add(registered.id);
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + jwt.issue(registered.id))).andExpect(status().isOk());
    }
}
