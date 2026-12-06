import React, { useState, useEffect, useCallback, useMemo } from 'react';
import { CheckSquare, Circle, CheckCircle2, Clock, Calendar, AlertTriangle, Play, Trash2, Plus, ChevronUp, ChevronDown, Edit3, GraduationCap, Milestone } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr } from '../../lib/appDate.js';
import { formatTimeOfDay } from '../../lib/userPreferences.js';
import { buildLearningAreaLookup, buildTopicLookup } from '../../lib/taskRelationships.js';
import type { Task, Priority, TaskStatus, LearningArea, Roadmap } from '../../types.js';
import { AddTaskModal } from '../modals/AddTaskModal.js';
import {
  Badge,
  Button,
  CategoryChip,
  Card,
  EmptyState,
  ErrorState,
  Field,
  IconButton,
  LoadingState,
  PageHeader,
  PriorityBadge,
  SearchInput,
  Select,
  SegmentedControl,
  cn,
  useConfirm,
} from '../ui/index.js';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/src/components/shadcn/tooltip';

type TaskFilterMode = 'all' | 'pending' | 'in_progress' | 'completed';
type TaskDateScope = 'all' | 'today' | 'upcoming' | 'overdue';

const PRIORITY_ORDER: Record<Priority, number> = { urgent: 4, high: 3, medium: 2, low: 1 };

export const TasksView: React.FC = () => {
  const {
    categories,
    activeTimer,
    timerBusy,
    startTimer,
    setIsAddTaskOpen,
    focusedEntity,
    clearFocusedEntity,
    navigateToItem,
    showToast,
    appTimezone,
    timeFormat,
  } = useTimeFlow();
  const [tasks, setTasks] = useState<Task[]>([]);
  const [learningAreas, setLearningAreas] = useState<LearningArea[]>([]);
  const [roadmaps, setRoadmaps] = useState<Roadmap[]>([]);
  const [editingTask, setEditingTask] = useState<Task | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const confirm = useConfirm();

  // Filters
  const [filterMode, setFilterMode] = useState<TaskFilterMode>('all');
  const [dateScope, setDateScope] = useState<TaskDateScope>('all');
  const [selectedCategory, setSelectedCategory] = useState<string>('all');
  const [selectedPriority, setSelectedPriority] = useState<string>('all');
  const [searchQuery, setSearchQuery] = useState('');
  const [sortBy, setSortBy] = useState<'date' | 'priority' | 'estimated'>('date');
  const [sortDir, setSortDir] = useState<'asc' | 'desc'>('asc');

  const todayStr = appTodayStr(appTimezone);

  const loadTasks = useCallback(async () => {
    setLoading(true);
    try {
      const [tasksData, areasData, roadmapsData] = await Promise.all([
        api.getTasks(),
        api.getLearningAreas().catch(() => [] as LearningArea[]),
        api.getRoadmaps().catch(() => [] as Roadmap[]),
      ]);
      setTasks(tasksData);
      setLearningAreas(areasData);
      setRoadmaps(roadmapsData);
      setLoadFailed(false);
    } catch (e: any) {
      setLoadFailed(true);
      showToast('Failed to load tasks', 'error');
    } finally {
      setLoading(false);
    }
  }, [showToast]);

  useEffect(() => {
    loadTasks();
    const handleRefresh = () => loadTasks();
    window.addEventListener('timeflow_task_updated', handleRefresh);
    window.addEventListener('timeflow_learning_updated', handleRefresh);
    window.addEventListener('timeflow_roadmap_updated', handleRefresh);
    return () => {
      window.removeEventListener('timeflow_task_updated', handleRefresh);
      window.removeEventListener('timeflow_learning_updated', handleRefresh);
      window.removeEventListener('timeflow_roadmap_updated', handleRefresh);
    };
  }, [loadTasks]);

  const highlightedId = focusedEntity?.tab === 'tasks' ? focusedEntity.id : null;
  useEffect(() => {
    if (!highlightedId) return;
    setFilterMode('all');
    setDateScope('all');
    setSelectedCategory('all');
    setSelectedPriority('all');
    setSearchQuery('');
    const el = document.getElementById(`task-row-${highlightedId}`);
    if (el) {
      el.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }
    const timer = window.setTimeout(() => clearFocusedEntity(), 4000);
    return () => window.clearTimeout(timer);
  }, [highlightedId, tasks.length, clearFocusedEntity]);

  const catMap = useMemo(() => new Map(categories.map(c => [c.id, c])), [categories]);
  const areaMap = useMemo(() => buildLearningAreaLookup(learningAreas), [learningAreas]);
  const topicMap = useMemo(() => buildTopicLookup(roadmaps), [roadmaps]);

  const handleStatusChange = async (task: Task, newStatus: TaskStatus) => {
    try {
      await api.updateTaskStatus(task.id, newStatus);
      showToast(
        newStatus === 'completed'
          ? `Completed "${task.title}"!`
          : `Marked "${task.title}" as ${newStatus}`,
        'success'
      );
      window.dispatchEvent(new CustomEvent('timeflow_task_updated'));
      loadTasks();
    } catch (e: any) {
      showToast(e.message || 'Failed to update task', 'error');
    }
  };

  const handleDeleteTask = async (id: string, title: string) => {
    const ok = await confirm({
      title: 'Delete this task?',
      message: `"${title}" will be permanently removed. Time already tracked against it is kept in your history.`,
      confirmLabel: 'Delete task',
      tone: 'danger',
    });
    if (!ok) return;
    try {
      await api.deleteTask(id);
      showToast('Task removed', 'success');
      window.dispatchEvent(new CustomEvent('timeflow_task_updated'));
      loadTasks();
    } catch (e: any) {
      showToast(e.message || 'Failed to delete task', 'error');
    }
  };

  // Real calculations
  const totalCount = tasks.length;
  const completedCount = tasks.filter(t => t.status === 'completed').length;
  const pendingCount = tasks.filter(t => t.status === 'pending').length;
  const inProgressCount = tasks.filter(t => t.status === 'in_progress').length;

  // Filtered and sorted tasks
  const filteredTasks = useMemo(() => {
    return tasks
      .filter(t => {
        if (filterMode === 'pending' && t.status !== 'pending') return false;
        if (filterMode === 'in_progress' && t.status !== 'in_progress') return false;
        if (filterMode === 'completed' && t.status !== 'completed') return false;

        if (dateScope === 'today' && t.date !== todayStr) return false;
        if (dateScope === 'upcoming' && t.date <= todayStr) return false;
        if (dateScope === 'overdue' && (t.status === 'completed' || t.date >= todayStr)) return false;

        if (selectedCategory !== 'all' && t.categoryId !== selectedCategory) return false;
        if (selectedPriority !== 'all' && t.priority !== selectedPriority) return false;

        if (searchQuery.trim()) {
          const q = searchQuery.toLowerCase();
          const matchTitle = t.title.toLowerCase().includes(q);
          const matchDesc = (t.description || '').toLowerCase().includes(q);
          if (!matchTitle && !matchDesc) return false;
        }

        return true;
      })
      .sort((a, b) => {
        let cmp = 0;
        if (sortBy === 'date') cmp = a.date.localeCompare(b.date);
        else if (sortBy === 'estimated') cmp = (b.estimatedTimeMinutes || 0) - (a.estimatedTimeMinutes || 0);
        else if (sortBy === 'priority') cmp = PRIORITY_ORDER[b.priority] - PRIORITY_ORDER[a.priority];
        return sortDir === 'desc' ? -cmp : cmp;
      });
  }, [tasks, filterMode, dateScope, selectedCategory, selectedPriority, searchQuery, sortBy, sortDir, todayStr]);

  const filtersActive = filterMode !== 'all' || dateScope !== 'all' || selectedCategory !== 'all' || selectedPriority !== 'all' || searchQuery.trim() !== '';
  const clearFilters = () => {
    setFilterMode('all');
    setDateScope('all');
    setSelectedCategory('all');
    setSelectedPriority('all');
    setSearchQuery('');
  };

  const toggleSort = (col: typeof sortBy) => {
    if (sortBy === col) setSortDir(d => d === 'asc' ? 'desc' : 'asc');
    else { setSortBy(col); setSortDir('asc'); }
  };

  const SortIcon = ({ col }: { col: typeof sortBy }) => {
    if (sortBy !== col) return <ChevronUp className="h-3 w-3 opacity-25" />;
    return sortDir === 'asc'
      ? <ChevronUp className="h-3 w-3 text-brand-600" />
      : <ChevronDown className="h-3 w-3 text-brand-600" />;
  };

  return (
    <div className="space-y-5 pb-12">
      {/* Page Header */}
      <PageHeader
        title="Tasks"
        description="Organize and manage your tasks to stay productive."
        actions={
          <Button
            leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />}
            onClick={() => setIsAddTaskOpen(true)}
            className="w-full shrink-0 sm:w-auto"
          >
            New task
          </Button>
        }
      />

      {loading && tasks.length === 0 ? (
        <LoadingState label="Loading your tasks…" />
      ) : loadFailed && tasks.length === 0 ? (
        <ErrorState title="We couldn't load your tasks" description="Check your connection and try again." onRetry={loadTasks} />
      ) : (
        <>
          {/* Tabs + Search row */}
          <div className="flex flex-col gap-3">
            <SegmentedControl<TaskFilterMode>
              label="Task filter"
              value={filterMode}
              onChange={setFilterMode}
              options={[
                { value: 'all', label: `All (${totalCount})` },
                { value: 'pending', label: `Pending (${pendingCount})` },
                { value: 'in_progress', label: `In Progress (${inProgressCount})` },
                { value: 'completed', label: `Completed (${completedCount})` },
              ]}
            />

            <div className="grid grid-cols-2 gap-2 sm:flex sm:flex-wrap sm:items-center">
              <Field label="Search tasks" hideLabel className="col-span-2 min-w-0 sm:w-56">
                <SearchInput size="sm" placeholder="Search tasks…" value={searchQuery} onChange={e => setSearchQuery(e.target.value)} />
              </Field>
              <Field label="Date scope" hideLabel className="min-w-0">
                <Select size="sm" value={dateScope} onChange={e => setDateScope(e.target.value as TaskDateScope)}>
                  <option value="all">All dates</option>
                  <option value="today">Today</option>
                  <option value="upcoming">Upcoming</option>
                  <option value="overdue">Overdue</option>
                </Select>
              </Field>
              <Field label="Category" hideLabel className="min-w-0">
                <Select size="sm" value={selectedCategory} onChange={e => setSelectedCategory(e.target.value)}>
                  <option value="all">All categories</option>
                  {categories.map(c => (
                    <option key={c.id} value={c.id}>{c.name}</option>
                  ))}
                </Select>
              </Field>
              <Field label="Priority" hideLabel className="min-w-0">
                <Select size="sm" value={selectedPriority} onChange={e => setSelectedPriority(e.target.value)}>
                  <option value="all">All priorities</option>
                  <option value="urgent">Urgent</option>
                  <option value="high">High</option>
                  <option value="medium">Medium</option>
                  <option value="low">Low</option>
                </Select>
              </Field>
              {filtersActive && (
                <Button variant="ghost" size="sm" onClick={clearFilters} className="col-span-2 shrink-0 justify-center text-xs sm:col-span-1">
                  Clear
                </Button>
              )}
            </div>
          </div>

          {/* Task Table */}
          {filteredTasks.length === 0 ? (
            <EmptyState
              icon={<CheckSquare />}
              title={totalCount === 0 ? 'No tasks yet' : 'No matching tasks found'}
              description={
                totalCount === 0
                  ? 'Create your first task to start organizing your day.'
                  : 'Try adjusting your filters, or create a new task.'
              }
              action={
                <div className="flex flex-wrap items-center justify-center gap-2">
                  {filtersActive && (
                    <Button variant="secondary" size="sm" onClick={clearFilters}>
                      Clear filters
                    </Button>
                  )}
                  <Button size="sm" leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />} onClick={() => setIsAddTaskOpen(true)}>
                    Create new task
                  </Button>
                </div>
              }
            />
          ) : (
            <Card padding="none" className="overflow-hidden">
              {/* Table header */}
              <div className="hidden border-b border-line bg-surface-sunken/50 md:grid md:grid-cols-[auto_minmax(0,1fr)_5.5rem_6.5rem_7.5rem_3.75rem_8.5rem] md:items-center md:gap-4 md:px-4 md:py-2.5">
                <div className="w-5" />
                <button
                  type="button"
                  onClick={() => toggleSort('date')}
                  className="flex items-center gap-1 text-xs font-semibold text-ink-muted hover:text-ink"
                >
                  Task name <SortIcon col="date" />
                </button>
                <button
                  type="button"
                  onClick={() => toggleSort('priority')}
                  className="flex items-center gap-1 text-xs font-semibold text-ink-muted hover:text-ink"
                >
                  Priority <SortIcon col="priority" />
                </button>
                <span className="text-xs font-semibold text-ink-muted">Category</span>
                <span className="text-xs font-semibold text-ink-muted">Due date</span>
                <button
                  type="button"
                  onClick={() => toggleSort('estimated')}
                  className="flex items-center gap-1 text-xs font-semibold text-ink-muted hover:text-ink"
                >
                  Est. <SortIcon col="estimated" />
                </button>
                <span className="text-xs font-semibold text-ink-muted text-right">Actions</span>
              </div>

              {/* Table body */}
              <h2 className="sr-only">Task list</h2>
              <ul className="divide-y divide-line/60">
                {filteredTasks.map(task => {
                  const isCompleted = task.status === 'completed';
                  const isOverdue = !isCompleted && task.date < todayStr;
                  const cat = task.categoryId ? catMap.get(task.categoryId) : undefined;
                  const linkedArea = task.learningAreaId ? areaMap.get(task.learningAreaId) : undefined;
                  const linkedTopicInfo = task.roadmapTopicId ? topicMap.get(task.roadmapTopicId) : undefined;
                  const estHours = task.estimatedTimeMinutes
                    ? task.estimatedTimeMinutes >= 60
                      ? `${Math.floor(task.estimatedTimeMinutes / 60)}h`
                      : `${task.estimatedTimeMinutes}m`
                    : '—';

                  return (
                    <li
                      key={task.id}
                      id={`task-row-${task.id}`}
                      className={cn(
                        'transition-colors hover:bg-surface-sunken/30',
                        isCompleted && 'opacity-70',
                        highlightedId === task.id && 'bg-brand-50/40 ring-2 ring-inset ring-brand-500 dark:bg-brand-950/20'
                      )}
                    >
                      {/* Mobile layout */}
                      <div className="flex flex-col gap-3 p-4 md:hidden">
                        <div className="flex items-start gap-2">
                          <button
                            type="button"
                            role="checkbox"
                            aria-checked={isCompleted}
                            aria-label={task.title}
                            onClick={() => handleStatusChange(task, isCompleted ? 'pending' : 'completed')}
                            className={cn(
                              '-ml-2 -mt-2 flex h-11 w-11 shrink-0 items-center justify-center rounded-full transition-colors',
                              isCompleted ? 'text-emerald-600' : 'text-slate-300 hover:text-blue-600'
                            )}
                          >
                            {isCompleted ? (
                              <CheckCircle2 className="h-5 w-5 fill-emerald-100" />
                            ) : (
                              <Circle className="h-5 w-5" />
                            )}
                          </button>
                          <div className="flex-1 min-w-0 pt-0.5">
                            <span className={cn('block font-medium text-sm leading-snug break-words', isCompleted ? 'line-through text-ink-subtle' : 'text-ink')}>
                              {task.title}
                            </span>
                            {task.description && (
                              <p className="mt-0.5 line-clamp-2 text-xs text-ink-muted">{task.description}</p>
                            )}
                            <div className="mt-2 flex flex-wrap items-center gap-1.5">
                              <PriorityBadge priority={task.priority} />
                              {task.status === 'in_progress' && <Badge tone="brand">In progress</Badge>}
                              {cat && <CategoryChip name={cat.name} color={cat.color} />}
                              {linkedArea && (
                                <button
                                  type="button"
                                  onClick={() => navigateToItem('learning', linkedArea.id)}
                                  className="inline-flex max-w-full items-center gap-1 rounded-md bg-cyan-50 px-2 py-0.5 text-[11px] font-semibold text-cyan-800 hover:bg-cyan-100 dark:bg-cyan-950/50 dark:text-cyan-300"
                                  title={`Open learning area: ${linkedArea.title}`}
                                >
                                  <GraduationCap className="h-3 w-3 shrink-0" aria-hidden="true" />
                                  <span className="truncate">{linkedArea.title}</span>
                                </button>
                              )}
                              {linkedTopicInfo && (
                                <button
                                  type="button"
                                  onClick={() => navigateToItem('roadmap', linkedTopicInfo.topic.id)}
                                  className="inline-flex max-w-full items-center gap-1 rounded-md bg-purple-50 px-2 py-0.5 text-[11px] font-semibold text-purple-800 hover:bg-purple-100 dark:bg-purple-950/50 dark:text-purple-300"
                                  title={`Open roadmap topic: ${linkedTopicInfo.roadmap.title} — ${linkedTopicInfo.topic.title}`}
                                >
                                  <Milestone className="h-3 w-3 shrink-0" aria-hidden="true" />
                                  <span className="truncate">{linkedTopicInfo.roadmap.title}: {linkedTopicInfo.topic.title}</span>
                                </button>
                              )}
                              {isOverdue && <Badge tone="danger" icon={<AlertTriangle aria-hidden="true" />}>Overdue</Badge>}
                            </div>
                          </div>
                        </div>
                        <div className="flex flex-wrap items-center justify-between gap-2 pl-0 sm:pl-9">
                          <div className="flex flex-wrap items-center gap-3 text-xs text-ink-muted">
                            <span className="flex items-center gap-1 tabular-nums">
                              <Calendar className="h-3.5 w-3.5" />
                              {task.deadline ? (
                                <span className="font-medium text-rose-600">{task.deadline}</span>
                              ) : (
                                task.date
                              )}
                              {task.time && (
                                <span className="ml-1 font-medium text-ink-soft">· {formatTimeOfDay(task.time, timeFormat)}</span>
                              )}
                            </span>
                            <span className="flex items-center gap-1 tabular-nums">
                              <Clock className="h-3.5 w-3.5" />
                              {estHours}
                            </span>
                          </div>
                          <div className="flex items-center gap-1.5">
                            {!isCompleted && (
                              <Button
                                variant="ghost"
                                size="sm"
                                onClick={() => handleStatusChange(task, task.status === 'in_progress' ? 'pending' : 'in_progress')}
                                className="min-h-11 px-2.5 text-xs"
                              >
                                {task.status === 'in_progress' ? 'Pause' : 'Start'}
                              </Button>
                            )}
                            {!isCompleted && (
                              <Button
                                variant={activeTimer?.taskId === task.id ? 'primary' : 'subtle'}
                                size="sm"
                                disabled={timerBusy}
                                aria-label={activeTimer?.taskId === task.id ? `Tracking ${task.title}` : `Track time for ${task.title}`}
                                leadingIcon={<Play aria-hidden="true" className="h-3.5 w-3.5 fill-current" />}
                                onClick={() =>
                                  startTimer({
                                    title: task.title,
                                    taskId: task.id,
                                    learningAreaId: task.learningAreaId,
                                    roadmapTopicId: task.roadmapTopicId,
                                    categoryId: task.categoryId,
                                    plannedMinutes: task.estimatedTimeMinutes || 30,
                                  })
                                }
                                className="min-h-11 px-3.5"
                              >
                                {activeTimer?.taskId === task.id ? 'Tracking' : 'Track'}
                              </Button>
                            )}
                            <IconButton
                              label={`Edit task ${task.title}`}
                              size="sm"
                              variant="ghost"
                              icon={<Edit3 aria-hidden="true" className="h-4 w-4" />}
                              onClick={() => setEditingTask(task)}
                              className="min-h-11 min-w-11"
                            />
                            <IconButton
                              label={`Delete task ${task.title}`}
                              size="sm"
                              variant="ghost-danger"
                              icon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
                              onClick={() => handleDeleteTask(task.id, task.title)}
                              className="min-h-11 min-w-11"
                            />
                          </div>
                        </div>
                      </div>

                      {/* Desktop table row */}
                      <div className="hidden md:grid md:grid-cols-[auto_minmax(0,1fr)_5.5rem_6.5rem_7.5rem_3.75rem_8.5rem] md:items-center md:gap-4 md:px-4 md:py-3">
                        {/* Checkbox */}
                        <button
                          type="button"
                          role="checkbox"
                          aria-checked={isCompleted}
                          aria-label={task.title}
                          onClick={() => handleStatusChange(task, isCompleted ? 'pending' : 'completed')}
                          className={cn(
                            'shrink-0 rounded-full transition-colors',
                            isCompleted ? 'text-emerald-600' : 'text-slate-300 hover:text-blue-600'
                          )}
                        >
                          {isCompleted ? (
                            <CheckCircle2 className="h-5 w-5 fill-emerald-100" />
                          ) : (
                            <Circle className="h-5 w-5" />
                          )}
                        </button>

                        {/* Task name */}
                        <div className="min-w-0">
                          <span className={cn('block truncate text-sm font-medium', isCompleted ? 'line-through text-ink-subtle' : 'text-ink')}>
                            {task.title}
                          </span>
                          {task.description && (
                            <span className="block truncate text-xs text-ink-muted">{task.description}</span>
                          )}
                          {(linkedArea || linkedTopicInfo || isOverdue) && (
                            <div className="mt-1 flex flex-wrap items-center gap-1.5">
                              {linkedArea && (
                                <button
                                  type="button"
                                  onClick={() => navigateToItem('learning', linkedArea.id)}
                                  className="inline-flex max-w-48 items-center gap-1 rounded bg-cyan-50 px-1.5 py-0.5 text-[11px] font-semibold text-cyan-800 hover:bg-cyan-100 dark:bg-cyan-950/50 dark:text-cyan-300"
                                  title={`Open learning area: ${linkedArea.title}`}
                                >
                                  <GraduationCap className="h-3 w-3 shrink-0" aria-hidden="true" />
                                  <span className="truncate">{linkedArea.title}</span>
                                </button>
                              )}
                              {linkedTopicInfo && (
                                <button
                                  type="button"
                                  onClick={() => navigateToItem('roadmap', linkedTopicInfo.topic.id)}
                                  className="inline-flex max-w-56 items-center gap-1 rounded bg-purple-50 px-1.5 py-0.5 text-[11px] font-semibold text-purple-800 hover:bg-purple-100 dark:bg-purple-950/50 dark:text-purple-300"
                                  title={`Open roadmap topic: ${linkedTopicInfo.roadmap.title} — ${linkedTopicInfo.topic.title}`}
                                >
                                  <Milestone className="h-3 w-3 shrink-0" aria-hidden="true" />
                                  <span className="truncate">{linkedTopicInfo.roadmap.title}: {linkedTopicInfo.topic.title}</span>
                                </button>
                              )}
                              {isOverdue && (
                                <span className="inline-flex items-center gap-1 text-xs font-medium text-rose-600">
                                  <AlertTriangle className="h-3 w-3" /> Overdue
                                </span>
                              )}
                            </div>
                          )}
                        </div>

                        {/* Priority */}
                        <div>
                          <PriorityBadge priority={task.priority} />
                        </div>

                        {/* Category */}
                        <div className="min-w-0">
                          {cat ? <CategoryChip name={cat.name} color={cat.color} /> : <span className="text-xs text-ink-subtle">—</span>}
                        </div>

                        {/* Due date */}
                        <div className="text-xs text-ink-muted">
                          {task.deadline ? (
                            <span className="font-medium text-rose-600">{task.deadline}</span>
                          ) : (
                            <span className="flex items-center gap-1">
                              <Calendar className="h-3 w-3 shrink-0" />
                              <span className="tabular-nums">{task.date}</span>
                            </span>
                          )}
                          {task.time && (
                            <span className="mt-0.5 block tabular-nums text-[11px] text-ink-soft">
                              {formatTimeOfDay(task.time, timeFormat)}
                            </span>
                          )}
                        </div>

                        {/* Estimated */}
                        <div className="text-xs font-medium tabular-nums text-ink-muted">
                          {estHours}
                        </div>

                        {/* Actions */}
                        <div className="flex items-center justify-end gap-1">
                          {!isCompleted && (
                            <Button
                              variant="ghost"
                              size="sm"
                              onClick={() => handleStatusChange(task, task.status === 'in_progress' ? 'pending' : 'in_progress')}
                              className="px-2 text-xs"
                            >
                              {task.status === 'in_progress' ? 'Pause' : 'Start'}
                            </Button>
                          )}
                          {!isCompleted && (
                            <Tooltip>
                              <TooltipTrigger asChild>
                                <IconButton
                                  label={activeTimer?.taskId === task.id ? `Tracking ${task.title}` : `Track time for ${task.title}`}
                                  size="sm"
                                  disabled={timerBusy}
                                  variant="ghost"
                                  icon={<Play aria-hidden="true" className="h-3.5 w-3.5 fill-current" />}
                                  onClick={() =>
                                    startTimer({
                                      title: task.title,
                                      taskId: task.id,
                                      learningAreaId: task.learningAreaId,
                                      roadmapTopicId: task.roadmapTopicId,
                                      categoryId: task.categoryId,
                                      plannedMinutes: task.estimatedTimeMinutes || 30,
                                    })
                                  }
                                  className={cn(
                                    activeTimer?.taskId === task.id
                                      ? 'bg-brand-50 text-brand-700 ring-1 ring-brand-300'
                                      : 'text-brand-600 hover:bg-brand-50 hover:text-brand-700'
                                  )}
                                />
                              </TooltipTrigger>
                              <TooltipContent>
                                {activeTimer?.taskId === task.id ? 'Tracking now' : 'Track time'}
                              </TooltipContent>
                            </Tooltip>
                          )}
                          <Tooltip>
                            <TooltipTrigger asChild>
                              <IconButton
                                label={`Edit task ${task.title}`}
                                size="sm"
                                variant="ghost"
                                icon={<Edit3 aria-hidden="true" className="h-3.5 w-3.5" />}
                                onClick={() => setEditingTask(task)}
                              />
                            </TooltipTrigger>
                            <TooltipContent>Edit task</TooltipContent>
                          </Tooltip>
                          <Tooltip>
                            <TooltipTrigger asChild>
                              <IconButton
                                label={`Delete task ${task.title}`}
                                size="sm"
                                variant="ghost-danger"
                                icon={<Trash2 aria-hidden="true" className="h-3.5 w-3.5" />}
                                onClick={() => handleDeleteTask(task.id, task.title)}
                              />
                            </TooltipTrigger>
                            <TooltipContent>Delete task</TooltipContent>
                          </Tooltip>
                        </div>
                      </div>
                    </li>
                  );
                })}
              </ul>

              {/* Table footer */}
              <div className="border-t border-line bg-surface-sunken/30 px-4 py-2">
                <p className="text-xs text-ink-muted" role="status" aria-live="polite">
                  Showing {filteredTasks.length} of {totalCount} {totalCount === 1 ? 'task' : 'tasks'}
                </p>
              </div>
            </Card>
          )}
        </>
      )}
      <AddTaskModal
        isOpen={!!editingTask}
        onClose={() => setEditingTask(null)}
        editingTask={editingTask}
      />
    </div>
  );
};
