import React, { useState, useEffect, useMemo } from 'react';
import { Palmtree, Sparkles, Plus, Trash2, Edit2, RotateCcw, Calendar as CalendarIcon, Clock, CheckSquare, GraduationCap, Milestone } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appCurrentHhMm, appTodayStr } from '../../lib/appDate.js';
import { formatTimeOfDay } from '../../lib/userPreferences.js';
import { computeTaskEndTime, getScheduledTasksForDate } from '../../lib/timetableTasks.js';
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
  Category,
  DayOfWeek,
  AvailableTimeSlots,
  Task,
  PersonalActivityStatus,
  ScheduleType,
} from '../../types.js';
import { Alert, Badge, Button, CategoryChip, Dialog, EmptyState, Field, IconButton, Input, Select, useConfirm } from '../ui/index.js';
import { ScheduleExecutionControls, ScheduleTypeBadge } from './ScheduleStatusControls.js';
import { CommitmentGroupModal } from './CommitmentGroupModal.js';

interface Props {
  isOpen: boolean;
  date: string; // "YYYY-MM-DD" e.g. "2026-09-15"
  month: string; // "YYYY-MM" e.g. "2026-09"
  timetable: Timetable | null;
  holidaySchedule: HolidaySchedule | null;
  holidayOverride: HolidayOverride | null;
  holidayStatuses?: HolidayEntryStatus[];
  categories: Category[];
  tasks?: Task[];
  onClose: () => void;
  onUpdated: () => void;
  onPlanTask?: (date: string, startTime?: string) => void;
  onScheduleLearning?: (date: string, startTime: string, endTime: string) => void;
  onEditTask?: (task: Task) => void;
}

const WEEKDAY_NAMES = [
  'Sunday',
  'Monday',
  'Tuesday',
  'Wednesday',
  'Thursday',
  'Friday',
  'Saturday',
];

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

export const DateScheduleModal: React.FC<Props> = ({
  isOpen,
  date,
  month,
  timetable,
  holidaySchedule,
  holidayOverride,
  holidayStatuses = [],
  categories,
  tasks = [],
  onClose,
  onUpdated,
  onPlanTask,
  onScheduleLearning,
  onEditTask,
}) => {
  const { showToast, appTimezone, timeFormat, navigateToItem } = useTimeFlow();
  const confirm = useConfirm();
  const [loading, setLoading] = useState(false);
  const [availableSlots, setAvailableSlots] = useState<AvailableTimeSlots | null>(null);

  // Form states for adding a new activity
  const [isAddingActivity, setIsAddingActivity] = useState(false);
  const [title, setTitle] = useState('');
  const [startTime, setStartTime] = useState('07:00');
  const [endTime, setEndTime] = useState('08:00');
  const [categoryId, setCategoryId] = useState(categories[0]?.id || '');
  const [description, setDescription] = useState('');
  const [scheduleType, setScheduleType] = useState<ScheduleType>('personal');
  const [statusUpdatingId, setStatusUpdatingId] = useState<string | null>(null);
  const [nowHhMm, setNowHhMm] = useState<string>(() => appCurrentHhMm(appTimezone));

  useEffect(() => {
    if (!isOpen) return;
    setNowHhMm(appCurrentHhMm(appTimezone));
    const interval = window.setInterval(() => {
      setNowHhMm(appCurrentHhMm(appTimezone));
    }, 30000);
    return () => window.clearInterval(interval);
  }, [isOpen, appTimezone]);
  const [commitmentGroupModal, setCommitmentGroupModal] = useState<{
    isOpen: boolean;
    groupId?: string | null;
    initialEntries?: TimetableEntry[];
  }>({ isOpen: false });

  // Form states for editing an existing activity
  const [editingEntryId, setEditingEntryId] = useState<string | null>(null);
  const [editTitle, setEditTitle] = useState('');
  const [editStartTime, setEditStartTime] = useState('');
  const [editEndTime, setEditEndTime] = useState('');
  const [editCategoryId, setEditCategoryId] = useState('');
  const [editDescription, setEditDescription] = useState('');
  const [editTaskId, setEditTaskId] = useState('');

  // Holiday confirmation prompt state
  const [showHolidayConfirm, setShowHolidayConfirm] = useState(false);

  // Date metadata. isTodayDate/isLocked below must agree with the backend's
  // own notion of "today" (ensureDateIsEditable, LocalDate.now(zone)), not
  // the browser's own clock (Issue 24) - this is the actual enforcement
  // point for the today-lock rule's UI.
  const { dayOfWeek, formattedDate, isTodayDate, isPastDate } = useMemo(() => {
    if (!date) return { dayOfWeek: 0 as DayOfWeek, formattedDate: '', isTodayDate: false, isPastDate: false };
    const [y, m, d] = date.split('-').map(Number);
    const dateObj = new Date(y, m - 1, d);
    const dow = dateObj.getDay() as DayOfWeek;
    const todayStr = appTodayStr(appTimezone);

    return {
      dayOfWeek: dow,
      formattedDate: `${WEEKDAY_NAMES[dow]}, ${MONTH_NAMES[m - 1]} ${d}, ${y}`,
      isTodayDate: date === todayStr,
      isPastDate: date < todayStr,
    };
  }, [date, appTimezone]);

  const isLocked = isTodayDate;
  const isHoliday = holidayOverride?.useHolidaySchedule === true;
  const isOverride = timetable?.overriddenDates?.includes(date) || false;

  // Entries currently active on this date
  const dateEntries: TimetableEntry[] = useMemo(() => {
    if (isHoliday) {
      return resolveHolidayEntriesForDate(holidaySchedule?.entries || [], dayOfWeek, date, holidayStatuses);
    }
    return (timetable?.entries || [])
      .filter(e => (e.date ? e.date === date : e.dayOfWeek === dayOfWeek))
      .map(normalizeTimetableEntry)
      .sort((a, b) => a.startTime.localeCompare(b.startTime));
  }, [isHoliday, holidaySchedule, holidayStatuses, timetable, date, dayOfWeek]);

  // Load available free slots
  useEffect(() => {
    if (isOpen && date) {
      api.getAvailableSlots(date)
        .then(setAvailableSlots)
        .catch(() => setAvailableSlots(null));
    }
  }, [isOpen, date, timetable, holidayOverride, tasks]);

  const catMap = useMemo(() => new Map<string, Category>(categories.map(c => [c.id, c])), [categories]);

  if (!isOpen) return null;

  // Handle setting holiday schedule for this date
  const handleApplyHoliday = async (apply: boolean) => {
    if (isLocked) {
      showToast("Today's timetable is locked to preserve planned vs actual tracking.", 'warning');
      return;
    }
    setLoading(true);
    try {
      await api.setHolidayOverride(date, apply);
      setShowHolidayConfirm(false);
      showToast(
        apply
          ? `Holiday Timetable applied for ${formattedDate}!`
          : `Normal timetable kept for ${formattedDate}.`,
        'success'
      );
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to update holiday schedule', 'error');
    } finally {
      setLoading(false);
    }
  };

  // Add activity to this specific date only (Date-Specific Override)
  const handleAddActivity = async (e: React.FormEvent) => {
    e.preventDefault();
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
      await api.addTimetableEntry(
        month,
        {
          dayOfWeek,
          date,
          title: title.trim(),
          startTime,
          endTime,
          categoryId: categoryId || (categories[0]?.id || ''),
          description: description.trim() || undefined,
          isOverride: true,
          scheduleType,
        },
        date
      );

      showToast(`Added "${title.trim()}" for ${formattedDate} only`, 'success');
      setTitle('');
      setDescription('');
      setIsAddingActivity(false);
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to add activity', 'error');
    } finally {
      setLoading(false);
    }
  };

  // Start editing an activity
  const handleStartEdit = (entry: TimetableEntry) => {
    setEditingEntryId(entry.id);
    setEditTitle(entry.title);
    setEditStartTime(entry.startTime);
    setEditEndTime(entry.endTime);
    setEditCategoryId(entry.categoryId || '');
    setEditDescription(entry.description || '');
    setEditTaskId(entry.taskId || '');
  };

  // Save edit for this specific date
  const handleSaveEdit = async () => {
    if (!editingEntryId) return;
    if (!editTitle.trim()) {
      showToast('Title is required', 'error');
      return;
    }
    if (editStartTime >= editEndTime) {
      showToast('End time must be after start time', 'error');
      return;
    }

    setLoading(true);
    try {
      // Collect current entries for this date with the edited one, preserving cross-module links
      const updatedEntries = dateEntries.map(entry => {
        if (entry.id === editingEntryId) {
          return {
            title: editTitle.trim(),
            startTime: editStartTime,
            endTime: editEndTime,
            categoryId: editCategoryId,
            description: editDescription.trim() || undefined,
            taskId: editTaskId || undefined,
            learningAreaId: entry.learningAreaId,
            roadmapTopicId: entry.roadmapTopicId,
          };
        }
        return {
          title: entry.title,
          startTime: entry.startTime,
          endTime: entry.endTime,
          categoryId: entry.categoryId,
          description: entry.description,
          taskId: entry.taskId,
          learningAreaId: entry.learningAreaId,
          roadmapTopicId: entry.roadmapTopicId,
        };
      });

      // Set date override for this date only
      await api.setDateOverride(month, date, updatedEntries);
      showToast(`Updated schedule for ${formattedDate} only`, 'success');
      setEditingEntryId(null);
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to save edit', 'error');
    } finally {
      setLoading(false);
    }
  };

  // Delete activity from this specific date
  const handleDeleteEntry = async (entryId: string) => {
    if (isLocked) {
      showToast("Today's timetable is locked to preserve planned vs actual tracking.", 'warning');
      return;
    }
    const ok = await confirm({
      title: 'Remove this activity from this date?',
      message: `It will be removed from ${formattedDate} only. Other ${WEEKDAY_NAMES[dayOfWeek]}s are not affected.`,
      confirmLabel: 'Remove activity',
      tone: 'danger',
    });
    if (!ok) return;

    setLoading(true);
    try {
      // Remaining entries for this date only (preserving cross-module links)
      const remaining = dateEntries
        .filter(e => e.id !== entryId)
        .map(e => ({
          title: e.title,
          startTime: e.startTime,
          endTime: e.endTime,
          categoryId: e.categoryId,
          description: e.description,
          taskId: e.taskId,
          learningAreaId: e.learningAreaId,
          roadmapTopicId: e.roadmapTopicId,
        }));

      await api.setDateOverride(month, date, remaining);
      showToast(`Removed from ${formattedDate} only`, 'success');
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to delete activity', 'error');
    } finally {
      setLoading(false);
    }
  };

  const handleStartEntry = async (entry: TimetableEntry) => {
    if (!canUpdateActivityStatus(entry.scheduleType)) {
      showToast('Only personal activities can be started', 'error');
      return;
    }
    setStatusUpdatingId(entry.id);
    try {
      if (isHoliday || entry.isHolidayEntry) {
        const updated = await api.startHolidayEntry(entry.id, date);
        showToast(
          updated.executionTiming === 'delayed'
            ? `Started "${entry.title}" (Delayed)`
            : `Started "${entry.title}" (On Time)`,
          'success'
        );
      } else {
        const updated = await api.startTimetableEntry(entry.id);
        showToast(
          updated.executionTiming === 'delayed'
            ? `Started "${entry.title}" (Delayed)`
            : `Started "${entry.title}" (On Time)`,
          'success'
        );
      }
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to start activity', 'error');
    } finally {
      setStatusUpdatingId(null);
    }
  };

  const handleUpdateStatus = async (entry: TimetableEntry, nextStatus: PersonalActivityStatus) => {
    if (!canUpdateActivityStatus(entry.scheduleType)) {
      showToast('Only personal activities support status updates', 'error');
      return;
    }
    setStatusUpdatingId(entry.id);
    try {
      if (isHoliday || entry.isHolidayEntry) {
        await api.updateHolidayEntryStatus(entry.id, date, nextStatus);
      } else {
        await api.updateTimetableEntryStatus(entry.id, nextStatus);
      }
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to update activity status', 'error');
    } finally {
      setStatusUpdatingId(null);
    }
  };

  const handleDeleteCommitmentGroup = async (groupId: string) => {
    if (isLocked) {
      showToast("Today's timetable is locked to preserve planned vs actual tracking.", 'warning');
      return;
    }
    const ok = await confirm({
      title: 'Delete fixed commitment group?',
      message: `All segments belonging to this fixed commitment on ${formattedDate} will be removed.`,
      confirmLabel: 'Delete group',
      tone: 'danger',
    });
    if (!ok) return;

    setLoading(true);
    try {
      await api.deleteCommitmentGroup(groupId, month, date);
      showToast('Fixed commitment group removed', 'success');
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to delete commitment group', 'error');
    } finally {
      setLoading(false);
    }
  };

  // Reset this date override back to the normal weekday pattern
  const handleResetOverride = async () => {
    const ok = await confirm({
      title: `Reset to the standard ${WEEKDAY_NAMES[dayOfWeek]} pattern?`,
      message: `The custom schedule for ${formattedDate} will be discarded and the weekly pattern restored.`,
      confirmLabel: 'Reset date',
      tone: 'danger',
    });
    if (!ok) return;

    setLoading(true);
    try {
      await api.resetDateOverride(month, date);
      showToast(`Reset ${formattedDate} back to standard ${WEEKDAY_NAMES[dayOfWeek]} pattern`, 'success');
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to reset override', 'error');
    } finally {
      setLoading(false);
    }
  };

  const canEditDate = !isHoliday && !isLocked && !isPastDate;

  return (
    <Dialog
      open
      onClose={onClose}
      size="xl"
      icon={<CalendarIcon />}
      title={formattedDate}
      description={
        isHoliday
          ? 'This date is currently running on your independent Holiday Timetable.'
          : isOverride
          ? `Custom schedule for this date only. Other ${WEEKDAY_NAMES[dayOfWeek]}s remain on the weekly pattern.`
          : `Following the standard ${WEEKDAY_NAMES[dayOfWeek]} weekly pattern.`
      }
      footer={
        <Button variant="secondary" onClick={onClose}>
          Close
        </Button>
      }
    >
      <div className="space-y-4">
        {(isTodayDate || isHoliday || (!isHoliday && isOverride)) && (
          <div className="flex flex-wrap items-center gap-2">
            {isTodayDate && <Badge tone="brand">Today</Badge>}
            {isHoliday && (
              <Badge tone="warning" icon={<Palmtree aria-hidden="true" />}>
                Holiday schedule
              </Badge>
            )}
            {!isHoliday && isOverride && (
              <Badge tone="info" icon={<Sparkles aria-hidden="true" />}>
                Date-specific override
              </Badge>
            )}
          </div>
        )}

        {/* Holiday confirmation prompt */}
        {showHolidayConfirm && (
          <Alert
            tone="warning"
            title={`${date} is marked as a holiday.`}
            action={
              <div className="flex flex-wrap items-center gap-2">
                <Button size="sm" disabled={loading} onClick={() => handleApplyHoliday(true)}>
                  Apply holiday timetable
                </Button>
                <Button size="sm" variant="secondary" disabled={loading} onClick={() => handleApplyHoliday(false)}>
                  Keep normal timetable
                </Button>
                <Button size="sm" variant="ghost" onClick={() => setShowHolidayConfirm(false)}>
                  Cancel
                </Button>
              </div>
            }
          >
            Do you want to apply your Holiday Timetable?
          </Alert>
        )}

        {/* Action toolbar */}
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-card border border-line bg-surface-sunken/60 p-3">
          <div className="flex flex-wrap items-center gap-2">
            {!isLocked &&
              (!isHoliday ? (
                <Button variant="secondary" size="sm" leadingIcon={<Palmtree aria-hidden="true" className="h-3.5 w-3.5 text-amber-700" />} onClick={() => setShowHolidayConfirm(true)}>
                  Make this day a holiday
                </Button>
              ) : (
                <Button variant="secondary" size="sm" leadingIcon={<RotateCcw aria-hidden="true" className="h-3.5 w-3.5" />} disabled={loading} onClick={() => handleApplyHoliday(false)}>
                  Revert to normal timetable
                </Button>
              ))}

            {!isHoliday && isOverride && !isLocked && (
              <Button
                variant="secondary"
                size="sm"
                disabled={loading}
                title={`Discard custom override and restore ${WEEKDAY_NAMES[dayOfWeek]} pattern`}
                leadingIcon={<RotateCcw aria-hidden="true" className="h-3.5 w-3.5" />}
                onClick={handleResetOverride}
              >
                Reset to {WEEKDAY_NAMES[dayOfWeek]} pattern
              </Button>
            )}
          </div>

          {canEditDate && (
            <Button size="sm" leadingIcon={<Plus aria-hidden="true" className="h-3.5 w-3.5" />} onClick={() => setIsAddingActivity(true)}>
              Add activity to this date
            </Button>
          )}
        </div>

        {/* Locked notification */}
        {isLocked && (
          <Alert tone="warning" title="Today is locked">
            Today&apos;s normal timetable is locked to preserve planned vs actual tracking. You can edit tomorrow and future dates.
          </Alert>
        )}

        {/* Add activity inline form */}
        {isAddingActivity && (
          <form onSubmit={handleAddActivity} aria-label={`Add activity for ${formattedDate} only`} className="animate-fade-in space-y-3 rounded-card border border-brand-200 bg-brand-50/50 p-4">
            <p className="text-sm font-semibold text-brand-950">Add activity for {formattedDate} only</p>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <Field label="Title" required>
                <Input placeholder="e.g. Project work, Java, DSA" value={title} onChange={e => setTitle(e.target.value)} />
              </Field>
              <Field label="Schedule type" required>
                <Select value={scheduleType} onChange={e => setScheduleType(e.target.value as ScheduleType)}>
                  <option value="personal">Personal activity (with status)</option>
                  <option value="fixed">Fixed commitment (no status)</option>
                  <option value="break">Break (rest / meal)</option>
                </Select>
              </Field>
              <Field label="Category">
                <Select value={categoryId} onChange={e => setCategoryId(e.target.value)}>
                  {categories.map(c => (
                    <option key={c.id} value={c.id}>
                      {c.name}
                    </option>
                  ))}
                </Select>
              </Field>
              <Field label="Start time" required>
                <Input type="time" value={startTime} onChange={e => setStartTime(e.target.value)} />
              </Field>
              <Field label="End time" required>
                <Input type="time" value={endTime} onChange={e => setEndTime(e.target.value)} />
              </Field>
            </div>

            <Field label="Description" optional>
              <Input placeholder="Notes or details for this session…" value={description} onChange={e => setDescription(e.target.value)} />
            </Field>

            <div className="flex flex-col-reverse gap-2 pt-1 sm:flex-row sm:justify-end">
              <Button variant="secondary" onClick={() => setIsAddingActivity(false)}>
                Cancel
              </Button>
              <Button type="submit" loading={loading}>
                {loading ? 'Saving…' : 'Add to this date only'}
              </Button>
            </div>
          </form>
        )}

        {/* Activities list */}
        <section aria-labelledby="date-activities-title" className="space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 id="date-activities-title" className="text-sm font-semibold text-ink-soft">
              Scheduled activities ({dateEntries.length})
            </h3>
            <span className="text-xs text-ink-muted">{isHoliday ? 'Holiday plan' : isOverride ? 'Custom override' : `${WEEKDAY_NAMES[dayOfWeek]} pattern`}</span>
          </div>

          {dateEntries.length === 0 ? (
            <EmptyState title="No scheduled activities for this date" description="This day is completely open for flexible task planning." />
          ) : (
            <ul className="space-y-2">
              {dateEntries.map(entry => {
                const cat = entry.categoryId ? catMap.get(entry.categoryId) : undefined;
                const isEditingThis = editingEntryId === entry.id;

                if (isEditingThis) {
                  return (
                    <li key={entry.id} className="animate-fade-in space-y-3 rounded-card border border-brand-300 bg-brand-50/40 p-3.5">
                      <p className="text-sm font-semibold text-brand-950">Editing activity</p>
                      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                        <Field label="Title" required>
                          <Input size="sm" value={editTitle} onChange={e => setEditTitle(e.target.value)} placeholder="Title" />
                        </Field>
                        <Field label="Category">
                          <Select size="sm" value={editCategoryId} onChange={e => setEditCategoryId(e.target.value)}>
                            {categories.map(c => (
                              <option key={c.id} value={c.id}>
                                {c.name}
                              </option>
                            ))}
                          </Select>
                        </Field>
                        <div className="grid grid-cols-2 gap-2">
                          <Field label="Start time">
                            <Input size="sm" type="time" value={editStartTime} onChange={e => setEditStartTime(e.target.value)} />
                          </Field>
                          <Field label="End time">
                            <Input size="sm" type="time" value={editEndTime} onChange={e => setEditEndTime(e.target.value)} />
                          </Field>
                        </div>
                        <Field label="Description" optional>
                          <Input size="sm" value={editDescription} onChange={e => setEditDescription(e.target.value)} placeholder="Description" />
                        </Field>
                        {tasks.length > 0 && (
                          <Field label="Pinned task" optional className="sm:col-span-2">
                            <Select size="sm" value={editTaskId} onChange={e => setEditTaskId(e.target.value)}>
                              <option value="">None (independent session)</option>
                              {tasks.map(t => (
                                <option key={t.id} value={t.id}>
                                  {t.title} ({t.date}{t.time ? ` ${t.time}` : ''})
                                </option>
                              ))}
                            </Select>
                          </Field>
                        )}
                      </div>
                      <div className="flex flex-col-reverse gap-2 sm:flex-row sm:justify-end">
                        <Button variant="secondary" size="sm" onClick={() => setEditingEntryId(null)}>
                          Cancel
                        </Button>
                        <Button size="sm" loading={loading} onClick={handleSaveEdit}>
                          Save for {formattedDate} only
                        </Button>
                      </div>
                    </li>
                  );
                }

                const normalizedEntry = normalizeTimetableEntry(entry);
                const isPersonal = canUpdateActivityStatus(normalizedEntry.scheduleType);
                const isManualGroup = !isHoliday && isManualCommitmentGroupEntry(normalizedEntry);
                const groupSegments =
                  isManualGroup && normalizedEntry.commitmentGroupId
                    ? getManualCommitmentGroupSegments(dateEntries, normalizedEntry.commitmentGroupId)
                    : [];

                return (
                  <li key={entry.id} className="flex flex-col gap-2.5 rounded-card border border-line bg-surface p-3 shadow-card transition-colors hover:border-line-strong">
                    <div className="flex items-start justify-between gap-2 sm:items-center sm:gap-3">
                    <div className="flex min-w-0 flex-1 flex-col items-start gap-1.5 sm:flex-row sm:items-center sm:gap-3">
                      <span className="shrink-0 rounded-md border border-line bg-surface-sunken px-2 py-0.5 text-xs font-semibold tabular-nums text-ink-soft">
                        {formatTimeOfDay(entry.startTime, timeFormat)} – {formatTimeOfDay(entry.endTime, timeFormat)}
                      </span>
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                          <p className="break-words text-sm font-semibold text-ink">{entry.title}</p>
                          <ScheduleTypeBadge scheduleType={normalizedEntry.scheduleType} />
                          {groupSegments.length > 1 && <Badge tone="neutral">Grouped</Badge>}
                          {cat && <CategoryChip name={cat.name} color={cat.color} />}
                        </div>
                        {entry.description && <p className="mt-0.5 break-words text-xs text-ink-muted">{entry.description}</p>}
                        {(entry.taskId || entry.learningAreaTitle || entry.roadmapTopicTitle) && (
                          <div className="mt-1 flex flex-wrap gap-1.5">
                            {entry.taskId && (
                              <button
                                type="button"
                                onClick={() => {
                                  onClose();
                                  navigateToItem('tasks', entry.taskId);
                                }}
                                className="inline-flex max-w-full items-center gap-1 rounded bg-brand-50 px-1.5 py-0.5 text-[11px] font-semibold text-brand-800 hover:bg-brand-100 dark:bg-brand-950/50 dark:text-brand-300"
                                title="Open pinned task"
                              >
                                <CheckSquare className="h-3 w-3 shrink-0" aria-hidden="true" />
                                <span className="truncate">
                                  Task: {tasks.find(t => t.id === entry.taskId)?.title || 'Linked task'}
                                </span>
                              </button>
                            )}
                            {entry.learningAreaTitle && (
                              <button
                                type="button"
                                onClick={() => {
                                  onClose();
                                  entry.learningAreaId && navigateToItem('learning', entry.learningAreaId);
                                }}
                                className="inline-flex max-w-full items-center gap-1 rounded bg-cyan-50 px-1.5 py-0.5 text-[11px] font-semibold text-cyan-800 hover:bg-cyan-100 dark:bg-cyan-950/50 dark:text-cyan-300"
                              >
                                <GraduationCap className="h-3 w-3 shrink-0" aria-hidden="true" />
                                <span className="truncate">{entry.learningAreaTitle}</span>
                              </button>
                            )}
                            {entry.roadmapTopicTitle && (
                              <button
                                type="button"
                                onClick={() => {
                                  onClose();
                                  entry.roadmapTopicId && navigateToItem('roadmap', entry.roadmapTopicId);
                                }}
                                className="inline-flex max-w-full items-center gap-1 rounded bg-purple-50 px-1.5 py-0.5 text-[11px] font-semibold text-purple-800 hover:bg-purple-100 dark:bg-purple-950/50 dark:text-purple-300"
                              >
                                <Milestone className="h-3 w-3 shrink-0" aria-hidden="true" />
                                <span className="truncate">{entry.roadmapTopicTitle}</span>
                              </button>
                            )}
                          </div>
                        )}
                      </div>
                    </div>

                    {canEditDate && (
                      isManualGroup && normalizedEntry.commitmentGroupId ? (
                        <div className="flex shrink-0 flex-wrap items-center gap-1.5">
                          <Button
                            size="sm"
                            variant="subtle"
                            onClick={() =>
                              setCommitmentGroupModal({
                                isOpen: true,
                                groupId: normalizedEntry.commitmentGroupId,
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
                            onClick={() => handleDeleteCommitmentGroup(normalizedEntry.commitmentGroupId!)}
                            className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
                          />
                        </div>
                      ) : (
                        <div className="flex shrink-0 items-center gap-1">
                          <IconButton
                            label={`Edit ${entry.title} for this date only`}
                            size="sm"
                            icon={<Edit2 aria-hidden="true" className="h-4 w-4" />}
                            onClick={() => handleStartEdit(entry)}
                            className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
                          />
                          <IconButton
                            label={`Delete ${entry.title} from this date only`}
                            size="sm"
                            variant="ghost-danger"
                            icon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
                            onClick={() => handleDeleteEntry(entry.id)}
                            className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
                          />
                        </div>
                      )
                    )}
                    </div>

                    {isPersonal && (
                      <ScheduleExecutionControls
                        scheduleType={normalizedEntry.scheduleType}
                        status={normalizedEntry.status}
                        startedAt={normalizedEntry.startedAt}
                        executionTiming={normalizedEntry.executionTiming}
                        entryDate={normalizedEntry.date || date}
                        startTime={normalizedEntry.startTime}
                        endTime={normalizedEntry.endTime}
                        todayStr={appTodayStr(appTimezone)}
                        nowHhMm={nowHhMm}
                        busy={statusUpdatingId === entry.id}
                        onStart={() => handleStartEntry(normalizedEntry)}
                      />
                    )}
                  </li>
                );
              })}
            </ul>
          )}
        </section>

        {/* Scheduled tasks for this date */}
        {(() => {
          const pinnedIds = new Set(dateEntries.map(e => e.taskId).filter((id): id is string => Boolean(id)));
          const scheduledTasks = getScheduledTasksForDate(tasks, date, pinnedIds);
          if (scheduledTasks.length === 0) return null;
          return (
            <section aria-labelledby="date-tasks-title" className="border-t border-line pt-4 space-y-2.5">
              <h3 id="date-tasks-title" className="flex items-center gap-2 text-sm font-semibold text-ink-soft">
                <CheckSquare aria-hidden="true" className="h-4 w-4 text-brand-700" />
                Scheduled tasks ({scheduledTasks.length})
              </h3>
              <ul className="space-y-2">
                {scheduledTasks.map(t => {
                  const endTime = computeTaskEndTime(t.time!, t.estimatedTimeMinutes);
                  return (
                    <li key={t.id} className="flex items-center justify-between gap-2 rounded-card border border-dashed border-brand-300 bg-brand-50/30 p-2.5 dark:bg-brand-950/20">
                      <button
                        type="button"
                        onClick={() => {
                          onClose();
                          navigateToItem('tasks', t.id);
                        }}
                        className="flex min-w-0 flex-1 flex-wrap items-center gap-2 text-left"
                      >
                        <span className="shrink-0 rounded-md border border-brand-200 bg-surface px-2 py-0.5 text-xs font-semibold tabular-nums text-brand-800">
                          {formatTimeOfDay(t.time!, timeFormat)} – {formatTimeOfDay(endTime, timeFormat)}
                        </span>
                        <span className="truncate text-sm font-semibold text-ink">{t.title}</span>
                        <Badge tone={t.status === 'completed' ? 'success' : 'brand'}>{t.status.replace('_', ' ')}</Badge>
                      </button>
                      {onEditTask && (
                        <IconButton
                          label={`Edit task ${t.title}`}
                          size="sm"
                          icon={<Edit2 aria-hidden="true" className="h-4 w-4" />}
                          onClick={() => onEditTask(t)}
                          className="min-h-11 min-w-11 shrink-0 sm:min-h-0 sm:min-w-0"
                        />
                      )}
                    </li>
                  );
                })}
              </ul>
            </section>
          );
        })()}

        {/* Free time slots */}
        {availableSlots && availableSlots.freeSlots.length > 0 && (
          <section aria-labelledby="date-slots-title" className="border-t border-line pt-4">
            <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
              <h3 id="date-slots-title" className="flex items-center gap-2 text-sm font-semibold text-ink-soft">
                <Clock aria-hidden="true" className="h-4 w-4 text-emerald-700" />
                Available free slots on this date
              </h3>
              <Badge tone="success" className="tabular-nums">
                {Math.floor(availableSlots.totalFreeMinutes / 60)}h {availableSlots.totalFreeMinutes % 60}m open
              </Badge>
            </div>

            <ul className="grid grid-cols-1 gap-2 sm:grid-cols-2">
              {availableSlots.freeSlots.map((slot, idx) => (
                <li key={idx} className="flex flex-wrap items-center justify-between gap-2 rounded-card border border-line bg-surface-sunken/60 p-2.5">
                  <div className="text-sm">
                    <span className="font-semibold tabular-nums text-ink-soft">
                      {formatTimeOfDay(slot.startTime, timeFormat)} – {formatTimeOfDay(slot.endTime, timeFormat)}
                    </span>
                    <span className="ml-2 text-xs tabular-nums text-ink-muted">({slot.durationMinutes}m)</span>
                  </div>
                  <div className="flex flex-wrap items-center gap-1.5">
                    {onPlanTask && (
                      <Button variant="subtle" size="sm" className="min-h-11 sm:min-h-0" onClick={() => onPlanTask(date, slot.startTime)}>
                        Plan task
                      </Button>
                    )}
                    {onScheduleLearning && (
                      <Button
                        variant="secondary"
                        size="sm"
                        className="min-h-11 sm:min-h-0"
                        onClick={() => onScheduleLearning(date, slot.startTime, slot.endTime)}
                      >
                        Schedule learning
                      </Button>
                    )}
                  </div>
                </li>
              ))}
            </ul>
          </section>
        )}
      </div>

      <CommitmentGroupModal
        isOpen={commitmentGroupModal.isOpen}
        onClose={() => setCommitmentGroupModal({ isOpen: false })}
        month={month}
        date={date}
        categories={categories}
        groupId={commitmentGroupModal.groupId}
        initialEntries={commitmentGroupModal.initialEntries}
        onSaved={onUpdated}
      />
    </Dialog>
  );
};
