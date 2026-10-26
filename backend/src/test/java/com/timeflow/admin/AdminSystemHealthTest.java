package com.timeflow.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.admin.AdminSystemHealth.Component;
import com.timeflow.admin.AdminSystemHealth.Reason;
import com.timeflow.admin.AdminSystemHealth.Status;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 9: the Admin System Health read model - how components combine into an overall status, and
 * exactly which fields leave the server. (How a component's status is decided is SystemHealthServiceTest's.)
 */
class AdminSystemHealthTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static AdminSystemHealth sample(Component database) {
        Component backend = Component.up();
        return new AdminSystemHealth(AdminSystemHealth.overall(backend, database), "2026-10-16T10:00:00Z", "1.0.0", 3600L, backend, database);
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    // ---- overall status -----------------------------------------------------------------------

    @Test
    void theOverallStatusIsTheWorstComponentStatus() {
        assertEquals(Status.UP, AdminSystemHealth.overall(Component.up(), Component.up(5)));
        assertEquals(Status.DEGRADED, AdminSystemHealth.overall(Component.up(), Component.degraded(Reason.SLOW_RESPONSE, 2000)));
        assertEquals(Status.DOWN, AdminSystemHealth.overall(Component.up(), Component.down(Reason.CHECK_FAILED)));
        assertEquals(Status.DOWN, AdminSystemHealth.overall(Component.degraded(Reason.SLOW_RESPONSE, 2000), Component.down(Reason.TIMEOUT)));
        assertEquals(Status.DOWN, AdminSystemHealth.overall(Component.down(Reason.TIMEOUT), Component.degraded(Reason.SLOW_RESPONSE, 2000)));
    }

    @Test
    void theStatusesAreOrderedFromBestToWorstSoWorstWinsIsReallyWorstWins() {
        assertEquals(List.of(Status.UP, Status.DEGRADED, Status.DOWN), Arrays.asList(Status.values()));
    }

    @Test
    void aComponentThatWasNotEvaluatedIsNeverHealthy() {
        assertEquals(Status.DOWN, AdminSystemHealth.overall(Component.up(), null));
        assertEquals(Status.DOWN, AdminSystemHealth.overall(Component.up(), new Component(null, null, null)));
    }

    // ---- components ---------------------------------------------------------------------------

    @Test
    void componentFactoriesCarryOnlyWhatTheyShouldHave() {
        assertEquals(new Component(Status.UP, null, null), Component.up());
        assertEquals(new Component(Status.UP, null, 7L), Component.up(7));
        assertEquals(new Component(Status.DEGRADED, Reason.SLOW_RESPONSE, 1500L), Component.degraded(Reason.SLOW_RESPONSE, 1500));
        // A failed check has no response time: there was no completed, measured response.
        assertEquals(new Component(Status.DOWN, Reason.TIMEOUT, null), Component.down(Reason.TIMEOUT));
    }

    // ---- what leaves the server ---------------------------------------------------------------

    @Test
    void aHealthyResponseHasExactlyTheDocumentedFields() {
        JsonNode json = MAPPER.valueToTree(sample(Component.up(4)));

        assertEquals(new TreeSet<>(Set.of("status", "checkedAt", "version", "uptimeSeconds", "backend", "database")), fieldNames(json));
        assertEquals("UP", json.get("status").asText());
        assertEquals(new TreeSet<>(Set.of("status")), fieldNames(json.get("backend")));
        assertEquals(new TreeSet<>(Set.of("status", "responseTimeMs")), fieldNames(json.get("database")));
        assertEquals(4, json.get("database").get("responseTimeMs").asInt());
    }

    @Test
    void aFailedDatabaseIsAStatusAndAFixedReasonCodeAndNothingElse() {
        JsonNode json = MAPPER.valueToTree(sample(Component.down(Reason.TIMEOUT)));

        assertEquals("DOWN", json.get("status").asText());
        assertEquals(new TreeSet<>(Set.of("status", "reason")), fieldNames(json.get("database")));
        assertEquals("DOWN", json.get("database").get("status").asText());
        assertEquals("TIMEOUT", json.get("database").get("reason").asText());
    }

    @Test
    void aSlowDatabaseReportsItsMeasuredTimeAndTheSlowReason() {
        JsonNode json = MAPPER.valueToTree(sample(Component.degraded(Reason.SLOW_RESPONSE, 1800)));

        assertEquals("DEGRADED", json.get("status").asText());
        assertEquals("SLOW_RESPONSE", json.get("database").get("reason").asText());
        assertEquals(1800, json.get("database").get("responseTimeMs").asInt());
    }

    @Test
    void anUnknownVersionIsLeftOutRatherThanGuessed() {
        Component backend = Component.up();
        Component database = Component.up(3);
        AdminSystemHealth noVersion = new AdminSystemHealth(Status.UP, "2026-10-16T10:00:00Z", null, 10L, backend, database);

        JsonNode json = MAPPER.valueToTree(noVersion);

        assertFalse(json.has("version"));
        assertTrue(json.has("uptimeSeconds"));
    }

    @Test
    void theRecordsHaveNoFieldThatCouldHoldFreeTextOrInfrastructureDetail() {
        List<String> names = new ArrayList<>();
        for (Class<?> type : List.of(AdminSystemHealth.class, Component.class)) {
            for (var component : type.getRecordComponents()) {
                names.add(component.getName().toLowerCase());
                // The only strings are the timestamp and the version; every other field is an enum or a number.
                if (component.getType() == String.class) {
                    assertTrue(Set.of("checkedat", "version").contains(component.getName().toLowerCase()), component.getName());
                }
            }
        }
        for (String forbidden : List.of("message", "error", "exception", "stack", "url", "host", "user", "password", "token", "secret", "env", "header", "pool", "driver")) {
            for (String name : names) {
                assertFalse(name.contains(forbidden), "field '" + name + "' looks like it could carry " + forbidden);
            }
        }
    }

    @Test
    void theReasonCodesAreTheDocumentedFixedSet() {
        assertEquals(List.of(Reason.TIMEOUT, Reason.CHECK_FAILED, Reason.SLOW_RESPONSE), Arrays.asList(Reason.values()));
        assertNull(Component.up().reason());
    }
}
