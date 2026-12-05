import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildProductivityChartData,
  computeFocusScore,
  focusScoreLabel,
  formatBlockDuration,
  isFirstUseDashboard,
} from './DashboardView.js';
import type { DashboardData } from '../../types.js';
import { api } from '../../api.js';
import { appTodayStr } from '../../lib/appDate.js';

const emptyDashboard = {
  totalTasksCount: 0,
  todaySchedule: [],
  plannedTimeMinutes: 0,
  actualTimeMinutes: 0,
  completionPercentage: 0,
  plannedVsActualRatio: 0,
  todayRecords: [],
} as unknown as DashboardData;

test('shows onboarding only when the dashboard has no real plan or tracked activity', () => {
  assert.equal(isFirstUseDashboard(emptyDashboard), true);
  assert.equal(isFirstUseDashboard({ ...emptyDashboard, totalTasksCount: 1 }), false);
  assert.equal(isFirstUseDashboard({ ...emptyDashboard, todaySchedule: [{ id: 'entry' }] as DashboardData['todaySchedule'] }), false);
  assert.equal(isFirstUseDashboard({ ...emptyDashboard, actualTimeMinutes: 10 }), false);
});

test('computeFocusScore returns 0 on empty dashboard and clamps over-tracking at 100', () => {
  assert.equal(computeFocusScore(emptyDashboard), 0);
  assert.equal(focusScoreLabel(emptyDashboard, 0), 'No activity yet');

  const mixed = { ...emptyDashboard, totalTasksCount: 4, completionPercentage: 50, plannedTimeMinutes: 120, plannedVsActualRatio: 200 };
  assert.equal(computeFocusScore(mixed), 75);
  assert.equal(focusScoreLabel(mixed, 75), 'Good progress');
});

test('formatBlockDuration parses HH:mm minutes accurately', () => {
  assert.equal(formatBlockDuration('09:30', '10:00'), '30m');
  assert.equal(formatBlockDuration('09:00', '10:30'), '1h 30m');
  assert.equal(formatBlockDuration('09:00', '11:00'), '2h');
  assert.equal(formatBlockDuration(undefined, '11:00'), '—');
});

test('buildProductivityChartData plots real time records without artificial distribution', () => {
  const data: DashboardData = {
    ...emptyDashboard,
    todaySchedule: [
      { id: '1', dayOfWeek: 1, title: 'Morning', startTime: '09:00', endTime: '12:00' },
    ],
    todayRecords: [
      {
        id: 'r1',
        title: 'Evening study',
        startTime: '2026-09-15T12:30:00Z', // 18:00 IST
        endTime: '2026-09-15T14:00:00Z',   // 19:30 IST
        actualMinutes: 90,
      },
    ],
  };

  const buckets = buildProductivityChartData(data, 'Asia/Kolkata');
  const nineAm = buckets.find(b => b.name === '9AM')!;
  const sixPm = buckets.find(b => b.name === '6PM')!;

  assert.equal(nineAm.Planned, 3);
  assert.equal(nineAm.Actual, 0);
  assert.equal(sixPm.Planned, 0);
  assert.equal(sixPm.Actual, 1.5);
});

test('api.getDashboard passes explicit timezone-derived date query param', async () => {
  const originalFetch = globalThis.fetch;
  const calls: string[] = [];
  globalThis.fetch = (async (input: RequestInfo | URL) => {
    calls.push(String(input));
    return new Response(JSON.stringify(emptyDashboard), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    });
  }) as typeof fetch;

  try {
    const tzDate = appTodayStr('Asia/Kolkata');
    assert.match(tzDate, /^\d{4}-\d{2}-\d{2}$/);
    await api.getDashboard(tzDate);
    assert.equal(calls.length, 1);
    assert.ok(calls[0].endsWith(`/dashboard?date=${tzDate}`));
  } finally {
    globalThis.fetch = originalFetch;
  }
});
