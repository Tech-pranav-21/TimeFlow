package com.timeflow.settings;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * TIMEFLOW-FIX-30 Stage 10: the server-side validation of an update. Pure and static, so every rule is testable
 * without Spring, and so the controller has no validation of its own to get wrong.
 *
 * <h3>Semantics</h3>
 * An update is a partial one (HTTP PATCH): a key that is present replaces that setting, a key that is absent
 * leaves it exactly as it is. The result is the <em>merged</em> settings, and it is the merged result that must be
 * valid - so changing only the maximum lifetime to a value below the stored inactivity timeout is rejected, not
 * silently accepted.
 *
 * <h3>Strictness</h3>
 * The request body is read as a plain map and checked here rather than bound to a typed object, because Jackson's
 * lenient defaults would otherwise "fix" bad input before any rule could see it: the number 1.5 would become 1,
 * the string "120" would become 120, "true" would become a boolean. Here a minutes value must be a JSON whole number
 * and the flag must be a JSON boolean; anything else - strings, decimals, null, arrays, objects, unknown keys - is
 * refused. No field has a default applied on the way in: nothing is guessed on the caller's behalf.
 *
 * <p>Messages are fixed text built from the limits; they never echo the submitted value. An unrecognised key is only
 * named in the response when it is a short plain identifier, so request data cannot inject text into a response.
 */
public final class AdminSettingsValidator {

    private static final Pattern PLAIN_KEY = Pattern.compile("[A-Za-z0-9_]{1,40}");

    /** Human labels used in messages; also the order the messages are produced in. */
    static final String LIFETIME_LABEL = "Maximum session lifetime";
    static final String INACTIVITY_LABEL = "Inactivity timeout";
    static final String ENABLED_LABEL = "Public demo";

    private AdminSettingsValidator() {}

    /**
     * Applies {@code patch} to {@code current}.
     *
     * @return the merged settings (equal to {@code current} when the patch changes nothing)
     * @throws SettingsValidationException when the patch is empty, names an unsupported setting, holds a value of the
     *                                     wrong type or outside its limits, or would leave the inactivity timeout
     *                                     longer than the maximum lifetime
     */
    public static AdminSettings apply(AdminSettings current, Map<String, Object> patch) {
        if (patch == null || patch.isEmpty()) {
            throw new SettingsValidationException("No settings were provided", Map.of());
        }

        Map<String, String> errors = new LinkedHashMap<>();

        for (String key : patch.keySet()) {
            if (!isSupported(key)) {
                String shown = key != null && PLAIN_KEY.matcher(key).matches() ? key : "(unrecognised)";
                errors.put(shown, "Unsupported setting");
            }
        }

        boolean enabled = current.demoEnabled();
        int lifetime = current.demoMaxLifetimeMinutes();
        int inactivity = current.demoInactivityTimeoutMinutes();
        boolean lifetimeOk = true;
        boolean inactivityOk = true;

        if (patch.containsKey(AdminSettings.DEMO_ENABLED)) {
            Object v = patch.get(AdminSettings.DEMO_ENABLED);
            if (v instanceof Boolean b) {
                enabled = b;
            } else {
                errors.put(AdminSettings.DEMO_ENABLED, ENABLED_LABEL + " must be set to on or off (a true or false value)");
            }
        }

        if (patch.containsKey(AdminSettings.DEMO_MAX_LIFETIME_MINUTES)) {
            Integer v = wholeMinutes(patch.get(AdminSettings.DEMO_MAX_LIFETIME_MINUTES),
                    AdminSettings.MIN_MAX_LIFETIME_MINUTES, AdminSettings.MAX_MAX_LIFETIME_MINUTES);
            if (v == null) {
                lifetimeOk = false;
                errors.put(AdminSettings.DEMO_MAX_LIFETIME_MINUTES, rangeMessage(LIFETIME_LABEL,
                        AdminSettings.MIN_MAX_LIFETIME_MINUTES, AdminSettings.MAX_MAX_LIFETIME_MINUTES));
            } else {
                lifetime = v;
            }
        }

        if (patch.containsKey(AdminSettings.DEMO_INACTIVITY_TIMEOUT_MINUTES)) {
            Integer v = wholeMinutes(patch.get(AdminSettings.DEMO_INACTIVITY_TIMEOUT_MINUTES),
                    AdminSettings.MIN_INACTIVITY_TIMEOUT_MINUTES, AdminSettings.MAX_INACTIVITY_TIMEOUT_MINUTES);
            if (v == null) {
                inactivityOk = false;
                errors.put(AdminSettings.DEMO_INACTIVITY_TIMEOUT_MINUTES, rangeMessage(INACTIVITY_LABEL,
                        AdminSettings.MIN_INACTIVITY_TIMEOUT_MINUTES, AdminSettings.MAX_INACTIVITY_TIMEOUT_MINUTES));
            } else {
                inactivity = v;
            }
        }

        // The cross-field rule is only meaningful when both numbers are themselves acceptable.
        if (lifetimeOk && inactivityOk && inactivity > lifetime) {
            errors.put(AdminSettings.DEMO_INACTIVITY_TIMEOUT_MINUTES,
                    INACTIVITY_LABEL + " cannot be longer than the maximum session lifetime (" + lifetime + " minutes)");
        }

        if (!errors.isEmpty()) {
            throw new SettingsValidationException(String.join(". ", errors.values()), errors);
        }
        return new AdminSettings(enabled, lifetime, inactivity);
    }

    private static boolean isSupported(String key) {
        return AdminSettings.DEMO_ENABLED.equals(key)
                || AdminSettings.DEMO_MAX_LIFETIME_MINUTES.equals(key)
                || AdminSettings.DEMO_INACTIVITY_TIMEOUT_MINUTES.equals(key);
    }

    /** The value as an int when it is a JSON whole number within [min, max]; otherwise null. */
    private static Integer wholeMinutes(Object v, int min, int max) {
        if (!(v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte)) {
            return null; // null, String, Double/Float/BigDecimal (decimals), BigInteger (out of long range), Boolean, List, Map ...
        }
        long n = ((Number) v).longValue();
        return n < min || n > max ? null : (int) n;
    }

    private static String rangeMessage(String label, int min, int max) {
        return label + " must be a whole number of minutes between " + min + " and " + max;
    }
}
