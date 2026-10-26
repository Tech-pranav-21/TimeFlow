package com.timeflow.audit;

import java.util.Objects;
import java.util.UUID;

/**
 * TIMEFLOW-FIX-30 Stage 7: one audit event, as a caller describes it to {@link AuditLogService}.
 *
 * <p>This is deliberately the <em>only</em> thing a caller can say, and it is small on purpose:
 * <ul>
 *   <li>There is no timestamp. The time is taken from the database clock when the row is inserted,
 *       so neither a caller nor a client can choose it.</li>
 *   <li>There is no admin field. {@link AuditLogService} attaches the configured admin identity
 *       itself, so it cannot be supplied from request data.</li>
 *   <li>There is nowhere to put a password, hash, token, header, cookie or request body: the only
 *       free text is {@code details}, which controllers fill with short fixed strings.</li>
 * </ul>
 *
 * <p>As a last line of defence the free-text fields are cleaned on construction: control
 * characters (which could forge extra lines in a log) become spaces, blank becomes {@code null},
 * and the text is cut to the column length so an over-long value can never make the insert fail.
 */
public record AuditEvent(
    AuditAction action,
    AuditResult result,
    UUID targetUserId,
    String targetUserIdentifier,
    String details) {

  /** Column lengths of {@code admin_audit_logs} (see V10__admin_audit_logs.sql). */
  public static final int MAX_IDENTIFIER_LENGTH = 254;
  public static final int MAX_DETAILS_LENGTH = 500;

  public AuditEvent {
    Objects.requireNonNull(action, "action");
    Objects.requireNonNull(result, "result");
    targetUserIdentifier = clean(targetUserIdentifier, MAX_IDENTIFIER_LENGTH);
    details = clean(details, MAX_DETAILS_LENGTH);
  }

  public static AuditEvent success(AuditAction action) {
    return new AuditEvent(action, AuditResult.SUCCESS, null, null, null);
  }

  public static AuditEvent failure(AuditAction action) {
    return new AuditEvent(action, AuditResult.FAILURE, null, null, null);
  }

  /**
   * The user the action was aimed at. {@code identifier} is the user's email <em>as it is right
   * now</em>; it is copied into the record so the history stays readable after the user is gone.
   * Pass {@code null} for it when the user could not be found.
   */
  public AuditEvent withTarget(UUID userId, String identifier) {
    return new AuditEvent(action, result, userId, identifier, details);
  }

  public AuditEvent withDetails(String text) {
    return new AuditEvent(action, result, targetUserId, targetUserIdentifier, text);
  }

  static String clean(String value, int maxLength) {
    if (value == null) {
      return null;
    }
    String text = value.replaceAll("[\\p{Cntrl}\\u0085\\u2028\\u2029]", " ").strip();
    if (text.isEmpty()) {
      return null;
    }
    if (text.length() > maxLength) {
      int end = maxLength;
      // Never cut a surrogate pair in half.
      if (Character.isHighSurrogate(text.charAt(end - 1))) {
        end--;
      }
      text = text.substring(0, end).stripTrailing();
    }
    return text;
  }
}
