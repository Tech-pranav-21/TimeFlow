package com.timeflow.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TIMEFLOW-FIX-30 Stage 7: the one place audit records are created and read. Controllers call this;
 * none of them touches the audit table.
 *
 * <h2>What it adds to every record</h2>
 * The admin identity - the configured {@code ADMIN_EMAIL}, or {@value #UNCONFIGURED_ADMIN_IDENTITY} when
 * none is configured - and (in the database) the timestamp. Callers supply neither, so neither can come
 * from request data. TimeFlow has exactly one administrator (Stage 1), so the configured identity is
 * the acting admin; the admin JWT and {@code AdminPrincipal} are untouched.
 *
 * <h2>Transaction behaviour - the two ways to record</h2>
 * Every {@code @RestController} method runs inside a transaction (ControllerTransactionsConfig) that
 * rolls back when the method throws. That decides how audit rows must be written:
 *
 * <ul>
 *   <li>{@link #record} - <b>independent and best-effort</b>. Runs in its own transaction
 *       ({@code REQUIRES_NEW}) that commits immediately, whatever the caller's transaction does. This is
 *       what makes a FAILURE record survive the controller throwing (which rolls its own transaction
 *       back), and it means an audit problem can <em>never</em> break the admin operation: any exception
 *       is caught and logged at ERROR (action, result and target id only - never details or secrets),
 *       and the operation carries on. Used for logins, activity views, failures, and the reversible
 *       ban / unban / disable / enable actions.</li>
 *   <li>{@link #recordInCurrentTransaction} - <b>atomic with the caller</b>. Joins the caller's
 *       transaction ({@code MANDATORY}: calling it with no transaction is an error, not a silent
 *       auto-commit) and lets any failure propagate. Used for {@code USER_DELETED}, where there is a
 *       strong transactional reason: deletion is irreversible, so the record is written <em>before</em>
 *       the delete, in the same transaction, and the two commit or roll back together. Either both
 *       happen or neither does - a user can never be deleted without a record, and a "deleted" record
 *       can never exist for a user who was not deleted. The audit row has no foreign key to the user,
 *       so it is unaffected by the deletion that follows it.</li>
 * </ul>
 *
 * <p>Rate-limited admin logins never reach the controller (the Stage 4 interceptor answers 429 first,
 * doing no database work) and are therefore not recorded here - see backend/AUDIT_LOGS.md.
 */
@Service
public class AuditLogService {

  /** Used as the admin identity when ADMIN_EMAIL is not configured (the admin JWT subject is also "admin"). */
  public static final String UNCONFIGURED_ADMIN_IDENTITY = "admin";

  private static final Logger log = LoggerFactory.getLogger(AuditLogService.class);

  private final AuditLogStore store;
  private final TransactionTemplate independentTransaction;
  private final TransactionTemplate joinedTransaction;
  private final String adminIdentity;

  public AuditLogService(
      AuditLogStore store,
      PlatformTransactionManager transactionManager,
      @Value("${app.admin.email:}") String adminEmail) {
    this.store = store;
    this.independentTransaction = new TransactionTemplate(transactionManager);
    this.independentTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.joinedTransaction = new TransactionTemplate(transactionManager);
    this.joinedTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    String email = adminEmail == null ? "" : adminEmail.strip();
    this.adminIdentity = email.isEmpty() ? UNCONFIGURED_ADMIN_IDENTITY : AuditEvent.clean(email, AuditEvent.MAX_IDENTIFIER_LENGTH);
  }

  /**
   * Records the event in its own, immediately committed transaction. Never throws: a failure to write
   * is logged and swallowed so an audit problem cannot break the operation being audited.
   */
  public void record(AuditEvent event) {
    try {
      independentTransaction.execute(status -> {
        store.insert(adminIdentity, event);
        return null;
      });
    } catch (RuntimeException e) {
      // The line names the event by action / result / target id only - not by details or the target's
      // email. The exception is attached so a database outage can be diagnosed; an audit row only ever
      // carries non-sensitive fields (see AuditEvent), so an error that quotes it contains no secret.
      log.error("AUDIT WRITE FAILED: action={} result={} targetUserId={} cause={}",
          event.action(), event.result(), event.targetUserId(), e.getClass().getName(), e);
    }
  }

  /**
   * Records the event as part of the caller's current transaction, so it commits or rolls back with
   * it. Any failure propagates (and marks the transaction rollback-only). Throws if there is no
   * transaction to join.
   */
  public void recordInCurrentTransaction(AuditEvent event) {
    joinedTransaction.execute(status -> {
      store.insert(adminIdentity, event);
      return null;
    });
  }

  /** One page of audit records, newest first. Filtering and paging are done by the database. */
  public AuditLogPage search(AuditLogQuery query) {
    return store.search(query);
  }
}
