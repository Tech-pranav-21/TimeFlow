package com.timeflow.settings;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * TIMEFLOW-FIX-30 Stage 10: the one place the application's admin-editable settings are read and changed.
 *
 * <h3>Reading - what the rest of the backend enforces</h3>
 * {@link #current()} is what {@code DemoDataSeeder} asks before it creates a demo session. It is read from the
 * database on every call - no cache - so a saved change takes effect on the very next request, on every instance
 * that shares the database, and survives a restart because nothing is held in memory. Two safety nets give a
 * well-defined answer whatever the table holds:
 * <ul>
 *   <li>no row (never configured, or a freshly upgraded database): the built-in defaults, i.e. exactly the limits
 *       Stage 3 hard-coded;</li>
 *   <li>a row whose values are outside the limits (the CHECK constraints make this impossible short of someone
 *       dropping them): the defaults again, with a warning logged - an out-of-range number is never used.</li>
 * </ul>
 * A database failure while reading is <em>not</em> hidden behind defaults: it propagates, because quietly
 * answering "demo enabled" when the real answer is unknown could re-open a feature the administrator closed.
 *
 * <h3>Updating</h3>
 * {@link #update} validates the patch against the current values ({@link AdminSettingsValidator}), writes only when
 * something actually changes, and reports exactly what changed so the caller can audit it. It takes part in the
 * caller's transaction (the controller's), so a change and its audit record commit or roll back together.
 *
 * <p>Concurrent updates by two administrators are last-write-wins per request; TimeFlow has a single administrator
 * account, so no versioning scheme was added.
 */
@Service
public class AdminSettingsService {

    private static final Logger log = LoggerFactory.getLogger(AdminSettingsService.class);

    private final AdminSettingsStore store;

    public AdminSettingsService(AdminSettingsStore store) {
        this.store = store;
    }

    /** The settings the application must enforce right now. Never null; always within limits. */
    public AdminSettings current() {
        return snapshot().settings();
    }

    /** The settings in force plus when they were last saved ({@code updatedAt} is null for the defaults). */
    public AdminSettingsSnapshot snapshot() {
        Optional<AdminSettingsSnapshot> stored = store.find();
        if (stored.isEmpty()) {
            return AdminSettingsSnapshot.defaults();
        }
        if (!stored.get().settings().isWithinLimits()) {
            log.warn("Stored admin settings are outside the allowed limits; using the built-in defaults instead");
            return AdminSettingsSnapshot.defaults();
        }
        return stored.get();
    }

    /**
     * Validates and applies a partial update.
     *
     * @throws SettingsValidationException when the patch is not acceptable; nothing is written
     */
    public UpdateResult update(Map<String, Object> patch) {
        AdminSettings before = current();
        AdminSettings after = AdminSettingsValidator.apply(before, patch);
        List<AdminSettings.Change> changes = before.changesTo(after);
        if (changes.isEmpty()) {
            // Valid but identical to what is already in force: nothing to write, nothing to audit.
            return new UpdateResult(snapshot(), changes);
        }
        return new UpdateResult(store.save(after), changes);
    }

    /** The settings after an update, and which of them changed (empty when none did). */
    public record UpdateResult(AdminSettingsSnapshot snapshot, List<AdminSettings.Change> changes) {}
}
