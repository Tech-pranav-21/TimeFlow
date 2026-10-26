package com.timeflow.settings;

import java.time.Instant;

/**
 * TIMEFLOW-FIX-30 Stage 10: the settings in force plus when they were last saved.
 *
 * @param settings  the values in force
 * @param updatedAt the server time of the last save, or {@code null} when nothing has ever been saved and the
 *                  built-in defaults are in force
 */
public record AdminSettingsSnapshot(AdminSettings settings, Instant updatedAt) {

    public static AdminSettingsSnapshot defaults() {
        return new AdminSettingsSnapshot(AdminSettings.defaults(), null);
    }
}
