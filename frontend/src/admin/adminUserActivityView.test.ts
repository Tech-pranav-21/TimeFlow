import { test } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToString } from 'react-dom/server';
import type { AdminUserActivity } from './adminApi.js';
import { AdminAuthProvider } from './AdminAuthContext.js';
import { AdminUserActivityPage, AdminUserActivityView } from './AdminUserActivityPage.js';
import { AdminViewActivityLink } from './AdminViewActivityLink.js';
import { formatAccountAge, formatDate, formatDateTime } from './adminFormat.js';
import { loadingActivityState, readyActivityState, type ActivityState } from './adminUserActivity.js';

/**
 * TIMEFLOW-FIX-30 Stage 6: render tests for the Admin User Activity view and the "View Activity" action.
 *
 * Same approach as adminDashboardView.test.ts: the project has no DOM / React testing library, and
 * Stage 6 adds none. The real components are rendered to HTML with react-dom/server and the assertions
 * are on what an administrator would see; click wiring is checked on the element tree the (hook-free)
 * components return. What this cannot do is run effects or dispatch real browser events: the live
 * fetch -> state -> re-render cycle in AdminUserActivityPage is covered by its two halves - the API
 * client (adminUserActivityApi.test.ts) and the state mapping (adminUserActivity.test.ts).
 */

const USER_ID = '123e4567-e89b-12d3-a456-426614174000';
const OTHER_ID = '99999999-8888-7777-6666-555555555555';

const ACTIVITY: AdminUserActivity = {
  user: {
    id: USER_ID,
    username: 'alice',
    email: 'alice@example.com',
    createdAt: '2026-01-15T08:00:00Z',
    lastLoginAt: '2026-10-01T18:45:00Z',
    status: 'ACTIVE',
    demoSession: false,
  },
  usage: { totalTasks: 10, completedTasks: 4, pendingTasks: 6, learningAreas: 3, roadmapTopics: 7, timeRecords: 12, totalTrackedMinutes: 2535 },
};

const ZERO_USAGE = { totalTasks: 0, completedTasks: 0, pendingTasks: 0, learningAreas: 0, roadmapTopics: 0, timeRecords: 0, totalTrackedMinutes: 0 };

const ready = (a: AdminUserActivity = ACTIVITY): ActivityState => readyActivityState(a);

const render = (state: ActivityState, onRetry: () => void = () => {}, onBack: () => void = () => {}) =>
  renderToString(React.createElement(AdminUserActivityView, { state, onRetry, onBack }));

/** The text shown directly under a label, e.g. valueUnder(html, 'Total Tasks') === '10'. */
function valueUnder(html: string, label: string): string | undefined {
  const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp(`${escaped}</p><p[^>]*>([^<]*)<`).exec(html)?.[1];
}

/** The value in a <dt>label</dt><dd>value</dd> pair (React's "<!-- -->" text-node separators removed). */
function ddFor(html: string, label: string): string | undefined {
  const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp(`<dt>${escaped}</dt><dd[^>]*>(.*?)</dd>`).exec(html)?.[1]?.replace(/<!-- -->/g, '');
}

/** Depth-first search of a React element tree (not rendered output) for host elements. */
function findElements(node: any, predicate: (el: any) => boolean, found: any[] = []): any[] {
  if (Array.isArray(node)) {
    node.forEach(n => findElements(n, predicate, found));
  } else if (node && typeof node === 'object' && node.props) {
    if (predicate(node)) found.push(node);
    findElements(node.props.children, predicate, found);
  }
  return found;
}

/**
 * The anchor of the view's back link. The link is a (hook-free) child component, so expand it the way
 * React would: find the one function-component element in the view's tree and call it with its props.
 */
function backAnchor(onBack: () => void): any {
  const tree = AdminUserActivityView({ state: ready(), onRetry: () => {}, onBack });
  const backLink = findElements(tree, el => typeof el.type === 'function')[0];
  assert.ok(backLink, 'back link component not found');
  return backLink.type(backLink.props);
}

const plainClick = () => {
  let prevented = 0;
  return { event: { button: 0, metaKey: false, ctrlKey: false, shiftKey: false, altKey: false, preventDefault: () => void prevented++ }, prevented: () => prevented };
};

// ---- user information -----------------------------------------------------------------------------

test('shows the USER INFORMATION and USAGE sections', () => {
  const html = render(ready());
  assert.match(html, />User Information</);
  assert.match(html, />Usage</);
});

test('shows the username and email', () => {
  const html = render(ready());
  assert.match(html, />alice</);
  assert.equal(ddFor(html, 'Email'), 'alice@example.com');
});

test('shows when the account was created, in the same format as User Management', () => {
  const html = render(ready());
  assert.equal(ddFor(html, 'Created'), `${formatDate(ACTIVITY.user.createdAt)} · ${formatAccountAge(ACTIVITY.user.createdAt)}`);
});

test('shows the last login, formatted', () => {
  assert.equal(ddFor(render(ready()), 'Last Login'), formatDateTime('2026-10-01T18:45:00Z'));
});

test('an account that never signed in shows "Never" rather than an invented date', () => {
  const html = render(ready({ ...ACTIVITY, user: { ...ACTIVITY.user, lastLoginAt: undefined } }));
  assert.equal(ddFor(html, 'Last Login'), 'Never');
});

test('shows the status with the same label User Management uses', () => {
  assert.match(render(ready()), />Active</);
  assert.match(render(ready({ ...ACTIVITY, user: { ...ACTIVITY.user, status: 'DISABLED' } })), />Disabled</);
  assert.match(render(ready({ ...ACTIVITY, user: { ...ACTIVITY.user, status: 'TEMPORARILY_BANNED', bannedUntil: '2026-10-05T10:00:00Z' } })), />Temporarily banned</);
});

test('a temporarily banned user shows the ban expiry', () => {
  const html = render(ready({ ...ACTIVITY, user: { ...ACTIVITY.user, status: 'TEMPORARILY_BANNED', bannedUntil: '2026-10-05T10:00:00Z' } }));
  assert.equal(ddFor(html, 'Ban Expiry'), formatDateTime('2026-10-05T10:00:00Z'));
});

test('an active or disabled user shows no ban expiry row', () => {
  assert.doesNotMatch(render(ready()), /Ban Expiry/);
  assert.doesNotMatch(render(ready({ ...ACTIVITY, user: { ...ACTIVITY.user, status: 'DISABLED' } })), /Ban Expiry/);
});

test('"Last Activity" is not shown - there is no reliable value for it', () => {
  assert.doesNotMatch(render(ready()), /Last Activity/i);
});

test('a demo session is labelled as one; a registered account is not', () => {
  assert.match(render(ready({ ...ACTIVITY, user: { ...ACTIVITY.user, demoSession: true } })), /public demo session/);
  assert.doesNotMatch(render(ready()), /demo session/i);
});

// ---- usage statistics ------------------------------------------------------------------------------

test('shows every usage statistic under its own label', () => {
  const html = render(ready());
  assert.equal(valueUnder(html, 'Total Tasks'), '10');
  assert.equal(valueUnder(html, 'Completed Tasks'), '4');
  assert.equal(valueUnder(html, 'Pending Tasks'), '6');
  assert.equal(valueUnder(html, 'Learning Areas'), '3');
  assert.equal(valueUnder(html, 'Roadmap Topics'), '7');
  assert.equal(valueUnder(html, 'Time Records'), '12');
});

test('total tracked time is shown in human-readable form', () => {
  assert.equal(valueUnder(render(ready()), 'Total Tracked Time'), '42h 15m');
});

test('shows the statistics of the user it was given, not another', () => {
  const other: AdminUserActivity = {
    user: { ...ACTIVITY.user, id: OTHER_ID, username: 'bob', email: 'bob@example.com' },
    usage: { totalTasks: 99, completedTasks: 90, pendingTasks: 9, learningAreas: 8, roadmapTopics: 7, timeRecords: 6, totalTrackedMinutes: 61 },
  };
  const html = render(ready(other));
  assert.match(html, />bob</);
  assert.doesNotMatch(html, />alice</);
  assert.equal(valueUnder(html, 'Total Tasks'), '99');
  assert.equal(valueUnder(html, 'Total Tracked Time'), '1h 1m');
});

// ---- empty / zero state ----------------------------------------------------------------------------

test('a user with no data shows 0 for every figure plus a note, not blanks or an error', () => {
  const html = render(ready({ ...ACTIVITY, usage: ZERO_USAGE }));
  for (const label of ['Total Tasks', 'Completed Tasks', 'Pending Tasks', 'Learning Areas', 'Roadmap Topics', 'Time Records']) {
    assert.equal(valueUnder(html, label), '0', label);
  }
  assert.equal(valueUnder(html, 'Total Tracked Time'), '0m');
  assert.match(html, /This user has not created any data yet\./);
  assert.doesNotMatch(html, /role="alert"/);
});

test('the empty note does not appear for a user who has data', () => {
  assert.doesNotMatch(render(ready()), /has not created any data yet/);
});

// ---- loading state -----------------------------------------------------------------------------------

test('loading: says so, marks the page busy and shows no statistics', () => {
  const html = render(loadingActivityState);
  assert.match(html, /Loading user activity\.\.\./);
  assert.match(html, /aria-busy="true"/);
  assert.equal(valueUnder(html, 'Total Tasks'), '–'); // a placeholder dash, never a number
  assert.doesNotMatch(html, />User Information</);
  assert.doesNotMatch(html, /\d+h \d+m/);
});

// ---- error state ----------------------------------------------------------------------------------------

test('error: shows the message in an alert and a Try again button, and no data at all', () => {
  const html = render({ status: 'error', message: 'Unable to connect to TimeFlow. Please check your connection and try again.' });
  assert.match(html, /role="alert"/);
  assert.match(html, /Unable to connect to TimeFlow/);
  assert.match(html, />Try again</);
  // Nothing that could be mistaken for the user's real figures.
  assert.doesNotMatch(html, />User Information</);
  assert.doesNotMatch(html, />Usage</);
  assert.doesNotMatch(html, /Total Tasks/);
  assert.doesNotMatch(html, /Loading user activity/);
});

test('Try again calls the retry handler', () => {
  let retries = 0;
  const tree = AdminUserActivityView({ state: { status: 'error', message: 'x' }, onRetry: () => void retries++, onBack: () => {} });
  const button = findElements(tree, el => el.type === 'button')[0];
  assert.ok(button, 'Try again button not found');
  button.props.onClick();
  assert.equal(retries, 1);
});

// ---- user-not-found state ------------------------------------------------------------------------------

test('not found: says the user does not exist and shows no data', () => {
  const html = render({ status: 'not_found' });
  assert.match(html, />User not found</);
  assert.match(html, /may have been deleted/);
  assert.doesNotMatch(html, />User Information</);
  assert.doesNotMatch(html, /Total Tasks/);
  assert.doesNotMatch(html, /Try again/); // retrying cannot make a deleted user exist
});

// ---- return navigation -----------------------------------------------------------------------------------

const everyState: Array<[string, ActivityState]> = [
  ['loading', loadingActivityState],
  ['ready', ready()],
  ['error', { status: 'error', message: 'boom' }],
  ['not found', { status: 'not_found' }],
];

test('every state offers a link back to User Management', () => {
  for (const [name, state] of everyState) {
    const html = render(state);
    assert.match(html, /href="\/admin\/users"/, name);
    assert.match(html, /Back to User Management/, name);
  }
});

test('an ordinary click on the back link returns to User Management in place', () => {
  let backs = 0;
  const link = backAnchor(() => void backs++);
  assert.equal(link.type, 'a');
  const click = plainClick();
  link.props.onClick(click.event);
  assert.equal(backs, 1);
  assert.equal(click.prevented(), 1);
});

test('a modified click on the back link is left to the browser (open in new tab)', () => {
  let backs = 0;
  const link = backAnchor(() => void backs++);
  const click = plainClick();
  link.props.onClick({ ...click.event, ctrlKey: true });
  assert.equal(backs, 0);
  assert.equal(click.prevented(), 0);
});

// ---- nothing sensitive ----------------------------------------------------------------------------------------

test('the page never renders anything password-, hash- or token-like', () => {
  for (const [name, state] of everyState) {
    const html = render(state).toLowerCase();
    assert.doesNotMatch(html, /password|hash|token|secret/, name);
  }
});

// ---- the page around the view ---------------------------------------------------------------------------------

const inProvider = (child: React.ReactElement) => renderToString(React.createElement(AdminAuthProvider, null, child));

test('the page renders its header, the Users tab as current, the back link and the first-load state', () => {
  const html = inProvider(React.createElement(AdminUserActivityPage, { userId: USER_ID, onNavigate: () => {} }));
  assert.match(html, />User Activity</);
  assert.match(html, /href="\/admin\/users"[^>]*aria-current="page"/);
  assert.match(html, /Back to User Management/);
  assert.match(html, /Loading user activity\.\.\./);
  assert.match(html, /Sign out/);
});

// ---- the "View Activity" action ---------------------------------------------------------------------------------

test('View Activity renders as a link to that user\'s activity page, labelled for that user', () => {
  const html = renderToString(React.createElement(AdminViewActivityLink, { userId: USER_ID, username: 'alice', onOpen: () => {} }));
  assert.match(html, />View Activity</);
  assert.match(html, new RegExp(`href="/admin/users/${USER_ID}/activity"`));
  assert.match(html, /aria-label="View activity for alice"/);
});

test('clicking View Activity opens exactly the user it belongs to', () => {
  const opened: string[] = [];
  const forAlice = AdminViewActivityLink({ userId: USER_ID, username: 'alice', onOpen: id => void opened.push(id) });
  const forBob = AdminViewActivityLink({ userId: OTHER_ID, username: 'bob', onOpen: id => void opened.push(id) });

  const click = plainClick();
  (forBob as any).props.onClick(click.event);
  (forAlice as any).props.onClick(plainClick().event);

  assert.deepEqual(opened, [OTHER_ID, USER_ID]);
  assert.equal(click.prevented(), 1);
});

test('a modified click on View Activity is left to the browser and opens nothing in place', () => {
  const opened: string[] = [];
  const link = AdminViewActivityLink({ userId: USER_ID, username: 'alice', onOpen: id => void opened.push(id) });
  for (const mod of [{ ctrlKey: true }, { metaKey: true }, { shiftKey: true }, { altKey: true }, { button: 1 }]) {
    const click = plainClick();
    (link as any).props.onClick({ ...click.event, ...mod });
    assert.equal(click.prevented(), 0);
  }
  assert.deepEqual(opened, []);
});

// ---- User Management: the action row ------------------------------------------------------------------------------

import type { AdminUserSummary } from './adminApi.js';
import { UserActionRow } from './AdminUsersPage.js';

const summary = (status: AdminUserSummary['status']): AdminUserSummary => ({
  id: USER_ID,
  username: 'alice',
  email: 'alice@example.com',
  createdAt: '2026-01-15T08:00:00Z',
  status,
});

const renderRow = (status: AdminUserSummary['status']) =>
  renderToString(React.createElement(UserActionRow, { user: summary(status), onAction: () => {}, onViewActivity: () => {} }));

test('every user card offers View Activity, whatever the account status', () => {
  for (const status of ['ACTIVE', 'TEMPORARILY_BANNED', 'DISABLED'] as const) {
    const html = renderRow(status);
    assert.match(html, />View Activity</, status);
    assert.match(html, new RegExp(`href="/admin/users/${USER_ID}/activity"`), status);
  }
});

test('the existing actions are all still there for an active user: Ban, Disable, Delete (and no Unban / Enable)', () => {
  const html = renderRow('ACTIVE');
  assert.match(html, />Ban</);
  assert.match(html, />Disable</);
  assert.match(html, />Delete</);
  assert.doesNotMatch(html, />Unban</);
  assert.doesNotMatch(html, />Enable</);
});

test('the existing actions are all still there for a temporarily banned user: Unban, Delete', () => {
  const html = renderRow('TEMPORARILY_BANNED');
  assert.match(html, />Unban</);
  assert.match(html, />Delete</);
  assert.doesNotMatch(html, />Ban</);
  assert.doesNotMatch(html, />Disable</);
});

test('the existing actions are all still there for a disabled user: Enable, Delete', () => {
  const html = renderRow('DISABLED');
  assert.match(html, />Enable</);
  assert.match(html, />Delete</);
  assert.doesNotMatch(html, />Disable</);
  assert.doesNotMatch(html, />Ban</);
});

/** Expands hook-free function components (ActionButton, the links) into the host elements they render. */
function expand(node: any): any {
  if (Array.isArray(node)) return node.map(expand);
  if (node && typeof node === 'object' && node.props) {
    if (typeof node.type === 'function') return expand(node.type(node.props));
    return { ...node, props: { ...node.props, children: expand(node.props.children) } };
  }
  return node;
}

test('each existing action button still triggers its own action; View Activity triggers none of them', () => {
  const kinds: string[] = [];
  const opened: string[] = [];
  const tree = expand(UserActionRow({ user: summary('ACTIVE'), onAction: k => void kinds.push(k), onViewActivity: id => void opened.push(id) }));
  const buttons = findElements(tree, el => el.type === 'button');
  assert.deepEqual(buttons.length, 3); // Ban, Disable, Delete - View Activity is a link, not a button
  buttons.forEach(b => b.props.onClick());
  assert.deepEqual(kinds, ['ban', 'disable', 'delete']);
  assert.deepEqual(opened, []);

  const bannedKinds: string[] = [];
  findElements(
    expand(UserActionRow({ user: summary('TEMPORARILY_BANNED'), onAction: k => void bannedKinds.push(k), onViewActivity: () => {} })),
    el => el.type === 'button'
  ).forEach(b => b.props.onClick());
  assert.deepEqual(bannedKinds, ['unban', 'delete']);

  const disabledKinds: string[] = [];
  findElements(
    expand(UserActionRow({ user: summary('DISABLED'), onAction: k => void disabledKinds.push(k), onViewActivity: () => {} })),
    el => el.type === 'button'
  ).forEach(b => b.props.onClick());
  assert.deepEqual(disabledKinds, ['enable', 'delete']);
});
