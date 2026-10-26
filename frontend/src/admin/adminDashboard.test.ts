import { test } from 'node:test';
import assert from 'node:assert/strict';
import type { AdminDashboardStats } from './adminApi.js';
import {
  DASHBOARD_SECTIONS,
  dashboardReducer,
  formatCount,
  initialDashboardState,
  isInitialLoading,
  isSectionEmpty,
  type DashboardState,
} from './adminDashboard.js';

const STATS: AdminDashboardStats = {
  totalUsers: 120,
  activeUsers: 100,
  temporarilyBannedUsers: 12,
  disabledUsers: 8,
  newUsersToday: 3,
  newUsersLast7Days: 14,
  newUsersLast30Days: 41,
  activeDemoSessions: 2,
  demoSessionsToday: 6,
  demoSessionsThisWeek: 9,
};

const ZERO: AdminDashboardStats = {
  totalUsers: 0,
  activeUsers: 0,
  temporarilyBannedUsers: 0,
  disabledUsers: 0,
  newUsersToday: 0,
  newUsersLast7Days: 0,
  newUsersLast30Days: 0,
  activeDemoSessions: 0,
  demoSessionsToday: 0,
  demoSessionsThisWeek: 0,
};

// ---- sections -----------------------------------------------------------------------------------

test('the dashboard has exactly the three specified sections, in order', () => {
  assert.deepEqual(DASHBOARD_SECTIONS.map(s => s.title), ['User Statistics', 'Registration Statistics', 'Demo Statistics']);
});

test('every one of the ten specified statistics is shown exactly once, with its specified label', () => {
  const shown = DASHBOARD_SECTIONS.flatMap(s => s.items.map(i => [i.key, i.label]));
  assert.deepEqual(shown, [
    ['totalUsers', 'Total Users'],
    ['activeUsers', 'Active Users'],
    ['temporarilyBannedUsers', 'Temporarily Banned Users'],
    ['disabledUsers', 'Disabled Users'],
    ['newUsersToday', 'New Users Today'],
    ['newUsersLast7Days', 'New Users in the Last 7 Days'],
    ['newUsersLast30Days', 'New Users in the Last 30 Days'],
    ['activeDemoSessions', 'Active Demo Sessions'],
    ['demoSessionsToday', 'Demo Sessions Started Today'],
    ['demoSessionsThisWeek', 'Demo Sessions Started This Week'],
  ]);
});

test('every displayed statistic is a field of the API response (the two cannot drift apart)', () => {
  for (const item of DASHBOARD_SECTIONS.flatMap(s => s.items)) {
    assert.ok(item.key in STATS, `${item.key} is not a field of AdminDashboardStats`);
  }
});

test('status figures use the same colour language as the User Management status badges', () => {
  const tone = Object.fromEntries(DASHBOARD_SECTIONS.flatMap(s => s.items).map(i => [i.key, i.tone]));
  assert.equal(tone.activeUsers, 'active');
  assert.equal(tone.temporarilyBannedUsers, 'banned');
  assert.equal(tone.disabledUsers, 'disabled');
});

// ---- number formatting / zero states -------------------------------------------------------------

test('formatCount groups thousands and keeps small numbers plain', () => {
  assert.equal(formatCount(0), '0');
  assert.equal(formatCount(7), '7');
  assert.equal(formatCount(1234), '1,234');
  assert.equal(formatCount(1234567), '1,234,567');
});

test('formatCount never renders NaN or Infinity', () => {
  assert.equal(formatCount(NaN), '0');
  assert.equal(formatCount(Infinity), '0');
});

test('a section is empty only when every one of its figures is zero', () => {
  const [users, registrations, demo] = DASHBOARD_SECTIONS;
  assert.equal(isSectionEmpty(users, ZERO), true);
  assert.equal(isSectionEmpty(registrations, ZERO), true);
  assert.equal(isSectionEmpty(demo, ZERO), true);

  assert.equal(isSectionEmpty(users, STATS), false);
  assert.equal(isSectionEmpty(users, { ...ZERO, disabledUsers: 1 }), false);
  assert.equal(isSectionEmpty(registrations, { ...ZERO, newUsersLast30Days: 1 }), false);
  assert.equal(isSectionEmpty(demo, { ...ZERO, demoSessionsThisWeek: 1 }), false);
});

test('empty sections have a note to show, and the demo section always carries its data caveat', () => {
  for (const s of DASHBOARD_SECTIONS) {
    assert.ok(s.emptyNote.length > 0);
  }
  const demo = DASHBOARD_SECTIONS.find(s => s.id === 'demo')!;
  assert.match(demo.footnote ?? '', /deleted automatically/);
});

// ---- loading / error / refresh state machine ----------------------------------------------------

test('the dashboard starts in the first-load state with nothing to show', () => {
  assert.equal(initialDashboardState.loading, true);
  assert.equal(initialDashboardState.stats, null);
  assert.equal(initialDashboardState.error, '');
  assert.equal(isInitialLoading(initialDashboardState), true);
});

test('a successful load shows the statistics and stops loading', () => {
  const s = dashboardReducer(initialDashboardState, { type: 'load_succeeded', stats: STATS, at: 1000 });
  assert.deepEqual(s, { stats: STATS, loading: false, error: '', updatedAt: 1000 });
  assert.equal(isInitialLoading(s), false);
});

test('a failed first load shows an error and no statistics', () => {
  const s = dashboardReducer(initialDashboardState, { type: 'load_failed', message: 'Unable to connect to TimeFlow.' });
  assert.equal(s.loading, false);
  assert.equal(s.error, 'Unable to connect to TimeFlow.');
  assert.equal(s.stats, null);
  assert.equal(isInitialLoading(s), false);
});

test('a failure with no message still produces a readable error', () => {
  const s = dashboardReducer(initialDashboardState, { type: 'load_failed', message: '' });
  assert.match(s.error, /Failed to load dashboard statistics/);
});

test('Refresh keeps the current numbers on screen while loading and is not the first-load state', () => {
  const loaded = dashboardReducer(initialDashboardState, { type: 'load_succeeded', stats: STATS, at: 1000 });
  const refreshing = dashboardReducer(loaded, { type: 'load_started' });
  assert.equal(refreshing.loading, true);
  assert.deepEqual(refreshing.stats, STATS);
  assert.equal(isInitialLoading(refreshing), false);
});

test('Refresh clears a previous error and replaces the numbers and the update time on success', () => {
  const failed: DashboardState = { stats: STATS, loading: false, error: 'Something went wrong.', updatedAt: 1000 };
  const refreshing = dashboardReducer(failed, { type: 'load_started' });
  assert.equal(refreshing.error, '');

  const fresh = { ...STATS, totalUsers: 121 };
  const done = dashboardReducer(refreshing, { type: 'load_succeeded', stats: fresh, at: 2000 });
  assert.equal(done.stats?.totalUsers, 121);
  assert.equal(done.updatedAt, 2000);
  assert.equal(done.error, '');
});

test('a failed refresh keeps the last good numbers and shows the error alongside them', () => {
  const loaded = dashboardReducer(initialDashboardState, { type: 'load_succeeded', stats: STATS, at: 1000 });
  const refreshing = dashboardReducer(loaded, { type: 'load_started' });
  const failed = dashboardReducer(refreshing, { type: 'load_failed', message: 'Something went wrong. Please try again later.' });
  assert.deepEqual(failed.stats, STATS);
  assert.equal(failed.updatedAt, 1000);
  assert.equal(failed.loading, false);
  assert.equal(failed.error, 'Something went wrong. Please try again later.');
});

test('the reducer does not mutate the state it is given', () => {
  const before: DashboardState = { stats: STATS, loading: false, error: '', updatedAt: 1000 };
  const snapshot = JSON.stringify(before);
  dashboardReducer(before, { type: 'load_started' });
  dashboardReducer(before, { type: 'load_failed', message: 'x' });
  dashboardReducer(before, { type: 'load_succeeded', stats: ZERO, at: 5 });
  assert.equal(JSON.stringify(before), snapshot);
});
