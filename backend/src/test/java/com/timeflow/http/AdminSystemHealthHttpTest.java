package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.admin.AdminSystemHealth;
import com.timeflow.admin.AdminSystemHealth.Component;
import com.timeflow.admin.AdminSystemHealth.Reason;
import com.timeflow.admin.AdminSystemHealth.Status;
import com.timeflow.admin.SystemHealthService;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminSystemHealthController;
import com.timeflow.controller.HealthController;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
 * TIMEFLOW-FIX-30 Stage 9: GET /api/admin/system-health through real Spring MVC and the real Stage 1 security chains -
 * who may call it, what it returns, and what it does not. As in AdminDemoHttpTest the health service is a mock here (its
 * behaviour is SystemHealthServiceTest's, and the database-down body is AdminSystemHealthDatabaseDownHttpTest's); what
 * this proves is the web layer: authorization, routing, status codes, caching header and JSON shape.
 */
@WebMvcTest(controllers = {AdminSystemHealthController.class, HealthController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-health-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class AdminSystemHealthHttpTest {

    private static final String PATH = "/api/admin/system-health";

    private static final Set<String> RESPONSE_KEYS = new TreeSet<>(Set.of("status", "checkedAt", "version", "uptimeSeconds", "backend", "database"));

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminJwtService adminJwtService;

    @Autowired
    JwtService jwtService;

    // The normal-user JwtAuthenticationFilter is a @Component that @WebMvcTest pulls in; it needs this.
    @MockBean
    UserRepository users;

    @MockBean
    SystemHealthService health;

    private String adminAuth() {
        return "Bearer " + adminJwtService.issue();
    }

    private static AdminSystemHealth healthy() {
        return new AdminSystemHealth(Status.UP, "2026-10-16T10:00:00Z", "1.0.0", 3600L, Component.up(), Component.up(4));
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    // ---- Authorization: nobody but an administrator ---------------------------------------------

    private void assertNoAccess(String authHeaderOrNull) throws Exception {
        for (var request : List.of(get(PATH), post(PATH), put(PATH), delete(PATH))) {
            var builder = authHeaderOrNull == null ? request : request.header("Authorization", authHeaderOrNull);
            mvc.perform(builder).andExpect(status().isUnauthorized());
        }
        // Rejected before the controller: the database was never even asked.
        verifyNoInteractions(health);
    }

    @Test
    void anUnauthenticatedCallerGetsNothing() throws Exception {
        assertNoAccess(null);
        mvc.perform(get(PATH)).andExpect(jsonPath("$.error").value("Authentication required"));
    }

    @Test
    void aNormalUsersTokenIsRejected() throws Exception {
        assertNoAccess("Bearer " + jwtService.issue(UUID.randomUUID()));
    }

    @Test
    void aDemoSessionsOwnTokenIsRejectedToo() throws Exception {
        // A demo visitor holds an ordinary user JWT whose subject is the demo user's id.
        Instant now = Instant.now();
        AppUser visitor = new AppUser("demo-visitor@timeflow.demo", "demo-visitor", "unusable-hash");
        visitor.id = UUID.randomUUID();
        visitor.isDemo = true;
        visitor.createdAt = now.minus(Duration.ofMinutes(5));
        visitor.demoLastActivityAt = now.minus(Duration.ofMinutes(1));
        visitor.demoExpiresAt = visitor.createdAt.plus(Duration.ofHours(2));
        when(users.findById(visitor.id)).thenReturn(Optional.of(visitor));

        assertNoAccess("Bearer " + jwtService.issue(visitor.id));
    }

    @Test
    void garbageForgedAndWrongSchemeCredentialsAreRejected() throws Exception {
        assertNoAccess("Bearer not-a-real-token");
        assertNoAccess("Bearer ");
        assertNoAccess("Basic YWRtaW46YWRtaW4=");
        // Looks like a JWT, is not signed with either secret.
        assertNoAccess("Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhZG1pbiIsInJvbGUiOiJBRE1JTiJ9.c2lnbmF0dXJl");
    }

    // ---- What an administrator gets -------------------------------------------------------------

    @Test
    void anAdministratorGetsTheExactDocumentedShape() throws Exception {
        when(health.check()).thenReturn(healthy());

        String body = mvc.perform(get(PATH).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.checkedAt").value("2026-10-16T10:00:00Z"))
                .andExpect(jsonPath("$.version").value("1.0.0"))
                .andExpect(jsonPath("$.uptimeSeconds").value(3600))
                .andExpect(jsonPath("$.backend.status").value("UP"))
                .andExpect(jsonPath("$.database.status").value("UP"))
                .andExpect(jsonPath("$.database.responseTimeMs").value(4))
                .andReturn().getResponse().getContentAsString();

        JsonNode json = new ObjectMapper().readTree(body);
        assertEquals(RESPONSE_KEYS, fieldNames(json));
        assertEquals(new TreeSet<>(Set.of("status")), fieldNames(json.get("backend")));
        assertEquals(new TreeSet<>(Set.of("status", "responseTimeMs")), fieldNames(json.get("database")));
        verify(health).check();
    }

    @Test
    void anUnhealthyDatabaseIsStillA200BecauseTheCheckSucceededInFindingOutWhatIsWrong() throws Exception {
        Component database = Component.down(Reason.TIMEOUT);
        when(health.check()).thenReturn(new AdminSystemHealth(Status.DOWN, "2026-10-16T10:00:00Z", "1.0.0", 10L, Component.up(), database));

        mvc.perform(get(PATH).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.backend.status").value("UP"))
                .andExpect(jsonPath("$.database.status").value("DOWN"))
                .andExpect(jsonPath("$.database.reason").value("TIMEOUT"))
                .andExpect(jsonPath("$.database.responseTimeMs").doesNotExist());
    }

    @Test
    void aDegradedDatabaseIsReportedAsDegraded() throws Exception {
        Component database = Component.degraded(Reason.SLOW_RESPONSE, 1800);
        when(health.check()).thenReturn(new AdminSystemHealth(Status.DEGRADED, "2026-10-16T10:00:00Z", null, 10L, Component.up(), database));

        mvc.perform(get(PATH).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEGRADED"))
                .andExpect(jsonPath("$.database.reason").value("SLOW_RESPONSE"))
                .andExpect(jsonPath("$.database.responseTimeMs").value(1800))
                .andExpect(jsonPath("$.version").doesNotExist());
    }

    @Test
    void theReadingIsNeverCacheable() throws Exception {
        when(health.check()).thenReturn(healthy());

        mvc.perform(get(PATH).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void eachRequestRunsItsOwnCheck() throws Exception {
        when(health.check()).thenReturn(healthy());

        mvc.perform(get(PATH).header("Authorization", adminAuth())).andExpect(status().isOk());
        mvc.perform(get(PATH).header("Authorization", adminAuth())).andExpect(status().isOk());

        verify(health, times(2)).check();
    }

    @Test
    void theResponseNeverContainsAnythingSecretOrInternal() throws Exception {
        when(health.check()).thenReturn(healthy());

        String body = mvc.perform(get(PATH).header("Authorization", adminAuth()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString().toLowerCase();

        for (String word : List.of("password", "hash", "token", "jwt", "secret", "cookie", "authorization", "bearer", "jdbc", "postgres",
                "localhost", "datasource", "stack", "exception", "trace", "environment", "admin@example.com", "api_key", "apikey")) {
            assertFalse(body.contains(word), "response mentions '" + word + "': " + body);
        }
    }

    @Test
    void onlyGetIsAcceptedEvenForAnAdministrator() throws Exception {
        mvc.perform(post(PATH).header("Authorization", adminAuth())).andExpect(status().isMethodNotAllowed());
        mvc.perform(put(PATH).header("Authorization", adminAuth())).andExpect(status().isMethodNotAllowed());
        mvc.perform(delete(PATH).header("Authorization", adminAuth())).andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(health);
    }

    // ---- Existing routes are unchanged ----------------------------------------------------------

    @Test
    void thePublicHealthEndpointStillAnswersWithoutCredentialsAndStillSaysNothingAboutTheDatabase() throws Exception {
        String body = mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.name").value("TimeFlow API"))
                .andReturn().getResponse().getContentAsString();

        assertEquals(new TreeSet<>(Set.of("status", "name")), fieldNames(new ObjectMapper().readTree(body)));
        verifyNoInteractions(health);
    }

    @Test
    void aNormalUserStillCannotUseAnyOtherAdminRouteAndTheNewRouteDidNotOpenOne() throws Exception {
        mvc.perform(get("/api/admin/dashboard/stats").header("Authorization", "Bearer " + jwtService.issue(UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/system-health/anything-else").header("Authorization", "Bearer " + jwtService.issue(UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
    }
}
