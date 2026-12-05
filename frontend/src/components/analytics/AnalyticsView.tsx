import React, { useState, useEffect, useCallback, useMemo } from 'react';
import {
  BarChart,
  Bar,
  XAxis,
  YAxis,
  Tooltip,
  ResponsiveContainer,
  PieChart,
  Pie,
  Cell,
} from 'recharts';
import {
  CheckCircle2,
  Clock,
  Flame,
  Lightbulb,
  Trophy,
  Zap,
  TrendingUp,
  CalendarCheck2,
  Layers,
  ListChecks,
  AlertCircle,
  CalendarRange,
  Check,
  Award,
} from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr } from '../../lib/appDate.js';
import type { ProductivityAnalytics, TimeBySource, TimeSourceKey } from '../../types.js';
import {
  Badge,
  Card,
  EmptyState,
  ErrorState,
  LoadingState,
  ProgressBar,
  SectionHeading,
  SegmentedControl,
  usePrefersReducedMotion,
} from '../ui/index.js';

const SOURCE_META: Array<{ key: TimeSourceKey; label: string; color: string }> = [
  { key: 'learning', label: 'Learning', color: '#0891b2' },
  { key: 'roadmap', label: 'Roadmap', color: '#7c3aed' },
  { key: 'task', label: 'Tasks', color: '#2563eb' },
  { key: 'timetable', label: 'Timetable', color: '#059669' },
  { key: 'general', label: 'General', color: '#64748b' },
];

export function buildSourceBreakdown(timeBySource: TimeBySource | undefined, totalActualMinutes: number) {
  if (!timeBySource) return [];
  const denominator = totalActualMinutes > 0
    ? totalActualMinutes
    : SOURCE_META.reduce((acc, s) => acc + (timeBySource[s.key]?.minutes ?? 0), 0);
  return SOURCE_META.map(s => {
    const entry = timeBySource[s.key] ?? { minutes: 0, hours: 0 };
    return {
      key: s.key,
      label: s.label,
      color: s.color,
      minutes: entry.minutes,
      hours: entry.hours,
      percentage: denominator > 0 ? Math.round((entry.minutes / denominator) * 100) : 0,
    };
  }).filter(item => item.minutes > 0);
}

type Timeframe = 'today' | 'week' | 'month';

const TIMEFRAME_LABEL: Record<Timeframe, string> = {
  today: 'Today',
  week: 'This week',
  month: 'This month',
};

const PLANNED_FILL = '#78879d';
const ACTUAL_FILL = '#4a54d8';
const AXIS_TEXT = '#64748b';
const TOOLTIP_STYLE = {
  backgroundColor: '#0f172a',
  border: '1px solid #334155',
  borderRadius: '8px',
  color: '#f8fafc',
  fontSize: '12px',
  boxShadow: '0 10px 25px -5px rgba(0, 0, 0, 0.4)',
} as const;

export const AnalyticsView: React.FC = () => {
  const { showToast, appTimezone } = useTimeFlow();
  const [timeframe, setTimeframe] = useState<Timeframe>('week');
  const [data, setData] = useState<ProductivityAnalytics | null>(null);
  const [loading, setLoading] = useState(true);
  const reducedMotion = usePrefersReducedMotion();

  const todayStr = useMemo(() => appTodayStr(appTimezone), [appTimezone]);

  const loadAnalytics = useCallback(async (tf: Timeframe, refDate: string) => {
    setLoading(true);
    try {
      await api.reconcileSchedule().catch(() => {});
      const res = await api.getAnalytics(tf, refDate);
      setData(res);
    } catch {
      showToast('Failed to compute productivity analytics', 'error');
    } finally {
      setLoading(false);
    }
  }, [showToast]);

  useEffect(() => {
    loadAnalytics(timeframe, todayStr);
  }, [timeframe, todayStr, loadAnalytics]);

  const plannedHoursNum = data ? data.summary.totalPlannedMinutes / 60 : 0;
  const actualHoursNum = data ? data.summary.totalActualMinutes / 60 : 0;
  const plannedHours = plannedHoursNum.toFixed(1);
  const actualHours = actualHoursNum.toFixed(1);
  const totalActualMins = data?.summary.totalActualMinutes ?? 0;
  const actualH = Math.floor(totalActualMins / 60);
  const actualM = totalActualMins % 60;

  const chartDataWeekly = useMemo(() => {
    return (data?.dailyComparison || []).map(d => ({
      name: d.dayName,
      date: d.date,
      Planned: Number((d.plannedMinutes / 60).toFixed(1)),
      Actual: Number((d.actualMinutes / 60).toFixed(1)),
      isProductive: d.isProductive,
    }));
  }, [data]);

  const scheduleRingData = useMemo(() => {
    if (!data) return [];
    const sp = data.schedulePerformance;
    return [
      { name: 'Completed', value: sp.completedActivities, color: '#059669' },
      { name: 'Delayed', value: sp.delayedActivities, color: '#d97706' },
      { name: 'Not Done', value: sp.notDoneActivities, color: '#e11d48' },
      { name: 'Pending', value: sp.pendingActivities, color: '#94a3b8' },
    ].filter(x => x.value > 0);
  }, [data]);

  const pieDataCategory = useMemo(() => {
    return (data?.categoryDistribution || []).map(c => ({
      name: c.categoryName,
      value: Number((c.minutes / 60).toFixed(1)),
      minutes: c.minutes,
      color: c.color,
      percentage: c.percentage,
    }));
  }, [data]);

  const sourceBreakdown = useMemo(
    () => buildSourceBreakdown(data?.timeBySource, data?.summary.totalActualMinutes ?? 0),
    [data]
  );

  const hasDailyData = chartDataWeekly.length > 0 && !chartDataWeekly.every(d => d.Planned === 0 && d.Actual === 0);

  return (
    <div className="min-w-0 space-y-6 pb-12 overflow-x-hidden">
      <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-center">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-2">
            <h1 className="text-2xl font-bold tracking-tight text-ink sm:text-3xl">Productivity analytics</h1>
            <Badge tone="brand" className="font-semibold">{TIMEFRAME_LABEL[timeframe]}</Badge>
          </div>
          <p className="mt-1 text-sm text-ink-muted">
            {todayStr} · Schedule performance, schedule-linked work, task completion, and Global Timer tracking.
          </p>
        </div>
        <div className="w-full sm:w-auto sm:shrink-0">
          <SegmentedControl<Timeframe>
            label="Timeframe"
            value={timeframe}
            onChange={setTimeframe}
            className="w-full sm:w-auto"
            options={(['today', 'week', 'month'] as const).map(tf => ({
              value: tf,
              label: TIMEFRAME_LABEL[tf],
            }))}
          />
        </div>
      </div>

      {loading ? (
        <LoadingState label="Computing your analytics…" className="min-h-80" />
      ) : !data ? (
        <ErrorState
          title="We couldn't compute your analytics"
          description="Check your connection and try again."
          onRetry={() => loadAnalytics(timeframe, todayStr)}
        />
      ) : (
        <>
          {/* 1. Schedule Performance + Completion Ring */}
          <Card as="section" aria-labelledby="schedule-performance-title" className="min-w-0 space-y-5 border-brand-200/70 shadow-lift">
            <SectionHeading
              id="schedule-performance-title"
              icon={<CalendarCheck2 />}
              title="Schedule performance"
              description="Personal activities only (Fixed Commitments and Breaks excluded). Holiday dates use date-specific statuses."
            />

            {data.schedulePerformance.totalPersonalActivities === 0 ? (
              <p className="rounded-control bg-surface-sunken px-4 py-6 text-center text-sm text-ink-muted">
                No personal activities scheduled in this period yet.
              </p>
            ) : (
              <div className="grid grid-cols-1 gap-5 lg:grid-cols-12 lg:items-center">
                {/* Completion Ring */}
                <div className="flex flex-col items-center justify-center rounded-card border border-brand-100 bg-brand-50/35 p-5 lg:col-span-4">
                  <div className="relative h-48 w-48" aria-label={`${data.schedulePerformance.completionPercentage}% schedule completion`}>
                    <ResponsiveContainer width="100%" height="100%">
                      <PieChart accessibilityLayer={false}>
                        <Pie
                          rootTabIndex={-1}
                          data={scheduleRingData}
                          innerRadius={56}
                          outerRadius={78}
                          paddingAngle={4}
                          dataKey="value"
                          isAnimationActive={!reducedMotion}
                        >
                          {scheduleRingData.map((entry, idx) => (
                            <Cell key={`ring-${idx}`} fill={entry.color} />
                          ))}
                        </Pie>
                        <Tooltip contentStyle={TOOLTIP_STYLE} />
                      </PieChart>
                    </ResponsiveContainer>
                    <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center text-center">
                      <span className="text-3xl font-bold tracking-tight tabular-nums text-ink">
                        {data.schedulePerformance.completionPercentage}%
                      </span>
                      <span className="text-[11px] font-semibold uppercase tracking-wide text-ink-muted">Complete</span>
                      <span className="mt-1 text-xs tabular-nums text-ink-soft">
                        {data.schedulePerformance.completedActivities}/{data.schedulePerformance.totalPersonalActivities} activities
                      </span>
                    </div>
                  </div>
                  <p className="mt-1 text-xs font-medium text-brand-700">{data.schedulePerformance.adherencePercentage}% adherence</p>
                  <div className="mt-3 flex flex-wrap items-center justify-center gap-x-3 gap-y-1.5 text-xs text-ink-muted">
                    {scheduleRingData.map(item => (
                      <span key={item.name} className="inline-flex items-center gap-1">
                        <span className="h-2 w-2 rounded-full" style={{ backgroundColor: item.color }} />
                        {item.name}: {item.value}
                      </span>
                    ))}
                  </div>
                </div>

                {/* 6 Metric Cards */}
                <dl className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:col-span-8">
                  <div className="min-w-0 rounded-card border border-line bg-surface-sunken/40 p-4">
                    <dt className="text-xs font-semibold text-ink-muted">Total personal</dt>
                    <dd className="mt-1 text-2xl font-bold tabular-nums text-ink">
                      {data.schedulePerformance.totalPersonalActivities}
                    </dd>
                    <p className="mt-0.5 text-xs text-ink-muted">
                      {data.schedulePerformance.plannedPersonalHours.toFixed(1)}h planned
                    </p>
                  </div>

                  <div className="min-w-0 rounded-card border border-emerald-200 bg-emerald-50/60 p-4 shadow-sm">
                    <dt className="text-xs font-semibold text-emerald-700">Completed</dt>
                    <dd className="mt-1 text-2xl font-bold tabular-nums text-emerald-800">
                      {data.schedulePerformance.completedActivities}
                    </dd>
                    <p className="mt-0.5 text-xs text-emerald-700">
                      {data.schedulePerformance.completionPercentage}% done
                    </p>
                  </div>

                  <div className="min-w-0 rounded-card border border-amber-200 bg-amber-50/60 p-4">
                    <dt className="text-xs font-semibold text-amber-700">Delayed</dt>
                    <dd className="mt-1 text-2xl font-bold tabular-nums text-amber-800">
                      {data.schedulePerformance.delayedActivities}
                    </dd>
                    <p className="mt-0.5 text-xs text-amber-700">50% adherence credit</p>
                  </div>

                  <div className="min-w-0 rounded-card border border-rose-200 bg-rose-50/60 p-4">
                    <dt className="text-xs font-semibold text-rose-700">Not done</dt>
                    <dd className="mt-1 text-2xl font-bold tabular-nums text-rose-800">
                      {data.schedulePerformance.notDoneActivities}
                    </dd>
                    <p className="mt-0.5 text-xs text-rose-700">Missed</p>
                  </div>

                  <div className="min-w-0 rounded-card border border-line bg-surface-sunken/40 p-4">
                    <dt className="text-xs font-semibold text-ink-muted">Pending</dt>
                    <dd className="mt-1 text-2xl font-bold tabular-nums text-ink">
                      {data.schedulePerformance.pendingActivities}
                    </dd>
                    <p className="mt-0.5 text-xs text-ink-muted">Remaining</p>
                  </div>

                  <div className="min-w-0 rounded-card border border-brand-200 bg-brand-50/50 p-4">
                    <dt className="text-xs font-semibold text-brand-700">Adherence</dt>
                    <dd className="mt-1 text-2xl font-bold tabular-nums text-brand-800">
                      {data.schedulePerformance.adherencePercentage}%
                    </dd>
                    <div className="mt-1.5">
                      <ProgressBar
                        value={data.schedulePerformance.adherencePercentage}
                        label="Schedule adherence"
                        tone={data.schedulePerformance.adherencePercentage >= 75 ? 'success' : 'brand'}
                      />
                    </div>
                  </div>
                </dl>
              </div>
            )}
          </Card>

          {/* 1b. Schedule Streak Section */}
          <Card as="section" aria-labelledby="schedule-streak-title" className="min-w-0 space-y-4">
            <SectionHeading
              id="schedule-streak-title"
              icon={<Flame />}
              title="Schedule streak"
              description={`A successful day completes at least ${data.scheduleStreak.thresholdPercentage}% of eligible Personal Activities (days with none do not break your streak).`}
            />

            <dl className="grid grid-cols-1 gap-3 sm:grid-cols-3">
              <div className="flex items-center gap-3 rounded-card border border-rose-200 bg-rose-50/50 p-4 shadow-sm">
                <span aria-hidden="true" className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-rose-100 text-rose-600">
                  <Flame className="h-5 w-5" />
                </span>
                <div className="min-w-0">
                  <dt className="text-xs font-semibold text-rose-700">Current streak</dt>
                  <dd className="text-2xl font-bold tabular-nums text-rose-900">
                    {data.scheduleStreak.currentStreak} {data.scheduleStreak.currentStreak === 1 ? 'day' : 'days'}
                  </dd>
                </div>
              </div>

              <div className="flex items-center gap-3 rounded-card border border-amber-200 bg-amber-50/50 p-4">
                <span aria-hidden="true" className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-amber-100 text-amber-600">
                  <Award className="h-5 w-5" />
                </span>
                <div className="min-w-0">
                  <dt className="text-xs font-semibold text-amber-700">Longest streak</dt>
                  <dd className="text-2xl font-bold tabular-nums text-amber-900">
                    {data.scheduleStreak.longestStreak} {data.scheduleStreak.longestStreak === 1 ? 'day' : 'days'}
                  </dd>
                </div>
              </div>

              <div className="flex items-center gap-3 rounded-card border border-emerald-200 bg-emerald-50/50 p-4">
                <span aria-hidden="true" className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-emerald-100 text-emerald-600">
                  <CheckCircle2 className="h-5 w-5" />
                </span>
                <div className="min-w-0">
                  <dt className="text-xs font-semibold text-emerald-700">Successful days</dt>
                  <dd className="text-2xl font-bold tabular-nums text-emerald-900">
                    {data.scheduleStreak.totalSuccessfulDays}
                  </dd>
                </div>
              </div>
            </dl>

            {data.scheduleStreak.weeklyHistory.length > 0 && (
              <div className="grid grid-cols-7 gap-1.5 rounded-card border border-line bg-surface-sunken/30 p-2 sm:gap-2.5 sm:p-3" aria-label="Last 7 days schedule streak">
                {data.scheduleStreak.weeklyHistory.map(day => (
                  <div
                    key={day.date}
                    title={`${day.date}: ${day.hasEligibleActivities ? `${day.completedPersonal}/${day.totalPersonal} (${day.completionPercentage}%)` : 'No personal activities'}`}
                    className={
                      day.isSuccessful
                        ? 'flex min-h-18 flex-col items-center justify-center rounded-control border border-emerald-300 bg-emerald-50/70 p-2 text-center shadow-sm'
                        : day.hasEligibleActivities
                        ? 'flex min-h-18 flex-col items-center justify-center rounded-control border border-line bg-surface p-2 text-center'
                        : 'flex min-h-18 flex-col items-center justify-center rounded-control border border-dashed border-line bg-surface-sunken/40 p-2 text-center opacity-75'
                    }
                  >
                    <span className="text-[11px] font-semibold text-ink-muted">{day.dayName}</span>
                    <span className="mt-1 flex h-7 min-w-7 items-center justify-center rounded-full bg-surface text-xs font-bold shadow-sm">
                      {day.isSuccessful ? (
                        <Check className="h-4 w-4 text-emerald-700" aria-label="Successful" />
                      ) : day.hasEligibleActivities ? (
                        <span className="tabular-nums text-ink">{day.completionPercentage}%</span>
                      ) : (
                        <span className="text-ink-subtle">—</span>
                      )}
                    </span>
                    {day.hasEligibleActivities && <span className="mt-1 text-[10px] font-medium text-ink-muted">{day.completedPersonal}/{day.totalPersonal}</span>}
                  </div>
                ))}
              </div>
            )}
          </Card>

          {/* 1c. Work Performed Within Schedule */}
          <Card as="section" aria-labelledby="schedule-linked-work-title" className="min-w-0 space-y-4">
            <SectionHeading
              id="schedule-linked-work-title"
              icon={<CalendarRange />}
              title="Work performed within schedule"
              description="Tasks, Roadmap topics, and Learning activities tracked via Global Timer inside scheduled blocks (already included in Total Tracked Time)."
            />

            {data.scheduleLinkedWork.sessionCount === 0 ? (
              <p className="rounded-control bg-surface-sunken px-4 py-6 text-center text-sm text-ink-muted">
                No Task, Roadmap, or Learning timer sessions linked to a Schedule block in this period yet.
              </p>
            ) : (
              <div className="space-y-4">
                <dl className="grid grid-cols-2 gap-3 lg:grid-cols-4">
                  <div className="min-w-0 rounded-card border border-brand-200 bg-brand-50/40 p-4">
                    <dt className="text-xs font-semibold text-ink-muted">Total linked work</dt>
                    <dd className="mt-1 text-xl font-bold tabular-nums text-ink">
                      {Math.floor(data.scheduleLinkedWork.totalMinutes / 60)}h {data.scheduleLinkedWork.totalMinutes % 60}m
                    </dd>
                    <p className="mt-0.5 text-xs text-ink-muted">{data.scheduleLinkedWork.sessionCount} sessions</p>
                  </div>
                  <div className="min-w-0 rounded-card border border-blue-200 bg-blue-50/50 p-4">
                    <dt className="text-xs font-semibold text-blue-700">Tasks</dt>
                    <dd className="mt-1 text-xl font-bold tabular-nums text-blue-900">
                      {data.scheduleLinkedWork.byType.task.minutes}m
                    </dd>
                    <p className="mt-0.5 text-xs text-blue-700">{data.scheduleLinkedWork.byType.task.count} sessions</p>
                  </div>
                  <div className="min-w-0 rounded-card border border-violet-200 bg-violet-50/50 p-4">
                    <dt className="text-xs font-semibold text-violet-700">Roadmap</dt>
                    <dd className="mt-1 text-xl font-bold tabular-nums text-violet-900">
                      {data.scheduleLinkedWork.byType.roadmap.minutes}m
                    </dd>
                    <p className="mt-0.5 text-xs text-violet-700">{data.scheduleLinkedWork.byType.roadmap.count} sessions</p>
                  </div>
                  <div className="min-w-0 rounded-card border border-cyan-200 bg-cyan-50/50 p-4">
                    <dt className="text-xs font-semibold text-cyan-700">Learning</dt>
                    <dd className="mt-1 text-xl font-bold tabular-nums text-cyan-900">
                      {data.scheduleLinkedWork.byType.learning.minutes}m
                    </dd>
                    <p className="mt-0.5 text-xs text-cyan-700">{data.scheduleLinkedWork.byType.learning.count} sessions</p>
                  </div>
                </dl>

                <div className="space-y-3">
                  {data.scheduleLinkedWork.bySchedule.map(group => (
                    <div key={group.timetableEntryId} className="relative overflow-hidden rounded-card border border-line bg-surface p-4 shadow-sm space-y-3">
                      <span aria-hidden="true" className="absolute inset-y-0 left-0 w-1 bg-brand-500" />
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <div className="min-w-0">
                          <p className="font-semibold text-sm text-ink truncate">{group.scheduleTitle}</p>
                          <p className="text-xs text-ink-muted">
                            {group.scheduleDate || ''}
                            {group.startTime && group.endTime ? ` · ${group.startTime} – ${group.endTime}` : ''}
                          </p>
                        </div>
                        <Badge tone="brand">{group.totalMinutes}m total</Badge>
                      </div>
                      <ul className="divide-y divide-line/60 border-t border-line pt-2 text-xs">
                        {group.activities.map(act => (
                          <li key={act.timeRecordId} className="flex items-center justify-between gap-2 py-2">
                            <span className="flex min-w-0 items-center gap-2">
                              <Badge tone={act.sourceType === 'learning' ? 'info' : act.sourceType === 'roadmap' ? 'brand' : 'neutral'}>
                                {act.sourceType}
                              </Badge>
                              <span className="truncate font-medium text-ink">{act.title}</span>
                            </span>
                            <span className="shrink-0 font-semibold tabular-nums text-ink-soft">
                              {act.minutes}m
                            </span>
                          </li>
                        ))}
                      </ul>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </Card>

          {/* 2. Task Performance */}
          <Card as="section" aria-labelledby="task-performance-title" className="min-w-0 space-y-4">
            <SectionHeading
              id="task-performance-title"
              icon={<ListChecks />}
              title="Task performance"
              description="Completed, pending, and overdue tasks for the selected period."
            />

            <dl className="grid grid-cols-2 gap-3 lg:grid-cols-4">
              <div className="min-w-0 rounded-card border border-line bg-surface-sunken/40 p-3.5">
                <dt className="flex items-center gap-1.5 text-xs font-semibold text-ink-muted">
                  <CheckCircle2 className="h-4 w-4 text-emerald-600 shrink-0" />
                  <span>Completion rate</span>
                </dt>
                <dd className="mt-1 text-2xl font-bold tabular-nums text-ink">
                  {data.taskPerformance.completionPercentage}%
                </dd>
                <div className="mt-1.5">
                  <ProgressBar
                    value={data.taskPerformance.completionPercentage}
                    label="Task completion"
                    tone={data.taskPerformance.completionPercentage >= 75 ? 'success' : 'brand'}
                  />
                </div>
                <p className="mt-1 text-xs text-ink-muted">
                  {data.taskPerformance.completedTasks}/{data.taskPerformance.totalTasks} tasks
                </p>
              </div>

              <div className="min-w-0 rounded-card border border-line bg-emerald-50/40 p-3.5">
                <dt className="text-xs font-semibold text-emerald-700">Completed tasks</dt>
                <dd className="mt-1 text-2xl font-bold tabular-nums text-emerald-800">
                  {data.taskPerformance.completedTasks}
                </dd>
                <p className="mt-0.5 text-xs text-emerald-700">Finished in period</p>
              </div>

              <div className="min-w-0 rounded-card border border-line bg-surface-sunken/40 p-3.5">
                <dt className="text-xs font-semibold text-ink-muted">Pending tasks</dt>
                <dd className="mt-1 text-2xl font-bold tabular-nums text-ink">
                  {data.taskPerformance.pendingTasks}
                </dd>
                <p className="mt-0.5 text-xs text-ink-muted">
                  {data.taskPerformance.inProgressTasks > 0
                    ? `${data.taskPerformance.inProgressTasks} in progress`
                    : 'Not yet completed'}
                </p>
              </div>

              <div
                className={
                  data.taskPerformance.overdueTasks > 0
                    ? 'min-w-0 rounded-card border border-rose-200 bg-rose-50/50 p-3.5'
                    : 'min-w-0 rounded-card border border-line bg-surface-sunken/40 p-3.5'
                }
              >
                <dt className="flex items-center gap-1.5 text-xs font-semibold text-rose-700">
                  <AlertCircle className="h-4 w-4 shrink-0" />
                  <span>Overdue tasks</span>
                </dt>
                <dd className="mt-1 text-2xl font-bold tabular-nums text-rose-800">
                  {data.taskPerformance.overdueTasks}
                </dd>
                <p className="mt-0.5 text-xs text-rose-700">Past due date</p>
              </div>
            </dl>
          </Card>

          {/* 3. Actual Time Tracking */}
          <section aria-labelledby="actual-tracking-title" className="min-w-0 space-y-4">
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <Card className="flex items-center gap-4 border-blue-200 bg-blue-50/35 p-4 min-w-0">
                <span aria-hidden="true" className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-blue-50 text-blue-600">
                  <Clock className="h-6 w-6" />
                </span>
                <div className="min-w-0">
                  <h2 id="actual-tracking-title" className="text-xs font-semibold text-ink-muted">
                    Total tracked time (Global Timer)
                  </h2>
                  <p className="mt-0.5 text-2xl font-bold tabular-nums text-ink">
                    {actualH}h {actualM}m
                  </p>
                  <p className="mt-0.5 text-xs text-ink-muted">{actualHours}h from recorded sessions only</p>
                </div>
              </Card>

              <Card className="flex items-center gap-4 border-amber-200 bg-amber-50/35 p-4 min-w-0">
                <span aria-hidden="true" className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-amber-50 text-amber-600">
                  <Trophy className="h-6 w-6" />
                </span>
                <div className="min-w-0">
                  <p className="text-xs font-semibold text-ink-muted">Most tracked day</p>
                  <p className="mt-0.5 text-xl font-bold text-ink truncate">
                    {data.summary.mostProductiveDay || 'None yet'}
                  </p>
                  <p className="mt-0.5 text-xs font-medium text-amber-600">Highest Global Timer day</p>
                </div>
              </Card>
            </div>

            <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
              {/* Category Allocation */}
              <Card as="section" aria-labelledby="category-chart-title" className="flex min-w-0 flex-col">
                <SectionHeading
                  id="category-chart-title"
                  title="Time by category"
                  description="Attributed from timer, linked task, timetable entry, or learning area."
                />

                {pieDataCategory.length === 0 ? (
                  <p className="mt-4 flex flex-1 items-center justify-center rounded-control bg-surface-sunken p-6 text-center text-sm text-ink-muted">
                    No actual time logged by category yet.
                  </p>
                ) : (
                  <>
                    <div className="relative mt-4 h-56 w-full min-w-0 overflow-hidden" aria-hidden="true">
                      <ResponsiveContainer width="100%" height="100%">
                        <PieChart accessibilityLayer={false}>
                          <Pie
                            rootTabIndex={-1}
                            data={pieDataCategory}
                            innerRadius={45}
                            outerRadius={72}
                            paddingAngle={3}
                            dataKey="value"
                            isAnimationActive={!reducedMotion}
                          >
                            {pieDataCategory.map((entry, index) => (
                              <Cell key={`cell-${index}`} fill={entry.color} />
                            ))}
                          </Pie>
                          <Tooltip contentStyle={TOOLTIP_STYLE} />
                        </PieChart>
                      </ResponsiveContainer>
                      <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center text-center">
                        <span className="text-xl font-bold tabular-nums text-ink">{actualHours}h</span>
                        <span className="text-[10px] font-semibold uppercase tracking-wide text-ink-muted">Tracked</span>
                      </div>
                    </div>

                    <ul
                      tabIndex={0}
                      aria-label="Category breakdown"
                      className="mt-3 max-h-48 space-y-2.5 overflow-y-auto border-t border-line pt-3"
                    >
                      {pieDataCategory.map((c, i) => (
                        <li key={i} className="space-y-1 text-xs">
                          <div className="flex items-center justify-between gap-2">
                            <span className="flex min-w-0 items-center gap-1.5 font-medium text-ink-soft">
                              <span aria-hidden="true" className="h-2.5 w-2.5 shrink-0 rounded-full" style={{ backgroundColor: c.color }} />
                              <span className="truncate">{c.name}</span>
                            </span>
                            <span className="shrink-0 font-semibold tabular-nums text-ink">
                              {c.value}h <span className="text-ink-muted">({c.percentage}%)</span>
                            </span>
                          </div>
                          <div className="h-1.5 w-full overflow-hidden rounded-full bg-surface-sunken">
                            <div
                              className="h-full rounded-full transition-all duration-300"
                              style={{ width: `${Math.min(c.percentage, 100)}%`, backgroundColor: c.color }}
                            />
                          </div>
                        </li>
                      ))}
                    </ul>
                  </>
                )}
              </Card>

              {/* Time by Activity Source */}
              <Card as="section" aria-labelledby="source-breakdown-title" className="min-w-0 space-y-4 lg:col-span-2">
                <SectionHeading
                  id="source-breakdown-title"
                  icon={<Layers />}
                  title="Time by activity source"
                  description="Each tracked session is attributed once (Learning > Roadmap > Task > Timetable > General) and reconciles to total tracked time."
                />

                {sourceBreakdown.length === 0 ? (
                  <p className="rounded-control bg-surface-sunken px-4 py-6 text-center text-sm text-ink-muted">
                    No tracked time recorded in this period yet.
                  </p>
                ) : (
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-5">
                    {sourceBreakdown.map(src => (
                      <div key={src.key} className="min-w-0 rounded-card border border-line bg-surface-sunken/40 p-3.5 space-y-2 transition-shadow hover:shadow-card">
                        <div className="flex items-center justify-between gap-2 text-xs">
                          <span className="flex min-w-0 items-center gap-1.5 font-semibold text-ink">
                            <span aria-hidden="true" className="h-2.5 w-2.5 shrink-0 rounded-full" style={{ backgroundColor: src.color }} />
                            <span className="truncate">{src.label}</span>
                          </span>
                          <span className="shrink-0 tabular-nums font-semibold text-ink-soft">{src.percentage}%</span>
                        </div>
                        <p className="text-lg font-bold tabular-nums text-ink">
                          {Math.floor(src.minutes / 60)}h {src.minutes % 60}m
                        </p>
                        <div className="h-1.5 w-full overflow-hidden rounded-full bg-surface-sunken">
                          <div
                            className="h-full rounded-full transition-all duration-300"
                            style={{ width: `${Math.min(src.percentage, 100)}%`, backgroundColor: src.color }}
                          />
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </Card>
            </div>
          </section>

          {/* 4. Productivity Comparison */}
          <section aria-labelledby="productivity-comparison-title" className="min-w-0 space-y-6">
            <dl className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
              <Card className="flex items-center gap-4 border-slate-200 bg-slate-50/60 p-4 min-w-0">
                <span aria-hidden="true" className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-slate-100 text-slate-700">
                  <Clock className="h-6 w-6" />
                </span>
                <div className="min-w-0">
                  <dt className="text-xs font-semibold text-ink-muted">Planned schedule time</dt>
                  <dd className="mt-0.5 text-2xl font-bold tabular-nums text-ink">{plannedHours}h</dd>
                  <p className="mt-0.5 text-xs text-ink-muted">From timetable occurrences</p>
                </div>
              </Card>

              <Card className="flex items-center gap-4 border-emerald-200 bg-emerald-50/45 p-4 min-w-0">
                <span aria-hidden="true" className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-emerald-50 text-emerald-600">
                  <CalendarCheck2 className="h-6 w-6" />
                </span>
                <div className="min-w-0">
                  <dt className="text-xs font-semibold text-ink-muted">Completed activities</dt>
                  <dd className="mt-0.5 text-2xl font-bold tabular-nums text-ink">
                    {data.schedulePerformance.completionPercentage}%
                  </dd>
                  <p className="mt-0.5 text-xs text-emerald-700">
                    {data.schedulePerformance.completedActivities}/{data.schedulePerformance.totalPersonalActivities} personal
                  </p>
                </div>
              </Card>

              <Card className="flex items-center gap-4 border-blue-200 bg-blue-50/45 p-4 min-w-0">
                <span aria-hidden="true" className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-blue-50 text-blue-600">
                  <TrendingUp className="h-6 w-6" />
                </span>
                <div className="min-w-0">
                  <dt className="text-xs font-semibold text-ink-muted">Actual vs planned time</dt>
                  <dd className="mt-0.5 text-2xl font-bold tabular-nums text-ink">{data.summary.plannedVsActualRatio}%</dd>
                  <p className="mt-0.5 text-xs font-medium text-blue-600">{actualHours}h / {plannedHours}h</p>
                </div>
              </Card>

              <Card className="flex items-center gap-4 border-rose-200 bg-rose-50/45 p-4 min-w-0">
                <span aria-hidden="true" className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-rose-50 text-rose-600">
                  <Flame className="h-6 w-6" />
                </span>
                <div className="min-w-0">
                  <dt className="text-xs font-semibold text-ink-muted">Consistency</dt>
                  <dd className="mt-0.5 text-2xl font-bold tabular-nums text-ink">{data.consistency.score}%</dd>
                  <p className="mt-0.5 text-xs text-rose-700" title={data.consistency.description}>
                    {data.consistency.evaluatedDays > 0
                      ? `${data.consistency.activeDays}/${data.consistency.evaluatedDays} active days`
                      : 'Schedule & task adherence'}
                  </p>
                </div>
              </Card>
            </dl>

            {/* Daily Bar Chart */}
            <Card as="section" aria-labelledby="productivity-comparison-title" className="min-w-0 border-brand-200/70 shadow-lift">
              <SectionHeading
                id="productivity-comparison-title"
                title="Daily time: planned vs actual (hours)"
                description="Scheduled timetable hours compared with actual Global Timer hours."
                actions={
                  <ul className="flex flex-wrap items-center gap-4 text-xs font-medium text-ink-soft" aria-label="Chart legend">
                    <li className="flex items-center gap-1.5">
                      <span aria-hidden="true" className="h-3 w-3 rounded-sm" style={{ backgroundColor: PLANNED_FILL }} />
                      Planned
                    </li>
                    <li className="flex items-center gap-1.5">
                      <span aria-hidden="true" className="h-3 w-3 rounded-sm" style={{ backgroundColor: ACTUAL_FILL }} />
                      Actual tracked
                    </li>
                  </ul>
                }
              />

              {hasDailyData ? (
                <>
                  <div className="mt-5 h-68 sm:h-76 w-full min-w-0 overflow-hidden rounded-card border border-line bg-surface-sunken/25 px-1 pt-2" aria-hidden="true">
                    <ResponsiveContainer width="100%" height="100%">
                      <BarChart accessibilityLayer={false} data={chartDataWeekly} margin={{ top: 10, right: 12, left: -12, bottom: 0 }} barGap={5}>
                        <XAxis dataKey="name" stroke={AXIS_TEXT} tick={{ fill: AXIS_TEXT }} fontSize={11} tickLine={false} axisLine={false} />
                        <YAxis stroke={AXIS_TEXT} tick={{ fill: AXIS_TEXT }} fontSize={11} tickLine={false} axisLine={false} tickFormatter={value => `${value}h`} />
                        <Tooltip contentStyle={TOOLTIP_STYLE} cursor={{ fill: 'rgb(15 23 42 / 0.06)' }} />
                        <Bar dataKey="Planned" fill={PLANNED_FILL} radius={[5, 5, 0, 0]} maxBarSize={28} isAnimationActive={!reducedMotion} />
                        <Bar dataKey="Actual" fill={ACTUAL_FILL} radius={[5, 5, 0, 0]} maxBarSize={28} isAnimationActive={!reducedMotion} />
                      </BarChart>
                    </ResponsiveContainer>
                  </div>
                  <table className="sr-only">
                    <caption>Planned and actual hours per day</caption>
                    <thead>
                      <tr>
                        <th scope="col">Day</th>
                        <th scope="col">Planned hours</th>
                        <th scope="col">Actual hours</th>
                      </tr>
                    </thead>
                    <tbody>
                      {chartDataWeekly.map((d, i) => (
                        <tr key={i}>
                          <th scope="row">{d.name}</th>
                          <td>{d.Planned}</td>
                          <td>{d.Actual}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </>
              ) : (
                <EmptyState
                  className="mt-4 h-64 justify-center"
                  icon={<Clock />}
                  title="No hours recorded"
                  description="No planned or actual hours were recorded in this timeframe."
                />
              )}
            </Card>

            {/* Daily Breakdown Table */}
            {chartDataWeekly.length > 0 && (
              <Card as="section" aria-labelledby="schedule-table-title" className="min-w-0 space-y-4">
                <SectionHeading
                  id="schedule-table-title"
                  title="Daily breakdown & timer adherence"
                  description="Day-by-day comparison of scheduled hours vs Global Timer tracked hours."
                />

                <div className="max-w-full overflow-x-auto rounded-control border border-line">
                  <table className="w-full min-w-[520px] text-left text-sm">
                    <thead className="border-b border-line bg-surface-sunken/60 text-xs font-semibold text-ink-muted">
                      <tr>
                        <th scope="col" className="px-3 py-3 sm:px-4">Day</th>
                        <th scope="col" className="px-3 py-3 sm:px-4">Date</th>
                        <th scope="col" className="px-3 py-3 sm:px-4 tabular-nums">Planned</th>
                        <th scope="col" className="px-3 py-3 sm:px-4 tabular-nums">Tracked</th>
                        <th scope="col" className="px-3 py-3 sm:px-4 tabular-nums">Difference</th>
                        <th scope="col" className="px-3 py-3 sm:px-4">Timer status</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-line bg-surface">
                      {chartDataWeekly.map((row, idx) => {
                        const diff = Number((row.Actual - row.Planned).toFixed(1));
                        return (
                          <tr key={idx} className="hover:bg-surface-sunken/40 transition-colors">
                            <td className="px-3 py-3 sm:px-4 font-semibold text-ink">{row.name}</td>
                            <td className="px-3 py-3 sm:px-4 text-xs text-ink-muted tabular-nums">{row.date || '—'}</td>
                            <td className="px-3 py-3 sm:px-4 font-medium tabular-nums text-ink-soft">{row.Planned}h</td>
                            <td className="px-3 py-3 sm:px-4 font-semibold tabular-nums text-brand-700">{row.Actual}h</td>
                            <td className="px-3 py-3 sm:px-4 tabular-nums">
                              {diff > 0 ? (
                                <span className="font-semibold text-emerald-700">+{diff}h</span>
                              ) : diff < 0 ? (
                                <span className="font-medium text-amber-700">{diff}h</span>
                              ) : (
                                <span className="text-ink-muted">0.0h</span>
                              )}
                            </td>
                            <td className="px-3 py-3 sm:px-4">
                              {row.isProductive ? (
                                <Badge tone="success">Tracked</Badge>
                              ) : (
                                <Badge tone="neutral">No timer</Badge>
                              )}
                            </td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              </Card>
            )}

            {/* Productivity Insights */}
            <Card as="section" aria-labelledby="insights-title" className="min-w-0">
              <SectionHeading
                id="insights-title"
                icon={<Lightbulb />}
                title="Data-driven productivity insights"
                description={data.consistency.description}
              />

              {data.insights.length === 0 ? (
                <p className="mt-4 rounded-control bg-surface-sunken px-4 py-6 text-center text-sm text-ink-muted">
                  No insights yet. Schedule activities, complete tasks, or track time to see them.
                </p>
              ) : (
                <ul className="mt-4 grid grid-cols-1 gap-3 md:grid-cols-2 lg:grid-cols-3">
                  {data.insights.map((insight, idx) => (
                    <li
                      key={idx}
                      className="flex items-start gap-3 rounded-card border border-line bg-surface-sunken/40 p-4 transition-all hover:bg-surface hover:shadow-card"
                    >
                      <span aria-hidden="true" className="mt-0.5 shrink-0 rounded-control bg-brand-50 p-2 text-brand-700">
                        <Zap className="h-4 w-4" />
                      </span>
                      <p className="min-w-0 text-sm leading-relaxed text-ink-soft">{insight}</p>
                    </li>
                  ))}
                </ul>
              )}
            </Card>
          </section>
        </>
      )}
    </div>
  );
};
