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
  BarChart3,
  CheckCircle2,
  Clock,
  Flame,
  Lightbulb,
  PieChart as PieIcon,
  Sparkles,
  Trophy,
  Zap,
  TrendingUp,
  Calendar,
  Layers,
} from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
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

// Chart colours meeting WCAG 1.4.11 (3:1 contrast against surface)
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
  const { showToast } = useTimeFlow();
  const [timeframe, setTimeframe] = useState<Timeframe>('week');
  const [data, setData] = useState<ProductivityAnalytics | null>(null);
  const [loading, setLoading] = useState(true);
  const reducedMotion = usePrefersReducedMotion();

  const loadAnalytics = useCallback(async (tf: Timeframe) => {
    setLoading(true);
    try {
      const res = await api.getAnalytics(tf);
      setData(res);
    } catch (e: any) {
      showToast('Failed to compute productivity analytics', 'error');
    } finally {
      setLoading(false);
    }
  }, [showToast]);

  useEffect(() => {
    loadAnalytics(timeframe);
  }, [timeframe, loadAnalytics]);

  const plannedHoursNum = data ? data.summary.totalPlannedMinutes / 60 : 0;
  const actualHoursNum = data ? data.summary.totalActualMinutes / 60 : 0;
  const plannedHours = plannedHoursNum.toFixed(1);
  const actualHours = actualHoursNum.toFixed(1);

  const chartDataWeekly = useMemo(() => {
    return (data?.dailyComparison || []).map(d => ({
      name: d.dayName,
      date: d.date,
      Planned: Number((d.plannedMinutes / 60).toFixed(1)),
      Actual: Number((d.actualMinutes / 60).toFixed(1)),
      isProductive: d.isProductive,
    }));
  }, [data]);

  const pieDataCategory = useMemo(() => {
    return (data?.categoryDistribution || []).map(c => ({
      name: c.categoryName,
      value: Number((c.minutes / 60).toFixed(1)),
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
    <div className="space-y-6 pb-12">
      <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-center">
        <div>
          <h1 className="text-2xl font-bold tracking-tight text-ink sm:text-3xl">Productivity analytics</h1>
          <p className="mt-1 text-sm text-ink-muted">Real data from your completed tasks and logged time records.</p>
        </div>
        <div className="self-start sm:self-center">
          <SegmentedControl<Timeframe>
            label="Timeframe"
            value={timeframe}
            onChange={setTimeframe}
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
          onRetry={() => loadAnalytics(timeframe)}
        />
      ) : (
        <>
          {/* Top Key Metrics Cards — 4 compact stats matching reference */}
          <dl className="grid grid-cols-2 gap-4 lg:grid-cols-4">
            {/* Task Completion */}
            <Card className="flex items-center gap-4 p-4 rounded-2xl">
              <span aria-hidden="true" className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-emerald-50 text-emerald-600">
                <CheckCircle2 className="h-6 w-6" />
              </span>
              <div className="min-w-0">
                <dt className="text-xs font-semibold text-ink-muted">Task completion</dt>
                <dd className="mt-0.5 text-2xl font-bold tabular-nums text-ink">{data.summary.taskCompletionRate}%</dd>
                <div className="mt-1">
                  <ProgressBar value={data.summary.taskCompletionRate} label="Task completion" tone={data.summary.taskCompletionRate >= 75 ? 'success' : 'brand'} />
                </div>
              </div>
            </Card>

            {/* Planned vs Actual */}
            <Card className="flex items-center gap-4 p-4 rounded-2xl">
              <span aria-hidden="true" className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-blue-50 text-blue-600">
                <TrendingUp className="h-6 w-6" />
              </span>
              <div className="min-w-0">
                <dt className="text-xs font-semibold text-ink-muted">Planned vs actual</dt>
                <dd className="mt-0.5 text-2xl font-bold tabular-nums text-ink">{data.summary.plannedVsActualRatio}%</dd>
                <p className="mt-0.5 text-xs font-medium text-blue-600">{plannedHours}h / {actualHours}h</p>
              </div>
            </Card>

            {/* Most Productive */}
            <Card className="flex items-center gap-4 p-4 rounded-2xl">
              <span aria-hidden="true" className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-amber-50 text-amber-600">
                <Trophy className="h-6 w-6" />
              </span>
              <div className="min-w-0">
                <dt className="text-xs font-semibold text-ink-muted">Most productive</dt>
                <dd className="mt-0.5 text-xl font-bold text-ink truncate">{data.summary.mostProductiveDay || 'None yet'}</dd>
                <p className="mt-0.5 text-xs font-medium text-amber-600">Best day</p>
              </div>
            </Card>

            {/* Consistency */}
            <Card className="flex items-center gap-4 p-4 rounded-2xl">
              <span aria-hidden="true" className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-rose-50 text-rose-600">
                <Flame className="h-6 w-6" />
              </span>
              <div className="min-w-0">
                <dt className="text-xs font-semibold text-ink-muted">Consistency</dt>
                <dd className="mt-0.5 text-2xl font-bold tabular-nums text-ink">{data.summary.consistencyScore}%</dd>
                <p className="mt-0.5 text-xs font-medium text-rose-600">{data.summary.consistencyScore >= 70 ? 'High consistency' : 'Moderate'}</p>
              </div>
            </Card>
          </dl>

          {/* Main Visual Charts Section */}
          <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
            {/* Daily Bar Chart */}
            <Card as="section" aria-labelledby="daily-chart-title" className="lg:col-span-2">
              <SectionHeading
                id="daily-chart-title"
                title="Daily time: planned vs actual (hours)"
                description="Scheduled timetable hours compared with actual timer-tracked hours."
                actions={
                  <ul className="flex items-center gap-4 text-xs font-medium text-ink-soft" aria-label="Chart legend">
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
                  <div className="mt-5 h-72 w-full" aria-hidden="true">
                    <ResponsiveContainer width="100%" height="100%">
                      <BarChart accessibilityLayer={false} data={chartDataWeekly} margin={{ top: 10, right: 10, left: -15, bottom: 0 }}>
                        <XAxis dataKey="name" stroke={AXIS_TEXT} tick={{ fill: AXIS_TEXT }} fontSize={12} tickLine={false} />
                        <YAxis stroke={AXIS_TEXT} tick={{ fill: AXIS_TEXT }} fontSize={12} tickLine={false} />
                        <Tooltip contentStyle={TOOLTIP_STYLE} cursor={{ fill: 'rgb(15 23 42 / 0.06)' }} />
                        <Bar dataKey="Planned" fill={PLANNED_FILL} radius={[4, 4, 0, 0]} isAnimationActive={!reducedMotion} />
                        <Bar dataKey="Actual" fill={ACTUAL_FILL} radius={[4, 4, 0, 0]} isAnimationActive={!reducedMotion} />
                      </BarChart>
                    </ResponsiveContainer>
                  </div>
                  {/* Accessible tabular alternative */}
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
                  className="mt-4 h-72 justify-center"
                  icon={<Clock />}
                  title="No hours recorded"
                  description="No planned or actual hours were recorded in this timeframe."
                />
              )}
            </Card>

            {/* Category Donut & Breakdown */}
            <Card as="section" aria-labelledby="category-chart-title" className="flex flex-col">
              <SectionHeading
                id="category-chart-title"
                title="Category allocation"
                description="Where your actual time is invested."
              />

              {pieDataCategory.length === 0 ? (
                <p className="mt-4 flex flex-1 items-center justify-center rounded-control bg-surface-sunken p-6 text-center text-sm text-ink-muted">
                  No actual time logged by category yet.
                </p>
              ) : (
                <>
                  <div className="mt-4 h-52 w-full" aria-hidden="true">
                    <ResponsiveContainer width="100%" height="100%">
                      <PieChart accessibilityLayer={false}>
                        <Pie
                          rootTabIndex={-1}
                          data={pieDataCategory}
                          innerRadius={48}
                          outerRadius={75}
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
                  </div>

                  {/* Detailed category list with mini progress indicators */}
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
          </div>

          {/* Time by Activity Source (mutually exclusive) */}
          <Card as="section" aria-labelledby="source-breakdown-title" className="space-y-4">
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
              <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-5">
                {sourceBreakdown.map(src => (
                  <div key={src.key} className="rounded-card border border-line bg-surface-sunken/40 p-3.5 space-y-2">
                    <div className="flex items-center justify-between gap-2 text-xs">
                      <span className="flex items-center gap-1.5 font-semibold text-ink">
                        <span aria-hidden="true" className="h-2.5 w-2.5 rounded-full" style={{ backgroundColor: src.color }} />
                        {src.label}
                      </span>
                      <span className="tabular-nums font-semibold text-ink-soft">{src.percentage}%</span>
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

          {/* Daily Schedule Adherence Table / Grid */}
          {chartDataWeekly.length > 0 && (
            <Card as="section" aria-labelledby="schedule-table-title" className="space-y-4">
              <SectionHeading
                id="schedule-table-title"
                title="Daily breakdown & adherence"
                description="Day-by-day comparison of scheduled commitments vs real tracked productivity."
              />

              <div className="overflow-x-auto rounded-control border border-line">
                <table className="w-full text-left text-sm">
                  <thead className="border-b border-line bg-surface-sunken/60 text-xs font-semibold text-ink-muted">
                    <tr>
                      <th scope="col" className="px-4 py-3">Day</th>
                      <th scope="col" className="px-4 py-3">Date</th>
                      <th scope="col" className="px-4 py-3 tabular-nums">Planned hours</th>
                      <th scope="col" className="px-4 py-3 tabular-nums">Actual tracked</th>
                      <th scope="col" className="px-4 py-3 tabular-nums">Difference</th>
                      <th scope="col" className="px-4 py-3">Productivity status</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-line bg-surface">
                    {chartDataWeekly.map((row, idx) => {
                      const diff = Number((row.Actual - row.Planned).toFixed(1));
                      return (
                        <tr key={idx} className="hover:bg-surface-sunken/40 transition-colors">
                          <td className="px-4 py-3 font-semibold text-ink">{row.name}</td>
                          <td className="px-4 py-3 text-xs text-ink-muted tabular-nums">{row.date || '—'}</td>
                          <td className="px-4 py-3 font-medium tabular-nums text-ink-soft">{row.Planned}h</td>
                          <td className="px-4 py-3 font-semibold tabular-nums text-brand-700">{row.Actual}h</td>
                          <td className="px-4 py-3 tabular-nums">
                            {diff > 0 ? (
                              <span className="font-semibold text-emerald-700">+{diff}h</span>
                            ) : diff < 0 ? (
                              <span className="font-medium text-amber-700">{diff}h</span>
                            ) : (
                              <span className="text-ink-muted">0.0h</span>
                            )}
                          </td>
                          <td className="px-4 py-3">
                            {row.isProductive ? (
                              <Badge tone="success">Productive</Badge>
                            ) : row.Actual > 0 ? (
                              <Badge tone="brand">Active</Badge>
                            ) : (
                              <Badge tone="neutral">No activity</Badge>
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
          <Card as="section" aria-labelledby="insights-title">
            <SectionHeading
              id="insights-title"
              icon={<Lightbulb />}
              title="Data-driven productivity insights"
              description="Recommendations generated strictly from your real schedule adherence and completion numbers."
            />

            {data.insights.length === 0 ? (
              <p className="mt-4 rounded-control bg-surface-sunken px-4 py-6 text-center text-sm text-ink-muted">
                No insights yet. Log some time and complete a few tasks to see them.
              </p>
            ) : (
              <ul className="mt-4 grid grid-cols-1 gap-4 md:grid-cols-2 lg:grid-cols-3">
                {data.insights.map((insight, idx) => (
                  <li
                    key={idx}
                    className="flex items-start gap-3 rounded-card border border-line bg-surface-sunken/40 p-4 transition-all hover:bg-surface hover:shadow-card"
                  >
                    <span aria-hidden="true" className="mt-0.5 shrink-0 rounded-control bg-brand-50 p-2 text-brand-700">
                      <Zap className="h-4 w-4" />
                    </span>
                    <p className="text-sm leading-relaxed text-ink-soft">{insight}</p>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </>
      )}
    </div>
  );
};
