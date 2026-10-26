import { test } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToString } from 'react-dom/server';
import type { AuditLogEntry, AuditLogPage } from './adminApi.js';
import { AdminAuthProvider } from './AdminAuthContext.js';
import { AdminAuditLogsPage, AdminAuditLogsView, type AdminAuditLogsViewProps } from './AdminAuditLogsPage.js';
import { AdminHeader } from './AdminHeader.js';
import { AUDIT_ACTIONS, NO_AUDIT_FILTERS, type AuditFilters, type AuditLogsView } from './adminAuditLogs.js';

/**
 * TIMEFLOW-FIX-30 Stage 7: render tests for the Audit Logs view and the Audit Logs navigation item.
 *
 * Same approach as adminUserActivityView.test.ts: the project has no DOM / React testing library, and Stage 7
 * adds none. The real components are rendered to HTML with react-dom/server and the assertions are on what an
 * administrator would see; handler wiring is checked on the element tree the (hook-free) view returns. What
 * this cannot do is run effects or dispatch real browser events: the live fetch -> state -> re-render cycle of
 * AdminAuditLogsPage is covered by its parts (adminAuditLogsApi.test.ts, adminAuditLogs.test.ts) and was
 * additionally exercised in a scratch jsdom session described in STAGE7_REPORT.md.
 */

const ID_A = '123e4567-e89b-12d3-a456-426614174000';
const ID_B = '99999999-8888-7777-6666-555555555555';

const entry = (over: Partial<AuditLogEntry> = {}): AuditLogEntry => ({
  id: '00000000-0000-0000-0000-000000000001',
  timestamp: '2026-10-02T19:42:11.123456Z',
  action: 'USER_BANNED',
  result: 'SUCCESS',
  admin: 'admin@example.com',
  targetUserId: ID_A,
  targetUser: 'user@example.com',
  details: 'Temporary ban: 7 days',
  ...over,
});

const pageOf = (items: AuditLogEntry[], over: Partial<AuditLogPage> = {}): AuditLogPage => ({
  items,
  page: 0,
  size: 25,
  totalItems: items.length,
  totalPages: items.length ? 1 : 0,
  ...over,
});

const noop = () => {};
const props = (view: AuditLogsView, over: Partial<AdminAuditLogsViewProps> = {}): AdminAuditLogsViewProps => ({
  view,
  filters: NO_AUDIT_FILTERS,
  targetDraft: '',
  onActionChange: noop,
  onResultChange: noop,
  onTargetDraftChange: noop,
  onSearch: noop,
  onClear: noop,
  onPrevious: noop,
  onNext: noop,
  onRetry: noop,
  ...over,
});

const ready = (data: AuditLogPage): AuditLogsView => ({ status: 'ready', data });
const render = (view: AuditLogsView, over: Partial<AdminAuditLogsViewProps> = {}) =>
  renderToString(React.createElement(AdminAuditLogsView, props(view, over)));

/** The <button ...>label</button> element whose label text is `label`, or undefined. */
function button(html: string, label: string): string | undefined {
  return new RegExp(`<button[^>]*>(?:(?!</button>).)*${label}(?:(?!</button>).)*</button>`, 's').exec(html)?.[0];
}
const isDisabled = (buttonHtml: string | undefined) => /\sdisabled=""/.test(buttonHtml ?? '');

// ---- records ------------------------------------------------------------------------------------

test('every field of a record is shown: timestamp, action, admin, target user, result, details', () => {
  const html = render(ready(pageOf([entry()])));

  for (const heading of ['Timestamp', 'Action', 'Admin', 'Target user', 'Result', 'Details']) {
    assert.match(html, new RegExp(`<th[^>]*scope="col"[^>]*>${heading}</th>`), `column ${heading}`);
  }
  assert.match(html, /<time datetime="2026-10-02T19:42:11\.123456Z"/i, 'machine-readable time for the full instant');
  assert.match(html, /2026/);
  assert.match(html, />USER_BANNED</);
  assert.match(html, />admin@example\.com</);
  assert.match(html, />user@example\.com</);
  assert.match(html, new RegExp(`ID ${ID_A}`));
  assert.match(html, />SUCCESS</);
  assert.match(html, />Temporary ban: 7 days</);
});

test('records appear in exactly the order the backend returned them (newest first)', () => {
  const html = render(
    ready(
      pageOf([
        entry({ id: '3', details: 'third-newest', timestamp: '2026-10-03T00:00:00Z' }),
        entry({ id: '2', details: 'second', timestamp: '2026-10-02T00:00:00Z' }),
        entry({ id: '1', details: 'oldest', timestamp: '2026-10-01T00:00:00Z' }),
      ])
    )
  );
  const positions = ['third-newest', 'second', 'oldest'].map(text => html.indexOf(text));
  assert.ok(positions.every(p => p > -1), 'all three records are rendered');
  assert.deepEqual([...positions].sort((a, b) => a - b), positions, 'in the given order');
});

test('a FAILURE result is shown as such, distinct from SUCCESS', () => {
  const html = render(ready(pageOf([entry({ result: 'FAILURE', details: 'User not found' }), entry({ id: '2' })])));
  assert.match(html, /bg-rose-500\/10[^"]*"[^>]*>FAILURE</);
  assert.match(html, /bg-emerald-500\/10[^"]*"[^>]*>SUCCESS</);
});

test('a deleted user is still named by the email and id recorded at the time', () => {
  const html = render(ready(pageOf([entry({ action: 'USER_DELETED', targetUser: 'gone@example.com', targetUserId: ID_B })])));
  assert.match(html, />gone@example\.com</);
  assert.match(html, new RegExp(`ID ${ID_B}`));
});

test('a record with no target (admin login) shows a dash, and no details shows a dash', () => {
  const html = render(
    ready(pageOf([entry({ action: 'ADMIN_LOGIN_SUCCESS', targetUser: undefined, targetUserId: undefined, details: undefined })]))
  );
  assert.match(html, />ADMIN_LOGIN_SUCCESS</);
  assert.equal((html.match(/>—</g) ?? []).length, 2, 'one dash for the target, one for the details');
});

test('a record naming a user that did not exist shows the id as an unknown user', () => {
  const html = render(ready(pageOf([entry({ result: 'FAILURE', targetUser: undefined, targetUserId: ID_B, details: 'User not found' })])));
  assert.match(html, />Unknown user</);
  assert.match(html, new RegExp(`ID ${ID_B}`));
});

test('record text is escaped, never interpreted as HTML', () => {
  const html = render(ready(pageOf([entry({ details: '<img src=x onerror=alert(1)>', targetUser: '"><script>alert(1)</script>' })])));
  assert.doesNotMatch(html, /<img src=x/);
  assert.doesNotMatch(html, /<script>alert/);
  assert.match(html, /&lt;img src=x/);
});

test('the table is announced with a caption and scoped column headers', () => {
  const html = render(ready(pageOf([entry()])));
  assert.match(html, /<caption class="sr-only">Audit log records, newest first<\/caption>/);
});

// ---- states -------------------------------------------------------------------------------------

test('loading state: a loading message and no table or pagination', () => {
  const html = render({ status: 'loading', previous: null });
  assert.match(html, /Loading audit logs\.\.\./);
  assert.match(html, /aria-busy="true"/);
  assert.doesNotMatch(html, /<table/);
  assert.doesNotMatch(html, /Previous/);
});

test('loading the next page keeps the previous page on screen, dimmed, with paging disabled', () => {
  const html = render({ status: 'loading', previous: pageOf([entry({ details: 'still visible' })], { totalPages: 3, totalItems: 60 }) });
  assert.match(html, /still visible/);
  assert.match(html, /opacity-60/);
  assert.match(html, /Loading audit logs\.\.\./);
  assert.ok(isDisabled(button(html, 'Previous')));
  assert.ok(isDisabled(button(html, 'Next')), 'cannot page while a page is loading');
});

test('error state: the message in an alert with a Try again button, and no stale table', () => {
  const html = render({ status: 'error', message: 'Failed to load audit logs' });
  assert.match(html, /role="alert"[^>]*>Failed to load audit logs</);
  assert.ok(button(html, 'Try again'));
  assert.doesNotMatch(html, /<table/);
  assert.doesNotMatch(html, /Loading audit logs/);
});

test('empty state without filters says nothing is recorded yet', () => {
  const html = render(ready(pageOf([])));
  assert.match(html, /No audit records yet/);
  assert.doesNotMatch(html, /<table/);
  assert.doesNotMatch(html, /Previous/);
});

test('empty state with filters says nothing matches and suggests clearing them', () => {
  const html = render(ready(pageOf([])), { filters: { action: 'USER_DELETED', result: '', target: '' } });
  assert.match(html, /No matching audit records/);
  assert.match(html, /clear them/i);
  assert.doesNotMatch(html, /No audit records yet/);
});

// ---- filters ------------------------------------------------------------------------------------

test('the action filter offers "All actions" and every recorded action', () => {
  const html = render(ready(pageOf([])));
  assert.match(html, /<option value="" ?[^>]*>All actions<\/option>/);
  for (const action of AUDIT_ACTIONS) {
    assert.match(html, new RegExp(`<option value="${action}"[^>]*>${action}</option>`), action);
  }
});

test('the result filter offers All results, Success and Failure', () => {
  const html = render(ready(pageOf([])));
  assert.match(html, /<option value="" ?[^>]*>All results<\/option>/);
  assert.match(html, /<option value="SUCCESS"[^>]*>Success<\/option>/);
  assert.match(html, /<option value="FAILURE"[^>]*>Failure<\/option>/);
});

test('the selects show the applied filters', () => {
  const filters: AuditFilters = { action: 'USER_DELETED', result: 'FAILURE', target: 'bob' };
  const html = render(ready(pageOf([])), { filters });
  assert.match(html, /<option value="USER_DELETED" selected="">/);
  assert.match(html, /<option value="FAILURE" selected="">/);
});

test('the target search box shows what has been typed', () => {
  const html = render(ready(pageOf([])), { targetDraft: 'bob@example.com' });
  assert.match(html, /<input[^>]*type="search"[^>]*value="bob@example\.com"/);
  assert.match(html, /placeholder="Email or user ID"/);
});

test('Clear filters is disabled with nothing to clear, and enabled once a filter or search text exists', () => {
  assert.ok(isDisabled(button(render(ready(pageOf([]))), 'Clear filters')));
  assert.ok(!isDisabled(button(render(ready(pageOf([])), { filters: { action: 'USER_BANNED', result: '', target: '' } }), 'Clear filters')));
  assert.ok(!isDisabled(button(render(ready(pageOf([])), { targetDraft: 'bob' }), 'Clear filters')));
});

// ---- pagination ---------------------------------------------------------------------------------

test('first page of several: Previous disabled, Next enabled, summary shown', () => {
  const html = render(ready(pageOf([entry()], { page: 0, totalPages: 3, totalItems: 60 })));
  assert.ok(isDisabled(button(html, 'Previous')));
  assert.ok(!isDisabled(button(html, 'Next')));
  assert.match(html, /Page 1 of 3 · 60 records/);
});

test('a middle page: both directions enabled', () => {
  const html = render(ready(pageOf([entry()], { page: 1, totalPages: 3, totalItems: 60 })));
  assert.ok(!isDisabled(button(html, 'Previous')));
  assert.ok(!isDisabled(button(html, 'Next')));
  assert.match(html, /Page 2 of 3/);
});

test('last page: Next disabled, Previous enabled', () => {
  const html = render(ready(pageOf([entry()], { page: 2, totalPages: 3, totalItems: 60 })));
  assert.ok(!isDisabled(button(html, 'Previous')));
  assert.ok(isDisabled(button(html, 'Next')));
});

test('a single page has both directions disabled', () => {
  const html = render(ready(pageOf([entry()])));
  assert.ok(isDisabled(button(html, 'Previous')));
  assert.ok(isDisabled(button(html, 'Next')));
  assert.match(html, /Page 1 of 1 · 1 record</);
});

// ---- handler wiring (on the element tree the hook-free view returns) ---------------------------

type Node = any;
/** Expands hook-free function components, so handlers inside child components can be found. */
function expand(node: Node): Node {
  return node && typeof node === 'object' && typeof node.type === 'function' ? expand(node.type(node.props)) : node;
}
function findAll(node: Node, test: (n: Node) => boolean, out: Node[] = []): Node[] {
  const n = expand(node);
  if (Array.isArray(n)) {
    n.forEach(c => findAll(c, test, out));
  } else if (n && typeof n === 'object') {
    if (test(n)) out.push(n);
    findAll(n.props?.children, test, out);
  }
  return out;
}
const tree = (over: Partial<AdminAuditLogsViewProps>, view: AuditLogsView = ready(pageOf([entry()], { page: 1, totalPages: 3, totalItems: 60 }))) =>
  AdminAuditLogsView(props(view, over));
const textOf = (n: Node): string => (typeof n === 'string' ? n : Array.isArray(n) ? n.map(textOf).join('') : n?.props ? textOf(expand(n).props?.children) : '');
const buttonLabelled = (root: Node, label: string) => findAll(root, n => n.type === 'button' && textOf(n.props.children).includes(label))[0];

test('changing the Action select reports a valid action, or "" for All actions', () => {
  const calls: string[] = [];
  const root = tree({ onActionChange: a => calls.push(a) });
  const [action] = findAll(root, n => n.type === 'select');
  action.props.onChange({ target: { value: 'USER_BANNED' } });
  action.props.onChange({ target: { value: '' } });
  action.props.onChange({ target: { value: 'NOT_AN_ACTION' } });
  assert.deepEqual(calls, ['USER_BANNED', '', '']);
});

test('changing the Result select reports a valid result, or "" for All results', () => {
  const calls: string[] = [];
  const root = tree({ onResultChange: r => calls.push(r) });
  const selects = findAll(root, n => n.type === 'select');
  selects[1].props.onChange({ target: { value: 'FAILURE' } });
  selects[1].props.onChange({ target: { value: '' } });
  selects[1].props.onChange({ target: { value: 'MAYBE' } });
  assert.deepEqual(calls, ['FAILURE', '', '']);
});

test('typing in the search box reports the text without searching', () => {
  const typed: string[] = [];
  let searches = 0;
  const root = tree({ onTargetDraftChange: t => typed.push(t), onSearch: () => void searches++ });
  const [input] = findAll(root, n => n.type === 'input');
  input.props.onChange({ target: { value: 'bo' } });
  input.props.onChange({ target: { value: 'bob' } });
  assert.deepEqual(typed, ['bo', 'bob']);
  assert.equal(searches, 0, 'a request per keystroke would be wasteful');
});

test('submitting the form (Search button or Enter) searches and does not reload the page', () => {
  let searches = 0;
  let prevented = false;
  const root = tree({ onSearch: () => void searches++ });
  const [form] = findAll(root, n => n.type === 'form');
  form.props.onSubmit({ preventDefault: () => void (prevented = true) });
  assert.equal(searches, 1);
  assert.equal(prevented, true);
});

test('Clear filters, Previous, Next and Try again call their handlers', () => {
  const calls: string[] = [];
  const handlers = {
    onClear: () => void calls.push('clear'),
    onPrevious: () => void calls.push('previous'),
    onNext: () => void calls.push('next'),
    onRetry: () => void calls.push('retry'),
  };
  const withFilter = { ...handlers, filters: { action: 'USER_BANNED', result: '', target: '' } as AuditFilters };
  const readyTree = tree(withFilter);
  buttonLabelled(readyTree, 'Clear filters').props.onClick();
  buttonLabelled(readyTree, 'Previous').props.onClick();
  buttonLabelled(readyTree, 'Next').props.onClick();
  buttonLabelled(tree(handlers, { status: 'error', message: 'x' }), 'Try again').props.onClick();
  assert.deepEqual(calls, ['clear', 'previous', 'next', 'retry']);
});

// ---- navigation ---------------------------------------------------------------------------------

const inProvider = (child: React.ReactElement) => renderToString(React.createElement(AdminAuthProvider, null, child));

test('"Audit Logs" appears in the admin navigation, linking to /admin/audit-logs', () => {
  const html = inProvider(React.createElement(AdminHeader, { title: 'Dashboard', section: 'dashboard', onNavigate: noop }));
  assert.match(html, /<a href="\/admin\/audit-logs"[^>]*>(?:(?!<\/a>).)*Audit Logs<\/a>/s);
  assert.doesNotMatch(html, /href="\/admin\/audit-logs"[^>]*aria-current/);
  // the existing items are still there
  assert.match(html, /href="\/admin"[^>]*aria-current="page"/);
  assert.match(html, /href="\/admin\/users"/);
});

test('on the Audit Logs section its navigation item is the current page and the others are not', () => {
  const html = inProvider(React.createElement(AdminHeader, { title: 'Audit Logs', section: 'audit-logs', onNavigate: noop }));
  assert.match(html, /href="\/admin\/audit-logs"[^>]*aria-current="page"/);
  assert.doesNotMatch(html, /href="\/admin"[^>]*aria-current/);
  assert.doesNotMatch(html, /href="\/admin\/users"[^>]*aria-current/);
});

test('the page itself renders inside the admin shell: header titled Audit Logs, the section current, loading first', () => {
  const html = inProvider(React.createElement(AdminAuditLogsPage, { onNavigate: noop }));
  assert.match(html, /<h1[^>]*>Audit Logs<\/h1>/);
  assert.match(html, /href="\/admin\/audit-logs"[^>]*aria-current="page"/);
  assert.match(html, /Loading audit logs\.\.\./);
  assert.match(html, /role="search"/);
});
