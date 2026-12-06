import React, { useState, useEffect, useCallback, useMemo } from 'react';
import {
  GraduationCap,
  Plus,
  BookOpen,
  Award,
  FolderGit2,
  Sparkles,
  Trash2,
  Calendar,
  Clock,
  CheckCircle2,
  RotateCcw,
  Edit2,
  Search,
  Filter,
  TrendingUp,
  Play,
  CalendarPlus,
  CheckSquare,
  Milestone,
} from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr } from '../../lib/appDate.js';
import { computeRelatedTaskStats } from '../../lib/taskRelationships.js';
import { buildRoadmapsByLearningArea } from '../../lib/roadmapRelationships.js';
import type { LearningItem, LearningType, Roadmap, Task } from '../../types.js';
import {
  Badge,
  Button,
  Card,
  Dialog,
  EmptyState,
  ErrorState,
  Field,
  IconButton,
  Input,
  LoadingState,
  PageHeader,
  ProgressBar,
  SectionHeading,
  SegmentedControl,
  Select,
  Textarea,
  useConfirm,
} from '../ui/index.js';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/src/components/shadcn/tooltip';

export function computeLearningProgressSummary(items: LearningItem[]) {
  const inProgressCount = items.filter(i => i.status === 'in_progress').length;
  const pausedCount = items.filter(i => i.status === 'paused').length;
  const completedCount = items.filter(i => i.status === 'completed').length;
  const avgCompletion = items.length > 0
    ? Math.round(items.reduce((acc, i) => acc + i.progressPercentage, 0) / items.length)
    : 0;
  const optionalTrackedMinutes = items.reduce((acc, i) => acc + (i.trackedMinutes || 0), 0);
  const optionalManualHours = items.reduce((acc, i) => acc + (i.totalHoursSpent || 0), 0);
  return {
    inProgressCount,
    pausedCount,
    completedCount,
    avgCompletion,
    optionalTrackedMinutes,
    optionalManualHours,
  };
}

export const LearningView: React.FC = () => {
  const {
    categories,
    activeTimer,
    startTimer,
    openAddActivityModal,
    openAddTaskModal,
    focusedEntity,
    clearFocusedEntity,
    navigateToItem,
    setActiveTab,
    showToast,
    appTimezone,
  } = useTimeFlow();
  const todayStr = appTodayStr(appTimezone);
  const [items, setItems] = useState<LearningItem[]>([]);
  const [tasks, setTasks] = useState<Task[]>([]);
  const [roadmaps, setRoadmaps] = useState<Roadmap[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const confirm = useConfirm();
  const [showAddForm, setShowAddForm] = useState(false);

  // Filter & Search states
  const [statusFilter, setStatusFilter] = useState<'all' | 'in_progress' | 'paused' | 'completed'>('all');
  const [typeFilter, setTypeFilter] = useState<string>('all');
  const [searchQuery, setSearchQuery] = useState('');

  // Add form states
  const [title, setTitle] = useState('');
  const [type, setType] = useState<LearningType>('course');
  const [categoryId, setCategoryId] = useState('');
  const [targetDate, setTargetDate] = useState('');
  const [notes, setNotes] = useState('');
  const [totalHours, setTotalHours] = useState('');

  // Edit modal states
  const [editingItem, setEditingItem] = useState<LearningItem | null>(null);
  const [editTitle, setEditTitle] = useState('');
  const [editType, setEditType] = useState<LearningType>('course');
  const [editCategoryId, setEditCategoryId] = useState('');
  const [editStatus, setEditStatus] = useState<'in_progress' | 'paused' | 'completed'>('in_progress');
  const [editTargetDate, setEditTargetDate] = useState('');
  const [editNotes, setEditNotes] = useState('');
  const [editHours, setEditHours] = useState('');
  const [isUpdating, setIsUpdating] = useState(false);

  // Local drag state for progress sliders: item.id -> number
  const [draggingProgress, setDraggingProgress] = useState<Record<string, number>>({});

  const loadLearning = useCallback(async () => {
    setLoading(true);
    try {
      const [data, tasksData, roadmapsData] = await Promise.all([
        api.getLearningItems(),
        api.getTasks().catch(() => [] as Task[]),
        api.getRoadmaps().catch(() => [] as Roadmap[]),
      ]);
      setItems(data);
      setTasks(tasksData);
      setRoadmaps(roadmapsData);
      setLoadFailed(false);
    } catch (e: any) {
      setLoadFailed(true);
      showToast('Failed to load learning items', 'error');
    } finally {
      setLoading(false);
    }
  }, [showToast]);

  useEffect(() => {
    loadLearning();
    const onRefresh = () => loadLearning();
    window.addEventListener('timeflow_record_updated', onRefresh);
    window.addEventListener('timeflow_task_updated', onRefresh);
    window.addEventListener('timeflow_learning_updated', onRefresh);
    window.addEventListener('timeflow_roadmap_updated', onRefresh);
    return () => {
      window.removeEventListener('timeflow_record_updated', onRefresh);
      window.removeEventListener('timeflow_task_updated', onRefresh);
      window.removeEventListener('timeflow_learning_updated', onRefresh);
      window.removeEventListener('timeflow_roadmap_updated', onRefresh);
    };
  }, [loadLearning]);

  const roadmapsByArea = useMemo(() => buildRoadmapsByLearningArea(roadmaps), [roadmaps]);

  const tasksByArea = useMemo(() => {
    const map = new Map<string, Task[]>();
    for (const t of tasks) {
      if (!t.learningAreaId) continue;
      const list = map.get(t.learningAreaId);
      if (list) list.push(t);
      else map.set(t.learningAreaId, [t]);
    }
    return map;
  }, [tasks]);

  const highlightedId = focusedEntity?.tab === 'learning' ? focusedEntity.id : null;
  useEffect(() => {
    if (!highlightedId) return;
    const el = document.getElementById(`learning-card-${highlightedId}`);
    if (el) {
      el.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }
    const timer = window.setTimeout(() => clearFocusedEntity(), 4000);
    return () => window.clearTimeout(timer);
  }, [highlightedId, items.length, clearFocusedEntity]);

  const handleCreate = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim()) return;

    try {
      await api.createLearningItem({
        title: title.trim(),
        type,
        categoryId: categoryId || undefined,
        status: 'in_progress',
        progressPercentage: 0,
        targetCompletionDate: targetDate || undefined,
        totalHoursSpent: totalHours ? Number(totalHours) : undefined,
        notes: notes.trim() || undefined,
      });
      showToast(`Added "${title}" to your learning curriculum`, 'success');
      setTitle('');
      setCategoryId('');
      setNotes('');
      setTotalHours('');
      setTargetDate('');
      setShowAddForm(false);
      loadLearning();
    } catch (e: any) {
      showToast(e.message || 'Failed to create item', 'error');
    }
  };

  const handleUpdateProgress = async (item: LearningItem, progress: number) => {
    const newStatus = progress >= 100 ? 'completed' : 'in_progress';
    // Clear dragging state
    setDraggingProgress(prev => {
      const copy = { ...prev };
      delete copy[item.id];
      return copy;
    });

    try {
      await api.updateLearningItem(item.id, {
        progressPercentage: progress,
        status: newStatus,
      });
      showToast(`Updated progress to ${progress}%`, 'success');
      loadLearning();
    } catch (e: any) {
      showToast(e.message || 'Failed to update progress', 'error');
    }
  };

  const handleToggleComplete = async (item: LearningItem) => {
    const isDone = item.status === 'completed';
    const nextProgress = isDone ? 50 : 100;
    const nextStatus = isDone ? 'in_progress' : 'completed';

    try {
      await api.updateLearningItem(item.id, {
        progressPercentage: nextProgress,
        status: nextStatus,
      });
      showToast(isDone ? `Reopened "${item.title}"` : `Completed "${item.title}"! 🎉`, 'success');
      loadLearning();
    } catch (e: any) {
      showToast(e.message || 'Failed to update goal', 'error');
    }
  };

  const handleUpdateHours = async (item: LearningItem, hours: number | undefined) => {
    if (hours === item.totalHoursSpent) return;
    try {
      await api.updateLearningItem(item.id, { totalHoursSpent: hours });
      loadLearning();
    } catch (e: any) {
      showToast(e.message || 'Failed to update hours spent', 'error');
    }
  };

  const handleDelete = async (id: string, itemTitle: string) => {
    const ok = await confirm({
      title: 'Delete this learning goal?',
      message: `"${itemTitle}" and its progress will be permanently removed.`,
      confirmLabel: 'Delete goal',
      tone: 'danger',
    });
    if (!ok) return;
    try {
      await api.deleteLearningItem(id);
      showToast('Item deleted', 'success');
      loadLearning();
    } catch (e: any) {
      showToast(e.message || 'Failed to delete item', 'error');
    }
  };

  const openEditModal = (item: LearningItem) => {
    setEditingItem(item);
    setEditTitle(item.title);
    setEditType(item.type);
    setEditCategoryId(item.categoryId || '');
    setEditStatus(item.status === 'completed' ? 'completed' : item.status === 'paused' ? 'paused' : 'in_progress');
    setEditTargetDate(item.targetCompletionDate || '');
    setEditNotes(item.notes || '');
    setEditHours(item.totalHoursSpent !== undefined ? String(item.totalHoursSpent) : '');
  };

  const handleSaveEdit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!editingItem || !editTitle.trim()) return;

    setIsUpdating(true);
    try {
      await api.updateLearningItem(editingItem.id, {
        title: editTitle.trim(),
        type: editType,
        categoryId: editCategoryId || undefined,
        status: editStatus,
        targetCompletionDate: editTargetDate || undefined,
        totalHoursSpent: editHours ? Number(editHours) : undefined,
        notes: editNotes.trim() || undefined,
        progressPercentage: editStatus === 'completed' ? 100 : editingItem.progressPercentage,
      });
      showToast('Goal updated successfully', 'success');
      setEditingItem(null);
      loadLearning();
    } catch (e: any) {
      showToast(e.message || 'Failed to update item', 'error');
    } finally {
      setIsUpdating(false);
    }
  };

  const getTypeIcon = (t: LearningType) => {
    switch (t) {
      case 'course':
        return BookOpen;
      case 'certification':
        return Award;
      case 'project':
        return FolderGit2;
      default:
        return Sparkles;
    }
  };

  const {
    inProgressCount,
    pausedCount,
    completedCount,
    avgCompletion: avgProgress,
    optionalTrackedMinutes: totalTrackedMinutes,
    optionalManualHours: totalHoursSpent,
  } = useMemo(() => computeLearningProgressSummary(items), [items]);
  const formatTracked = (mins: number) => {
    const h = Math.floor(mins / 60);
    const m = mins % 60;
    return h > 0 ? `${h}h ${m}m` : `${m}m`;
  };

  const TYPE_LABEL: Record<string, string> = {
    course: 'Online course',
    certification: 'Certification',
    project: 'Project',
    skill: 'Skill',
    book: 'Book / paper',
  };

  // Filtered items
  const filteredItems = useMemo(() => {
    return items.filter(item => {
      // Status filter
      if (statusFilter === 'in_progress' && item.status !== 'in_progress') return false;
      if (statusFilter === 'paused' && item.status !== 'paused') return false;
      if (statusFilter === 'completed' && item.status !== 'completed') return false;
      // Type filter
      if (typeFilter !== 'all' && item.type !== typeFilter) return false;
      // Search query
      if (searchQuery.trim()) {
        const q = searchQuery.toLowerCase();
        const matchTitle = item.title.toLowerCase().includes(q);
        const matchNotes = item.notes?.toLowerCase().includes(q);
        if (!matchTitle && !matchNotes) return false;
      }
      return true;
    });
  }, [items, statusFilter, typeFilter, searchQuery]);

  return (
    <div className="space-y-6 pb-12">
      <PageHeader
        title="Learning & skill tracker"
        description="Track courses, certifications, and high-impact self-study projects."
        actions={
          <Button
            variant={showAddForm ? 'secondary' : 'primary'}
            aria-expanded={showAddForm}
            aria-controls="add-learning-panel"
            leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />}
            onClick={() => setShowAddForm(!showAddForm)}
          >
            {showAddForm ? 'Cancel' : 'Add learning goal'}
          </Button>
        }
      />

      {/* Summary stats */}
      <dl className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Card>
          <dt className="text-xs font-medium text-ink-muted">Active learning</dt>
          <dd className="mt-1 text-2xl font-semibold tabular-nums text-brand-700">
            {inProgressCount} {inProgressCount === 1 ? 'item' : 'items'}
          </dd>
        </Card>
        <Card>
          <dt className="text-xs font-medium text-ink-muted">Completed milestones</dt>
          <dd className="mt-1 text-2xl font-semibold tabular-nums text-emerald-700">
            {completedCount} {completedCount === 1 ? 'item' : 'items'}
          </dd>
        </Card>
        <Card>
          <dt className="text-xs font-medium text-ink-muted">Average completion</dt>
          <dd className="mt-1 flex items-baseline gap-2">
            <span className="text-2xl font-semibold tabular-nums text-ink">{avgProgress}%</span>
            <span className="text-xs text-ink-muted">independent of hours</span>
          </dd>
        </Card>
        <Card>
          <dt className="text-xs font-medium text-ink-muted">Optional study time</dt>
          <dd className="mt-1 text-xl font-semibold tabular-nums text-ink-soft">{formatTracked(totalTrackedMinutes)} tracked</dd>
          {totalHoursSpent > 0 && (
            <p className="mt-0.5 text-xs tabular-nums text-ink-muted">+ {totalHoursSpent}h manual note</p>
          )}
        </Card>
      </dl>

      {/* Add form (collapsible) */}
      {showAddForm && (
        <Card as="section" id="add-learning-panel" aria-labelledby="add-learning-title" className="animate-fade-in">
          <SectionHeading id="add-learning-title" title="Add a course, project, or certification" />
          <form onSubmit={handleCreate} className="mt-4 space-y-4">
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
              <Field label="Title" required className="sm:col-span-2">
                <Input value={title} onChange={e => setTitle(e.target.value)} placeholder="e.g. AWS Certified Solutions Architect" />
              </Field>
              <Field label="Type">
                <Select value={type} onChange={e => setType(e.target.value as LearningType)}>
                  <option value="course">Online Course</option>
                  <option value="certification">Certification</option>
                  <option value="project">Project</option>
                  <option value="skill">Skill</option>
                  <option value="book">Book / Paper</option>
                </Select>
              </Field>
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
              <Field label="Category" optional>
                <Select value={categoryId} onChange={e => setCategoryId(e.target.value)}>
                  <option value="">None</option>
                  {categories.map(c => (
                    <option key={c.id} value={c.id}>{c.name}</option>
                  ))}
                </Select>
              </Field>
              <Field label="Target completion date" optional>
                <Input type="date" value={targetDate} onChange={e => setTargetDate(e.target.value)} />
              </Field>
              <Field label="Manual hours baseline" optional>
                <Input type="number" min={0} step={0.5} inputMode="decimal" className="tabular-nums" value={totalHours} onChange={e => setTotalHours(e.target.value)} placeholder="0" />
              </Field>
              <Field label="Notes / syllabus link" optional>
                <Input value={notes} onChange={e => setNotes(e.target.value)} placeholder="Course outline or repository…" />
              </Field>
            </div>

            <div className="flex flex-col-reverse gap-2 pt-1 sm:flex-row sm:justify-end">
              <Button variant="secondary" onClick={() => setShowAddForm(false)}>
                Cancel
              </Button>
              <Button type="submit">Save learning item</Button>
            </div>
          </form>
        </Card>
      )}

      {/* Filter and Search Bar */}
      {items.length > 0 && (
        <div className="flex flex-col gap-3 rounded-card border border-line bg-surface p-3.5 sm:flex-row sm:items-center sm:justify-between shadow-card">
          <div className="flex flex-wrap items-center gap-2">
            <SegmentedControl<'all' | 'in_progress' | 'paused' | 'completed'>
              label="Filter by status"
              value={statusFilter}
              onChange={setStatusFilter}
              options={[
                { value: 'all', label: `All (${items.length})` },
                { value: 'in_progress', label: `In progress (${inProgressCount})` },
                ...(pausedCount > 0 ? [{ value: 'paused' as const, label: `Paused (${pausedCount})` }] : []),
                { value: 'completed', label: `Completed (${completedCount})` },
              ]}
            />

            <div className="w-36">
              <Select
                value={typeFilter}
                onChange={e => setTypeFilter(e.target.value)}
                aria-label="Filter by learning type"
              >
                <option value="all">All types</option>
                <option value="course">Courses</option>
                <option value="certification">Certifications</option>
                <option value="project">Projects</option>
                <option value="skill">Skills</option>
                <option value="book">Books</option>
              </Select>
            </div>
          </div>

          <div className="w-full sm:w-64">
            <Input
              type="search"
              placeholder="Search goals…"
              value={searchQuery}
              onChange={e => setSearchQuery(e.target.value)}
              aria-label="Search learning goals"
            />
          </div>
        </div>
      )}

      {/* Items List */}
      {loading && items.length === 0 ? (
        <LoadingState label="Loading your learning goals…" />
      ) : loadFailed && items.length === 0 ? (
        <ErrorState title="We couldn't load your learning goals" description="Check your connection and try again." onRetry={loadLearning} />
      ) : items.length === 0 ? (
        <EmptyState
          icon={<GraduationCap />}
          title="No learning programs tracked yet"
          description="Record the skills you are actively acquiring and watch your progress build."
          action={
            !showAddForm ? (
              <Button size="sm" leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />} onClick={() => setShowAddForm(true)}>
                Add learning goal
              </Button>
            ) : undefined
          }
        />
      ) : filteredItems.length === 0 ? (
        <EmptyState
          icon={<Filter />}
          title="No matching goals found"
          description="Try adjusting your status, type filter, or search keywords."
          action={
            <Button
              size="sm"
              variant="secondary"
              onClick={() => {
                setStatusFilter('all');
                setTypeFilter('all');
                setSearchQuery('');
              }}
            >
              Reset filters
            </Button>
          }
        />
      ) : (
        <>
          <h2 className="sr-only">Learning goals</h2>
          <ul className="grid grid-cols-1 gap-5 md:grid-cols-2 xl:grid-cols-3">
            {filteredItems.map(item => {
              const Icon = getTypeIcon(item.type);
              const isDone = item.status === 'completed';
              const currentProgress = draggingProgress[item.id] !== undefined
                ? draggingProgress[item.id]
                : item.progressPercentage;
              const relatedTasks = tasksByArea.get(item.id) || [];
              const taskStats = computeRelatedTaskStats(relatedTasks, todayStr);
              const previewTasks = relatedTasks.slice(0, 2);
              const linkedRoadmaps = roadmapsByArea.get(item.id) || [];

              return (
                <li key={item.id} id={`learning-card-${item.id}`}>
                  <Card
                    className={`flex h-full flex-col justify-between space-y-4 transition-shadow hover:shadow-lift ${
                      highlightedId === item.id ? 'ring-2 ring-brand-500 ring-offset-2' : ''
                    }`}
                  >
                    <div className="space-y-3">
                      {/* Card Header */}
                      <div className="flex items-start justify-between gap-2">
                        <div className="flex min-w-0 items-start gap-3">
                          <span aria-hidden="true" className="shrink-0 rounded-control bg-brand-50 p-2.5 text-brand-700">
                            <Icon className="h-5 w-5" />
                          </span>
                          <div className="min-w-0">
                            <h3 className="break-words text-sm font-semibold text-ink leading-snug">{item.title}</h3>
                            <div className="mt-1 flex flex-wrap items-center gap-1.5">
                              <Badge tone="brand">{TYPE_LABEL[item.type] ?? item.type}</Badge>
                              {isDone ? (
                                <Badge tone="success">Completed</Badge>
                              ) : (
                                <Badge tone="neutral">In progress</Badge>
                              )}
                            </div>
                          </div>
                        </div>

                        <div className="flex shrink-0 items-center gap-1">
                          <Tooltip>
                            <TooltipTrigger asChild>
                              <IconButton
                                label={`Edit ${item.title}`}
                                size="sm"
                                variant="ghost"
                                icon={<Edit2 aria-hidden="true" className="h-3.5 w-3.5" />}
                                onClick={() => openEditModal(item)}
                              />
                            </TooltipTrigger>
                            <TooltipContent>Edit goal</TooltipContent>
                          </Tooltip>
                          <Tooltip>
                            <TooltipTrigger asChild>
                              <IconButton
                                label={`Delete ${item.title}`}
                                size="sm"
                                variant="ghost-danger"
                                icon={<Trash2 aria-hidden="true" className="h-3.5 w-3.5" />}
                                onClick={() => handleDelete(item.id, item.title)}
                              />
                            </TooltipTrigger>
                            <TooltipContent>Delete goal</TooltipContent>
                          </Tooltip>
                        </div>
                      </div>

                      {/* Notes snippet */}
                      {item.notes && (
                        <p className="break-words text-xs leading-relaxed text-ink-muted line-clamp-3">
                          {item.notes}
                        </p>
                      )}
                    </div>

                    <div className="space-y-3 pt-2">
                      {/* Completion Progress Bar & Display (decoupled from hours) */}
                      <div className="space-y-1.5">
                        <div className="flex justify-between text-xs font-semibold">
                          <span className="text-ink-muted">Completion progress</span>
                          <span className="tabular-nums text-brand-700">{currentProgress}%</span>
                        </div>
                        <ProgressBar value={currentProgress} label={`${item.title} completion progress`} tone={isDone ? 'success' : 'brand'} />
                      </div>

                      {/* Interactive Slider & Quick Toggle */}
                      <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-2 border-t border-line pt-3 text-xs">
                        <div className="flex items-center gap-2">
                          <input
                            type="range"
                            min={0}
                            max={100}
                            step={5}
                            value={currentProgress}
                            aria-label={`Update progress for ${item.title}`}
                            aria-valuetext={`${currentProgress} percent`}
                            onChange={e => {
                              const val = Number(e.target.value);
                              setDraggingProgress(prev => ({ ...prev, [item.id]: val }));
                            }}
                            onPointerUp={() => handleUpdateProgress(item, currentProgress)}
                            onPointerCancel={() => handleUpdateProgress(item, currentProgress)}
                            onKeyUp={() => handleUpdateProgress(item, currentProgress)}
                            className="w-24 sm:w-28 cursor-pointer accent-brand-600"
                          />
                          <span className="text-ink-subtle text-[11px] max-sm:hidden">Slide</span>
                        </div>

                        <button
                          type="button"
                          onClick={() => handleToggleComplete(item)}
                          className="inline-flex min-h-11 items-center gap-1 rounded px-2.5 py-1.5 text-xs font-medium text-ink-muted hover:bg-surface-sunken hover:text-ink transition-colors sm:min-h-0"
                          title={isDone ? 'Reopen goal' : 'Mark 100% complete'}
                        >
                          {isDone ? (
                            <>
                              <RotateCcw className="h-3 w-3 text-brand-600" />
                              Reopen
                            </>
                          ) : (
                            <>
                              <CheckCircle2 className="h-3 w-3 text-emerald-600" />
                              Complete
                            </>
                          )}
                        </button>
                      </div>

                      {/* Bottom Info: Target Date & Hours Spent */}
                      <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 text-xs text-ink-muted">
                        {item.targetCompletionDate ? (
                          <span className="inline-flex items-center gap-1.5">
                            <Calendar aria-hidden="true" className="h-3.5 w-3.5" />
                            Target: <span className="tabular-nums font-medium">{item.targetCompletionDate}</span>
                          </span>
                        ) : (
                          <span className="text-ink-subtle text-[11px]">No target date set</span>
                        )}

                        <div className="flex items-center gap-1.5">
                          <Clock aria-hidden="true" className="h-3.5 w-3.5" />
                          <span className="tabular-nums text-ink-soft" title="Optional time tracked (does not affect completion %)">
                            {formatTracked(item.trackedMinutes || 0)} tracked
                          </span>
                          <span className="text-ink-subtle">·</span>
                          <label htmlFor={`hours-${item.id}`} className="sr-only">Optional manual hours</label>
                          <Input
                            id={`hours-${item.id}`}
                            key={item.totalHoursSpent ?? 'unset'}
                            type="number"
                            min={0}
                            step={0.5}
                            inputMode="decimal"
                            size="sm"
                            defaultValue={item.totalHoursSpent ?? ''}
                            onBlur={e => handleUpdateHours(item, e.target.value === '' ? undefined : Number(e.target.value))}
                            placeholder="0"
                            className="w-14! tabular-nums h-7 text-xs"
                          />
                          <span aria-hidden="true" className="text-ink-muted" title="Optional manual hours logged">h manual</span>
                        </div>
                      </div>

                      {/* Linked Roadmaps (separate from manual learning progress & tracked time) */}
                      {linkedRoadmaps.length > 0 && (
                        <div className="space-y-1.5 rounded-control border border-line/80 bg-surface-sunken/40 p-2.5 text-xs">
                          <div className="flex items-center justify-between gap-2">
                            <span className="inline-flex items-center gap-1.5 font-semibold text-ink-soft">
                              <Milestone className="h-3.5 w-3.5 text-purple-600" aria-hidden="true" />
                              Linked roadmaps
                            </span>
                            <span className="tabular-nums text-ink-muted">{linkedRoadmaps.length}</span>
                          </div>
                          <div className="flex flex-wrap gap-1.5">
                            {linkedRoadmaps.map(rm => {
                              const doneTopics = rm.topics.filter(t => t.status === 'completed').length;
                              return (
                                <button
                                  key={rm.id}
                                  type="button"
                                  onClick={() => navigateToItem('roadmap', rm.id)}
                                  className="inline-flex max-w-full items-center gap-1.5 rounded bg-purple-50 px-2 py-1 text-[11px] font-semibold text-purple-800 hover:bg-purple-100 dark:bg-purple-950/50 dark:text-purple-300"
                                  title={`Open roadmap: ${rm.title}`}
                                >
                                  <span className="truncate">{rm.title}</span>
                                  <span className="shrink-0 tabular-nums opacity-75">
                                    ({doneTopics}/{rm.topics.length})
                                  </span>
                                </button>
                              );
                            })}
                          </div>
                        </div>
                      )}

                      {/* Related Tasks summary (separate from learning progress & tracked time) */}
                      <div className="space-y-2 rounded-control border border-line/80 bg-surface-sunken/40 p-2.5 text-xs">
                        <div className="flex flex-wrap items-center justify-between gap-2">
                          <span className="inline-flex items-center gap-1.5 font-semibold text-ink-soft">
                            <CheckSquare className="h-3.5 w-3.5 text-brand-600" aria-hidden="true" />
                            Related tasks
                          </span>
                          <span className="tabular-nums text-ink-muted">
                            {taskStats.total === 0
                              ? 'None yet'
                              : `${taskStats.completed}/${taskStats.total} done · ${taskStats.incomplete} pending${taskStats.upcoming > 0 ? ` · ${taskStats.upcoming} upcoming` : ''}`}
                          </span>
                        </div>
                        {previewTasks.length > 0 && (
                          <div className="flex flex-wrap gap-1.5">
                            {previewTasks.map(t => (
                              <button
                                key={t.id}
                                type="button"
                                onClick={() => navigateToItem('tasks', t.id)}
                                className="inline-flex max-w-full items-center gap-1 rounded bg-surface px-2 py-0.5 text-[11px] font-medium text-ink-soft ring-1 ring-line hover:bg-brand-50 hover:text-brand-700"
                                title={`Open task: ${t.title}`}
                              >
                                <span className={t.status === 'completed' ? 'line-through text-ink-subtle truncate' : 'truncate'}>
                                  {t.title}
                                </span>
                              </button>
                            ))}
                            {relatedTasks.length > previewTasks.length && (
                              <button
                                type="button"
                                onClick={() => navigateToItem('tasks', relatedTasks[0].id)}
                                className="text-[11px] font-semibold text-brand-700 hover:underline"
                              >
                                +{relatedTasks.length - previewTasks.length} more
                              </button>
                            )}
                          </div>
                        )}
                      </div>

                      {/* Quick integration actions: Start/Switch Timer, Add Task & Schedule Study */}
                      <div className="flex flex-wrap items-center gap-2 border-t border-line/60 pt-2.5">
                        {activeTimer?.learningAreaId === item.id ? (
                          <Button
                            size="sm"
                            variant="primary"
                            leadingIcon={<Clock aria-hidden="true" className="h-3.5 w-3.5" />}
                            onClick={() => setActiveTab('tracking')}
                            className="min-h-11 sm:min-h-0"
                          >
                            Tracking now
                          </Button>
                        ) : (
                          <Button
                            size="sm"
                            variant="subtle"
                            leadingIcon={<Play aria-hidden="true" className="h-3.5 w-3.5" />}
                            onClick={async () => {
                              try {
                                await startTimer({
                                  title: item.title,
                                  learningAreaId: item.id,
                                  categoryId: item.categoryId || categories[0]?.id,
                                  plannedMinutes: 45,
                                });
                                setActiveTab('tracking');
                              } catch {
                                // Toast & sync already handled in TimeFlowContext
                              }
                            }}
                            title={activeTimer ? `Save "${activeTimer.title}" and start timer for ${item.title}` : `Start timer for ${item.title}`}
                            className="min-h-11 sm:min-h-0"
                          >
                            {activeTimer ? 'Switch timer' : 'Start timer'}
                          </Button>
                        )}
                        <Button
                          size="sm"
                          variant="ghost"
                          leadingIcon={<Plus aria-hidden="true" className="h-3.5 w-3.5" />}
                          onClick={() =>
                            openAddTaskModal({
                              learningAreaId: item.id,
                              categoryId: item.categoryId,
                              title: item.title,
                            })
                          }
                          className="min-h-11 sm:min-h-0"
                        >
                          Add task
                        </Button>
                        <Button
                          size="sm"
                          variant="ghost"
                          leadingIcon={<CalendarPlus aria-hidden="true" className="h-3.5 w-3.5" />}
                          onClick={() =>
                            openAddActivityModal({
                              title: item.title,
                              categoryId: item.categoryId,
                              learningAreaId: item.id,
                            })
                          }
                          className="min-h-11 sm:min-h-0"
                        >
                          Schedule study
                        </Button>
                      </div>
                    </div>
                  </Card>
                </li>
              );
            })}
          </ul>
        </>
      )}

      {/* Edit Learning Goal Dialog */}
      {editingItem && (
        <Dialog
          open={!!editingItem}
          onClose={() => setEditingItem(null)}
          title="Edit learning goal"
          description={`Update details and progress for "${editingItem.title}"`}
          icon={<GraduationCap className="h-5 w-5" />}
          footer={
            <>
              <Button variant="secondary" onClick={() => setEditingItem(null)} disabled={isUpdating}>
                Cancel
              </Button>
              <Button onClick={handleSaveEdit} loading={isUpdating}>
                Save changes
              </Button>
            </>
          }
        >
          <form onSubmit={handleSaveEdit} className="space-y-4">
            <Field label="Title" required>
              <Input
                value={editTitle}
                onChange={e => setEditTitle(e.target.value)}
                placeholder="Goal title"
                disabled={isUpdating}
              />
            </Field>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <Field label="Type">
                <Select
                  value={editType}
                  onChange={e => setEditType(e.target.value as LearningType)}
                  disabled={isUpdating}
                >
                  <option value="course">Online Course</option>
                  <option value="certification">Certification</option>
                  <option value="project">Project</option>
                  <option value="skill">Skill</option>
                  <option value="book">Book / Paper</option>
                </Select>
              </Field>

              <Field label="Status">
                <Select
                  value={editStatus}
                  onChange={e => setEditStatus(e.target.value as any)}
                  disabled={isUpdating}
                >
                  <option value="in_progress">In progress</option>
                  <option value="paused">Paused</option>
                  <option value="completed">Completed</option>
                </Select>
              </Field>
            </div>

            <Field label="Category" optional>
              <Select
                value={editCategoryId}
                onChange={e => setEditCategoryId(e.target.value)}
                disabled={isUpdating}
              >
                <option value="">None</option>
                {categories.map(c => (
                  <option key={c.id} value={c.id}>{c.name}</option>
                ))}
              </Select>
            </Field>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <Field label="Target completion date" optional>
                <Input
                  type="date"
                  value={editTargetDate}
                  onChange={e => setEditTargetDate(e.target.value)}
                  disabled={isUpdating}
                />
              </Field>

              <Field label="Total hours spent" optional>
                <Input
                  type="number"
                  min={0}
                  step={0.5}
                  inputMode="decimal"
                  value={editHours}
                  onChange={e => setEditHours(e.target.value)}
                  placeholder="0"
                  disabled={isUpdating}
                />
              </Field>
            </div>

            <Field label="Notes / syllabus / links" optional>
              <Textarea
                rows={3}
                value={editNotes}
                onChange={e => setEditNotes(e.target.value)}
                placeholder="Add notes, syllabus links, or key milestones…"
                disabled={isUpdating}
              />
            </Field>
          </form>
        </Dialog>
      )}
    </div>
  );
};
