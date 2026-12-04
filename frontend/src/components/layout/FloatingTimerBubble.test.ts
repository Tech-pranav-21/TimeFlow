import test from 'node:test';
import assert from 'node:assert/strict';
import { buildFloatingTimerViewModel, formatTimerSeconds } from './FloatingTimerBubble.js';
import type { ActiveTimer, Category } from '../../types.js';

const categories: Category[] = [
  { id: 'cat-1', userId: 'u-1', name: 'Study', color: '#0891b2', createdAt: '2026-12-04T00:00:00Z' },
];

test('formatTimerSeconds formats HH:MM:SS cleanly and clamps negative values', () => {
  assert.equal(formatTimerSeconds(-5), '00:00:00');
  assert.equal(formatTimerSeconds(0), '00:00:00');
  assert.equal(formatTimerSeconds(1476), '00:24:36');
  assert.equal(formatTimerSeconds(3661), '01:01:01');
});

test('buildFloatingTimerViewModel returns null when no timer is active', () => {
  assert.equal(buildFloatingTimerViewModel(null, 0, false, categories), null);
});

test('buildFloatingTimerViewModel builds running and paused details with category fallback', () => {
  const timer: ActiveTimer = {
    id: 't-1',
    title: 'Java DSA',
    categoryId: 'cat-1',
    learningAreaTitle: 'Data Structures',
    plannedMinutes: 45,
    startTime: '2026-12-04T10:00:00Z',
  };

  const runningVm = buildFloatingTimerViewModel(timer, 1476, false, categories, '24h', 'UTC');
  assert.ok(runningVm);
  assert.equal(runningVm.title, 'Java DSA');
  assert.equal(runningVm.elapsedFormatted, '00:24:36');
  assert.equal(runningVm.statusLabel, 'Running');
  assert.equal(runningVm.categoryName, 'Study');
  assert.equal(runningVm.learningAreaTitle, 'Data Structures');

  const uncategorizedPausedVm = buildFloatingTimerViewModel(
    { ...timer, categoryId: undefined },
    60,
    true,
    categories,
    '24h',
    'UTC'
  );
  assert.ok(uncategorizedPausedVm);
  assert.equal(uncategorizedPausedVm.statusLabel, 'Paused');
  assert.equal(uncategorizedPausedVm.categoryName, 'Uncategorized');
});
