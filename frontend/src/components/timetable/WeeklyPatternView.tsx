import React, { useState, useMemo } from 'react';
import { Plus, Trash2, Edit2, Sparkles } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr } from '../../lib/appDate.js';
import { formatTimeOfDay } from '../../lib/userPreferences.js';
import { normalizeScheduleType, toWeekdayPatternItemInput } from '../../lib/dailySchedule.js';
import type { Timetable, Category, DayOfWeek, ScheduleType, TimetablePatternItem } from '../../types.js';
import { ScheduleTypeBadge } from './ScheduleStatusControls.js';
import { Badge, Button, CategoryChip, Card, EmptyState, Field, IconButton, Input, Select, cn, useConfirm } from '../ui/index.js';

interface Props {
  month: string;
  timetable: Timetable | null;
  categories: Category[];
  onUpdated: () => void;
}

const WEEKDAYS: { dow: DayOfWeek; name: string; short: string }[] = [
  { dow: 1, name: 'Monday', short: 'Mon' },
  { dow: 2, name: 'Tuesday', short: 'Tue' },
  { dow: 3, name: 'Wednesday', short: 'Wed' },
  { dow: 4, name: 'Thursday', short: 'Thu' },
  { dow: 5, name: 'Friday', short: 'Fri' },
  { dow: 6, name: 'Saturday', short: 'Sat' },
  { dow: 0, name: 'Sunday', short: 'Sun' },
];

export const WeeklyPatternView: React.FC<Props> = ({
  month,
  timetable,
  categories,
  onUpdated,
}) => {
  const { showToast, appTimezone, timeFormat } = useTimeFlow();
  const confirm = useConfirm();
  const [selectedDow, setSelectedDow] = useState<DayOfWeek>(1); // Default Monday
  const [loading, setLoading] = useState(false);

  // Add activity form state
  const [isAdding, setIsAdding] = useState(false);
  const [title, setTitle] = useState('');
  const [startTime, setStartTime] = useState('07:00');
  const [endTime, setEndTime] = useState('08:00');
  const [categoryId, setCategoryId] = useState(categories[0]?.id || '');
  const [description, setDescription] = useState('');
  const [scheduleType, setScheduleType] = useState<ScheduleType>('personal');

  // Edit item state
  const [editingIndex, setEditingIndex] = useState<number | null>(null);
  const [editTitle, setEditTitle] = useState('');
  const [editStartTime, setEditStartTime] = useState('');
  const [editEndTime, setEditEndTime] = useState('');
  const [editCategoryId, setEditCategoryId] = useState('');
  const [editDescription, setEditDescription] = useState('');
  const [editScheduleType, setEditScheduleType] = useState<ScheduleType>('personal');

  const catMap = useMemo(() => new Map(categories.map(c => [c.id, c])), [categories]);

  // Same app-timezone convention already used elsewhere (TimetableView,
  // AddActivityModal) - the "today is included" warnings below must agree
  // with the backend's own notion of "today", not the browser's own clock
  // (Issue 24).
  const todayDateStr = appTodayStr(appTimezone);

  const [year, monthNum] = useMemo(() => month.split('-').map(Number), [month]);

  // Compute all dates of this weekday in the selected month
  const occurrencesInMonth = useMemo(() => {
    const daysInMonth = new Date(year, monthNum, 0).getDate();
    const dates: string[] = [];
    for (let day = 1; day <= daysInMonth; day++) {
      const dObj = new Date(year, monthNum - 1, day);
      if (dObj.getDay() === selectedDow) {
        dates.push(`${year}-${String(monthNum).padStart(2, '0')}-${String(day).padStart(2, '0')}`);
      }
    }
    return dates;
  }, [year, monthNum, selectedDow]);

  const activeWeekdayObj = WEEKDAYS.find(w => w.dow === selectedDow)!;

  // Retrieve pattern for selected weekday
  const currentPatternItems = useMemo(() => {
    if (timetable?.weekdayPatterns && timetable.weekdayPatterns[selectedDow]) {
      return timetable.weekdayPatterns[selectedDow];
    }
    // Fallback: extract distinct non-override entries for this dayOfWeek
    const nonOverrides = (timetable?.entries || []).filter(
      e => e.dayOfWeek === selectedDow && (!e.date || !timetable?.overriddenDates?.includes(e.date))
    );
    const seen = new Set<string>();
    const items: TimetablePatternItem[] = [];
    for (const e of nonOverrides) {
      const key = `${e.title}|${e.startTime}|${e.endTime}|${e.categoryId}`;
      if (!seen.has(key)) {
        seen.add(key);
        items.push({
          id: e.patternItemId || e.id,
          dayOfWeek: selectedDow,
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
  }, [timetable, selectedDow]);

  // Check which dates of this weekday have custom overrides
  const overriddenDatesOfDow = useMemo(() => {
    return occurrencesInMonth.filter(d => timetable?.overriddenDates?.includes(d));
  }, [occurrencesInMonth, timetable]);

  // Add an activity to the weekday pattern (applies across the entire month)
  const handleAddPatternItem = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim()) {
      showToast('Activity title is required', 'error');
      return;
    }
    if (startTime >= endTime) {
      showToast('End time must be after start time', 'error');
      return;
    }
    if (occurrencesInMonth.includes(todayDateStr)) {
      const ok = await confirm({
        title: "Today is included in this change",
        message: "This will update today's timetable along with the other dates in this month. Do you want to continue?",
        confirmLabel: 'Apply to the month',
      });
      if (!ok) return;
    }

    setLoading(true);
    try {
      const newItem = toWeekdayPatternItemInput({
        title: title.trim(),
        startTime,
        endTime,
        categoryId: categoryId || (categories[0]?.id || ''),
        description: description.trim() || undefined,
        scheduleType,
      });

      const updatedList = [...currentPatternItems.map(toWeekdayPatternItemInput), newItem].sort((a, b) =>
        a.startTime.localeCompare(b.startTime)
      );

      await api.updateWeekdayPattern(month, selectedDow, updatedList);

      showToast(
        `Applied "${title.trim()}" to every ${activeWeekdayObj.name} across ${month}!`,
        'success'
      );
      setTitle('');
      setDescription('');
      setIsAdding(false);
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to apply pattern to month', 'error');
    } finally {
      setLoading(false);
    }
  };

  // Delete an item from the weekday pattern
  const handleDeletePatternItem = async (idx: number) => {
    const item = currentPatternItems[idx];
    if (!item) return;
    const includesToday = occurrencesInMonth.includes(todayDateStr);
    const confirmMessage = includesToday
      ? `Remove "${item.title}" from the ${activeWeekdayObj.name} pattern across the month? Today is included in this change - this will update today's timetable along with the other dates in this month.`
      : `Remove "${item.title}" from the ${activeWeekdayObj.name} pattern across the month?`;
    const ok = await confirm({
      title: `Remove "${item.title}" from the pattern?`,
      message: confirmMessage,
      confirmLabel: 'Remove from pattern',
      tone: 'danger',
    });
    if (!ok) return;

    setLoading(true);
    try {
      const updatedList = currentPatternItems
        .filter((_, i) => i !== idx)
        .map(toWeekdayPatternItemInput);
      await api.updateWeekdayPattern(month, selectedDow, updatedList);
      showToast(`Removed "${item.title}" from all non-overridden ${activeWeekdayObj.name}s`, 'success');
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to update pattern', 'error');
    } finally {
      setLoading(false);
    }
  };

  // Start editing
  const handleStartEdit = (idx: number) => {
    const item = currentPatternItems[idx];
    if (!item) return;
    setEditingIndex(idx);
    setEditTitle(item.title);
    setEditStartTime(item.startTime);
    setEditEndTime(item.endTime);
    setEditCategoryId(item.categoryId || '');
    setEditDescription(item.description || '');
    setEditScheduleType(normalizeScheduleType(item.scheduleType));
  };

  // Save edit
  const handleSaveEdit = async () => {
    if (editingIndex === null) return;
    if (!editTitle.trim()) {
      showToast('Title is required', 'error');
      return;
    }
    if (editStartTime >= editEndTime) {
      showToast('End time must be after start time', 'error');
      return;
    }
    if (occurrencesInMonth.includes(todayDateStr)) {
      const ok = await confirm({
        title: "Today is included in this change",
        message: "This will update today's timetable along with the other dates in this month. Do you want to continue?",
        confirmLabel: 'Apply to the month',
      });
      if (!ok) return;
    }

    setLoading(true);
    try {
      const updatedList = currentPatternItems.map((item, idx) => {
        if (idx === editingIndex) {
          return toWeekdayPatternItemInput({
            id: item.id,
            title: editTitle.trim(),
            startTime: editStartTime,
            endTime: editEndTime,
            categoryId: editCategoryId,
            description: editDescription.trim() || undefined,
            scheduleType: editScheduleType,
            commitmentGroupId: item.commitmentGroupId,
          });
        }
        return toWeekdayPatternItemInput(item);
      });

      await api.updateWeekdayPattern(month, selectedDow, updatedList);
      showToast(`Updated ${activeWeekdayObj.name} pattern across the month`, 'success');
      setEditingIndex(null);
      window.dispatchEvent(new CustomEvent('timeflow_timetable_updated'));
      onUpdated();
    } catch (err: any) {
      showToast(err.message || 'Failed to update pattern', 'error');
    } finally {
      setLoading(false);
    }
  };

  const patternCount = (dow: DayOfWeek) =>
    (timetable?.weekdayPatterns?.[dow] || []).length ||
    (timetable?.entries || []).filter(e => e.dayOfWeek === dow && !timetable?.overriddenDates?.includes(e.date || '')).length;

  return (
    <Card as="section" aria-labelledby="weekly-pattern-title" className="space-y-5">
      {/* Header explanation */}
      <div className="flex flex-col justify-between gap-3 border-b border-line pb-4 md:flex-row md:items-center">
        <div>
          <h2 id="weekly-pattern-title" className="flex flex-wrap items-center gap-2 text-base font-semibold text-ink">
            Weekly timetable pattern
            <Badge tone="brand">Applies across the entire month</Badge>
          </h2>
          <p className="mt-1 text-sm text-ink-muted">
            Define recurring schedules for each weekday. Adding or modifying an activity automatically applies to every occurrence in {month}.
          </p>
        </div>

        <Button className="shrink-0" leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />} onClick={() => setIsAdding(true)}>
          Add to {activeWeekdayObj.name} pattern
        </Button>
      </div>

      {/* Weekday selector */}
      <div role="group" aria-label="Weekday" className="grid grid-cols-7 gap-1 rounded-control bg-surface-sunken p-1 ring-1 ring-inset ring-line-strong">
        {WEEKDAYS.map(w => {
          const count = patternCount(w.dow);
          const isSelected = selectedDow === w.dow;
          return (
            <button
              key={w.dow}
              type="button"
              aria-pressed={isSelected}
              aria-label={`${w.name}, ${count} ${count === 1 ? 'activity' : 'activities'}`}
              onClick={() => {
                setSelectedDow(w.dow);
                setIsAdding(false);
                setEditingIndex(null);
              }}
              className={cn(
                'flex min-w-0 flex-col items-center justify-center gap-0.5 rounded-md px-1 py-1.5 text-xs font-semibold transition-colors sm:flex-row sm:gap-2 sm:px-3 sm:py-2 sm:text-sm',
                isSelected ? 'bg-surface text-brand-700 shadow-card' : 'text-ink-muted hover:bg-line hover:text-ink'
              )}
            >
              <span aria-hidden="true" className="sm:hidden">
                {w.short}
              </span>
              <span aria-hidden="true" className="max-sm:hidden">
                {w.name}
              </span>
              <span aria-hidden="true" className={cn('rounded-full px-1.5 text-xs font-semibold tabular-nums', isSelected ? 'bg-brand-100 text-brand-800' : 'bg-line text-ink-soft')}>
                {count}
              </span>
            </button>
          );
        })}
      </div>

      {/* Info for the selected weekday */}
      <div className="flex flex-col justify-between gap-3 rounded-card border border-line bg-surface-sunken/60 p-4 sm:flex-row sm:items-center">
        <div className="min-w-0">
          <p className="text-sm font-semibold text-ink">
            {activeWeekdayObj.name} occurrences in {month}
          </p>
          <p className="mt-0.5 break-words text-sm tabular-nums text-ink-muted">{occurrencesInMonth.map(d => d.slice(5)).join('  •  ')}</p>
        </div>

        {overriddenDatesOfDow.length > 0 && (
          <Badge tone="info" icon={<Sparkles aria-hidden="true" />} className="shrink-0 whitespace-normal">
            {overriddenDatesOfDow.map(d => d.slice(5)).join(', ')} has a custom date override (protected)
          </Badge>
        )}
      </div>

      {/* Add activity form (inline) */}
      {isAdding && (
        <form onSubmit={handleAddPatternItem} aria-label={`Add activity to ${activeWeekdayObj.name} pattern`} className="animate-fade-in space-y-3 rounded-card border border-brand-200 bg-brand-50/50 p-4">
          <p className="text-sm font-semibold text-brand-950">
            Add activity to the {activeWeekdayObj.name} pattern (applies to all {activeWeekdayObj.name}s in {month})
          </p>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <Field label="Activity title" required>
              <Input placeholder="e.g. DSA, Java, College, Project" value={title} onChange={e => setTitle(e.target.value)} />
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
            <div className="grid grid-cols-2 gap-2">
              <Field label="Start time" required>
                <Input type="time" value={startTime} onChange={e => setStartTime(e.target.value)} />
              </Field>
              <Field label="End time" required>
                <Input type="time" value={endTime} onChange={e => setEndTime(e.target.value)} />
              </Field>
            </div>
          </div>

          <Field label="Description" optional>
            <Input placeholder="Notes or curriculum topic…" value={description} onChange={e => setDescription(e.target.value)} />
          </Field>

          <div className="flex flex-col-reverse gap-2 pt-1 sm:flex-row sm:justify-end">
            <Button variant="secondary" onClick={() => setIsAdding(false)}>
              Cancel
            </Button>
            <Button type="submit" loading={loading}>
              {loading ? 'Applying…' : `Apply to every ${activeWeekdayObj.name}`}
            </Button>
          </div>
        </form>
      )}

      {/* Pattern activities list */}
      <div className="space-y-3">
        <h3 className="text-sm font-semibold text-ink-soft">
          {activeWeekdayObj.name} scheduled pattern ({currentPatternItems.length} {currentPatternItems.length === 1 ? 'activity' : 'activities'})
        </h3>

        {currentPatternItems.length === 0 ? (
          <EmptyState
            title={`No scheduled pattern configured for ${activeWeekdayObj.name}`}
            description="Add activities like morning study, college classes, or projects to establish your weekly routine."
          />
        ) : (
          <ul className="space-y-2">
            {currentPatternItems.map((item, idx) => {
              const cat = item.categoryId ? catMap.get(item.categoryId) : undefined;
              const isEditing = editingIndex === idx;

              if (isEditing) {
                return (
                  <li key={item.id || idx} className="space-y-3 rounded-card border border-brand-300 bg-brand-50/40 p-3.5">
                    <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                      <Field label="Title" required>
                        <Input size="sm" value={editTitle} onChange={e => setEditTitle(e.target.value)} placeholder="Title" />
                      </Field>
                      <Field label="Schedule type" required>
                        <Select size="sm" value={editScheduleType} onChange={e => setEditScheduleType(e.target.value as ScheduleType)}>
                          <option value="personal">Personal activity</option>
                          <option value="fixed">Fixed commitment</option>
                          <option value="break">Break</option>
                        </Select>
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
                      <Field label="Description" optional className="sm:col-span-2">
                        <Input size="sm" value={editDescription} onChange={e => setEditDescription(e.target.value)} placeholder="Description" />
                      </Field>
                    </div>
                    <div className="flex flex-col-reverse gap-2 sm:flex-row sm:justify-end">
                      <Button variant="secondary" size="sm" onClick={() => setEditingIndex(null)}>
                        Cancel
                      </Button>
                      <Button size="sm" onClick={handleSaveEdit} loading={loading}>
                        Save pattern item
                      </Button>
                    </div>
                  </li>
                );
              }

              return (
                <li key={item.id || idx} className="flex items-center justify-between gap-3 rounded-card border border-line bg-surface p-3.5 shadow-card transition-colors hover:border-line-strong">
                  <div className="flex min-w-0 items-center gap-3">
                    <span className="shrink-0 rounded-md border border-line bg-surface-sunken px-2.5 py-1 text-xs font-semibold tabular-nums text-ink-soft">
                      {formatTimeOfDay(item.startTime, timeFormat)} – {formatTimeOfDay(item.endTime, timeFormat)}
                    </span>
                    <div className="min-w-0">
                      <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                        <p className="break-words text-sm font-semibold text-ink">{item.title}</p>
                        <ScheduleTypeBadge scheduleType={item.scheduleType} />
                        {cat && <CategoryChip name={cat.name} color={cat.color} />}
                      </div>
                      {item.description && <p className="mt-0.5 break-words text-xs text-ink-muted">{item.description}</p>}
                    </div>
                  </div>

                  <div className="flex shrink-0 items-center gap-1">
                    <IconButton
                      label={`Edit ${item.title}`}
                      size="sm"
                      icon={<Edit2 aria-hidden="true" className="h-4 w-4" />}
                      onClick={() => handleStartEdit(idx)}
                      className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
                    />
                    <IconButton
                      label={`Delete ${item.title}`}
                      size="sm"
                      variant="ghost-danger"
                      icon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
                      onClick={() => handleDeletePatternItem(idx)}
                      className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
                    />
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </div>
    </Card>
  );
};
