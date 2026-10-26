import type { AuditAction, AuditLogEntry, AuditLogPage, AuditLogQuery, AuditResult } from './adminApi.js';

/**
 * TIMEFLOW-FIX-30 Stage 7: the pure, React-free logic behind the Admin Audit Logs page - the filter model,
 * the query string, the page/empty/target wording and the view-state shape. Kept out of the component (the
 * same split as adminDashboard.ts / adminUserActivity.ts) so every rule is unit tested without a DOM.
 *
 * Nothing here filters or pages records: the backend does both (database-side). This module only describes
 * what to ask for and how to label what comes back.
 */

/** Every action the backend records, in the order the filter lists them. Mirrors the backend's AuditAction. */
export const AUDIT_ACTIONS: readonly AuditAction[] = [
  'ADMIN_LOGIN_SUCCESS',
  'ADMIN_LOGIN_FAILURE',
  'USER_BANNED',
  'USER_UNBANNED',
  'USER_DISABLED',
  'USER_ENABLED',
  'USER_DELETED',
  'USER_ACTIVITY_VIEWED',
  'DEMO_SESSION_TERMINATED',
  'DEMO_SESSIONS_CLEANED',
  'ADMIN_SETTINGS_UPDATED',
];

export const AUDIT_RESULTS: readonly AuditResult[] = ['SUCCESS', 'FAILURE'];

/** Records per page. The backend's default is the same number; its maximum is 100. */
export const AUDIT_PAGE_SIZE = 25;

export function isAuditAction(value: string): value is AuditAction {
  return (AUDIT_ACTIONS as readonly string[]).includes(value);
}

export function isAuditResult(value: string): value is AuditResult {
  return (AUDIT_RESULTS as readonly string[]).includes(value);
}

/** The filters as the controls hold them; '' means "no filter" (the "All ..." option / empty search box). */
export interface AuditFilters {
  action: AuditAction | '';
  result: AuditResult | '';
  target: string;
}

export const NO_AUDIT_FILTERS: AuditFilters = { action: '', result: '', target: '' };

export function hasActiveAuditFilters(filters: AuditFilters): boolean {
  return filters.action !== '' || filters.result !== '' || filters.target.trim() !== '';
}

/** The request for one page under these filters. Blank filters are left out entirely. */
export function queryForFilters(filters: AuditFilters, page: number, size: number = AUDIT_PAGE_SIZE): AuditLogQuery {
  const target = filters.target.trim();
  return {
    page,
    size,
    ...(filters.action ? { action: filters.action } : {}),
    ...(filters.result ? { result: filters.result } : {}),
    ...(target ? { target } : {}),
  };
}

/**
 * The query string for GET /api/admin/audit-logs, "" when nothing is set. Values are URL-encoded, so a
 * search containing &, =, #, %, spaces or non-ASCII text can never add or alter a parameter.
 */
export function auditLogQueryString(query: AuditLogQuery): string {
  const params: string[] = [];
  const add = (name: string, value: string | number | undefined) => {
    if (value === undefined || value === '') return;
    params.push(`${name}=${encodeURIComponent(String(value))}`);
  };
  add('page', query.page);
  add('size', query.size);
  add('action', query.action);
  add('result', query.result);
  const target = query.target?.trim();
  add('target', target ? target : undefined);
  return params.length ? `?${params.join('&')}` : '';
}

/**
 * What the page is showing. 'loading' remembers the previous page so the table can stay on screen (dimmed)
 * while the next one loads instead of collapsing; 'error' keeps nothing stale on screen.
 */
export type AuditLogsView =
  | { status: 'loading'; previous: AuditLogPage | null }
  | { status: 'ready'; data: AuditLogPage }
  | { status: 'error'; message: string };

export const INITIAL_AUDIT_VIEW: AuditLogsView = { status: 'loading', previous: null };

export function loadingView(current: AuditLogsView): AuditLogsView {
  if (current.status === 'ready') return { status: 'loading', previous: current.data };
  if (current.status === 'loading') return current;
  return { status: 'loading', previous: null };
}

export function canGoToPreviousPage(page: AuditLogPage): boolean {
  return page.page > 0;
}

export function canGoToNextPage(page: AuditLogPage): boolean {
  return page.page + 1 < page.totalPages;
}

/** "Page 2 of 5 · 123 records" - or "No records" when there are none. */
export function auditPageSummary(page: AuditLogPage): string {
  if (page.totalItems === 0) return 'No records';
  const records = `${page.totalItems.toLocaleString('en-US')} ${page.totalItems === 1 ? 'record' : 'records'}`;
  return `Page ${page.page + 1} of ${Math.max(page.totalPages, 1)} · ${records}`;
}

/** Wording for an empty result: with filters it says nothing matched; without, that nothing is recorded yet. */
export function auditEmptyMessage(filtered: boolean): { title: string; hint: string } {
  return filtered
    ? { title: 'No matching audit records', hint: 'Nothing matches these filters. Try different ones, or clear them.' }
    : { title: 'No audit records yet', hint: 'Administrative actions will appear here as they happen.' };
}

/**
 * How a record names its target user. The email and id are the values from when the action happened, so a
 * deleted user is still named. A record can carry an id without an email (the action named a user that
 * did not exist), or neither (the admin-login events).
 */
export function auditTargetLabel(entry: Pick<AuditLogEntry, 'targetUser' | 'targetUserId'>): { primary: string; secondary?: string } {
  if (entry.targetUser && entry.targetUserId) return { primary: entry.targetUser, secondary: `ID ${entry.targetUserId}` };
  if (entry.targetUser) return { primary: entry.targetUser };
  if (entry.targetUserId) return { primary: 'Unknown user', secondary: `ID ${entry.targetUserId}` };
  return { primary: '—' };
}

export type AuditResultTone = 'success' | 'failure' | 'other';

export function auditResultTone(result: string): AuditResultTone {
  if (result === 'SUCCESS') return 'success';
  if (result === 'FAILURE') return 'failure';
  return 'other';
}

/** Date and time to the second (several records often share a minute), or the raw text if it is not a date. */
export function formatAuditTimestamp(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return date.toLocaleString(undefined, {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}
