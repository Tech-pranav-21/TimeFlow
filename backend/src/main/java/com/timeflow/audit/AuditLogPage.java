package com.timeflow.audit;

import java.util.List;

/**
 * TIMEFLOW-FIX-30 Stage 7: one page of audit records, newest first, plus the totals the viewer
 * needs to paginate. {@code page} is zero-based.
 */
public record AuditLogPage(List<AuditLogEntry> items, int page, int size, long totalItems, int totalPages) {}
