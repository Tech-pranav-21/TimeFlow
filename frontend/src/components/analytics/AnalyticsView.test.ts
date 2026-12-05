import test from 'node:test';
import assert from 'node:assert/strict';
import { buildSourceBreakdown } from './AnalyticsView.js';
import { getExecutionControlState } from '../timetable/ScheduleStatusControls.js';
import { api } from '../../api.js';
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

test('api.getAnalytics forwards referenceDate for today, week, and month and preserves schedulePerformance', async () => {
  const originalFetch = globalThis.fetch;
  const calls: string[] = [];

  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = String(input);
    calls.push(url);
    if (url.includes('/analytics/daily')) {
      return new Response(JSON.stringify({
        date: '2026-09-15',
        timeSpentMinutes: 0,
        tasksCompleted: 0,
        totalTasks: 0,
        completionPercentage: 0,
        plannedMinutes: 180,
        actualMinutes: 0,
        consistencyScore: 100,
        consistency: { score: 100, activeDays: 1, evaluatedDays: 1, description: 'Average daily schedule adherence' },
        schedulePerformance: {
          totalPersonalActivities: 3,
          completedActivities: 3,
          delayedActivities: 0,
          notDoneActivities: 0,
          pendingActivities: 0,
          adherencePercentage: 100,
          completionPercentage: 100,
          plannedPersonalMinutes: 180,
          plannedPersonalHours: 3.0,
        },
        taskPerformance: {
          totalTasks: 0,
          completedTasks: 0,
          pendingTasks: 0,
          inProgressTasks: 0,
          overdueTasks: 0,
          completionPercentage: 0,
        },
        categoryDistribution: [],
      }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    if (url.includes('/analytics/weekly')) {
      return new Response(JSON.stringify({
        weekLabel: '2026-09-09 to 2026-09-15',
        totalHours: 0,
        tasksCompleted: 1,
        totalTasks: 2,
        plannedMinutes: 120,
        actualMinutes: 0,
        plannedHours: 2.0,
        actualHours: 0,
        scheduleCompletionRate: 0,
        productiveDaysCount: 0,
        consistencyScore: 50,
        categoryDistribution: [],
        dailyData: [],
      }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    return new Response(JSON.stringify({
      month: '2026-09',
      totalProductiveHours: 0,
      completedTasks: 0,
      totalTasks: 0,
      completionPercentage: 0,
      timeByCategory: [],
      trendDays: [],
      mostProductiveDays: [],
      plannedMinutes: 0,
      actualMinutes: 0,
      plannedHours: 0,
      actualHours: 0,
      consistencyScore: 0,
      scheduleFollowingPerformance: 0,
    }), { status: 200, headers: { 'Content-Type': 'application/json' } });
  }) as typeof fetch;

  try {
    const todayRes = await api.getAnalytics('today', '2026-09-15');
    assert.equal(todayRes.summary.totalPlannedMinutes, 180);
    assert.equal(todayRes.summary.totalActualMinutes, 0);
    assert.equal(todayRes.schedulePerformance.adherencePercentage, 100);
    assert.equal(todayRes.schedulePerformance.completionPercentage, 100);
    assert.equal(todayRes.consistency.score, 100);

    await api.getAnalytics('week', '2026-09-15');
    await api.getAnalytics('month', '2026-09-15');

    assert.ok(calls.some(c => c.includes('/analytics/daily?date=2026-09-15')));
    assert.ok(calls.some(c => c.includes('/analytics/weekly?endDate=2026-09-15')));
    assert.ok(calls.some(c => c.includes('/analytics/monthly?month=2026-09')));
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('getExecutionControlState enforces Start timing, On Time / Delayed, and finalized states', () => {
  const base = {
    scheduleType: 'personal' as const,
    status: 'pending' as const,
    entryDate: '2026-09-15',
    startTime: '09:00',
    endTime: '10:00',
    todayStr: '2026-09-15',
  };

  assert.equal(getExecutionControlState({ ...base, nowHhMm: '08:59' }).canStart, false);
  assert.equal(getExecutionControlState({ ...base, nowHhMm: '08:59' }).phase, 'before_start');

  assert.equal(getExecutionControlState({ ...base, nowHhMm: '09:00' }).canStart, true);
  assert.equal(getExecutionControlState({ ...base, nowHhMm: '09:00' }).phase, 'ready_to_start');

  assert.equal(
    getExecutionControlState({ ...base, nowHhMm: '09:15', startedAt: '2026-09-15T03:30:00Z', executionTiming: 'on_time' }).phase,
    'in_progress_on_time'
  );
  assert.equal(
    getExecutionControlState({ ...base, nowHhMm: '09:20', startedAt: '2026-09-15T03:40:00Z', executionTiming: 'delayed', status: 'delayed' }).phase,
    'in_progress_delayed'
  );
  assert.equal(
    getExecutionControlState({ ...base, nowHhMm: '10:05', status: 'done' }).phase,
    'done'
  );
  assert.equal(
    getExecutionControlState({ ...base, nowHhMm: '10:05' }).phase,
    'not_done'
  );
});
