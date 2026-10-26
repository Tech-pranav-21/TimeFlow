import test from 'node:test';
import assert from 'node:assert/strict';
import { isFirstUseDashboard } from './DashboardView.js';
import type { DashboardData } from '../../types.js';

const emptyDashboard = { totalTasksCount: 0, todaySchedule: [], plannedTimeMinutes: 0, actualTimeMinutes: 0 } as DashboardData;

test('shows onboarding only when the dashboard has no real plan or tracked activity', () => {
  assert.equal(isFirstUseDashboard(emptyDashboard), true);
  assert.equal(isFirstUseDashboard({ ...emptyDashboard, totalTasksCount: 1 }), false);
  assert.equal(isFirstUseDashboard({ ...emptyDashboard, todaySchedule: [{ id: 'entry' }] as DashboardData['todaySchedule'] }), false);
  assert.equal(isFirstUseDashboard({ ...emptyDashboard, actualTimeMinutes: 10 }), false);
});
