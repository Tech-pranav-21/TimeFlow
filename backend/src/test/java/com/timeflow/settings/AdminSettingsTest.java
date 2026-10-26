package com.timeflow.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.timeflow.demo.DemoSessionPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 10: the pure value type behind Admin Settings - its defaults, its limits and its change
 * description. No Spring, no database.
 */
class AdminSettingsTest {

    @Test
    void theDefaultsAreExactlyTheLimitsStageThreeHardCodedSoAnUnconfiguredInstallBehavesAsBefore() {
        AdminSettings d = AdminSettings.defaults();

        assertTrue(d.demoEnabled());
        assertEquals(DemoSessionPolicy.MAX_LIFETIME, d.maxLifetime());
        assertEquals(DemoSessionPolicy.INACTIVITY_TIMEOUT, d.inactivityTimeout());
        assertEquals(120, d.demoMaxLifetimeMinutes());
        assertEquals(30, d.demoInactivityTimeoutMinutes());
    }

    @Test
    void theDefaultsAreThemselvesWithinTheLimits() {
        assertTrue(AdminSettings.defaults().isWithinLimits());
    }

    @Test
    void thePublishedLimitsAreTheDocumentedOnes() {
        assertEquals(15, AdminSettings.MIN_MAX_LIFETIME_MINUTES);
        assertEquals(480, AdminSettings.MAX_MAX_LIFETIME_MINUTES);
        assertEquals(5, AdminSettings.MIN_INACTIVITY_TIMEOUT_MINUTES);
        assertEquals(120, AdminSettings.MAX_INACTIVITY_TIMEOUT_MINUTES);
    }

    @Test
    void isWithinLimitsAcceptsEveryBoundaryAndRejectsOneStepOutside() {
        assertTrue(new AdminSettings(true, 15, 5).isWithinLimits());
        assertTrue(new AdminSettings(true, 480, 120).isWithinLimits());
        assertTrue(new AdminSettings(false, 15, 15).isWithinLimits());          // inactivity may equal the lifetime

        assertFalse(new AdminSettings(true, 14, 5).isWithinLimits());
        assertFalse(new AdminSettings(true, 481, 30).isWithinLimits());
        assertFalse(new AdminSettings(true, 120, 4).isWithinLimits());
        assertFalse(new AdminSettings(true, 480, 121).isWithinLimits());
        assertFalse(new AdminSettings(true, 20, 21).isWithinLimits());          // inactivity longer than the lifetime
        assertFalse(new AdminSettings(true, 0, 0).isWithinLimits());
        assertFalse(new AdminSettings(true, -120, -30).isWithinLimits());
    }

    @Test
    void changesToListsOnlyTheSettingsThatDifferInAFixedOrder() {
        AdminSettings before = new AdminSettings(true, 120, 30);

        assertEquals(List.of(), before.changesTo(before));
        assertEquals(List.of(), before.changesTo(new AdminSettings(true, 120, 30)));

        List<AdminSettings.Change> all = before.changesTo(new AdminSettings(false, 90, 20));
        assertEquals(List.of("demoEnabled: true -> false",
                        "demoMaxLifetimeMinutes: 120 -> 90",
                        "demoInactivityTimeoutMinutes: 30 -> 20"),
                all.stream().map(AdminSettings.Change::toString).toList());

        assertEquals(List.of("demoMaxLifetimeMinutes: 120 -> 240"),
                before.changesTo(new AdminSettings(true, 240, 30)).stream().map(AdminSettings.Change::toString).toList());
    }

    @Test
    void theDurationViewsMatchTheMinuteValues() {
        AdminSettings s = new AdminSettings(true, 45, 10);
        assertEquals(45 * 60, s.maxLifetime().toSeconds());
        assertEquals(10 * 60, s.inactivityTimeout().toSeconds());
    }
}
