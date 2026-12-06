import React, { useState, useEffect, useCallback, useMemo } from 'react';
import { Clock, Play, Square, Plus, Trash2, CheckCircle2, BarChart3, Pause, ArrowRight } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr } from '../../lib/appDate.js';
import { formatTimeOfDay } from '../../lib/userPreferences.js';
import type { TimeRecord, LearningArea, Roadmap } from '../../types.js';
import {
  Badge,
  Button,
  CategoryChip,
  Card,
  EmptyState,
  ErrorState,
  Field,
  IconButton,
  Input,
  LoadingState,
  PageHeader,
  SectionHeading,
  Select,
  cn,
  useConfirm,
} from '../ui/index.js';
import { Combobox, type ComboboxOption } from '@/src/components/shadcn/combobox';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/src/components/shadcn/tooltip';

export const TrackingView: React.FC = () => {
  const {
    categories,
    activeTimer,
    elapsedSeconds,
    isTimerPaused,
    timerBusy,
    startTimer,
    pauseTimer,
    resumeTimer,
    stopTimer,
    showToast,
    appTimezone,
    timeFormat,
    pendingTrackingDraft,
    setPendingTrackingDraft,
    navigateToItem,
  } = useTimeFlow();

  const [records, setRecords] = useState<TimeRecord[]>([]);
  const [learningAreas, setLearningAreas] = useState<LearningArea[]>([]);
  const [roadmaps, setRoadmaps] = useState<Roadmap[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const confirm = useConfirm();

  const todayDateStr = appTodayStr(appTimezone);

  // New manual / timer start inputs
  const [title, setTitle] = useState('');
  const [categoryId, setCategoryId] = useState(categories[0]?.id || '');
  const [plannedMinutes, setPlannedMinutes] = useState(45);
  const [learningAreaId, setLearningAreaId] = useState('');
  const [roadmapTopicId, setRoadmapTopicId] = useState('');
  const [stopNotes, setStopNotes] = useState('');

  // Manual past entry form toggle
  const [showManualEntry, setShowManualEntry] = useState(false);
  const [showAllRecords, setShowAllRecords] = useState(false);
  const [manualDate, setManualDate] = useState(todayDateStr);
  const [manualMinutes, setManualMinutes] = useState(60);
  const [manualPlanned, setManualPlanned] = useState(60);
  const [manualNotes, setManualNotes] = useState('');

  const loadRecords = useCallback(async () => {
    setLoading(true);
    try {
      const data = await api.getTimeRecords();
      setRecords(data);
      setLoadFailed(false);
    } catch (e: any) {
      setLoadFailed(true);
      showToast('Failed to load time records', 'error');
    } finally {
      setLoading(false);
    }
  }, [showToast]);

  useEffect(() => {
    loadRecords();
    Promise.all([
      api.getLearningAreas().catch(() => [] as LearningArea[]),
      api.getRoadmaps().catch(() => [] as Roadmap[]),
    ]).then(([areas, rms]) => {
      setLearningAreas(areas);
      setRoadmaps(rms);
    });
    const handleRefresh = () => {
      loadRecords();
    };
    window.addEventListener('timeflow_record_updated', handleRefresh);
    return () => {
      window.removeEventListener('timeflow_record_updated', handleRefresh);
    };
  }, [loadRecords]);

  useEffect(() => {
    if (categories.length > 0 && !categoryId) {
      setCategoryId(categories[0].id);
    }
  }, [categories, categoryId]);

  useEffect(() => {
    if (!pendingTrackingDraft) return;
    setTitle(pendingTrackingDraft.title);
    if (pendingTrackingDraft.categoryId) {
      setCategoryId(pendingTrackingDraft.categoryId);
    }
    if (pendingTrackingDraft.plannedMinutes) {
      setPlannedMinutes(pendingTrackingDraft.plannedMinutes);
    }
    if (pendingTrackingDraft.learningAreaId) {
      setLearningAreaId(pendingTrackingDraft.learningAreaId);
    }
    if (pendingTrackingDraft.roadmapTopicId) {
      setRoadmapTopicId(pendingTrackingDraft.roadmapTopicId);
    }
    setPendingTrackingDraft(null);
  }, [pendingTrackingDraft, setPendingTrackingDraft]);

  const catMap = useMemo(() => new Map(categories.map(c => [c.id, c])), [categories]);

  const formatSeconds = (sec: number) => {
    const h = Math.floor(sec / 3600);
    const m = Math.floor((sec % 3600) / 60);
    const s = sec % 60;
    return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
  };

  const handleStart = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim()) {
      showToast('Please enter what you are working on', 'warning');
      return;
    }
    try {
      await startTimer({
        title: title.trim(),
        categoryId: categoryId || (categories[0]?.id || ''),
        plannedMinutes: Number(plannedMinutes) || 30,
        learningAreaId: learningAreaId || undefined,
        roadmapTopicId: roadmapTopicId || undefined,
      });
      setTitle('');
      setLearningAreaId('');
      setRoadmapTopicId('');
    } catch (err) {
      // Handled in context
    }
  };

  const handleStop = async () => {
    const rec = await stopTimer(stopNotes.trim() || undefined);
    setStopNotes('');
    if (rec) {
      loadRecords();
    }
  };

  const handleManualSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim()) {
      showToast('Title is required', 'warning');
      return;
    }

    try {
      await api.createManualTimeRecord({
        title: title.trim(),
        date: manualDate,
        actualMinutes: Number(manualMinutes) || 1,
        plannedMinutes: Number(manualPlanned) || Number(manualMinutes),
        categoryId: categoryId || (categories[0]?.id || ''),
        learningAreaId: learningAreaId || undefined,
        roadmapTopicId: roadmapTopicId || undefined,
        notes: manualNotes.trim() || undefined,
      });
      showToast('Logged manual time record', 'success');
      setShowManualEntry(false);
      setTitle('');
      setManualNotes('');
      loadRecords();
    } catch (err: any) {
      showToast(err.message || 'Failed to log manual time', 'error');
    }
  };

  const handleDeleteRecord = async (id: string) => {
    const ok = await confirm({
      title: 'Delete this time record?',
      message: 'It will be removed from your history and from the analytics that use it. This cannot be undone.',
      confirmLabel: 'Delete record',
      tone: 'danger',
    });
    if (!ok) return;
    try {
      await api.deleteTimeRecord(id);
      showToast('Record deleted', 'success');
      loadRecords();
    } catch (err: any) {
      showToast(err.message || 'Failed to delete record', 'error');
    }
  };

  // Aggregated totals
  const todayRecords = records.filter(r => r.date === todayDateStr);
  const totalActualMinutesToday = todayRecords.reduce((acc, r) => acc + r.actualMinutes, 0);
  const todayActualHours = Math.floor(totalActualMinutesToday / 60);
  const todayActualMins = totalActualMinutesToday % 60;

  const todaySessionsCount = todayRecords.length;

  // Most productive session today or overall
  const mostProductiveMinutes = todayRecords.reduce(
    (max, r) => Math.max(max, r.actualMinutes),
    0
  );
  const mostProdHours = Math.floor(mostProductiveMinutes / 60);
  const mostProdMins = mostProductiveMinutes % 60;

  const categoryOptions = categories.map(c => (
    <option key={c.id} value={c.id}>
      {c.name}
    </option>
  ));

  const learningAreaOptions = useMemo<ComboboxOption[]>(
    () =>
      learningAreas.map(a => ({
        value: a.id,
        label: a.title,
        description: a.type,
        keywords: [a.status],
      })),
    [learningAreas]
  );

  const roadmapTopicOptions = useMemo<ComboboxOption[]>(
    () =>
      roadmaps
        .filter(r => !learningAreaId || !r.learningAreaId || r.learningAreaId === learningAreaId)
        .flatMap(r =>
          r.topics.map(t => ({
            value: t.id,
            label: `${r.title}: ${t.title}`,
            description: t.month,
            keywords: [r.title, t.title, t.month],
          }))
        ),
    [roadmaps, learningAreaId]
  );

  if (loading && records.length === 0) {
    return (
      <div className="space-y-6 pb-12">
        <PageHeader
          title="Actual time tracking"
          description="Track real elapsed time with the stopwatch, or record past sessions manually with a reflection."
        />
        <LoadingState label="Loading time records…" />
      </div>
    );
  }

  if (loadFailed && records.length === 0) {
    return (
      <div className="space-y-6 pb-12">
        <PageHeader
          title="Actual time tracking"
          description="Track real elapsed time with the stopwatch, or record past sessions manually with a reflection."
        />
        <ErrorState
          title="We couldn't load your time records"
          description="Check your connection and try again."
          onRetry={loadRecords}
        />
      </div>
    );
  }

  return (
    <div className="space-y-6 pb-12">
      <PageHeader
        title="Actual time tracking"
        description="Track real elapsed time with the stopwatch, or record past sessions manually."
        actions={
          <Button
            variant="secondary"
            size="md"
            aria-expanded={showManualEntry}
            aria-controls="manual-entry-panel"
            leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />}
            onClick={() => setShowManualEntry(!showManualEntry)}
          >
            {showManualEntry ? 'Cancel manual log' : 'Log manually'}
          </Button>
        }
      />

      {/* Manual Entry Collapsible Card */}
      {showManualEntry && (
        <Card as="section" id="manual-entry-panel" className="p-6 rounded-2xl animate-fade-in border-brand-200">
          <SectionHeading icon={<Clock />} title="Log a past study or work session manually" />
          <form onSubmit={handleManualSubmit} className="mt-4 space-y-4">
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <Field label="What did you work on?" required>
                <Input value={title} onChange={e => setTitle(e.target.value)} placeholder="e.g. Practiced Binary Trees" />
              </Field>

              <Field label="Category">
                <Select value={categoryId} onChange={e => setCategoryId(e.target.value)}>
                  {categoryOptions}
                </Select>
              </Field>
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
              <Field label="Date" required>
                <Input type="date" value={manualDate} onChange={e => setManualDate(e.target.value)} />
              </Field>

              <Field label="Actual duration (mins)" required>
                <Input type="number" min={1} inputMode="numeric" value={manualMinutes} onChange={e => setManualMinutes(Number(e.target.value))} />
              </Field>

              <Field label="Planned target (mins)">
                <Input type="number" min={1} inputMode="numeric" value={manualPlanned} onChange={e => setManualPlanned(Number(e.target.value))} />
              </Field>
            </div>

            <Field label="Notes / reflection" optional>
              <Input value={manualNotes} onChange={e => setManualNotes(e.target.value)} placeholder="What went well? Any obstacles?" />
            </Field>

            <div className="flex justify-end gap-2 pt-2">
              <Button variant="secondary" onClick={() => setShowManualEntry(false)}>
                Cancel
              </Button>
              <Button type="submit">Save manual record</Button>
            </div>
          </form>
        </Card>
      )}

      {/* Hero Stopwatch Card matching reference design */}
      <Card className="flex flex-col items-center justify-center p-6 text-center rounded-2xl transition-all shadow-sm sm:p-8">
        <p
          className={cn(
            'text-sm font-semibold uppercase tracking-wider',
            activeTimer
              ? isTimerPaused
                ? 'text-amber-600 dark:text-amber-400'
                : 'text-blue-600 dark:text-blue-400'
              : 'text-blue-600 dark:text-blue-400'
          )}
        >
          {activeTimer ? (isTimerPaused ? 'Timer paused' : 'Tracking in progress') : 'Ready to track'}
        </p>

        <h2 className="mt-2 text-2xl font-bold tracking-tight text-ink sm:text-3xl">
          {activeTimer ? activeTimer.title : 'Focus timer'}
        </h2>
        {activeTimer && (activeTimer.learningAreaTitle || activeTimer.roadmapTopicTitle) && (
          <div className="mt-2 flex flex-wrap items-center justify-center gap-2">
            {activeTimer.learningAreaTitle && (
              <Badge tone="brand">Learning: {activeTimer.learningAreaTitle}</Badge>
            )}
            {activeTimer.roadmapTopicTitle && (
              <Badge tone="neutral">Topic: {activeTimer.roadmapTopicTitle}</Badge>
            )}
          </div>
        )}

        {/* Large digital stopwatch display */}
        <div className="my-6">
          <p
            role="timer"
            aria-label={isTimerPaused ? 'Elapsed time (paused)' : 'Elapsed time'}
            className={cn(
              'font-mono text-4xl font-extrabold tabular-nums tracking-wider transition-opacity sm:text-6xl md:text-7xl',
              isTimerPaused ? 'text-ink-muted opacity-80' : 'text-ink'
            )}
          >
            {formatSeconds(elapsedSeconds)}
          </p>
        </div>

        {/* Stopwatch Action Controls matching reference */}
        {activeTimer ? (
          <div className="flex flex-col items-center gap-4">
            <div className="flex flex-wrap items-center justify-center gap-3">
              <button
                type="button"
                disabled={timerBusy}
                onClick={handleStop}
                className="inline-flex min-h-11 items-center gap-2 rounded-xl bg-rose-500 px-6 py-3 text-sm font-bold text-white shadow-md shadow-rose-500/30 transition-all hover:bg-rose-600 disabled:opacity-60 sm:px-8"
              >
                <Square className="h-4 w-4 fill-current" />
                Stop
              </button>

              {isTimerPaused ? (
                <button
                  type="button"
                  disabled={timerBusy}
                  onClick={resumeTimer}
                  className="inline-flex min-h-11 items-center gap-2 rounded-xl bg-brand-600 px-6 py-3 text-sm font-bold text-white shadow-md shadow-brand-600/25 transition-all hover:bg-brand-700 disabled:opacity-60"
                  aria-label="Resume timer"
                >
                  <Play className="h-4 w-4 fill-current" />
                  Resume
                </button>
              ) : (
                <button
                  type="button"
                  disabled={timerBusy}
                  onClick={pauseTimer}
                  className="inline-flex min-h-11 items-center gap-2 rounded-xl border border-line bg-surface px-5 py-3 text-sm font-semibold text-ink-soft transition-colors hover:bg-surface-sunken hover:text-ink disabled:opacity-60"
                  aria-label="Pause timer"
                >
                  <Pause className="h-4 w-4" />
                  Pause
                </button>
              )}
            </div>

            <div className="w-full max-w-sm">
              <Input
                value={stopNotes}
                onChange={e => setStopNotes(e.target.value)}
                placeholder="Session reflection notes (optional)..."
                aria-label="Session reflection notes"
                className="rounded-xl text-xs"
              />
            </div>

            <p className="text-xs font-medium text-ink-muted">
              Started at:{' '}
              {new Date(activeTimer.startTime).toLocaleTimeString([], {
                hour: '2-digit',
                minute: '2-digit',
                hour12: timeFormat === '12h',
                ...(appTimezone ? { timeZone: appTimezone } : {}),
              })}
            </p>
          </div>
        ) : (
          <form onSubmit={handleStart} className="w-full max-w-2xl space-y-3">
            <div className="flex flex-wrap items-center justify-center gap-3">
              <Input
                value={title}
                onChange={e => setTitle(e.target.value)}
                placeholder="What are you working on?"
                className="min-w-48 flex-1 rounded-xl"
              />
              <Button
                type="submit"
                size="md"
                leadingIcon={<Play aria-hidden="true" className="h-4 w-4 fill-current" />}
                className="rounded-xl"
              >
                Start tracking
              </Button>
            </div>
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-4 text-left">
              <Select
                value={categoryId}
                onChange={e => setCategoryId(e.target.value)}
                aria-label="Timer category"
              >
                {categories.map(c => (
                  <option key={c.id} value={c.id}>{c.name}</option>
                ))}
              </Select>
              <Input
                type="number"
                min={5}
                max={480}
                value={plannedMinutes}
                onChange={e => setPlannedMinutes(Number(e.target.value) || 30)}
                placeholder="Planned min"
                aria-label="Planned minutes"
              />
              <Combobox
                options={learningAreaOptions}
                value={learningAreaId}
                onValueChange={nextArea => {
                  setLearningAreaId(nextArea);
                  if (nextArea && roadmapTopicId) {
                    const rm = roadmaps.find(r => r.topics.some(t => t.id === roadmapTopicId));
                    if (rm?.learningAreaId && rm.learningAreaId !== nextArea) {
                      setRoadmapTopicId('');
                    }
                  }
                }}
                placeholder="No learning link"
                searchPlaceholder="Search learning goals..."
                emptyMessage="No matching learning goals."
                clearable
                ariaLabel="Linked learning goal"
              />
              <Combobox
                options={roadmapTopicOptions}
                value={roadmapTopicId}
                onValueChange={nextTopic => {
                  setRoadmapTopicId(nextTopic);
                  if (nextTopic) {
                    const rm = roadmaps.find(r => r.topics.some(t => t.id === nextTopic));
                    if (rm?.learningAreaId && !learningAreaId) {
                      setLearningAreaId(rm.learningAreaId);
                    }
                  }
                }}
                placeholder="No topic link"
                searchPlaceholder="Search roadmap topics..."
                emptyMessage="No matching roadmap topics."
                clearable
                ariaLabel="Linked roadmap topic"
              />
            </div>
          </form>
        )}
      </Card>

      {/* Today's Summary: 3 Stat Cards matching reference */}
      <div>
        <h2 className="mb-3 text-base font-bold text-ink">Today&apos;s summary</h2>
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
          <Card className="flex items-center gap-4 p-4 rounded-2xl transition-all hover:shadow-card">
            <span
              aria-hidden="true"
              className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-amber-50 text-amber-600 dark:bg-amber-950/40 dark:text-amber-400"
            >
              <Clock className="h-6 w-6 stroke-[2.2]" />
            </span>
            <div className="min-w-0">
              <p className="text-2xl font-bold tracking-tight tabular-nums text-ink">
                {todayActualHours}h {todayActualMins}m
              </p>
              <p className="text-xs font-semibold text-ink-muted">Total tracked</p>
            </div>
          </Card>

          <Card className="flex items-center gap-4 p-4 rounded-2xl transition-all hover:shadow-card">
            <span
              aria-hidden="true"
              className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-emerald-50 text-emerald-600 dark:bg-emerald-950/40 dark:text-emerald-400"
            >
              <CheckCircle2 className="h-6 w-6 stroke-[2.2]" />
            </span>
            <div className="min-w-0">
              <p className="text-2xl font-bold tracking-tight tabular-nums text-ink">
                {todaySessionsCount} Sessions
              </p>
              <p className="text-xs font-semibold text-ink-muted">Completed today</p>
            </div>
          </Card>

          <Card className="flex items-center gap-4 p-4 rounded-2xl transition-all hover:shadow-card">
            <span
              aria-hidden="true"
              className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-blue-50 text-blue-600 dark:bg-blue-950/40 dark:text-blue-400"
            >
              <BarChart3 className="h-6 w-6 stroke-[2.2]" />
            </span>
            <div className="min-w-0">
              <p className="text-2xl font-bold tracking-tight tabular-nums text-ink">
                {mostProdHours}h {mostProdMins}m
              </p>
              <p className="text-xs font-semibold text-ink-muted">Most productive</p>
            </div>
          </Card>
        </div>
      </div>

      {/* Recent Sessions List Card */}
      <Card>
        <div className="flex items-center justify-between pb-3 border-b border-line">
          <div className="flex items-center gap-2">
            <Clock className="h-4 w-4 text-brand-600" />
            <h2 className="text-base font-bold text-ink">Recent sessions</h2>
          </div>
          <span className="text-xs font-medium text-ink-muted tabular-nums">
            {records.length} logged {records.length === 1 ? 'record' : 'records'}
          </span>
        </div>

        <div className="mt-3">
          {records.length === 0 ? (
            <EmptyState
              icon={<Clock />}
              title="No time recorded yet"
              description="Start the stopwatch above or track a task directly from your dashboard."
            />
          ) : (
            <>
              <ul className="divide-y divide-line/60">
                {(showAllRecords ? records : records.slice(0, 10)).map((r, i) => {
                  const dotColors = ['#ef4444', '#3b82f6', '#10b981', '#f59e0b', '#8b5cf6'];
                  const categoryColor = r.categoryId ? catMap.get(r.categoryId)?.color : undefined;
                  const dotColor = categoryColor || dotColors[i % dotColors.length];

                  return (
                    <li key={r.id} className="flex items-center justify-between gap-3 py-3">
                      <div className="flex min-w-0 items-center gap-3">
                        <span
                          aria-hidden="true"
                          className="h-2.5 w-2.5 shrink-0 rounded-full"
                          style={{ backgroundColor: dotColor }}
                        />
                        <div className="min-w-0">
                          <div className="flex flex-wrap items-center gap-2">
                            <span className="truncate font-semibold text-sm text-ink">{r.title}</span>
                            {r.learningAreaTitle && (
                              <button
                                type="button"
                                onClick={() => r.learningAreaId && navigateToItem('learning', r.learningAreaId)}
                                className="inline-flex items-center rounded bg-cyan-50 px-1.5 py-0.5 text-[10px] font-semibold text-cyan-800 hover:bg-cyan-100 dark:bg-cyan-950/50 dark:text-cyan-300"
                                title="Open learning goal"
                              >
                                {r.learningAreaTitle}
                              </button>
                            )}
                            {r.roadmapTopicTitle && (
                              <span className="inline-flex items-center rounded bg-purple-50 px-1.5 py-0.5 text-[10px] font-semibold text-purple-800 dark:bg-purple-950/50 dark:text-purple-300">
                                {r.roadmapTopicTitle}
                              </span>
                            )}
                          </div>
                          {r.notes && (
                            <p className="truncate text-xs text-ink-muted italic">&ldquo;{r.notes}&rdquo;</p>
                          )}
                          <p className="mt-0.5 text-[11px] font-medium text-ink-subtle tabular-nums sm:hidden">
                            {r.date}
                          </p>
                        </div>
                      </div>

                      <div className="flex shrink-0 items-center gap-2 sm:gap-4">
                        <span className="text-xs font-semibold tabular-nums text-ink-soft">
                          {Math.floor(r.actualMinutes / 60)}h {r.actualMinutes % 60}m
                        </span>
                        <span className="hidden sm:inline text-xs font-medium text-ink-muted tabular-nums">
                          {r.date}
                        </span>
                        <Tooltip>
                          <TooltipTrigger asChild>
                            <IconButton
                              label={`Delete record ${r.title}`}
                              size="sm"
                              variant="ghost-danger"
                              icon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
                              onClick={() => handleDeleteRecord(r.id)}
                            />
                          </TooltipTrigger>
                          <TooltipContent>Delete record</TooltipContent>
                        </Tooltip>
                      </div>
                    </li>
                  );
                })}
              </ul>
              {records.length > 10 && (
                <div className="mt-3 flex justify-center border-t border-line pt-3">
                  <Button
                    variant="ghost"
                    size="sm"
                    onClick={() => setShowAllRecords(prev => !prev)}
                  >
                    {showAllRecords ? 'Show recent 10' : `Show all ${records.length} records`}
                  </Button>
                </div>
              )}
            </>
          )}
        </div>
      </Card>
    </div>
  );
};
