package com.timeflow.audit;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * TIMEFLOW-FIX-30 Stage 7: one stored audit record, exactly as {@code GET /api/admin/audit-logs}
 * returns it.
 *
 * <p>{@code action} and {@code result} are the stored text rather than the enums, so a row written
 * by a newer version of the application (a later stage may add actions) can never make the viewer
 * fail to read the page. Identifiers and the timestamp are strings (ISO-8601 UTC), the same
 * convention as every other admin response. Null fields are left out of the JSON.
 *
 * <p>There is no component for a password, hash, token or any request data: the table has no such
 * column, so there is nothing here to leak.
 *
 * @param targetUserId the id the target user had when the action happened - historical data, not a
 *                     live reference; the user may no longer exist
 * @param targetUser   the target user's email at the time of the action (not looked up again)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuditLogEntry(
    String id,
    String timestamp,
    String action,
    String result,
    String admin,
    String targetUserId,
    String targetUser,
    String details) {}
