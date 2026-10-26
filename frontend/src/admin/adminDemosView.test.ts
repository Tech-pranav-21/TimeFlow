import { test } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToString } from 'react-dom/server';
import type { AdminDemoSession, AdminDemoSessions } from './adminApi.js';
import { AdminAuthProvider } from './AdminAuthContext.js';
import { AdminDashboardView } from './AdminDashboardPage.js';
import { AdminDemosPage, AdminDemosView, type AdminDemosViewProps } from './AdminDemosPage.js';
import { AdminHeader } from './AdminHeader.js';
import type { DemoFeedback, DemosView } from './adminDemos.js';

/**
 * TIMEFLOW-FIX-30 Stage 8: render tests for the Demo Management view and its navigation. Same approach as
 * adminAuditLogsView.test.ts: the real components are rendered to HTML with react-dom/server and the assertions are on
 * what an administrator would see; handler wiring is checked on the element tree of the (hook-free) view. Effects and
 * real events cannot run here - the live fetch -> state -> re-render cycle is exercised in a scratch jsdom session
 * described in STAGE8_REPORT.md.
 */

const ID_A = '123e4567-e89b-12d3-a456-426614174000';
const ID_B = '99999999-8888-7777-6666-555555555555';

const session = (over: Partial<AdminDemoSession> = {}): AdminDemoSession => ({
  id: ID_A,
  createdAt: '2026-10-06T12:00:00Z',
  lastActivityAt: '2026-10-06T12:10:00Z',
  maxLifetimeExpiresAt: '2026-10-06T14:00:00Z',
  expiresAt: '2026-10-06T12:40:00Z',
  remainingSeconds: 1500,
  status: 'ACTIVE',
  ...over,
});

const dataOf = (sessions: AdminDemoSession[], over: Partial<AdminDemoSessions> = {}): AdminDemoSessions => {
  const expired = sessions.filter(s => s.status === 'EXPIRED').length;
  const soon = sessions.filter(s => s.status === 'EXPIRING_SOON').length;
  return {
    summary: { total: sessions.length, active: sessions.length - expired, expiringSoon: soon, expired },
    sessions,
    truncated: false,
    ...over,
  };
};

const noop = () => {};
const props = (view: DemosView, over: Partial<AdminDemosViewProps> = {}): AdminDemosViewProps => ({
  view,
  pending: null,
  busy: false,
  feedback: null,
  onRefresh: noop,
  onRequestTerminate: noop,
  onRequestCleanup: noop,
  onConfirm: noop,
  onCancel: noop,
  onDismissFeedback: noop,
  ...over,
});

const ready = (data: AdminDemoSessions): DemosView => ({ status: 'ready', data, loadedAt: Date.UTC(2026, 9, 6, 12, 15, 0) });
const render = (view: DemosView, over: Partial<AdminDemosViewProps> = {}) => renderToString(React.createElement(AdminDemosView, props(view, over)));

function button(html: string, label: string): string | undefined {
  return new RegExp(`<button[^>]*>(?:(?!</button>).)*${label}(?:(?!</button>).)*</button>`, 's').exec(html)?.[0];
}
const isDisabled = (buttonHtml: string | undefined) => /\sdisabled=""/.test(buttonHtml ?? '');

// ---- the session list ---------------------------------------------------------------------------

test('every column of a session is shown: session, status, started, last activity, expiry, time left, action', () => {
  const html = render(ready(dataOf([session()])));

  for (const heading of ['Session', 'Status', 'Started', 'Last activity', 'Expires', 'Time left \\(at refresh\\)']) {
    assert.match(html, new RegExp(`<th[^>]*scope="col"[^>]*>${heading}</th>`), `column ${heading}`);
  }
  assert.match(html, />123e4567</);
  assert.match(html, new RegExp(`title="${ID_A}"`), 'the full id is in a tooltip');
  assert.match(html, />Active</);
  assert.match(html, /Max lifetime:/);
  assert.match(html, />25 min 00 s</);
  assert.match(html, /2026/);
  assert.ok(button(html, 'End session'));
});

test('statuses are labelled and styled distinctly', () => {
  const html = render(ready(dataOf([
    session({ id: ID_A, status: 'ACTIVE' }),
    session({ id: ID_B, status: 'EXPIRING_SOON', remainingSeconds: 120 }),
    session({ id: '00000000-0000-0000-0000-000000000003', status: 'EXPIRED', remainingSeconds: 0 }),
  ])));

  assert.match(html, /bg-emerald-500\/10[^"]*"[^>]*>Active</);
  assert.match(html, /bg-amber-500\/10[^"]*"[^>]*>Expiring soon</);
  assert.match(html, /bg-slate-800 text-slate-400[^"]*"[^>]*>Expired</);
  assert.match(html, />2 min 00 s</);
});

test('an expired session reads "Expired" for its time left, not "0 s"', () => {
  const html = render(ready(dataOf([session({ status: 'EXPIRED', remainingSeconds: 0 })])));
  assert.match(html, /<td[^>]*>Expired<\/td>/);
});

test('sessions appear in exactly the order the backend returned them', () => {
  const html = render(ready(dataOf([session({ id: ID_B }), session({ id: ID_A })])));
  assert.ok(html.indexOf('99999999') > -1 && html.indexOf('99999999') < html.indexOf('123e4567'));
});

test('session data is escaped, never interpreted as HTML', () => {
  const html = render(ready(dataOf([session({ id: '<img src=x onerror=alert(1)>' })])));
  assert.doesNotMatch(html, /<img src=x/);
  assert.match(html, /&lt;img src=x/);
});

test('no email, username, token or hash is rendered, because none exists in the data', () => {
  const html = render(ready(dataOf([session()]))).toLowerCase();
  for (const word of ['password', 'hash', 'token', 'jwt', 'secret', 'cookie', '@timeflow.demo', 'username']) {
    assert.ok(!html.includes(word), `page mentions ${word}`);
  }
});

// ---- summary ------------------------------------------------------------------------------------

test('the summary shows the three counts with their labels', () => {
  const html = render(ready({ summary: { total: 6, active: 4, expiringSoon: 1, expired: 2 }, sessions: [session()], truncated: false }));
  assert.match(html, />Active<\/div><div[^>]*>4</);
  assert.match(html, />Expiring soon<\/div><div[^>]*>1</);
  assert.match(html, />Awaiting cleanup<\/div><div[^>]*>2</);
});

test('a capped list explains that the counts include every session', () => {
  const html = render(ready(dataOf([session()], { truncated: true, summary: { total: 205, active: 205, expiringSoon: 0, expired: 0 } })));
  assert.match(html, /Showing the newest 1 of 205/);
});

test('the time of the last refresh is shown', () => {
  assert.match(render(ready(dataOf([session()]))), /Updated \d{1,2}[:.]\d{2}[:.]\d{2}/);
});

// ---- states -------------------------------------------------------------------------------------

test('loading state: a loading message and no table', () => {
  const html = render({ status: 'loading', previous: null });
  assert.match(html, /Loading demo sessions\.\.\./);
  assert.match(html, /aria-busy="true"/);
  assert.doesNotMatch(html, /<table/);
});

test('refreshing keeps the previous list on screen, dimmed, with actions disabled', () => {
  const html = render({ status: 'loading', previous: { data: dataOf([session()]), loadedAt: 1 } });
  assert.match(html, /123e4567/);
  assert.match(html, /opacity-60/);
  assert.ok(isDisabled(button(html, 'End session')), 'cannot act on stale rows while refreshing');
  assert.ok(isDisabled(button(html, 'Refresh')));
});

test('error state: the message in an alert with Try again, and no stale table', () => {
  const html = render({ status: 'error', message: 'Failed to load demo sessions' });
  assert.match(html, /role="alert"[^>]*>Failed to load demo sessions</);
  assert.ok(button(html, 'Try again'));
  assert.doesNotMatch(html, /<table/);
});

test('empty state explains that visitors appear here, with no table', () => {
  const html = render(ready(dataOf([])));
  assert.match(html, /No demo sessions/);
  assert.match(html, /Try Demo/);
  assert.doesNotMatch(html, /<table/);
});

// ---- controls -----------------------------------------------------------------------------------

test('Refresh is enabled when idle and disabled while loading or while an action runs', () => {
  assert.ok(!isDisabled(button(render(ready(dataOf([session()]))), 'Refresh')));
  assert.ok(isDisabled(button(render({ status: 'loading', previous: null }), 'Refresh')));
  assert.ok(isDisabled(button(render(ready(dataOf([session()])), { busy: true }), 'Refresh')));
});

test('Clean up expired is disabled when nothing is expired, and enabled when something is', () => {
  assert.ok(isDisabled(button(render(ready(dataOf([session()]))), 'Clean up expired')));
  assert.ok(isDisabled(button(render(ready(dataOf([]))), 'Clean up expired')));
  assert.ok(!isDisabled(button(render(ready(dataOf([session(), session({ id: ID_B, status: 'EXPIRED', remainingSeconds: 0 })]))), 'Clean up expired')));
});

test('every End session button is disabled while an action is in flight', () => {
  const html = render(ready(dataOf([session(), session({ id: ID_B })])), { busy: true });
  assert.equal((html.match(/>End session</g) ?? []).length, 2);
  assert.equal((html.match(/<button[^>]*disabled=""[^>]*>End session/g) ?? []).length, 2);
});

// ---- confirmation and feedback ------------------------------------------------------------------

test('ending a session shows a confirmation naming it, with Cancel and a confirm button', () => {
  const html = render(ready(dataOf([session()])), { pending: { kind: 'terminate', id: ID_A } });
  assert.match(html, /End this demo session\?/);
  assert.match(html, /demo session 123e4567 immediately/);
  assert.ok(button(html, 'Cancel'));
});

test('cleanup shows a confirmation with the number to be removed', () => {
  const html = render(ready(dataOf([session({ status: 'EXPIRED', remainingSeconds: 0 })])), { pending: { kind: 'cleanup', expired: 1 } });
  assert.match(html, /Clean up expired demo sessions\?/);
  assert.match(html, /removes the 1 expired demo session now/);
});

test('no confirmation is shown until an action is requested', () => {
  const html = render(ready(dataOf([session()])));
  assert.doesNotMatch(html, /End this demo session\?/);
  assert.doesNotMatch(html, /Cancel/);
});

test('while an action runs the confirm button reads Working and both buttons are disabled', () => {
  const html = render(ready(dataOf([session()])), { pending: { kind: 'terminate', id: ID_A }, busy: true });
  assert.match(html, /Working\.\.\./);
  assert.ok(isDisabled(button(html, 'Cancel')));
  assert.ok(isDisabled(button(html, 'Working')));
});

test('success feedback is a polite status; error feedback is an alert; both can be dismissed', () => {
  const ok: DemoFeedback = { kind: 'success', message: 'Demo session 123e4567 ended.' };
  const bad: DemoFeedback = { kind: 'error', message: 'That demo session no longer exists.' };
  const okHtml = render(ready(dataOf([session()])), { feedback: ok });
  const badHtml = render(ready(dataOf([session()])), { feedback: bad });
  assert.match(okHtml, /role="status"[^>]*>(?:(?!<\/div>).)*Demo session 123e4567 ended\./s);
  assert.match(okHtml, /bg-emerald-500\/10/);
  assert.match(badHtml, /role="alert"[^>]*>(?:(?!<\/div>).)*no longer exists/s);
  assert.match(badHtml, /bg-rose-500\/10/);
  assert.match(okHtml, /aria-label="Dismiss message"/);
});

// ---- handler wiring (on the element tree the hook-free view returns) ---------------------------

type Node = any;
function expand(node: Node): Node {
  return node && typeof node === 'object' && typeof node.type === 'function' ? expand(node.type(node.props)) : node;
}
function findAll(node: Node, test: (n: Node) => boolean, out: Node[] = []): Node[] {
  const n = expand(node);
  if (Array.isArray(n)) n.forEach(c => findAll(c, test, out));
  else if (n && typeof n === 'object') {
    if (test(n)) out.push(n);
    findAll(n.props?.children, test, out);
  }
  return out;
}
const textOf = (n: Node): string => (typeof n === 'string' ? n : Array.isArray(n) ? n.map(textOf).join('') : n?.props ? textOf(expand(n).props?.children) : '');
const tree = (over: Partial<AdminDemosViewProps>, view: DemosView = ready(dataOf([session(), session({ id: ID_B, status: 'EXPIRED', remainingSeconds: 0 })]))) =>
  AdminDemosView(props(view, over));
const buttonLabelled = (root: Node, label: string) => findAll(root, n => n.type === 'button' && textOf(n.props.children).includes(label))[0];

test('Refresh and Try again call onRefresh', () => {
  const calls: string[] = [];
  buttonLabelled(tree({ onRefresh: () => void calls.push('refresh') }), 'Refresh').props.onClick();
  buttonLabelled(tree({ onRefresh: () => void calls.push('retry') }, { status: 'error', message: 'x' }), 'Try again').props.onClick();
  assert.deepEqual(calls, ['refresh', 'retry']);
});

test('End session asks to terminate THAT session - by its full id', () => {
  const asked: string[] = [];
  const root = tree({ onRequestTerminate: id => void asked.push(id) });
  const ends = findAll(root, n => n.type === 'button' && textOf(n.props.children) === 'End session');
  assert.equal(ends.length, 2);
  ends[0].props.onClick();
  ends[1].props.onClick();
  assert.deepEqual(asked, [ID_A, ID_B]);
});

test('Clean up expired asks for cleanup', () => {
  let asked = 0;
  buttonLabelled(tree({ onRequestCleanup: () => void asked++ }), 'Clean up expired').props.onClick();
  assert.equal(asked, 1);
});

test('the confirmation reports confirm and cancel to their own handlers', () => {
  const calls: string[] = [];
  const root = tree({ pending: { kind: 'terminate', id: ID_A }, onConfirm: () => void calls.push('confirm'), onCancel: () => void calls.push('cancel') });
  const modalButtons = findAll(root, n => n.type === 'button' && ['Cancel'].includes(textOf(n.props.children)));
  modalButtons[0].props.onClick();
  const confirmButtons = findAll(root, n => n.type === 'button' && textOf(n.props.children) === 'End session' && n.props.className?.includes('flex-1'));
  confirmButtons[0].props.onClick();
  assert.deepEqual(calls, ['cancel', 'confirm']);
});

test('dismissing feedback calls its handler', () => {
  let dismissed = 0;
  const root = tree({ feedback: { kind: 'success', message: 'x' }, onDismissFeedback: () => void dismissed++ });
  findAll(root, n => n.type === 'button' && n.props['aria-label'] === 'Dismiss message')[0].props.onClick();
  assert.equal(dismissed, 1);
});

// ---- navigation and dashboard -------------------------------------------------------------------

const inProvider = (child: React.ReactElement) => renderToString(React.createElement(AdminAuthProvider, null, child));

test('"Demos" appears in the admin navigation between Users and Audit Logs', () => {
  const html = inProvider(React.createElement(AdminHeader, { title: 'Dashboard', section: 'dashboard', onNavigate: noop }));
  assert.match(html, /<a href="\/admin\/demos"[^>]*>(?:(?!<\/a>).)*Demos<\/a>/s);
  assert.ok(html.indexOf('/admin/users') < html.indexOf('/admin/demos') && html.indexOf('/admin/demos') < html.indexOf('/admin/audit-logs'));
  assert.match(html, /href="\/admin"[^>]*aria-current="page"/, 'the existing items are still there');
  assert.match(html, /href="\/admin\/audit-logs"/);
});

test('on the Demos section its item is the current page and the others are not', () => {
  const html = inProvider(React.createElement(AdminHeader, { title: 'Demo Sessions', section: 'demos', onNavigate: noop }));
  assert.match(html, /href="\/admin\/demos"[^>]*aria-current="page"/);
  assert.doesNotMatch(html, /href="\/admin"[^>]*aria-current/);
  assert.doesNotMatch(html, /href="\/admin\/audit-logs"[^>]*aria-current/);
});

test('the page renders inside the admin shell: titled header, Demos current, loading first', () => {
  const html = inProvider(React.createElement(AdminDemosPage, { onNavigate: noop }));
  assert.match(html, /<h1[^>]*>Demo Sessions<\/h1>/);
  assert.match(html, /href="\/admin\/demos"[^>]*aria-current="page"/);
  assert.match(html, /Loading demo sessions\.\.\./);
});

test('the Dashboard links to Demo Management only when given a handler, and the link leads to /admin/demos', () => {
  const stats = {
    totalUsers: 7, activeUsers: 5, temporarilyBannedUsers: 1, disabledUsers: 1, newUsersToday: 0, newUsersLast7Days: 2,
    newUsersLast30Days: 4, activeDemoSessions: 2, demoSessionsToday: 3, demoSessionsThisWeek: 5,
  };
  const state = { status: 'ready', stats, loadedAt: 1 } as any;
  const without = renderToString(React.createElement(AdminDashboardView, { state, onRefresh: noop }));
  const withLink = renderToString(React.createElement(AdminDashboardView, { state, onRefresh: noop, onManageDemos: noop }));

  assert.doesNotMatch(without, /Manage demo sessions/, 'existing callers are unchanged');
  assert.match(withLink, /<a href="\/admin\/demos"[^>]*>Manage demo sessions/);
});
