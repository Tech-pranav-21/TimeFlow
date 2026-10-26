package com.timeflow.audit;

import java.util.regex.Pattern;

/**
 * TIMEFLOW-FIX-30 Stage 7: a validated request for one page of the audit log. All filtering and
 * paging happens in the database from this value - the application never loads the table.
 *
 * <p>Use {@link #of}: it applies the defaults and rejects values that make no sense (the
 * {@link IllegalArgumentException} message is what the client sees, as a 400, via the existing
 * {@code ApiExceptionHandler}).
 *
 * @param action filter: exactly this action, or {@code null} for all
 * @param result filter: exactly this result, or {@code null} for all
 * @param target filter: case-insensitive text contained in the target user's stored identifier
 *               (email), or - when it is a full UUID - that exact historical target user id;
 *               {@code null} for no filter
 * @param page   zero-based page number
 * @param size   records per page, 1..{@value #MAX_SIZE}
 */
public record AuditLogQuery(AuditAction action, AuditResult result, String target, int page, int size) {

  public static final int DEFAULT_SIZE = 25;
  public static final int MAX_SIZE = 100;

  private static final Pattern UUID_TEXT =
      Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  public static AuditLogQuery of(AuditAction action, AuditResult result, String target, Integer page, Integer size) {
    int p = page == null ? 0 : page;
    int s = size == null ? DEFAULT_SIZE : size;
    if (p < 0) {
      throw new IllegalArgumentException("page must not be negative");
    }
    if (s < 1 || s > MAX_SIZE) {
      throw new IllegalArgumentException("size must be between 1 and " + MAX_SIZE);
    }
    String t = target == null ? null : target.strip();
    if (t != null && t.isEmpty()) {
      t = null;
    }
    if (t != null && t.length() > AuditEvent.MAX_IDENTIFIER_LENGTH) {
      throw new IllegalArgumentException("target is too long");
    }
    return new AuditLogQuery(action, result, t, p, s);
  }

  /** True when {@link #target()} is a complete, canonical UUID (so it may name a historical user id). */
  public boolean targetIsUserId() {
    return target != null && UUID_TEXT.matcher(target).matches();
  }
}
