package com.timeflow.audit;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Test-only {@link AuditLogStore} (same idea as {@code InMemoryRateLimitStore}): keeps rows in a list so
 * the service, controllers and HTTP behaviour can be tested with no database. It mimics the real
 * store's contract - newest first, filters ANDed, target "contains" case-insensitively or exact id - but
 * the real SQL is covered separately, against real PostgreSQL, by PostgresAuditLogTest.
 *
 * <p>{@link #onInsert} lets a test observe the order of events relative to other collaborators, and
 * {@link #failInserts} simulates a broken audit database.
 */
public class InMemoryAuditLogStore implements AuditLogStore {

  /** One stored row: the event plus what the store itself adds (id, time, admin identity). */
  public record Row(String id, Instant occurredAt, String adminIdentity, AuditEvent event) {}

  private final List<Row> rows = new ArrayList<>();
  private long ticks = 0;
  public volatile Consumer<Row> onInsert = row -> {};
  public volatile boolean failInserts = false;

  @Override
  public synchronized void insert(String adminIdentity, AuditEvent event) {
    if (failInserts) {
      throw new IllegalStateException("simulated audit database failure");
    }
    Row row = new Row(UUID.randomUUID().toString(), Instant.parse("2026-01-01T00:00:00Z").plusSeconds(ticks++), adminIdentity, event);
    rows.add(row);
    onInsert.accept(row);
  }

  public synchronized List<Row> rows() {
    return List.copyOf(rows);
  }

  public synchronized Row only() {
    if (rows.size() != 1) {
      throw new AssertionError("expected exactly one audit row but found " + rows.size() + ": " + rows);
    }
    return rows.get(0);
  }

  public synchronized void clear() {
    rows.clear();
  }

  @Override
  public synchronized AuditLogPage search(AuditLogQuery q) {
    List<Row> matching = new ArrayList<>();
    for (int i = rows.size() - 1; i >= 0; i--) { // newest first
      Row r = rows.get(i);
      AuditEvent e = r.event();
      if (q.action() != null && e.action() != q.action()) continue;
      if (q.result() != null && e.result() != q.result()) continue;
      if (q.target() != null) {
        boolean byText = e.targetUserIdentifier() != null
            && e.targetUserIdentifier().toLowerCase(Locale.ROOT).contains(q.target().toLowerCase(Locale.ROOT));
        boolean byId = q.targetIsUserId() && e.targetUserId() != null
            && e.targetUserId().toString().equalsIgnoreCase(q.target());
        if (!byText && !byId) continue;
      }
      matching.add(r);
    }
    int from = (int) Math.min((long) q.page() * q.size(), matching.size());
    int to = Math.min(from + q.size(), matching.size());
    List<AuditLogEntry> items = new ArrayList<>();
    for (Row r : matching.subList(from, to)) {
      AuditEvent e = r.event();
      items.add(new AuditLogEntry(r.id(), r.occurredAt().toString(), e.action().name(), e.result().name(), r.adminIdentity(),
          e.targetUserId() == null ? null : e.targetUserId().toString(), e.targetUserIdentifier(), e.details()));
    }
    int pages = (int) ((matching.size() + q.size() - 1) / q.size());
    return new AuditLogPage(items, q.page(), q.size(), matching.size(), pages);
  }
}
