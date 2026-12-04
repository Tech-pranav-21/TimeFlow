import test from 'node:test';
import assert from 'node:assert/strict';
import { buildSourceBreakdown } from './AnalyticsView.js';
import type { TimeBySource } from '../../types.js';

test('buildSourceBreakdown reconciles mutually exclusive sources and omits zero buckets', () => {
  const timeBySource: TimeBySource = {
    learning: { minutes: 90, hours: 1.5 },
    roadmap: { minutes: 30, hours: 0.5 },
    task: { minutes: 60, hours: 1.0 },
    timetable: { minutes: 0, hours: 0 },
    general: { minutes: 20, hours: 0.3 },
  };

  const result = buildSourceBreakdown(timeBySource, 200);
  assert.equal(result.length, 4);
  assert.deepEqual(
    result.map(r => r.key),
    ['learning', 'roadmap', 'task', 'general']
  );

  const totalMinutes = result.reduce((acc, r) => acc + r.minutes, 0);
  assert.equal(totalMinutes, 200);
  assert.equal(result[0].percentage, 45);
  assert.equal(result[1].percentage, 15);
  assert.equal(result[2].percentage, 30);
  assert.equal(result[3].percentage, 10);
});

test('buildSourceBreakdown returns empty array when timeBySource is absent', () => {
  assert.deepEqual(buildSourceBreakdown(undefined, 0), []);
});
