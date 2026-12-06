import React, { useState, useEffect, useMemo } from 'react';
import { CheckSquare, Sparkles, GraduationCap, Milestone } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow, type TaskModalDraft } from '../../context/TimeFlowContext.js';
import { appTodayStr } from '../../lib/appDate.js';
import { formatTimeOfDay } from '../../lib/userPreferences.js';
import {
  buildTopicLookup,
  filterRoadmapsForLearningArea,
  hasContradictoryTaskLinks,
  resolveTaskLinkSelection,
} from '../../lib/taskRelationships.js';
import type {
  Task,
  Priority,
  TaskStatus,
  AvailableTimeSlots,
  LearningArea,
  Roadmap,
} from '../../types.js';
import { Badge, Button, Dialog, Field, Input, Select, Textarea, cn } from '../ui/index.js';
import { Combobox, type ComboboxOption } from '@/src/components/shadcn/combobox';

interface Props {
  isOpen: boolean;
  onClose: () => void;
  onTaskCreated?: (task: Task) => void;
  onTaskUpdated?: (task: Task) => void;
  initialDate?: string;
  initialTime?: string;
  draft?: TaskModalDraft | null;
  editingTask?: Task | null;
}

export const AddTaskModal: React.FC<Props> = ({
  isOpen,
  onClose,
  onTaskCreated,
  onTaskUpdated,
  initialDate,
  initialTime,
  draft,
  editingTask,
}) => {
  const { categories, showToast, appTimezone, timeFormat } = useTimeFlow();

  // Local calendar date (not UTC) in the app's configured timezone - same
  // convention used by the timetable components (e.g. TimetableView,
  // AddActivityModal), so the default task date always matches the
  // backend's notion of "today" rather than just the browser's own clock
  // (Issue 24).
  const todayDateStr = appTodayStr(appTimezone);
  const isEditing = Boolean(editingTask);

  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [date, setDate] = useState(initialDate || todayDateStr);
  const [time, setTime] = useState(initialTime || '');
  const [priority, setPriority] = useState<Priority>('medium');
  const [status, setStatus] = useState<TaskStatus>('pending');
  const [categoryId, setCategoryId] = useState(categories[0]?.id || '');
  const [estimatedTimeMinutes, setEstimatedTimeMinutes] = useState(45);
  const [deadline, setDeadline] = useState('');
  const [learningAreaId, setLearningAreaId] = useState('');
  const [roadmapTopicId, setRoadmapTopicId] = useState('');
  const [learningAreas, setLearningAreas] = useState<LearningArea[]>([]);
  const [roadmaps, setRoadmaps] = useState<Roadmap[]>([]);
  const [loading, setLoading] = useState(false);
  const [availableSlots, setAvailableSlots] = useState<AvailableTimeSlots | null>(null);

  useEffect(() => {
    if (categories.length > 0 && !categoryId && !editingTask) {
      setCategoryId(categories[0].id);
    }
  }, [categories, categoryId, editingTask]);

  useEffect(() => {
    if (!isOpen) return;
    let mounted = true;
    Promise.all([
      api.getLearningAreas().catch(() => [] as LearningArea[]),
      api.getRoadmaps().catch(() => [] as Roadmap[]),
    ]).then(([areasData, roadmapsData]) => {
      if (!mounted) return;
      setLearningAreas(areasData);
      setRoadmaps(roadmapsData);
    });
    return () => {
      mounted = false;
    };
  }, [isOpen]);

  useEffect(() => {
    if (!isOpen) return;
    if (editingTask) {
      setTitle(editingTask.title);
      setDescription(editingTask.description || '');
      setDate(editingTask.date);
      setTime(editingTask.time || '');
      setPriority(editingTask.priority);
      setStatus(editingTask.status);
      setCategoryId(editingTask.categoryId || '');
      setEstimatedTimeMinutes(editingTask.estimatedTimeMinutes || 30);
      setDeadline(editingTask.deadline || '');
      setLearningAreaId(editingTask.learningAreaId || '');
      setRoadmapTopicId(editingTask.roadmapTopicId || '');
    } else {
      setTitle(draft?.title || '');
      setDescription(draft?.description || '');
      setDate(draft?.initialDate || initialDate || todayDateStr);
      setTime(draft?.initialTime || initialTime || '');
      setPriority('medium');
      setStatus('pending');
      setCategoryId(draft?.categoryId || categories[0]?.id || '');
      setEstimatedTimeMinutes(draft?.estimatedTimeMinutes || 45);
      setDeadline('');
      setLearningAreaId(draft?.learningAreaId || '');
      setRoadmapTopicId(draft?.roadmapTopicId || '');
    }
  }, [isOpen, editingTask, draft, initialDate, initialTime, todayDateStr, categories]);

  useEffect(() => {
    if (!isOpen || !date) return;
    let isMounted = true;
    api.getAvailableSlots(date)
      .then(res => {
        if (isMounted) setAvailableSlots(res);
      })
      .catch(() => {
        if (isMounted) setAvailableSlots(null);
      });

    return () => {
      isMounted = false;
    };
  }, [isOpen, date]);

  const topicLookup = useMemo(() => buildTopicLookup(roadmaps), [roadmaps]);
  const selectedTopicInfo = roadmapTopicId ? topicLookup.get(roadmapTopicId) : undefined;
  const visibleRoadmaps = useMemo(
    () => filterRoadmapsForLearningArea(roadmaps, learningAreaId || undefined).filter(r => r.topics.length > 0),
    [roadmaps, learningAreaId]
  );

  const categoryOptions = useMemo<ComboboxOption[]>(
    () =>
      categories.map(c => ({
        value: c.id,
        label: c.name,
        icon: (
          <span
            className="h-2.5 w-2.5 rounded-full inline-block"
            style={{ backgroundColor: c.color || '#94a3b8' }}
          />
        ),
      })),
    [categories]
  );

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
      visibleRoadmaps.flatMap(rm =>
        rm.topics.map(t => ({
          value: t.id,
          label: `${t.title} (${t.month})`,
          description: rm.title,
          keywords: [rm.title, t.title, t.month],
        }))
      ),
    [visibleRoadmaps]
  );

  // If roadmaps load after draft/editingTask sets roadmapTopicId without learningAreaId, inherit it automatically.
  useEffect(() => {
    if (!isOpen || !roadmapTopicId || learningAreaId) return;
    const found = topicLookup.get(roadmapTopicId);
    if (found?.roadmap.learningAreaId) {
      setLearningAreaId(found.roadmap.learningAreaId);
    }
  }, [isOpen, roadmapTopicId, learningAreaId, topicLookup]);

  if (!isOpen) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim()) {
      showToast('Task title is required', 'error');
      return;
    }
    if (hasContradictoryTaskLinks(learningAreaId || undefined, roadmapTopicId || undefined, roadmaps)) {
      showToast('Selected Learning Area conflicts with the selected Roadmap Topic', 'error');
      return;
    }

    setLoading(true);
    try {
      if (editingTask) {
        const updated = await api.updateTask(editingTask.id, {
          title: title.trim(),
          description: (description.trim() || null) as unknown as string,
          date,
          time: (time || null) as unknown as string,
          priority,
          status,
          categoryId: (categoryId || null) as unknown as string,
          estimatedTimeMinutes: Number(estimatedTimeMinutes) || 30,
          deadline: (deadline || null) as unknown as string,
          learningAreaId: (learningAreaId || null) as unknown as string,
          roadmapTopicId: (roadmapTopicId || null) as unknown as string,
        });
        showToast(`Updated "${updated.title}"`, 'success');
        window.dispatchEvent(new CustomEvent('timeflow_task_updated'));
        if (onTaskUpdated) onTaskUpdated(updated);
        onClose();
      } else {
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
          learningAreaId: learningAreaId || undefined,
          roadmapTopicId: roadmapTopicId || undefined,
        });
        showToast(`Task "${task.title}" created successfully!`, 'success');
        window.dispatchEvent(new CustomEvent('timeflow_task_updated'));
        if (onTaskCreated) onTaskCreated(task);
        onClose();
        setTitle('');
        setDescription('');
      }
    } catch (err: any) {
      showToast(err.message || (isEditing ? 'Failed to update task' : 'Failed to create task'), 'error');
    } finally {
      setLoading(false);
    }
  };

  return (
    <Dialog
      open
      onClose={onClose}
      icon={<CheckSquare />}
      title={isEditing ? 'Edit task' : 'Create new task'}
      description={
        isEditing
          ? 'Update schedule, status, and linked roadmap or learning goals.'
          : 'Define work to complete and estimate duration for planned vs actual tracking.'
      }
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="add-task-form" loading={loading}>
            {loading ? (isEditing ? 'Saving…' : 'Creating…') : isEditing ? 'Save changes' : 'Create task'}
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
          <Field label="Category" optional={isEditing}>
            {control => (
              <Combobox
                id={control.id}
                ariaDescribedBy={control['aria-describedby']}
                options={categoryOptions}
                value={categoryId}
                onValueChange={setCategoryId}
                placeholder={isEditing ? 'No category' : 'Select category...'}
                searchPlaceholder="Search categories..."
                emptyMessage="No matching categories."
                clearable={isEditing}
              />
            )}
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

        {isEditing && (
          <Field label="Status">
            <Select value={status} onChange={e => setStatus(e.target.value as TaskStatus)}>
              <option value="pending">Pending</option>
              <option value="in_progress">In Progress</option>
              <option value="completed">Completed</option>
            </Select>
          </Field>
        )}

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <Field label="Estimated time (minutes)">
            <Input type="number" min={5} step={5} inputMode="numeric" className="tabular-nums" value={estimatedTimeMinutes} onChange={e => setEstimatedTimeMinutes(Number(e.target.value))} />
          </Field>
          <Field label="Deadline" optional>
            <Input type="date" value={deadline} onChange={e => setDeadline(e.target.value)} />
          </Field>
        </div>

        {(learningAreas.length > 0 || roadmaps.some(r => r.topics.length > 0)) && (
          <div className="space-y-3 rounded-card border border-line bg-surface-sunken/40 p-3">
            <p className="text-xs font-semibold uppercase tracking-wide text-ink-muted">
              Learning &amp; Roadmap Links (Optional)
            </p>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              {learningAreas.length > 0 && (
                <Field label="Learning Area" optional>
                  {control => (
                    <Combobox
                      id={control.id}
                      ariaDescribedBy={control['aria-describedby']}
                      options={learningAreaOptions}
                      value={learningAreaId}
                      onValueChange={val => {
                        const next = resolveTaskLinkSelection(
                          { learningAreaId, roadmapTopicId },
                          { learningAreaId: val },
                          roadmaps
                        );
                        setLearningAreaId(next.learningAreaId);
                        setRoadmapTopicId(next.roadmapTopicId);
                      }}
                      placeholder="None (standalone task)"
                      searchPlaceholder="Search learning areas..."
                      emptyMessage="No matching learning areas."
                      clearable
                    />
                  )}
                </Field>
              )}

              {roadmaps.some(r => r.topics.length > 0) && (
                <Field label="Roadmap Topic" optional>
                  {control => (
                    <Combobox
                      id={control.id}
                      ariaDescribedBy={control['aria-describedby']}
                      options={roadmapTopicOptions}
                      value={roadmapTopicId}
                      onValueChange={val => {
                        const next = resolveTaskLinkSelection(
                          { learningAreaId, roadmapTopicId },
                          { roadmapTopicId: val },
                          roadmaps
                        );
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

            {selectedTopicInfo && (
              <div className="flex flex-wrap items-center gap-2 text-xs text-ink-muted">
                <span className="inline-flex items-center gap-1 rounded bg-purple-50 px-2 py-0.5 font-medium text-purple-800 dark:bg-purple-950/50 dark:text-purple-300">
                  <Milestone className="h-3 w-3" aria-hidden="true" />
                  Roadmap: {selectedTopicInfo.roadmap.title}
                </span>
                {selectedTopicInfo.roadmap.learningAreaId && (
                  <span className="inline-flex items-center gap-1 rounded bg-cyan-50 px-2 py-0.5 font-medium text-cyan-800 dark:bg-cyan-950/50 dark:text-cyan-300">
                    <GraduationCap className="h-3 w-3" aria-hidden="true" />
                    Learning Area inherited from roadmap
                  </span>
                )}
              </div>
            )}
          </div>
        )}
      </form>
    </Dialog>
  );
};
