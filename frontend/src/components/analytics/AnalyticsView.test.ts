import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildSourceBreakdown,
  classifyStreakDayState,
  formatComparisonSummary,
  validateCustomDateRange,
} from './AnalyticsView.js';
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

test('api.getAnalytics passes through onTimeCompletedActivities and delayedStartActivities', async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = (async () => {
    return new Response(JSON.stringify({
      date: '2026-09-15',
      totalProductiveHours: 2,
      completedTasks: 1,
      totalTasks: 2,
      completionPercentage: 50,
      categoryDistribution: [],
      plannedMinutes: 120,
      actualMinutes: 120,
      plannedHours: 2,
      actualHours: 2,
      consistencyScore: 100,
      scheduleFollowingPerformance: 100,
      schedulePerformance: {
        totalActivities: 3,
        completedActivities: 2,
        delayedActivities: 1,
        pendingActivities: 0,
        notDoneActivities: 0,
        onTimeCompletedActivities: 1,
        delayedStartActivities: 2,
        completionPercentage: 67,
        adherencePercentage: 100,
      },
    }), { status: 200, headers: { 'Content-Type': 'application/json' } });
  }) as typeof fetch;

  try {
    const res = await api.getAnalytics('today', '2026-09-15');
    assert.equal(res.schedulePerformance.onTimeCompletedActivities, 1);
    assert.equal(res.schedulePerformance.delayedStartActivities, 2);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('formatComparisonSummary handles pp vs relative %, neutral hours polarity, previous-zero, and unavailable states', () => {
  assert.deepEqual(
    formatComparisonSummary({
      current: 85,
      previous: 70,
      absoluteChange: 15,
      percentageChange: 21.4,
      direction: 'up',
      available: true,
      hasCurrentData: true,
      hasPreviousData: true,
      unit: '%',
    }),
    {
      currentLabel: '85%',
      previousLabel: '70%',
      deltaLabel: '+15 pp',
      directionLabel: 'Positive',
      percentLabel: '+21.4% relative',
      tone: 'positive',
    }
  );

  assert.deepEqual(
    formatComparisonSummary({
      current: 2.5,
      previous: 0,
      absoluteChange: 2.5,
      percentageChange: null,
      direction: 'up',
      available: true,
      hasCurrentData: true,
      hasPreviousData: true,
      unit: 'h',
    }, { neutralPolarity: true }),
    {
      currentLabel: '2.5h',
      previousLabel: '0.0h',
      deltaLabel: '+2.5h',
      directionLabel: 'Increased',
      percentLabel: null,
      tone: 'informative',
    }
  );

  assert.deepEqual(
    formatComparisonSummary({
      current: 1.0,
      previous: 3.0,
      absoluteChange: -2.0,
      percentageChange: -66.7,
      direction: 'down',
      available: true,
      hasCurrentData: true,
      hasPreviousData: true,
      unit: 'h',
    }, { neutralPolarity: true }),
    {
      currentLabel: '1.0h',
      previousLabel: '3.0h',
      deltaLabel: '-2.0h',
      directionLabel: 'Decreased',
      percentLabel: '-66.7% relative',
      tone: 'informative',
    }
  );

  assert.deepEqual(
    formatComparisonSummary({
      current: 2.0,
      previous: 2.0,
      absoluteChange: 0,
      percentageChange: 0,
      direction: 'neutral',
      available: true,
      hasCurrentData: true,
      hasPreviousData: true,
      unit: 'h',
    }, { neutralPolarity: true }),
    {
      currentLabel: '2.0h',
      previousLabel: '2.0h',
      deltaLabel: '0.0h',
      directionLabel: 'Unchanged',
      percentLabel: '0.0% relative',
      tone: 'neutral',
    }
  );

  assert.deepEqual(
    formatComparisonSummary({
      current: 90,
      previous: 0,
      absoluteChange: null,
      percentageChange: null,
      direction: 'unavailable',
      available: false,
      hasCurrentData: true,
      hasPreviousData: false,
      unit: '%',
    }),
    {
      currentLabel: '90%',
      previousLabel: 'No data',
      deltaLabel: 'Unavailable',
      directionLabel: 'Unavailable',
      percentLabel: null,
      tone: 'unavailable',
    }
  );
});

test('api.getAnalytics passes through periodComparison and plannedTimeDiagnostics on weekly analytics', async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = (async () => {
    return new Response(JSON.stringify({
      weekLabel: '2026-09-09 to 2026-09-15',
      totalHours: 4.5,
      tasksCompleted: 3,
      totalTasks: 4,
      plannedMinutes: 300,
      actualMinutes: 270,
      plannedHours: 5,
      actualHours: 4.5,
      scheduleCompletionRate: 90,
      productiveDaysCount: 3,
      consistencyScore: 80,
      categoryDistribution: [],
      dailyData: [],
      periodComparison: {
        periodType: 'week',
        currentPeriod: { startDate: '2026-09-09', endDate: '2026-09-15' },
        previousPeriod: { startDate: '2026-09-02', endDate: '2026-09-08' },
        scheduleAdherence: {
          current: 80, previous: 60, absoluteChange: 20, percentageChange: 33.3,
          direction: 'up', available: true, hasCurrentData: true, hasPreviousData: true, unit: '%',
        },
        actualTrackedHours: {
          current: 4.5, previous: 3.0, absoluteChange: 1.5, percentageChange: 50,
          direction: 'up', available: true, hasCurrentData: true, hasPreviousData: true, unit: 'h',
        },
        taskCompletion: {
          current: 75, previous: 75, absoluteChange: 0, percentageChange: 0,
          direction: 'neutral', available: true, hasCurrentData: true, hasPreviousData: true, unit: '%',
        },
      },
      plannedTimeDiagnostics: {
        totalPersonalActivities: 4,
        totalPlannedMinutes: 240,
        missedActivities: 1,
        missedPlannedMinutes: 60,
        delayedStartActivities: 1,
        byCategory: [],
        byTimeOfDay: [],
      },
    }), { status: 200, headers: { 'Content-Type': 'application/json' } });
  }) as typeof fetch;

  try {
    const res = await api.getAnalytics('week', '2026-09-15');
    assert.equal(res.periodComparison?.periodType, 'week');
    assert.equal(res.periodComparison?.scheduleAdherence.absoluteChange, 20);
    assert.equal(res.plannedTimeDiagnostics?.missedActivities, 1);
    assert.equal(res.plannedTimeDiagnostics?.missedPlannedMinutes, 60);
    assert.equal(res.plannedTimeDiagnostics?.delayedStartActivities, 1);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('validateCustomDateRange and classifyStreakDayState enforce E3.3 rules', () => {
  assert.equal(validateCustomDateRange('2026-09-01', '2026-09-01', '2026-09-15'), null);
  assert.equal(validateCustomDateRange('2026-09-01', '2026-09-15', '2026-09-15'), null);
  assert.equal(validateCustomDateRange('2026-09-16', '2026-09-10', '2026-09-15'), 'Start date cannot be after end date.');
  assert.equal(validateCustomDateRange('2026-09-10', '2026-09-16', '2026-09-15'), 'Future end dates are not supported.');

  assert.equal(classifyStreakDayState({
    date: '2026-09-12', dayName: 'Sat', totalPersonal: 5, completedPersonal: 4,
    completionPercentage: 80, hasEligibleActivities: true, isSuccessful: true,
  }), 'successful');
  assert.equal(classifyStreakDayState({
    date: '2026-09-13', dayName: 'Sun', totalPersonal: 2, completedPersonal: 1,
    completionPercentage: 50, hasEligibleActivities: true, isSuccessful: false,
  }), 'unsuccessful');
  assert.equal(classifyStreakDayState({
    date: '2026-09-14', dayName: 'Mon', totalPersonal: 0, completedPersonal: 0,
    completionPercentage: 0, hasEligibleActivities: false, isSuccessful: false,
  }), 'no_eligible');
  assert.equal(classifyStreakDayState({
    date: '2026-09-15', dayName: 'Tue', totalPersonal: 3, completedPersonal: 1,
    completionPercentage: 33, hasEligibleActivities: true, isSuccessful: false, isTodayInProgress: true,
  }), 'in_progress');
  assert.equal(classifyStreakDayState({
    date: '2026-09-16', dayName: 'Wed', totalPersonal: 0, completedPersonal: 0,
    completionPercentage: 0, hasEligibleActivities: false, isSuccessful: false, isFuture: true,
  }), 'future');
});

test('api.getAnalytics("custom") queries /analytics/range with startDate and endDate', async () => {
  const originalFetch = globalThis.fetch;
  const calls: string[] = [];
  globalThis.fetch = (async (input: RequestInfo | URL) => {
    calls.push(String(input));
    return new Response(JSON.stringify({
      startDate: '2026-08-25',
      endDate: '2026-09-02',
      dayCount: 9,
      timezone: 'Asia/Kolkata',
      plannedMinutes: 180,
      actualMinutes: 120,
      plannedHours: 3,
      actualHours: 2,
      tasksCompleted: 2,
      totalTasks: 3,
      completionPercentage: 67,
      consistencyScore: 80,
      categoryDistribution: [],
      dailyData: [{ day: 'Tue', date: '2026-08-25', plannedMinutes: 60, actualMinutes: 60, plannedHours: 1, actualHours: 1, tasksDone: 1, isProductive: true }],
    }), { status: 200, headers: { 'Content-Type': 'application/json' } });
  }) as typeof fetch;

  try {
    const res = await api.getAnalytics('custom', '2026-09-15', { startDate: '2026-08-25', endDate: '2026-09-02' });
    assert.ok(calls[0].includes('/analytics/range?startDate=2026-08-25&endDate=2026-09-02'));
    assert.equal(res.timeframe, 'custom');
    assert.equal(res.range?.dayCount, 9);
    assert.equal(res.summary.totalActualMinutes, 120);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('formatComparisonSummary does not crash when percentageChange or absoluteChange are omitted (undefined) by backend m()', () => {
  // Reproduces exact production crash: backend ApiSupport.m() omits null keys from JSON,
  // so percentageChange arrives as undefined when previous === 0 and available === true.
  const omittedPctMetric = {
    current: 2.5,
    previous: 0,
    absoluteChange: 2.5,
    direction: 'up' as const,
    available: true,
    hasCurrentData: true,
    hasPreviousData: true,
    unit: 'h',
  };
  assert.deepEqual(formatComparisonSummary(omittedPctMetric, { neutralPolarity: true }), {
    currentLabel: '2.5h',
    previousLabel: '0.0h',
    deltaLabel: '+2.5h',
    directionLabel: 'Increased',
    percentLabel: null,
    tone: 'informative',
  });

  // Unavailable metric with both absoluteChange and percentageChange omitted by backend m()
  const unavailableOmittedMetric = {
    current: 0,
    previous: 0,
    direction: 'unavailable' as const,
    available: false,
    hasCurrentData: false,
    hasPreviousData: false,
    unit: '%',
  };
  assert.deepEqual(formatComparisonSummary(unavailableOmittedMetric), {
    currentLabel: 'No data',
    previousLabel: 'No data',
    deltaLabel: 'Unavailable',
    directionLabel: 'Unavailable',
    percentLabel: null,
    tone: 'unavailable',
  });

  // Missing numeric current/previous values preserve 'No data' instead of crashing or showing 0
  const missingNumericMetric = {
    current: undefined as unknown as number,
    previous: undefined as unknown as number,
    absoluteChange: undefined,
    percentageChange: undefined,
    direction: 'unavailable' as const,
    available: true,
    hasCurrentData: true,
    hasPreviousData: true,
    unit: 'h',
  };
  assert.deepEqual(formatComparisonSummary(missingNumericMetric, { neutralPolarity: true }), {
    currentLabel: 'No data',
    previousLabel: 'No data',
    deltaLabel: 'Unavailable',
    directionLabel: 'Unavailable',
    percentLabel: null,
    tone: 'unavailable',
  });

  // Null metric itself
  assert.deepEqual(formatComparisonSummary(null), {
    currentLabel: 'No data',
    previousLabel: 'No data',
    deltaLabel: 'Unavailable',
    directionLabel: 'Unavailable',
    percentLabel: null,
    tone: 'unavailable',
  });
});

test('api.getAnalytics normalizes omitted periodComparison nulls, missing schedulePerformance fields, and missing diagnostic breakdowns across timeframes', async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = String(input);
    if (url.includes('/analytics/weekly')) {
      return new Response(JSON.stringify({
        weekLabel: '2026-09-09 to 2026-09-15',
        tasksCompleted: 0,
        totalTasks: 0,
        plannedMinutes: 0,
        actualMinutes: 150,
        consistencyScore: 0,
        schedulePerformance: {
          totalPersonalActivities: 2,
          completedActivities: 1,
          delayedActivities: 0,
          notDoneActivities: 1,
          pendingActivities: 0,
          adherencePercentage: 50,
          completionPercentage: 50,
          // plannedPersonalMinutes & plannedPersonalHours intentionally omitted
        },
        periodComparison: {
          periodType: 'week',
          currentPeriod: { startDate: '2026-09-09', endDate: '2026-09-15' },
          previousPeriod: { startDate: '2026-09-02', endDate: '2026-09-08' },
          scheduleAdherence: {
            current: 50, previous: 0, absoluteChange: 50,
            // percentageChange omitted because previous === 0
            direction: 'up', available: true, hasCurrentData: true, hasPreviousData: true, unit: '%',
          },
          actualTrackedHours: {
            current: 2.5, previous: 0, absoluteChange: 2.5,
            direction: 'up', available: true, hasCurrentData: true, hasPreviousData: true, unit: 'h',
          },
          taskCompletion: {
            current: 0, previous: 0,
            // both absoluteChange and percentageChange omitted
            direction: 'unavailable', available: false, hasCurrentData: false, hasPreviousData: false, unit: '%',
          },
        },
        plannedTimeDiagnostics: {
          totalPersonalActivities: 2,
          totalPlannedMinutes: 120,
          missedActivities: 1,
          missedPlannedMinutes: 60,
          delayedStartActivities: 0,
          // byCategory and byTimeOfDay intentionally omitted
        },
        categoryDistribution: [],
        dailyData: [],
      }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    if (url.includes('/analytics/monthly')) {
      return new Response(JSON.stringify({
        month: '2026-09',
        completedTasks: 0,
        totalTasks: 0,
        plannedMinutes: 0,
        actualMinutes: 0,
        consistencyScore: 0,
        timeByCategory: [],
        trendDays: [],
        periodComparison: {
          periodType: 'month',
          currentPeriod: { startDate: '2026-09-01', endDate: '2026-09-30' },
          previousPeriod: { startDate: '2026-08-01', endDate: '2026-08-31' },
          scheduleAdherence: {
            current: 0, previous: 0, direction: 'unavailable', available: false,
            hasCurrentData: false, hasPreviousData: false, unit: '%',
          },
          actualTrackedHours: {
            current: 0, previous: 0, direction: 'unavailable', available: false,
            hasCurrentData: false, hasPreviousData: false, unit: 'h',
          },
          taskCompletion: {
            current: 0, previous: 0, direction: 'unavailable', available: false,
            hasCurrentData: false, hasPreviousData: false, unit: '%',
          },
        },
      }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    // custom / range empty analytics
    return new Response(JSON.stringify({
      startDate: '2026-09-01',
      endDate: '2026-09-07',
      dayCount: 7,
      timezone: 'Asia/Kolkata',
      plannedMinutes: 0,
      actualMinutes: 0,
      tasksCompleted: 0,
      totalTasks: 0,
      consistencyScore: 0,
      categoryDistribution: [],
      dailyData: [],
    }), { status: 200, headers: { 'Content-Type': 'application/json' } });
  }) as typeof fetch;

  try {
    const weeklyRes = await api.getAnalytics('week', '2026-09-15');
    assert.equal(weeklyRes.schedulePerformance.plannedPersonalHours, 0);
    assert.equal(weeklyRes.periodComparison?.scheduleAdherence.percentageChange, null);
    assert.equal(weeklyRes.periodComparison?.actualTrackedHours.percentageChange, null);
    assert.equal(weeklyRes.periodComparison?.taskCompletion.absoluteChange, null);
    assert.deepEqual(weeklyRes.plannedTimeDiagnostics?.byCategory, []);
    assert.deepEqual(weeklyRes.plannedTimeDiagnostics?.byTimeOfDay, []);
    assert.equal(formatComparisonSummary(weeklyRes.periodComparison!.actualTrackedHours, { neutralPolarity: true }).percentLabel, null);
    assert.equal(formatComparisonSummary(weeklyRes.periodComparison!.taskCompletion).deltaLabel, 'Unavailable');

    const monthlyRes = await api.getAnalytics('month', '2026-09-15');
    assert.equal(monthlyRes.periodComparison?.scheduleAdherence.available, false);
    assert.equal(monthlyRes.periodComparison?.scheduleAdherence.absoluteChange, null);
    assert.deepEqual(monthlyRes.dailyComparison, []);

    const customRes = await api.getAnalytics('custom', '2026-09-15', { startDate: '2026-09-01', endDate: '2026-09-07' });
    assert.equal(customRes.summary.totalPlannedMinutes, 0);
    assert.equal(customRes.summary.totalActualMinutes, 0);
    assert.equal(customRes.schedulePerformance.plannedPersonalHours, 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});
