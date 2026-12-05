import React, { useState, useEffect, useMemo } from 'react';
import { CheckSquare, Milestone, GraduationCap, Play, Search } from 'lucide-react';
import { api } from '../../api.js';
import type { LearningArea, Roadmap, Task, TimetableEntry } from '../../types.js';
import { Button, Dialog } from '../ui/index.js';

type ActivityKind = 'task' | 'roadmap' | 'learning';

interface ScheduleLinkedActivityModalProps {
  isOpen: boolean;
  entry: TimetableEntry | null;
  tasks?: Task[];
  timerBusy?: boolean;
  onClose: () => void;
  onStartActivityTimer: (payload: {
    title: string;
    timetableEntryId: string;
    taskId?: string;
    roadmapTopicId?: string;
    learningAreaId?: string;
    categoryId?: string;
    plannedMinutes?: number;
  }) => Promise<void> | void;
}

export const ScheduleLinkedActivityModal: React.FC<ScheduleLinkedActivityModalProps> = ({
  isOpen,
  entry,
  tasks,
  timerBusy = false,
  onClose,
  onStartActivityTimer,
}) => {
  const [kind, setKind] = useState<ActivityKind>('task');
  const [query, setQuery] = useState('');
  const [roadmaps, setRoadmaps] = useState<Roadmap[]>([]);
  const [learningAreas, setLearningAreas] = useState<LearningArea[]>([]);
  const [fetchedTasks, setFetchedTasks] = useState<Task[]>([]);
  const [loadingModules, setLoadingModules] = useState(false);

  useEffect(() => {
    if (!isOpen) return;
    setQuery('');
    let active = true;
    setLoadingModules(true);
    Promise.all([
      api.getRoadmaps().catch(() => [] as Roadmap[]),
      api.getLearningAreas().catch(() => [] as LearningArea[]),
      tasks === undefined ? api.getTasks().catch(() => [] as Task[]) : Promise.resolve(null),
    ])
      .then(([rm, la, t]) => {
        if (!active) return;
        setRoadmaps(rm);
        setLearningAreas(la);
        if (t !== null) {
          setFetchedTasks(t);
        }
      })
      .finally(() => {
        if (active) setLoadingModules(false);
      });
    return () => {
      active = false;
    };
  }, [isOpen, tasks]);

  const effectiveTasks = tasks ?? fetchedTasks;

  const filteredTasks = useMemo(() => {
    const q = query.trim().toLowerCase();
    return effectiveTasks
      .filter(t => t.status !== 'completed')
      .filter(t => !q || t.title.toLowerCase().includes(q));
  }, [effectiveTasks, query]);

  const filteredTopics = useMemo(() => {
    const q = query.trim().toLowerCase();
    const list: Array<{
      id: string;
      title: string;
      roadmapTitle: string;
      learningAreaId?: string;
      estimatedMinutes: number;
    }> = [];
    for (const rm of roadmaps) {
      for (const topic of rm.topics || []) {
        if (topic.status === 'completed') continue;
        if (!q || topic.title.toLowerCase().includes(q) || rm.title.toLowerCase().includes(q)) {
          list.push({
            id: topic.id,
            title: topic.title,
            roadmapTitle: rm.title,
            learningAreaId: rm.learningAreaId,
            estimatedMinutes: Math.max(15, Math.round((topic.estimatedHours || 0.5) * 60)),
          });
        }
      }
    }
    return list;
  }, [roadmaps, query]);

  const filteredLearning = useMemo(() => {
    const q = query.trim().toLowerCase();
    return learningAreas
      .filter(la => la.status !== 'completed')
      .filter(la => !q || la.title.toLowerCase().includes(q));
  }, [learningAreas, query]);

  if (!isOpen || !entry) return null;

  return (
    <Dialog
      open={isOpen}
      onClose={onClose}
      title={`Start activity during "${entry.title}"`}
      description={`Start a Task, Roadmap topic, or Learning session using Global Timer linked to ${entry.startTime} – ${entry.endTime}.`}
      size="md"
    >
      <div className="space-y-4">
        <div className="flex flex-wrap gap-1.5" role="tablist" aria-label="Activity type">
          {(
            [
              { id: 'task', label: 'Tasks', Icon: CheckSquare },
              { id: 'roadmap', label: 'Roadmap', Icon: Milestone },
              { id: 'learning', label: 'Learning', Icon: GraduationCap },
            ] as const
          ).map(tab => {
            const Icon = tab.Icon;
            const active = kind === tab.id;
            return (
              <button
                key={tab.id}
                type="button"
                role="tab"
                aria-selected={active}
                onClick={() => setKind(tab.id)}
                className={
                  active
                    ? 'inline-flex items-center gap-1.5 rounded-control border border-brand-300 bg-brand-50 px-3 py-1.5 text-xs font-semibold text-brand-700'
                    : 'inline-flex items-center gap-1.5 rounded-control border border-line bg-surface-sunken/60 px-3 py-1.5 text-xs font-medium text-ink-muted hover:text-ink'
                }
              >
                <Icon className="h-3.5 w-3.5" aria-hidden="true" />
                <span>{tab.label}</span>
              </button>
            );
          })}
        </div>

        <div className="relative">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-subtle" />
          <input
            type="search"
            value={query}
            onChange={e => setQuery(e.target.value)}
            placeholder={`Search ${kind === 'task' ? 'tasks' : kind === 'roadmap' ? 'roadmap topics' : 'learning areas'}…`}
            className="w-full rounded-control border border-line bg-surface pl-9 pr-3 py-2 text-sm text-ink placeholder:text-ink-subtle focus:border-brand-500 focus:outline-none"
          />
        </div>

        <div className="max-h-72 space-y-2 overflow-y-auto pr-1">
          {kind === 'task' &&
            (filteredTasks.length === 0 ? (
              <p className="rounded-control bg-surface-sunken p-4 text-center text-sm text-ink-muted">
                No active tasks match.
              </p>
            ) : (
              filteredTasks.map(task => (
                <div
                  key={task.id}
                  className="flex items-center justify-between gap-3 rounded-card border border-line bg-surface p-3"
                >
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-ink">{task.title}</p>
                    <p className="text-xs text-ink-muted">
                      {task.date} · {task.estimatedTimeMinutes || 30}m est.
                    </p>
                  </div>
                  <Button
                    size="sm"
                    variant="subtle"
                    disabled={timerBusy}
                    leadingIcon={<Play className="h-3.5 w-3.5 fill-current" />}
                    onClick={async () => {
                      await onStartActivityTimer({
                        title: task.title,
                        timetableEntryId: entry.id,
                        taskId: task.id,
                        learningAreaId: task.learningAreaId,
                        roadmapTopicId: task.roadmapTopicId,
                        categoryId: task.categoryId ?? entry.categoryId,
                        plannedMinutes: task.estimatedTimeMinutes || 30,
                      });
                      onClose();
                    }}
                  >
                    Start timer
                  </Button>
                </div>
              ))
            ))}

          {kind === 'roadmap' &&
            (loadingModules ? (
              <p className="p-4 text-center text-sm text-ink-muted">Loading roadmap topics…</p>
            ) : filteredTopics.length === 0 ? (
              <p className="rounded-control bg-surface-sunken p-4 text-center text-sm text-ink-muted">
                No active roadmap topics match.
              </p>
            ) : (
              filteredTopics.map(topic => (
                <div
                  key={topic.id}
                  className="flex items-center justify-between gap-3 rounded-card border border-line bg-surface p-3"
                >
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-ink">{topic.title}</p>
                    <p className="truncate text-xs text-ink-muted">{topic.roadmapTitle}</p>
                  </div>
                  <Button
                    size="sm"
                    variant="subtle"
                    disabled={timerBusy}
                    leadingIcon={<Play className="h-3.5 w-3.5 fill-current" />}
                    onClick={async () => {
                      await onStartActivityTimer({
                        title: topic.title,
                        timetableEntryId: entry.id,
                        roadmapTopicId: topic.id,
                        learningAreaId: topic.learningAreaId,
                        categoryId: entry.categoryId,
                        plannedMinutes: topic.estimatedMinutes,
                      });
                      onClose();
                    }}
                  >
                    Start timer
                  </Button>
                </div>
              ))
            ))}

          {kind === 'learning' &&
            (loadingModules ? (
              <p className="p-4 text-center text-sm text-ink-muted">Loading learning areas…</p>
            ) : filteredLearning.length === 0 ? (
              <p className="rounded-control bg-surface-sunken p-4 text-center text-sm text-ink-muted">
                No active learning areas match.
              </p>
            ) : (
              filteredLearning.map(area => (
                <div
                  key={area.id}
                  className="flex items-center justify-between gap-3 rounded-card border border-line bg-surface p-3"
                >
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-ink">{area.title}</p>
                    <p className="text-xs text-ink-muted capitalize">{area.type}</p>
                  </div>
                  <Button
                    size="sm"
                    variant="subtle"
                    disabled={timerBusy}
                    leadingIcon={<Play className="h-3.5 w-3.5 fill-current" />}
                    onClick={async () => {
                      await onStartActivityTimer({
                        title: area.title,
                        timetableEntryId: entry.id,
                        learningAreaId: area.id,
                        categoryId: area.categoryId ?? entry.categoryId,
                        plannedMinutes: 30,
                      });
                      onClose();
                    }}
                  >
                    Start timer
                  </Button>
                </div>
              ))
            ))}
        </div>
      </div>
    </Dialog>
  );
};
