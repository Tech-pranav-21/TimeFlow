package com.timeflow.settings;

import java.util.Optional;

/**
 * TIMEFLOW-FIX-30 Stage 10: persistence of the {@link AdminSettings}. An interface (like {@code AuditLogStore}) so
 * {@link AdminSettingsService} is unit-testable without a database; the one implementation is {@link
 * JdbcAdminSettingsStore}.
 */
public interface AdminSettingsStore {

    /** The saved settings, or empty when nothing has ever been saved. */
    Optional<AdminSettingsSnapshot> find();

    /** Creates or replaces the single settings row and returns what the database now holds. */
    AdminSettingsSnapshot save(AdminSettings settings);
}
