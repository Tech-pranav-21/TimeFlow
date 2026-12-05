import React, { useState, useEffect, useCallback, useMemo } from 'react';
import {
  CheckCircle2,
  Circle,
  Calendar,
  ArrowRight,
  Play,
  Palmtree,
  CheckSquare,
  Clock,
  Plus,
  BarChart3,
  Check,
  ChevronRight,
  Flame,
} from 'lucide-react';
import {
  BarChart,
  Bar,
  XAxis,
  YAxis,
  Tooltip,
  ResponsiveContainer,
} from 'recharts';
import { api } from '../../api.js';
import { useAuth } from '../../context/AuthContext.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { formatTimeOfDay, formatTimeRange } from '../../lib/userPreferences.js';
import { appCurrentHhMm, appTodayStr } from '../../lib/appDate.js';
import { canUpdateActivityStatus, normalizeTimetableEntry } from '../../lib/dailySchedule.js';
import type { DashboardData, PersonalActivityStatus, Task, TimetableEntry } from '../../types.js';
import { MonthRolloverModal } from '../modals/MonthRolloverModal.js';
import { HolidayPromptModal } from '../modals/HolidayPromptModal.js';
import { ScheduleLinkedActivityModal } from '../modals/ScheduleLinkedActivityModal.js';
import { ScheduleExecutionControls, ScheduleTypeBadge } from '../timetable/ScheduleStatusControls.js';
import {
  Badge,
  Button,
  CategoryChip,
  Card,
  EmptyState,
  ErrorState,
  IconButton,
  LoadingState,
  PageHeader,
  PriorityBadge,
  cn,
} from '../ui/index.js';

export function isFirstUseDashboard(data: DashboardData): boolean {
  return (
    data.totalTasksCount === 0 &&
    data.todaySchedule.length === 0 &&
    data.plannedTimeMinutes === 0 &&
    data.actualTimeMinutes === 0
  );
}

/** "2026-10-16" -> "October 16, 2026" */
function formattedLongDate(isoDate: string): string {
  const d = new Date(`${isoDate}T12:00:00`);
  return Number.isNaN(d.getTime())
    ? isoDate
    : d.toLocaleDateString('en-US', { month: 'long', day: 'numeric', year: 'numeric' });
}

function getTimeOfDayGreeting(): string {
  const hour = new Date().getHours();
  if (hour < 12) return 'morning';
  if (hour < 17) return 'afternoon';
  return 'evening';
}

function parseHHmmMinutes(timeStr?: string): number | null {
  if (!timeStr) return null;
  const match = timeStr.trim().match(/^(\d{1,2}):(\d{2})$/);
  if (!match) return null;
  const h = Number(match[1]);
  const m = Number(match[2]);
  if (h < 0 || h > 23 || m < 0 || m > 59) return null;
  return h * 60 + m;
}

export function formatBlockDuration(startTime?: string, endTime?: string): string {
  const start = parseHHmmMinutes(startTime);
  const endRaw = parseHHmmMinutes(endTime);
  if (start === null || endRaw === null) return '—';
  let diff = endRaw - start;
  if (diff <= 0) diff += 24 * 60;
  const hours = Math.floor(diff / 60);
  const mins = diff % 60;
  if (hours > 0 && mins > 0) return `${hours}h ${mins}m`;
  if (hours > 0) return `${hours}h`;
  return `${mins}m`;
}

export function computeFocusScore(
  data: Pick<DashboardData, 'completionPercentage' | 'plannedVsActualRatio' | 'totalTasksCount' | 'plannedTimeMinutes' | 'actualTimeMinutes'>
): number {
  const hasTasks = data.totalTasksCount > 0;
  const hasSchedule = data.plannedTimeMinutes > 0;
  if (!hasTasks && !hasSchedule) {
    return 0;
  }
  const taskScore = Math.min(100, Math.max(0, data.completionPercentage));
  const plannedScore = Math.min(100, Math.max(0, data.plannedVsActualRatio));
  if (hasTasks && hasSchedule) {
    return Math.round(taskScore * 0.5 + plannedScore * 0.5);
  }
  return Math.round(hasTasks ? taskScore : plannedScore);
}

export function focusScoreLabel(
  data: Pick<DashboardData, 'totalTasksCount' | 'plannedTimeMinutes' | 'actualTimeMinutes'>,
  score: number
): string {
  if (data.totalTasksCount === 0 && data.plannedTimeMinutes === 0 && data.actualTimeMinutes === 0) {
    return 'No activity yet';
  }
  if (score >= 75) return 'Good progress';
  if (score >= 40) return 'Building momentum';
  return 'Needs focus';
}

function minuteOfDayInTimezone(isoString: string, timeZone?: string | null): number | null {
  const date = new Date(isoString);
  if (Number.isNaN(date.getTime())) return null;
  try {
    const parts = new Intl.DateTimeFormat('en-GB', {
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
      ...(timeZone ? { timeZone } : {}),
    }).formatToParts(date);
    const h = Number(parts.find(p => p.type === 'hour')?.value ?? '0') % 24;
    const m = Number(parts.find(p => p.type === 'minute')?.value ?? '0');
    return h * 60 + m;
  } catch {
    return date.getHours() * 60 + date.getMinutes();
  }
}

export function buildProductivityChartData(
  data: Pick<DashboardData, 'todaySchedule' | 'todayRecords'>,
  timeZone?: string | null
): Array<{ name: string; Planned: number; Actual: number }> {
  const buckets = [
    { label: '6AM', start: 6 * 60, end: 9 * 60 },
    { label: '9AM', start: 9 * 60, end: 12 * 60 },
    { label: '12PM', start: 12 * 60, end: 15 * 60 },
    { label: '3PM', start: 15 * 60, end: 18 * 60 },
    { label: '6PM', start: 18 * 60, end: 21 * 60 },
    { label: '9PM', start: 21 * 60, end: 24 * 60 },
  ];

  const plannedPerBucket = [0, 0, 0, 0, 0, 0];
  for (const item of data.todaySchedule) {
    const startMin = parseHHmmMinutes(item.startTime);
    let endMin = parseHHmmMinutes(item.endTime);
    if (startMin === null || endMin === null) continue;
    if (endMin <= startMin) endMin += 24 * 60;

    buckets.forEach((b, idx) => {
      const overlap = Math.max(0, Math.min(endMin, b.end) - Math.max(startMin, b.start));
      plannedPerBucket[idx] += overlap / 60;
    });
  }

  const actualPerBucket = [0, 0, 0, 0, 0, 0];
  for (const rec of data.todayRecords ?? []) {
    if (rec.actualMinutes <= 0) continue;
    const startMin = minuteOfDayInTimezone(rec.startTime, timeZone);
    if (startMin === null) continue;
    const rawEndMin = minuteOfDayInTimezone(rec.endTime, timeZone);
    // Cap plotted interval to actualMinutes so paused gaps aren't plotted as active work
    const endMin = rawEndMin !== null && rawEndMin >= startMin
      ? Math.min(rawEndMin, startMin + rec.actualMinutes)
      : startMin + rec.actualMinutes;

    buckets.forEach((b, idx) => {
      const overlap = Math.max(0, Math.min(endMin, b.end) - Math.max(startMin, b.start));
      actualPerBucket[idx] += overlap / 60;
    });
  }

  return buckets.map((b, idx) => ({
    name: b.label,
    Planned: Number(plannedPerBucket[idx].toFixed(1)),
    Actual: Number(actualPerBucket[idx].toFixed(1)),
  }));
}

/** Returns elapsed percent for a scheduled focus block when its range is available. */
function getFocusProgress(timeRange: string, remainingMinutes?: number): number {
  if (remainingMinutes === undefined) return 0;
  const times = [...timeRange.matchAll(/(\d{1,2}):(\d{2})\s*(am|pm)?/gi)].slice(0, 2);
  if (times.length < 2) return 0;
  const toMinutes = (match: RegExpMatchArray) => {
    let hour = Number(match[1]);
    const minute = Number(match[2]);
    const period = match[3]?.toLowerCase();
    if (period === 'pm' && hour !== 12) hour += 12;
    if (period === 'am' && hour === 12) hour = 0;
    return hour * 60 + minute;
  };
  const start = toMinutes(times[0]);
  let end = toMinutes(times[1]);
  if (end <= start) end += 24 * 60;
  return Math.max(0, Math.min(100, Math.round((1 - remainingMinutes / (end - start)) * 100)));
}

export const DashboardView: React.FC = () => {
  const { user } = useAuth();
  const {
    setActiveTab,
    activeTimer,
    timerBusy,
    startTimer,
    setIsAddTaskOpen,
    setIsAddActivityOpen,
    showToast,
    appTimezone,
    timeFormat,
    profile,
  } = useTimeFlow();

  const [data, setData] = useState<DashboardData | null>(null);
  const [loading, setLoading] = useState(true);
  const [statusUpdatingId, setStatusUpdatingId] = useState<string | null>(null);
  const [nowHhMm, setNowHhMm] = useState<string>(() => appCurrentHhMm(appTimezone));

  // Modals for prompt transitions
  const [showRolloverModal, setShowRolloverModal] = useState(false);
  const [showHolidayModal, setShowHolidayModal] = useState(false);
  const [linkedActivityEntry, setLinkedActivityEntry] = useState<TimetableEntry | null>(null);

  const dashboardTargetDate = useMemo(() => appTodayStr(appTimezone), [appTimezone]);

  const loadDashboard = useCallback(async () => {
    try {
      const res = await api.getDashboard(dashboardTargetDate);
      setData({
        ...res,
        todaySchedule: (res.todaySchedule || []).map(normalizeTimetableEntry),
      });
      if (res.monthRolloverPromptNeeded) {
        setShowRolloverModal(true);
      }
      if (res.holidayPromptNeededForTomorrow && !res.holidayPromptNeededForTomorrow.alreadyAnswered) {
        setShowHolidayModal(true);
      }
    } catch (e: any) {
      console.error('Failed to load dashboard:', e);
    } finally {
      setLoading(false);
    }
  }, [dashboardTargetDate]);

  useEffect(() => {
    loadDashboard();

    const handleRefresh = () => {
      loadDashboard();
    };
    window.addEventListener('timeflow_timetable_updated', handleRefresh);
    window.addEventListener('timeflow_task_updated', handleRefresh);
    window.addEventListener('timeflow_record_updated', handleRefresh);

    return () => {
      window.removeEventListener('timeflow_timetable_updated', handleRefresh);
      window.removeEventListener('timeflow_task_updated', handleRefresh);
      window.removeEventListener('timeflow_record_updated', handleRefresh);
    };
  }, [loadDashboard]);


  const handleTaskToggle = async (task: Task) => {
    const newStatus = task.status === 'completed' ? 'pending' : 'completed';
    try {
      await api.updateTaskStatus(task.id, newStatus);
      showToast(
        newStatus === 'completed' ? `Completed "${task.title}"!` : `Marked "${task.title}" as pending.`,
        'success'
      );
      window.dispatchEvent(new CustomEvent('timeflow_task_updated'));
      loadDashboard();
    } catch (e: any) {
      showToast(e.message || 'Failed to update task', 'error');
    }
  };

  const handleStartTaskTimer = (task: Task) => {
    startTimer({
      title: task.title,
      taskId: task.id,
      categoryId: task.categoryId,
      plannedMinutes: task.estimatedTimeMinutes || 30,
    });
  };

  useEffect(() => {
    setNowHhMm(appCurrentHhMm(appTimezone));
    api.reconcileSchedule()
      .then(res => {
        if (res.updatedCount > 0) {
          loadDashboard();
        }
      })
      .catch(() => {});

    const interval = window.setInterval(() => {
      setNowHhMm(appCurrentHhMm(appTimezone));
      api.reconcileSchedule()
        .then(res => {
          if (res.updatedCount > 0) {
            loadDashboard();
          }
        })
        .catch(() => {});
    }, 30000);
    return () => window.clearInterval(interval);
  }, [appTimezone, loadDashboard]);

  const handleStartTodaySchedule = async (item: TimetableEntry) => {
    if (!data || !canUpdateActivityStatus(item.scheduleType)) {
      return;
    }
    setStatusUpdatingId(item.id);
    try {
      if (item.isHolidayEntry || data.isHolidayToday) {
        const updated = await api.startHolidayEntry(item.id, data.currentDate);
        setData(prev =>
          prev
            ? {
                ...prev,
                todaySchedule: prev.todaySchedule.map(e =>
                  e.id === item.id
                    ? {
                        ...e,
                        status: updated.status,
                        startedAt: updated.startedAt,
                        completedAt: updated.completedAt,
                        executionTiming: updated.executionTiming,
                      }
                    : e
                ),
              }
            : prev
        );
        showToast(
          updated.executionTiming === 'delayed'
            ? `Started "${item.title}" (Delayed)`
            : `Started "${item.title}" (On Time)`,
          'success'
        );
      } else {
        const updated = normalizeTimetableEntry(await api.startTimetableEntry(item.id));
        setData(prev =>
          prev
            ? {
                ...prev,
                todaySchedule: prev.todaySchedule.map(e =>
                  e.id === item.id ? { ...e, ...updated } : e
                ),
              }
            : prev
        );
        showToast(
          updated.executionTiming === 'delayed'
            ? `Started "${item.title}" (Delayed)`
            : `Started "${item.title}" (On Time)`,
          'success'
        );
      }
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
    } catch (e: any) {
      showToast(e.message || 'Failed to start activity', 'error');
    } finally {
      setStatusUpdatingId(null);
    }
  };

  const handleUpdateTodayScheduleStatus = async (
    item: TimetableEntry,
    nextStatus: PersonalActivityStatus
  ) => {
    if (!data || !canUpdateActivityStatus(item.scheduleType)) {
      return;
    }
    setStatusUpdatingId(item.id);
    try {
      if (item.isHolidayEntry || data.isHolidayToday) {
        const updated = await api.updateHolidayEntryStatus(item.id, data.currentDate, nextStatus);
        setData(prev =>
          prev
            ? {
                ...prev,
                todaySchedule: prev.todaySchedule.map(e =>
                  e.id === item.id ? { ...e, status: updated.status } : e
                ),
              }
            : prev
        );
      } else {
        const updated = normalizeTimetableEntry(
          await api.updateTimetableEntryStatus(item.id, nextStatus)
        );
        setData(prev =>
          prev
            ? {
                ...prev,
                todaySchedule: prev.todaySchedule.map(e =>
                  e.id === item.id ? { ...e, status: updated.status } : e
                ),
              }
            : prev
        );
      }
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
    } catch (e: any) {
      showToast(e.message || 'Failed to update activity status', 'error');
    } finally {
      setStatusUpdatingId(null);
    }
  };

  // Compute hourly intervals for productivity chart from real todaySchedule & todayRecords
  const chartData = useMemo(() => {
    if (!data) return [];
    return buildProductivityChartData(data, appTimezone);
  }, [data, appTimezone]);

  const hasChartData = chartData.some(d => d.Planned > 0 || d.Actual > 0);

  if (loading) {
    return (
      <div className="space-y-6">
        <PageHeader title="Dashboard" description="Your day at a glance." />
        <LoadingState skeleton label="Loading your dashboard…" />
      </div>
    );
  }

  if (!data) {
    return (
      <div className="space-y-6">
        <PageHeader title="Dashboard" description="Your day at a glance." />
        <ErrorState
          title="We couldn't load your dashboard"
          description="Check your connection and try again."
          onRetry={() => {
            setLoading(true);
            loadDashboard();
          }}
        />
      </div>
    );
  }

  const plannedHours = Math.floor(data.plannedTimeMinutes / 60);
  const plannedMins = data.plannedTimeMinutes % 60;
  const actualHours = Math.floor(data.actualTimeMinutes / 60);
  const actualMins = data.actualTimeMinutes % 60;

  const focusScore = computeFocusScore(data);
  const focusSummary = focusScoreLabel(data, focusScore);

  const firstName =
    profile?.fullName?.trim().split(' ')[0] || user?.username || '';
  const greeting = getTimeOfDayGreeting();
  const focusProgress = data.currentActivity
    ? getFocusProgress(data.currentActivity.timeRange, data.currentActivity.remainingMinutes)
    : 0;

  return (
    <div className="space-y-5 pb-8">
      {/* Modals for Business Rules */}
      {showRolloverModal && data.monthRolloverPromptNeeded && (
        <MonthRolloverModal
          currentMonth={data.monthRolloverPromptNeeded.currentMonth}
          nextMonth={data.monthRolloverPromptNeeded.nextMonth}
          onClose={() => setShowRolloverModal(false)}
          onResolved={() => {
            setShowRolloverModal(false);
            loadDashboard();
          }}
        />
      )}

      {showHolidayModal && data.holidayPromptNeededForTomorrow && (
        <HolidayPromptModal
          date={data.holidayPromptNeededForTomorrow.date}
          onClose={() => setShowHolidayModal(false)}
          onResolved={() => {
            setShowHolidayModal(false);
            loadDashboard();
          }}
        />
      )}

      {/* Top Greeting Header Row matching reference */}
      <div className="flex flex-col justify-between gap-3 sm:flex-row sm:items-center">
        <div>
          <h1 className="text-2xl font-bold tracking-tight text-ink">
            Good {greeting}{firstName ? `, ${firstName}` : ''} 👋
          </h1>
          <p className="mt-1 text-sm text-ink-muted">
            Here&apos;s your progress and plan for today, {formattedLongDate(data.currentDate)}.
          </p>
        </div>

        <div className="grid grid-cols-2 gap-2 sm:flex sm:flex-wrap sm:items-center">
          <Button
            size="md"
            leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />}
            onClick={() => setIsAddTaskOpen(true)}
            className="w-full rounded-lg sm:w-auto"
          >
            New task
          </Button>
          <Button
            variant="secondary"
            size="md"
            leadingIcon={<Calendar aria-hidden="true" className="h-4 w-4" />}
            onClick={() => setIsAddActivityOpen(true)}
            className="w-full rounded-lg sm:w-auto"
          >
            Add schedule
          </Button>
        </div>
      </div>

      {data.isHolidayToday && (
        <div className="flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-4 py-2.5 text-sm font-semibold text-amber-900">
          <Palmtree className="h-4 w-4 text-amber-600" />
          Holiday mode active for today. Your holiday schedule rules are applied.
        </div>
      )}

      {/* 4 Stat Metric Cards in a single row matching reference */}
      <div className="grid grid-cols-1 gap-3 min-[360px]:grid-cols-2 lg:grid-cols-4 lg:gap-4">
        {/* Card 1: Tasks today */}
        <Card className="flex items-center gap-2.5 border-emerald-200/80 bg-emerald-50/25 p-3 transition-all hover:shadow-lift sm:gap-3 sm:p-4">
          <span
            aria-hidden="true"
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-metric-tasks-bg text-metric-tasks sm:h-10 sm:w-10"
          >
            <Check className="h-5 w-5 stroke-[2.5] sm:h-6 sm:w-6" />
          </span>
          <div className="min-w-0">
            <p className="truncate text-xs font-semibold text-ink-muted">Tasks today</p>
            <p className="mt-0.5 text-lg font-bold tracking-tight tabular-nums text-ink sm:text-xl">
              {data.completedTasksCount} / {data.totalTasksCount}
            </p>
            <p className="truncate text-xs font-medium text-emerald-600 dark:text-emerald-400">
              {data.completionPercentage}% completed
            </p>
          </div>
        </Card>

        {/* Card 2: Planned time */}
        <Card className="flex items-center gap-2.5 border-brand-200/80 bg-brand-50/25 p-3 transition-all hover:shadow-lift sm:gap-3 sm:p-4">
          <span
            aria-hidden="true"
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-metric-planned-bg text-metric-planned sm:h-10 sm:w-10"
          >
            <Calendar className="h-5 w-5 stroke-[2.2] sm:h-6 sm:w-6" />
          </span>
          <div className="min-w-0">
            <p className="truncate text-xs font-semibold text-ink-muted">Planned time</p>
            <p className="mt-0.5 text-lg font-bold tracking-tight tabular-nums text-ink sm:text-xl">
              {plannedHours}h {plannedMins}m
            </p>
            <p className="truncate text-xs font-medium text-ink-muted">Today&apos;s schedule</p>
          </div>
        </Card>

        {/* Card 3: Actual time */}
        <Card className="flex items-center gap-2.5 border-orange-200/80 bg-orange-50/25 p-3 transition-all hover:shadow-lift sm:gap-3 sm:p-4">
          <span
            aria-hidden="true"
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-metric-actual-bg text-metric-actual sm:h-10 sm:w-10"
          >
            <Clock className="h-5 w-5 stroke-[2.2] sm:h-6 sm:w-6" />
          </span>
          <div className="min-w-0">
            <p className="truncate text-xs font-semibold text-ink-muted">Actual time</p>
            <p className="mt-0.5 text-lg font-bold tracking-tight tabular-nums text-ink sm:text-xl">
              {actualHours}h {actualMins}m
            </p>
            <p className="truncate text-xs font-medium text-amber-600 dark:text-amber-400">
              {data.plannedVsActualRatio}% of planned
            </p>
          </div>
        </Card>

        {/* Card 4: Focus score */}
        <Card className="flex items-center gap-2.5 border-cyan-200/80 bg-cyan-50/25 p-3 transition-all hover:shadow-lift sm:gap-3 sm:p-4">
          <span
            aria-hidden="true"
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-metric-focus-bg text-metric-focus sm:h-10 sm:w-10"
          >
            <BarChart3 className="h-5 w-5 stroke-[2.2] sm:h-6 sm:w-6" />
          </span>
          <div className="min-w-0">
            <p className="truncate text-xs font-semibold text-ink-muted">Focus score</p>
            <p className="mt-0.5 text-lg font-bold tracking-tight tabular-nums text-ink sm:text-xl">
              {focusScore}%
            </p>
            <p className="truncate text-xs font-medium text-cyan-600 dark:text-cyan-400">{focusSummary}</p>
          </div>
        </Card>
      </div>

      {/* Compact Schedule Streak Card */}
      {data.scheduleStreak && (
        <button
          type="button"
          onClick={() => setActiveTab('analytics')}
          className="w-full text-left rounded-xl border border-rose-200/80 bg-rose-50/25 p-3.5 shadow-card transition-all hover:border-brand-300 hover:shadow-lift focus:outline-none focus-visible:ring-2 focus-visible:ring-brand-500 sm:p-4"
        >
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex items-center gap-3 min-w-0">
              <span
                aria-hidden="true"
                className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-rose-50 text-rose-600 dark:bg-rose-950/60 dark:text-rose-300"
              >
                <Flame className="h-5 w-5" />
              </span>
              <div className="min-w-0">
                <p className="text-xs font-semibold text-ink-muted">Schedule streak</p>
                <p className="mt-0.5 text-lg font-bold tracking-tight tabular-nums text-ink">
                  {data.scheduleStreak.currentStreak}{' '}
                  {data.scheduleStreak.currentStreak === 1 ? 'Day' : 'Days'}
                </p>
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-4 text-xs sm:gap-6">
              <div>
                <span className="text-ink-muted">Longest</span>
                <p className="font-semibold tabular-nums text-ink">
                  {data.scheduleStreak.longestStreak}{' '}
                  {data.scheduleStreak.longestStreak === 1 ? 'day' : 'days'}
                </p>
              </div>
              <div>
                <span className="text-ink-muted">Today&apos;s schedule</span>
                <p className="font-semibold tabular-nums text-ink">
                  {data.scheduleStreak.todayTotalPersonal > 0
                    ? `${data.scheduleStreak.todayCompletionPercentage}% (${data.scheduleStreak.todayCompletedPersonal}/${data.scheduleStreak.todayTotalPersonal})`
                    : 'No personal blocks'}
                </p>
              </div>
              <span className="inline-flex items-center gap-1 font-semibold text-brand-700">
                Details <ChevronRight className="h-4 w-4" aria-hidden="true" />
              </span>
            </div>
          </div>
        </button>
      )}

      {/* Middle Row: Current focus & Today's schedule */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
        {/* Left: Current Focus Card */}
        <Card className="flex flex-col justify-between self-start rounded-xl p-4 lg:col-span-6">
          <div>
            <div className="flex items-center gap-2">
              <span
                aria-hidden="true"
                className="flex h-8 w-8 items-center justify-center rounded-lg bg-metric-current-bg text-metric-current"
              >
                <Play className="h-4 w-4 fill-current ml-0.5" />
              </span>
              <span className="text-xs font-bold uppercase tracking-wider text-metric-current">
                Current focus
              </span>
            </div>

            <div className="mt-3">
              <h2 className="text-xl font-bold tracking-tight text-ink sm:text-2xl">
                {data.currentActivity ? data.currentActivity.title : 'No active focus'}
              </h2>
              <div className="mt-2 flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-ink-muted">
                {data.currentActivity ? (
                  <>
                    <span>
                      Planned: {formatTimeRange(data.currentActivity.timeRange, timeFormat)}
                    </span>
                    {data.currentActivity.remainingMinutes !== undefined && (
                      <span className="text-ink-subtle">
                        {data.currentActivity.remainingMinutes}m remaining
                      </span>
                    )}
                  </>
                ) : (
                  <span>No timetable block or task scheduled right now</span>
                )}
              </div>
              {data.currentActivity && (
                <div className="mt-4" aria-label={`${focusProgress}% of current focus complete`}>
                  <div className="h-1.5 overflow-hidden rounded-full bg-brand-100">
                    <div className="h-full rounded-full bg-brand-600 transition-[width]" style={{ width: `${focusProgress}%` }} />
                  </div>
                </div>
              )}
            </div>
          </div>

          <div className="mt-4 flex flex-wrap items-center gap-2 border-t border-line pt-3">
            <Button
              size="md"
              disabled={timerBusy}
              leadingIcon={<Play aria-hidden="true" className="h-4 w-4 fill-current" />}
              onClick={() => {
                if (data.currentActivity && data.currentActivity.type !== 'free') {
                  startTimer({
                    title: data.currentActivity.title,
                    timetableEntryId: data.currentActivity.isHolidayEntry ? undefined : data.currentActivity.timetableEntryId,
                    learningAreaId: data.currentActivity.isHolidayEntry ? undefined : data.currentActivity.learningAreaId,
                    roadmapTopicId: data.currentActivity.isHolidayEntry ? undefined : data.currentActivity.roadmapTopicId,
                    categoryId: data.currentActivity.category?.id || '',
                    plannedMinutes: data.currentActivity.remainingMinutes || 45,
                  });
                } else {
                  setActiveTab('tracking');
                }
              }}
              className="flex-1 rounded-lg sm:flex-none"
            >
              Start tracking
            </Button>
            <Button
              variant="secondary"
              size="md"
              onClick={() => setActiveTab('timetable')}
              className="flex-1 rounded-lg sm:flex-none"
            >
              View details
            </Button>
          </div>
        </Card>

        {/* Right: Today's Schedule Card */}
        <Card className="flex flex-col self-start rounded-xl p-4 lg:col-span-6">
          <div className="flex items-center justify-between pb-3 border-b border-line">
            <div className="flex items-center gap-2">
              <Calendar className="h-4 w-4 text-blue-600" />
              <h2 className="text-base font-bold text-ink">Today&apos;s schedule</h2>
            </div>
            <button
              type="button"
              onClick={() => setActiveTab('timetable')}
              className="flex min-h-11 items-center px-2 -mr-2 text-xs font-semibold text-blue-600 hover:text-blue-700 hover:underline sm:min-h-0 sm:px-0 sm:mr-0"
            >
              View timetable
            </button>
          </div>

          <div className="mt-3 max-h-72 overflow-y-auto">
            {data.todaySchedule.length === 0 ? (
              <EmptyState
                icon={<Calendar />}
                title="No schedule blocks today"
                description="Set up your study blocks in the Timetable planner."
                action={
                  <Button size="sm" variant="secondary" onClick={() => setActiveTab('timetable')}>
                    Set up timetable
                  </Button>
                }
                className="!px-4 !py-3 [&>span]:!mb-1.5 [&>span]:h-8 [&>span]:w-8 [&>span>svg]:h-4 [&>span>svg]:w-4 [&>div]:!mt-2.5"
              />
            ) : (
              <ul className="space-y-2">
                {data.todaySchedule.map((rawItem, index) => {
                  const item = normalizeTimetableEntry(rawItem);
                  const isPersonal = canUpdateActivityStatus(item.scheduleType);
                  const dotColors = ['#10b981', '#3b82f6', '#f59e0b', '#8b5cf6', '#ec4899'];
                  const dotColor = item.category?.color || dotColors[index % dotColors.length];

                  return (
                    <li key={item.id} className="relative space-y-2 rounded-control border border-line bg-surface-sunken/30 p-3 text-sm">
                      <span
                        aria-hidden="true"
                        className="absolute bottom-3 left-0 top-3 w-0.5 rounded-r-full"
                        style={{ backgroundColor: dotColor }}
                      />
                      <div className="flex items-start justify-between gap-3 pl-2">
                        <div className="min-w-0">
                          <div className="flex min-w-0 flex-wrap items-center gap-1.5">
                            <span className="truncate font-semibold text-ink">{item.title}</span>
                            <ScheduleTypeBadge scheduleType={item.scheduleType} />
                          </div>
                          <div className="mt-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-xs text-ink-muted">
                            <span className="font-mono tabular-nums text-ink-soft">
                              {formatTimeOfDay(item.startTime, timeFormat)} – {formatTimeOfDay(item.endTime, timeFormat)}
                            </span>
                            <span aria-hidden="true">·</span>
                            <span>{formatBlockDuration(item.startTime, item.endTime)}</span>
                            {item.category && <CategoryChip name={item.category.name} color={item.category.color} />}
                          </div>
                        </div>
                        {!item.isHolidayEntry && !data.isHolidayToday && item.scheduleType !== 'break' && (
                          <Button
                            size="sm"
                            variant="subtle"
                            disabled={timerBusy}
                            leadingIcon={<Plus aria-hidden="true" className="h-3.5 w-3.5" />}
                            onClick={() => setLinkedActivityEntry(item)}
                            className="shrink-0 min-h-11 sm:min-h-0"
                          >
                            Work on…
                          </Button>
                        )}
                      </div>
                      {isPersonal && (
                        <div className="pl-2">
                          <ScheduleExecutionControls
                            scheduleType={item.scheduleType}
                            status={item.status}
                            startedAt={item.startedAt}
                            executionTiming={item.executionTiming}
                            entryDate={item.date || data.currentDate || appTodayStr(appTimezone)}
                            startTime={item.startTime}
                            endTime={item.endTime}
                            todayStr={data.currentDate || appTodayStr(appTimezone)}
                            nowHhMm={nowHhMm}
                            busy={statusUpdatingId === item.id}
                            onStart={() => handleStartTodaySchedule(item)}
                          />
                        </div>
                      )}
                    </li>
                  );
                })}
              </ul>
            )}
          </div>
        </Card>
      </div>

      {/* Bottom Row: Today's tasks & Productivity overview */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
        {/* Left: Today's tasks */}
        <Card className="flex flex-col rounded-xl p-4 lg:col-span-6">
          <div className="flex items-center justify-between pb-3 border-b border-line">
            <div className="flex items-center gap-2">
              <CheckSquare className="h-4 w-4 text-blue-600" />
              <h2 className="text-base font-bold text-ink">Today&apos;s tasks</h2>
            </div>
            <button
              type="button"
              onClick={() => setActiveTab('tasks')}
              className="flex min-h-11 items-center gap-1 px-2 -mr-2 text-xs font-semibold text-blue-600 hover:text-blue-700 hover:underline sm:min-h-0 sm:px-0 sm:mr-0"
            >
              View all <ArrowRight className="h-3 w-3" />
            </button>
          </div>

          <div className="mt-3 max-h-60 overflow-y-auto">
            {data.todayTasks.length === 0 ? (
              <EmptyState
                icon={<CheckCircle2 />}
                title="No tasks scheduled today"
                description="Add tasks to stay organized and productive."
                action={
                  <Button size="sm" onClick={() => setIsAddTaskOpen(true)}>
                    Add task
                  </Button>
                }
                className="!px-4 !py-3 [&>span]:!mb-1.5 [&>span]:h-8 [&>span]:w-8 [&>span>svg]:h-4 [&>span>svg]:w-4 [&>div]:!mt-2.5"
              />
            ) : (
              <ul className="divide-y divide-line/60">
                {data.todayTasks.map(task => {
                  const isDone = task.status === 'completed';

                  // Tone classes for priority matching reference
                  const priorityClass =
                    task.priority === 'urgent' || task.priority === 'high'
                      ? 'bg-orange-50 text-orange-700 border-orange-200'
                      : task.priority === 'medium'
                      ? 'bg-blue-50 text-blue-700 border-blue-200'
                      : 'bg-emerald-50 text-emerald-700 border-emerald-200';

                  return (
                    <li key={task.id} className="flex items-center justify-between gap-2 py-2 sm:gap-3 sm:py-2.5">
                      <div className="flex min-w-0 flex-1 items-center gap-1.5 sm:gap-3">
                        <button
                          type="button"
                          role="checkbox"
                          aria-checked={isDone}
                          aria-label={task.title}
                          onClick={() => handleTaskToggle(task)}
                          className={cn(
                            '-ml-2 flex h-11 w-11 shrink-0 items-center justify-center rounded-full transition-colors sm:m-0 sm:h-6 sm:w-6',
                            isDone ? 'text-emerald-600' : 'text-slate-300 hover:text-blue-600'
                          )}
                        >
                          {isDone ? (
                            <CheckCircle2 className="h-5 w-5 fill-emerald-100" />
                          ) : (
                            <Circle className="h-5 w-5" />
                          )}
                        </button>
                        <span
                          className={cn(
                            'truncate text-sm font-medium',
                            isDone ? 'line-through text-ink-subtle' : 'text-ink'
                          )}
                        >
                          {task.title}
                        </span>
                      </div>

                      <div className="flex shrink-0 items-center gap-1.5 sm:gap-2.5">
                        <span
                          className={cn(
                            'rounded-md border px-2 py-0.5 text-xs font-semibold capitalize',
                            priorityClass
                          )}
                        >
                          {task.priority}
                        </span>
                        <span className="hidden text-xs font-medium text-ink-muted sm:inline">
                          {task.estimatedTimeMinutes ? `${Math.round(task.estimatedTimeMinutes / 60) || 1}h` : '1h'}
                        </span>
                        {!isDone && (
                          <IconButton
                            label={activeTimer?.taskId === task.id ? `Currently tracking ${task.title}` : `Start tracking ${task.title}`}
                            size="sm"
                            disabled={timerBusy}
                            icon={<Play aria-hidden="true" className="h-3.5 w-3.5 fill-current" />}
                            onClick={() => handleStartTaskTimer(task)}
                            className={cn(
                              'min-h-11 min-w-11 sm:min-h-0 sm:min-w-0',
                              activeTimer?.taskId === task.id
                                ? 'bg-brand-50 text-brand-700 opacity-100 ring-1 ring-brand-300'
                                : 'opacity-100 sm:opacity-70 sm:hover:opacity-100'
                            )}
                          />
                        )}
                      </div>
                    </li>
                  );
                })}
              </ul>
            )}
          </div>
        </Card>

        {/* Right: Productivity overview with Recharts */}
        <Card className="flex flex-col rounded-xl p-4 lg:col-span-6">
          <div className="flex flex-wrap items-center justify-between gap-2 pb-3 border-b border-line">
            <div className="flex items-center gap-2">
              <BarChart3 className="h-4 w-4 text-blue-600" />
              <h2 className="text-base font-bold text-ink">Productivity overview</h2>
            </div>
            <div className="flex items-center gap-3">
              <div className="flex items-center gap-3 text-xs font-medium">
                <span className="flex items-center gap-1.5 text-ink-muted">
                  <span className="h-2 w-2 rounded-sm bg-blue-700" /> Planned
                </span>
                <span className="flex items-center gap-1.5 text-ink-muted">
                  <span className="h-2 w-2 rounded-sm bg-emerald-500" /> Actual
                </span>
              </div>
              <span className="rounded-lg bg-surface-sunken px-2 py-0.5 text-xs font-semibold text-ink-muted">
                Today
              </span>
            </div>
          </div>

          <div className="mt-3 h-56 w-full sm:h-52">
            {!hasChartData ? (
              <EmptyState
                icon={<BarChart3 />}
                title="No hourly activity yet"
                description="Schedule blocks or track time today to see planned vs actual hours."
                className="h-full justify-center !px-4 !py-3 [&>span]:!mb-1.5 [&>span]:h-8 [&>span]:w-8 [&>span>svg]:h-4 [&>span>svg]:w-4"
              />
            ) : (
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={chartData} margin={{ top: 10, right: 6, left: -18, bottom: 0 }}>
                  <XAxis
                    dataKey="name"
                    stroke="#94a3b8"
                    fontSize={11}
                    interval={0}
                    tickLine={false}
                    axisLine={false}
                  />
                  <YAxis
                    stroke="#94a3b8"
                    fontSize={11}
                    tickLine={false}
                    axisLine={false}
                    tickFormatter={val => `${val}h`}
                  />
                  <Tooltip
                    contentStyle={{
                      backgroundColor: '#0f172a',
                      borderRadius: '8px',
                      border: 'none',
                      color: '#fff',
                      fontSize: '12px',
                    }}
                  />
                  <Bar dataKey="Planned" fill="#3b82f6" radius={[4, 4, 0, 0]} maxBarSize={16} />
                  <Bar dataKey="Actual" fill="#10b981" radius={[4, 4, 0, 0]} maxBarSize={16} />
                </BarChart>
              </ResponsiveContainer>
            )}
          </div>
        </Card>
      </div>
      <ScheduleLinkedActivityModal
        isOpen={Boolean(linkedActivityEntry)}
        entry={linkedActivityEntry}
        timerBusy={timerBusy}
        onClose={() => setLinkedActivityEntry(null)}
        onStartActivityTimer={async payload => {
          await startTimer(payload);
        }}
      />
    </div>
  );
};
