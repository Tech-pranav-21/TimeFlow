package com.timeflow.audit;

/**
 * TIMEFLOW-FIX-30 Stage 7: storage for audit records. An interface (like
 * {@code RateLimitStore}) so the service can be tested without a database; production uses
 * {@link JdbcAuditLogStore}. Append-only: there is intentionally no update or delete method.
 */
public interface AuditLogStore {

  /** Inserts one record. The id and the timestamp are generated here (id) and by the database (time). */
  void insert(String adminIdentity, AuditEvent event);

  /** One page of records, newest first, filtered and paged in the database. */
  AuditLogPage search(AuditLogQuery query);
}
