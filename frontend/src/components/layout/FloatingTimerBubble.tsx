import React, { useEffect, useMemo, useState } from 'react';
import { ChevronDown, ChevronUp, Pause, Play, Square, Timer } from 'lucide-react';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import type { ActiveTimer, Category } from '../../types.js';
import { Badge, Button, IconButton, cn } from '../ui/index.js';

export function formatTimerSeconds(totalSeconds: number): string {
  const safe = Math.max(0, Math.floor(totalSeconds));
  const h = Math.floor(safe / 3600);
  const m = Math.floor((safe % 3600) / 60);
  const s = safe % 60;
  return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

export function buildFloatingTimerViewModel(
  activeTimer: ActiveTimer | null,
  elapsedSeconds: number,
  isTimerPaused: boolean,
  categories: Category[],
  timeFormat: '12h' | '24h' = '24h',
  appTimezone?: string | null
) {
  if (!activeTimer) return null;
  const category = activeTimer.categoryId
    ? categories.find(c => c.id === activeTimer.categoryId) ?? null
    : null;
  let formattedStartTime = activeTimer.startTime;
  try {
    formattedStartTime = new Date(activeTimer.startTime).toLocaleTimeString([], {
      hour: '2-digit',
      minute: '2-digit',
      hour12: timeFormat === '12h',
      ...(appTimezone ? { timeZone: appTimezone } : {}),
    });
  } catch {
    // Keep ISO fallback if timezone/date formatting fails
  }
  return {
    title: activeTimer.title,
    elapsedFormatted: formatTimerSeconds(elapsedSeconds),
    statusLabel: isTimerPaused ? 'Paused' : 'Running',
    isPaused: isTimerPaused,
    categoryName: category?.name ?? 'Uncategorized',
    categoryColor: category?.color ?? '#64748b',
    learningAreaTitle: activeTimer.learningAreaTitle ?? null,
    roadmapTopicTitle: activeTimer.roadmapTopicTitle ?? null,
    formattedStartTime,
  };
}

export const FloatingTimerBubble: React.FC = () => {
  const {
    activeTimer,
    elapsedSeconds,
    isTimerPaused,
    timerBusy,
    categories,
    timeFormat,
    appTimezone,
    pauseTimer,
    resumeTimer,
    stopTimer,
  } = useTimeFlow();

  const [expanded, setExpanded] = useState(false);

  useEffect(() => {
    if (!activeTimer) {
      setExpanded(false);
    }
  }, [activeTimer]);

  useEffect(() => {
    if (!expanded) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setExpanded(false);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [expanded]);

  const vm = useMemo(
    () =>
      buildFloatingTimerViewModel(
        activeTimer,
        elapsedSeconds,
        isTimerPaused,
        categories,
        timeFormat,
        appTimezone
      ),
    [activeTimer, elapsedSeconds, isTimerPaused, categories, timeFormat, appTimezone]
  );

  if (!vm) return null;

  return (
    <>
      {expanded && (
        <div
          aria-hidden="true"
          onClick={() => setExpanded(false)}
          className="fixed inset-0 z-30 bg-slate-950/25 backdrop-blur-[1px] lg:hidden"
        />
      )}
      <aside
        aria-label="Global active timer"
        className="fixed bottom-[calc(4.75rem+env(safe-area-inset-bottom))] right-3 z-40 flex max-w-[calc(100vw-1.5rem)] flex-col items-end gap-2 lg:bottom-6 lg:right-6"
      >
        {expanded && (
          <div
            role="dialog"
            aria-label="Active timer details"
            className="w-[min(calc(100vw-1.5rem),22rem)] max-h-[calc(100dvh-11rem)] overflow-y-auto rounded-2xl border border-line bg-surface p-4 shadow-2xl animate-fade-in"
          >
          <div className="flex items-start justify-between gap-2 border-b border-line pb-3">
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-1.5">
                <Badge tone={vm.isPaused ? 'warning' : 'success'}>
                  {vm.statusLabel}
                </Badge>
                <span className="inline-flex items-center gap-1.5 rounded-full border border-line bg-surface-sunken px-2 py-0.5 text-[11px] font-medium text-ink-soft">
                  <span
                    aria-hidden="true"
                    className="h-2 w-2 rounded-full"
                    style={{ backgroundColor: vm.categoryColor }}
                  />
                  {vm.categoryName}
                </span>
              </div>
              <p className="mt-1.5 break-words text-sm font-bold text-ink">
                {vm.title}
              </p>
              {(vm.learningAreaTitle || vm.roadmapTopicTitle) && (
                <div className="mt-1 flex flex-wrap gap-1">
                  {vm.learningAreaTitle && (
                    <span className="rounded bg-cyan-50 px-1.5 py-0.5 text-[10px] font-semibold text-cyan-800 dark:bg-cyan-950/50 dark:text-cyan-300">
                      Learning: {vm.learningAreaTitle}
                    </span>
                  )}
                  {vm.roadmapTopicTitle && (
                    <span className="rounded bg-purple-50 px-1.5 py-0.5 text-[10px] font-semibold text-purple-800 dark:bg-purple-950/50 dark:text-purple-300">
                      Topic: {vm.roadmapTopicTitle}
                    </span>
                  )}
                </div>
              )}
            </div>
            <IconButton
              label="Collapse timer popup"
              size="sm"
              variant="ghost"
              icon={<ChevronDown aria-hidden="true" className="h-4 w-4" />}
              onClick={() => setExpanded(false)}
            />
          </div>

          <div className="my-3 flex items-baseline justify-between gap-3">
            <div>
              <p className="text-[11px] font-medium uppercase tracking-wide text-ink-muted">
                Elapsed time
              </p>
              <p
                role="timer"
                aria-label={`Elapsed time ${vm.elapsedFormatted}`}
                className={cn(
                  'font-mono text-2xl font-extrabold tabular-nums tracking-tight',
                  vm.isPaused ? 'text-amber-700 dark:text-amber-400' : 'text-ink'
                )}
              >
                {vm.elapsedFormatted}
              </p>
            </div>
            <div className="text-right">
              <p className="text-[11px] font-medium uppercase tracking-wide text-ink-muted">
                Started
              </p>
              <p className="text-xs font-semibold tabular-nums text-ink-soft">
                {vm.formattedStartTime}
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2 pt-1">
            {vm.isPaused ? (
              <Button
                size="sm"
                variant="primary"
                disabled={timerBusy}
                className="flex-1"
                leadingIcon={<Play aria-hidden="true" className="h-3.5 w-3.5 fill-current" />}
                onClick={() => resumeTimer()}
              >
                Resume
              </Button>
            ) : (
              <Button
                size="sm"
                variant="secondary"
                disabled={timerBusy}
                className="flex-1"
                leadingIcon={<Pause aria-hidden="true" className="h-3.5 w-3.5" />}
                onClick={() => pauseTimer()}
              >
                Pause
              </Button>
            )}
            <Button
              size="sm"
              variant="danger"
              disabled={timerBusy}
              className="flex-1"
              leadingIcon={<Square aria-hidden="true" className="h-3.5 w-3.5 fill-current" />}
              onClick={() => stopTimer()}
            >
              Stop & save
            </Button>
          </div>
        </div>
      )}

      {/* Collapsed floating bubble */}
      <button
        type="button"
        aria-expanded={expanded}
        aria-label={`${vm.statusLabel}: Working on ${vm.title}, ${vm.elapsedFormatted}. ${expanded ? 'Collapse' : 'Expand'} timer controls`}
        onClick={() => setExpanded(prev => !prev)}
        className={cn(
          'group flex max-w-[calc(100vw-2rem)] items-center gap-2.5 rounded-full border px-3.5 py-2 shadow-lift transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand-500',
          vm.isPaused
            ? 'border-amber-300 bg-amber-50 text-amber-950 hover:bg-amber-100 dark:border-amber-700/60 dark:bg-amber-950/90 dark:text-amber-100'
            : 'border-brand-300 bg-surface text-ink hover:border-brand-500 dark:border-brand-700/60'
        )}
      >
        <span className="relative flex h-2.5 w-2.5 shrink-0 items-center justify-center">
          {!vm.isPaused && (
            <span
              aria-hidden="true"
              className="absolute inline-flex h-full w-full animate-ping rounded-full bg-rose-400 opacity-75"
            />
          )}
          <span
            aria-hidden="true"
            className={cn(
              'relative inline-flex h-2.5 w-2.5 rounded-full',
              vm.isPaused ? 'bg-amber-500' : 'bg-rose-500'
            )}
          />
        </span>

        <Timer aria-hidden="true" className="h-3.5 w-3.5 shrink-0 text-brand-600 max-sm:hidden" />

        <div className="flex min-w-0 flex-col items-start text-left">
          <span className="max-w-40 truncate text-xs font-semibold sm:max-w-48">
            Working on: {vm.title}
          </span>
          <span className="font-mono text-xs font-bold tabular-nums text-brand-700 dark:text-brand-300">
            {vm.elapsedFormatted}
            {vm.isPaused ? ' · Paused' : ''}
          </span>
        </div>

        <span
          aria-hidden="true"
          className="ml-0.5 rounded-full bg-surface-sunken p-1 text-ink-muted group-hover:text-ink"
        >
          {expanded ? <ChevronDown className="h-3.5 w-3.5" /> : <ChevronUp className="h-3.5 w-3.5" />}
        </span>
      </button>
    </aside>
    </>
  );
};
