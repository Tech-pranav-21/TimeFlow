package com.timeflow.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 10: AdminSettingsService against an in-memory store - defaults, what is persisted and when,
 * that a refused update writes nothing, that a stored change is what the next read returns (no caching), and that a
 * database failure is surfaced rather than papered over with defaults. No Spring, no database.
 */
class AdminSettingsServiceTest {

    private final InMemoryAdminSettingsStore store = new InMemoryAdminSettingsStore();
    private final AdminSettingsService service = new AdminSettingsService(store);

    private static Map<String, Object> patch(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    // ---------------------------------------------------------------- defaults

    @Test
    void whenNothingHasBeenSavedTheBuiltInDefaultsApplyAndNothingIsWrittenByReading() {
        assertEquals(AdminSettings.defaults(), service.current());
        AdminSettingsSnapshot snapshot = service.snapshot();
        assertEquals(AdminSettings.defaults(), snapshot.settings());
        assertNull(snapshot.updatedAt(), "defaults have never been saved");
        assertEquals(0, store.saves);
        assertTrue(store.row().isEmpty());
    }

    @Test
    void savedValuesAreReturnedWithTheirSaveTime() {
        store.withRow(new AdminSettings(false, 60, 10));

        AdminSettingsSnapshot snapshot = service.snapshot();

        assertEquals(new AdminSettings(false, 60, 10), snapshot.settings());
        assertNotNull(snapshot.updatedAt());
    }

    @Test
    void aStoredRowOutsideTheLimitsIsNeverUsedTheDefaultsApplyInstead() {
        // Impossible through the API or past the CHECK constraints - but if it ever happened, a lifetime of 100000
        // minutes must not become a real session lifetime.
        for (AdminSettings bad : List.of(
                new AdminSettings(true, 100_000, 30),
                new AdminSettings(true, 120, 100_000),
                new AdminSettings(true, 0, 0),
                new AdminSettings(true, -5, -5),
                new AdminSettings(false, 10, 30),
                new AdminSettings(true, 20, 40))) {
            store.withRow(bad);
            assertEquals(AdminSettings.defaults(), service.current(), bad.toString());
            assertNull(service.snapshot().updatedAt(), bad.toString());
        }
    }

    // ---------------------------------------------------------------- updating

    @Test
    void anUpdateIsPersistedAndTheSavedValuesAreReturned() {
        AdminSettingsService.UpdateResult result = service.update(patch("demoEnabled", false, "demoMaxLifetimeMinutes", 90));

        assertEquals(new AdminSettings(false, 90, 30), result.snapshot().settings());
        assertNotNull(result.snapshot().updatedAt());
        assertEquals(List.of("demoEnabled: true -> false", "demoMaxLifetimeMinutes: 120 -> 90"),
                result.changes().stream().map(AdminSettings.Change::toString).toList());
        assertEquals(new AdminSettings(false, 90, 30), store.row().orElseThrow().settings());
        assertEquals(1, store.saves);
    }

    @Test
    void theFirstSaveOnAnInstallationThatNeverConfiguredAnythingCreatesTheRow() {
        assertTrue(store.row().isEmpty());

        service.update(patch("demoInactivityTimeoutMinutes", 15));

        assertEquals(new AdminSettings(true, 120, 15), store.row().orElseThrow().settings());
    }

    @Test
    void aPartialUpdateKeepsTheOtherSavedValues() {
        store.withRow(new AdminSettings(false, 60, 10));

        service.update(patch("demoMaxLifetimeMinutes", 240));

        assertEquals(new AdminSettings(false, 240, 10), store.row().orElseThrow().settings());
    }

    @Test
    void aValidUpdateThatChangesNothingWritesNothingAndReportsNoChanges() {
        store.withRow(new AdminSettings(true, 120, 30));

        AdminSettingsService.UpdateResult result = service.update(
                patch("demoEnabled", true, "demoMaxLifetimeMinutes", 120, "demoInactivityTimeoutMinutes", 30));

        assertEquals(List.of(), result.changes());
        assertEquals(new AdminSettings(true, 120, 30), result.snapshot().settings());
        assertEquals(0, store.saves, "no write, so updated_at is not bumped and nothing is audited");
    }

    @Test
    void savingTheDefaultsOnAnUnconfiguredInstallIsAlsoANoOp() {
        AdminSettingsService.UpdateResult result = service.update(patch("demoEnabled", true));

        assertEquals(List.of(), result.changes());
        assertEquals(0, store.saves);
        assertTrue(store.row().isEmpty());
    }

    // ---------------------------------------------------------------- refused updates write nothing

    @Test
    void aRefusedUpdateWritesNothingAndLeavesTheCurrentValuesAlone() {
        store.withRow(new AdminSettings(true, 120, 30));

        SettingsValidationException e = assertThrows(SettingsValidationException.class,
                () -> service.update(patch("demoEnabled", false, "demoMaxLifetimeMinutes", 9999)));

        assertEquals(List.of("demoMaxLifetimeMinutes"), List.copyOf(e.fieldErrors().keySet()));
        assertEquals(0, store.saves);
        assertEquals(new AdminSettings(true, 120, 30), service.current(), "the valid half of the refused update was not applied");
    }

    @Test
    void anEmptyUpdateIsRefusedAndWritesNothing() {
        assertThrows(SettingsValidationException.class, () -> service.update(patch()));
        assertEquals(0, store.saves);
    }

    // ---------------------------------------------------------------- runtime reads and persistence

    @Test
    void aSavedChangeIsWhatTheVeryNextReadSees() {
        assertTrue(service.current().demoEnabled());

        service.update(patch("demoEnabled", false));
        assertFalse(service.current().demoEnabled(), "no caching: the next read reflects the save");

        service.update(patch("demoEnabled", true));
        assertTrue(service.current().demoEnabled());
    }

    @Test
    void settingsSurviveARestartBecauseNothingIsHeldInMemory() {
        service.update(patch("demoEnabled", false, "demoMaxLifetimeMinutes", 45, "demoInactivityTimeoutMinutes", 12));

        AdminSettingsService afterRestart = new AdminSettingsService(store); // a new instance over the same persisted row

        assertEquals(new AdminSettings(false, 45, 12), afterRestart.current());
    }

    // ---------------------------------------------------------------- failures

    @Test
    void aDatabaseFailureWhileReadingIsNotHiddenBehindDefaults() {
        store.withRow(new AdminSettings(false, 120, 30)); // the demo was turned OFF
        store.failOnFind = true;

        // Answering "enabled" here would silently re-open a feature the administrator closed.
        assertThrows(IllegalStateException.class, service::current);
        assertThrows(IllegalStateException.class, service::snapshot);
    }

    @Test
    void aDatabaseFailureWhileSavingPropagatesAndChangesNothing() {
        store.withRow(new AdminSettings(true, 120, 30));
        store.failOnSave = true;

        assertThrows(IllegalStateException.class, () -> service.update(patch("demoEnabled", false)));

        store.failOnSave = false;
        assertEquals(new AdminSettings(true, 120, 30), service.current());
    }
}
