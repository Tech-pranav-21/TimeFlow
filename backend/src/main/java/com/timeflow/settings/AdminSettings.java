package com.timeflow.settings;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * TIMEFLOW-FIX-30 Stage 10: the complete, closed set of application-level settings an administrator may change.
 * Pure and dependency-free (like {@link com.timeflow.demo.DemoSessionPolicy}): no Spring, no database, so the
 * limits and rules below are the single definition used by the validator, the store sanity check and the tests.
 *
 * <h3>What is - and deliberately is not - here</h3>
 * Exactly three settings, each of which a backend service genuinely reads and enforces
 * ({@link AdminSettingsService#current()}): whether new demo sessions may be created, and the maximum lifetime
 * and inactivity timeout given to demo sessions <em>created from then on</em>. There is no free-form key/value
 * bag, no way to name another setting, and nothing that could hold a secret, a credential or server configuration.
 * Maintenance mode was considered and not built - see backend/API.md ("Admin Settings") for why.
 *
 * <h3>Limits</h3>
 * The bounds are constants, not settings, so an administrator can never widen them. They mirror the CHECK
 * constraints of {@code V11__admin_settings.sql}, which is the second line of defence behind the server-side
 * validation.
 *
 * @param demoEnabled                  false = POST /api/demo/start refuses to create a new session
 * @param demoMaxLifetimeMinutes       lifetime given to demo sessions created from now on
 * @param demoInactivityTimeoutMinutes inactivity timeout given to demo sessions created from now on
 */
public record AdminSettings(boolean demoEnabled, int demoMaxLifetimeMinutes, int demoInactivityTimeoutMinutes) {

    public static final String DEMO_ENABLED = "demoEnabled";
    public static final String DEMO_MAX_LIFETIME_MINUTES = "demoMaxLifetimeMinutes";
    public static final String DEMO_INACTIVITY_TIMEOUT_MINUTES = "demoInactivityTimeoutMinutes";

    /** Defaults are exactly what Stage 3 hard-coded, so an installation that never saves anything behaves as before. */
    public static final boolean DEFAULT_DEMO_ENABLED = true;
    public static final int DEFAULT_MAX_LIFETIME_MINUTES = 120;
    public static final int DEFAULT_INACTIVITY_TIMEOUT_MINUTES = 30;

    public static final int MIN_MAX_LIFETIME_MINUTES = 15;
    public static final int MAX_MAX_LIFETIME_MINUTES = 480;
    public static final int MIN_INACTIVITY_TIMEOUT_MINUTES = 5;
    public static final int MAX_INACTIVITY_TIMEOUT_MINUTES = 120;

    /** The values in force when nothing has been saved (or a stored row cannot be trusted). */
    public static AdminSettings defaults() {
        return new AdminSettings(DEFAULT_DEMO_ENABLED, DEFAULT_MAX_LIFETIME_MINUTES, DEFAULT_INACTIVITY_TIMEOUT_MINUTES);
    }

    public Duration maxLifetime() {
        return Duration.ofMinutes(demoMaxLifetimeMinutes);
    }

    public Duration inactivityTimeout() {
        return Duration.ofMinutes(demoInactivityTimeoutMinutes);
    }

    /** True when every value is inside its limits and the inactivity timeout does not exceed the lifetime. */
    public boolean isWithinLimits() {
        return demoMaxLifetimeMinutes >= MIN_MAX_LIFETIME_MINUTES
                && demoMaxLifetimeMinutes <= MAX_MAX_LIFETIME_MINUTES
                && demoInactivityTimeoutMinutes >= MIN_INACTIVITY_TIMEOUT_MINUTES
                && demoInactivityTimeoutMinutes <= MAX_INACTIVITY_TIMEOUT_MINUTES
                && demoInactivityTimeoutMinutes <= demoMaxLifetimeMinutes;
    }

    /** One setting whose value differs between two {@link AdminSettings}. */
    public record Change(String setting, String from, String to) {
        @Override
        public String toString() {
            return setting + ": " + from + " -> " + to;
        }
    }

    /**
     * The settings that differ between this and {@code next}, in a fixed order. Built only from the three fixed
     * setting names and validated numbers/booleans, so it is safe to write into an audit record.
     */
    public List<Change> changesTo(AdminSettings next) {
        List<Change> changes = new ArrayList<>();
        if (demoEnabled != next.demoEnabled) {
            changes.add(new Change(DEMO_ENABLED, String.valueOf(demoEnabled), String.valueOf(next.demoEnabled)));
        }
        if (demoMaxLifetimeMinutes != next.demoMaxLifetimeMinutes) {
            changes.add(new Change(DEMO_MAX_LIFETIME_MINUTES,
                    String.valueOf(demoMaxLifetimeMinutes), String.valueOf(next.demoMaxLifetimeMinutes)));
        }
        if (demoInactivityTimeoutMinutes != next.demoInactivityTimeoutMinutes) {
            changes.add(new Change(DEMO_INACTIVITY_TIMEOUT_MINUTES,
                    String.valueOf(demoInactivityTimeoutMinutes), String.valueOf(next.demoInactivityTimeoutMinutes)));
        }
        return List.copyOf(changes);
    }
}
