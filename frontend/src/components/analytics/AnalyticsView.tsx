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
  ArrowUpRight,
  ArrowDownRight,
  Minus,
  Download,
  ChevronDown,
  FileSpreadsheet,
  FileJson,
} from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr } from '../../lib/appDate.js';
import { buildAnalyticsCsv, buildAnalyticsJson, downloadTextFile } from '../../lib/analyticsExport.js';
import type { PeriodComparisonMetric, ProductivityAnalytics, ScheduleStreakDay, TimeBySource, TimeSourceKey } from '../../types.js';
import {
  Badge,
  Button,
  Card,
  EmptyState,
  ErrorState,
  LoadingState,
  ProgressBar,
  SectionHeading,
  SegmentedControl,
  usePrefersReducedMotion,
} from '../ui/index.js';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/src/components/shadcn/dropdown-menu';
import { Calendar } from '@/src/components/shadcn/calendar';
import { Popover, PopoverContent, PopoverTrigger } from '@/src/components/shadcn/popover';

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

function isFiniteNumber(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value);
}

function safeNumber(value: unknown, fallback = 0): number {
  return isFiniteNumber(value) ? value : fallback;
}

class AnalyticsSectionBoundary extends React.Component<
  { title: string; children: React.ReactNode },
  { hasError: boolean }
> {
  declare readonly props: { title: string; children: React.ReactNode };
  state: { hasError: boolean } = { hasError: false };

  static getDerivedStateFromError(): { hasError: boolean } {
    return { hasError: true };
  }

  render() {
    if (this.state.hasError) {
      return (
        <Card as="section" className="min-w-0 border-line bg-surface-sunken/35 p-4">
          <p className="text-sm font-semibold text-ink">{this.props.title}</p>
          <p className="mt-1 text-xs text-ink-muted">
            This analytics section could not be displayed due to incomplete data.
          </p>
        </Card>
      );
    }
    return this.props.children;
  }
}

export function formatMinutesCompact(minutes: number): string {
  const mins = Math.max(0, Math.round(safeNumber(minutes, 0)));
  const h = Math.floor(mins / 60);
  const m = mins % 60;
  if (h === 0) return `${m}m`;
  if (m === 0) return `${h}h`;
  return `${h}h ${m}m`;
}

export function formatComparisonSummary(
  metric: PeriodComparisonMetric | null | undefined,
  options?: { neutralPolarity?: boolean }
): {
  currentLabel: string;
  previousLabel: string;
  deltaLabel: string;
  directionLabel: 'Positive' | 'Negative' | 'Neutral' | 'Increased' | 'Decreased' | 'Unchanged' | 'Unavailable';
  percentLabel: string | null;
  tone: 'positive' | 'negative' | 'neutral' | 'informative' | 'unavailable';
} {
  if (!metric) {
    return {
      currentLabel: 'No data',
      previousLabel: 'No data',
      deltaLabel: 'Unavailable',
      directionLabel: 'Unavailable',
      percentLabel: null,
      tone: 'unavailable',
    };
  }

  const neutralPolarity = options?.neutralPolarity ?? metric.unit === 'h';
  const fmtVal = (v: unknown) => {
    if (!isFiniteNumber(v)) return 'No data';
    return metric.unit === 'h' ? `${v.toFixed(1)}h` : `${Math.round(v)}%`;
  };
  const currentLabel = metric.hasCurrentData ? fmtVal(metric.current) : 'No data';
  const previousLabel = metric.hasPreviousData ? fmtVal(metric.previous) : 'No data';

  if (!metric.available || !isFiniteNumber(metric.absoluteChange)) {
    return {
      currentLabel,
      previousLabel,
      deltaLabel: 'Unavailable',
      directionLabel: 'Unavailable',
      percentLabel: null,
      tone: 'unavailable',
    };
  }

  const abs = metric.absoluteChange;
  const sign = abs > 0 ? '+' : '';
  const deltaLabel = metric.unit === 'h'
    ? `${sign}${abs.toFixed(1)}h`
    : `${sign}${Math.round(abs)} pp`;

  const percentLabel = isFiniteNumber(metric.percentageChange)
    ? `${metric.percentageChange > 0 ? '+' : ''}${metric.percentageChange.toFixed(1)}% relative`
    : null;

  if (neutralPolarity) {
    const directionLabel =
      metric.direction === 'up' ? 'Increased' : metric.direction === 'down' ? 'Decreased' : 'Unchanged';
    const tone = metric.direction === 'neutral' ? 'neutral' : 'informative';
    return { currentLabel, previousLabel, deltaLabel, directionLabel, percentLabel, tone };
  }

  const directionLabel =
    metric.direction === 'up' ? 'Positive' : metric.direction === 'down' ? 'Negative' : 'Neutral';
  const tone = metric.direction === 'up' ? 'positive' : metric.direction === 'down' ? 'negative' : 'neutral';
  return { currentLabel, previousLabel, deltaLabel, directionLabel, percentLabel, tone };
}

type Timeframe = 'today' | 'week' | 'month' | 'custom';

const TIMEFRAME_LABEL: Record<Timeframe, string> = {
  today: 'Today',
  week: 'This week',
  month: 'This month',
  custom: 'Custom range',
};

export function validateCustomDateRange(
  startDate: string,
  endDate: string,
  todayStr: string
): string | null {
  if (!startDate || !endDate) return 'Select both start and end dates.';
  if (startDate > endDate) return 'Start date cannot be after end date.';
  if (endDate > todayStr) return 'Future end dates are not supported.';
  return null;
}

export function shiftDateStr(dateStr: string, deltaDays: number): string {
  const [y, m, d] = dateStr.split('-').map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d + deltaDays));
  return dt.toISOString().slice(0, 10);
}

function parseIsoDateLocal(dateStr: string): Date | undefined {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(dateStr)) return undefined;
  const [y, m, d] = dateStr.split('-').map(Number);
  return new Date(y, m - 1, d);
}

function formatIsoDateLocal(date: Date): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

export function classifyStreakDayState(
  day: ScheduleStreakDay
): 'future' | 'successful' | 'in_progress' | 'unsuccessful' | 'no_eligible' {
  if (day.isFuture) return 'future';
  if (day.isSuccessful) return 'successful';
  if (day.isTodayInProgress) return 'in_progress';
  if (!day.hasEligibleActivities) return 'no_eligible';
  return 'unsuccessful';
}

const PLANNED_FILL = '#78879d';
const ACTUAL_FILL = '#1677f2';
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
  const [customStart, setCustomStart] = useState<string>(() => shiftDateStr(appTodayStr(appTimezone), -6));
  const [customEnd, setCustomEnd] = useState<string>(() => appTodayStr(appTimezone));
  const customRangeError = useMemo(
    () => (timeframe === 'custom' ? validateCustomDateRange(customStart, customEnd, todayStr) : null),
    [timeframe, customStart, customEnd, todayStr]
  );

  const loadAnalytics = useCallback(async (tf: Timeframe, refDate: string, startDate: string, endDate: string) => {
    if (tf === 'custom') {
      const err = validateCustomDateRange(startDate, endDate, refDate);
      if (err) {
        setLoading(false);
        return;
      }
    }
    setLoading(true);
    try {
      await api.reconcileSchedule().catch(() => {});
      const res = await api.getAnalytics(
        tf,
        refDate,
        tf === 'custom' ? { startDate, endDate } : undefined
      );
      setData(res);
    } catch {
      showToast('Failed to compute productivity analytics', 'error');
    } finally {
      setLoading(false);
    }
  }, [showToast]);

  useEffect(() => {
    loadAnalytics(timeframe, todayStr, customStart, customEnd);
  }, [timeframe, todayStr, customStart, customEnd, loadAnalytics]);

  const activeRange = useMemo(() => {
    if (timeframe === 'custom') {
      return { startDate: customStart, endDate: customEnd };
    }
    if (timeframe === 'today') {
      return { startDate: todayStr, endDate: todayStr };
    }
    if (timeframe === 'week') {
      return { startDate: shiftDateStr(todayStr, -6), endDate: todayStr };
    }
    const ym = todayStr.slice(0, 7);
    const first = `${ym}-01`;
    const last = data?.dailyComparison?.[data.dailyComparison.length - 1]?.date ?? todayStr;
    return { startDate: first, endDate: last };
  }, [timeframe, customStart, customEnd, todayStr, data]);

  const handleExport = useCallback((format: 'csv' | 'json') => {
    if (!data) return;
    const opts = {
      startDate: activeRange.startDate,
      endDate: activeRange.endDate,
      timezone: appTimezone,
      timeframeLabel: TIMEFRAME_LABEL[timeframe],
    };
    const baseName = `timeflow-analytics-${activeRange.startDate}-to-${activeRange.endDate}`;
    if (format === 'csv') {
      downloadTextFile(`${baseName}.csv`, buildAnalyticsCsv(data, opts), 'text/csv;charset=utf-8');
      showToast('Exported analytics CSV', 'success');
    } else {
      downloadTextFile(`${baseName}.json`, buildAnalyticsJson(data, opts), 'application/json;charset=utf-8');
      showToast('Exported analytics JSON', 'success');
    }
  }, [data, activeRange, appTimezone, timeframe, showToast]);

  const plannedHoursNum = safeNumber(data?.summary?.totalPlannedMinutes, 0) / 60;
  const actualHoursNum = safeNumber(data?.summary?.totalActualMinutes, 0) / 60;
  const plannedHours = plannedHoursNum.toFixed(1);
  const actualHours = actualHoursNum.toFixed(1);
  const totalActualMins = safeNumber(data?.summary?.totalActualMinutes, 0);
  const actualH = Math.floor(totalActualMins / 60);
  const actualM = totalActualMins % 60;

  const chartDataWeekly = useMemo(() => {
    return (data?.dailyComparison || []).map(d => ({
      name: d.dayName ?? '',
      date: d.date ?? '',
      Planned: Number((safeNumber(d.plannedMinutes, 0) / 60).toFixed(1)),
      Actual: Number((safeNumber(d.actualMinutes, 0) / 60).toFixed(1)),
      isProductive: Boolean(d.isProductive),
    }));
  }, [data]);

  const scheduleRingData = useMemo(() => {
    if (!data?.schedulePerformance) return [];
    const sp = data.schedulePerformance;
    return [
      { name: 'Completed', value: safeNumber(sp.completedActivities, 0), color: '#059669' },
      { name: 'Delayed', value: safeNumber(sp.delayedActivities, 0), color: '#d97706' },
      { name: 'Not Done', value: safeNumber(sp.notDoneActivities, 0), color: '#e11d48' },
      { name: 'Pending', value: safeNumber(sp.pendingActivities, 0), color: '#94a3b8' },
    ].filter(x => x.value > 0);
  }, [data]);

  const pieDataCategory = useMemo(() => {
    return (data?.categoryDistribution || []).map(c => {
      const mins = safeNumber(c.minutes, 0);
      return {
        name: c.categoryName ?? 'Uncategorized',
        value: Number((mins / 60).toFixed(1)),
        minutes: mins,
        color: c.color ?? '#64748b',
        percentage: safeNumber(c.percentage, 0),
      };
    });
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
            {timeframe === 'custom' ? `${customStart} to ${customEnd}` : todayStr} · Schedule performance, schedule-linked work, task completion, and Global Timer tracking.
          </p>
        </div>
        <div className="flex w-full flex-col gap-2 sm:w-auto sm:items-end">
          <SegmentedControl<Timeframe>
            label="Timeframe"
            value={timeframe}
            onChange={setTimeframe}
            className="w-full sm:w-auto"
            options={(['today', 'week', 'month', 'custom'] as const).map(tf => ({
              value: tf,
              label: TIMEFRAME_LABEL[tf],
            }))}
          />
          <div className="flex flex-wrap items-center gap-2">
            <DropdownMenu>
              <DropdownMenuTrigger asChild>
                <Button
                  variant="secondary"
                  size="sm"
                  disabled={!data || loading}
                  aria-label="Export analytics"
                  leadingIcon={<Download className="h-3.5 w-3.5" aria-hidden="true" />}
                  trailingIcon={<ChevronDown className="h-3.5 w-3.5 opacity-70" aria-hidden="true" />}
                >
                  Export
                </Button>
              </DropdownMenuTrigger>
              <DropdownMenuContent align="end">
                <DropdownMenuItem onSelect={() => handleExport('csv')}>
                  <FileSpreadsheet className="h-4 w-4" aria-hidden="true" />
                  <span>Export CSV</span>
                </DropdownMenuItem>
                <DropdownMenuItem onSelect={() => handleExport('json')}>
                  <FileJson className="h-4 w-4" aria-hidden="true" />
                  <span>Export JSON</span>
                </DropdownMenuItem>
              </DropdownMenuContent>
            </DropdownMenu>
          </div>
        </div>
      </div>

      {timeframe === 'custom' && (
        <Card as="section" aria-label="Custom date range selection" className="min-w-0 space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <Popover>
                <PopoverTrigger asChild>
                  <Button
                    variant="secondary"
                    size="sm"
                    aria-label="Select custom date range"
                    leadingIcon={<CalendarRange className="h-4 w-4" aria-hidden="true" />}
                    trailingIcon={<ChevronDown className="h-3.5 w-3.5 opacity-70" aria-hidden="true" />}
                    className="tabular-nums"
                  >
                    {customStart} – {customEnd}
                  </Button>
                </PopoverTrigger>
                <PopoverContent align="start" className="w-auto max-w-[calc(100vw-2rem)] p-0">
                  <Calendar
                    mode="range"
                    selected={{
                      from: parseIsoDateLocal(customStart),
                      to: parseIsoDateLocal(customEnd),
                    }}
                    onSelect={range => {
                      if (!range?.from) return;
                      const fromStr = formatIsoDateLocal(range.from);
                      const toStr = range.to ? formatIsoDateLocal(range.to) : fromStr;
                      setCustomStart(fromStr);
                      setCustomEnd(toStr > todayStr ? todayStr : toStr);
                    }}
                    disabled={{ after: parseIsoDateLocal(todayStr) ?? new Date() }}
                    defaultMonth={parseIsoDateLocal(customEnd || todayStr)}
                    numberOfMonths={1}
                  />
                  <div className="flex flex-wrap items-center gap-1.5 border-t border-border p-2.5">
                    {[
                      { label: 'Last 7d', days: -6 },
                      { label: 'Last 14d', days: -13 },
                      { label: 'Last 30d', days: -29 },
                    ].map(preset => (
                      <Button
                        key={preset.label}
                        size="sm"
                        variant="ghost"
                        onClick={() => {
                          setCustomStart(shiftDateStr(todayStr, preset.days));
                          setCustomEnd(todayStr);
                        }}
                      >
                        {preset.label}
                      </Button>
                    ))}
                  </div>
                </PopoverContent>
              </Popover>
            </div>
            <p className="text-xs text-ink-muted">
              Timezone: <span className="font-medium text-ink">{appTimezone}</span>
            </p>
          </div>
          {customRangeError && (
            <p role="alert" className="text-xs font-medium text-rose-700">
              {customRangeError}
            </p>
          )}
        </Card>
      )}

      {loading ? (
        <LoadingState label="Computing your analytics…" className="min-h-80" />
      ) : customRangeError ? (
        <ErrorState
          title="Invalid custom date range"
          description={customRangeError}
        />
      ) : !data ? (
        <ErrorState
          title="We couldn't compute your analytics"
          description="Check your connection and try again."
          onRetry={() => loadAnalytics(timeframe, todayStr, customStart, customEnd)}
        />
      ) : (
        <>
          {/* 1. Schedule Performance + Completion Ring */}
          <AnalyticsSectionBoundary title="Schedule performance">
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
                      {safeNumber(data.schedulePerformance?.plannedPersonalHours, 0).toFixed(1)}h planned
                    </p>
                  </div>

                  <div className="min-w-0 rounded-card border border-emerald-200 bg-emerald-50/60 p-4 shadow-sm">
                    <dt className="text-xs font-semibold text-emerald-700">Completed</dt>
                    <dd className="mt-1 text-2xl font-bold tabular-nums text-emerald-800">
                      {data.schedulePerformance.completedActivities}
                    </dd>
                    <p className="mt-0.5 text-xs text-emerald-700">
                      {data.schedulePerformance.completionPercentage}% done
                      {(data.schedulePerformance.onTimeCompletedActivities ?? 0) > 0
                        ? ` · ${data.schedulePerformance.onTimeCompletedActivities} on time`
                        : ''}
                    </p>
                  </div>

                  <div className="min-w-0 rounded-card border border-amber-200 bg-amber-50/60 p-4">
                    <dt className="text-xs font-semibold text-amber-700">Delayed</dt>
                    <dd className="mt-1 text-2xl font-bold tabular-nums text-amber-800">
                      {data.schedulePerformance.delayedActivities}
                    </dd>
                    <p className="mt-0.5 text-xs text-amber-700">
                      {(data.schedulePerformance.delayedStartActivities ?? 0) > data.schedulePerformance.delayedActivities
                        ? `${data.schedulePerformance.delayedStartActivities} total delayed starts`
                        : '50% adherence credit'}
                    </p>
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
          </AnalyticsSectionBoundary>

          {/* 1a-2. Period-over-Period Comparison (Weekly & Monthly) */}
          {data.periodComparison && (
            <AnalyticsSectionBoundary title="Period-over-period comparison">
            <Card as="section" aria-labelledby="period-comparison-title" className="min-w-0 space-y-4">
              <SectionHeading
                id="period-comparison-title"
                icon={<TrendingUp />}
                title={data.periodComparison.periodType === 'week' ? 'Week-over-week comparison' : 'Month-over-month comparison'}
                description={`Comparing ${data.periodComparison.currentPeriod?.startDate ?? ''} – ${data.periodComparison.currentPeriod?.endDate ?? ''} against ${data.periodComparison.previousPeriod?.startDate ?? ''} – ${data.periodComparison.previousPeriod?.endDate ?? ''}.`}
              />

              <div className="grid grid-cols-1 gap-3 md:grid-cols-3">
                {(
                  [
                    { key: 'scheduleAdherence', label: 'Schedule adherence', metric: data.periodComparison.scheduleAdherence, neutralPolarity: false },
                    { key: 'actualTrackedHours', label: 'Actual tracked hours', metric: data.periodComparison.actualTrackedHours, neutralPolarity: true },
                    { key: 'taskCompletion', label: 'Task completion', metric: data.periodComparison.taskCompletion, neutralPolarity: false },
                  ] as const
                ).map(item => {
                  const summary = formatComparisonSummary(item.metric, { neutralPolarity: item.neutralPolarity });
                  const direction = item.metric?.direction ?? 'unavailable';
                  const badgeTone =
                    summary.tone === 'positive'
                      ? 'border-emerald-200 bg-emerald-50 text-emerald-700'
                      : summary.tone === 'negative'
                      ? 'border-rose-200 bg-rose-50 text-rose-700'
                      : summary.tone === 'informative'
                      ? 'border-line bg-surface text-ink'
                      : 'border-line bg-surface-sunken text-ink-muted';
                  const badgeText = item.neutralPolarity && summary.tone !== 'unavailable'
                    ? `${summary.directionLabel} (${summary.deltaLabel})`
                    : summary.deltaLabel;
                  return (
                    <div key={item.key} className="min-w-0 rounded-card border border-line bg-surface-sunken/35 p-4">
                      <div className="flex items-start justify-between gap-2">
                        <p className="text-xs font-semibold text-ink-muted">{item.label}</p>
                        <span className={`inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-[11px] font-semibold tabular-nums ${badgeTone}`}>
                          {direction === 'up' && <ArrowUpRight className="h-3 w-3" aria-hidden="true" />}
                          {direction === 'down' && <ArrowDownRight className="h-3 w-3" aria-hidden="true" />}
                          {(direction === 'neutral' || direction === 'unavailable') && <Minus className="h-3 w-3" aria-hidden="true" />}
                          {badgeText}
                        </span>
                      </div>
                      <p className="mt-2 text-2xl font-bold tabular-nums text-ink">{summary.currentLabel}</p>
                      <div className="mt-1 flex flex-wrap items-center justify-between gap-1 text-xs text-ink-muted">
                        <span>Prior: {summary.previousLabel}</span>
                        {summary.percentLabel !== null && (
                          <span className="font-medium tabular-nums">{summary.percentLabel}</span>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            </Card>
            </AnalyticsSectionBoundary>
          )}

          {/* 1a-3. Where Planned Time Is Lost */}
          {data.plannedTimeDiagnostics && (
            <AnalyticsSectionBoundary title="Where planned time is lost">
            <Card as="section" aria-labelledby="planned-time-diagnostics-title" className="min-w-0 space-y-4">
              <SectionHeading
                id="planned-time-diagnostics-title"
                icon={<AlertCircle />}
                title="Where planned time is lost"
                description="Personal activities only (Fixed Commitments and Breaks excluded). Delayed starts are tracked separately from missed (Not Done) activities."
              />

              {data.plannedTimeDiagnostics.totalPersonalActivities === 0 ? (
                <p className="rounded-control bg-surface-sunken px-4 py-6 text-center text-sm text-ink-muted">
                  No personal schedule activities in this period to diagnose.
                </p>
              ) : (
                <div className="space-y-4">
                  <dl className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    <div className="min-w-0 rounded-card border border-rose-200 bg-rose-50/50 p-4">
                      <dt className="text-xs font-semibold text-rose-700">Missed activities (Not Done)</dt>
                      <dd className="mt-1 text-2xl font-bold tabular-nums text-rose-900">
                        {data.plannedTimeDiagnostics.missedActivities}
                        <span className="ml-2 text-sm font-semibold text-rose-700">
                          ({formatMinutesCompact(data.plannedTimeDiagnostics.missedPlannedMinutes)} lost)
                        </span>
                      </dd>
                      <p className="mt-0.5 text-xs text-rose-700">
                        Planned duration of activities that ended as Not Done.
                      </p>
                    </div>

                    <div className="min-w-0 rounded-card border border-amber-200 bg-amber-50/50 p-4">
                      <dt className="text-xs font-semibold text-amber-700">Delayed starts</dt>
                      <dd className="mt-1 text-2xl font-bold tabular-nums text-amber-900">
                        {data.plannedTimeDiagnostics.delayedStartActivities}
                      </dd>
                      <p className="mt-0.5 text-xs text-amber-700">
                        Started late (including activities later completed); tracked as timing, not lost duration.
                      </p>
                    </div>
                  </dl>

                  <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                    <div className="min-w-0 rounded-card border border-line bg-surface-sunken/25 p-4">
                      <h3 className="text-xs font-semibold uppercase tracking-wide text-ink-muted">By schedule category</h3>
                      <div className="mt-3 space-y-2.5">
                        {(data.plannedTimeDiagnostics.byCategory ?? []).map(bucket => (
                          <div key={bucket.key} className="flex items-center justify-between gap-2 text-xs">
                            <div className="flex min-w-0 items-center gap-2">
                              <span
                                className="h-2.5 w-2.5 shrink-0 rounded-full"
                                style={{ backgroundColor: bucket.color ?? '#64748b' }}
                                aria-hidden="true"
                              />
                              <span className="truncate font-medium text-ink">{bucket.label}</span>
                              <span className="text-ink-subtle">({bucket.activityCount})</span>
                            </div>
                            <div className="flex shrink-0 items-center gap-3 tabular-nums text-ink-muted">
                              <span>{formatMinutesCompact(bucket.plannedMinutes)} plan</span>
                              <span className={bucket.missedCount > 0 ? 'font-semibold text-rose-700' : ''}>
                                {bucket.missedCount} missed{bucket.missedPlannedMinutes > 0 ? ` (${formatMinutesCompact(bucket.missedPlannedMinutes)})` : ''}
                              </span>
                              <span className={bucket.delayedStartCount > 0 ? 'font-semibold text-amber-700' : ''}>
                                {bucket.delayedStartCount} delayed
                              </span>
                            </div>
                          </div>
                        ))}
                      </div>
                    </div>

                    <div className="min-w-0 rounded-card border border-line bg-surface-sunken/25 p-4">
                      <h3 className="text-xs font-semibold uppercase tracking-wide text-ink-muted">By time of day</h3>
                      <div className="mt-3 space-y-2.5">
                        {(data.plannedTimeDiagnostics.byTimeOfDay ?? []).map(bucket => (
                          <div key={bucket.key} className="flex items-center justify-between gap-2 text-xs">
                            <div className="flex min-w-0 items-center gap-2">
                              <span className="truncate font-medium text-ink">{bucket.label}</span>
                              <span className="text-ink-subtle">({bucket.activityCount})</span>
                            </div>
                            <div className="flex shrink-0 items-center gap-3 tabular-nums text-ink-muted">
                              <span>{formatMinutesCompact(bucket.plannedMinutes)} plan</span>
                              <span className={bucket.missedCount > 0 ? 'font-semibold text-rose-700' : ''}>
                                {bucket.missedCount} missed{bucket.missedPlannedMinutes > 0 ? ` (${formatMinutesCompact(bucket.missedPlannedMinutes)})` : ''}
                              </span>
                              <span className={bucket.delayedStartCount > 0 ? 'font-semibold text-amber-700' : ''}>
                                {bucket.delayedStartCount} delayed
                              </span>
                            </div>
                          </div>
                        ))}
                      </div>
                    </div>
                  </div>
                </div>
              )}
            </Card>
            </AnalyticsSectionBoundary>
          )}

          {/* 1b. Schedule Streak Section */}
          <AnalyticsSectionBoundary title="Schedule streak">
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

            {(data.scheduleStreak?.thirtyDayHistory ?? data.scheduleStreak?.weeklyHistory ?? []).length > 0 && (
              <div className="space-y-2.5">
                <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-ink-muted">
                  <span className="font-semibold text-ink">
                    {data.scheduleStreak.thirtyDayHistory ? 'Last 30 days' : 'Last 7 days'}
                  </span>
                  <div className="flex flex-wrap items-center gap-3 text-[11px]">
                    <span className="inline-flex items-center gap-1">
                      <span className="h-2.5 w-2.5 rounded-sm border border-emerald-400 bg-emerald-100" aria-hidden="true" />
                      Successful (≥{data.scheduleStreak.thresholdPercentage}%)
                    </span>
                    <span className="inline-flex items-center gap-1">
                      <span className="h-2.5 w-2.5 rounded-sm border border-brand-400 bg-brand-50" aria-hidden="true" />
                      Today in progress
                    </span>
                    <span className="inline-flex items-center gap-1">
                      <span className="h-2.5 w-2.5 rounded-sm border border-rose-300 bg-rose-50" aria-hidden="true" />
                      Below threshold
                    </span>
                    <span className="inline-flex items-center gap-1">
                      <span className="h-2.5 w-2.5 rounded-sm border border-dashed border-line bg-surface-sunken" aria-hidden="true" />
                      No eligible items
                    </span>
                  </div>
                </div>
                <div
                  className="grid grid-cols-5 gap-1.5 rounded-card border border-line bg-surface-sunken/30 p-2 sm:grid-cols-6 sm:gap-2 sm:p-3 md:grid-cols-10"
                  aria-label="30-day schedule streak calendar"
                >
                  {(data.scheduleStreak?.thirtyDayHistory ?? data.scheduleStreak?.weeklyHistory ?? []).map(day => {
                    const state = classifyStreakDayState(day);
                    const cellClass =
                      state === 'successful'
                        ? 'border-emerald-300 bg-emerald-50/80 text-emerald-900 shadow-sm'
                        : state === 'in_progress'
                        ? 'border-brand-400 bg-brand-50/70 text-brand-900 ring-1 ring-brand-300'
                        : state === 'unsuccessful'
                        ? 'border-rose-200 bg-rose-50/60 text-rose-900'
                        : 'border-dashed border-line bg-surface-sunken/40 text-ink-muted opacity-75';
                    const tooltip =
                      state === 'future'
                        ? `${day.date}: Future date`
                        : state === 'in_progress'
                        ? `${day.date}: Today in progress (${day.completedPersonal}/${day.totalPersonal}, ${day.completionPercentage}%)`
                        : day.hasEligibleActivities
                        ? `${day.date}: ${day.completedPersonal}/${day.totalPersonal} (${day.completionPercentage}%)`
                        : `${day.date}: No personal activities`;
                    return (
                      <div
                        key={day.date}
                        title={tooltip}
                        aria-label={tooltip}
                        className={`flex min-h-14 flex-col items-center justify-center rounded-control border p-1.5 text-center ${cellClass}`}
                      >
                        <span className="text-[10px] font-semibold leading-none opacity-80">
                          {day.date.slice(8)} {day.dayName.slice(0, 2)}
                        </span>
                        <span className="mt-1 flex h-5 min-w-5 items-center justify-center text-[11px] font-bold tabular-nums">
                          {state === 'successful' ? (
                            <Check className="h-3.5 w-3.5 text-emerald-700" aria-hidden="true" />
                          ) : state === 'future' ? (
                            '·'
                          ) : day.hasEligibleActivities ? (
                            `${day.completionPercentage}%`
                          ) : (
                            '—'
                          )}
                        </span>
                      </div>
                    );
                  })}
                </div>
              </div>
            )}
          </Card>
          </AnalyticsSectionBoundary>

          {/* 1c. Work Performed Within Schedule */}
          <AnalyticsSectionBoundary title="Work performed within schedule">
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
          </AnalyticsSectionBoundary>

          {/* 2. Task Performance */}
          <AnalyticsSectionBoundary title="Task performance">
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
          </AnalyticsSectionBoundary>

          {/* 3. Actual Time Tracking */}
          <AnalyticsSectionBoundary title="Actual time tracking">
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
          </AnalyticsSectionBoundary>

          {/* 4. Productivity Comparison */}
          <AnalyticsSectionBoundary title="Productivity comparison">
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
                        const diff = Number((safeNumber(row.Actual, 0) - safeNumber(row.Planned, 0)).toFixed(1));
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
            <AnalyticsSectionBoundary title="Data-driven productivity insights">
            <Card as="section" aria-labelledby="insights-title" className="min-w-0">
              <SectionHeading
                id="insights-title"
                icon={<Lightbulb />}
                title="Data-driven productivity insights"
                description={data.consistency?.description ?? ''}
              />

              {(data.insights ?? []).length === 0 ? (
                <p className="mt-4 rounded-control bg-surface-sunken px-4 py-6 text-center text-sm text-ink-muted">
                  No insights yet. Schedule activities, complete tasks, or track time to see them.
                </p>
              ) : (
                <ul className="mt-4 grid grid-cols-1 gap-3 md:grid-cols-2 lg:grid-cols-3">
                  {(data.insights ?? []).map((insight, idx) => (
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
            </AnalyticsSectionBoundary>
          </section>
          </AnalyticsSectionBoundary>
        </>
      )}
    </div>
  );
};
