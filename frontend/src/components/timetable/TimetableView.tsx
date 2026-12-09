import React, { useState, useEffect, useCallback, useMemo, useRef } from 'react';
import { Lock, Unlock, Plus, Palmtree, ChevronLeft, ChevronRight, Copy, Trash2, Check, Sparkles, CalendarDays, Play, Edit3, CheckSquare, GraduationCap, Milestone, MoreHorizontal } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appCurrentHhMm, appTodayStr, dayOfWeekOf, monthStrOf, addDaysToDateStr } from '../../lib/appDate.js';
import { formatTimeOfDay } from '../../lib/userPreferences.js';
import { buildTimetableDayItems, computeDurationMinutes } from '../../lib/timetableTasks.js';
import {
  canUpdateActivityStatus,
  getManualCommitmentGroupSegments,
  isManualCommitmentGroupEntry,
  normalizeTimetableEntry,
  resolveHolidayEntriesForDate,
} from '../../lib/dailySchedule.js';
import type {
  Timetable,
  TimetableEntry,
  HolidaySchedule,
  HolidayOverride,
  HolidayEntryStatus,
  DayOfWeek,
  AvailableTimeSlots,
  Task,
  PersonalActivityStatus,
  ScheduleType,
} from '../../types.js';
import { AddActivityModal } from '../modals/AddActivityModal.js';
import { AddTaskModal } from '../modals/AddTaskModal.js';
import { MonthRolloverModal } from '../modals/MonthRolloverModal.js';
import { ScheduleLinkedActivityModal } from '../modals/ScheduleLinkedActivityModal.js';
import { MonthlyCalendarView } from './MonthlyCalendarView.js';
import { DateScheduleModal } from './DateScheduleModal.js';
import { WeeklyPatternView } from './WeeklyPatternView.js';
import { ScheduleExecutionControls, ScheduleTypeBadge } from './ScheduleStatusControls.js';
import { CommitmentGroupModal } from './CommitmentGroupModal.js';
import {
  Alert,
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
  SegmentedControl,
  Select,
  cn,
  useConfirm,
} from '../ui/index.js';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/src/components/shadcn/dropdown-menu';

type ViewMode = 'calendar' | 'patterns' | 'week' | 'day';
type TimetableMode = 'normal' | 'holiday';

const DAY_LABELS: { value: DayOfWeek; name: string }[] = [
  { value: 1, name: 'Monday' },
  { value: 2, name: 'Tuesday' },
  { value: 3, name: 'Wednesday' },
  { value: 4, name: 'Thursday' },
  { value: 5, name: 'Friday' },
  { value: 6, name: 'Saturday' },
  { value: 0, name: 'Sunday' },
];

export const TimetableView: React.FC = () => {
  const {
    categories,
    showToast,
    openAddTaskModal,
    openAddActivityModal,
    navigateToItem,
    activeTimer,
    timerBusy,
    startTimer,
    settings,
    appTimezone,
    timeFormat,
  } = useTimeFlow();
  // App-timezone "today", not the browser's own clock (Issue 24) - this
  // drives the today-lock rule (isToday below) and the week/day date
  // mapping, both of which must agree with the backend's own
  // LocalDate.now(zone).
  const todayDateStr = appTodayStr(appTimezone);
  const todayDayOfWeek = dayOfWeekOf(todayDateStr) as DayOfWeek;
  const currentMonthStr = monthStrOf(todayDateStr);

  const tomorrowDateStr = addDaysToDateStr(todayDateStr, 1);
  // Same designated-holiday-dates source the Dashboard prompt uses (Settings ->
  // persisted DesignatedHolidayDate), so this banner follows the same rule.
  const isTomorrowDesignatedHoliday = settings?.holidayDates?.includes(tomorrowDateStr) ?? false;

  const [mode, setMode] = useState<TimetableMode>('normal');
  const [viewMode, setViewMode] = useState<ViewMode>('calendar');
  const [selectedMonth, setSelectedMonth] = useState(currentMonthStr);
  const [selectedDay, setSelectedDay] = useState<DayOfWeek>(todayDayOfWeek);
  const [selectedDateForModal, setSelectedDateForModal] = useState<string | undefined>(undefined);
  const [selectedDateForScheduleModal, setSelectedDateForScheduleModal] = useState<string | null>(null);
  const [holidayOverrides, setHolidayOverrides] = useState<HolidayOverride[]>([]);
  const [holidayStatuses, setHolidayStatuses] = useState<HolidayEntryStatus[]>([]);
  const [statusUpdatingId, setStatusUpdatingId] = useState<string | null>(null);
  const [nowHhMm, setNowHhMm] = useState<string>(() => appCurrentHhMm(appTimezone));
  const [commitmentGroupModal, setCommitmentGroupModal] = useState<{
    isOpen: boolean;
    date: string;
    groupId?: string | null;
    initialEntries?: TimetableEntry[];
  }>({ isOpen: false, date: '' });

  const [timetable, setTimetable] = useState<Timetable | null>(null);
  const [holidaySchedule, setHolidaySchedule] = useState<HolidaySchedule | null>(null);
  const [tomorrowHolidayOverride, setTomorrowHolidayOverride] = useState<HolidayOverride | null>(null);
  const [tasks, setTasks] = useState<Task[]>([]);
  const [editingTask, setEditingTask] = useState<Task | null>(null);
  const [linkedActivityEntry, setLinkedActivityEntry] = useState<TimetableEntry | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const [ruleBannerDismissed, setRuleBannerDismissed] = useState<boolean>(() => {
    try {
      return localStorage.getItem('timeflow_timetable_rule_dismissed') === '1';
    } catch {
      return false;
    }
  });
  const confirm = useConfirm();

  // Available slots state for day view
  const [dayAvailableSlots, setDayAvailableSlots] = useState<AvailableTimeSlots | null>(null);

  // Modals
  const [isAddOpen, setIsAddOpen] = useState(false);
  const [showRolloverModal, setShowRolloverModal] = useState(false);

  // Holiday entry add modal state
  const [newHolidayTitle, setNewHolidayTitle] = useState('');
  const [newHolidayStart, setNewHolidayStart] = useState('10:00');
  const [newHolidayEnd, setNewHolidayEnd] = useState('12:00');
  const [newHolidayCategory, setNewHolidayCategory] = useState(categories[0]?.id || '');
  const [newHolidayScheduleType, setNewHolidayScheduleType] = useState<ScheduleType>('personal');

  const isFirstTimeSetup = !timetable?.initialSetupCompleted;

  const loadNormalTimetable = useCallback(async (month: string) => {
    setLoading(true);
    try {
      const data = await api.getTimetable(month);
      setTimetable({
        ...data,
        entries: (data.entries || []).map(normalizeTimetableEntry),
      });
      setLoadFailed(false);
    } catch (e: any) {
      setLoadFailed(true);
      showToast('Failed to load timetable', 'error');
    } finally {
      setLoading(false);
    }
  }, [showToast]);

  const loadHolidayStatuses = useCallback(async (month: string) => {
    try {
      const data = await api.getHolidayStatuses(month);
      setHolidayStatuses(data);
    } catch {
      // ignore if unavailable
    }
  }, []);

  const loadHolidaySchedule = useCallback(async () => {
    setLoading(true);
    try {
      const data = await api.getHolidaySchedule();
      setHolidaySchedule(data);
      setLoadFailed(false);
    } catch (e: any) {
      setLoadFailed(true);
      showToast('Failed to load holiday schedule', 'error');
    } finally {
      setLoading(false);
    }
  }, [showToast]);

  const loadTomorrowHolidayStatus = useCallback(async () => {
    try {
      const res = await api.getHolidayOverride(tomorrowDateStr);
      setTomorrowHolidayOverride(res);
    } catch {
      // ignore
    }
  }, [tomorrowDateStr]);

  const loadHolidayOverrides = useCallback(async (month: string) => {
    try {
      const data = await api.getHolidayOverridesForMonth(month);
      setHolidayOverrides(data);
    } catch {
      // ignore
    }
  }, []);

  const loadTasks = useCallback(async () => {
    try {
      const data = await api.getTasks();
      setTasks(data);
    } catch {
      // ignore background task fetch failure
    }
  }, []);

  const taskMap = useMemo(() => new Map(tasks.map(t => [t.id, t])), [tasks]);

  useEffect(() => {
    loadTasks();
    const handleTaskUpdate = () => loadTasks();
    window.addEventListener('timeflow_task_updated', handleTaskUpdate);
    return () => window.removeEventListener('timeflow_task_updated', handleTaskUpdate);
  }, [loadTasks]);

  useEffect(() => {
    if (mode === 'normal') {
      loadNormalTimetable(selectedMonth);
      loadHolidayOverrides(selectedMonth);
      loadHolidayStatuses(selectedMonth);
    } else {
      loadHolidaySchedule();
    }
    loadTomorrowHolidayStatus();
  }, [mode, selectedMonth, loadNormalTimetable, loadHolidaySchedule, loadTomorrowHolidayStatus, loadHolidayOverrides, loadHolidayStatuses]);

  useEffect(() => {
    const handleTimetableUpdate = () => {
      if (mode === 'normal') {
        loadNormalTimetable(selectedMonth);
        loadHolidayOverrides(selectedMonth);
        loadHolidayStatuses(selectedMonth);
      } else {
        loadHolidaySchedule();
      }
    };
    window.addEventListener('timeflow_timetable_updated', handleTimetableUpdate);
    return () => {
      window.removeEventListener('timeflow_timetable_updated', handleTimetableUpdate);
    };
  }, [mode, selectedMonth, loadNormalTimetable, loadHolidaySchedule, loadHolidayOverrides, loadHolidayStatuses]);

  // Compute selected day date string. Anchored on the app-timezone
  // todayDateStr/todayDayOfWeek computed above (Issue 24), not a fresh
  // browser-local `new Date()`.
  const getSelectedDayDateStr = useCallback(() => {
    const diff = (selectedDay === 0 ? 7 : selectedDay) - (todayDayOfWeek === 0 ? 7 : todayDayOfWeek);
    return addDaysToDateStr(todayDateStr, diff);
  }, [selectedDay, todayDateStr, todayDayOfWeek]);

  const selectedDayDateStr = useMemo(
    () => getSelectedDayDateStr(),
    [getSelectedDayDateStr]
  );

  const daySlotsRelevantKey = useMemo(() => {
    if (viewMode !== 'day') return '';
    const taskSig = tasks
      .filter(t => t.date === selectedDayDateStr)
      .map(t => `${t.id}:${t.time || ''}:${t.estimatedTimeMinutes}:${t.status}`)
      .join('|');
    const holidaySig = holidayOverrides.some(
      h => h.date === selectedDayDateStr && h.useHolidaySchedule
    )
      ? `H:${holidaySchedule?.updatedAt || ''}`
      : 'N';
    return `${selectedDayDateStr}::${taskSig}::${holidaySig}`;
  }, [viewMode, selectedDayDateStr, tasks, holidayOverrides, holidaySchedule]);

  // Load available free slots when day view is active or relevant schedule/task/holiday data changes
  useEffect(() => {
    if (viewMode !== 'day') return;
    let cancelled = false;
    api.getAvailableSlots(selectedDayDateStr)
      .then(res => {
        if (!cancelled) setDayAvailableSlots(res);
      })
      .catch(() => {
        if (!cancelled) setDayAvailableSlots(null);
      });
    return () => {
      cancelled = true;
    };
  }, [viewMode, selectedDayDateStr, timetable, daySlotsRelevantKey]);

  const catMap = new Map(categories.map(c => [c.id, c]));

  const isToday = (dayOfWeek: DayOfWeek) => {
    return selectedMonth === currentMonthStr && dayOfWeek === todayDayOfWeek;
  };

  const handleCompleteSetup = async () => {
    try {
      const updated = await api.completeTimetableSetup(selectedMonth);
      setTimetable(updated);
      showToast(
        "Timetable setup completed! Today's schedule is now locked for Planned vs Actual comparison.",
        'success'
      );
    } catch (e: any) {
      showToast(e.message || 'Failed to complete setup', 'error');
    }
  };

  const handleSetHolidayTomorrow = async (apply: boolean) => {
    try {
      const updated = await api.setHolidayOverride(tomorrowDateStr, apply);
      setTomorrowHolidayOverride(updated);
      showToast(
        apply ? 'Holiday Timetable applied for tomorrow!' : 'Regular timetable kept for tomorrow.',
        'success'
      );
    } catch (e: any) {
      showToast(e.message || 'Failed to update holiday schedule', 'error');
    }
  };

  const appTimezoneRef = useRef(appTimezone);
  appTimezoneRef.current = appTimezone;
  const modeRef = useRef(mode);
  modeRef.current = mode;
  const selectedMonthRef = useRef(selectedMonth);
  selectedMonthRef.current = selectedMonth;
  const loadNormalTimetableRef = useRef(loadNormalTimetable);
  loadNormalTimetableRef.current = loadNormalTimetable;
  const loadHolidayStatusesRef = useRef(loadHolidayStatuses);
  loadHolidayStatusesRef.current = loadHolidayStatuses;
  const loadHolidayScheduleRef = useRef(loadHolidaySchedule);
  loadHolidayScheduleRef.current = loadHolidaySchedule;

  useEffect(() => {
    setNowHhMm(appCurrentHhMm(appTimezone));
  }, [appTimezone]);

  useEffect(() => {
    const runReconcile = () => {
      setNowHhMm(appCurrentHhMm(appTimezoneRef.current));
      api.reconcileSchedule()
        .then(res => {
          if (res.updatedCount > 0) {
            if (modeRef.current === 'normal') {
              loadNormalTimetableRef.current(selectedMonthRef.current);
              loadHolidayStatusesRef.current(selectedMonthRef.current);
            } else {
              loadHolidayScheduleRef.current();
            }
          }
        })
        .catch(() => {});
    };

    runReconcile();
    const interval = window.setInterval(runReconcile, 30000);
    return () => window.clearInterval(interval);
  }, []);

  const handleStartEntry = async (entry: TimetableEntry, dateStr?: string) => {
    if (!canUpdateActivityStatus(entry.scheduleType)) {
      showToast('Only personal activities can be started', 'error');
      return;
    }
    setStatusUpdatingId(entry.id);
    try {
      if (entry.isHolidayEntry) {
        const targetDate = dateStr || entry.date || todayDateStr;
        const updated = await api.startHolidayEntry(entry.id, targetDate);
        setHolidayStatuses(prev => {
          const filtered = prev.filter(
            s => !(s.holidayEntryId === entry.id && s.date === targetDate)
          );
          return [
            ...filtered,
            {
              id: `${entry.id}-${targetDate}`,
              holidayEntryId: updated.holidayEntryId,
              date: updated.date,
              status: updated.status,
              startedAt: updated.startedAt,
              completedAt: updated.completedAt,
              executionTiming: updated.executionTiming,
              updatedAt: updated.updatedAt,
            },
          ];
        });
        showToast(
          updated.executionTiming === 'delayed'
            ? `Started "${entry.title}" (Delayed)`
            : `Started "${entry.title}" (On Time)`,
          'success'
        );
      } else {
        const updated = normalizeTimetableEntry(await api.startTimetableEntry(entry.id));
        setTimetable(prev =>
          prev
            ? {
                ...prev,
                entries: prev.entries.map(e => (e.id === entry.id ? { ...e, ...updated } : e)),
              }
            : prev
        );
        showToast(
          updated.executionTiming === 'delayed'
            ? `Started "${entry.title}" (Delayed)`
            : `Started "${entry.title}" (On Time)`,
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

  const handleUpdateEntryStatus = async (
    entry: TimetableEntry,
    nextStatus: PersonalActivityStatus,
    dateStr?: string
  ) => {
    if (!canUpdateActivityStatus(entry.scheduleType)) {
      showToast('Only personal activities support status updates', 'error');
      return;
    }
    setStatusUpdatingId(entry.id);
    try {
      if (entry.isHolidayEntry) {
        const targetDate = dateStr || entry.date || todayDateStr;
        const updated = await api.updateHolidayEntryStatus(entry.id, targetDate, nextStatus);
        setHolidayStatuses(prev => {
          const filtered = prev.filter(
            s => !(s.holidayEntryId === entry.id && s.date === targetDate)
          );
          return [
            ...filtered,
            {
              id: `${entry.id}-${targetDate}`,
              holidayEntryId: updated.holidayEntryId,
              date: updated.date,
              status: updated.status,
              updatedAt: updated.updatedAt,
            },
          ];
        });
      } else {
        const updated = normalizeTimetableEntry(
          await api.updateTimetableEntryStatus(entry.id, nextStatus)
        );
        setTimetable(prev =>
          prev
            ? {
                ...prev,
                entries: prev.entries.map(e => (e.id === entry.id ? { ...e, status: updated.status } : e)),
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

  const handleDeleteCommitmentGroup = async (groupId: string, dateStr: string, dayOfWeek: DayOfWeek) => {
    if (isToday(dayOfWeek)) {
      showToast("Today's timetable is locked! You cannot delete entries for today.", 'warning');
      return;
    }
    const ok = await confirm({
      title: 'Delete fixed commitment group?',
      message: 'All segments belonging to this fixed commitment on this date will be removed.',
      confirmLabel: 'Delete group',
      tone: 'danger',
    });
    if (!ok) return;

    try {
      await api.deleteCommitmentGroup(groupId, selectedMonth, dateStr);
      showToast('Fixed commitment group removed', 'success');
      loadNormalTimetable(selectedMonth);
    } catch (e: any) {
      showToast(e.message || 'Failed to delete commitment group', 'error');
    }
  };

  const handleDeleteNormalEntry = async (entryId: string, dayOfWeek: DayOfWeek) => {
    if (isToday(dayOfWeek)) {
      showToast(
        "Today's timetable is locked! You cannot edit or delete entries for today.",
        'warning'
      );
      return;
    }
    const ok = await confirm({
      title: 'Delete this scheduled activity?',
      message: 'It will be removed from your timetable for the selected month. Time already tracked against it is kept.',
      confirmLabel: 'Delete activity',
      tone: 'danger',
    });
    if (!ok) return;

    try {
      await api.deleteTimetableEntry(selectedMonth, entryId);
      showToast('Activity removed', 'success');
      loadNormalTimetable(selectedMonth);
    } catch (e: any) {
      showToast(e.message || 'Failed to delete activity', 'error');
    }
  };

  const handleAddHolidayActivity = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newHolidayTitle.trim()) return;

    const currentEntries = holidaySchedule?.entries || [];
    const newEntry = {
      id: crypto.randomUUID(),
      title: newHolidayTitle.trim(),
      startTime: newHolidayStart,
      endTime: newHolidayEnd,
      categoryId: newHolidayCategory || (categories[0]?.id || ''),
      scheduleType: newHolidayScheduleType,
    };

    try {
      const updated = await api.updateHolidaySchedule([...currentEntries, newEntry]);
      setHolidaySchedule(updated);
      setNewHolidayTitle('');
      showToast('Added activity to Holiday Schedule', 'success');
    } catch (e: any) {
      showToast(e.message || 'Failed to update holiday schedule', 'error');
    }
  };

  const handleDeleteHolidayActivity = async (id: string) => {
    const ok = await confirm({
      title: 'Delete this holiday activity?',
      message: 'It will be removed from your Holiday Timetable.',
      confirmLabel: 'Delete activity',
      tone: 'danger',
    });
    if (!ok) return;
    const filtered = (holidaySchedule?.entries || []).filter(e => e.id !== id);
    try {
      const updated = await api.updateHolidaySchedule(filtered);
      setHolidaySchedule(updated);
      showToast('Holiday activity removed', 'success');
    } catch (e: any) {
      showToast(e.message || 'Failed to update holiday schedule', 'error');
    }
  };

  const getNextMonth = (monthStr: string) => {
    const [y, m] = monthStr.split('-').map(Number);
    const d = new Date(y, m, 1);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
  };

  const getPrevMonth = (monthStr: string) => {
    const [y, m] = monthStr.split('-').map(Number);
    const d = new Date(y, m - 2, 1);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
  };

  // Calculate specific date string for each day column in current week.
  // Same app-timezone anchor as getSelectedDayDateStr above (Issue 24).
  const getWeekDateForDay = (dow: DayOfWeek) => {
    const diff = (dow === 0 ? 7 : dow) - (todayDayOfWeek === 0 ? 7 : todayDayOfWeek);
    return addDaysToDateStr(todayDateStr, diff);
  };

  const showInitialLoading = loading && (mode === 'normal' ? !timetable : !holidaySchedule);
  const showLoadError = !loading && loadFailed && (mode === 'normal' ? !timetable : !holidaySchedule);
  const retryLoad = () => (mode === 'normal' ? loadNormalTimetable(selectedMonth) : loadHolidaySchedule());

  const VIEW_OPTIONS: { value: ViewMode; label: string; ariaLabel?: string }[] = [
    { value: 'calendar', label: 'Month', ariaLabel: 'Monthly calendar' },
    { value: 'patterns', label: 'Patterns', ariaLabel: 'Weekly patterns' },
    { value: 'week', label: 'Week' },
    { value: 'day', label: 'Day' },
  ];

  const tomorrowApplied = !!tomorrowHolidayOverride?.useHolidaySchedule;
  const tomorrowKept = !!tomorrowHolidayOverride?.promptAnswered && !tomorrowHolidayOverride.useHolidaySchedule;

  return (
    <div className="space-y-6 pb-12">
      {/* Month Rollover Modal */}
      {showRolloverModal && (
        <MonthRolloverModal
          currentMonth={selectedMonth}
          nextMonth={getNextMonth(selectedMonth)}
          onClose={() => setShowRolloverModal(false)}
          onResolved={() => {
            setShowRolloverModal(false);
            loadNormalTimetable(selectedMonth);
          }}
        />
      )}

      {/* Add Activity Modal */}
      <AddActivityModal
        isOpen={isAddOpen}
        onClose={() => {
          setIsAddOpen(false);
          setSelectedDateForModal(undefined);
        }}
        currentMonth={selectedMonth}
        initialDayOfWeek={selectedDay}
        initialDate={selectedDateForModal}
        isFirstTimeSetup={isFirstTimeSetup}
        timetable={timetable}
        onActivityCreated={() => loadNormalTimetable(selectedMonth)}
      />

      <PageHeader
        title="Timetable planner"
        description="Plan your study schedule with calendar, weekly patterns, and daily schedules."
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <SegmentedControl<TimetableMode>
              label="Timetable type"
              value={mode}
              onChange={setMode}
              options={[
                { value: 'normal', label: 'Normal monthly' },
                { value: 'holiday', label: 'Holiday', icon: <Palmtree aria-hidden="true" className="h-4 w-4" /> },
              ]}
            />
            {mode === 'normal' && (
              <Button
                leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />}
                onClick={() => {
                  setSelectedDateForModal(undefined);
                  setIsAddOpen(true);
                }}
              >
                Add schedule
              </Button>
            )}
          </div>
        }
      />

      {/* Mode A: NORMAL TIMETABLE */}
      {mode === 'normal' && (
        <div className="space-y-5">
          {/* Toolbar: month selector, view mode, rollover */}
          <Card padding="sm" className="flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
            <div className="flex flex-wrap items-center gap-1.5">
              <IconButton
                label="Previous month"
                size="sm"
                icon={<ChevronLeft aria-hidden="true" className="h-4 w-4" />}
                onClick={() => setSelectedMonth(getPrevMonth(selectedMonth))}
                className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
              />
              <span aria-live="polite" className="min-w-20 px-1 text-center text-sm font-semibold tabular-nums text-ink">
                {selectedMonth}
              </span>
              <IconButton
                label="Next month"
                size="sm"
                icon={<ChevronRight aria-hidden="true" className="h-4 w-4" />}
                onClick={() => setSelectedMonth(getNextMonth(selectedMonth))}
                className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
              />
              {selectedMonth === currentMonthStr && (
                <Badge tone="success" className="ml-1">
                  Current month
                </Badge>
              )}
            </div>

            <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
              <SegmentedControl<ViewMode> label="Timetable view" size="sm" value={viewMode} onChange={setViewMode} options={VIEW_OPTIONS} />
              <Button variant="secondary" size="sm" leadingIcon={<Copy aria-hidden="true" className="h-3.5 w-3.5" />} onClick={() => setShowRolloverModal(true)}>
                Next month rollover
              </Button>
            </div>
          </Card>

          {/* First-time setup vs normal editing rule */}
          {isFirstTimeSetup ? (
            <Alert
              tone="success"
              title="First-time timetable setup mode"
              action={
                <Button size="sm" onClick={handleCompleteSetup}>
                  Finish setup &amp; lock in baseline
                </Button>
              }
            >
              You are designing your schedule for <strong>{selectedMonth}</strong>. Each weekday you add applies across the whole month.{' '}
              <strong>Today&apos;s date is locked</strong> and will start following this schedule from tomorrow.
            </Alert>
          ) : !ruleBannerDismissed ? (
            <Alert
              tone="warning"
              title="Timetable editing rule"
              onDismiss={() => {
                setRuleBannerDismissed(true);
                try {
                  localStorage.setItem('timeflow_timetable_rule_dismissed', '1');
                } catch {
                  // ignore storage errors
                }
              }}
            >
              Today&apos;s timetable is <strong>locked</strong> to preserve your original plan for real planned vs actual comparisons. Tomorrow and other future dates are{' '}
              <strong>editable</strong>. Past dates remain historical records.
            </Alert>
          ) : null}

          {/* Tomorrow holiday timetable check: only for designated holiday dates, and only until answered (same rule as the Dashboard prompt) */}
          {isTomorrowDesignatedHoliday && !tomorrowHolidayOverride?.promptAnswered && (
            <Alert
              tone="warning"
              title={`Holiday timetable check: tomorrow (${tomorrowDateStr})`}
              action={
                <div className="flex flex-wrap items-center gap-2">
                  <Button
                    size="sm"
                    variant={tomorrowApplied ? 'primary' : 'secondary'}
                    leadingIcon={tomorrowApplied ? <Check aria-hidden="true" className="h-3.5 w-3.5" /> : undefined}
                    onClick={() => handleSetHolidayTomorrow(true)}
                  >
                    {tomorrowApplied ? 'Holiday schedule applied' : 'Yes, apply holiday timetable'}
                  </Button>
                  <Button
                    size="sm"
                    variant={tomorrowKept ? 'primary' : 'secondary'}
                    leadingIcon={tomorrowKept ? <Check aria-hidden="true" className="h-3.5 w-3.5" /> : undefined}
                    onClick={() => handleSetHolidayTomorrow(false)}
                  >
                    {tomorrowKept ? 'Regular timetable kept' : 'No, keep regular timetable'}
                  </Button>
                </div>
              }
            >
              Tomorrow is identified as a holiday. Do you want to apply your Holiday Timetable?
            </Alert>
          )}

          {showInitialLoading ? (
            <LoadingState label="Loading your timetable…" />
          ) : showLoadError ? (
            <ErrorState title="We couldn't load your timetable" description="Check your connection and try again." onRetry={retryLoad} />
          ) : (
            <>
              {/* VIEW: WEEK */}
              {viewMode === 'week' && (
                <ul className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4 2xl:grid-cols-7">
                  {DAY_LABELS.map(day => {
                    const isDayToday = isToday(day.value);
                    const isLockedForEdits = isDayToday;
                    const dateForDay = getWeekDateForDay(day.value);

                    const dayEntries = (timetable?.entries || [])
                      .filter(e => (e.date ? e.date === dateForDay : e.dayOfWeek === day.value))
                      .map(normalizeTimetableEntry)
                      .sort((a, b) => a.startTime.localeCompare(b.startTime));
                    const isDayHoliday = holidayOverrides.some(h => h.date === dateForDay && h.useHolidaySchedule);
                    const effectiveDayEntries = isDayHoliday
                      ? resolveHolidayEntriesForDate(holidaySchedule?.entries || [], day.value, dateForDay, holidayStatuses)
                      : dayEntries;
                    const dayItems = buildTimetableDayItems(effectiveDayEntries, tasks, dateForDay, isDayHoliday);

                    return (
                      <li key={day.value} className="min-w-0">
                        <Card
                          as="section"
                          aria-label={`${day.name} ${dateForDay}`}
                          padding="none"
                          className={cn('flex h-full flex-col overflow-hidden', isDayToday && 'border-amber-300')}
                        >
                          <div className={cn('flex items-start justify-between gap-2 border-b p-3', isDayToday ? 'border-amber-200 bg-amber-50' : 'border-line bg-surface-sunken/70')}>
                            <div className="min-w-0">
                              <h3 className="text-sm font-semibold text-ink">{day.name}</h3>
                              <p className="text-xs tabular-nums text-ink-muted">{dateForDay.slice(5)}</p>
                              {isDayToday && (
                                <p className="mt-1 flex items-center gap-1 text-xs font-semibold text-amber-800">
                                  {isLockedForEdits ? (
                                    <>
                                      <Lock aria-hidden="true" className="h-3 w-3" /> Today (locked)
                                    </>
                                  ) : (
                                    <>
                                      <Unlock aria-hidden="true" className="h-3 w-3" /> Today (editable)
                                    </>
                                  )}
                                </p>
                              )}
                            </div>
                            <Badge tone="neutral" className="tabular-nums" aria-label={`${dayItems.length} items`}>
                              {dayItems.length}
                            </Badge>
                          </div>

                          <div className="min-h-40 flex-1 space-y-2 p-2">
                            {dayItems.length === 0 ? (
                              <p className="flex h-full min-h-32 items-center justify-center p-4 text-center text-xs text-ink-subtle">Free / open</p>
                            ) : (
                              dayItems.map(item => {
                                const cat = item.categoryId ? catMap.get(item.categoryId) : undefined;
                                if (item.kind === 'task') {
                                  const t = item.task;
                                  const isDone = t.status === 'completed';
                                  return (
                                    <div key={item.id} className={cn('space-y-1.5 rounded-card border border-dashed border-brand-300 bg-brand-50/30 p-2.5 shadow-card dark:bg-brand-950/20', isDone && 'opacity-70')}>
                                      <div className="flex items-start justify-between gap-1">
                                        <span className="text-xs font-semibold tabular-nums text-brand-800 dark:text-brand-300">
                                          {formatTimeOfDay(item.startTime, timeFormat)} – {formatTimeOfDay(item.endTime, timeFormat)}
                                        </span>
                                        <div className="flex items-center gap-0.5">
                                          {!isDone && (
                                            <IconButton
                                              label={`Track ${t.title}`}
                                              size="sm"
                                              disabled={timerBusy}
                                              variant="ghost"
                                              icon={<Play aria-hidden="true" className="h-3 w-3 fill-current" />}
                                              onClick={() =>
                                                startTimer({
                                                  title: t.title,
                                                  taskId: t.id,
                                                  learningAreaId: t.learningAreaId,
                                                  roadmapTopicId: t.roadmapTopicId,
                                                  categoryId: t.categoryId,
                                                  plannedMinutes: t.estimatedTimeMinutes || 30,
                                                })
                                              }
                                            />
                                          )}
                                          <IconButton
                                            label={`Edit task ${t.title}`}
                                            size="sm"
                                            variant="ghost"
                                            icon={<Edit3 aria-hidden="true" className="h-3 w-3" />}
                                            onClick={() => setEditingTask(t)}
                                          />
                                        </div>
                                      </div>
                                      <button
                                        type="button"
                                        onClick={() => navigateToItem('tasks', t.id)}
                                        className={cn('block w-full text-left break-words text-sm font-medium leading-snug text-ink hover:text-brand-700', isDone && 'line-through text-ink-subtle')}
                                        title="Open task in Tasks"
                                      >
                                        {t.title}
                                      </button>
                                      <div className="flex flex-wrap items-center gap-1">
                                        <Badge tone="brand">Task</Badge>
                                        <Badge tone={isDone ? 'success' : 'neutral'}>{t.status.replace('_', ' ')}</Badge>
                                      </div>
                                      {cat && <CategoryChip name={cat.name} color={cat.color} />}
                                    </div>
                                  );
                                }

                                const entry = normalizeTimetableEntry(item.entry);
                                const isPersonal = canUpdateActivityStatus(entry.scheduleType);
                                const canLinkActivity = !entry.isHolidayEntry && entry.scheduleType !== 'break';
                                const canTrackEntry = !entry.isHolidayEntry && isPersonal;
                                const canDeleteEntry = !isLockedForEdits && !entry.isHolidayEntry;
                                const hasMenuActions = canLinkActivity || canTrackEntry || canDeleteEntry;
                                return (
                                  <div key={entry.id} className="space-y-1.5 rounded-card border border-line bg-surface p-2.5 shadow-card">
                                    <div className="flex items-start justify-between gap-1">
                                      <span className="text-xs font-semibold tabular-nums text-ink-soft">
                                        {formatTimeOfDay(entry.startTime, timeFormat)} – {formatTimeOfDay(entry.endTime, timeFormat)}
                                      </span>
                                      <div className="flex items-center gap-1">
                                        {!canDeleteEntry && (
                                          <span className="text-ink-subtle" title="Locked">
                                            <Lock aria-hidden="true" className="h-3 w-3" />
                                            <span className="sr-only">Locked</span>
                                          </span>
                                        )}
                                        {hasMenuActions && (
                                          <DropdownMenu>
                                            <DropdownMenuTrigger asChild>
                                              <IconButton
                                                label={`Actions for ${entry.title}`}
                                                size="sm"
                                                variant="ghost"
                                                className="-mr-1.5 -mt-1.5"
                                                icon={<MoreHorizontal aria-hidden="true" className="h-4 w-4" />}
                                              />
                                            </DropdownMenuTrigger>
                                            <DropdownMenuContent align="end">
                                              {canLinkActivity && (
                                                <DropdownMenuItem
                                                  disabled={timerBusy}
                                                  onSelect={() => setLinkedActivityEntry(entry)}
                                                >
                                                  <Plus aria-hidden="true" className="h-4 w-4" />
                                                  <span>Start linked activity</span>
                                                </DropdownMenuItem>
                                              )}
                                              {canTrackEntry && (
                                                <DropdownMenuItem
                                                  disabled={timerBusy}
                                                  onSelect={() =>
                                                    startTimer({
                                                      title: entry.title,
                                                      timetableEntryId: entry.id,
                                                      taskId: entry.taskId,
                                                      learningAreaId: entry.learningAreaId,
                                                      roadmapTopicId: entry.roadmapTopicId,
                                                      categoryId: entry.categoryId,
                                                      plannedMinutes: computeDurationMinutes(entry.startTime, entry.endTime),
                                                    })
                                                  }
                                                >
                                                  <Play aria-hidden="true" className="h-4 w-4" />
                                                  <span>Track time</span>
                                                </DropdownMenuItem>
                                              )}
                                              {canDeleteEntry && (canLinkActivity || canTrackEntry) && <DropdownMenuSeparator />}
                                              {canDeleteEntry && (
                                                <DropdownMenuItem
                                                  variant="destructive"
                                                  onSelect={() => handleDeleteNormalEntry(entry.id, day.value)}
                                                >
                                                  <Trash2 aria-hidden="true" className="h-4 w-4" />
                                                  <span>Delete</span>
                                                </DropdownMenuItem>
                                              )}
                                            </DropdownMenuContent>
                                          </DropdownMenu>
                                        )}
                                      </div>
                                    </div>
                                    <div className="flex flex-wrap items-center gap-1.5">
                                      <p className="break-words text-sm font-medium leading-snug text-ink">{entry.title}</p>
                                      <ScheduleTypeBadge scheduleType={entry.scheduleType} />
                                    </div>
                                    {entry.description && <p className="line-clamp-2 break-words text-xs text-ink-muted">{entry.description}</p>}
                                    {isPersonal && (
                                      <ScheduleExecutionControls
                                        scheduleType={entry.scheduleType}
                                        status={entry.status}
                                        startedAt={entry.startedAt}
                                        executionTiming={entry.executionTiming}
                                        entryDate={entry.date || dateForDay}
                                        startTime={entry.startTime}
                                        endTime={entry.endTime}
                                        todayStr={todayDateStr}
                                        nowHhMm={nowHhMm}
                                        busy={statusUpdatingId === entry.id}
                                        onStart={() => handleStartEntry(entry, dateForDay)}
                                      />
                                    )}
                                    {(entry.taskId || entry.learningAreaTitle || entry.roadmapTopicTitle) && (
                                      <div className="flex flex-wrap gap-1 pt-0.5">
                                        {entry.taskId && (
                                          <button
                                            type="button"
                                            onClick={() => navigateToItem('tasks', entry.taskId)}
                                            className="inline-flex max-w-full items-center gap-1 rounded bg-brand-50 px-1.5 py-0.5 text-[10px] font-semibold text-brand-800 hover:bg-brand-100 dark:bg-brand-950/50 dark:text-brand-300"
                                            title="Open pinned task"
                                          >
                                            <CheckSquare className="h-3 w-3 shrink-0" aria-hidden="true" />
                                            <span className="truncate">{taskMap.get(entry.taskId)?.title || 'Task'}</span>
                                          </button>
                                        )}
                                        {entry.learningAreaTitle && (
                                          <button
                                            type="button"
                                            onClick={() => entry.learningAreaId && navigateToItem('learning', entry.learningAreaId)}
                                            className="inline-flex max-w-full items-center gap-1 rounded bg-cyan-50 px-1.5 py-0.5 text-[10px] font-semibold text-cyan-800 hover:bg-cyan-100 dark:bg-cyan-950/50 dark:text-cyan-300"
                                            title="Open learning goal"
                                          >
                                            <GraduationCap className="h-3 w-3 shrink-0" aria-hidden="true" />
                                            <span className="truncate">{entry.learningAreaTitle}</span>
                                          </button>
                                        )}
                                        {entry.roadmapTopicTitle && (
                                          <button
                                            type="button"
                                            onClick={() => entry.roadmapTopicId && navigateToItem('roadmap', entry.roadmapTopicId)}
                                            className="inline-flex max-w-full items-center gap-1 rounded bg-purple-50 px-1.5 py-0.5 text-[10px] font-semibold text-purple-800 hover:bg-purple-100 dark:bg-purple-950/50 dark:text-purple-300"
                                            title="Open roadmap topic"
                                          >
                                            <Milestone className="h-3 w-3 shrink-0" aria-hidden="true" />
                                            <span className="truncate">{entry.roadmapTopicTitle}</span>
                                          </button>
                                        )}
                                      </div>
                                    )}
                                    {cat && <CategoryChip name={cat.name} color={cat.color} />}
                                  </div>
                                );
                              })
                            )}
                          </div>

                          <div className="border-t border-line p-2 text-center">
                            {!isLockedForEdits ? (
                              <Button
                                variant="ghost"
                                size="sm"
                                fullWidth
                                className="text-brand-700"
                                leadingIcon={<Plus aria-hidden="true" className="h-3.5 w-3.5" />}
                                aria-label={`Add activity on ${day.name}`}
                                onClick={() => {
                                  setSelectedDay(day.value);
                                  setSelectedDateForModal(dateForDay);
                                  setIsAddOpen(true);
                                }}
                              >
                                Add activity
                              </Button>
                            ) : (
                              <span className="text-xs font-medium text-ink-subtle">Historical record locked</span>
                            )}
                          </div>
                        </Card>
                      </li>
                    );
                  })}
                </ul>
              )}

              {/* VIEW: DAY */}
              {viewMode === 'day' && (
                <div className="grid grid-cols-1 gap-4 lg:grid-cols-3 lg:gap-6">
                  {/* Left: scheduled activities */}
                  <Card as="section" aria-label="Scheduled activities" className="space-y-4 lg:col-span-2">
                    <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line pb-3">
                      <div className="flex items-center gap-2">
                        <Field label="Day of the week" hideLabel>
                          <Select size="sm" value={selectedDay} onChange={e => setSelectedDay(Number(e.target.value) as DayOfWeek)} wrapperClassName="min-w-44">
                            {DAY_LABELS.map(d => (
                              <option key={d.value} value={d.value}>
                                {d.name} {isToday(d.value) ? '(Today - Locked)' : ''}
                              </option>
                            ))}
                          </Select>
                        </Field>
                        <span className="text-sm tabular-nums text-ink-muted">{getSelectedDayDateStr()}</span>
                      </div>

                      {isToday(selectedDay) ? (
                        <Badge tone="warning" icon={<Lock aria-hidden="true" />}>
                          Today locked
                        </Badge>
                      ) : (
                        <div className="flex flex-wrap items-center gap-2">
                          <Button
                            size="sm"
                            variant="secondary"
                            leadingIcon={<Plus aria-hidden="true" className="h-3.5 w-3.5" />}
                            onClick={() =>
                              setCommitmentGroupModal({
                                isOpen: true,
                                date: getSelectedDayDateStr(),
                              })
                            }
                            className="min-h-11 sm:min-h-0"
                          >
                            Add fixed commitment
                          </Button>
                          <Button
                            size="sm"
                            leadingIcon={<Plus aria-hidden="true" className="h-3.5 w-3.5" />}
                            onClick={() => {
                              setSelectedDateForModal(getSelectedDayDateStr());
                              setIsAddOpen(true);
                            }}
                            className="min-h-11 sm:min-h-0"
                          >
                            Add to this day
                          </Button>
                        </div>
                      )}
                    </div>

                    {(() => {
                      const dayDate = getSelectedDayDateStr();
                      const dayEntries = (timetable?.entries || [])
                        .filter(e => (e.date ? e.date === dayDate : e.dayOfWeek === selectedDay))
                        .map(normalizeTimetableEntry)
                        .sort((a, b) => a.startTime.localeCompare(b.startTime));
                      const isDayHoliday = holidayOverrides.some(h => h.date === dayDate && h.useHolidaySchedule);
                      const effectiveDayEntries = isDayHoliday
                        ? resolveHolidayEntriesForDate(holidaySchedule?.entries || [], selectedDay, dayDate, holidayStatuses)
                        : dayEntries;
                      const dayItems = buildTimetableDayItems(effectiveDayEntries, tasks, dayDate, isDayHoliday);

                      if (dayItems.length === 0) {
                        return <EmptyState icon={<CalendarDays />} title="Nothing scheduled" description="No scheduled activities for this day. The entire day is open for flexible tasks." />;
                      }

                      return (
                        <ul className="space-y-3">
                          {dayItems.map(item => {
                            const cat = item.categoryId ? catMap.get(item.categoryId) : undefined;
                            if (item.kind === 'task') {
                              const t = item.task;
                              const isDone = t.status === 'completed';
                              return (
                                <li key={item.id} className={cn('flex flex-wrap items-center justify-between gap-3 rounded-card border border-dashed border-brand-300 bg-brand-50/30 p-3.5 dark:bg-brand-950/20', isDone && 'opacity-70')}>
                                  <div className="flex min-w-0 flex-1 items-center gap-3">
                                    <span className="shrink-0 rounded-md border border-brand-200 bg-surface px-2.5 py-1 text-xs font-semibold tabular-nums text-brand-800 dark:text-brand-300">
                                      {formatTimeOfDay(item.startTime, timeFormat)} – {formatTimeOfDay(item.endTime, timeFormat)}
                                    </span>
                                    <div className="min-w-0">
                                      <button
                                        type="button"
                                        onClick={() => navigateToItem('tasks', t.id)}
                                        className={cn('block text-left break-words text-sm font-semibold text-ink hover:text-brand-700', isDone && 'line-through text-ink-subtle')}
                                        title="Open task in Tasks"
                                      >
                                        {t.title}
                                      </button>
                                      <div className="mt-1 flex flex-wrap items-center gap-1.5">
                                        <Badge tone="brand">Task</Badge>
                                        <Badge tone={isDone ? 'success' : 'neutral'}>{t.status.replace('_', ' ')}</Badge>
                                        <span className="text-xs tabular-nums text-ink-muted">{t.estimatedTimeMinutes}m</span>
                                      </div>
                                    </div>
                                  </div>

                                  <div className="flex shrink-0 items-center gap-1.5">
                                    {cat && <CategoryChip name={cat.name} color={cat.color} className="max-sm:hidden" />}
                                    {!isDone && (
                                      <Button
                                        size="sm"
                                        variant={activeTimer?.taskId === t.id ? 'primary' : 'subtle'}
                                        disabled={timerBusy}
                                        leadingIcon={<Play aria-hidden="true" className="h-3.5 w-3.5 fill-current" />}
                                        onClick={() =>
                                          startTimer({
                                            title: t.title,
                                            taskId: t.id,
                                            learningAreaId: t.learningAreaId,
                                            roadmapTopicId: t.roadmapTopicId,
                                            categoryId: t.categoryId,
                                            plannedMinutes: t.estimatedTimeMinutes || 30,
                                          })
                                        }
                                        className="min-h-11 sm:min-h-0"
                                      >
                                        {activeTimer?.taskId === t.id ? 'Tracking' : 'Track'}
                                      </Button>
                                    )}
                                    <IconButton
                                      label={`Edit task ${t.title}`}
                                      size="sm"
                                      icon={<Edit3 aria-hidden="true" className="h-4 w-4" />}
                                      onClick={() => setEditingTask(t)}
                                      className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
                                    />
                                  </div>
                                </li>
                              );
                            }

                            const entry = normalizeTimetableEntry(item.entry);
                            const isLocked = isToday(selectedDay);
                            const isPersonal = canUpdateActivityStatus(entry.scheduleType);
                            const isManualGroup = isManualCommitmentGroupEntry(entry);
                            const groupSegments = isManualGroup && entry.commitmentGroupId
                              ? getManualCommitmentGroupSegments(dayEntries, entry.commitmentGroupId)
                              : [];
                            return (
                              <li key={entry.id} className="flex flex-col gap-3 rounded-card border border-line bg-surface-sunken/50 p-3.5">
                                <div className="flex flex-wrap items-center justify-between gap-3">
                                  <div className="flex min-w-0 flex-1 items-center gap-3">
                                    <span className="shrink-0 rounded-md border border-line bg-surface px-2.5 py-1 text-xs font-semibold tabular-nums text-ink-soft">
                                      {formatTimeOfDay(entry.startTime, timeFormat)} – {formatTimeOfDay(entry.endTime, timeFormat)}
                                    </span>
                                    <div className="min-w-0">
                                      <div className="flex flex-wrap items-center gap-1.5">
                                        <p className="break-words text-sm font-semibold text-ink">{entry.title}</p>
                                        <ScheduleTypeBadge scheduleType={entry.scheduleType} />
                                        {groupSegments.length > 1 && <Badge tone="neutral">Grouped</Badge>}
                                      </div>
                                      {entry.description && <p className="mt-0.5 break-words text-xs text-ink-muted">{entry.description}</p>}
                                      {(entry.taskId || entry.learningAreaTitle || entry.roadmapTopicTitle) && (
                                        <div className="mt-1 flex flex-wrap gap-1.5">
                                          {entry.taskId && (
                                            <button
                                              type="button"
                                              onClick={() => navigateToItem('tasks', entry.taskId)}
                                              className="inline-flex max-w-full items-center gap-1 rounded-md bg-brand-50 px-2 py-0.5 text-[11px] font-semibold text-brand-800 hover:bg-brand-100 dark:bg-brand-950/50 dark:text-brand-300"
                                              title="Open pinned task"
                                            >
                                              <CheckSquare className="h-3 w-3 shrink-0" aria-hidden="true" />
                                              <span className="truncate">Task: {taskMap.get(entry.taskId)?.title || 'Linked task'}</span>
                                            </button>
                                          )}
                                          {entry.learningAreaTitle && (
                                            <button
                                              type="button"
                                              onClick={() => entry.learningAreaId && navigateToItem('learning', entry.learningAreaId)}
                                              className="inline-flex max-w-full items-center gap-1 rounded-md bg-cyan-50 px-2 py-0.5 text-[11px] font-semibold text-cyan-800 hover:bg-cyan-100 dark:bg-cyan-950/50 dark:text-cyan-300"
                                              title="Open linked learning goal"
                                            >
                                              <GraduationCap className="h-3 w-3 shrink-0" aria-hidden="true" />
                                              <span className="truncate">Learning: {entry.learningAreaTitle}</span>
                                            </button>
                                          )}
                                          {entry.roadmapTopicTitle && (
                                            <button
                                              type="button"
                                              onClick={() => entry.roadmapTopicId && navigateToItem('roadmap', entry.roadmapTopicId)}
                                              className="inline-flex max-w-full items-center gap-1 rounded-md bg-purple-50 px-2 py-0.5 text-[11px] font-semibold text-purple-800 hover:bg-purple-100 dark:bg-purple-950/50 dark:text-purple-300"
                                              title="Open linked roadmap topic"
                                            >
                                              <Milestone className="h-3 w-3 shrink-0" aria-hidden="true" />
                                              <span className="truncate">Topic: {entry.roadmapTopicTitle}</span>
                                            </button>
                                          )}
                                        </div>
                                      )}
                                    </div>
                                  </div>

                                  <div className="flex shrink-0 flex-wrap items-center gap-2">
                                    {cat && <CategoryChip name={cat.name} color={cat.color} className="max-sm:hidden" />}
                                    {!entry.isHolidayEntry && entry.scheduleType !== 'break' && (
                                      <Button
                                        size="sm"
                                        variant="subtle"
                                        disabled={timerBusy}
                                        leadingIcon={<Plus aria-hidden="true" className="h-3.5 w-3.5" />}
                                        onClick={() => setLinkedActivityEntry(entry)}
                                        className="min-h-11 sm:min-h-0"
                                      >
                                        Work on…
                                      </Button>
                                    )}
                                    {!entry.isHolidayEntry && isPersonal && (
                                      <Button
                                        size="sm"
                                        variant={activeTimer?.timetableEntryId === entry.id ? 'primary' : 'subtle'}
                                        disabled={timerBusy}
                                        leadingIcon={<Play aria-hidden="true" className="h-3.5 w-3.5 fill-current" />}
                                        onClick={() =>
                                          startTimer({
                                            title: entry.title,
                                            timetableEntryId: entry.id,
                                            taskId: entry.taskId,
                                            learningAreaId: entry.learningAreaId,
                                            roadmapTopicId: entry.roadmapTopicId,
                                            categoryId: entry.categoryId,
                                            plannedMinutes: computeDurationMinutes(entry.startTime, entry.endTime),
                                          })
                                        }
                                        className="min-h-11 sm:min-h-0"
                                      >
                                        {activeTimer?.timetableEntryId === entry.id ? 'Tracking' : 'Track'}
                                      </Button>
                                    )}
                                    {!isLocked && !entry.isHolidayEntry && isManualGroup && entry.commitmentGroupId && (
                                      <>
                                        <Button
                                          size="sm"
                                          variant="subtle"
                                          onClick={() =>
                                            setCommitmentGroupModal({
                                              isOpen: true,
                                              date: dayDate,
                                              groupId: entry.commitmentGroupId,
                                              initialEntries: groupSegments,
                                            })
                                          }
                                          className="min-h-11 sm:min-h-0"
                                        >
                                          Edit group
                                        </Button>
                                        <IconButton
                                          label={`Delete commitment group ${entry.title}`}
                                          size="sm"
                                          variant="ghost-danger"
                                          icon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
                                          onClick={() => handleDeleteCommitmentGroup(entry.commitmentGroupId!, dayDate, selectedDay)}
                                          className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
                                        />
                                      </>
                                    )}
                                    {!isLocked && !entry.isHolidayEntry && !isManualGroup && (
                                      <IconButton
                                        label={`Delete ${entry.title}`}
                                        size="sm"
                                        variant="ghost-danger"
                                        icon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
                                        onClick={() => handleDeleteNormalEntry(entry.id, selectedDay)}
                                        className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
                                      />
                                    )}
                                  </div>
                                </div>

                                {isPersonal && (
                                  <ScheduleExecutionControls
                                    scheduleType={entry.scheduleType}
                                    status={entry.status}
                                    startedAt={entry.startedAt}
                                    executionTiming={entry.executionTiming}
                                    entryDate={entry.date || dayDate}
                                    startTime={entry.startTime}
                                    endTime={entry.endTime}
                                    todayStr={todayDateStr}
                                    nowHhMm={nowHhMm}
                                    busy={statusUpdatingId === entry.id}
                                    onStart={() => handleStartEntry(entry, dayDate)}
                                  />
                                )}
                              </li>
                            );
                          })}
                        </ul>
                      );
                    })()}
                  </Card>

                  {/* Right: available free slots */}
                  <Card as="section" aria-labelledby="free-slots-title" className="space-y-4">
                    <SectionHeading
                      id="free-slots-title"
                      icon={<Sparkles />}
                      title="Available free slots"
                      actions={
                        dayAvailableSlots ? (
                          <Badge tone="brand" className="tabular-nums">
                            {Math.floor(dayAvailableSlots.totalFreeMinutes / 60)}h {dayAvailableSlots.totalFreeMinutes % 60}m open
                          </Badge>
                        ) : undefined
                      }
                    />

                    <p className="text-sm text-ink-muted">
                      Free intervals between scheduled timetable blocks on {getSelectedDayDateStr()}. Plan tasks into these open slots:
                    </p>

                    {!dayAvailableSlots || dayAvailableSlots.freeSlots.length === 0 ? (
                      <p className="rounded-control bg-surface-sunken px-4 py-6 text-center text-sm text-ink-muted">No free slot intervals found for this date.</p>
                    ) : (
                      <ul tabIndex={0} aria-label="Free slots" className="max-h-96 space-y-2 overflow-y-auto pr-1">
                        {dayAvailableSlots.freeSlots.map((slot, idx) => (
                          <li key={idx} className="flex flex-wrap items-center justify-between gap-3 rounded-card border border-line bg-surface-sunken/50 p-3">
                            <div>
                              <p className="text-sm font-semibold tabular-nums text-ink-soft">
                                {formatTimeOfDay(slot.startTime, timeFormat)} – {formatTimeOfDay(slot.endTime, timeFormat)}
                              </p>
                              <p className="mt-0.5 text-xs text-ink-muted">Duration: {slot.durationMinutes} minutes</p>
                            </div>
                            <div className="flex flex-wrap items-center gap-1.5">
                              <Button
                                variant="subtle"
                                size="sm"
                                className="min-h-11 sm:min-h-0"
                                onClick={() =>
                                  openAddTaskModal({
                                    initialDate: getSelectedDayDateStr(),
                                    initialTime: slot.startTime,
                                  })
                                }
                              >
                                Plan task
                              </Button>
                              <Button
                                variant="secondary"
                                size="sm"
                                className="min-h-11 sm:min-h-0"
                                onClick={() =>
                                  openAddActivityModal({
                                    initialDate: getSelectedDayDateStr(),
                                    initialStartTime: slot.startTime,
                                    initialEndTime: slot.endTime,
                                    initialScheduleType: 'personal',
                                  })
                                }
                              >
                                Schedule learning
                              </Button>
                            </div>
                          </li>
                        ))}
                      </ul>
                    )}
                  </Card>
                </div>
              )}

              {/* VIEW: MONTHLY CALENDAR */}
              {viewMode === 'calendar' && (
                <MonthlyCalendarView
                  month={selectedMonth}
                  onMonthChange={setSelectedMonth}
                  timetable={timetable}
                  holidaySchedule={holidaySchedule}
                  holidayOverrides={holidayOverrides}
                  categories={categories}
                  tasks={tasks}
                  onSelectDate={date => setSelectedDateForScheduleModal(date)}
                  onEditTask={setEditingTask}
                  isFirstTimeSetup={isFirstTimeSetup}
                />
              )}

              {/* VIEW: WEEKLY TIMETABLE PATTERNS */}
              {viewMode === 'patterns' && (
                <WeeklyPatternView
                  month={selectedMonth}
                  timetable={timetable}
                  categories={categories}
                  onUpdated={() => {
                    loadNormalTimetable(selectedMonth);
                    loadHolidayOverrides(selectedMonth);
                  }}
                />
              )}
            </>
          )}
        </div>
      )}

      {/* Mode B: HOLIDAY TIMETABLE */}
      {mode === 'holiday' && (
        <div className="space-y-5">
          <Alert tone="info" title="Custom holiday timetable (independent schedule)">
            Your Holiday Timetable is maintained separately from your Normal Timetable. It will <strong>never automatically replace</strong> your normal schedule. When tomorrow is a holiday,
            TimeFlow asks whether you want to apply it. You can edit your Holiday Schedule freely at any time.
          </Alert>

          {showInitialLoading ? (
            <LoadingState label="Loading your holiday timetable…" />
          ) : showLoadError ? (
            <ErrorState title="We couldn't load your holiday timetable" description="Check your connection and try again." onRetry={retryLoad} />
          ) : (
            <div className="grid grid-cols-1 gap-4 lg:grid-cols-3 lg:gap-6">
              {/* Add holiday activity form */}
              <Card as="section" aria-labelledby="add-holiday-title">
                <SectionHeading id="add-holiday-title" title="Add holiday activity" />
                <form onSubmit={handleAddHolidayActivity} className="mt-4 space-y-3">
                  <Field label="Title" required>
                    <Input value={newHolidayTitle} onChange={e => setNewHolidayTitle(e.target.value)} placeholder="e.g. Hiking / reading / creative project" />
                  </Field>

                  <div className="grid grid-cols-2 gap-2">
                    <Field label="Start time">
                      <Input type="time" value={newHolidayStart} onChange={e => setNewHolidayStart(e.target.value)} />
                    </Field>
                    <Field label="End time">
                      <Input type="time" value={newHolidayEnd} onChange={e => setNewHolidayEnd(e.target.value)} />
                    </Field>
                  </div>

                  <Field label="Schedule type">
                    <Select value={newHolidayScheduleType} onChange={e => setNewHolidayScheduleType(e.target.value as ScheduleType)}>
                      <option value="personal">Personal activity (per-date status)</option>
                      <option value="fixed">Fixed commitment</option>
                      <option value="break">Break</option>
                    </Select>
                  </Field>

                  <Field label="Category">
                    <Select value={newHolidayCategory} onChange={e => setNewHolidayCategory(e.target.value)}>
                      {categories.map(c => (
                        <option key={c.id} value={c.id}>
                          {c.name}
                        </option>
                      ))}
                    </Select>
                  </Field>

                  <Button type="submit" fullWidth>
                    Save to holiday schedule
                  </Button>
                </form>
              </Card>

              {/* Holiday activities list */}
              <Card as="section" aria-labelledby="holiday-list-title" className="lg:col-span-2">
                <SectionHeading
                  id="holiday-list-title"
                  title="Configured holiday activities"
                  actions={
                    <Badge tone="neutral" className="tabular-nums">
                      {holidaySchedule?.entries.length || 0} activities
                    </Badge>
                  }
                />

                <div className="mt-4">
                  {!holidaySchedule || holidaySchedule.entries.length === 0 ? (
                    <EmptyState icon={<Palmtree />} title="No holiday activities yet" description="Add typical weekend or vacation activities using the form." />
                  ) : (
                    <ul className="space-y-2">
                      {holidaySchedule.entries
                        .slice()
                        .sort((a, b) => a.startTime.localeCompare(b.startTime))
                        .map(entry => {
                          const cat = entry.categoryId ? catMap.get(entry.categoryId) : undefined;
                          return (
                            <li key={entry.id} className="flex items-center justify-between gap-3 rounded-card border border-line bg-surface-sunken/50 p-3">
                              <div className="flex min-w-0 items-center gap-3">
                                <span className="shrink-0 rounded-md border border-line bg-surface px-2 py-1 text-xs font-semibold tabular-nums text-ink-soft">
                                  {formatTimeOfDay(entry.startTime, timeFormat)} – {formatTimeOfDay(entry.endTime, timeFormat)}
                                </span>
                                <span className="break-words text-sm font-semibold text-ink">{entry.title}</span>
                                <ScheduleTypeBadge scheduleType={entry.scheduleType} />
                              </div>

                              <div className="flex shrink-0 items-center gap-2">
                                {cat && <CategoryChip name={cat.name} color={cat.color} className="max-sm:hidden" />}
                                <IconButton
                                  label={`Delete ${entry.title}`}
                                  size="sm"
                                  variant="ghost-danger"
                                  icon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
                                  onClick={() => handleDeleteHolidayActivity(entry.id)}
                                />
                              </div>
                            </li>
                          );
                        })}
                    </ul>
                  )}
                </div>
              </Card>
            </div>
          )}
        </div>
      )}

      {/* Date-specific schedule modal (inspect, edit overrides, set holiday) */}
      {selectedDateForScheduleModal && (
        <DateScheduleModal
          isOpen={!!selectedDateForScheduleModal}
          date={selectedDateForScheduleModal}
          month={selectedMonth}
          timetable={timetable}
          holidaySchedule={holidaySchedule}
          holidayOverride={holidayOverrides.find(h => h.date === selectedDateForScheduleModal) || null}
          holidayStatuses={holidayStatuses}
          categories={categories}
          tasks={tasks}
          onClose={() => setSelectedDateForScheduleModal(null)}
          onUpdated={() => {
            loadNormalTimetable(selectedMonth);
            loadHolidayOverrides(selectedMonth);
            loadHolidayStatuses(selectedMonth);
          }}
          onPlanTask={(date, startTime) => {
            setSelectedDateForScheduleModal(null);
            openAddTaskModal({ initialDate: date, initialTime: startTime });
          }}
          onScheduleLearning={(date, startTime, endTime) => {
            setSelectedDateForScheduleModal(null);
            openAddActivityModal({
              initialDate: date,
              initialStartTime: startTime,
              initialEndTime: endTime,
              initialScheduleType: 'personal',
            });
          }}
          onEditTask={t => {
            setSelectedDateForScheduleModal(null);
            setEditingTask(t);
          }}
        />
      )}

      <CommitmentGroupModal
        isOpen={commitmentGroupModal.isOpen}
        onClose={() => setCommitmentGroupModal({ isOpen: false, date: '' })}
        month={selectedMonth}
        date={commitmentGroupModal.date}
        categories={categories}
        groupId={commitmentGroupModal.groupId}
        initialEntries={commitmentGroupModal.initialEntries}
        onSaved={() => loadNormalTimetable(selectedMonth)}
      />

      <AddTaskModal
        isOpen={!!editingTask}
        onClose={() => setEditingTask(null)}
        editingTask={editingTask}
      />
      <ScheduleLinkedActivityModal
        isOpen={Boolean(linkedActivityEntry)}
        entry={linkedActivityEntry}
        tasks={tasks}
        timerBusy={timerBusy}
        onClose={() => setLinkedActivityEntry(null)}
        onStartActivityTimer={async payload => {
          await startTimer(payload);
        }}
      />
    </div>
  );
};
