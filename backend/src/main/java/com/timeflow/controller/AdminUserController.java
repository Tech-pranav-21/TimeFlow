package com.timeflow.controller;

import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditEvent;
import com.timeflow.audit.AuditLogService;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

/**
 * TIMEFLOW-FIX-30 Stage 2: Admin User Management.
 *
 * <p>Protected entirely by the Stage 1 filter chain: every {@code /api/admin/**} route other
 * than {@code POST /api/admin/auth/login} already requires {@code ROLE_ADMIN} there
 * (AdminSecurityConfig), so this controller needs no security annotations or configuration of
 * its own - it inherits Stage 1's deny-by-default rule simply by living under {@code /api/admin}.
 * A normal user's own JWT is not accepted on that chain at all (see AdminJwtAuthenticationFilter),
 * so an authenticated normal user gets the same 401 an unauthenticated caller would.
 *
 * <p>Deletion reuses the exact mechanism {@code DataController#account} already uses for a
 * user's own self-service deletion - a single {@code users.delete(target)} - which the schema
 * (see V1__initial_timeflow_schema.sql and V6__fk_constraints_for_soft_references.sql) makes
 * safe: every user-owned table's {@code user_id} foreign key is {@code ON DELETE CASCADE}, and
 * every soft cross-reference ({@code category_id}, {@code task_id}, etc.) is
 * {@code ON DELETE SET NULL}. Deleting one user's row therefore removes exactly that user's
 * owned data, with full referential integrity preserved, and cannot affect another user's rows
 * (there is no code path here that touches any row by anything other than the target user's own
 * id) or any shared/system data (none of it references a user at all).
 *
 * <p>Ban and disable are kept mutually exclusive - applying one clears the other - so
 * {@link AppUser#effectiveStatus} is always exactly one of ACTIVE / TEMPORARILY_BANNED /
 * DISABLED, never a combination.
 *
 * <p>TIMEFLOW-FIX-30 Stage 7: every ban / unban / disable / enable / delete is recorded in the audit
 * log through {@link AuditLogService} - a SUCCESS record when it is applied, and a FAILURE record when
 * it is rejected (unknown user, the administrator account, already / not banned, already / not
 * disabled, an invalid ban duration). The records hold the action, the target user's id and email and
 * a short fixed note; no request body, password or token. Bans, unbans, disables and enables are
 * recorded in the audit service's own transaction so an audit problem can never block them. Delete is
 * different on purpose: its record is written <em>before</em> the delete, inside the same transaction,
 * so the record and the deletion commit or roll back together (see {@link AuditLogService} and
 * {@link #delete}). Malformed ids and malformed JSON bodies are rejected by Spring before this code
 * runs, name no real target, and are not audited.
 */
@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController extends ApiSupport {

  // 5 years - a generous ceiling against a fat-fingered custom duration, comfortably above the
  // longest preset (30 days), while still ruling out a nonsensical value.
  static final long MAX_BAN_MINUTES = 60L * 24 * 365 * 5;

  final UserRepository users;
  private final String adminEmail;
  private final AuditLogService audit;

  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private com.timeflow.email.EmailService emailService;

  public AdminUserController(UserRepository users, @Value("${app.admin.email:}") String adminEmail, AuditLogService audit) {
    this.users = users;
    this.adminEmail = adminEmail == null ? "" : adminEmail.trim();
    this.audit = audit;
  }

  record BanRequest(@NotNull @Min(1) @Max(MAX_BAN_MINUTES) Long minutes) {}

  @GetMapping
  public Object list(
      @RequestParam(name = "q", required = false) String q,
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "startDate", required = false) String startDate,
      @RequestParam(name = "endDate", required = false) String endDate,
      @RequestParam(name = "sortBy", required = false) String sortBy,
      @RequestParam(name = "sortDir", required = false) String sortDir,
      @RequestParam(name = "page", required = false) Integer page,
      @RequestParam(name = "size", required = false) Integer size) {
    Instant now = Instant.now();

    // Preserve exact existing method signature and mock verification if no pagination/filter parameters given
    if (status == null && startDate == null && endDate == null && sortBy == null && page == null && size == null) {
      List<AppUser> found = (q == null || q.isBlank())
          ? users.findAllByOrderByCreatedAtDesc()
          : users.findByEmailContainingIgnoreCaseOrUsernameContainingIgnoreCaseOrderByCreatedAtDesc(q.trim(), q.trim());
      return found.stream().map(u -> out(u, now)).toList();
    }

    // Advanced search, filter, sort, and pagination:
    List<AppUser> all = (q == null || q.isBlank())
        ? users.findAllByOrderByCreatedAtDesc()
        : users.findByEmailContainingIgnoreCaseOrUsernameContainingIgnoreCaseOrderByCreatedAtDesc(q.trim(), q.trim());

    // Exclude demo users from standard user management
    java.util.stream.Stream<AppUser> stream = all.stream().filter(u -> !u.isDemo);

    // Status filter
    if (status != null && !status.isBlank() && !status.equalsIgnoreCase("ALL")) {
      String filterStatus = status.trim().toUpperCase();
      if ("BLOCKED".equals(filterStatus)) {
        stream = stream.filter(u -> u.isBlocked(now));
      } else {
        stream = stream.filter(u -> filterStatus.equals(u.effectiveStatus(now)));
      }
    }

    // Date range filter on createdAt
    if (startDate != null && !startDate.isBlank()) {
      try {
        Instant start = Instant.parse(startDate.trim());
        stream = stream.filter(u -> u.createdAt != null && !u.createdAt.isBefore(start));
      } catch (Exception ignored) {}
    }
    if (endDate != null && !endDate.isBlank()) {
      try {
        Instant end = Instant.parse(endDate.trim());
        stream = stream.filter(u -> u.createdAt != null && !u.createdAt.isAfter(end));
      } catch (Exception ignored) {}
    }

    // Sorting
    java.util.Comparator<AppUser> comparator;
    if ("activity".equalsIgnoreCase(sortBy) || "lastLoginAt".equalsIgnoreCase(sortBy)) {
      comparator = java.util.Comparator.comparing((AppUser u) -> u.lastLoginAt != null ? u.lastLoginAt : Instant.EPOCH);
    } else {
      comparator = java.util.Comparator.comparing((AppUser u) -> u.createdAt != null ? u.createdAt : Instant.EPOCH);
    }
    if (!"asc".equalsIgnoreCase(sortDir)) {
      comparator = comparator.reversed();
    }
    List<AppUser> filtered = stream.sorted(comparator).toList();

    // Pagination
    int pageSize = (size != null && size > 0 && size <= 100) ? size : 20;
    int pageNum = (page != null && page >= 0) ? page : 0;
    int totalItems = filtered.size();
    int totalPages = totalItems == 0 ? 0 : (int) Math.ceil((double) totalItems / pageSize);

    int fromIndex = Math.min(pageNum * pageSize, totalItems);
    int toIndex = Math.min(fromIndex + pageSize, totalItems);
    List<Map<String, Object>> paged = filtered.subList(fromIndex, toIndex).stream().map(u -> out(u, now)).toList();

    return Map.of(
        "users", paged,
        "page", pageNum,
        "size", pageSize,
        "totalUsers", totalItems,
        "totalPages", totalPages
    );
  }

  @GetMapping("/{id}")
  Map<String, Object> get(@PathVariable UUID id) {
    AppUser target = users.findById(id).orElseThrow(() -> new NoSuchElementException("User not found"));
    return out(target, Instant.now());
  }

  @PostMapping("/{id}/ban")
  Map<String, Object> ban(@PathVariable UUID id, @RequestBody @jakarta.validation.Valid BanRequest r, BindingResult validation) {
    if (validation.hasErrors()) {
      // Same 400 "Invalid request" the framework's own validation response gave before; now also recorded.
      audit.record(AuditEvent.failure(AuditAction.USER_BANNED).withTarget(id, null).withDetails("Invalid ban duration"));
      throw new IllegalArgumentException("Invalid request");
    }
    AppUser target = find(AuditAction.USER_BANNED, id);
    Instant now = Instant.now();
    guard(AuditAction.USER_BANNED, target, () -> {
      rejectIfAdminAccount(target);
      rejectIfAlreadyBanned(target, now);
    });
    target.bannedUntil = now.plusSeconds(r.minutes() * 60);
    target.disabled = false; // ban and disable are mutually exclusive - see class doc.
    Map<String, Object> result = out(users.save(target), now);
    audit.record(AuditEvent.success(AuditAction.USER_BANNED)
        .withTarget(target.id, target.email)
        .withDetails("Temporary ban: " + describeBanDuration(r.minutes())));
    if (emailService != null) {
      emailService.sendSecurityAlertEmail(target.email, target.username, "Your TimeFlow account has been temporarily banned until " + target.bannedUntil + ".");
    }
    return result;
  }

  @PostMapping("/{id}/unban")
  Map<String, Object> unban(@PathVariable UUID id) {
    AppUser target = find(AuditAction.USER_UNBANNED, id);
    Instant now = Instant.now();
    guard(AuditAction.USER_UNBANNED, target, () -> rejectIfNotCurrentlyBanned(target, now));
    target.bannedUntil = null;
    Map<String, Object> result = out(users.save(target), now);
    audit.record(AuditEvent.success(AuditAction.USER_UNBANNED).withTarget(target.id, target.email));
    return result;
  }

  @PostMapping("/{id}/disable")
  Map<String, Object> disable(@PathVariable UUID id) {
    AppUser target = find(AuditAction.USER_DISABLED, id);
    guard(AuditAction.USER_DISABLED, target, () -> {
      rejectIfAdminAccount(target);
      rejectIfAlreadyDisabled(target);
    });
    target.disabled = true;
    target.bannedUntil = null; // ban and disable are mutually exclusive - see class doc.
    Map<String, Object> result = out(users.save(target), Instant.now());
    audit.record(AuditEvent.success(AuditAction.USER_DISABLED).withTarget(target.id, target.email));
    if (emailService != null) {
      emailService.sendSecurityAlertEmail(target.email, target.username, "Your TimeFlow account has been disabled. If you believe this is an error, please reach out via our contact page.");
    }
    return result;
  }

  @PostMapping("/{id}/enable")
  Map<String, Object> enable(@PathVariable UUID id) {
    AppUser target = find(AuditAction.USER_ENABLED, id);
    guard(AuditAction.USER_ENABLED, target, () -> rejectIfNotDisabled(target));
    target.disabled = false;
    Map<String, Object> result = out(users.save(target), Instant.now());
    audit.record(AuditEvent.success(AuditAction.USER_ENABLED).withTarget(target.id, target.email));
    return result;
  }

  @DeleteMapping("/{id}")
  @Transactional
  ResponseEntity<Void> delete(@PathVariable UUID id) {
    AppUser target = find(AuditAction.USER_DELETED, id);
    guard(AuditAction.USER_DELETED, target, () -> rejectIfAdminAccount(target));

    // Stage 7. The audit record goes in FIRST, in this same transaction (the controller's), and only
    // then is the user deleted. They therefore commit together or not at all: if writing the record
    // fails, the exception propagates and nothing is deleted (a deletion is never unrecorded); if the
    // delete fails, the record is rolled back with it (a "deleted" record never exists for a user who
    // was not deleted). The record stores the user's id and email as plain data with no foreign key,
    // so it is untouched by the delete that follows and remains afterwards.
    audit.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED).withTarget(target.id, target.email));
    try {
      users.delete(target);
      // Send the DELETE now rather than at commit, so a database failure is seen here and recorded as
      // a FAILURE (in its own transaction - this one is about to roll back, taking the SUCCESS record above with it).
      users.flush();
    } catch (RuntimeException e) {
      audit.record(AuditEvent.failure(AuditAction.USER_DELETED).withTarget(target.id, target.email).withDetails("Deletion failed"));
      throw e;
    }
    return ResponseEntity.noContent().build();
  }

  /** The target user, or - after recording a FAILURE for {@code action} - the usual 404. */
  private AppUser find(AuditAction action, UUID id) {
    Optional<AppUser> found = users.findById(id);
    if (found.isEmpty()) {
      audit.record(AuditEvent.failure(action).withTarget(id, null).withDetails("User not found"));
      throw new NoSuchElementException("User not found");
    }
    return found.get();
  }

  /**
   * Runs the business-rule checks for {@code action}; when one rejects the request (its
   * IllegalArgumentException carries a fixed, developer-written message) a FAILURE record is written
   * with that message and the exception goes on to become the usual 400.
   */
  private void guard(AuditAction action, AppUser target, Runnable rules) {
    try {
      rules.run();
    } catch (IllegalArgumentException e) {
      audit.record(AuditEvent.failure(action).withTarget(target.id, target.email).withDetails(e.getMessage()));
      throw e;
    }
  }

  /** "7 days", "1 day", "2 hours", "90 minutes": the selected ban duration, for the audit record. */
  static String describeBanDuration(long minutes) {
    if (minutes % (60 * 24) == 0) {
      long days = minutes / (60 * 24);
      return days + (days == 1 ? " day" : " days");
    }
    if (minutes % 60 == 0) {
      long hours = minutes / 60;
      return hours + (hours == 1 ? " hour" : " hours");
    }
    return minutes + (minutes == 1 ? " minute" : " minutes");
  }

  // "ADMIN ACCOUNT PROTECTION": Stage 1's administrator is a configuration-based identity
  // (AdminPrincipal), never an AppUser row, so nothing here can ever legitimately target "the
  // admin" as a user. This guard only matters for the edge case of a normal AppUser account that
  // happens to share the configured admin email - it, too, is kept out of reach of
  // ban/disable/delete, so there is no way to affect the administrator identity through this
  // controller under any circumstance.
  private void rejectIfAdminAccount(AppUser target) {
    if (!adminEmail.isEmpty() && adminEmail.equalsIgnoreCase(target.email)) {
      throw new IllegalArgumentException("The administrator account cannot be managed here.");
    }
  }

  private void rejectIfAlreadyBanned(AppUser u, Instant now) {
    if (u.bannedUntil != null && u.bannedUntil.isAfter(now)) {
      throw new IllegalArgumentException("User is already temporarily banned.");
    }
  }

  private void rejectIfNotCurrentlyBanned(AppUser u, Instant now) {
    if (u.bannedUntil == null || !u.bannedUntil.isAfter(now)) {
      throw new IllegalArgumentException("User is not currently banned.");
    }
  }

  private void rejectIfAlreadyDisabled(AppUser u) {
    if (u.disabled) {
      throw new IllegalArgumentException("User is already disabled.");
    }
  }

  private void rejectIfNotDisabled(AppUser u) {
    if (!u.disabled) {
      throw new IllegalArgumentException("User is not currently disabled.");
    }
  }

  private Map<String, Object> out(AppUser u, Instant now) {
    return m(
        "id", id(u.id),
        "email", u.email,
        "username", u.username,
        "createdAt", iso(u.createdAt),
        "lastLoginAt", iso(u.lastLoginAt),
        "status", u.effectiveStatus(now),
        "bannedUntil", iso(u.bannedUntil),
        "emailVerified", u.emailVerified
    );
  }
}
