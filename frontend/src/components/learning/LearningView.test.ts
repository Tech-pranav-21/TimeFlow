import test from 'node:test';
import assert from 'node:assert/strict';
import { computeLearningProgressSummary } from './LearningView.js';
import type { LearningItem } from '../../types.js';

function makeItem(overrides: Partial<LearningItem> = {}): LearningItem {
  return {
    id: 'l-1',
    userId: 'u-1',
    title: 'Algorithms',
    type: 'course',
    status: 'in_progress',
    progressPercentage: 40,
    createdAt: '2026-12-04T00:00:00Z',
    ...overrides,
  };
}

test('computeLearningProgressSummary keeps completion independent of tracked and manual hours', () => {
  const zeroHours = [
    makeItem({ id: '1', progressPercentage: 60, trackedMinutes: 0, totalHoursSpent: 0 }),
    makeItem({ id: '2', progressPercentage: 100, status: 'completed', trackedMinutes: 0, totalHoursSpent: 0 }),
  ];
  const heavyHours = [
    makeItem({ id: '1', progressPercentage: 60, trackedMinutes: 600, totalHoursSpent: 15 }),
    makeItem({ id: '2', progressPercentage: 100, status: 'completed', trackedMinutes: 1200, totalHoursSpent: 30 }),
  ];

  const s1 = computeLearningProgressSummary(zeroHours);
  const s2 = computeLearningProgressSummary(heavyHours);

  assert.equal(s1.avgCompletion, 80);
  assert.equal(s2.avgCompletion, 80);
  assert.equal(s2.optionalTrackedMinutes, 1800);
  assert.equal(s2.optionalManualHours, 45);
});
