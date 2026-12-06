import React, { useState, useEffect, useMemo } from 'react';
import { Calendar } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr, dayOfWeekOf, monthStrOf, addDaysToDateStr } from '../../lib/appDate.js';
import { resolveActivityLinkSelection } from '../../lib/timetableTasks.js';
import { normalizeScheduleType, toWeekdayPatternItemInput } from '../../lib/dailySchedule.js';
import type { DayOfWeek, ScheduleType, TimetableEntry, Timetable, TimetablePatternItem, LearningArea, Roadmap, Task } from '../../types.js';
import { Alert, Badge, Button, Dialog, Field, Input, Select, cn } from '../ui/index.js';
import { Combobox } from '@/src/components/shadcn/combobox';

interface Props {
  isOpen: boolean;
  onClose: () => void;
  onActivityCreated?: (entry?: TimetableEntry) => void;
  currentMonth?: string;
  initialDayOfWeek?: DayOfWeek;
  initialDate?: string;
  initialStartTime?: string;
  initialEndTime?: string;
  initialScheduleType?: ScheduleType;
  initialTitle?: string;
  initialCategoryId?: string;
  initialLearningAreaId?: string;
  initialRoadmapTopicId?: string;
  isFirstTimeSetup?: boolean;
  timetable?: Timetable | null;
}

const DAYS: { value: DayOfWeek; label: string }[] = [
  { value: 1, label: 'Monday' },
  { value: 2, label: 'Tuesday' },
  { value: 3, label: 'Wednesday' },
  { value: 4, label: 'Thursday' },
  { value: 5, label: 'Friday' },
  { value: 6, label: 'Saturday' },
  { value: 0, label: 'Sunday' },
];

export const AddActivityModal: React.FC<Props> = ({
  isOpen,
  onClose,
  onActivityCreated,
  currentMonth,
  initialDayOfWeek,
  initialDate,
  initialStartTime,
  initialEndTime,
  initialScheduleType,
  initialTitle,
  initialCategoryId,
  initialLearningAreaId,
  initialRoadmapTopicId,
  isFirstTimeSetup = false,
  timetable,
}) => {
  const { categories, showToast, appTimezone } = useTimeFlow();
  // Local calendar date (not UTC) in the app's configured timezone - the
  // today-lock rule below must agree with the backend's own notion of
  // "today" (LocalDate.now(zone) in TimetableController), not the browser's
  // own clock (Issue 24).
  const todayDateStr = appTodayStr(appTimezone);
  const todayDayOfWeek = dayOfWeekOf(todayDateStr) as DayOfWeek;
  const currentMonthStr = monthStrOf(todayDateStr);
  const tomorrowDateStr = addDaysToDateStr(todayDateStr, 1);
  const targetMonth = currentMonth || currentMonthStr;

  // Today is always locked, so default to tomorrow's weekday/date unless a specific one was requested
  const defaultDay =
    initialDayOfWeek !== undefined
      ? initialDayOfWeek
      : (((todayDayOfWeek + 1) % 7) as DayOfWeek);

  const [dayOfWeek, setDayOfWeek] = useState<DayOfWeek>(defaultDay);
  const [applyScope, setApplyScope] = useState<'month' | 'single'>(initialDate ? 'single' : 'month');
  const [targetDate, setTargetDate] = useState<string>(initialDate || tomorrowDateStr);

  const [title, setTitle] = useState('');
  const [startTime, setStartTime] = useState('09:00');
  const [endTime, setEndTime] = useState('10:30');
  const [categoryId, setCategoryId] = useState(initialCategoryId || categories[0]?.id || '');
  const [description, setDescription] = useState('');
  const [learningAreaId, setLearningAreaId] = useState(initialLearningAreaId || '');
  const [roadmapTopicId, setRoadmapTopicId] = useState(initialRoadmapTopicId || '');
  const [taskId, setTaskId] = useState('');
  const [learningAreas, setLearningAreas] = useState<LearningArea[]>([]);
  const [roadmaps, setRoadmaps] = useState<Roadmap[]>([]);
  const [tasks, setTasks] = useState<Task[]>([]);
  const [recurrence, setRecurrence] = useState<'weekly' | 'daily' | 'weekdays'>('weekly');
  const [scheduleType, setScheduleType] = useState<ScheduleType>(initialScheduleType || 'personal');
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    if (categories.length > 0 && !categoryId) {
      setCategoryId(categories[0].id);
    }
  }, [categories, categoryId]);

  useEffect(() => {
    if (!isOpen) return;
    if (initialDayOfWeek !== undefined) {
      setDayOfWeek(initialDayOfWeek);
    }
    if (initialDate) {
      setTargetDate(initialDate);
      setApplyScope('single');
    } else if (initialLearningAreaId || initialRoadmapTopicId) {
      setApplyScope('single');
    }
    if (initialStartTime !== undefined) setStartTime(initialStartTime);
    if (initialEndTime !== undefined) setEndTime(initialEndTime);
    setScheduleType(initialScheduleType || 'personal');
    if (initialTitle !== undefined) setTitle(initialTitle);
    if (initialCategoryId !== undefined) setCategoryId(initialCategoryId);
    if (initialLearningAreaId !== undefined) setLearningAreaId(initialLearningAreaId);
    if (initialRoadmapTopicId !== undefined) setRoadmapTopicId(initialRoadmapTopicId);
    setTaskId('');
  }, [isOpen, initialDayOfWeek, initialDate, initialTitle, initialCategoryId, initialLearningAreaId, initialRoadmapTopicId]);

  useEffect(() => {
    if (!isOpen) return;
    let cancelled = false;
    Promise.all([
      api.getLearningAreas().catch(() => [] as LearningArea[]),
      api.getRoadmaps().catch(() => [] as Roadmap[]),
      api.getTasks().catch(() => [] as Task[]),
    ]).then(([areas, rms, tasksData]) => {
      if (cancelled) return;
      setLearningAreas(areas);
      setRoadmaps(rms);
      setTasks(tasksData);
    });
    return () => { cancelled = true; };
  }, [isOpen]);

  // If no timetable was supplied (e.g. the global "Add Schedule" button in the
  // Navbar, which renders this modal without page-level data), load it ourselves.
  // Never treat missing data as "this weekday has no existing pattern" - that's
  // exactly what would let Entire Month silently wipe out an existing pattern.
  const [fetchedTimetable, setFetchedTimetable] = useState<Timetable | null>(null);
  const [timetableFetchFailed, setTimetableFetchFailed] = useState(false);
  const [timetableLoading, setTimetableLoading] = useState(false);

  useEffect(() => {
    if (timetable || !isOpen) return;
    let cancelled = false;
    setTimetableLoading(true);
    setTimetableFetchFailed(false);
    api.getTimetable(targetMonth)
      .then(t => { if (!cancelled) setFetchedTimetable(t); })
      .catch(() => { if (!cancelled) setTimetableFetchFailed(true); })
      .finally(() => { if (!cancelled) setTimetableLoading(false); });
    return () => { cancelled = true; };
  }, [timetable, isOpen, targetMonth]);

  const effectiveTimetable = timetable ?? fetchedTimetable;

  // Existing pattern items for a given weekday (same lookup WeeklyPatternView
  // uses), so applying an activity to that day's pattern adds to it instead of
  // replacing it. Generalized to any day (not just the one selected in the UI)
  // so "Entire Month" can honor Weekdays/Daily recurrence by touching every
  // affected day's own pattern, each merged independently.
  const getPatternItemsForDay = useMemo(() => {
    return (day: DayOfWeek): TimetablePatternItem[] => {
      if (effectiveTimetable?.weekdayPatterns && effectiveTimetable.weekdayPatterns[day]) {
        return effectiveTimetable.weekdayPatterns[day];
      }
      const nonOverrides = (effectiveTimetable?.entries || []).filter(
        e => e.dayOfWeek === day && (!e.date || !effectiveTimetable?.overriddenDates?.includes(e.date))
      );
      const seen = new Set<string>();
      const items: TimetablePatternItem[] = [];
      for (const e of nonOverrides) {
        const key = `${e.title}|${e.startTime}|${e.endTime}|${e.categoryId}`;
        if (!seen.has(key)) {
          seen.add(key);
          items.push({
            id: e.patternItemId || e.id,
            dayOfWeek: day,
            title: e.title,
            startTime: e.startTime,
            endTime: e.endTime,
            categoryId: e.categoryId,
            description: e.description,
            scheduleType: normalizeScheduleType(e.scheduleType),
            commitmentGroupId: e.commitmentGroupId,
          });
        }
      }
      return items.sort((a, b) => a.startTime.localeCompare(b.startTime));
    };
  }, [effectiveTimetable]);

  // The set of weekdays this activity will actually be written to when applying
  // to the Entire Month, driven by the Recurrence choice. "weekly" is exactly
  // the previous (and still default) behavior: just the selected day.
  const targetDaysForMonthScope: DayOfWeek[] = useMemo(() => {
    if (recurrence === 'daily') return [0, 1, 2, 3, 4, 5, 6] as DayOfWeek[];
    if (recurrence === 'weekdays') return [1, 2, 3, 4, 5] as DayOfWeek[];
    return [dayOfWeek];
  }, [recurrence, dayOfWeek]);

  // Entire Month must never proceed without having actually seen the current
  // pattern - if we have no prop and our own fetch hasn't succeeded, it is not
  // safe to submit "add this one item" as if it were the complete pattern.
  const monthScopeUnsafe = applyScope === 'month' && !effectiveTimetable;

  if (!isOpen) return null;

  // Today is always locked, regardless of first-time setup mode. For month
  // scope this must check every day the recurrence choice will touch, not just
  // the single day currently highlighted in the picker.
  const isTodayLocked =
    (applyScope === 'month' && targetMonth === currentMonthStr && targetDaysForMonthScope.includes(todayDayOfWeek)) ||
    (applyScope === 'single' && targetDate === todayDateStr);

  const isPastLocked = applyScope === 'single' && targetDate < todayDateStr;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();

    if (isTodayLocked) {
      showToast(
        "Today's normal timetable is locked to preserve your planned vs actual baseline. Please select tomorrow or another future day.",
        'warning'
      );
      return;
    }

    if (isPastLocked) {
      showToast('Past dates are historical records and cannot be edited.', 'error');
      return;
    }

    if (monthScopeUnsafe) {
      showToast(
        timetableFetchFailed
          ? "Couldn't load this day's current schedule, so applying to the entire month isn't safe right now. Please try again, or use Single Specific Date instead."
          : "Still checking this day's current schedule - please wait a moment and try again.",
        'error'
      );
      return;
    }

    if (!title.trim()) {
      showToast('Activity title is required', 'error');
      return;
    }

    if (startTime >= endTime) {
      showToast('End time must be after start time', 'error');
      return;
    }

    setLoading(true);
    try {
      if (applyScope === 'month') {
        // Reuse the existing weekly-pattern mechanism: add this activity to
        // each affected day's current pattern (not replace it), so it applies
        // to every occurrence of that weekday in the month - the same call and
        // effect WeeklyPatternView's "add to pattern" already produces. Which
        // days are affected is driven by Recurrence: "weekly" is just the
        // selected day (previous behavior); "weekdays"/"daily" fan out across
        // each of those days' own independent pattern.
        const newItem = toWeekdayPatternItemInput({
          title: title.trim(),
          startTime,
          endTime,
          categoryId: categoryId || (categories[0]?.id || ''),
          description: description.trim() || undefined,
          scheduleType,
        });

        if (targetDaysForMonthScope.length > 1) {
          await api.updateWeekdayPatternsBatch({
            month: targetMonth,
            patterns: targetDaysForMonthScope.map(day => ({
              dayOfWeek: day,
              patternItems: [...getPatternItemsForDay(day).map(toWeekdayPatternItemInput), newItem].sort(
                (a, b) => a.startTime.localeCompare(b.startTime)
              ),
            })),
          });
        } else {
          const day = targetDaysForMonthScope[0];
          const updatedList = [...getPatternItemsForDay(day).map(toWeekdayPatternItemInput), newItem].sort(
            (a, b) => a.startTime.localeCompare(b.startTime)
          );
          await api.updateWeekdayPattern(targetMonth, day, updatedList);
        }

        const scopeLabel =
          recurrence === 'daily'
            ? 'every day'
            : recurrence === 'weekdays'
            ? 'weekdays (Mon-Fri)'
            : `all ${DAYS.find(d => d.value === dayOfWeek)?.label}s`;
        showToast(`Applied "${title.trim()}" across entire month for ${scopeLabel}`, 'success');
        window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
        if (onActivityCreated) onActivityCreated();
      } else {
        const entryPayload: Omit<TimetableEntry, 'id'> = {
          dayOfWeek,
          title: title.trim(),
          startTime,
          endTime,
          categoryId: categoryId || (categories[0]?.id || ''),
          description: description.trim() || undefined,
          date: targetDate,
          scheduleType,
          taskId: taskId || undefined,
          learningAreaId: learningAreaId || undefined,
          roadmapTopicId: roadmapTopicId || undefined,
        };

        const entry = await api.addTimetableEntry(targetMonth, entryPayload, targetDate);

        showToast(`Added "${title.trim()}" for ${targetDate}`, 'success');
        window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
        if (onActivityCreated) onActivityCreated(entry);
      }
      onClose();
      setTitle('');
      setDescription('');
    } catch (err: any) {
      showToast(err.message || 'Failed to add activity', 'error');
    } finally {
      setLoading(false);
    }
  };

  const selectedDayLabel = DAYS.find(d => d.value === dayOfWeek)?.label || 'Weekday';

  const scopeTile = (active: boolean) =>
    cn(
      'rounded-card border p-3 text-left transition-colors',
      active ? 'border-brand-600 bg-brand-50 ring-1 ring-brand-600' : 'border-line-strong bg-surface hover:bg-surface-sunken'
    );

  return (
    <Dialog
      open
      onClose={onClose}
      icon={<Calendar />}
      title={isFirstTimeSetup ? 'Initial timetable setup' : 'Add timetable activity'}
      description={
        <span className="inline-flex flex-wrap items-center gap-2">
          <span>
            Month: <strong className="font-semibold text-ink">{targetMonth}</strong>
          </span>
          {isFirstTimeSetup && <Badge tone="success">First-time setup mode</Badge>}
        </span>
      }
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="add-activity-form" loading={loading} disabled={isTodayLocked || monthScopeUnsafe}>
            {loading ? 'Saving…' : isTodayLocked ? 'Today is locked' : monthScopeUnsafe ? (timetableLoading ? 'Checking schedule…' : 'Unavailable') : 'Save activity'}
          </Button>
        </>
      }
    >
      <div className="space-y-4">
        {/* First-time setup banner */}
        {isFirstTimeSetup && (
          <Alert tone="success" title="Full month timetable generation">
            Each weekday schedule you create is automatically populated across the entire month of {targetMonth}.
          </Alert>
        )}

        {/* Locked today warning if selected */}
        {isTodayLocked && (
          <Alert tone="warning" title="Today's timetable is locked">
            Today&apos;s schedule is locked to preserve your original plan for real planned vs actual tracking. Tomorrow and other future dates are editable.
          </Alert>
        )}

        {/* Entire month safety warning: never proceed without having actually seen the current pattern */}
        {monthScopeUnsafe && !isTodayLocked && (
          <Alert tone="warning" title={timetableFetchFailed ? "Couldn't load current schedule" : 'Checking current schedule…'}>
            {timetableFetchFailed
              ? "Applying to the entire month needs to see what's already scheduled first, to avoid replacing it. Please try again, or use Single specific date instead."
              : "Making sure this day's existing schedule is preserved before applying to the entire month."}
          </Alert>
        )}

        <form id="add-activity-form" onSubmit={handleSubmit} className="space-y-4">
          {/* Scope selector */}
          <fieldset>
            <legend className="mb-1.5 text-sm font-medium text-ink">
              Application scope <span aria-hidden="true" className="text-rose-700">*</span>
            </legend>
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
              <button type="button" aria-pressed={applyScope === 'month'} onClick={() => setApplyScope('month')} className={scopeTile(applyScope === 'month')}>
                <span className="block text-sm font-semibold text-ink">Entire month</span>
                <span className="mt-0.5 block text-xs text-ink-muted">
                  {recurrence === 'daily'
                    ? `Populate every day across ${targetMonth}`
                    : recurrence === 'weekdays'
                    ? `Populate every weekday (Mon-Fri) across ${targetMonth}`
                    : `Populate all matching ${selectedDayLabel}s across ${targetMonth}`}
                </span>
              </button>

              <button type="button" aria-pressed={applyScope === 'single'} onClick={() => setApplyScope('single')} className={scopeTile(applyScope === 'single')}>
                <span className="block text-sm font-semibold text-ink">Single specific date</span>
                <span className="mt-0.5 block text-xs text-ink-muted">Apply only to a specific date in {targetMonth}</span>
              </button>
            </div>
          </fieldset>

          {applyScope === 'single' ? (
            <Field label="Target date" required>
              <Input
                type="date"
                value={targetDate}
                onChange={e => {
                  setTargetDate(e.target.value);
                  const d = new Date(e.target.value + 'T00:00:00');
                  if (!isNaN(d.getTime())) {
                    setDayOfWeek(d.getDay() as DayOfWeek);
                  }
                }}
              />
            </Field>
          ) : (
            <fieldset>
              <legend className="mb-1.5 text-sm font-medium text-ink">
                Day of the week <span aria-hidden="true" className="text-rose-700">*</span>
              </legend>
              <div className="grid grid-cols-7 gap-1.5">
                {DAYS.map(d => {
                  const isSelected = dayOfWeek === d.value;
                  const isToday = targetMonth === currentMonthStr && d.value === todayDayOfWeek;
                  return (
                    <button
                      key={d.value}
                      type="button"
                      aria-pressed={isSelected}
                      aria-label={isToday ? `${d.label} (today)` : d.label}
                      onClick={() => setDayOfWeek(d.value)}
                      className={cn(
                        'flex min-h-10 flex-col items-center justify-center rounded-control px-1 py-1.5 text-sm font-semibold transition-colors',
                        isSelected ? 'bg-brand-600 text-white shadow-card' : isToday ? 'border border-amber-300 bg-amber-50 text-amber-900' : 'bg-surface-sunken text-ink-soft hover:bg-line'
                      )}
                    >
                      <span aria-hidden="true">{d.label.slice(0, 3)}</span>
                      {isToday && (
                        <span aria-hidden="true" className={cn('text-xs font-semibold leading-none', isSelected ? 'text-white' : 'text-amber-800')}>
                          Today
                        </span>
                      )}
                    </button>
                  );
                })}
              </div>
            </fieldset>
          )}

          <Field label="Activity title" required>
            <Input autoFocus value={title} onChange={e => setTitle(e.target.value)} placeholder="e.g. Deep work / client project / college lecture" />
          </Field>

          <Field label="Schedule type" required>
            <Select value={scheduleType} onChange={e => setScheduleType(e.target.value as ScheduleType)}>
              <option value="personal">Personal activity (trackable status)</option>
              <option value="fixed">Fixed commitment (e.g. College, Meeting)</option>
              <option value="break">Break (e.g. Lunch, Rest)</option>
            </Select>
          </Field>

          <div className="grid grid-cols-2 gap-3">
            <Field label="Start time" required>
              <Input type="time" value={startTime} onChange={e => setStartTime(e.target.value)} />
            </Field>
            <Field label="End time" required>
              <Input type="time" value={endTime} onChange={e => setEndTime(e.target.value)} />
            </Field>
          </div>

          <div className={cn('grid gap-3', applyScope === 'month' ? 'grid-cols-1 sm:grid-cols-2' : 'grid-cols-1')}>
            <Field label="Category">
              <Select value={categoryId} onChange={e => setCategoryId(e.target.value)}>
                {categories.map(c => (
                  <option key={c.id} value={c.id}>
                    {c.name}
                  </option>
                ))}
              </Select>
            </Field>
            {applyScope === 'month' && (
              <Field label="Recurrence">
                <Select value={recurrence} onChange={e => setRecurrence(e.target.value as typeof recurrence)}>
                  <option value="weekly">Weekly on this day</option>
                  <option value="weekdays">Weekdays (Mon-Fri)</option>
                  <option value="daily">Every day</option>
                </Select>
              </Field>
            )}
          </div>

          {applyScope === 'single' && (tasks.length > 0 || learningAreas.length > 0 || roadmaps.some(r => r.topics.length > 0)) && (
            <div className="space-y-3">
              {tasks.length > 0 && (
                <Field label="Pin to task (optional)" optional>
                  {control => (
                    <Combobox
                      id={control.id}
                      ariaDescribedBy={control['aria-describedby']}
                      options={tasks
                        .filter(t => t.status !== 'completed')
                        .map(t => ({
                          value: t.id,
                          label: t.title,
                          description: `${t.date}${t.time ? ` ${t.time}` : ''}`,
                          keywords: [t.title, t.date],
                        }))}
                      value={taskId}
                      onValueChange={nextTaskId => {
                        const next = resolveActivityLinkSelection(
                          { taskId, learningAreaId, roadmapTopicId },
                          { taskId: nextTaskId },
                          tasks,
                          roadmaps
                        );
                        setTaskId(next.taskId);
                        setLearningAreaId(next.learningAreaId);
                        setRoadmapTopicId(next.roadmapTopicId);
                        if (nextTaskId) {
                          const t = tasks.find(x => x.id === nextTaskId);
                          if (t && !title.trim()) {
                            setTitle(t.title);
                            if (t.categoryId) setCategoryId(t.categoryId);
                          }
                        }
                      }}
                      placeholder="None (independent session)"
                      searchPlaceholder="Search tasks..."
                      emptyMessage="No matching pending tasks."
                      clearable
                    />
                  )}
                </Field>
              )}
              {(learningAreas.length > 0 || roadmaps.some(r => r.topics.length > 0)) && (
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  {learningAreas.length > 0 && (
                    <Field label="Linked learning goal" optional>
                      {control => (
                        <Combobox
                          id={control.id}
                          ariaDescribedBy={control['aria-describedby']}
                          options={learningAreas.map(a => ({
                            value: a.id,
                            label: a.title,
                            description: a.type,
                            keywords: [a.status],
                          }))}
                          value={learningAreaId}
                          onValueChange={val => {
                            const next = resolveActivityLinkSelection(
                              { taskId, learningAreaId, roadmapTopicId },
                              { learningAreaId: val },
                              tasks,
                              roadmaps
                            );
                            setTaskId(next.taskId);
                            setLearningAreaId(next.learningAreaId);
                            setRoadmapTopicId(next.roadmapTopicId);
                          }}
                          placeholder="None"
                          searchPlaceholder="Search learning goals..."
                          emptyMessage="No matching learning goals."
                          clearable
                        />
                      )}
                    </Field>
                  )}
                  {roadmaps.some(r => r.topics.length > 0) && (
                    <Field label="Linked roadmap topic" optional>
                      {control => (
                        <Combobox
                          id={control.id}
                          ariaDescribedBy={control['aria-describedby']}
                          options={roadmaps
                            .filter(r => !learningAreaId || !r.learningAreaId || r.learningAreaId === learningAreaId)
                            .flatMap(r =>
                              r.topics.map(t => ({
                                value: t.id,
                                label: `${r.title}: ${t.title}`,
                                description: t.month,
                                keywords: [r.title, t.title, t.month],
                              }))
                            )}
                          value={roadmapTopicId}
                          onValueChange={val => {
                            const next = resolveActivityLinkSelection(
                              { taskId, learningAreaId, roadmapTopicId },
                              { roadmapTopicId: val },
                              tasks,
                              roadmaps
                            );
                            setTaskId(next.taskId);
                            setLearningAreaId(next.learningAreaId);
                            setRoadmapTopicId(next.roadmapTopicId);
                          }}
                          placeholder="None"
                          searchPlaceholder="Search roadmap topics..."
                          emptyMessage="No matching roadmap topics."
                          clearable
                        />
                      )}
                    </Field>
                  )}
                </div>
              )}
            </div>
          )}

          <Field label="Description / objectives" optional>
            <Input value={description} onChange={e => setDescription(e.target.value)} placeholder="e.g. Focus on algorithms and problem solving" />
          </Field>
        </form>
      </div>
    </Dialog>
  );
};
