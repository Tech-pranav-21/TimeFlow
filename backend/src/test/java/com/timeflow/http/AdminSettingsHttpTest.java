package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import com.timeflow.controller.AdminSettingsController;
import com.timeflow.entity.AppUser;
import com.timeflow.ratelimit.RateLimitBucket;
import com.timeflow.ratelimit.RateLimitPolicy;
import com.timeflow.ratelimit.RateLimitService;
import com.timeflow.ratelimit.RefundMode;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import com.timeflow.settings.AdminSettings;
import com.timeflow.settings.AdminSettingsService;
import com.timeflow.settings.InMemoryAdminSettingsStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * TIMEFLOW-FIX-30 Stage 10: {@code GET} and {@code PATCH /api/admin/settings} through real Spring MVC and the real
 * Stage 1 security chains - who may call them, what they accept, what they return, and what they record.
 *
 * <p>The real {@link AdminSettingsService} (and so the real validator) runs over an in-memory store; the audit service,
 * the user repository and the rate-limit service are mocks (the audit behaviour is Stage 7's, the rate-limit policy is
 * only read for the read-only facts). So what is proven here is the web layer plus the settings rules end to end:
 * authorization, routing, status codes, JSON shape, that a refused update writes nothing, and exactly which audit
 * events are produced. Rolling the change back together with a failed audit write needs a real transaction - that is
 * PostgresAdminSettingsTest.
 */
@WebMvcTest(controllers = {AdminSettingsController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class, AdminSettingsService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-settings-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class AdminSettingsHttpTest {

    private static final String URL = "/api/admin/settings";

    private static final Set<String> RESPONSE_KEYS = new TreeSet<>(Set.of("settings", "limits", "updatedAt", "readOnly"));
    private static final Set<String> SETTINGS_KEYS = new TreeSet<>(Set.of(
            "demoEnabled", "demoMaxLifetimeMinutes", "demoInactivityTimeoutMinutes"));
    private static final Set<String> LIMITS_KEYS = new TreeSet<>(Set.of(
            "demoMaxLifetimeMinutes", "demoInactivityTimeoutMinutes", "demoEnabledDefault"));
    private static final Set<String> RANGE_KEYS = new TreeSet<>(Set.of("min", "max", "defaultValue"));
    private static final Set<String> READ_ONLY_KEYS = new TreeSet<>(Set.of(
            "demoCleanupIntervalMinutes", "demoExpiringSoonThresholdMinutes", "demoStartMaxPerWindow", "demoStartWindowMinutes"));

    @TestConfiguration
    static class Config {
        @Bean
        InMemoryAdminSettingsStore settingsStore() {
            return new InMemoryAdminSettingsStore();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminJwtService adminJwtService;

    @Autowired
    JwtService jwtService;

    @Autowired
    InMemoryAdminSettingsStore store;

    // The normal-user JwtAuthenticationFilter is a @Component that @WebMvcTest pulls in; it needs this.
    @MockBean
    UserRepository users;

    @MockBean
    AuditLogService audit;

    @MockBean
    RateLimitService rateLimits;

    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void freshInstallation() {
        store.reset();
        when(rateLimits.policy(RateLimitBucket.DEMO_START))
                .thenReturn(new RateLimitPolicy(10, Duration.ofMinutes(60), RefundMode.ON_FAILURE, "limited"));
    }

    private String adminAuth() {
        return "Bearer " + adminJwtService.issue();
    }

    private MockHttpServletRequestBuilder update(String body) {
        return patch(URL).header("Authorization", adminAuth()).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private AuditEvent theOneFailureRecord() {
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertEquals(AuditAction.ADMIN_SETTINGS_UPDATED, event.getValue().action());
        assertEquals(AuditResult.FAILURE, event.getValue().result());
        assertNull(event.getValue().targetUserId());
        return event.getValue();
    }

    private AuditEvent theOneSuccessRecord() {
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).recordInCurrentTransaction(event.capture());
        verify(audit, never()).record(any());
        assertEquals(AuditAction.ADMIN_SETTINGS_UPDATED, event.getValue().action());
        assertEquals(AuditResult.SUCCESS, event.getValue().result());
        assertNull(event.getValue().targetUserId());
        return event.getValue();
    }

    // ---- Authorization: nobody but an administrator ---------------------------------------------

    private void assertNoSettingsAccess(String authHeaderOrNull) throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                get(URL),
                patch(URL).contentType(MediaType.APPLICATION_JSON).content("{\"demoEnabled\":false}"))) {
            MockHttpServletRequestBuilder builder = authHeaderOrNull == null ? request : request.header("Authorization", authHeaderOrNull);
            mvc.perform(builder).andExpect(status().isUnauthorized());
        }
        assertEquals(0, store.finds, "settings were not even read");
        assertEquals(0, store.saves, "settings were not written");
        verifyNoInteractions(audit);
    }

    @Test
    void anUnauthenticatedCallerCanNeitherReadNorChangeTheSettings() throws Exception {
        assertNoSettingsAccess(null);
    }

    @Test
    void aNormalUsersTokenCanNeitherReadNorChangeTheSettings() throws Exception {
        assertNoSettingsAccess("Bearer " + jwtService.issue(UUID.randomUUID()));
    }

    @Test
    void aDemoSessionsOwnTokenCanNeitherReadNorChangeTheSettings() throws Exception {
        AppUser visitor = new AppUser("demo-visitor@timeflow.demo", "demo-visitor", "unusable-hash");
        visitor.id = UUID.randomUUID();
        visitor.isDemo = true;
        visitor.demoExpiresAt = Instant.now().plus(Duration.ofHours(1));
        visitor.demoLastActivityAt = Instant.now();
        when(users.findById(visitor.id)).thenReturn(Optional.of(visitor));

        assertNoSettingsAccess("Bearer " + jwtService.issue(visitor.id));
    }

    @Test
    void garbageAndMalformedTokensCanNeitherReadNorChangeTheSettings() throws Exception {
        assertNoSettingsAccess("Bearer not-a-real-token");
        assertNoSettingsAccess("Bearer ");
        assertNoSettingsAccess("Basic YWRtaW46YWRtaW4=");
    }

    // ---- Reading --------------------------------------------------------------------------------

    @Test
    void adminReadsTheDefaultsOfAnInstallationThatNeverSavedAnythingInTheDocumentedShape() throws Exception {
        String body = mvc.perform(get(URL).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.settings.demoEnabled").value(true))
                .andExpect(jsonPath("$.settings.demoMaxLifetimeMinutes").value(120))
                .andExpect(jsonPath("$.settings.demoInactivityTimeoutMinutes").value(30))
                .andExpect(jsonPath("$.limits.demoMaxLifetimeMinutes.min").value(15))
                .andExpect(jsonPath("$.limits.demoMaxLifetimeMinutes.max").value(480))
                .andExpect(jsonPath("$.limits.demoMaxLifetimeMinutes.defaultValue").value(120))
                .andExpect(jsonPath("$.limits.demoInactivityTimeoutMinutes.min").value(5))
                .andExpect(jsonPath("$.limits.demoInactivityTimeoutMinutes.max").value(120))
                .andExpect(jsonPath("$.limits.demoInactivityTimeoutMinutes.defaultValue").value(30))
                .andExpect(jsonPath("$.limits.demoEnabledDefault").value(true))
                .andExpect(jsonPath("$.readOnly.demoCleanupIntervalMinutes").value(5))
                .andExpect(jsonPath("$.readOnly.demoExpiringSoonThresholdMinutes").value(5))
                .andExpect(jsonPath("$.readOnly.demoStartMaxPerWindow").value(10))
                .andExpect(jsonPath("$.readOnly.demoStartWindowMinutes").value(60))
                .andReturn().getResponse().getContentAsString();

        JsonNode root = json.readTree(body);
        assertEquals(RESPONSE_KEYS, fieldNames(root));
        assertEquals(SETTINGS_KEYS, fieldNames(root.get("settings")));
        assertEquals(LIMITS_KEYS, fieldNames(root.get("limits")));
        assertEquals(RANGE_KEYS, fieldNames(root.get("limits").get("demoMaxLifetimeMinutes")));
        assertEquals(RANGE_KEYS, fieldNames(root.get("limits").get("demoInactivityTimeoutMinutes")));
        assertEquals(READ_ONLY_KEYS, fieldNames(root.get("readOnly")));
        assertTrue(root.has("updatedAt") && root.get("updatedAt").isNull(), "never saved: updatedAt is an explicit null");
        assertEquals(0, store.saves, "reading never writes");
    }

    @Test
    void adminReadsTheSavedValuesAndWhenTheyWereSaved() throws Exception {
        store.withRow(new AdminSettings(false, 60, 10));

        String body = mvc.perform(get(URL).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.demoEnabled").value(false))
                .andExpect(jsonPath("$.settings.demoMaxLifetimeMinutes").value(60))
                .andExpect(jsonPath("$.settings.demoInactivityTimeoutMinutes").value(10))
                .andReturn().getResponse().getContentAsString();

        assertTrue(json.readTree(body).get("updatedAt").isTextual());
    }

    @Test
    void readingIsNotAudited() throws Exception {
        mvc.perform(get(URL).header("Authorization", adminAuth())).andExpect(status().isOk());

        verifyNoInteractions(audit);
    }

    @Test
    void theResponseNeverContainsAnythingSecretOrConfigurationRelated() throws Exception {
        String body = mvc.perform(get(URL).header("Authorization", adminAuth()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString().toLowerCase();

        for (String word : List.of("password", "hash", "token", "jwt", "secret", "cookie", "authorization", "bearer",
                "credential", "apikey", "api_key", "datasource", "environment", "admin@example.com",
                "admin-settings-http-test-jwt-secret")) {
            assertFalse(body.contains(word), "response mentions '" + word + "': " + body);
        }
    }

    // ---- Updating: success ----------------------------------------------------------------------

    @Test
    void adminCanTurnTheDemoOffAndTheChangeIsAuditedAndReturned() throws Exception {
        mvc.perform(update("{\"demoEnabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.settings.demoEnabled").value(false))
                .andExpect(jsonPath("$.settings.demoMaxLifetimeMinutes").value(120))
                .andExpect(jsonPath("$.settings.demoInactivityTimeoutMinutes").value(30));

        assertEquals(new AdminSettings(false, 120, 30), store.row().orElseThrow().settings());
        AuditEvent event = theOneSuccessRecord();
        assertEquals("Changed demoEnabled: true -> false", event.details());
    }

    @Test
    void adminCanChangeAllThreeSettingsAtOnceAndEveryChangeIsNamedInTheAuditRecord() throws Exception {
        mvc.perform(update("{\"demoEnabled\":false,\"demoMaxLifetimeMinutes\":90,\"demoInactivityTimeoutMinutes\":20}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.demoEnabled").value(false))
                .andExpect(jsonPath("$.settings.demoMaxLifetimeMinutes").value(90))
                .andExpect(jsonPath("$.settings.demoInactivityTimeoutMinutes").value(20))
                .andExpect(jsonPath("$.updatedAt").isString());

        assertEquals("Changed demoEnabled: true -> false; demoMaxLifetimeMinutes: 120 -> 90; demoInactivityTimeoutMinutes: 30 -> 20",
                theOneSuccessRecord().details());
    }

    @Test
    void aSavedChangeIsWhatTheNextReadReturns() throws Exception {
        mvc.perform(update("{\"demoMaxLifetimeMinutes\":240}")).andExpect(status().isOk());

        mvc.perform(get(URL).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.demoMaxLifetimeMinutes").value(240))
                .andExpect(jsonPath("$.settings.demoEnabled").value(true));
    }

    @Test
    void aPartialUpdateLeavesTheOtherSavedSettingsAlone() throws Exception {
        store.withRow(new AdminSettings(false, 60, 10));

        mvc.perform(update("{\"demoEnabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.demoMaxLifetimeMinutes").value(60))
                .andExpect(jsonPath("$.settings.demoInactivityTimeoutMinutes").value(10));
    }

    @Test
    void theBoundaryValuesAreAccepted() throws Exception {
        mvc.perform(update("{\"demoMaxLifetimeMinutes\":15,\"demoInactivityTimeoutMinutes\":5}")).andExpect(status().isOk());
        assertEquals(new AdminSettings(true, 15, 5), store.row().orElseThrow().settings());

        mvc.perform(update("{\"demoMaxLifetimeMinutes\":480,\"demoInactivityTimeoutMinutes\":120}")).andExpect(status().isOk());
        assertEquals(new AdminSettings(true, 480, 120), store.row().orElseThrow().settings());
    }

    @Test
    void aValidUpdateThatChangesNothingIsA200WritesNothingAndIsNotAudited() throws Exception {
        store.withRow(new AdminSettings(true, 120, 30));

        mvc.perform(update("{\"demoEnabled\":true,\"demoMaxLifetimeMinutes\":120}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.demoMaxLifetimeMinutes").value(120));

        assertEquals(0, store.saves);
        verifyNoInteractions(audit);
    }

    // ---- Updating: refused ----------------------------------------------------------------------

    private void assertRefused(String body, String expectedField) throws Exception {
        store.reset();
        org.mockito.Mockito.clearInvocations(audit);
        mvc.perform(update(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isString())
                .andExpect(jsonPath("$.fields." + expectedField).isString());

        assertEquals(0, store.saves, "refused body wrote something: " + body);
        verify(audit, never()).recordInCurrentTransaction(any());
        AuditEvent failure = theOneFailureRecord();
        assertEquals("Update refused: invalid " + expectedField, failure.details(), body);
    }

    @Test
    void valuesOutsideTheLimitsAreRefusedWithAFieldMessageAndNothingIsWritten() throws Exception {
        assertRefused("{\"demoMaxLifetimeMinutes\":14}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoMaxLifetimeMinutes\":481}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoMaxLifetimeMinutes\":0}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoMaxLifetimeMinutes\":-120}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoInactivityTimeoutMinutes\":4}", "demoInactivityTimeoutMinutes");
        assertRefused("{\"demoInactivityTimeoutMinutes\":121}", "demoInactivityTimeoutMinutes");
        assertRefused("{\"demoInactivityTimeoutMinutes\":-1}", "demoInactivityTimeoutMinutes");
    }

    @Test
    void malformedValuesAreRefusedNotCoerced() throws Exception {
        assertRefused("{\"demoMaxLifetimeMinutes\":\"60\"}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoMaxLifetimeMinutes\":60.5}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoMaxLifetimeMinutes\":60.0}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoMaxLifetimeMinutes\":null}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoMaxLifetimeMinutes\":true}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoMaxLifetimeMinutes\":[60]}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoMaxLifetimeMinutes\":{\"v\":60}}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoMaxLifetimeMinutes\":99999999999999999999}", "demoMaxLifetimeMinutes");
        assertRefused("{\"demoInactivityTimeoutMinutes\":\"\"}", "demoInactivityTimeoutMinutes");
        assertRefused("{\"demoEnabled\":\"false\"}", "demoEnabled");
        assertRefused("{\"demoEnabled\":0}", "demoEnabled");
        assertRefused("{\"demoEnabled\":null}", "demoEnabled");
    }

    @Test
    void anInactivityTimeoutLongerThanTheLifetimeIsRefusedOnTheInactivityField() throws Exception {
        assertRefused("{\"demoMaxLifetimeMinutes\":20,\"demoInactivityTimeoutMinutes\":21}", "demoInactivityTimeoutMinutes");
        // Lowering only the lifetime below the stored 30-minute inactivity timeout is the same problem.
        assertRefused("{\"demoMaxLifetimeMinutes\":20}", "demoInactivityTimeoutMinutes");
    }

    @Test
    void anUnsupportedSettingIsRefusedAndNothingIsApplied() throws Exception {
        assertRefused("{\"maintenanceMode\":true}", "maintenanceMode");
        assertRefused("{\"updatedAt\":\"2020-01-01T00:00:00Z\"}", "updatedAt");
        assertRefused("{\"demoEnabled\":false,\"id\":2}", "id");
        assertEquals(0, store.saves);
    }

    @Test
    void secretLikeKeysCannotBeSetAndTheirValuesNeverComeBackOrReachTheAuditLog() throws Exception {
        String secretValue = "super-secret-value-48151623";
        String response = mvc.perform(update("{\"JWT_SECRET\":\"" + secretValue + "\",\"app.jwt.secret\":\"" + secretValue + "\"}"))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

        assertFalse(response.contains(secretValue));
        assertEquals(0, store.saves);
        AuditEvent failure = theOneFailureRecord();
        assertFalse(String.valueOf(failure.details()).contains(secretValue));
        assertFalse(failure.toString().contains(secretValue));
    }

    @Test
    void anEmptyBodyIsRefused() throws Exception {
        mvc.perform(update("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("No settings were provided"));

        assertEquals(0, store.saves);
        assertEquals("Update refused: no settings provided", theOneFailureRecord().details());
    }

    @Test
    void severalProblemsAreAllReportedTogether() throws Exception {
        mvc.perform(update("{\"demoEnabled\":\"yes\",\"demoMaxLifetimeMinutes\":9999,\"demoInactivityTimeoutMinutes\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.demoEnabled").isString())
                .andExpect(jsonPath("$.fields.demoMaxLifetimeMinutes").isString())
                .andExpect(jsonPath("$.fields.demoInactivityTimeoutMinutes").isString());

        assertEquals("Update refused: invalid demoEnabled, demoMaxLifetimeMinutes, demoInactivityTimeoutMinutes",
                theOneFailureRecord().details());
    }

    @Test
    void aRefusedErrorNeverEchoesTheSubmittedValue() throws Exception {
        String body = mvc.perform(update("{\"demoMaxLifetimeMinutes\":987654}"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();

        assertFalse(body.contains("987654"));
    }

    @Test
    void aBodyThatIsNotAJsonObjectIsA400AndNothingIsWrittenOrRecordedAsASuccess() throws Exception {
        for (String bad : List.of("not json", "[1,2,3]", "\"text\"", "12", "{\"demoEnabled\":", "")) {
            mvc.perform(update(bad)).andExpect(status().isBadRequest());
        }
        mvc.perform(patch(URL).header("Authorization", adminAuth())).andExpect(status().isBadRequest());   // no body at all

        assertEquals(0, store.saves);
        verify(audit, never()).recordInCurrentTransaction(any());
    }

    @Test
    void aBodyThatIsNotJsonIsRefusedWith415() throws Exception {
        mvc.perform(patch(URL).header("Authorization", adminAuth()).contentType(MediaType.TEXT_PLAIN).content("demoEnabled=false"))
                .andExpect(status().isUnsupportedMediaType());

        assertEquals(0, store.saves);
    }

    @Test
    void onlyGetAndPatchExistOnThisResource() throws Exception {
        mvc.perform(post(URL).header("Authorization", adminAuth()).contentType(MediaType.APPLICATION_JSON).content("{\"demoEnabled\":false}"))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(put(URL).header("Authorization", adminAuth()).contentType(MediaType.APPLICATION_JSON).content("{\"demoEnabled\":false}"))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(delete(URL).header("Authorization", adminAuth())).andExpect(status().isMethodNotAllowed());

        assertEquals(0, store.saves);
        verifyNoInteractions(audit);
    }

    // ---- Updating: failures ---------------------------------------------------------------------

    @Test
    void ifTheSettingsCannotBeSavedTheAnswerIsAGeneric500AndAFailureIsRecordedNotASuccess() throws Exception {
        store.failOnSave = true;

        mvc.perform(update("{\"demoEnabled\":false}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Unexpected server error"))
                .andExpect(jsonPath("$.fields").doesNotExist());

        verify(audit, never()).recordInCurrentTransaction(any());
        assertEquals("Settings could not be saved", theOneFailureRecord().details());
    }

    @Test
    void aFailureMessageFromTheStorageLayerNeverReachesTheClient() throws Exception {
        store.failOnSave = true;

        String body = mvc.perform(update("{\"demoEnabled\":false}"))
                .andExpect(status().isInternalServerError()).andReturn().getResponse().getContentAsString();

        assertFalse(body.contains("simulated"));
        assertFalse(body.contains("IllegalStateException"));
    }

    @Test
    void ifTheSettingsCannotBeReadTheAnswerIsAGeneric500() throws Exception {
        store.failOnFind = true;

        mvc.perform(get(URL).header("Authorization", adminAuth()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Unexpected server error"));
    }

    @Test
    void ifTheAuditRecordCannotBeWrittenTheUpdateFailsAndAFailureIsRecordedNeverASuccess() throws Exception {
        doThrow(new IllegalStateException("audit table unavailable")).when(audit).recordInCurrentTransaction(any());

        String body = mvc.perform(update("{\"demoEnabled\":false}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Unexpected server error"))
                .andReturn().getResponse().getContentAsString();

        assertFalse(body.contains("audit table"));
        // (Undoing the already-written setting is the request transaction's job - see PostgresAdminSettingsTest.)
        AuditEvent failure = theOneFailureRecordAfterAFailedSuccessRecord();
        assertEquals("Settings could not be saved", failure.details());
    }

    private AuditEvent theOneFailureRecordAfterAFailedSuccessRecord() {
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertEquals(AuditResult.FAILURE, event.getValue().result());
        return event.getValue();
    }
}
