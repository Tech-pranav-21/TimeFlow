package com.timeflow.controller;

import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditLogPage;
import com.timeflow.audit.AuditLogQuery;
import com.timeflow.audit.AuditLogService;
import com.timeflow.audit.AuditResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * TIMEFLOW-FIX-30 Stage 7: {@code GET /api/admin/audit-logs} - the Admin Audit Log viewer's data.
 *
 * <p>Protected entirely by the Stage 1 filter chain, exactly like {@link AdminUserController} and the
 * other admin controllers: every {@code /api/admin/**} route other than {@code POST /api/admin/auth/login}
 * requires {@code ROLE_ADMIN} (AdminSecurityConfig), which only a valid admin JWT can grant. No token,
 * an invalid or expired token, and a normal user's (or demo session's) own JWT are all rejected with 401
 * before this method is reached. There is no security annotation, no configuration change and no second
 * authorization mechanism - and the backend, not the visibility of the "Audit Logs" menu item, is what
 * decides.
 *
 * <p>Read-only, and never unbounded: the response is one page (default
 * {@value AuditLogQuery#DEFAULT_SIZE}, at most {@value AuditLogQuery#MAX_SIZE}), newest first, with
 * filtering ({@code action}, {@code result}, {@code target}) and paging done by the database.
 * Bad values (a negative page, a size out of range, an unknown action/result, an over-long target)
 * are a 400 with the usual {@code {"error": ...}} body.
 *
 * <p>Viewing the audit log is not itself an audited action (it would add a row per page turn).
 */
@RestController
@RequestMapping("/api/admin/audit-logs")
public class AdminAuditLogController extends ApiSupport {

  private final AuditLogService audit;

  public AdminAuditLogController(AuditLogService audit) {
    this.audit = audit;
  }

  @GetMapping
  AuditLogPage list(
      @RequestParam(name = "action", required = false) AuditAction action,
      @RequestParam(name = "result", required = false) AuditResult result,
      @RequestParam(name = "target", required = false) String target,
      @RequestParam(name = "page", required = false) Integer page,
      @RequestParam(name = "size", required = false) Integer size) {
    return audit.search(AuditLogQuery.of(action, result, target, page, size));
  }
}
