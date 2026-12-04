import React, { useState, useMemo } from 'react';
import { ChevronLeft, ChevronRight, Palmtree, Sparkles, CalendarDays, Edit3, Plus, Clock, CheckSquare, GraduationCap, Milestone } from 'lucide-react';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr, monthStrOf } from '../../lib/appDate.js';
import { formatTimeOfDay } from '../../lib/userPreferences.js';
import { buildTimetableDayItems, type TimetableDayItem } from '../../lib/timetableTasks.js';
import type { Timetable, HolidaySchedule, HolidayOverride, Category, DayOfWeek, Task, TimetableEntry } from '../../types.js';
import { Badge, Button, Card, IconButton, cn } from '../ui/index.js';

interface Props {
  month: string; // "YYYY-MM" e.g. "2026-10"
  onMonthChange: (month: string) => void;
  timetable: Timetable | null;
  holidaySchedule: HolidaySchedule | null;
  holidayOverrides: HolidayOverride[];
  categories: Category[];
  tasks?: Task[];
  onSelectDate: (date: string) => void;
  onEditTask?: (task: Task) => void;
  isFirstTimeSetup: boolean;
}

const MONTH_NAMES = [
  'January',
  'February',
  'March',
  'April',
  'May',
  'June',
  'July',
  'August',
  'September',
  'October',
  'November',
  'December',
];

const WEEKDAY_NAMES_SUN = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const WEEKDAY_NAMES_MON = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];

export const MonthlyCalendarView: React.FC<Props> = ({
  month,
  onMonthChange,
  timetable,
  holidaySchedule,
  holidayOverrides,
  categories,
  tasks = [],
  onSelectDate,
  onEditTask,
}) => {
  const { appTimezone, timeFormat, settings, navigateToItem } = useTimeFlow();
  const catMap = useMemo(() => new Map(categories.map(c => [c.id, c])), [categories]);

  const [year, monthNum] = useMemo(() => month.split('-').map(Number), [month]);

  const todayStr = useMemo(() => appTodayStr(appTimezone), [appTimezone]);
  const currentMonthStr = useMemo(() => monthStrOf(todayStr), [todayStr]);

  // Selected date state: defaults to today if viewing current month, or the 1st of viewed month
  const [selectedDate, setSelectedDate] = useState<string>(() => {
    if (month === currentMonthStr) {
      return todayStr;
    }
    return `${month}-01`;
  });

  // Keep selected date within currently viewed month if month changes
  const activeSelectedDate = useMemo(() => {
    if (selectedDate.startsWith(month)) {
      return selectedDate;
    }
    return month === currentMonthStr ? todayStr : `${month}-01`;
  }, [selectedDate, month, currentMonthStr, todayStr]);

  const isSundayFirst = settings?.firstDayOfWeek === 'sunday';
  const weekdays = isSundayFirst ? WEEKDAY_NAMES_SUN : WEEKDAY_NAMES_MON;

  const monthTitle = `${MONTH_NAMES[monthNum - 1]} ${year}`;

  const handlePrevMonth = () => {
    const d = new Date(year, monthNum - 2, 1);
    const prev = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
    onMonthChange(prev);
  };

  const handleNextMonth = () => {
    const d = new Date(year, monthNum, 1);
    const next = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
    onMonthChange(next);
  };

  const handleToday = () => {
    onMonthChange(currentMonthStr);
    setSelectedDate(todayStr);
  };

  // Calendar cells calculation
  const { leadingDays, daysInMonth, trailingDays } = useMemo(() => {
    const firstDayDate = new Date(year, monthNum - 1, 1);
    const jsDay = firstDayDate.getDay(); // 0 = Sun, 1 = Mon ...
    const leading = isSundayFirst ? jsDay : (jsDay + 6) % 7;

    const totalDays = new Date(year, monthNum, 0).getDate();
    const totalGrid = Math.ceil((leading + totalDays) / 7) * 7;
    const trailing = totalGrid - (leading + totalDays);

    const prevMonthTotal = new Date(year, monthNum - 1, 0).getDate();
    const leadingGhostDays = Array.from({ length: leading }, (_, i) => prevMonthTotal - leading + 1 + i);

    return {
      leadingDays: leadingGhostDays,
      daysInMonth: totalDays,
      trailingDays: trailing,
    };
  }, [year, monthNum, isSundayFirst]);

  // Selected date agenda activities calculation (entries + scheduled tasks)
  const selectedDayActivities: TimetableDayItem[] = useMemo(() => {
    if (!activeSelectedDate) return [];
    const [y, m, d] = activeSelectedDate.split('-').map(Number);
    const dateObj = new Date(y, m - 1, d);
    const dow = dateObj.getDay() as DayOfWeek;

    const holidayOverride = holidayOverrides.find(h => h.date === activeSelectedDate);
    const isHoliday = holidayOverride?.useHolidaySchedule === true;

    const entriesForDay: TimetableEntry[] = isHoliday
      ? (holidaySchedule?.entries || []).map(e => ({
          ...e,
          dayOfWeek: dow,
          date: activeSelectedDate,
          isOverride: true,
          isHolidayEntry: true,
        }))
      : (timetable?.entries || []).filter(e => (e.date ? e.date === activeSelectedDate : e.dayOfWeek === dow));

    return buildTimetableDayItems(entriesForDay, tasks, activeSelectedDate, isHoliday);
  }, [activeSelectedDate, holidayOverrides, holidaySchedule, timetable, tasks]);

  // Selected date formatted title e.g. "Fri, Oct 17, 2026"
  const formattedSelectedDate = useMemo(() => {
    try {
      const [y, m, d] = activeSelectedDate.split('-').map(Number);
      const dateObj = new Date(y, m - 1, d);
      return dateObj.toLocaleDateString('en-US', {
        weekday: 'short',
        month: 'short',
        day: 'numeric',
        year: 'numeric',
      });
    } catch {
      return activeSelectedDate;
    }
  }, [activeSelectedDate]);

  return (
    <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
      {/* LEFT: Calendar Grid (8 cols) */}
      <Card
        as="section"
        aria-label={`Timetable calendar, ${monthTitle}`}
        padding="none"
        className="overflow-hidden lg:col-span-8 border border-line shadow-sm"
      >
        {/* Calendar toolbar matching reference design: < Today > and Month Year */}
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line px-3.5 py-3 sm:px-5 sm:py-4">
          <div className="flex items-center gap-2">
            <div className="flex items-center rounded-lg border border-line bg-surface-sunken/60 p-0.5">
              <button
                type="button"
                onClick={handlePrevMonth}
                aria-label="Previous month"
                className="flex h-10 w-10 items-center justify-center rounded-md text-ink-muted hover:bg-surface hover:text-ink transition-colors pointer-coarse:h-11 pointer-coarse:w-11 sm:h-8 sm:w-8"
              >
                <ChevronLeft className="h-4 w-4" />
              </button>
              <button
                type="button"
                onClick={handleToday}
                className={cn(
                  "min-h-10 px-3 py-1 text-xs font-semibold rounded-md transition-colors sm:min-h-0",
                  month === currentMonthStr
                    ? "bg-brand-600 text-white shadow-sm"
                    : "text-ink-soft hover:bg-surface hover:text-ink"
                )}
              >
                Today
              </button>
              <button
                type="button"
                onClick={handleNextMonth}
                aria-label="Next month"
                className="flex h-10 w-10 items-center justify-center rounded-md text-ink-muted hover:bg-surface hover:text-ink transition-colors pointer-coarse:h-11 pointer-coarse:w-11 sm:h-8 sm:w-8"
              >
                <ChevronRight className="h-4 w-4" />
              </button>
            </div>

            <h2 className="ml-1 text-base font-bold tracking-tight text-ink sm:ml-2 sm:text-lg">{monthTitle}</h2>
          </div>

          {month !== currentMonthStr && (
            <Button variant="subtle" size="sm" onClick={handleToday}>
              Current month
            </Button>
          )}
        </div>

        {/* Days of week header (Sun - Sat or Mon - Sun) */}
        <div aria-hidden="true" className="grid grid-cols-7 border-b border-line bg-surface-sunken/70 text-center">
          {weekdays.map(w => (
            <div key={w} className="py-2.5 text-xs font-semibold text-ink-muted tracking-wide">
              {w}
            </div>
          ))}
        </div>

        {/* Calendar days grid */}
        <div role="group" aria-label="Dates" className="grid grid-cols-7 gap-px bg-line/80">
          {/* Leading ghost cells from previous month */}
          {leadingDays.map((ghostDay, idx) => (
            <div key={`leading-${idx}`} aria-hidden="true" className="min-h-16 select-none bg-surface-sunken/40 p-1.5 sm:min-h-20 sm:p-2 md:min-h-24">
              <span className="text-xs tabular-nums text-ink-subtle">{ghostDay}</span>
            </div>
          ))}

          {/* Current month days */}
          {Array.from({ length: daysInMonth }, (_, i) => {
            const day = i + 1;
            const dateStr = `${year}-${String(monthNum).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
            const dateObj = new Date(year, monthNum - 1, day);
            const dow = dateObj.getDay() as DayOfWeek;

            const isToday = dateStr === todayStr;
            const isSelected = dateStr === activeSelectedDate;

            // Holiday override
            const holidayOverride = holidayOverrides.find(h => h.date === dateStr);
            const isHoliday = holidayOverride?.useHolidaySchedule === true;

            // Date override
            const isOverride = timetable?.overriddenDates?.includes(dateStr) || false;

            // Get activities + scheduled tasks for this day
            const entriesForDay: TimetableEntry[] = isHoliday
              ? (holidaySchedule?.entries || []).map(e => ({
                  ...e,
                  dayOfWeek: dow,
                  date: dateStr,
                  isOverride: true,
                  isHolidayEntry: true,
                }))
              : (timetable?.entries || []).filter(e => (e.date ? e.date === dateStr : e.dayOfWeek === dow));

            const dayActivities = buildTimetableDayItems(entriesForDay, tasks, dateStr, isHoliday);

            const visibleActivities = dayActivities.slice(0, 2);
            const remainingCount = dayActivities.length - 2;

            return (
              <button
                key={dateStr}
                type="button"
                onClick={() => {
                  if (isSelected) {
                    onSelectDate(dateStr);
                  } else {
                    setSelectedDate(dateStr);
                  }
                }}
                aria-label={`${MONTH_NAMES[monthNum - 1]} ${day}, ${year}${isToday ? ', today' : ''}${isSelected ? ', selected, tap again to edit schedule' : ''}`}
                className={cn(
                  'group relative flex min-h-16 min-w-0 flex-col items-stretch justify-start p-1 text-left transition-colors focus-visible:z-10 sm:min-h-20 sm:p-1.5 md:min-h-24 md:p-2',
                  isSelected
                    ? 'bg-blue-50/80 ring-2 ring-inset ring-brand-600 dark:bg-blue-950/40'
                    : isToday
                    ? 'bg-brand-50/40 hover:bg-brand-50/80 dark:bg-blue-950/20'
                    : isHoliday
                    ? 'bg-amber-50/40 hover:bg-amber-100/50 dark:bg-amber-950/20'
                    : 'bg-surface hover:bg-surface-sunken/60'
                )}
              >
                {/* Cell header: day number */}
                <div className="flex items-center justify-between">
                  <span
                    className={cn(
                      'flex h-6 w-6 items-center justify-center rounded-full text-xs font-semibold tabular-nums',
                      isSelected
                        ? 'bg-brand-600 text-white'
                        : isToday
                        ? 'bg-brand-100 font-bold text-brand-800 dark:bg-blue-900 dark:text-blue-200'
                        : 'text-ink'
                    )}
                  >
                    {day}
                  </span>

                  {isHoliday ? (
                    <span title="Holiday Schedule" className="text-amber-600 dark:text-amber-400">
                      <Palmtree className="h-3 w-3" />
                    </span>
                  ) : isOverride ? (
                    <span title="Date Override" className="text-sky-600 dark:text-sky-400">
                      <Sparkles className="h-3 w-3" />
                    </span>
                  ) : null}
                </div>

                {/* Activity previews */}
                <div className="mt-1 flex-1 space-y-1">
                  {visibleActivities.map(act => {
                    const cat = act.categoryId ? catMap.get(act.categoryId) : undefined;
                    const catBg = cat?.color ? `${cat.color}20` : act.kind === 'task' ? '#f5f3ff' : '#eff6ff';
                    const catText = cat?.color || (act.kind === 'task' ? '#6d28d9' : '#2563eb');

                    return (
                      <div
                        key={act.id}
                        className={cn(
                          'truncate rounded px-1.5 py-0.5 text-[10px] font-medium leading-tight transition-opacity',
                          act.kind === 'task' && 'border border-dashed border-brand-300',
                          act.kind === 'task' && act.task.status === 'completed' && 'line-through opacity-60'
                        )}
                        style={{
                          backgroundColor: catBg,
                          color: catText,
                          borderLeft: `2.5px solid ${catText}`,
                        }}
                        title={`${act.kind === 'task' ? '[Task] ' : ''}${act.title} (${formatTimeOfDay(act.startTime, timeFormat)})`}
                      >
                        {act.kind === 'task' ? `✓ ${act.title}` : act.title}
                      </div>
                    );
                  })}
                  {remainingCount > 0 && (
                    <span className="block text-[10px] font-semibold text-ink-muted">
                      +{remainingCount} more
                    </span>
                  )}
                </div>
              </button>
            );
          })}

          {/* Trailing ghost cells to complete the last week row */}
          {Array.from({ length: trailingDays }, (_, i) => (
            <div key={`trailing-${i}`} aria-hidden="true" className="min-h-16 select-none bg-surface-sunken/40 p-1.5 sm:min-h-20 sm:p-2 md:min-h-24">
              <span className="text-xs tabular-nums text-ink-subtle">{i + 1}</span>
            </div>
          ))}
        </div>
      </Card>

      {/* RIGHT: Selected Day Agenda Panel (4 cols) matching reference design */}
      <Card
        as="section"
        aria-label={`Agenda for ${formattedSelectedDate}`}
        className="flex flex-col justify-between border border-line shadow-sm lg:col-span-4"
      >
        <div className="space-y-4">
          <div className="flex items-center justify-between gap-2 border-b border-line pb-3">
            <div className="min-w-0">
              <p className="text-xs font-semibold uppercase tracking-wider text-brand-700">Selected Day</p>
              <h3 className="mt-0.5 truncate text-base font-bold text-ink">{formattedSelectedDate}</h3>
              <p className="mt-0.5 text-[11px] text-ink-muted">Tap a date to preview, or tap again to edit</p>
            </div>
            <Button
              variant="subtle"
              size="sm"
              leadingIcon={<Edit3 className="h-3.5 w-3.5" />}
              onClick={() => onSelectDate(activeSelectedDate)}
              className="min-h-11 shrink-0 sm:min-h-0"
            >
              Edit day
            </Button>
          </div>

          {/* Schedule list */}
          {selectedDayActivities.length === 0 ? (
            <div className="flex flex-col items-center justify-center rounded-xl border border-dashed border-line bg-surface-sunken/40 py-10 text-center">
              <Clock className="h-8 w-8 text-ink-subtle" />
              <p className="mt-2 text-sm font-semibold text-ink">No scheduled activities</p>
              <p className="mt-0.5 text-xs text-ink-muted">This date is currently open / free.</p>
              <Button
                variant="subtle"
                size="sm"
                className="mt-4"
                leadingIcon={<Plus className="h-3.5 w-3.5" />}
                onClick={() => onSelectDate(activeSelectedDate)}
              >
                Schedule activity
              </Button>
            </div>
          ) : (
            <ul className="space-y-2.5 max-h-[460px] overflow-y-auto pr-1">
              {selectedDayActivities.map(act => {
                const cat = act.categoryId ? catMap.get(act.categoryId) : undefined;
                const accentColor = cat?.color || (act.kind === 'task' ? '#6d28d9' : '#2563eb');

                if (act.kind === 'task') {
                  const t = act.task;
                  const isDone = t.status === 'completed';
                  return (
                    <li
                      key={act.id}
                      className={cn(
                        'group relative flex items-start justify-between gap-2 rounded-xl border border-dashed border-brand-300 bg-brand-50/30 p-3 transition-all hover:border-brand-500 hover:shadow-sm dark:bg-brand-950/20',
                        isDone && 'opacity-70'
                      )}
                    >
                      <button
                        type="button"
                        onClick={() => navigateToItem('tasks', t.id)}
                        className="flex min-w-0 flex-1 items-start gap-3 text-left"
                        title="Open task in Tasks"
                      >
                        <span
                          aria-hidden="true"
                          className="mt-0.5 h-full min-h-[36px] w-1 shrink-0 rounded-full"
                          style={{ backgroundColor: accentColor }}
                        />
                        <div className="min-w-0 flex-1">
                          <div className="flex flex-wrap items-center gap-1.5">
                            <p className="text-xs font-semibold tabular-nums text-ink-muted">
                              {formatTimeOfDay(act.startTime, timeFormat)} – {formatTimeOfDay(act.endTime, timeFormat)}
                            </p>
                            <Badge tone="brand">Task</Badge>
                            <Badge tone={isDone ? 'success' : 'neutral'}>{t.status.replace('_', ' ')}</Badge>
                            <span className="text-[11px] tabular-nums text-ink-muted">{t.estimatedTimeMinutes}m</span>
                          </div>
                          <h4 className={cn('mt-0.5 break-words text-sm font-semibold text-ink', isDone && 'line-through text-ink-subtle')}>
                            {t.title}
                          </h4>
                        </div>
                      </button>
                      {onEditTask && (
                        <IconButton
                          label={`Edit task ${t.title}`}
                          size="sm"
                          icon={<Edit3 className="h-3.5 w-3.5" />}
                          onClick={() => onEditTask(t)}
                          className="min-h-11 min-w-11 shrink-0 sm:min-h-0 sm:min-w-0"
                        />
                      )}
                    </li>
                  );
                }

                const entry = act.entry;
                return (
                  <li
                    key={act.id}
                    className="group relative flex items-start gap-3 rounded-xl border border-line bg-surface p-3 transition-all hover:border-brand-300 hover:shadow-sm"
                  >
                    <span
                      aria-hidden="true"
                      className="mt-0.5 h-full min-h-[36px] w-1 shrink-0 rounded-full"
                      style={{ backgroundColor: accentColor }}
                    />
                    <div className="min-w-0 flex-1">
                      <p className="text-xs font-semibold tabular-nums text-ink-muted">
                        {formatTimeOfDay(act.startTime, timeFormat)} – {formatTimeOfDay(act.endTime, timeFormat)}
                      </p>
                      <h4 className="mt-0.5 break-words text-sm font-semibold text-ink">
                        {act.title}
                      </h4>
                      {(entry.taskId || entry.learningAreaTitle || entry.roadmapTopicTitle) && (
                        <div className="mt-1 flex flex-wrap gap-1">
                          {entry.taskId && (
                            <button
                              type="button"
                              onClick={() => navigateToItem('tasks', entry.taskId)}
                              className="inline-flex items-center gap-1 rounded bg-brand-50 px-1.5 py-0.5 text-[10px] font-semibold text-brand-800 hover:bg-brand-100"
                            >
                              <CheckSquare className="h-3 w-3 shrink-0" aria-hidden="true" />
                              Pinned task
                            </button>
                          )}
                          {entry.learningAreaTitle && (
                            <button
                              type="button"
                              onClick={() => entry.learningAreaId && navigateToItem('learning', entry.learningAreaId)}
                              className="inline-flex items-center gap-1 rounded bg-cyan-50 px-1.5 py-0.5 text-[10px] font-semibold text-cyan-800 hover:bg-cyan-100"
                            >
                              <GraduationCap className="h-3 w-3 shrink-0" aria-hidden="true" />
                              {entry.learningAreaTitle}
                            </button>
                          )}
                          {entry.roadmapTopicTitle && (
                            <button
                              type="button"
                              onClick={() => entry.roadmapTopicId && navigateToItem('roadmap', entry.roadmapTopicId)}
                              className="inline-flex items-center gap-1 rounded bg-purple-50 px-1.5 py-0.5 text-[10px] font-semibold text-purple-800 hover:bg-purple-100"
                            >
                              <Milestone className="h-3 w-3 shrink-0" aria-hidden="true" />
                              {entry.roadmapTopicTitle}
                            </button>
                          )}
                        </div>
                      )}
                      {cat && (
                        <div className="mt-1 flex items-center gap-1.5">
                          <span
                            className="h-2 w-2 rounded-full"
                            style={{ backgroundColor: accentColor }}
                          />
                          <span className="text-xs text-ink-muted">{cat.name}</span>
                        </div>
                      )}
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </div>

        {/* Bottom card action */}
        <div className="border-t border-line pt-3 mt-4">
          <Button
            variant="secondary"
            size="sm"
            fullWidth
            onClick={() => onSelectDate(activeSelectedDate)}
          >
            Manage timetable &amp; overrides for this date
          </Button>
        </div>
      </Card>
    </div>
  );
};
