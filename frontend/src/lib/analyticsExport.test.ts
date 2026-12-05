import test from 'node:test';
import assert from 'node:assert/strict';
import { buildAnalyticsCsv, buildAnalyticsJson, csvCell } from './analyticsExport.js';
import type { ProductivityAnalytics } from '../types.js';

const sampleAnalytics: ProductivityAnalytics = {
  timeframe: 'custom',
  range: { startDate: '2026-09-01', endDate: '2026-09-02', dayCount: 2 },
  summary: {
    taskCompletionRate: 50,
    completedTasks: 1,
    totalTasks: 2,
    totalPlannedMinutes: 120,
    totalActualMinutes: 90,
    plannedVsActualRatio: 75,
    consistencyScore: 80,
  },
  schedulePerformance: {
    totalPersonalActivities: 2,
    completedActivities: 1,
    delayedActivities: 0,
    notDoneActivities: 1,
    pendingActivities: 0,
    onTimeCompletedActivities: 1,
    delayedStartActivities: 0,
    adherencePercentage: 50,
    completionPercentage: 50,
    plannedPersonalMinutes: 120,
    plannedPersonalHours: 2,
  },
  taskPerformance: {
    totalTasks: 2,
    completedTasks: 1,
    pendingTasks: 1,
    inProgressTasks: 0,
    overdueTasks: 0,
    completionPercentage: 50,
  },
  consistency: {
    score: 80,
    activeDays: 2,
    evaluatedDays: 2,
    description: 'Active on 2 days',
  },
  scheduleLinkedWork: {
    totalMinutes: 45,
    totalHours: 0.8,
    sessionCount: 1,
    byType: {
      task: { minutes: 45, hours: 0.8, count: 1 },
      roadmap: { minutes: 0, hours: 0, count: 0 },
      learning: { minutes: 0, hours: 0, count: 0 },
    },
    bySchedule: [
      {
        timetableEntryId: 'secret-entry-uuid-123',
        scheduleTitle: 'Deep, "Focused" Study',
        scheduleDate: '2026-09-01',
        startTime: '09:00',
        endTime: '11:00',
        totalMinutes: 45,
        totalHours: 0.8,
        activities: [
          {
            timeRecordId: 'secret-record-uuid-456',
            title: 'Task A, Part 1',
            sourceType: 'task',
            minutes: 45,
            hours: 0.8,
            status: 'completed',
            date: '2026-09-01',
          },
        ],
      },
    ],
  },
  scheduleStreak: {
    currentStreak: 3,
    longestStreak: 5,
    totalSuccessfulDays: 10,
    todayCompletionPercentage: 100,
    todayTotalPersonal: 1,
    todayCompletedPersonal: 1,
    thresholdPercentage: 80,
    weeklyHistory: [],
    thirtyDayHistory: [
      {
        date: '2026-09-01',
        dayName: 'Tue',
        totalPersonal: 1,
        completedPersonal: 1,
        completionPercentage: 100,
        hasEligibleActivities: true,
        isSuccessful: true,
      },
    ],
  },
  plannedTimeDiagnostics: {
    totalPersonalActivities: 2,
    totalPlannedMinutes: 120,
    missedActivities: 1,
    missedPlannedMinutes: 60,
    delayedStartActivities: 0,
    byCategory: [
      {
        key: 'secret-category-uuid-789',
        label: 'Study, "Core"',
        activityCount: 2,
        plannedMinutes: 120,
        missedCount: 1,
        missedPlannedMinutes: 60,
        delayedStartCount: 0,
      },
    ],
    byTimeOfDay: [
      {
        key: 'morning',
        label: 'Morning (5am–12pm)',
        activityCount: 2,
        plannedMinutes: 120,
        missedCount: 1,
        missedPlannedMinutes: 60,
        delayedStartCount: 0,
      },
    ],
  },
  dailyComparison: [
    { dayName: '09-01', date: '2026-09-01', plannedMinutes: 60, actualMinutes: 90, isProductive: true },
    { dayName: '09-02', date: '2026-09-02', plannedMinutes: 60, actualMinutes: 0, isProductive: false },
  ],
  categoryDistribution: [{ categoryName: 'Study, "Core"', minutes: 90, percentage: 100, color: '#4a54d8' }],
  timeBySource: {
    learning: { minutes: 0, hours: 0 },
    roadmap: { minutes: 0, hours: 0 },
    task: { minutes: 90, hours: 1.5 },
    timetable: { minutes: 0, hours: 0 },
    general: { minutes: 0, hours: 0 },
  },
  insights: [],
};

test('csvCell escapes commas, quotes, newlines and neutralizes formula injection safely', () => {
  assert.equal(csvCell('plain'), 'plain');
  assert.equal(csvCell('a, b'), '"a, b"');
  assert.equal(csvCell('say "hi"'), '"say ""hi"""');
  assert.equal(csvCell('line1\nline2'), '"line1\nline2"');

  // Dangerous formula-injection prefixes
  assert.equal(csvCell('=1+1'), "'=1+1");
  assert.equal(csvCell('=SUM(A1,A2)'), `"'=SUM(A1,A2)"`);
  assert.equal(csvCell('+cmd|calc'), "'+cmd|calc");
  assert.equal(csvCell('-1+1'), "'-1+1");
  assert.equal(csvCell('@SUM(1,2)'), `"'\@SUM(1,2)"`.replace('\\', ''));
  assert.equal(csvCell('\t=1+1'), "'\t=1+1");
  assert.equal(csvCell('\r=1+1'), '"\'\r=1+1"');

  // Numeric analytics values and valid dates must NOT be modified
  assert.equal(csvCell(0), '0');
  assert.equal(csvCell(90), '90');
  assert.equal(csvCell(-15), '-15');
  assert.equal(csvCell('-12.5'), '-12.5');
  assert.equal(csvCell('2026-09-01'), '2026-09-01');
});

test('buildAnalyticsCsv neutralizes user-controlled formula strings in category and schedule titles', () => {
  const hostile: ProductivityAnalytics = {
    ...sampleAnalytics,
    categoryDistribution: [{ categoryName: '=HYPERLINK("http://evil","click")', minutes: 30, percentage: 100, color: '#000000' }],
    scheduleLinkedWork: {
      ...sampleAnalytics.scheduleLinkedWork,
      bySchedule: [
        {
          ...sampleAnalytics.scheduleLinkedWork.bySchedule[0],
          scheduleTitle: '@SUM(1+1)',
        },
      ],
    },
  };
  const csv = buildAnalyticsCsv(hostile, {
    startDate: '2026-09-01',
    endDate: '2026-09-02',
    timezone: 'Asia/Kolkata',
    timeframeLabel: 'Custom range',
    exportedAt: '2026-09-02T12:00:00.000Z',
  });
  assert.ok(csv.includes(`"'=HYPERLINK(""http://evil"",""click"")"`));
  assert.ok(csv.includes("'@SUM(1+1)"));
  assert.ok(csv.includes(',90,minutes,'));
  assert.ok(csv.includes(',2026-09-01,'));
});

test('buildAnalyticsJson includes range metadata and strips internal entity IDs', () => {
  const jsonText = buildAnalyticsJson(sampleAnalytics, {
    startDate: '2026-09-01',
    endDate: '2026-09-02',
    timezone: 'Asia/Kolkata',
    timeframeLabel: 'Custom range',
    exportedAt: '2026-09-02T12:00:00.000Z',
  });
  const parsed = JSON.parse(jsonText);

  assert.equal(parsed.dateRange.startDate, '2026-09-01');
  assert.equal(parsed.dateRange.endDate, '2026-09-02');
  assert.equal(parsed.dateRange.timezone, 'Asia/Kolkata');
  assert.equal(parsed.schedulePerformance.adherencePercentage, 50);
  assert.equal(parsed.plannedTimeDiagnostics.missedPlannedMinutes, 60);
  assert.equal(parsed.scheduleStreak.currentStreak, 3);

  // Internal IDs must never appear in exported JSON
  assert.equal(jsonText.includes('secret-entry-uuid-123'), false);
  assert.equal(jsonText.includes('secret-record-uuid-456'), false);
  assert.equal(jsonText.includes('secret-category-uuid-789'), false);
});

test('buildAnalyticsCsv produces valid escaped rows even with special characters and empty datasets', () => {
  const csv = buildAnalyticsCsv(sampleAnalytics, {
    startDate: '2026-09-01',
    endDate: '2026-09-02',
    timezone: 'Asia/Kolkata',
    timeframeLabel: 'Custom range',
    exportedAt: '2026-09-02T12:00:00.000Z',
  });
  assert.ok(csv.startsWith('Section,Key,Label,Value,Unit,SecondaryValue,Notes\r\n'));
  assert.ok(csv.includes('"Deep, ""Focused"" Study"'));
  assert.ok(csv.includes('"Study, ""Core"""'));
  assert.equal(csv.includes('secret-entry-uuid-123'), false);

  const emptyAnalytics: ProductivityAnalytics = {
    ...sampleAnalytics,
    summary: { ...sampleAnalytics.summary, totalPlannedMinutes: 0, totalActualMinutes: 0, completedTasks: 0, totalTasks: 0 },
    scheduleLinkedWork: { ...sampleAnalytics.scheduleLinkedWork, bySchedule: [] },
    categoryDistribution: [],
    dailyComparison: [],
  };
  const emptyCsv = buildAnalyticsCsv(emptyAnalytics, {
    startDate: '2026-09-01',
    endDate: '2026-09-01',
    timezone: 'UTC',
    timeframeLabel: 'Custom range',
    exportedAt: '2026-09-01T00:00:00.000Z',
  });
  assert.ok(emptyCsv.includes('Metadata,dateRange,Selected range,2026-09-01 to 2026-09-01'));
});
