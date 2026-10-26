import React, { useState, useEffect } from 'react';
import { CheckSquare, Sparkles } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr } from '../../lib/appDate.js';
import { formatTimeOfDay } from '../../lib/userPreferences.js';
import type { Task, Priority, AvailableTimeSlots } from '../../types.js';
import { Badge, Button, Dialog, Field, Input, Select, Textarea, cn } from '../ui/index.js';

interface Props {
  isOpen: boolean;
  onClose: () => void;
  onTaskCreated?: (task: Task) => void;
  initialDate?: string;
  initialTime?: string;
}

export const AddTaskModal: React.FC<Props> = ({
  isOpen,
  onClose,
  onTaskCreated,
  initialDate,
  initialTime,
}) => {
  const { categories, showToast, appTimezone, timeFormat } = useTimeFlow();

  // Local calendar date (not UTC) in the app's configured timezone - same
  // convention used by the timetable components (e.g. TimetableView,
  // AddActivityModal), so the default task date always matches the
  // backend's notion of "today" rather than just the browser's own clock
  // (Issue 24).
  const todayDateStr = appTodayStr(appTimezone);

  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [date, setDate] = useState(
    initialDate || todayDateStr
  );
  const [time, setTime] = useState(initialTime || '');
  const [priority, setPriority] = useState<Priority>('medium');
  const [categoryId, setCategoryId] = useState(categories[0]?.id || '');
  const [estimatedTimeMinutes, setEstimatedTimeMinutes] = useState(45);
  const [deadline, setDeadline] = useState('');
  const [loading, setLoading] = useState(false);
  const [availableSlots, setAvailableSlots] = useState<AvailableTimeSlots | null>(null);
  const [loadingSlots, setLoadingSlots] = useState(false);

  useEffect(() => {
    if (categories.length > 0 && !categoryId) {
      setCategoryId(categories[0].id);
    }
  }, [categories, categoryId]);

  useEffect(() => {
    if (isOpen) {
      if (initialDate) setDate(initialDate);
      if (initialTime) setTime(initialTime);
    }
  }, [isOpen, initialDate, initialTime]);

  useEffect(() => {
    if (!isOpen || !date) return;
    let isMounted = true;
    setLoadingSlots(true);
    api.getAvailableSlots(date)
      .then(res => {
        if (isMounted) setAvailableSlots(res);
      })
      .catch(() => {
        if (isMounted) setAvailableSlots(null);
      })
      .finally(() => {
        if (isMounted) setLoadingSlots(false);
      });

    return () => {
      isMounted = false;
    };
  }, [isOpen, date]);

  if (!isOpen) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim()) {
      showToast('Task title is required', 'error');
      return;
    }

    setLoading(true);
    try {
      const task = await api.createTask({
        title: title.trim(),
        description: description.trim() || undefined,
        date,
        time: time || undefined,
        priority,
        categoryId: categoryId || (categories[0]?.id || ''),
        estimatedTimeMinutes: Number(estimatedTimeMinutes) || 30,
        deadline: deadline || undefined,
        status: 'pending',
      });
      showToast(`Task "${task.title}" created successfully!`, 'success');
      window.dispatchEvent(new CustomEvent('timeflow_task_updated'));
      if (onTaskCreated) onTaskCreated(task);
      onClose();
      // Reset
      setTitle('');
      setDescription('');
    } catch (err: any) {
      showToast(err.message || 'Failed to create task', 'error');
    } finally {
      setLoading(false);
    }
  };

  return (
    <Dialog
      open
      onClose={onClose}
      icon={<CheckSquare />}
      title="Create new task"
      description="Define work to complete and estimate duration for planned vs actual tracking."
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="add-task-form" loading={loading}>
            {loading ? 'Creating…' : 'Create task'}
          </Button>
        </>
      }
    >
      <form id="add-task-form" onSubmit={handleSubmit} className="space-y-4">
        <Field label="Task title" required>
          <Input autoFocus value={title} onChange={e => setTitle(e.target.value)} placeholder="e.g. Study DSA: Binary Search Trees" />
        </Field>

        <Field label="Description / notes" optional>
          <Textarea rows={2} value={description} onChange={e => setDescription(e.target.value)} placeholder="Key concepts, checklist, or resources…" className="resize-none" />
        </Field>

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <Field label="Date" required>
            <Input type="date" value={date} onChange={e => setDate(e.target.value)} />
          </Field>
          <Field label="Scheduled time" optional>
            <Input type="time" value={time} onChange={e => setTime(e.target.value)} />
          </Field>
        </div>

        {/* Timetable free-slot suggestions */}
        {availableSlots && availableSlots.freeSlots.length > 0 && (
          <div className="space-y-2 rounded-card border border-line bg-surface-sunken/60 p-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="flex items-center gap-1.5 text-sm font-semibold text-ink-soft">
                <Sparkles aria-hidden="true" className="h-3.5 w-3.5 text-brand-700" />
                Free timetable slots on {date}
              </p>
              <Badge tone="neutral" className="tabular-nums">
                {Math.floor(availableSlots.totalFreeMinutes / 60)}h {availableSlots.totalFreeMinutes % 60}m open
              </Badge>
            </div>
            <ul aria-label="Free slots: choose one to set the task time" className="flex max-h-28 flex-wrap gap-1.5 overflow-y-auto">
              {availableSlots.freeSlots.map((slot, idx) => {
                const picked = time === slot.startTime;
                return (
                  <li key={idx}>
                    <button
                      type="button"
                      aria-pressed={picked}
                      onClick={() => {
                        setTime(slot.startTime);
                        setEstimatedTimeMinutes(Math.min(slot.durationMinutes, 120));
                      }}
                      title={`Set task time to ${slot.startTime} and duration to ${Math.min(slot.durationMinutes, 120)}m`}
                      className={cn(
                        'rounded-control border px-2.5 py-1 text-xs font-medium tabular-nums transition-colors pointer-coarse:py-2',
                        picked ? 'border-brand-700 bg-brand-700 text-white' : 'border-line-strong bg-surface text-ink-soft hover:border-brand-400 hover:bg-brand-50'
                      )}
                    >
                      {formatTimeOfDay(slot.startTime, timeFormat)} – {formatTimeOfDay(slot.endTime, timeFormat)} ({slot.durationMinutes}m)
                    </button>
                  </li>
                );
              })}
            </ul>
          </div>
        )}

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <Field label="Category">
            <Select value={categoryId} onChange={e => setCategoryId(e.target.value)}>
              {categories.map(c => (
                <option key={c.id} value={c.id}>
                  {c.name}
                </option>
              ))}
            </Select>
          </Field>
          <Field label="Priority">
            <Select value={priority} onChange={e => setPriority(e.target.value as Priority)}>
              <option value="low">Low</option>
              <option value="medium">Medium</option>
              <option value="high">High</option>
              <option value="urgent">Urgent</option>
            </Select>
          </Field>
        </div>

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <Field label="Estimated time (minutes)">
            <Input type="number" min={5} step={5} inputMode="numeric" className="tabular-nums" value={estimatedTimeMinutes} onChange={e => setEstimatedTimeMinutes(Number(e.target.value))} />
          </Field>
          <Field label="Deadline" optional>
            <Input type="date" value={deadline} onChange={e => setDeadline(e.target.value)} />
          </Field>
        </div>
      </form>
    </Dialog>
  );
};
