package com.timeflow.controller;

import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditLogEntry;
import com.timeflow.audit.AuditLogPage;
import com.timeflow.audit.AuditLogQuery;
import com.timeflow.audit.AuditLogService;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.*;

/**
 * Phase 5 Module 3: User Activity & Platform Monitoring.
 *
 * Provides administrators with comprehensive platform activity information:
 * - Registration activity
 * - Login activity
 * - Account verification activity
 * - Account blocking/unblocking events
 * - Administrative actions
 *
 * Secure: Never exposes passwords, OTPs, tokens, or private user productivity content.
 */
@RestController
@RequestMapping("/api/admin/activity")
public class AdminPlatformActivityController extends ApiSupport {

  private final UserRepository users;
  private final AuditLogService audit;
  private final com.timeflow.repository.OtpVerificationRepository otpVerifications;

  @org.springframework.beans.factory.annotation.Autowired
  public AdminPlatformActivityController(
      UserRepository users,
      AuditLogService audit,
      @org.springframework.beans.factory.annotation.Autowired(required = false) com.timeflow.repository.OtpVerificationRepository otpVerifications) {
    this.users = users;
    this.audit = audit;
    this.otpVerifications = otpVerifications;
  }

  public AdminPlatformActivityController(UserRepository users, AuditLogService audit) {
    this(users, audit, null);
  }

  public record PlatformActivityItem(
      String id,
      String type,
      String category,
      String timestamp,
      String userEmail,
      String username,
      String userId,
      String result,
      String details
  ) {}

  public record PlatformActivityResponse(
      List<PlatformActivityItem> items,
      int page,
      int size,
      long totalItems,
      int totalPages
  ) {}

  @GetMapping
  public PlatformActivityResponse list(
      @RequestParam(name = "type", required = false) String type,
      @RequestParam(name = "search", required = false) String search,
      @RequestParam(name = "page", required = false, defaultValue = "0") int page,
      @RequestParam(name = "size", required = false, defaultValue = "25") int size) {

    List<PlatformActivityItem> allEvents = new ArrayList<>();

    // 1. Fetch audit log records
    AuditLogPage auditPage = audit.search(AuditLogQuery.of(null, null, search, 0, 100));
    for (AuditLogEntry entry : auditPage.items()) {
      String eventType = categorizeAuditAction(entry.action());
      String category = categorizeAction(entry.action());
      allEvents.add(new PlatformActivityItem(
          "audit-" + entry.id(),
          eventType,
          category,
          entry.timestamp(),
          entry.targetUser() != null ? entry.targetUser() : entry.admin(),
          null,
          entry.targetUserId() != null ? entry.targetUserId() : null,
          entry.result(),
          entry.details() != null ? entry.details() : formatActionLabel(entry.action())
      ));
    }

    // 2. Fetch genuine OTP verification records (email verification and password reset events)
    if (otpVerifications != null) {
      List<com.timeflow.entity.OtpVerification> verifications = (search == null || search.isBlank())
          ? otpVerifications.findTop100ByVerifiedAtIsNotNullOrderByVerifiedAtDesc()
          : otpVerifications.findTop100ByEmailContainingIgnoreCaseAndVerifiedAtIsNotNullOrderByVerifiedAtDesc(search.trim());
      for (com.timeflow.entity.OtpVerification v : verifications) {
        String eventType = (v.purpose == com.timeflow.entity.OtpVerification.Purpose.PASSWORD_RESET) ? "PASSWORD_RESET" : "VERIFICATION";
        String details = (v.purpose == com.timeflow.entity.OtpVerification.Purpose.PASSWORD_RESET)
            ? "Password reset verified via OTP: " + v.email
            : "Email verification completed via OTP: " + v.email;
        allEvents.add(new PlatformActivityItem(
            "otp-" + v.id,
            eventType,
            "Authentication",
            iso(v.verifiedAt),
            v.email,
            null,
            null,
            "SUCCESS",
            details
        ));
      }
    }

    // 3. Fetch user registration and login events
    List<AppUser> userList = (search == null || search.isBlank())
        ? users.findAllByOrderByCreatedAtDesc()
        : users.findByEmailContainingIgnoreCaseOrUsernameContainingIgnoreCaseOrderByCreatedAtDesc(search.trim(), search.trim());

    for (AppUser u : userList) {
      if (u.isDemo) continue;

      // Registration event
      if (u.createdAt != null) {
        allEvents.add(new PlatformActivityItem(
            "reg-" + u.id,
            "REGISTRATION",
            "User Lifecycle",
            iso(u.createdAt),
            u.email,
            u.username,
            u.id.toString(),
            "SUCCESS",
            "New account registered: " + u.username
        ));
      }

      // If OTP verifications repository is not injected, represent verified status using exact account creation timestamp
      if (otpVerifications == null && u.emailVerified && u.createdAt != null) {
        allEvents.add(new PlatformActivityItem(
            "verif-" + u.id,
            "VERIFICATION",
            "Authentication",
            iso(u.createdAt),
            u.email,
            u.username,
            u.id.toString(),
            "SUCCESS",
            "Email verified successfully"
        ));
      }

      // Recent login event
      if (u.lastLoginAt != null) {
        allEvents.add(new PlatformActivityItem(
            "login-" + u.id,
            "LOGIN",
            "Authentication",
            iso(u.lastLoginAt),
            u.email,
            u.username,
            u.id.toString(),
            "SUCCESS",
            "User signed in: " + u.username
        ));
      }
    }

    // Filter by type if requested
    java.util.stream.Stream<PlatformActivityItem> stream = allEvents.stream();
    if (type != null && !type.isBlank() && !type.equalsIgnoreCase("ALL")) {
      String filterType = type.trim().toUpperCase();
      stream = stream.filter(e -> filterType.equalsIgnoreCase(e.type()));
    }

    // Sort descending by timestamp
    List<PlatformActivityItem> sorted = stream
        .sorted(Comparator.comparing(PlatformActivityItem::timestamp, Comparator.nullsLast(Comparator.reverseOrder())))
        .toList();

    int pageSize = (size > 0 && size <= 100) ? size : 25;
    int pageNum = Math.max(0, page);
    int total = sorted.size();
    int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageSize);

    int from = Math.min(pageNum * pageSize, total);
    int to = Math.min(from + pageSize, total);
    List<PlatformActivityItem> paged = sorted.subList(from, to);

    return new PlatformActivityResponse(paged, pageNum, pageSize, total, totalPages);
  }

  private String categorizeAuditAction(String action) {
    if (action == null) return "ADMIN_ACTION";
    if (action.startsWith("USER_BANNED") || action.startsWith("USER_DISABLED")) return "BLOCK";
    if (action.startsWith("USER_UNBANNED") || action.startsWith("USER_ENABLED")) return "UNBLOCK";
    if (action.startsWith("ADMIN_LOGIN")) return "LOGIN";
    if (action.startsWith("DEMO_")) return "DEMO";
    return "ADMIN_ACTION";
  }

  private String categorizeAction(String action) {
    if (action == null) return "Administrative";
    if (action.startsWith("USER_")) return "User Management";
    if (action.startsWith("ADMIN_LOGIN")) return "Authentication";
    if (action.startsWith("DEMO_")) return "Demo Management";
    if (action.startsWith("ADMIN_SETTINGS")) return "Settings";
    return "Administrative";
  }

  private String formatActionLabel(String action) {
    if (action == null) return "";
    return action.replace('_', ' ').toLowerCase();
  }
}
