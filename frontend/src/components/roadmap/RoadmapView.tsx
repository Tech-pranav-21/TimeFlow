import React, { useState, useEffect, useCallback, useMemo } from 'react';
import { Milestone, Plus, CheckCircle2, Circle, ChevronLeft, ChevronRight, Trash2, Edit3, Check, X, RotateCw, BookOpen, Target, ArrowUp, ArrowDown } from 'lucide-react';
import { api } from '../../api.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { appTodayStr, monthStrOf } from '../../lib/appDate.js';
import type { Roadmap, RoadmapTopic, TopicStatus } from '../../types.js';
import {
  Alert,
  Badge,
  Button,
  Card,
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
  cn,
  useConfirm,
} from '../ui/index.js';

type TopicFilter = 'all' | 'incomplete' | 'completed';

const TOPIC_PALETTES = [
  { bg: 'bg-amber-100 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300', bar: 'bg-amber-500' },
  { bg: 'bg-emerald-100 text-emerald-800 dark:bg-emerald-950/60 dark:text-emerald-300', bar: 'bg-emerald-500' },
  { bg: 'bg-blue-100 text-blue-800 dark:bg-blue-950/60 dark:text-blue-300', bar: 'bg-blue-500' },
  { bg: 'bg-orange-100 text-orange-800 dark:bg-orange-950/60 dark:text-orange-300', bar: 'bg-orange-500' },
  { bg: 'bg-purple-100 text-purple-800 dark:bg-purple-950/60 dark:text-purple-300', bar: 'bg-purple-500' },
  { bg: 'bg-teal-100 text-teal-800 dark:bg-teal-950/60 dark:text-teal-300', bar: 'bg-teal-500' },
];

export const RoadmapView: React.FC = () => {
  const { showToast, appTimezone } = useTimeFlow();
  // App-timezone "current month", not the browser's own clock (Issue 24) -
  // keeps the "Current Month"/"Past Record"/"Upcoming Plan" labels below
  // consistent with what the backend (and the rest of the app) considers
  // the current month.
  const currentMonthStr = monthStrOf(appTodayStr(appTimezone));

  const [roadmaps, setRoadmaps] = useState<Roadmap[]>([]);
  const [monthlySelections, setMonthlySelections] = useState<Record<string, string>>({});
  const [selectedMonth, setSelectedMonth] = useState<string>(currentMonthStr);
  const [selectedRoadmapId, setSelectedRoadmapId] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const confirm = useConfirm();

  // Form states
  const [newTopicTitle, setNewTopicTitle] = useState('');
  const [newRoadmapTitle, setNewRoadmapTitle] = useState('');
  const [newRoadmapDesc, setNewRoadmapDesc] = useState('');
  const [showCreateRoadmap, setShowCreateRoadmap] = useState(false);

  // Topic inline edit state
  const [editingTopicId, setEditingTopicId] = useState<string | null>(null);
  const [editingTopicTitle, setEditingTopicTitle] = useState('');

  // Filter state for topic view
  const [topicFilter, setTopicFilter] = useState<TopicFilter>('all');
  const [isRollingOver, setIsRollingOver] = useState(false);

  // Helper date formatting
  const formatMonthTitle = (monthStr: string) => {
    try {
      const [year, month] = monthStr.split('-').map(Number);
      const d = new Date(year, month - 1, 1);
      return d.toLocaleDateString(undefined, { month: 'long', year: 'numeric' });
    } catch {
      return monthStr;
    }
  };

  const formatMonthShort = (monthStr: string) => {
    try {
      const [year, month] = monthStr.split('-').map(Number);
      const d = new Date(year, month - 1, 1);
      return d.toLocaleDateString(undefined, { month: 'short', year: 'numeric' });
    } catch {
      return monthStr;
    }
  };

  const getNextMonthStr = (monthStr: string) => {
    const [year, month] = monthStr.split('-').map(Number);
    const d = new Date(year, month, 1);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
  };

  const getPrevMonthStr = (monthStr: string) => {
    const [year, month] = monthStr.split('-').map(Number);
    const d = new Date(year, month - 2, 1);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
  };

  // Load roadmaps and monthly roadmap selections
  const loadData = useCallback(async () => {
    setLoading(true);
    try {
      const [roadmapsData, selectionsData] = await Promise.all([
        api.getRoadmaps(),
        api.getMonthlyRoadmapSelections(),
      ]);

      setRoadmaps(roadmapsData);
      setMonthlySelections(selectionsData || {});
      setLoadFailed(false);
    } catch (e: any) {
      setLoadFailed(true);
      showToast(e.message || 'Failed to load roadmaps', 'error');
    } finally {
      setLoading(false);
    }
  }, [showToast]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  // Compute active roadmap (explicitly selected roadmap takes priority, then monthly focus)
  const activeRoadmap = useMemo(() => {
    if (roadmaps.length === 0) return null;

    if (selectedRoadmapId) {
      const explicit = roadmaps.find(r => r.id === selectedRoadmapId);
      if (explicit) return explicit;
    }

    // 1. Check explicit selection for this month
    const selectedId = monthlySelections[selectedMonth];
    if (selectedId) {
      const found = roadmaps.find(r => r.id === selectedId);
      if (found) return found;
    }

    // 2. Check if a roadmap has topics in this month
    const roadmapWithTopics = roadmaps.find(r =>
      r.topics.some(t => t.month === selectedMonth)
    );
    if (roadmapWithTopics) return roadmapWithTopics;

    // 3. Check if a roadmap was tagged for this month
    const roadmapCreatedForMonth = roadmaps.find(r => r.month === selectedMonth);
    if (roadmapCreatedForMonth) return roadmapCreatedForMonth;

    // 4. Default to first roadmap
    return roadmaps[0] || null;
  }, [roadmaps, monthlySelections, selectedMonth, selectedRoadmapId]);

  // Available months list for timeline navigation
  const availableMonths = useMemo(() => {
    const monthsSet = new Set<string>();

    // Always include current month
    monthsSet.add(currentMonthStr);
    monthsSet.add(selectedMonth);

    // Add span around current month (-3 to +6 months)
    const [currY, currM] = currentMonthStr.split('-').map(Number);
    for (let offset = -2; offset <= 5; offset++) {
      const d = new Date(currY, currM - 1 + offset, 1);
      const mStr = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
      monthsSet.add(mStr);
    }

    // Add any month present in user topics or roadmaps
    for (const r of roadmaps) {
      if (r.month) monthsSet.add(r.month);
      for (const t of r.topics) {
        if (t.month) monthsSet.add(t.month);
      }
    }

    return Array.from(monthsSet).sort();
  }, [currentMonthStr, selectedMonth, roadmaps]);

  // Handle roadmap selection for current month
  const handleSelectRoadmapForMonth = async (roadmapId: string) => {
    setSelectedRoadmapId(roadmapId);
    try {
      await api.setMonthlyRoadmapSelection(selectedMonth, roadmapId);
      setMonthlySelections(prev => ({
        ...prev,
        [selectedMonth]: roadmapId,
      }));
      const found = roadmaps.find(r => r.id === roadmapId);
      if (found) {
        showToast(`Set "${found.title}" as roadmap for ${formatMonthTitle(selectedMonth)}`, 'success');
      }
    } catch (e: any) {
      showToast(e.message || 'Failed to set monthly roadmap', 'error');
    }
  };

  // Create new roadmap for selectedMonth (auto-selects it without overwriting other roadmaps)
  const handleCreateRoadmap = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newRoadmapTitle.trim()) return;

    try {
      const created = await api.createRoadmap(
        newRoadmapTitle.trim(),
        newRoadmapDesc.trim() || undefined,
        undefined,
        selectedMonth
      );
      setSelectedRoadmapId(created.id);
      showToast(`Created "${created.title}"`, 'success');
      setNewRoadmapTitle('');
      setNewRoadmapDesc('');
      setShowCreateRoadmap(false);

      // Refresh data
      await loadData();
    } catch (e: any) {
      showToast(e.message || 'Failed to create roadmap', 'error');
    }
  };

  // Add topic to active roadmap for selectedMonth
  const handleAddTopic = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newTopicTitle.trim()) return;

    // If no roadmap exists, automatically create one with the user's title
    let targetRoadmapId = activeRoadmap?.id;
    if (!targetRoadmapId) {
      try {
        const created = await api.createRoadmap(
          'Learning Roadmap',
          `Curriculum for ${formatMonthTitle(selectedMonth)}`,
          undefined,
          selectedMonth
        );
        targetRoadmapId = created.id;
      } catch (e: any) {
        showToast(e.message || 'Failed to initialize roadmap', 'error');
        return;
      }
    }

    try {
      await api.addRoadmapTopic(targetRoadmapId, newTopicTitle.trim(), selectedMonth);
      showToast(`Added topic to ${formatMonthTitle(selectedMonth)}`, 'success');
      setNewTopicTitle('');
      loadData();
    } catch (e: any) {
      showToast(e.message || 'Failed to add topic', 'error');
    }
  };

  // Toggle completion status
  const handleToggleTopicStatus = async (topic: RoadmapTopic) => {
    const nextStatus: TopicStatus = topic.status === 'completed' ? 'pending' : 'completed';
    try {
      await api.updateRoadmapTopic(topic.id, {
        status: nextStatus,
      });
      showToast(
        nextStatus === 'completed' ? 'Marked topic as completed!' : 'Marked topic as incomplete',
        'success'
      );
      loadData();
    } catch (e: any) {
      showToast(e.message || 'Failed to update topic status', 'error');
    }
  };

  // Start editing topic
  const startEditingTopic = (topic: RoadmapTopic) => {
    setEditingTopicId(topic.id);
    setEditingTopicTitle(topic.title);
  };

  // Save topic edit
  const handleSaveTopicEdit = async (topicId: string) => {
    if (!editingTopicTitle.trim()) return;
    try {
      await api.updateRoadmapTopic(topicId, {
        title: editingTopicTitle.trim(),
      });
      showToast('Topic updated', 'success');
      setEditingTopicId(null);
      setEditingTopicTitle('');
      loadData();
    } catch (e: any) {
      showToast(e.message || 'Failed to update topic', 'error');
    }
  };

  // Delete topic
  const handleDeleteTopic = async (topicId: string, title: string) => {
    const ok = await confirm({
      title: 'Delete this topic?',
      message: `"${title}" will be removed from ${formatMonthTitle(selectedMonth)}.`,
      confirmLabel: 'Delete topic',
      tone: 'danger',
    });
    if (!ok) return;
    try {
      await api.deleteRoadmapTopic(topicId);
      showToast('Topic deleted', 'success');
      loadData();
    } catch (e: any) {
      showToast(e.message || 'Failed to delete topic', 'error');
    }
  };

  // Reorder topic within active roadmap
  const handleMoveTopic = async (topicId: string, direction: -1 | 1) => {
    if (!activeRoadmap) return;
    const monthTopicIds = activeRoadmapTopics.map(t => t.id);
    const idx = monthTopicIds.indexOf(topicId);
    const targetIdx = idx + direction;
    if (idx < 0 || targetIdx < 0 || targetIdx >= monthTopicIds.length) return;

    const reorderedMonthIds = [...monthTopicIds];
    [reorderedMonthIds[idx], reorderedMonthIds[targetIdx]] = [reorderedMonthIds[targetIdx], reorderedMonthIds[idx]];
    const otherTopicIds = activeRoadmap.topics
      .filter(t => t.month !== selectedMonth)
      .map(t => t.id);

    try {
      const updated = await api.reorderRoadmapTopics(activeRoadmap.id, [...reorderedMonthIds, ...otherTopicIds]);
      setRoadmaps(prev => prev.map(r => (r.id === updated.id ? updated : r)));
    } catch (e: any) {
      showToast(e.message || 'Failed to reorder topics', 'error');
    }
  };

  // Delete roadmap
  const handleDeleteRoadmap = async (roadmapId: string, title: string) => {
    const ok = await confirm({
      title: 'Delete this roadmap?',
      message: `"${title}" and all of its topics will be permanently removed.`,
      confirmLabel: 'Delete roadmap',
      tone: 'danger',
    });
    if (!ok) return;
    try {
      await api.deleteRoadmap(roadmapId);
      if (selectedRoadmapId === roadmapId) {
        setSelectedRoadmapId(null);
      }
      showToast('Roadmap deleted', 'success');
      loadData();
    } catch (e: any) {
      showToast(e.message || 'Failed to delete roadmap', 'error');
    }
  };

  // End-of-month rollover action
  const handleRolloverMonth = async () => {
    const nextM = getNextMonthStr(selectedMonth);
    const ok = await confirm({
      title: `Carry over unfinished topics to ${formatMonthTitle(nextM)}?`,
      message: `Incomplete topics from ${formatMonthTitle(selectedMonth)} will move to ${formatMonthTitle(nextM)}.`,
      details: [
        `Completed topics will remain in ${formatMonthTitle(selectedMonth)}.`,
        `Unfinished topics will move to ${formatMonthTitle(nextM)}.`,
        'Duplicate topics will not be created.',
      ],
      confirmLabel: 'Carry over topics',
    });
    if (!ok) return;

    setIsRollingOver(true);
    try {
      const res = await api.rolloverRoadmapMonth(selectedMonth, nextM);
      if (res.movedCount > 0) {
        showToast(
          `Moved ${res.movedCount} unfinished topic${res.movedCount === 1 ? '' : 's'} to ${formatMonthTitle(nextM)}!`,
          'success'
        );
      } else {
        showToast(`No unfinished topics to move or all already exist in ${formatMonthTitle(nextM)}.`, 'info');
      }
      await loadData();
    } catch (e: any) {
      showToast(e.message || 'Failed to carry over topics', 'error');
    } finally {
      setIsRollingOver(false);
    }
  };

  // Topics for active roadmap in selectedMonth
  const activeRoadmapTopics = useMemo(() => {
    if (!activeRoadmap) return [];
    return activeRoadmap.topics.filter(t => t.month === selectedMonth);
  }, [activeRoadmap, selectedMonth]);

  // Filtered topics
  const filteredTopics = useMemo(() => {
    if (topicFilter === 'completed') {
      return activeRoadmapTopics.filter(t => t.status === 'completed');
    }
    if (topicFilter === 'incomplete') {
      return activeRoadmapTopics.filter(t => t.status !== 'completed');
    }
    return activeRoadmapTopics;
  }, [activeRoadmapTopics, topicFilter]);

  const completedTopics = useMemo(
    () => activeRoadmapTopics.filter(t => t.status === 'completed'),
    [activeRoadmapTopics]
  );
  const incompleteTopics = useMemo(
    () => activeRoadmapTopics.filter(t => t.status !== 'completed'),
    [activeRoadmapTopics]
  );

  const totalCount = activeRoadmapTopics.length;
  const completedCount = completedTopics.length;
  const incompleteCount = incompleteTopics.length;
  const progressPercent = totalCount > 0 ? Math.round((completedCount / totalCount) * 100) : 0;
  const rolledOverCount = activeRoadmapTopics.filter(
    t => t.originalMonth && t.originalMonth !== t.month
  ).length;

  const isCurrentMonth = selectedMonth === currentMonthStr;
  const isPastMonth = selectedMonth < currentMonthStr;

  const monthBadge = isCurrentMonth ? (
    <Badge tone="success">Current month</Badge>
  ) : isPastMonth ? (
    <Badge tone="neutral">Past record</Badge>
  ) : (
    <Badge tone="info">Upcoming plan</Badge>
  );

  if (loading && roadmaps.length === 0) {
    return (
      <div className="space-y-6">
        <PageHeader title="Roadmap" description="Month → Roadmap → Topics → Completion" />
        <LoadingState label="Loading your roadmaps…" />
      </div>
    );
  }

  if (loadFailed && roadmaps.length === 0) {
    return (
      <div className="space-y-6">
        <PageHeader title="Roadmap" description="Month → Roadmap → Topics → Completion" />
        <ErrorState title="We couldn't load your roadmaps" description="Check your connection and try again." onRetry={loadData} />
      </div>
    );
  }

  return (
    <div className="space-y-6 pb-16">
      <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-center">
        <div>
          <h1 className="text-2xl font-bold tracking-tight text-ink sm:text-3xl">Roadmap</h1>
          <p className="mt-1 text-sm text-ink-muted">Plan what to study each month and track your progress.</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <div className="flex items-center rounded-xl border border-line bg-surface p-0.5 shadow-card">
            <IconButton label="Previous month" size="sm" icon={<ChevronLeft className="h-4 w-4" />} onClick={() => setSelectedMonth(getPrevMonthStr(selectedMonth))} />
            <span className="px-2 text-xs font-bold text-ink whitespace-nowrap">{formatMonthTitle(selectedMonth)}</span>
            <IconButton label="Next month" size="sm" icon={<ChevronRight className="h-4 w-4" />} onClick={() => setSelectedMonth(getNextMonthStr(selectedMonth))} />
          </div>
          <span className="inline-flex items-center rounded-full bg-brand-50 px-2.5 py-1 text-xs font-bold text-brand-700 ring-1 ring-inset ring-brand-200">
            {progressPercent}%
          </span>
        </div>
      </div>


      {/* Monthly progress card matching reference */}
      <Card padding="md" className="space-y-2.5 border border-line shadow-sm">
        <div className="flex items-center justify-between">
          <span className="text-sm font-bold text-ink">Monthly progress</span>
          <span className="text-xs font-bold tabular-nums text-brand-700">{progressPercent}%</span>
        </div>
        <ProgressBar value={progressPercent} label="Monthly progress" />
      </Card>

      {/* LEVEL 1: month navigation */}
      <Card as="section" aria-labelledby="roadmap-month-title" className="space-y-4">
        <div className="flex flex-col justify-between gap-4 md:flex-row md:items-center">
          <div>
            <div className="flex flex-wrap items-center gap-2">
              <Badge tone="brand">Monthly roadmap plan</Badge>
              {monthBadge}
            </div>
            <h2 id="roadmap-month-title" className="mt-2 text-xl font-semibold tracking-tight text-ink">
              {formatMonthTitle(selectedMonth)}
            </h2>
          </div>

          {/* Month controls */}
          <div className="flex flex-wrap items-center gap-2">
            <Button variant="secondary" size="sm" leadingIcon={<ChevronLeft aria-hidden="true" className="h-4 w-4" />} onClick={() => setSelectedMonth(getPrevMonthStr(selectedMonth))}>
              <span className="max-sm:sr-only">Previous</span>
              <span className="sr-only"> month</span>
            </Button>
            <Button variant={isCurrentMonth ? 'primary' : 'secondary'} size="sm" aria-pressed={isCurrentMonth} onClick={() => setSelectedMonth(currentMonthStr)}>
              Current month
            </Button>
            <Button variant="secondary" size="sm" trailingIcon={<ChevronRight aria-hidden="true" className="h-4 w-4" />} onClick={() => setSelectedMonth(getNextMonthStr(selectedMonth))}>
              <span className="max-sm:sr-only">Next</span>
              <span className="sr-only"> month</span>
            </Button>
            <Field label="Select a specific month" hideLabel>
              <Input size="sm" type="month" value={selectedMonth} onChange={e => e.target.value && setSelectedMonth(e.target.value)} className="w-40 tabular-nums" />
            </Field>
          </div>
        </div>

        {/* Month timeline scroller */}
        <div className="border-t border-line pt-3">
          <ul aria-label="Months" className="-mb-1 flex items-stretch gap-2 overflow-x-auto pb-2">
            {availableMonths.map(m => {
              const isSelected = m === selectedMonth;
              const isCurr = m === currentMonthStr;

              // Find roadmap title for this month
              const selRoadmapId = monthlySelections[m];
              const monthRoadmap =
                roadmaps.find(r => r.id === selRoadmapId) ||
                roadmaps.find(r => r.topics.some(t => t.month === m)) ||
                roadmaps.find(r => r.month === m);

              // Calculate topics in month
              let mTopicsCount = 0;
              let mDoneCount = 0;
              if (monthRoadmap) {
                const ts = monthRoadmap.topics.filter(t => t.month === m);
                mTopicsCount = ts.length;
                mDoneCount = ts.filter(t => t.status === 'completed').length;
              }

              return (
                <li key={m} className="shrink-0">
                  <button
                    type="button"
                    onClick={() => setSelectedMonth(m)}
                    aria-pressed={isSelected}
                    className={cn(
                      'flex h-full min-w-32 flex-col items-start rounded-card border px-3.5 py-2 text-left transition-colors',
                      isSelected ? 'border-brand-700 bg-brand-700 text-white shadow-card' : 'border-line bg-surface-sunken/60 text-ink-soft hover:border-line-strong hover:bg-surface-sunken'
                    )}
                  >
                    <span className="flex w-full items-center justify-between gap-2 text-sm font-semibold">
                      {formatMonthShort(m)}
                      {isCurr && (
                        <span className={cn('rounded px-1.5 text-xs font-semibold', isSelected ? 'bg-white/20 text-white' : 'bg-brand-100 text-brand-800')}>Now</span>
                      )}
                    </span>
                    <span className={cn('mt-0.5 max-w-36 truncate text-xs', isSelected ? 'text-brand-100' : 'text-ink-muted')}>{monthRoadmap?.title || 'No roadmap'}</span>
                    {mTopicsCount > 0 && (
                      <span className={cn('mt-0.5 text-xs tabular-nums', isSelected ? 'text-brand-100' : 'text-ink-muted')}>
                        {mDoneCount}/{mTopicsCount} completed
                      </span>
                    )}
                  </button>
                </li>
              );
            })}
          </ul>
        </div>
      </Card>

      {/* LEVEL 2: which roadmap am I studying this month? */}
      <Card as="section" aria-labelledby="roadmap-focus-title" className="space-y-4">
        <div className="flex flex-col justify-between gap-3 border-b border-line pb-4 sm:flex-row sm:items-center">
          <SectionHeading
            id="roadmap-focus-title"
            icon={<BookOpen />}
            title={`What roadmap am I studying in ${formatMonthTitle(selectedMonth)}?`}
            description="Step 1: monthly curriculum focus"
          />

          <div className="flex flex-wrap items-center gap-2">
            {roadmaps.length > 0 && (
              <Field label="Roadmap" hideLabel>
                <Select size="sm" value={activeRoadmap?.id || ''} onChange={e => handleSelectRoadmapForMonth(e.target.value)} wrapperClassName="w-full sm:min-w-52">
                  {roadmaps.map(r => {
                    const topicsInThisMonth = r.topics.filter(t => t.month === selectedMonth).length;
                    return (
                      <option key={r.id} value={r.id}>
                        {r.title} {topicsInThisMonth > 0 ? `(${topicsInThisMonth} topics in ${formatMonthShort(selectedMonth)})` : ''}
                      </option>
                    );
                  })}
                </Select>
              </Field>
            )}

            <Button variant="subtle" size="sm" leadingIcon={<Plus aria-hidden="true" className="h-3.5 w-3.5" />} aria-expanded={showCreateRoadmap} onClick={() => setShowCreateRoadmap(!showCreateRoadmap)}>
              <span className="max-sm:hidden">Create roadmap for {formatMonthShort(selectedMonth)}</span>
              <span className="sm:hidden">New roadmap</span>
            </Button>
          </div>
        </div>

        {/* Create roadmap (collapsible) */}
        {showCreateRoadmap && (
          <form onSubmit={handleCreateRoadmap} aria-label={`New roadmap for ${formatMonthTitle(selectedMonth)}`} className="animate-fade-in space-y-3 rounded-card border border-line-strong bg-surface-sunken p-4">
            <p className="text-sm font-semibold text-ink">New roadmap for {formatMonthTitle(selectedMonth)}</p>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <Field label="Roadmap title" required>
                <Input value={newRoadmapTitle} onChange={e => setNewRoadmapTitle(e.target.value)} placeholder="e.g. DSA, Web Development, Database, DevOps…" />
              </Field>
              <Field label="Description" optional>
                <Input value={newRoadmapDesc} onChange={e => setNewRoadmapDesc(e.target.value)} placeholder="e.g. Master fundamental data structures and algorithms" />
              </Field>
            </div>
            <div className="flex flex-col-reverse gap-2 sm:flex-row sm:justify-end">
              <Button variant="secondary" onClick={() => setShowCreateRoadmap(false)}>
                Cancel
              </Button>
              <Button type="submit">Save roadmap for {formatMonthShort(selectedMonth)}</Button>
            </div>
          </form>
        )}

        {/* All roadmaps switcher (shows every roadmap belonging to the user) */}
        {roadmaps.length > 0 && (
          <div className="space-y-2">
            <div className="flex items-center justify-between">
              <p className="text-xs font-semibold uppercase tracking-wide text-ink-muted">
                All your roadmaps ({roadmaps.length})
              </p>
              {activeRoadmap && monthlySelections[selectedMonth] !== activeRoadmap.id && (
                <Button
                  size="sm"
                  variant="ghost"
                  onClick={() => handleSelectRoadmapForMonth(activeRoadmap.id)}
                >
                  Set as {formatMonthShort(selectedMonth)} focus
                </Button>
              )}
            </div>
            <div className="flex flex-wrap gap-2">
              {roadmaps.map(r => {
                const isSelected = activeRoadmap?.id === r.id;
                const isMonthlyFocus = monthlySelections[selectedMonth] === r.id;
                const doneInRm = r.topics.filter(t => t.status === 'completed').length;
                return (
                  <button
                    key={r.id}
                    type="button"
                    aria-pressed={isSelected}
                    onClick={() => setSelectedRoadmapId(r.id)}
                    className={cn(
                      'inline-flex items-center gap-2 rounded-xl border px-3 py-2 text-xs font-semibold transition-all',
                      isSelected
                        ? 'border-brand-600 bg-brand-600 text-white shadow-card'
                        : 'border-line bg-surface text-ink-soft hover:border-line-strong hover:bg-surface-sunken'
                    )}
                  >
                    <span className="truncate max-w-44">{r.title}</span>
                    <span className={cn('rounded-full px-1.5 py-0.5 text-[10px] tabular-nums', isSelected ? 'bg-white/20 text-white' : 'bg-surface-sunken text-ink-muted')}>
                      {doneInRm}/{r.topics.length}
                    </span>
                    {isMonthlyFocus && (
                      <span className={cn('rounded px-1 text-[10px]', isSelected ? 'bg-white/20 text-white' : 'bg-emerald-50 text-emerald-700')}>
                        Focus
                      </span>
                    )}
                  </button>
                );
              })}
            </div>
          </div>
        )}

        {/* Current active roadmap */}
        {activeRoadmap ? (
          <div className="flex flex-col justify-between gap-3 rounded-card border border-brand-200 bg-brand-50/60 p-4 sm:flex-row sm:items-center">
            <div className="min-w-0">
              <p className="text-xs font-semibold uppercase tracking-wide text-brand-800">
                Active roadmap <span aria-hidden="true">•</span> {formatMonthTitle(selectedMonth)}
              </p>
              <h3 className="mt-0.5 break-words text-lg font-semibold text-ink">{activeRoadmap.title}</h3>
              {activeRoadmap.description && <p className="mt-0.5 break-words text-sm text-ink-muted">{activeRoadmap.description}</p>}
            </div>

            <Button
              variant="danger-subtle"
              size="sm"
              className="shrink-0 self-start sm:self-center"
              leadingIcon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
              onClick={() => handleDeleteRoadmap(activeRoadmap.id, activeRoadmap.title)}
            >
              Delete roadmap
            </Button>
          </div>
        ) : (
          <EmptyState
            icon={<Milestone />}
            title={`No roadmap set for ${formatMonthTitle(selectedMonth)} yet`}
            description="Create a roadmap to begin adding topics for this month."
            action={
              <Button size="sm" leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />} onClick={() => setShowCreateRoadmap(true)}>
                Create roadmap for {formatMonthTitle(selectedMonth)}
              </Button>
            }
          />
        )}
      </Card>

      {/* LEVEL 3: topics */}
      <Card as="section" aria-labelledby="roadmap-topics-title" className="space-y-5">
        <div className="flex flex-col justify-between gap-3 border-b border-line pb-4 sm:flex-row sm:items-center">
          <SectionHeading id="roadmap-topics-title" icon={<Target />} title={`Topics for ${activeRoadmap?.title || 'Roadmap'}`} description="Step 2: monthly learning targets" />

          <div className="flex items-center gap-3">
            {rolledOverCount > 0 && <Badge tone="warning">{rolledOverCount} carried over</Badge>}
            <div className="text-right">
              <p className="text-lg font-semibold tabular-nums text-brand-700">
                {completedCount} / {totalCount}
              </p>
              <p className="text-xs text-ink-muted">{progressPercent}% completed</p>
            </div>
          </div>
        </div>

        <ProgressBar value={progressPercent} label="Topics completed this month" />

        {/* Add topic */}
        {activeRoadmap && (
          <form onSubmit={handleAddTopic} className="flex flex-col gap-2 sm:flex-row">
            <Field label="New topic" hideLabel className="flex-1">
              <Input required value={newTopicTitle} onChange={e => setNewTopicTitle(e.target.value)} placeholder={`Add a topic to ${activeRoadmap.title} for ${formatMonthShort(selectedMonth)} (e.g. Arrays, Recursion…)`} />
            </Field>
            <Button type="submit" className="shrink-0" leadingIcon={<Plus aria-hidden="true" className="h-4 w-4" />}>
              Add topic
            </Button>
          </form>
        )}

        {/* Topic filters */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <SegmentedControl<TopicFilter>
            label="Show topics"
            value={topicFilter}
            onChange={setTopicFilter}
            options={[
              { value: 'all', label: `Topics (${totalCount})` },
              { value: 'incomplete', label: `In progress (${incompleteCount})` },
              { value: 'completed', label: `Completed (${completedCount})` },
            ]}
          />
          <span className="text-xs text-ink-muted max-sm:hidden">Use the checkbox to toggle completed status</span>
        </div>

        {/* Topics list */}
        {filteredTopics.length === 0 ? (
          <EmptyState
            icon={<Milestone />}
            title={totalCount === 0 ? `No topics planned for ${activeRoadmap?.title || 'this roadmap'} in ${formatMonthTitle(selectedMonth)}` : `No ${topicFilter} topics in this view`}
            description={totalCount === 0 ? 'Use the field above to add topics you want to study this month.' : 'Switch the filter above to see all topics.'}
          />
        ) : (
          <ul className="grid grid-cols-1 gap-3.5 md:grid-cols-2">
            {filteredTopics.map((topic, idx) => {
              const isDone = topic.status === 'completed';
              const wasRolledOver =
                (topic.transferredFromMonth && topic.transferredFromMonth !== topic.month) ||
                (topic.originalMonth && topic.originalMonth !== topic.month);
              const isEditing = editingTopicId === topic.id;
              const palette = TOPIC_PALETTES[idx % TOPIC_PALETTES.length];
              const initialLetter = topic.title.trim().charAt(0).toUpperCase() || 'T';

              return (
                <li
                  key={topic.id}
                  className={cn(
                    'flex flex-col sm:flex-row sm:items-center justify-between gap-3 rounded-xl border p-4 transition-all hover:shadow-sm',
                    isDone ? 'border-emerald-200 bg-emerald-50/20 dark:bg-emerald-950/10' : 'border-line bg-surface shadow-sm hover:border-line-strong'
                  )}
                >
                  <div className="flex min-w-0 flex-1 items-center gap-3">
                    {/* Circle letter avatar matching reference */}
                    <span
                      aria-hidden="true"
                      className={cn(
                        'flex h-9 w-9 shrink-0 items-center justify-center rounded-full text-sm font-bold shadow-sm',
                        palette.bg
                      )}
                    >
                      {initialLetter}
                    </span>

                    <div className="min-w-0 flex-1">
                      {isEditing ? (
                        <div className="flex w-full items-center gap-1.5">
                          <Field label="Topic title" hideLabel className="flex-1">
                            <Input
                              size="sm"
                              value={editingTopicTitle}
                              onChange={e => setEditingTopicTitle(e.target.value)}
                              autoFocus
                              onKeyDown={e => {
                                if (e.key === 'Enter') handleSaveTopicEdit(topic.id);
                                if (e.key === 'Escape') setEditingTopicId(null);
                              }}
                            />
                          </Field>
                          <IconButton label="Save topic title" size="sm" variant="subtle" icon={<Check aria-hidden="true" className="h-4 w-4" />} onClick={() => handleSaveTopicEdit(topic.id)} />
                          <IconButton label="Cancel editing" size="sm" icon={<X aria-hidden="true" className="h-4 w-4" />} onClick={() => setEditingTopicId(null)} />
                        </div>
                      ) : (
                        <div>
                          <p className={cn('break-words text-sm font-bold text-ink', isDone && 'line-through text-ink-subtle')}>{topic.title}</p>
                          <p className="mt-0.5 text-xs text-ink-muted">
                            {isDone ? 'Completed' : 'In progress'}
                            {wasRolledOver && <span className="ml-1 text-amber-600 font-medium">(Carried over)</span>}
                          </p>
                          {topic.prerequisiteTopicId && topic.prerequisiteStatus !== 'completed' && (
                            <p className="mt-1 inline-flex items-center rounded bg-amber-50 px-1.5 py-0.5 text-[10px] font-semibold text-amber-800">
                              Blocked by: {topic.prerequisiteTitle || 'Prerequisite'}
                            </p>
                          )}
                        </div>
                      )}
                    </div>
                  </div>

                  {/* Right side: ratio, percentage, progress bar & actions */}
                  <div className="flex shrink-0 items-center justify-between sm:justify-end gap-3 pt-2 sm:pt-0 border-t sm:border-t-0 border-line">
                    <div className="flex items-center gap-2">
                      <span className="text-xs font-semibold tabular-nums text-ink-muted">
                        {isDone ? '1/1' : '0/1'}
                      </span>
                      <span className="text-xs font-bold tabular-nums text-brand-700 min-w-8 text-right">
                        {isDone ? '100%' : '0%'}
                      </span>
                      <div className="h-1.5 w-16 sm:w-20 rounded-full bg-surface-sunken overflow-hidden border border-line">
                        <div
                          className={cn("h-full transition-all", isDone ? "w-full bg-emerald-500" : "w-0")}
                        />
                      </div>
                    </div>

                    <div className="flex items-center gap-1">
                      <button
                        type="button"
                        role="checkbox"
                        aria-checked={isDone}
                        aria-label={topic.title}
                        disabled={!isDone && Boolean(topic.prerequisiteTopicId && topic.prerequisiteStatus !== 'completed')}
                        title={
                          !isDone && topic.prerequisiteTopicId && topic.prerequisiteStatus !== 'completed'
                            ? `Complete "${topic.prerequisiteTitle || 'prerequisite'}" first`
                            : isDone
                            ? 'Mark as incomplete'
                            : 'Mark as completed'
                        }
                        onClick={() => handleToggleTopicStatus(topic)}
                        className={cn(
                          'shrink-0 rounded-full p-1 transition-colors disabled:cursor-not-allowed disabled:opacity-40',
                          isDone ? 'text-emerald-700 hover:text-emerald-800' : 'text-ink-subtle hover:text-brand-700'
                        )}
                      >
                        {isDone ? <CheckCircle2 aria-hidden="true" className="h-5 w-5" /> : <Circle aria-hidden="true" className="h-5 w-5" />}
                      </button>

                      {!isEditing && (
                        <>
                          {topicFilter === 'all' && activeRoadmapTopics.length > 1 && (
                            <>
                              <IconButton
                                label={`Move ${topic.title} up`}
                                size="sm"
                                disabled={idx === 0}
                                icon={<ArrowUp aria-hidden="true" className="h-3.5 w-3.5" />}
                                onClick={() => handleMoveTopic(topic.id, -1)}
                              />
                              <IconButton
                                label={`Move ${topic.title} down`}
                                size="sm"
                                disabled={idx === filteredTopics.length - 1}
                                icon={<ArrowDown aria-hidden="true" className="h-3.5 w-3.5" />}
                                onClick={() => handleMoveTopic(topic.id, 1)}
                              />
                            </>
                          )}
                          <IconButton label={`Edit topic ${topic.title}`} size="sm" icon={<Edit3 aria-hidden="true" className="h-4 w-4" />} onClick={() => startEditingTopic(topic)} />
                          <IconButton
                            label={`Delete topic ${topic.title}`}
                            size="sm"
                            variant="ghost-danger"
                            icon={<Trash2 aria-hidden="true" className="h-4 w-4" />}
                            onClick={() => handleDeleteTopic(topic.id, topic.title)}
                          />
                        </>
                      )}
                    </div>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </Card>

      {/* LEVEL 4: what have I completed / what remains */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2 lg:gap-6">
        <Card as="section" aria-labelledby="completed-title" className="space-y-3">
          <SectionHeading
            id="completed-title"
            icon={<CheckCircle2 />}
            title="What have I completed?"
            actions={
              <Badge tone="success" className="tabular-nums">
                {completedCount} done
              </Badge>
            }
          />

          {completedTopics.length === 0 ? (
            <p className="rounded-control bg-surface-sunken px-4 py-6 text-center text-sm text-ink-muted">No topics completed yet in {formatMonthShort(selectedMonth)}.</p>
          ) : (
            <ul className="space-y-2">
              {completedTopics.map(t => (
                <li key={t.id} className="flex items-center justify-between gap-3 rounded-card border border-emerald-200 bg-emerald-50/50 p-2.5 text-sm">
                  <span className="flex min-w-0 items-center gap-2">
                    <CheckCircle2 aria-hidden="true" className="h-4 w-4 shrink-0 text-emerald-700" />
                    <span className="break-words font-medium text-ink">{t.title}</span>
                  </span>
                  <span className="shrink-0 text-xs font-semibold text-emerald-800">Done</span>
                </li>
              ))}
            </ul>
          )}
        </Card>

        <Card as="section" aria-labelledby="remaining-title" className="space-y-3">
          <SectionHeading
            id="remaining-title"
            icon={<Circle />}
            title="What remains to study?"
            actions={
              <Badge tone="warning" className="tabular-nums">
                {incompleteCount} remaining
              </Badge>
            }
          />

          {incompleteTopics.length === 0 ? (
            <p className="rounded-control bg-surface-sunken px-4 py-6 text-center text-sm text-ink-muted">
              <span className="block font-semibold text-emerald-800">All targets completed!</span>
              Every topic in {formatMonthShort(selectedMonth)} is checked off.
            </p>
          ) : (
            <ul className="space-y-2">
              {incompleteTopics.map(t => (
                <li key={t.id} className="flex items-center justify-between gap-3 rounded-card border border-line bg-surface-sunken/60 p-2.5 text-sm">
                  <span className="flex min-w-0 items-center gap-2">
                    <Circle aria-hidden="true" className="h-4 w-4 shrink-0 text-amber-700" />
                    <span className="break-words font-medium text-ink">{t.title}</span>
                  </span>
                  <span className="shrink-0 text-xs font-semibold text-amber-800">Pending</span>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      {/* End-of-month rollover */}
      <Alert
        tone="info"
        title="End-of-month topic carryover rule"
        action={
          incompleteCount > 0 ? (
            <Button
              size="sm"
              loading={isRollingOver}
              leadingIcon={<RotateCw aria-hidden="true" className="h-3.5 w-3.5" />}
              onClick={handleRolloverMonth}
            >
              {isRollingOver ? 'Moving topics…' : `Roll over ${incompleteCount} unfinished to ${formatMonthShort(getNextMonthStr(selectedMonth))}`}
            </Button>
          ) : undefined
        }
      >
        When a month ends, completed topics stay archived in that month. Any unfinished topic carries forward to the next month ({formatMonthTitle(getNextMonthStr(selectedMonth))}) without duplication.
      </Alert>
    </div>
  );
};
