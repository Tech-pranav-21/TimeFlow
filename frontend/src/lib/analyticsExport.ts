import type { ProductivityAnalytics } from '../types.js';

export interface AnalyticsExportOptions {
  startDate: string;
  endDate: string;
  timezone: string;
  timeframeLabel: string;
  exportedAt?: string;
}

const FORMULA_PREFIX_RE = /^[=+\-@\t\r]/;
const PLAIN_NUMBER_RE = /^-?\d+(?:\.\d+)?$/;

export function csvCell(value: unknown): string {
  if (value === null || value === undefined) return '';
  const str = String(value);
  const isNumeric = (typeof value === 'number' && Number.isFinite(value)) || PLAIN_NUMBER_RE.test(str);
  const safe = !isNumeric && FORMULA_PREFIX_RE.test(str) ? `'${str}` : str;
  if (/[",\r\n]/.test(safe)) {
    return `"${safe.replace(/"/g, '""')}"`;
  }
  return safe;
}

export function buildAnalyticsExportPayload(
  data: ProductivityAnalytics,
  options: AnalyticsExportOptions
) {
  const sanitizedLinkedWork = {
    totalMinutes: data.scheduleLinkedWork.totalMinutes,
    totalHours: data.scheduleLinkedWork.totalHours,
    sessionCount: data.scheduleLinkedWork.sessionCount,
    byType: data.scheduleLinkedWork.byType,
    bySchedule: data.scheduleLinkedWork.bySchedule.map(g => ({
      scheduleTitle: g.scheduleTitle,
      scheduleDate: g.scheduleDate ?? null,
      startTime: g.startTime ?? null,
      endTime: g.endTime ?? null,
      totalMinutes: g.totalMinutes,
      totalHours: g.totalHours,
      activities: g.activities.map(a => ({
        title: a.title,
        sourceType: a.sourceType,
        minutes: a.minutes,
        hours: a.hours,
        status: a.status ?? null,
        date: a.date ?? null,
      })),
    })),
  };

  const sanitizedDiagnostics = data.plannedTimeDiagnostics
    ? {
        totalPersonalActivities: data.plannedTimeDiagnostics.totalPersonalActivities,
        totalPlannedMinutes: data.plannedTimeDiagnostics.totalPlannedMinutes,
        missedActivities: data.plannedTimeDiagnostics.missedActivities,
        missedPlannedMinutes: data.plannedTimeDiagnostics.missedPlannedMinutes,
        delayedStartActivities: data.plannedTimeDiagnostics.delayedStartActivities,
        byCategory: data.plannedTimeDiagnostics.byCategory.map(b => ({
          label: b.label,
          activityCount: b.activityCount,
          plannedMinutes: b.plannedMinutes,
          missedCount: b.missedCount,
          missedPlannedMinutes: b.missedPlannedMinutes,
          delayedStartCount: b.delayedStartCount,
        })),
        byTimeOfDay: data.plannedTimeDiagnostics.byTimeOfDay.map(b => ({
          key: b.key,
          label: b.label,
          activityCount: b.activityCount,
          plannedMinutes: b.plannedMinutes,
          missedCount: b.missedCount,
          missedPlannedMinutes: b.missedPlannedMinutes,
          delayedStartCount: b.delayedStartCount,
        })),
      }
    : null;

  return {
    exportedAt: options.exportedAt ?? new Date().toISOString(),
    timeframe: data.timeframe,
    timeframeLabel: options.timeframeLabel,
    dateRange: {
      startDate: options.startDate,
      endDate: options.endDate,
      timezone: options.timezone,
    },
    summary: data.summary,
    schedulePerformance: data.schedulePerformance,
    taskPerformance: data.taskPerformance,
    consistency: data.consistency,
    scheduleLinkedWork: sanitizedLinkedWork,
    plannedTimeDiagnostics: sanitizedDiagnostics,
    categoryDistribution: data.categoryDistribution.map(c => ({
      categoryName: c.categoryName,
      minutes: c.minutes,
      percentage: c.percentage,
    })),
    timeBySource: data.timeBySource,
    periodComparison: data.periodComparison ?? null,
    scheduleStreak: {
      currentStreak: data.scheduleStreak.currentStreak,
      longestStreak: data.scheduleStreak.longestStreak,
      totalSuccessfulDays: data.scheduleStreak.totalSuccessfulDays,
      thresholdPercentage: data.scheduleStreak.thresholdPercentage,
      todayCompletionPercentage: data.scheduleStreak.todayCompletionPercentage,
      history: data.scheduleStreak.thirtyDayHistory ?? data.scheduleStreak.weeklyHistory,
    },
    dailyBreakdown: data.dailyComparison,
  };
}

export function buildAnalyticsJson(
  data: ProductivityAnalytics,
  options: AnalyticsExportOptions
): string {
  return JSON.stringify(buildAnalyticsExportPayload(data, options), null, 2);
}

export function buildAnalyticsCsv(
  data: ProductivityAnalytics,
  options: AnalyticsExportOptions
): string {
  const payload = buildAnalyticsExportPayload(data, options);
  const rows: string[][] = [
    ['Section', 'Key', 'Label', 'Value', 'Unit', 'SecondaryValue', 'Notes'],
    ['Metadata', 'timeframe', payload.timeframeLabel, payload.timeframe, '', '', `Timezone: ${payload.dateRange.timezone}`],
    ['Metadata', 'dateRange', 'Selected range', `${payload.dateRange.startDate} to ${payload.dateRange.endDate}`, '', '', `Exported: ${payload.exportedAt}`],
    ['Summary', 'plannedMinutes', 'Planned time', String(payload.summary.totalPlannedMinutes), 'minutes', '', ''],
    ['Summary', 'actualMinutes', 'Actual tracked time', String(payload.summary.totalActualMinutes), 'minutes', '', 'Global Timer TimeRecords only'],
    ['Summary', 'consistencyScore', 'Consistency score', String(payload.consistency.score), '%', `${payload.consistency.activeDays}/${payload.consistency.evaluatedDays} active days`, ''],
    ['SchedulePerformance', 'totalPersonalActivities', 'Total personal activities', String(payload.schedulePerformance.totalPersonalActivities), 'count', `${payload.schedulePerformance.plannedPersonalMinutes}m planned`, 'Fixed commitments and breaks excluded'],
    ['SchedulePerformance', 'completedActivities', 'Completed activities', String(payload.schedulePerformance.completedActivities), 'count', `${payload.schedulePerformance.completionPercentage}%`, ''],
    ['SchedulePerformance', 'delayedActivities', 'Delayed activities', String(payload.schedulePerformance.delayedActivities), 'count', `${payload.schedulePerformance.delayedStartActivities ?? 0} total delayed starts`, ''],
    ['SchedulePerformance', 'notDoneActivities', 'Not done activities', String(payload.schedulePerformance.notDoneActivities), 'count', '', ''],
    ['SchedulePerformance', 'pendingActivities', 'Pending activities', String(payload.schedulePerformance.pendingActivities), 'count', '', ''],
    ['SchedulePerformance', 'adherencePercentage', 'Schedule adherence', String(payload.schedulePerformance.adherencePercentage), '%', '', ''],
    ['TaskPerformance', 'totalTasks', 'Total tasks', String(payload.taskPerformance.totalTasks), 'count', `${payload.taskPerformance.completedTasks} completed (${payload.taskPerformance.completionPercentage}%)`, `${payload.taskPerformance.overdueTasks} overdue`],
    ['ScheduleStreak', 'currentStreak', 'Current streak', String(payload.scheduleStreak.currentStreak), 'days', `Longest: ${payload.scheduleStreak.longestStreak} days`, `Threshold: ${payload.scheduleStreak.thresholdPercentage}%`],
  ];

  if (payload.plannedTimeDiagnostics) {
    const diag = payload.plannedTimeDiagnostics;
    rows.push([
      'PlannedTimeDiagnostics',
      'summary',
      'Missed vs Delayed Starts',
      String(diag.missedActivities),
      'missed count',
      `${diag.missedPlannedMinutes}m missed`,
      `${diag.delayedStartActivities} delayed starts`,
    ]);
    for (const c of diag.byCategory) {
      rows.push([
        'DiagnosticCategory',
        c.label,
        c.label,
        String(c.missedPlannedMinutes),
        'missed minutes',
        `${c.missedCount}/${c.activityCount} missed (${c.plannedMinutes}m planned)`,
        `${c.delayedStartCount} delayed starts`,
      ]);
    }
    for (const t of diag.byTimeOfDay) {
      rows.push([
        'DiagnosticTimeOfDay',
        t.key,
        t.label,
        String(t.missedPlannedMinutes),
        'missed minutes',
        `${t.missedCount}/${t.activityCount} missed (${t.plannedMinutes}m planned)`,
        `${t.delayedStartCount} delayed starts`,
      ]);
    }
  }

  for (const cat of payload.categoryDistribution) {
    rows.push(['CategoryDistribution', cat.categoryName, cat.categoryName, String(cat.minutes), 'minutes', `${cat.percentage}%`, '']);
  }

  for (const [source, stats] of Object.entries(payload.timeBySource)) {
    rows.push(['TimeBySource', source, source, String(stats.minutes), 'minutes', `${stats.hours}h`, '']);
  }

  for (const g of payload.scheduleLinkedWork.bySchedule) {
    rows.push([
      'ScheduleLinkedWork',
      g.scheduleDate ?? '',
      g.scheduleTitle,
      String(g.totalMinutes),
      'minutes',
      `${g.activities.length} activities`,
      `${g.startTime ?? ''}-${g.endTime ?? ''}`,
    ]);
  }

  for (const d of payload.dailyBreakdown) {
    rows.push([
      'DailyBreakdown',
      d.date,
      d.dayName,
      String(d.actualMinutes),
      'actual minutes',
      `${d.plannedMinutes} planned minutes`,
      d.isProductive ? 'Productive' : 'No tracked time',
    ]);
  }

  return rows.map(row => row.map(csvCell).join(',')).join('\r\n');
}

export function downloadTextFile(filename: string, content: string, mimeType: string): void {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(url);
}
