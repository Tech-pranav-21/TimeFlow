import { test } from 'node:test';
import assert from 'node:assert/strict';
import { AdminUserNotFoundError, type AdminUserActivity, type AdminUserUsage } from './adminApi.js';
import {
  USAGE_ITEMS,
  activityStateForError,
  banExpiryToShow,
  formatTrackedMinutes,
  isUsageEmpty,
  loadingActivityState,
  readyActivityState,
} from './adminUserActivity.js';

/**
 * TIMEFLOW-FIX-30 Stage 6: the Admin User Activity view's framework-free logic - tracked-time
 * formatting, the usage figures, the page states and how a failed request maps onto them.
 */

const USAGE: AdminUserUsage = {
  totalTasks: 10,
  completedTasks: 4,
  pendingTasks: 6,
  learningAreas: 3,
  roadmapTopics: 7,
  timeRecords: 12,
  totalTrackedMinutes: 2535,
};

const ACTIVITY: AdminUserActivity = {
  user: {
    id: '123e4567-e89b-12d3-a456-426614174000',
    username: 'alice',
    email: 'alice@example.com',
    createdAt: '2026-01-15T08:00:00Z',
    status: 'ACTIVE',
    demoSession: false,
  },
  usage: USAGE,
};

// ---- total tracked time ------------------------------------------------------------------------

test('formats tracked minutes as hours and minutes, e.g. 42h 15m', () => {
  assert.equal(formatTrackedMinutes(2535), '42h 15m');
});

test('formats whole hours with zero minutes', () => {
  assert.equal(formatTrackedMinutes(60), '1h 0m');
  assert.equal(formatTrackedMinutes(120), '2h 0m');
});

test('formats under an hour as minutes only', () => {
  assert.equal(formatTrackedMinutes(45), '45m');
  assert.equal(formatTrackedMinutes(1), '1m');
  assert.equal(formatTrackedMinutes(59), '59m');
});

test('formats zero as 0m', () => {
  assert.equal(formatTrackedMinutes(0), '0m');
});

test('the hour boundary: 59m -> 1h 0m at exactly 60', () => {
  assert.equal(formatTrackedMinutes(59), '59m');
  assert.equal(formatTrackedMinutes(60), '1h 0m');
  assert.equal(formatTrackedMinutes(61), '1h 1m');
});

test('formats a very large total without overflow or scientific notation', () => {
  assert.equal(formatTrackedMinutes(4_000_000_000), '66666666h 40m');
});

test('an unusable value is shown as 0m, never NaN', () => {
  for (const bad of [NaN, -5, Infinity, -Infinity]) {
    assert.equal(formatTrackedMinutes(bad), '0m', String(bad));
  }
});

test('a fractional minute count is floored, not rounded up', () => {
  assert.equal(formatTrackedMinutes(59.9), '59m');
});

// ---- the usage figures ---------------------------------------------------------------------------

test('the usage section lists every required figure, in order', () => {
  assert.deepEqual(
    USAGE_ITEMS.map(i => i.label),
    ['Total Tasks', 'Completed Tasks', 'Pending Tasks', 'Learning Areas', 'Roadmap Topics', 'Time Records', 'Total Tracked Time']
  );
});

test('every usage figure reads the matching field of the response', () => {
  assert.deepEqual(
    USAGE_ITEMS.map(i => i.key),
    ['totalTasks', 'completedTasks', 'pendingTasks', 'learningAreas', 'roadmapTopics', 'timeRecords', 'totalTrackedMinutes']
  );
  const shown = Object.fromEntries(USAGE_ITEMS.map(i => [i.label, i.format(USAGE[i.key])]));
  assert.equal(shown['Total Tasks'], '10');
  assert.equal(shown['Completed Tasks'], '4');
  assert.equal(shown['Pending Tasks'], '6');
  assert.equal(shown['Learning Areas'], '3');
  assert.equal(shown['Roadmap Topics'], '7');
  assert.equal(shown['Time Records'], '12');
  assert.equal(shown['Total Tracked Time'], '42h 15m');
});

test('counts are formatted for reading', () => {
  const tasks = USAGE_ITEMS.find(i => i.key === 'totalTasks')!;
  assert.equal(tasks.format(1234567), '1,234,567');
});

test('usage is empty only when there are no tasks, areas, topics or records', () => {
  const zero: AdminUserUsage = { totalTasks: 0, completedTasks: 0, pendingTasks: 0, learningAreas: 0, roadmapTopics: 0, timeRecords: 0, totalTrackedMinutes: 0 };
  assert.equal(isUsageEmpty(zero), true);
  assert.equal(isUsageEmpty({ ...zero, totalTasks: 1, pendingTasks: 1 }), false);
  assert.equal(isUsageEmpty({ ...zero, learningAreas: 1 }), false);
  assert.equal(isUsageEmpty({ ...zero, roadmapTopics: 1 }), false);
  assert.equal(isUsageEmpty({ ...zero, timeRecords: 1 }), false);
  assert.equal(isUsageEmpty(USAGE), false);
});

// ---- ban expiry ----------------------------------------------------------------------------------

test('ban expiry is shown only for a temporarily banned user who has an expiry', () => {
  const banned = { ...ACTIVITY.user, status: 'TEMPORARILY_BANNED' as const, bannedUntil: '2026-10-05T10:00:00Z' };
  assert.equal(banExpiryToShow(banned), '2026-10-05T10:00:00Z');
  assert.equal(banExpiryToShow(ACTIVITY.user), null);
  assert.equal(banExpiryToShow({ ...banned, status: 'ACTIVE' }), null);
  assert.equal(banExpiryToShow({ ...banned, status: 'DISABLED' }), null);
  assert.equal(banExpiryToShow({ ...banned, bannedUntil: undefined }), null);
});

// ---- page states -----------------------------------------------------------------------------------

test('the page starts in the loading state with nothing to show', () => {
  assert.deepEqual(loadingActivityState, { status: 'loading' });
});

test('a successful response becomes the ready state carrying exactly that response', () => {
  const state = readyActivityState(ACTIVITY);
  assert.equal(state.status, 'ready');
  assert.equal(state.status === 'ready' && state.activity, ACTIVITY);
});

test('a 404 becomes the not-found state', () => {
  assert.deepEqual(activityStateForError(new AdminUserNotFoundError()), { status: 'not_found' });
});

test('any other failure becomes the error state with its (already friendly) message and no data', () => {
  const state = activityStateForError(new Error('Something went wrong. Please try again later.'));
  assert.deepEqual(state, { status: 'error', message: 'Something went wrong. Please try again later.' });
  assert.equal('activity' in state, false);
});

test('a failure with no usable message still shows a fixed, readable one', () => {
  assert.deepEqual(activityStateForError(new Error('')), { status: 'error', message: 'Failed to load user activity' });
  assert.deepEqual(activityStateForError('boom'), { status: 'error', message: 'Failed to load user activity' });
  assert.deepEqual(activityStateForError(undefined), { status: 'error', message: 'Failed to load user activity' });
});
