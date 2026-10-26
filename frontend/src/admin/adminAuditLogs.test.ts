import { test } from 'node:test';
import assert from 'node:assert/strict';
import type { AuditLogPage } from './adminApi.js';
import {
  AUDIT_ACTIONS,
  AUDIT_PAGE_SIZE,
  AUDIT_RESULTS,
  INITIAL_AUDIT_VIEW,
  NO_AUDIT_FILTERS,
  auditEmptyMessage,
  auditLogQueryString,
  auditPageSummary,
  auditResultTone,
  auditTargetLabel,
  canGoToNextPage,
  canGoToPreviousPage,
  formatAuditTimestamp,
  hasActiveAuditFilters,
  isAuditAction,
  isAuditResult,
  loadingView,
  queryForFilters,
} from './adminAuditLogs.js';

/**
 * TIMEFLOW-FIX-30 Stage 7: the pure logic behind the Audit Logs page - filter model, query string, paging
 * helpers and wording - tested without a DOM, like adminDashboard.test.ts and adminUserActivity.test.ts.
 */

const page = (over: Partial<AuditLogPage> = {}): AuditLogPage => ({ items: [], page: 0, size: 25, totalItems: 0, totalPages: 0, ...over });

// ---- the action / result vocabularies -----------------------------------------------------------

test('the filter lists every action the backend records, exactly once, under its exact name', () => {
  assert.deepEqual([...AUDIT_ACTIONS], [
    'ADMIN_LOGIN_SUCCESS',
    'ADMIN_LOGIN_FAILURE',
    'USER_BANNED',
    'USER_UNBANNED',
    'USER_DISABLED',
    'USER_ENABLED',
    'USER_DELETED',
    'USER_ACTIVITY_VIEWED',
    // Stage 8: Admin Demo Management
    'DEMO_SESSION_TERMINATED',
    'DEMO_SESSIONS_CLEANED',
    // Stage 10: Admin Settings
    'ADMIN_SETTINGS_UPDATED',
  ]);
  assert.equal(new Set(AUDIT_ACTIONS).size, AUDIT_ACTIONS.length);
  assert.deepEqual([...AUDIT_RESULTS], ['SUCCESS', 'FAILURE']);
});

test('isAuditAction / isAuditResult accept only the exact backend values', () => {
  assert.equal(isAuditAction('USER_BANNED'), true);
  assert.equal(isAuditAction('user_banned'), false);
  assert.equal(isAuditAction(''), false);
  assert.equal(isAuditAction('USER_BANNED '), false);
  assert.equal(isAuditResult('FAILURE'), true);
  assert.equal(isAuditResult('failure'), false);
  assert.equal(isAuditResult('MAYBE'), false);
});

// ---- filters ------------------------------------------------------------------------------------

test('no filters set means no active filters', () => {
  assert.equal(hasActiveAuditFilters(NO_AUDIT_FILTERS), false);
  assert.equal(hasActiveAuditFilters({ action: '', result: '', target: '   ' }), false, 'a blank search is not a filter');
});

test('any one filter makes the set active', () => {
  assert.equal(hasActiveAuditFilters({ action: 'USER_BANNED', result: '', target: '' }), true);
  assert.equal(hasActiveAuditFilters({ action: '', result: 'FAILURE', target: '' }), true);
  assert.equal(hasActiveAuditFilters({ action: '', result: '', target: 'bob' }), true);
});

test('the page size is 25, the backend default', () => {
  assert.equal(AUDIT_PAGE_SIZE, 25);
});

test('queryForFilters carries only the filters that are set, and trims the search text', () => {
  assert.deepEqual(queryForFilters(NO_AUDIT_FILTERS, 0), { page: 0, size: 25 });
  assert.deepEqual(queryForFilters({ action: 'USER_DELETED', result: '', target: '' }, 2), { page: 2, size: 25, action: 'USER_DELETED' });
  assert.deepEqual(queryForFilters({ action: '', result: 'FAILURE', target: '  bob@example.com ' }, 0, 10), {
    page: 0,
    size: 10,
    result: 'FAILURE',
    target: 'bob@example.com',
  });
  assert.deepEqual(queryForFilters({ action: '', result: '', target: '   ' }, 0), { page: 0, size: 25 });
});

// ---- query string -------------------------------------------------------------------------------

test('an empty query has no query string', () => {
  assert.equal(auditLogQueryString({}), '');
});

test('page and size are sent, including page 0', () => {
  assert.equal(auditLogQueryString({ page: 0, size: 25 }), '?page=0&size=25');
});

test('every filter is sent under the backend parameter name', () => {
  assert.equal(
    auditLogQueryString({ page: 3, size: 25, action: 'USER_BANNED', result: 'FAILURE', target: 'alice' }),
    '?page=3&size=25&action=USER_BANNED&result=FAILURE&target=alice'
  );
});

test('the search text is URL-encoded so it cannot add or change a parameter', () => {
  const qs = auditLogQueryString({ page: 0, target: 'a&action=USER_DELETED #x%=é' });
  assert.equal(qs, '?page=0&target=a%26action%3DUSER_DELETED%20%23x%25%3D%C3%A9');
  assert.equal(new URLSearchParams(qs).get('target'), 'a&action=USER_DELETED #x%=é');
  assert.equal(new URLSearchParams(qs).get('action'), null);
});

test('a blank or whitespace-only search is left out', () => {
  assert.equal(auditLogQueryString({ page: 0, target: '' }), '?page=0');
  assert.equal(auditLogQueryString({ page: 0, target: '   ' }), '?page=0');
});

test('a user id is sent as ordinary search text', () => {
  const id = '123e4567-e89b-12d3-a456-426614174000';
  assert.equal(auditLogQueryString({ target: id }), `?target=${id}`);
});

// ---- view state ---------------------------------------------------------------------------------

test('the page starts in the loading state with nothing to show', () => {
  assert.deepEqual(INITIAL_AUDIT_VIEW, { status: 'loading', previous: null });
});

test('loading after a ready page keeps that page on screen to be dimmed', () => {
  const data = page({ totalItems: 3 });
  assert.deepEqual(loadingView({ status: 'ready', data }), { status: 'loading', previous: data });
});

test('loading again while already loading keeps the same previous page', () => {
  const view = { status: 'loading' as const, previous: page({ totalItems: 2 }) };
  assert.equal(loadingView(view), view);
});

test('loading after an error shows nothing stale', () => {
  assert.deepEqual(loadingView({ status: 'error', message: 'boom' }), { status: 'loading', previous: null });
});

// ---- paging helpers -----------------------------------------------------------------------------

test('the first page cannot go back, a later one can', () => {
  assert.equal(canGoToPreviousPage(page({ page: 0, totalPages: 3 })), false);
  assert.equal(canGoToPreviousPage(page({ page: 1, totalPages: 3 })), true);
});

test('the last page cannot go forward, an earlier one can', () => {
  assert.equal(canGoToNextPage(page({ page: 0, totalPages: 3 })), true);
  assert.equal(canGoToNextPage(page({ page: 1, totalPages: 3 })), true);
  assert.equal(canGoToNextPage(page({ page: 2, totalPages: 3 })), false);
});

test('an empty result can go nowhere', () => {
  assert.equal(canGoToPreviousPage(page()), false);
  assert.equal(canGoToNextPage(page()), false);
});

test('a page past the end can go back but not forward', () => {
  const past = page({ page: 7, totalPages: 1, totalItems: 5 });
  assert.equal(canGoToPreviousPage(past), true);
  assert.equal(canGoToNextPage(past), false);
});

test('auditPageSummary reads "Page X of Y - N records"', () => {
  assert.equal(auditPageSummary(page({ page: 1, totalPages: 5, totalItems: 123 })), 'Page 2 of 5 · 123 records');
  assert.equal(auditPageSummary(page({ page: 0, totalPages: 1, totalItems: 1 })), 'Page 1 of 1 · 1 record');
  assert.equal(auditPageSummary(page({ page: 0, totalPages: 400, totalItems: 10000 })), 'Page 1 of 400 · 10,000 records');
});

test('auditPageSummary says "No records" for an empty result', () => {
  assert.equal(auditPageSummary(page()), 'No records');
});

// ---- wording ------------------------------------------------------------------------------------

test('the empty state differs for filtered and unfiltered results', () => {
  const filtered = auditEmptyMessage(true);
  const unfiltered = auditEmptyMessage(false);
  assert.equal(filtered.title, 'No matching audit records');
  assert.match(filtered.hint, /clear them/i);
  assert.equal(unfiltered.title, 'No audit records yet');
  assert.notEqual(filtered.title, unfiltered.title);
});

test('a target is named by its email and id, even when the user has since been deleted', () => {
  assert.deepEqual(auditTargetLabel({ targetUser: 'bob@example.com', targetUserId: 'id-1' }), { primary: 'bob@example.com', secondary: 'ID id-1' });
});

test('a target with only an id (the user did not exist) is shown as unknown, with the id', () => {
  assert.deepEqual(auditTargetLabel({ targetUserId: 'id-2' }), { primary: 'Unknown user', secondary: 'ID id-2' });
});

test('a target with only an email shows just the email', () => {
  assert.deepEqual(auditTargetLabel({ targetUser: 'bob@example.com' }), { primary: 'bob@example.com' });
});

test('an entry with no target (admin login) shows a dash', () => {
  assert.deepEqual(auditTargetLabel({}), { primary: '—' });
});

test('result tones', () => {
  assert.equal(auditResultTone('SUCCESS'), 'success');
  assert.equal(auditResultTone('FAILURE'), 'failure');
  assert.equal(auditResultTone('SOMETHING_NEW'), 'other');
});

test('formatAuditTimestamp shows the date and the time to the second', () => {
  const text = formatAuditTimestamp('2026-10-02T19:42:11.123456Z');
  assert.match(text, /2026/);
  assert.match(text, /\d{1,2}[:.]\d{2}[:.]\d{2}/, `expected hh:mm:ss in "${text}"`);
});

test('formatAuditTimestamp returns text it cannot parse unchanged rather than "Invalid Date"', () => {
  assert.equal(formatAuditTimestamp('not a date'), 'not a date');
  assert.equal(formatAuditTimestamp(''), '');
});
