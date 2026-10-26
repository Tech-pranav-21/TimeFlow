import { test } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToString } from 'react-dom/server';
import type { AdminDashboardStats } from './adminApi.js';
import { AdminAuthProvider } from './AdminAuthContext.js';
import { AdminDashboardPage, AdminDashboardView } from './AdminDashboardPage.js';
import { AdminHeader } from './AdminHeader.js';
import { AdminLoginPage } from './AdminLoginPage.js';
import { AdminUsersPage } from './AdminUsersPage.js';
import { initialDashboardState, type DashboardState } from './adminDashboard.js';

/**
 * TIMEFLOW-FIX-30 Stage 5: render tests for the Admin Dashboard and the admin pages around it.
 *
 * The project has no DOM / React testing library, and Stage 5 deliberately adds none. These tests
 * instead render the real components to HTML with react-dom/server (already a dependency) and
 * assert on what an administrator would see; click wiring is checked on the element tree the
 * (hook-free) view returns. What this cannot do is run effects or real browser events: the live
 * fetch -> reducer -> re-render cycle in AdminDashboardPage is covered by its two halves - the
 * reducer (adminDashboard.test.ts) and the API client (adminDashboardApi.test.ts).
 */

const STATS: AdminDashboardStats = {
  totalUsers: 1234,
  activeUsers: 1200,
  temporarilyBannedUsers: 20,
  disabledUsers: 14,
  newUsersToday: 3,
  newUsersLast7Days: 41,
  newUsersLast30Days: 156,
  activeDemoSessions: 5,
  demoSessionsToday: 17,
  demoSessionsThisWeek: 88,
};

const ZERO: AdminDashboardStats = Object.fromEntries(Object.keys(STATS).map(k => [k, 0])) as unknown as AdminDashboardStats;

const ready = (stats: AdminDashboardStats): DashboardState => ({ stats, loading: false, error: '', updatedAt: Date.UTC(2026, 9, 2, 9, 30) });

const render = (state: DashboardState, onRefresh: () => void = () => {}) =>
  renderToString(React.createElement(AdminDashboardView, { state, onRefresh }));

/** The number shown directly under a label, e.g. valueUnder(html, 'Total Users') === '1,234'. */
function valueUnder(html: string, label: string): string | undefined {
  const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp(`${escaped}</p><p[^>]*>([^<]*)<`).exec(html)?.[1];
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

const refreshButton = (state: DashboardState, onRefresh: () => void) =>
  findElements(AdminDashboardView({ state, onRefresh }), el => el.type === 'button')[0];

// ---- statistics are displayed ------------------------------------------------------------------

test('renders all three sections with their headings', () => {
  const html = render(ready(STATS));
  assert.match(html, />User Statistics</);
  assert.match(html, />Registration Statistics</);
  assert.match(html, />Demo Statistics</);
});

test('renders every statistic under its own label, formatted for reading', () => {
  const html = render(ready(STATS));
  assert.equal(valueUnder(html, 'Total Users'), '1,234');
  assert.equal(valueUnder(html, 'Active Users'), '1,200');
  assert.equal(valueUnder(html, 'Temporarily Banned Users'), '20');
  assert.equal(valueUnder(html, 'Disabled Users'), '14');
  assert.equal(valueUnder(html, 'New Users Today'), '3');
  assert.equal(valueUnder(html, 'New Users in the Last 7 Days'), '41');
  assert.equal(valueUnder(html, 'New Users in the Last 30 Days'), '156');
  assert.equal(valueUnder(html, 'Active Demo Sessions'), '5');
  assert.equal(valueUnder(html, 'Demo Sessions Started Today'), '17');
  assert.equal(valueUnder(html, 'Demo Sessions Started This Week'), '88');
});

test('shows when the statistics were last updated', () => {
  assert.match(render(ready(STATS)), /Updated \d{1,2}:\d{2}/);
});

test('uses a responsive grid (two columns on a phone, one row on wider screens)', () => {
  const html = render(ready(STATS));
  assert.match(html, /grid grid-cols-2 gap-3 sm:grid-cols-4/); // four user statistics
  assert.match(html, /grid grid-cols-2 gap-3 sm:grid-cols-3/); // three-card sections
});

// ---- loading ----------------------------------------------------------------------------------

test('first load: shows a loading state with placeholders, never fake numbers', () => {
  const html = render(initialDashboardState);
  assert.match(html, /Loading statistics\.\.\./);
  assert.match(html, /aria-busy="true"/);
  assert.equal(valueUnder(html, 'Total Users'), '–');
  assert.doesNotMatch(html, /No registered users yet/); // nothing is claimed to be empty before data arrives
});

test('first load: the Refresh button is disabled while a request is in flight', () => {
  assert.match(render(initialDashboardState), /<button[^>]*disabled=""[^>]*>/);
});

test('refreshing keeps the previous numbers on screen instead of blanking them', () => {
  const html = render({ ...ready(STATS), loading: true });
  assert.equal(valueUnder(html, 'Total Users'), '1,234');
  assert.doesNotMatch(html, /Loading statistics\.\.\./);
  assert.match(html, /animate-spin/);
});

// ---- error ------------------------------------------------------------------------------------

test('first load failure: shows the error and no numbers, and Refresh is available to retry', () => {
  const state: DashboardState = { stats: null, loading: false, error: 'Unable to connect to TimeFlow. Please check your connection and try again.', updatedAt: null };
  const html = render(state);
  assert.match(html, /role="alert"/);
  assert.match(html, /Unable to connect to TimeFlow/);
  assert.match(html, /Statistics are unavailable right now\./);
  assert.doesNotMatch(html, /Total Users/);
  assert.doesNotMatch(html, /<button[^>]*\sdisabled=""/); // the attribute, not the Tailwind disabled: classes
});

test('a failed refresh shows the error together with the last good numbers', () => {
  const html = render({ ...ready(STATS), error: 'Something went wrong. Please try again later.' });
  assert.match(html, /Something went wrong\. Please try again later\./);
  assert.equal(valueUnder(html, 'Total Users'), '1,234');
});

// ---- empty / zero states ----------------------------------------------------------------------

test('all zero: shows 0 for every statistic plus a note in each section', () => {
  const html = render(ready(ZERO));
  for (const label of ['Total Users', 'Active Users', 'New Users Today', 'Active Demo Sessions', 'Demo Sessions Started This Week']) {
    assert.equal(valueUnder(html, label), '0', label);
  }
  assert.match(html, /No registered users yet\./);
  assert.match(html, /No new registrations in the last 30 days\./);
  assert.match(html, /No demo sessions right now\./);
});

test('a note appears only for the section that is actually empty', () => {
  const html = render(ready({ ...STATS, activeDemoSessions: 0, demoSessionsToday: 0, demoSessionsThisWeek: 0 }));
  assert.match(html, /No demo sessions right now\./);
  assert.doesNotMatch(html, /No registered users yet\./);
  assert.doesNotMatch(html, /No new registrations/);
});

test('the demo section always explains that expired sessions are deleted', () => {
  assert.match(render(ready(STATS)), /Expired demo sessions are deleted automatically/);
});

// ---- Refresh -----------------------------------------------------------------------------------

test('Refresh calls the refresh handler when clicked', () => {
  let calls = 0;
  const button = refreshButton(ready(STATS), () => void calls++);
  assert.ok(button, 'Refresh button not found');
  assert.equal(button.props.disabled, false);
  button.props.onClick();
  assert.equal(calls, 1);
});

test('Refresh is disabled (so it cannot be double-fired) only while loading', () => {
  assert.equal(refreshButton(ready(STATS), () => {}).props.disabled, false);
  assert.equal(refreshButton({ ...ready(STATS), loading: true }, () => {}).props.disabled, true);
  assert.equal(refreshButton(initialDashboardState, () => {}).props.disabled, true);
});

// ---- navigation and the pages around the dashboard ----------------------------------------------

const inProvider = (child: React.ReactElement) => renderToString(React.createElement(AdminAuthProvider, null, child));

test('the shared header links to both sections and marks the current one', () => {
  const onDashboard = inProvider(React.createElement(AdminHeader, { title: 'Dashboard', section: 'dashboard', onNavigate: () => {} }));
  assert.match(onDashboard, /href="\/admin"[^>]*aria-current="page"/);
  assert.match(onDashboard, /href="\/admin\/users"/);
  assert.doesNotMatch(onDashboard, /href="\/admin\/users"[^>]*aria-current/);

  const onUsers = inProvider(React.createElement(AdminHeader, { title: 'User Management', section: 'users', onNavigate: () => {} }));
  assert.match(onUsers, /href="\/admin\/users"[^>]*aria-current="page"/);
  assert.match(onUsers, /Sign out/);
});

test('the Dashboard page renders its header, the Dashboard tab as current, and the first-load state', () => {
  const html = inProvider(React.createElement(AdminDashboardPage, { onNavigate: () => {} }));
  assert.match(html, />Dashboard</);
  assert.match(html, /href="\/admin"[^>]*aria-current="page"/);
  assert.match(html, /Loading statistics\.\.\./);
});

test('User Management still renders: its title, its Users tab as current, and its own loading state', () => {
  const html = inProvider(React.createElement(AdminUsersPage, { onNavigate: () => {}, onViewActivity: () => {} }));
  assert.match(html, />User Management</);
  assert.match(html, /href="\/admin\/users"[^>]*aria-current="page"/);
  assert.match(html, /Loading users\.\.\./);
  assert.match(html, /placeholder="Search by username or email"/);
  assert.match(html, /Sign out/);
});

test('Admin Login still renders its sign-in form', () => {
  const html = inProvider(React.createElement(AdminLoginPage));
  assert.match(html, /TIMEFLOW ADMIN/);
  assert.match(html, /Administrator sign-in/);
});
