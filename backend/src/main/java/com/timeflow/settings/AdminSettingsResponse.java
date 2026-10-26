package com.timeflow.settings;

/**
 * TIMEFLOW-FIX-30 Stage 10: the JSON returned by {@code GET} and {@code PATCH /api/admin/settings}. A fixed, closed
 * shape built only from the three editable settings, their published limits, and a handful of read-only numbers that
 * the admin page shows so the editable controls can be understood in context. Nothing in it comes from the
 * environment, a property file, a secret or a request, so there is nothing sensitive that could leak through it.
 *
 * @param settings the values in force right now
 * @param limits   the bounds and defaults each editable setting is validated against (so the UI shows the server's
 *                 rules rather than a copy of them)
 * @param updatedAt ISO-8601 time of the last save, or {@code null} when nothing was ever saved (defaults in force)
 * @param readOnly facts that are shown but cannot be changed here
 */
public record AdminSettingsResponse(Values settings, Limits limits, String updatedAt, ReadOnly readOnly) {

    public record Values(boolean demoEnabled, int demoMaxLifetimeMinutes, int demoInactivityTimeoutMinutes) {}

    public record Range(int min, int max, int defaultValue) {}

    public record Limits(Range demoMaxLifetimeMinutes, Range demoInactivityTimeoutMinutes, boolean demoEnabledDefault) {}

    /**
     * @param demoCleanupIntervalMinutes      how often the background sweep removes expired demo sessions
     * @param demoExpiringSoonThresholdMinutes how close to its end a session is flagged "expiring soon" in Demo Management
     * @param demoStartMaxPerWindow           the demo-start rate limit per visitor address (Stage 4); not editable here
     * @param demoStartWindowMinutes          the window that limit applies to
     */
    public record ReadOnly(
            int demoCleanupIntervalMinutes,
            int demoExpiringSoonThresholdMinutes,
            int demoStartMaxPerWindow,
            int demoStartWindowMinutes) {}

    public static AdminSettingsResponse of(AdminSettingsSnapshot snapshot, ReadOnly readOnly) {
        AdminSettings s = snapshot.settings();
        return new AdminSettingsResponse(
                new Values(s.demoEnabled(), s.demoMaxLifetimeMinutes(), s.demoInactivityTimeoutMinutes()),
                new Limits(
                        new Range(AdminSettings.MIN_MAX_LIFETIME_MINUTES, AdminSettings.MAX_MAX_LIFETIME_MINUTES,
                                AdminSettings.DEFAULT_MAX_LIFETIME_MINUTES),
                        new Range(AdminSettings.MIN_INACTIVITY_TIMEOUT_MINUTES, AdminSettings.MAX_INACTIVITY_TIMEOUT_MINUTES,
                                AdminSettings.DEFAULT_INACTIVITY_TIMEOUT_MINUTES),
                        AdminSettings.DEFAULT_DEMO_ENABLED),
                snapshot.updatedAt() == null ? null : snapshot.updatedAt().toString(),
                readOnly);
    }
}
