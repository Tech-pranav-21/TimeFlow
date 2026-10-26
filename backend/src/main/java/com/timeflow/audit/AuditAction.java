package com.timeflow.audit;

/**
 * TIMEFLOW-FIX-30 Stage 7: the administrative actions that are recorded in the audit log.
 *
 * <p>The enum constant name is the one and only stored/serialised representation (column
 * {@code admin_audit_logs.action}, the {@code action} field of the API, the {@code action} filter
 * parameter) - there is no second spelling for any operation. {@code USER_*} actions describe an
 * administrator acting on a user; the two {@code ADMIN_LOGIN_*} actions have no target user; {@code DEMO_*}
 * (Stage 8) describe an administrator managing public demo sessions; {@code ADMIN_SETTINGS_UPDATED} (Stage 10) has no
 * target user either.
 */
public enum AuditAction {
  ADMIN_LOGIN_SUCCESS,
  ADMIN_LOGIN_FAILURE,
  USER_BANNED,
  USER_UNBANNED,
  USER_DISABLED,
  USER_ENABLED,
  USER_DELETED,
  USER_ACTIVITY_VIEWED,
  // TIMEFLOW-FIX-30 Stage 8: Admin Demo Management. No "viewed" action: listing demo sessions is a
  // list view like the Users list and the Dashboard, which are not audited either (a row per Refresh
  // would drown the log); only state-changing actions are recorded.
  DEMO_SESSION_TERMINATED,
  DEMO_SESSIONS_CLEANED,
  // TIMEFLOW-FIX-30 Stage 10: Admin Settings. Only changing settings is recorded (SUCCESS once saved, FAILURE when an
  // update was refused or could not be saved); viewing them is a read-only view like the other admin pages and is
  // not audited. No target user: the action is about the application, not about a user.
  ADMIN_SETTINGS_UPDATED
}
