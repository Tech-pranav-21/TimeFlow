package com.timeflow.controller;

import com.timeflow.admin.AdminUserActivity;
import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditEvent;
import com.timeflow.audit.AuditLogService;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.LearningAreaRepository;
import com.timeflow.repository.RoadmapTopicRepository;
import com.timeflow.repository.TaskRepository;
import com.timeflow.repository.TimeRecordRepository;
import com.timeflow.repository.UserRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * TIMEFLOW-FIX-30 Stage 6: Admin User Activity &amp; Usage - {@code GET /api/admin/users/{id}/activity}.
 *
 * <p>Protected entirely by the Stage 1 filter chain, exactly like {@link AdminUserController} and
 * {@link AdminDashboardController}: every {@code /api/admin/**} route other than
 * {@code POST /api/admin/auth/login} requires {@code ROLE_ADMIN} (AdminSecurityConfig), which only
 * a valid admin JWT can grant. This controller therefore has no security annotation or
 * configuration of its own and no second authorization mechanism: no token, an invalid or expired
 * token, and a normal user's (or demo session's) own JWT are all rejected with 401 before this
 * method is reached.
 *
 * <p>Read-only with respect to the user. Viewing a user never changes the account (in particular it
 * does not touch {@code last_login_at}, a ban, or a demo session's {@code demo_last_activity_at}, so an
 * admin looking at a demo visitor does not extend its inactivity timeout). The only thing a view
 * writes is TIMEFLOW-FIX-30 Stage 7's audit record, USER_ACTIVITY_VIEWED, which is stored in the audit
 * table and never touches the viewed user's rows. A view of a user that does not exist is recorded as
 * a FAILURE.
 *
 * <p>Ownership. Every figure is computed from the requested {@code id} and nothing else (the user
 * lookup has to find that exact row first), through repository methods that filter on that id
 * ({@code user_id}, or {@code roadmap.user_id} for topics), so one user's numbers can never include
 * another's. An id that matches no user is a 404 (the usual {@link NoSuchElementException}
 * mapping); a malformed id is a 400 (Spring's path-variable conversion, as on every other
 * {@code /{id}} route).
 *
 * <p>Efficiency. Six COUNT/SUM queries plus the single user lookup - no list of users and no
 * user's rows are loaded. No migration, column or stored counter is involved; each figure is
 * computed from existing rows on every request. The rules (status, ban expiry, pending count) are in
 * {@link AdminUserActivity#of}.
 *
 * <p>Demo sessions follow the existing Stage 3 model: a demo session is an ordinary users row
 * flagged {@code is_demo}, listed in User Management and visible here (flagged in the response).
 * Once the cleanup job deletes an expired session, its id is simply "not found".
 */
@RestController
@RequestMapping("/api/admin/users")
public class AdminUserActivityController extends ApiSupport {

  private final UserRepository users;
  private final TaskRepository tasks;
  private final LearningAreaRepository learningAreas;
  private final RoadmapTopicRepository roadmapTopics;
  private final TimeRecordRepository timeRecords;
  private final AuditLogService audit;

  public AdminUserActivityController(
      UserRepository users,
      TaskRepository tasks,
      LearningAreaRepository learningAreas,
      RoadmapTopicRepository roadmapTopics,
      TimeRecordRepository timeRecords,
      AuditLogService audit) {
    this.users = users;
    this.tasks = tasks;
    this.learningAreas = learningAreas;
    this.roadmapTopics = roadmapTopics;
    this.timeRecords = timeRecords;
    this.audit = audit;
  }

  @GetMapping("/{id}/activity")
  AdminUserActivity activity(@PathVariable UUID id) {
    AppUser target = users.findById(id).orElse(null);
    if (target == null) {
      audit.record(AuditEvent.failure(AuditAction.USER_ACTIVITY_VIEWED).withTarget(id, null).withDetails("User not found"));
      throw new NoSuchElementException("User not found");
    }

    AdminUserActivity activity = AdminUserActivity.of(
        target,
        Instant.now(),
        tasks.countByUserId(id),
        tasks.countByUserIdAndStatus(id, "completed"),
        learningAreas.countByUserId(id),
        roadmapTopics.countByRoadmapUserId(id),
        timeRecords.countByUserId(id),
        timeRecords.sumActualMinutesByUserId(id));

    // Recorded only once the figures were computed, i.e. when the admin is actually about to see them.
    audit.record(AuditEvent.success(AuditAction.USER_ACTIVITY_VIEWED).withTarget(target.id, target.email));
    return activity;
  }
}
