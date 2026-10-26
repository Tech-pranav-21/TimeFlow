package com.timeflow.settings;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

/**
 * Test double for {@link AdminSettingsStore}: holds the single row in memory, counts reads and writes, and can be told
 * to fail - so service and HTTP tests can prove "nothing was written" and "a database failure is not hidden".
 */
public class InMemoryAdminSettingsStore implements AdminSettingsStore {

    private AdminSettingsSnapshot row;
    private final Clock clock;

    public int finds;
    public int saves;
    public boolean failOnFind;
    public boolean failOnSave;

    public InMemoryAdminSettingsStore() {
        this(Clock.systemUTC());
    }

    public InMemoryAdminSettingsStore(Clock clock) {
        this.clock = clock;
    }

    /** Puts a row in place directly, bypassing validation - as someone editing the table by hand could. */
    public InMemoryAdminSettingsStore withRow(AdminSettings settings) {
        this.row = new AdminSettingsSnapshot(settings, Instant.now(clock));
        return this;
    }

    /** Back to "never configured", with the counters and failure switches reset - for tests that share one instance. */
    public synchronized void reset() {
        row = null;
        finds = 0;
        saves = 0;
        failOnFind = false;
        failOnSave = false;
    }

    public Optional<AdminSettingsSnapshot> row() {
        return Optional.ofNullable(row);
    }

    @Override
    public synchronized Optional<AdminSettingsSnapshot> find() {
        finds++;
        if (failOnFind) {
            throw new IllegalStateException("simulated database failure on read");
        }
        return Optional.ofNullable(row);
    }

    @Override
    public synchronized AdminSettingsSnapshot save(AdminSettings settings) {
        saves++;
        if (failOnSave) {
            throw new IllegalStateException("simulated database failure on write");
        }
        row = new AdminSettingsSnapshot(settings, Instant.now(clock));
        return row;
    }
}
