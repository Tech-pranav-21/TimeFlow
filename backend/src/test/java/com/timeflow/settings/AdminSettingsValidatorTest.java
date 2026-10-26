package com.timeflow.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 10: every server-side rule for an Admin Settings update, with no Spring and no database:
 * what is accepted, every boundary, every kind of malformed value, the cross-field rule, and that a message never
 * echoes what was submitted.
 */
class AdminSettingsValidatorTest {

    private static final AdminSettings CURRENT = new AdminSettings(true, 120, 30);

    private static Map<String, Object> patch(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private static SettingsValidationException rejected(AdminSettings current, Map<String, Object> patch) {
        return assertThrows(SettingsValidationException.class, () -> AdminSettingsValidator.apply(current, patch));
    }

    private static SettingsValidationException rejected(Map<String, Object> patch) {
        return rejected(CURRENT, patch);
    }

    // ---------------------------------------------------------------- accepted

    @Test
    void aPartialUpdateChangesOnlyWhatItNamesAndKeepsTheRest() {
        assertEquals(new AdminSettings(false, 120, 30), AdminSettingsValidator.apply(CURRENT, patch("demoEnabled", false)));
        assertEquals(new AdminSettings(true, 90, 30), AdminSettingsValidator.apply(CURRENT, patch("demoMaxLifetimeMinutes", 90)));
        assertEquals(new AdminSettings(true, 120, 10), AdminSettingsValidator.apply(CURRENT, patch("demoInactivityTimeoutMinutes", 10)));
    }

    @Test
    void allThreeSettingsCanBeChangedTogether() {
        AdminSettings result = AdminSettingsValidator.apply(CURRENT,
                patch("demoEnabled", false, "demoMaxLifetimeMinutes", 60, "demoInactivityTimeoutMinutes", 15));
        assertEquals(new AdminSettings(false, 60, 15), result);
    }

    @Test
    void anUpdateIdenticalToTheCurrentValuesIsValidAndChangesNothing() {
        assertEquals(CURRENT, AdminSettingsValidator.apply(CURRENT,
                patch("demoEnabled", true, "demoMaxLifetimeMinutes", 120, "demoInactivityTimeoutMinutes", 30)));
    }

    @Test
    void jsonNumbersOfAnyWholeNumberTypeAreAcceptedWithinRange() {
        // Jackson hands a map value over as Integer, or as Long when it does not fit an int.
        assertEquals(60, AdminSettingsValidator.apply(CURRENT, patch("demoMaxLifetimeMinutes", 60L)).demoMaxLifetimeMinutes());
        assertEquals(60, AdminSettingsValidator.apply(CURRENT, patch("demoMaxLifetimeMinutes", (short) 60)).demoMaxLifetimeMinutes());
    }

    // ---------------------------------------------------------------- boundaries

    @Test
    void theMaximumLifetimeBoundariesAreInclusive() {
        AdminSettings low = new AdminSettings(true, 120, 5);
        assertEquals(15, AdminSettingsValidator.apply(low, patch("demoMaxLifetimeMinutes", 15)).demoMaxLifetimeMinutes());
        assertEquals(480, AdminSettingsValidator.apply(CURRENT, patch("demoMaxLifetimeMinutes", 480)).demoMaxLifetimeMinutes());

        assertEquals(List.of("demoMaxLifetimeMinutes"), List.copyOf(rejected(low, patch("demoMaxLifetimeMinutes", 14)).fieldErrors().keySet()));
        assertEquals(List.of("demoMaxLifetimeMinutes"), List.copyOf(rejected(patch("demoMaxLifetimeMinutes", 481)).fieldErrors().keySet()));
    }

    @Test
    void theInactivityTimeoutBoundariesAreInclusive() {
        assertEquals(5, AdminSettingsValidator.apply(CURRENT, patch("demoInactivityTimeoutMinutes", 5)).demoInactivityTimeoutMinutes());
        AdminSettings wide = new AdminSettings(true, 480, 30);
        assertEquals(120, AdminSettingsValidator.apply(wide, patch("demoInactivityTimeoutMinutes", 120)).demoInactivityTimeoutMinutes());

        assertEquals(List.of("demoInactivityTimeoutMinutes"), List.copyOf(rejected(patch("demoInactivityTimeoutMinutes", 4)).fieldErrors().keySet()));
        assertEquals(List.of("demoInactivityTimeoutMinutes"), List.copyOf(rejected(wide, patch("demoInactivityTimeoutMinutes", 121)).fieldErrors().keySet()));
    }

    @Test
    void zeroAndNegativeMinutesAreRejected() {
        for (int bad : new int[] {0, -1, -120, Integer.MIN_VALUE}) {
            rejected(patch("demoMaxLifetimeMinutes", bad));
            rejected(patch("demoInactivityTimeoutMinutes", bad));
        }
    }

    @Test
    void aNumberTooBigForAnIntIsRejectedNotWrappedAroundIntoRange() {
        // 4294967296 + 60 narrows to 60 if it is simply cast to int - which would sneak a value in.
        rejected(patch("demoMaxLifetimeMinutes", 4294967296L + 60L));
        rejected(patch("demoInactivityTimeoutMinutes", 4294967296L + 20L));
        rejected(patch("demoMaxLifetimeMinutes", Long.MAX_VALUE));
        rejected(patch("demoMaxLifetimeMinutes", new BigInteger("99999999999999999999999")));
    }

    // ---------------------------------------------------------------- cross-field rule

    @Test
    void anInactivityTimeoutEqualToTheLifetimeIsAccepted() {
        AdminSettings result = AdminSettingsValidator.apply(CURRENT,
                patch("demoMaxLifetimeMinutes", 20, "demoInactivityTimeoutMinutes", 20));
        assertEquals(new AdminSettings(true, 20, 20), result);
    }

    @Test
    void anInactivityTimeoutLongerThanTheLifetimeIsRejectedOnTheInactivityField() {
        SettingsValidationException e = rejected(patch("demoMaxLifetimeMinutes", 20, "demoInactivityTimeoutMinutes", 21));
        assertEquals(List.of("demoInactivityTimeoutMinutes"), List.copyOf(e.fieldErrors().keySet()));
        assertTrue(e.fieldErrors().get("demoInactivityTimeoutMinutes").contains("cannot be longer than the maximum session lifetime (20 minutes)"));
    }

    @Test
    void loweringTheLifetimeBelowTheStoredInactivityTimeoutIsRejectedEvenThoughTheNumberAloneIsInRange() {
        // 20 is a legal lifetime, but the stored inactivity timeout is 30 - the merged result would be incoherent.
        SettingsValidationException e = rejected(patch("demoMaxLifetimeMinutes", 20));
        assertEquals(List.of("demoInactivityTimeoutMinutes"), List.copyOf(e.fieldErrors().keySet()));
    }

    @Test
    void raisingTheInactivityTimeoutAboveTheStoredLifetimeIsRejected() {
        AdminSettings short15 = new AdminSettings(true, 15, 5);
        SettingsValidationException e = rejected(short15, patch("demoInactivityTimeoutMinutes", 16));
        assertEquals(List.of("demoInactivityTimeoutMinutes"), List.copyOf(e.fieldErrors().keySet()));
    }

    @Test
    void theCrossFieldRuleIsNotReportedOnTopOfAnAlreadyInvalidNumber() {
        SettingsValidationException e = rejected(patch("demoMaxLifetimeMinutes", 5, "demoInactivityTimeoutMinutes", 30));
        // The lifetime is out of range; that is the one problem to fix first.
        assertEquals(List.of("demoMaxLifetimeMinutes"), List.copyOf(e.fieldErrors().keySet()));
    }

    // ---------------------------------------------------------------- malformed values

    @Test
    void minutesMustBeJsonWholeNumbersNothingElseIsCoerced() {
        Object[] notWholeNumbers = {"60", " 60 ", "sixty", "", 60.0, 60.5, 60.0f, new java.math.BigDecimal("60"),
                true, false, null, List.of(60), Map.of("v", 60), new int[] {60}};
        for (Object bad : notWholeNumbers) {
            SettingsValidationException e = rejected(patch("demoMaxLifetimeMinutes", bad));
            assertEquals(List.of("demoMaxLifetimeMinutes"), List.copyOf(e.fieldErrors().keySet()), "value: " + bad);
            SettingsValidationException e2 = rejected(patch("demoInactivityTimeoutMinutes", bad));
            assertEquals(List.of("demoInactivityTimeoutMinutes"), List.copyOf(e2.fieldErrors().keySet()), "value: " + bad);
        }
    }

    @Test
    void theDemoFlagMustBeAJsonBooleanNothingElseIsCoerced() {
        Object[] notBooleans = {"true", "false", "yes", "on", "1", 1, 0, 1.0, null, List.of(true), Map.of("v", true)};
        for (Object bad : notBooleans) {
            SettingsValidationException e = rejected(patch("demoEnabled", bad));
            assertEquals(List.of("demoEnabled"), List.copyOf(e.fieldErrors().keySet()), "value: " + bad);
        }
        assertFalse(AdminSettingsValidator.apply(CURRENT, patch("demoEnabled", false)).demoEnabled());
        assertTrue(AdminSettingsValidator.apply(new AdminSettings(false, 120, 30), patch("demoEnabled", true)).demoEnabled());
    }

    // ---------------------------------------------------------------- unsupported / empty

    @Test
    void anEmptyOrMissingUpdateIsRejected() {
        assertEquals("No settings were provided", rejected(patch()).getMessage());
        assertEquals("No settings were provided", assertThrows(SettingsValidationException.class,
                () -> AdminSettingsValidator.apply(CURRENT, null)).getMessage());
        assertTrue(rejected(patch()).fieldErrors().isEmpty());
    }

    @Test
    void anUnsupportedSettingIsRejectedByName() {
        SettingsValidationException e = rejected(patch("maintenanceMode", true));
        assertEquals(Map.of("maintenanceMode", "Unsupported setting"), e.fieldErrors());
    }

    @Test
    void nothingThatLooksLikeSecretsOrServerConfigurationCanBeSet() {
        for (String key : List.of("JWT_SECRET", "app.jwt.secret", "ADMIN_PASSWORD", "spring.datasource.url", "DATABASE_URL",
                "app.admin.email", "role", "id", "updatedAt", "demo_enabled", "DemoEnabled")) {
            SettingsValidationException e = rejected(patch(key, "x"));
            assertEquals(1, e.fieldErrors().size(), key);
            assertTrue(e.fieldErrors().containsValue("Unsupported setting"), key);
        }
    }

    @Test
    void aValidSettingAlongsideAnUnsupportedOneStillRejectsTheWholeUpdate() {
        SettingsValidationException e = rejected(patch("demoEnabled", false, "somethingElse", 1));
        assertEquals(List.of("somethingElse"), List.copyOf(e.fieldErrors().keySet()));
    }

    @Test
    void anUnrecognisedKeyThatIsNotAPlainIdentifierIsNeverEchoedBack() {
        String hostile = "<script>alert(1)</script>\n\r{{secret}}";
        SettingsValidationException e = rejected(patch(hostile, 1));
        assertEquals(List.of("(unrecognised)"), List.copyOf(e.fieldErrors().keySet()));
        assertFalse(e.getMessage().contains("script"));
        assertFalse(e.getMessage().contains("secret"));
        rejected(patch("a".repeat(500), 1)).fieldErrors().keySet().forEach(k -> assertEquals("(unrecognised)", k));
    }

    // ---------------------------------------------------------------- messages

    @Test
    void everyProblemIsReportedTogetherInSettingOrder() {
        SettingsValidationException e = rejected(patch(
                "demoEnabled", "yes", "demoMaxLifetimeMinutes", 1000, "demoInactivityTimeoutMinutes", 0));
        assertEquals(List.of("demoEnabled", "demoMaxLifetimeMinutes", "demoInactivityTimeoutMinutes"),
                List.copyOf(e.fieldErrors().keySet()));
        assertEquals("Public demo must be set to on or off (a true or false value). "
                        + "Maximum session lifetime must be a whole number of minutes between 15 and 480. "
                        + "Inactivity timeout must be a whole number of minutes between 5 and 120",
                e.getMessage());
    }

    @Test
    void theRangeMessagesNameTheLimitsSoTheAdminKnowsWhatToEnter() {
        assertEquals("Maximum session lifetime must be a whole number of minutes between 15 and 480",
                rejected(patch("demoMaxLifetimeMinutes", 9999)).fieldErrors().get("demoMaxLifetimeMinutes"));
        assertEquals("Inactivity timeout must be a whole number of minutes between 5 and 120",
                rejected(patch("demoInactivityTimeoutMinutes", 1)).fieldErrors().get("demoInactivityTimeoutMinutes"));
    }

    @Test
    void aMessageNeverEchoesTheSubmittedValue() {
        String sentinel = "SUBMITTED-VALUE-9f3a71";
        for (String key : List.of("demoEnabled", "demoMaxLifetimeMinutes", "demoInactivityTimeoutMinutes")) {
            SettingsValidationException e = rejected(patch(key, sentinel));
            assertFalse(e.getMessage().contains(sentinel), key);
            assertFalse(e.fieldErrors().toString().contains(sentinel), key);
        }
        SettingsValidationException numeric = rejected(patch("demoMaxLifetimeMinutes", 987654));
        assertFalse(numeric.getMessage().contains("987654"));
    }

    @Test
    void validationNeverModifiesTheCurrentSettingsOrTheSubmittedMap() {
        Map<String, Object> submitted = patch("demoMaxLifetimeMinutes", 60);
        Map<String, Object> copy = new LinkedHashMap<>(submitted);
        AdminSettings before = new AdminSettings(true, 120, 30);

        AdminSettingsValidator.apply(before, submitted);

        assertEquals(copy, submitted);
        assertEquals(new AdminSettings(true, 120, 30), before);
    }
}
