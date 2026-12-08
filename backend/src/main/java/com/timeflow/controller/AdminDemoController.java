package com.timeflow.controller;

import com.timeflow.admin.AdminDemoSession;
import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditEvent;
import com.timeflow.audit.AuditLogService;
import com.timeflow.demo.DemoSessionCleanupService;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

/**
 * TIMEFLOW-FIX-30 Stage 8: Admin Demo Management - see the public demo sessions that currently exist, end
 * one early, or trigger the expired-session cleanup.
 *
 * <p>Protected entirely by the Stage 1 filter chain, exactly like the other admin controllers: everything under
 * {@code /api/admin/**} except {@code POST /api/admin/auth/login} requires {@code ROLE_ADMIN}, which only a
 * valid admin JWT grants. A normal user's JWT - and a demo session's JWT, which is an ordinary user token - is
 * rejected with 401 before this code runs. No security configuration changed.
 *
 * <h3>Built on Stage 3, not beside it</h3>
 * A demo session is a {@code users} row with {@code is_demo = true}; there is no second session store. So:
 * <ul>
 *   <li>The list, statuses and remaining times come from {@link com.timeflow.demo.DemoSessionPolicy} (via
 *       {@link AdminDemoSession}) - the rule the JWT filter and the cleanup sweep already enforce.</li>
 *   <li>Cleanup is {@link DemoSessionCleanupService#cleanupExpiredDemoSessions} itself - the code the
 *       scheduled sweep runs - so it removes exactly the sessions the existing rules call expired, and nothing
 *       else; there is no second expiration policy.</li>
 *   <li>Ending a session deletes its row (the same deletion Stage 3's cleanup performs, with the same
 *       {@code ON DELETE CASCADE} of its data) - see {@link #terminate}.</li>
 * </ul>
 *
 * <h3>Audit</h3>
 * Ending a session and running cleanup are recorded through Stage 7's {@link AuditLogService} (no second
 * mechanism); listing is not (see {@link AuditAction}). Records carry the action, the session's id and its
 * synthetic email, and a short fixed note - never a token, header or request body.
 */
@RestController
@RequestMapping("/api/admin/demos")
public class AdminDemoController extends ApiSupport {

  final UserRepository users;
  private final DemoSessionCleanupService demoCleanup;
  private final AuditLogService audit;

  public AdminDemoController(UserRepository users, DemoSessionCleanupService cleanup, AuditLogService audit) {
    this.users = users;
    this.demoCleanup = cleanup;
    this.audit = audit;
  }

  /** Every demo session still stored, newest first (capped), with counts over all of them. Read-only. */
  @GetMapping
  AdminDemoSession.Response list() {
    return AdminDemoSession.responseFor(users.findByIsDemoTrue(), Instant.now());
  }

  /**
   * Ends one demo session now. Admin-only; affects that one session and nothing else.
   *
   * <p><b>It can only ever end a demo session.</b> The delete is one statement that includes
   * {@code is_demo = true} ({@link UserRepository#deleteDemoSessionById}), so whatever id is supplied - a normal
   * user's, another admin's, a random one - a non-demo account is never touched. An id that is not a demo session
   * (unknown, already ended, or a normal account) gets the same 404 "Not found" - this endpoint does not confirm
   * that an id belongs to a registered user. (The audit record, which only an admin can read, does tell the two
   * apart.)
   *
   * <p><b>Race safety.</b> The row is deleted, not marked. After the delete commits the demo's token has no user
   * behind it and the JWT filter rejects it (401) - it cannot be revived by a request that was in flight, as a
   * "set expires_at = now" marker could (the filter re-saves a stale copy of the row on each demo request). Two
   * administrators ending the same session, or a sweep running at the same moment, are serialised by the
   * database: exactly one DELETE removes the row, the other sees 0 rows and gets the 404.
   *
   * <p><b>Audit and transaction.</b> Like deleting a user (Stage 7), the audit record joins this request's own
   * transaction ({@link AuditLogService#recordInCurrentTransaction}) and is written once the delete has removed a
   * row: the deletion and its record commit or roll back together, so a session is never ended without a record
   * and a record never exists for a session that was not ended. A rejected attempt is recorded independently
   * (it must outlive this request's rolled-back transaction).
   */
  @PostMapping("/{id}/terminate")
  @Transactional
  Map<String, Object> terminate(@PathVariable UUID id) {
    Optional<AppUser> found = users.findById(id);
    if (found.isEmpty()) {
      reject(id, null, "Demo session not found");
    }
    AppUser target = found.get();
    if (!target.isDemo) {
      // A real account reached the demo endpoint. Nothing is deleted (and the guarded delete below could not
      // delete it either); the attempt is recorded because it is worth an administrator's attention.
      reject(id, target.email, "Not a demo session");
    }

    AdminDemoSession.Status statusBefore = AdminDemoSession.statusOf(target, Instant.now());
    if (users.deleteDemoSessionById(id) == 0) {
      // Found a moment ago, gone now: another administrator or the cleanup sweep ended it first.
      reject(id, target.email, "Demo session was already ended");
    }

    audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.DEMO_SESSION_TERMINATED)
        .withTarget(id, target.email)
        .withDetails("Demo session ended (status was " + statusBefore + ")"));
    return Map.of("id", id.toString(), "terminated", true);
  }

  /**
   * Deletes the demo sessions the existing Stage 3 rules already call expired (30 minutes without activity, or
   * the 2-hour maximum), by running the same {@link DemoSessionCleanupService} the scheduled sweep runs. A session
   * that is still valid is never touched, and nothing outside demo sessions is. Returns how many were removed.
   *
   * <p>The deletes are flushed here, so a database failure is seen (and recorded as a FAILURE) rather than
   * surfacing only at commit. The SUCCESS record is best-effort: cleanup is idempotent and the sweep does the same
   * work unaudited every five minutes, so an audit problem must not block it.
   */
  @PostMapping("/cleanup")
  @Transactional
  Map<String, Object> cleanup() {
    int removed;
    try {
      removed = demoCleanup.cleanupExpiredDemoSessions(Instant.now());
      users.flush();
    } catch (RuntimeException e) {
      audit.record(AuditEvent.failure(AuditAction.DEMO_SESSIONS_CLEANED).withDetails("Cleanup failed"));
      throw e;
    }
    audit.record(AuditEvent.success(AuditAction.DEMO_SESSIONS_CLEANED)
        .withDetails("Removed " + removed + (removed == 1 ? " expired demo session" : " expired demo sessions")));
    return Map.of("removed", removed);
  }

  /** Records a FAILURE (independently, so it survives the rollback this throw causes) and answers 404. */
  private void reject(UUID id, String identifier, String reason) {
    audit.record(AuditEvent.failure(AuditAction.DEMO_SESSION_TERMINATED).withTarget(id, identifier).withDetails(reason));
    throw new NoSuchElementException("Demo session not found");
  }
}
