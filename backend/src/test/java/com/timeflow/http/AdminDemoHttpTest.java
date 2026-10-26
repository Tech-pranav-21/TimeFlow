package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditEvent;
import com.timeflow.audit.AuditLogService;
import com.timeflow.audit.AuditResult;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminDemoController;
import com.timeflow.demo.DemoSessionCleanupService;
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
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * TIMEFLOW-FIX-30 Stage 8: the admin demo-management endpoints through real Spring MVC and the real Stage 1 security
 * chains - who may call them, what they accept, and exactly what they return. As in AdminAuditLogHttpTest the user
 * repository, the cleanup service and the audit service are mocks (their behaviour is AdminDemoControllerTest's and
 * PostgresDemoManagementTest's); what this proves is the web layer: authorization, routing, status codes, JSON shape.
 */
@WebMvcTest(controllers = {AdminDemoController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-demo-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class AdminDemoHttpTest {

    private static final String LIST = "/api/admin/demos";
    private static final String CLEANUP = "/api/admin/demos/cleanup";

    private static final Set<String> SESSION_KEYS = new TreeSet<>(Set.of(
            "id", "createdAt", "lastActivityAt", "maxLifetimeExpiresAt", "expiresAt", "remainingSeconds", "status"));
    private static final Set<String> SUMMARY_KEYS = new TreeSet<>(Set.of("total", "active", "expiringSoon", "expired"));
    private static final Set<String> RESPONSE_KEYS = new TreeSet<>(Set.of("summary", "sessions", "truncated"));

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
    DemoSessionCleanupService cleanup;

    @MockBean
    AuditLogService audit;

    private String adminAuth() {
        return "Bearer " + adminJwtService.issue();
    }

    private static AppUser demo(String label, Duration age, Duration idle) {
        Instant now = Instant.now();
        AppUser u = new AppUser("demo-" + label + "@timeflow.demo", "demo-" + label, "unusable-hash");
        u.id = UUID.randomUUID();
        u.isDemo = true;
        u.createdAt = now.minus(age);
        u.demoLastActivityAt = now.minus(idle);
        u.demoExpiresAt = u.createdAt.plus(Duration.ofHours(2));
        return u;
    }

    private static AppUser normalUser() {
        AppUser u = new AppUser("registered@example.com", "registered", "a-real-password-hash");
        u.id = UUID.randomUUID();
        return u;
    }

    // ---- Authorization: nobody but an administrator ---------------------------------------------

    private void assertNoDemoManagementAccess(String authHeaderOrNull) throws Exception {
        UUID id = UUID.randomUUID();
        for (var request : List.of(get(LIST), post(LIST + "/" + id + "/terminate"), post(CLEANUP))) {
            var builder = authHeaderOrNull == null ? request : request.header("Authorization", authHeaderOrNull);
            mvc.perform(builder).andExpect(status().isUnauthorized());
        }
        verify(users, never()).findByIsDemoTrue();
        verify(users, never()).deleteDemoSessionById(any());
        verifyNoInteractions(cleanup);
        verifyNoInteractions(audit);
    }

    @Test
    void anUnauthenticatedCallerCannotListEndOrCleanUpDemoSessions() throws Exception {
        assertNoDemoManagementAccess(null);
    }

    @Test
    void aNormalUsersTokenCannotListEndOrCleanUpDemoSessions() throws Exception {
        assertNoDemoManagementAccess("Bearer " + jwtService.issue(UUID.randomUUID()));
    }

    @Test
    void aDemoSessionsOwnTokenCannotManageDemoSessionsEither() throws Exception {
        // A demo visitor holds an ordinary user JWT whose subject is the demo user's id.
        AppUser visitor = demo("visitor", Duration.ofMinutes(5), Duration.ofMinutes(1));
        when(users.findById(visitor.id)).thenReturn(Optional.of(visitor));

        assertNoDemoManagementAccess("Bearer " + jwtService.issue(visitor.id));
    }

    @Test
    void garbageAndMalformedTokensCannotManageDemoSessions() throws Exception {
        assertNoDemoManagementAccess("Bearer not-a-real-token");
        assertNoDemoManagementAccess("Bearer ");
        assertNoDemoManagementAccess("Basic YWRtaW46YWRtaW4=");
    }

    // ---- Listing --------------------------------------------------------------------------------

    @Test
    void adminCanListDemoSessionsWithTheExactDocumentedShape() throws Exception {
        AppUser fresh = demo("fresh", Duration.ofMinutes(4), Duration.ofMinutes(1));
        AppUser soon = demo("soon", Duration.ofMinutes(40), Duration.ofMinutes(27));
        AppUser expired = demo("expired", Duration.ofMinutes(90), Duration.ofMinutes(45));
        when(users.findByIsDemoTrue()).thenReturn(List.of(expired, fresh, soon));

        String body = mvc.perform(get(LIST).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.total").value(3))
                .andExpect(jsonPath("$.summary.active").value(2))
                .andExpect(jsonPath("$.summary.expiringSoon").value(1))
                .andExpect(jsonPath("$.summary.expired").value(1))
                .andExpect(jsonPath("$.truncated").value(false))
                .andExpect(jsonPath("$.sessions.length()").value(3))
                .andExpect(jsonPath("$.sessions[0].id").value(fresh.id.toString()))   // newest first
                .andExpect(jsonPath("$.sessions[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.sessions[1].status").value("EXPIRING_SOON"))
                .andExpect(jsonPath("$.sessions[2].status").value("EXPIRED"))
                .andExpect(jsonPath("$.sessions[2].remainingSeconds").value(0))
                .andReturn().getResponse().getContentAsString();

        JsonNode json = new ObjectMapper().readTree(body);
        assertEquals(RESPONSE_KEYS, fieldNames(json));
        assertEquals(SUMMARY_KEYS, fieldNames(json.get("summary")));
        for (JsonNode session : json.get("sessions")) {
            assertEquals(SESSION_KEYS, fieldNames(session));
        }
    }

    @Test
    void anEmptyListIsA200WithZeroCounts() throws Exception {
        when(users.findByIsDemoTrue()).thenReturn(List.of());

        mvc.perform(get(LIST).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.total").value(0))
                .andExpect(jsonPath("$.sessions").isEmpty());
    }

    @Test
    void theListNeverContainsAnythingSecretOrPersonal() throws Exception {
        AppUser d = demo("leaky", Duration.ofMinutes(4), Duration.ofMinutes(1));
        d.passwordHash = "$2a$10$ThisHashMustNeverLeaveTheServer";
        when(users.findByIsDemoTrue()).thenReturn(List.of(d));

        String body = mvc.perform(get(LIST).header("Authorization", adminAuth()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString().toLowerCase();

        for (String word : List.of("password", "hash", "token", "jwt", "secret", "cookie", "authorization", "bearer", "email",
                "username", "timeflow.demo", "thishashmust")) {
            assertFalse(body.contains(word), "response mentions '" + word + "': " + body);
        }
    }

    @Test
    void listingIsReadOnlyAndNotAudited() throws Exception {
        when(users.findByIsDemoTrue()).thenReturn(List.of());

        mvc.perform(get(LIST).header("Authorization", adminAuth())).andExpect(status().isOk());

        verifyNoInteractions(audit);
        verifyNoInteractions(cleanup);
        verify(users, never()).deleteDemoSessionById(any());
    }

    // ---- Ending one session ---------------------------------------------------------------------

    @Test
    void adminCanEndADemoSessionAndTheEndIsAudited() throws Exception {
        AppUser d = demo("target", Duration.ofMinutes(5), Duration.ofMinutes(1));
        when(users.findById(d.id)).thenReturn(Optional.of(d));
        when(users.deleteDemoSessionById(d.id)).thenReturn(1);

        mvc.perform(post(LIST + "/" + d.id + "/terminate").header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(d.id.toString()))
                .andExpect(jsonPath("$.terminated").value(true));

        verify(users).deleteDemoSessionById(d.id);
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).recordInCurrentTransaction(event.capture());
        assertEquals(AuditAction.DEMO_SESSION_TERMINATED, event.getValue().action());
        assertEquals(AuditResult.SUCCESS, event.getValue().result());
        assertEquals(d.id, event.getValue().targetUserId());
        assertEquals("Demo session ended (status was ACTIVE)", event.getValue().details());
    }

    @Test
    void endingAnUnknownSessionIsA404AndAuditedAsAFailure() throws Exception {
        UUID missing = UUID.randomUUID();
        when(users.findById(missing)).thenReturn(Optional.empty());

        mvc.perform(post(LIST + "/" + missing + "/terminate").header("Authorization", adminAuth()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Not found"));

        verify(users, never()).deleteDemoSessionById(any());
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertEquals(AuditResult.FAILURE, event.getValue().result());
        assertEquals("Demo session not found", event.getValue().details());
        assertEquals(missing, event.getValue().targetUserId());
    }

    @Test
    void theEndpointCannotBeUsedToEndARegisteredAccountAndAnswersLikeAnUnknownId() throws Exception {
        AppUser registered = normalUser();
        when(users.findById(registered.id)).thenReturn(Optional.of(registered));

        String forRegistered = mvc.perform(post(LIST + "/" + registered.id + "/terminate").header("Authorization", adminAuth()))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String forUnknown = mvc.perform(post(LIST + "/" + UUID.randomUUID() + "/terminate").header("Authorization", adminAuth()))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();

        assertEquals(forUnknown, forRegistered, "the response must not reveal that an id belongs to a registered user");
        verify(users, never()).deleteDemoSessionById(any());
        verify(users, never()).delete(any(AppUser.class));
    }

    @Test
    void ifTheSessionWasEndedByAnotherAdminInTheMeantimeTheAnswerIs404NotASecondSuccess() throws Exception {
        AppUser d = demo("race", Duration.ofMinutes(5), Duration.ofMinutes(1));
        when(users.findById(d.id)).thenReturn(Optional.of(d));
        when(users.deleteDemoSessionById(d.id)).thenReturn(0);

        mvc.perform(post(LIST + "/" + d.id + "/terminate").header("Authorization", adminAuth()))
                .andExpect(status().isNotFound());

        verify(audit, never()).recordInCurrentTransaction(any());
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertEquals("Demo session was already ended", event.getValue().details());
    }

    @Test
    void aMalformedSessionIdIsA400AndTouchesNothing() throws Exception {
        for (String bad : List.of("not-a-uuid", "123", "1-1-1-1-1x", "%27%20OR%201=1")) {
            mvc.perform(post(LIST + "/" + bad + "/terminate").header("Authorization", adminAuth()))
                    .andExpect(status().isBadRequest());
        }
        verify(users, never()).deleteDemoSessionById(any());
        verifyNoInteractions(audit);
    }

    // ---- Cleanup --------------------------------------------------------------------------------

    @Test
    void adminCanRunCleanupAndItIsAuditedWithTheCount() throws Exception {
        when(cleanup.cleanupExpiredDemoSessions(any())).thenReturn(2);

        mvc.perform(post(CLEANUP).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.removed").value(2));

        verify(cleanup).cleanupExpiredDemoSessions(any());
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertEquals(AuditAction.DEMO_SESSIONS_CLEANED, event.getValue().action());
        assertEquals(AuditResult.SUCCESS, event.getValue().result());
        assertEquals("Removed 2 expired demo sessions", event.getValue().details());
        assertNull(event.getValue().targetUserId());
    }

    @Test
    void cleanupWithNothingToRemoveIsStillA200() throws Exception {
        when(cleanup.cleanupExpiredDemoSessions(any())).thenReturn(0);

        mvc.perform(post(CLEANUP).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.removed").value(0));
    }

    @Test
    void aFailingCleanupIsA500WithTheGenericMessageAndIsAuditedAsAFailure() throws Exception {
        when(cleanup.cleanupExpiredDemoSessions(any())).thenThrow(new IllegalStateException("db down: secret-connection-detail"));

        String body = mvc.perform(post(CLEANUP).header("Authorization", adminAuth()))
                .andExpect(status().isInternalServerError())
                .andReturn().getResponse().getContentAsString();

        assertFalse(body.contains("secret-connection-detail"), "internal detail must not reach the client: " + body);
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertEquals(AuditResult.FAILURE, event.getValue().result());
        assertEquals("Cleanup failed", event.getValue().details());
    }

    // ---- Only the documented routes and methods -------------------------------------------------

    @Test
    void onlyTheDocumentedMethodsAreAccepted() throws Exception {
        String auth = adminAuth();
        UUID id = UUID.randomUUID();
        for (var request : List.of(
                post(LIST), put(LIST), delete(LIST),
                get(LIST + "/" + id + "/terminate"), delete(LIST + "/" + id), put(LIST + "/" + id + "/terminate"),
                get(CLEANUP), delete(CLEANUP))) {
            mvc.perform(request.header("Authorization", auth).contentType("application/json").content("{}"))
                    .andExpect(status().is4xxClientError());
        }
        verify(users, never()).deleteDemoSessionById(any());
        verifyNoInteractions(cleanup);
        verifyNoInteractions(audit);
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
