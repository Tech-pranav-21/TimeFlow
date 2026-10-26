package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditLogEntry;
import com.timeflow.audit.AuditLogPage;
import com.timeflow.audit.AuditLogQuery;
import com.timeflow.audit.AuditLogService;
import com.timeflow.audit.AuditResult;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminAuditLogController;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.util.ArrayList;
import java.util.List;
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
 * TIMEFLOW-FIX-30 Stage 7: {@code GET /api/admin/audit-logs} - who may call it, how it reads its
 * parameters, and exactly what it returns. Same style as AdminDashboardHttpTest and
 * AdminUserActivityHttpTest: a real {@code @WebMvcTest} slice with the real Stage 1 security chain, so the
 * endpoint is protected by it with no configuration of its own. The audit service is a mock: what the SQL
 * does with the parameters is PostgresAuditLogTest's job; what reaches the service is this test's.
 */
@WebMvcTest(controllers = {AdminAuditLogController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-audit-log-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class AdminAuditLogHttpTest {

    private static final String URL = "/api/admin/audit-logs";

    private static final Set<String> ENTRY_KEYS = new TreeSet<>(Set.of(
            "id", "timestamp", "action", "result", "admin", "targetUserId", "targetUser", "details"));
    private static final Set<String> PAGE_KEYS = new TreeSet<>(Set.of("items", "page", "size", "totalItems", "totalPages"));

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
    AuditLogService audit;

    private String adminAuthHeader() {
        return "Bearer " + adminJwtService.issue();
    }

    private static AuditLogPage emptyPage() {
        return new AuditLogPage(List.of(), 0, 25, 0, 0);
    }

    private static AuditLogEntry fullEntry() {
        return new AuditLogEntry(UUID.randomUUID().toString(), "2026-10-02T19:42:11.123456Z", "USER_BANNED", "SUCCESS",
                "admin@example.com", UUID.randomUUID().toString(), "user@example.com", "Temporary ban: 7 days");
    }

    private AuditLogQuery capturedQuery() {
        ArgumentCaptor<AuditLogQuery> captor = ArgumentCaptor.forClass(AuditLogQuery.class);
        verify(audit).search(captor.capture());
        return captor.getValue();
    }

    // ---- Authorization -------------------------------------------------------------------------

    @Test
    void unauthenticatedRequestCannotReadTheAuditLog() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        verifyNoInteractions(audit);
    }

    @Test
    void normalAuthenticatedUserCannotReadTheAuditLog() throws Exception {
        String normalUserToken = jwtService.issue(UUID.randomUUID());

        mvc.perform(get(URL).header("Authorization", "Bearer " + normalUserToken)).andExpect(status().isUnauthorized());
        verifyNoInteractions(audit);
    }

    @Test
    void aNormalUserCannotReadTheAuditLogWhateverFiltersTheyAsk() throws Exception {
        String normalUserToken = jwtService.issue(UUID.randomUUID());

        mvc.perform(get(URL).param("target", "someone@example.com").param("action", "USER_DELETED")
                        .header("Authorization", "Bearer " + normalUserToken))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(audit);
    }

    @Test
    void garbageAndMalformedBearerTokensCannotReadTheAuditLog() throws Exception {
        mvc.perform(get(URL).header("Authorization", "Bearer not-a-real-token")).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).header("Authorization", "Bearer ")).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).header("Authorization", "Basic YWRtaW46YWRtaW4=")).andExpect(status().isUnauthorized());
        verifyNoInteractions(audit);
    }

    @Test
    void adminCanReadTheAuditLog() throws Exception {
        when(audit.search(any())).thenReturn(emptyPage());

        mvc.perform(get(URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void theAuditLogIsReadOnlyOverHttp() throws Exception {
        String auth = adminAuthHeader();
        for (var request : List.of(post(URL), put(URL), patch(URL), delete(URL), delete(URL + "/" + UUID.randomUUID()))) {
            mvc.perform(request.header("Authorization", auth).contentType("application/json").content("{}"))
                    .andExpect(status().is4xxClientError());
        }
        verifyNoInteractions(audit);
    }

    // ---- Response shape ------------------------------------------------------------------------

    @Test
    void responseCarriesExactlyThePageFieldsAndEachEntryExactlyItsFields() throws Exception {
        AuditLogEntry entry = fullEntry();
        when(audit.search(any())).thenReturn(new AuditLogPage(List.of(entry), 0, 25, 1, 1));

        String body = mvc.perform(get(URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode json = new ObjectMapper().readTree(body);
        assertEquals(PAGE_KEYS, fieldNames(json));
        assertEquals(ENTRY_KEYS, fieldNames(json.get("items").get(0)));
        JsonNode item = json.get("items").get(0);
        assertEquals(entry.id(), item.get("id").asText());
        assertEquals("2026-10-02T19:42:11.123456Z", item.get("timestamp").asText());
        assertEquals("USER_BANNED", item.get("action").asText());
        assertEquals("SUCCESS", item.get("result").asText());
        assertEquals("admin@example.com", item.get("admin").asText());
        assertEquals("user@example.com", item.get("targetUser").asText());
        assertEquals("Temporary ban: 7 days", item.get("details").asText());
        assertEquals(1, json.get("totalItems").asInt());
        assertEquals(1, json.get("totalPages").asInt());
    }

    @Test
    void anEntryWithoutATargetOrDetailsOmitsThoseFields() throws Exception {
        AuditLogEntry login = new AuditLogEntry(UUID.randomUUID().toString(), "2026-10-02T19:00:00Z", "ADMIN_LOGIN_SUCCESS", "SUCCESS",
                "admin@example.com", null, null, null);
        when(audit.search(any())).thenReturn(new AuditLogPage(List.of(login), 0, 25, 1, 1));

        String body = mvc.perform(get(URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertEquals(new TreeSet<>(Set.of("id", "timestamp", "action", "result", "admin")),
                fieldNames(new ObjectMapper().readTree(body).get("items").get(0)));
    }

    @Test
    void entriesAreReturnedInTheOrderTheServiceGaveThem() throws Exception {
        List<AuditLogEntry> entries = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            entries.add(new AuditLogEntry("00000000-0000-0000-0000-00000000000" + i, "2026-10-0" + (3 - i) + "T00:00:00Z",
                    "USER_BANNED", "SUCCESS", "admin@example.com", null, null, "n" + i));
        }
        when(audit.search(any())).thenReturn(new AuditLogPage(entries, 0, 25, 3, 1));

        mvc.perform(get(URL).header("Authorization", adminAuthHeader()))
                .andExpect(jsonPath("$.items[0].details").value("n0"))
                .andExpect(jsonPath("$.items[1].details").value("n1"))
                .andExpect(jsonPath("$.items[2].details").value("n2"));
    }

    // ---- Parameters ----------------------------------------------------------------------------

    @Test
    void withoutParametersTheFirstPageOfTwentyFiveIsRequestedWithNoFilters() throws Exception {
        when(audit.search(any())).thenReturn(emptyPage());

        mvc.perform(get(URL).header("Authorization", adminAuthHeader())).andExpect(status().isOk());

        AuditLogQuery q = capturedQuery();
        assertEquals(0, q.page());
        assertEquals(25, q.size());
        assertNull(q.action());
        assertNull(q.result());
        assertNull(q.target());
    }

    @Test
    void everyParameterReachesTheService() throws Exception {
        when(audit.search(any())).thenReturn(emptyPage());

        mvc.perform(get(URL).header("Authorization", adminAuthHeader())
                        .param("action", "USER_DELETED").param("result", "FAILURE")
                        .param("target", "  Alice@Example.com ").param("page", "3").param("size", "50"))
                .andExpect(status().isOk());

        AuditLogQuery q = capturedQuery();
        assertEquals(AuditAction.USER_DELETED, q.action());
        assertEquals(AuditResult.FAILURE, q.result());
        assertEquals("Alice@Example.com", q.target(), "trimmed, case kept (the search itself is case-insensitive)");
        assertEquals(3, q.page());
        assertEquals(50, q.size());
    }

    @Test
    void anEmptyFilterParameterMeansNoFilter() throws Exception {
        when(audit.search(any())).thenReturn(emptyPage());

        mvc.perform(get(URL).header("Authorization", adminAuthHeader()).param("action", "").param("result", "").param("target", ""))
                .andExpect(status().isOk());

        AuditLogQuery q = capturedQuery();
        assertNull(q.action());
        assertNull(q.result());
        assertNull(q.target());
    }

    @Test
    void searchTextWithWildcardAndQuoteCharactersIsPassedAsPlainText() throws Exception {
        when(audit.search(any())).thenReturn(emptyPage());

        mvc.perform(get(URL).header("Authorization", adminAuthHeader()).param("target", "100%_a'b\\"))
                .andExpect(status().isOk());

        assertEquals("100%_a'b\\", capturedQuery().target());
    }

    @Test
    void badParametersAreA400WithTheUsualErrorShapeAndNeverReachTheService() throws Exception {
        String auth = adminAuthHeader();
        List<String[]> bad = List.of(
                new String[] {"size", "0"}, new String[] {"size", "101"}, new String[] {"size", "-1"}, new String[] {"size", "abc"},
                new String[] {"page", "-1"}, new String[] {"page", "abc"}, new String[] {"page", "99999999999999"},
                new String[] {"action", "NOT_AN_ACTION"},
                new String[] {"result", "MAYBE"}, new String[] {"target", "x".repeat(255)});
        for (String[] p : bad) {
            mvc.perform(get(URL).header("Authorization", auth).param(p[0], p[1]))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").exists());
        }
        verifyNoInteractions(audit);
    }

    @Test
    void theResponseNeverContainsAnythingSecretLooking() throws Exception {
        when(audit.search(any())).thenReturn(new AuditLogPage(List.of(fullEntry()), 0, 25, 1, 1));

        String body = mvc.perform(get(URL).header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString().toLowerCase();

        for (String word : List.of("password", "passwordhash", "token", "jwt", "secret", "authorization", "cookie", "bearer")) {
            assertFalse(body.contains(word), "response mentions " + word + ": " + body);
        }
        assertTrue(body.contains("\"items\""));
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
