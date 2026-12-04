import type { Roadmap, Task, TimetableEntry } from '../types.js';
import { buildTopicLookup } from './taskRelationships.js';

export type TimetableDayItem =
  | {
      kind: 'entry';
      id: string;
      title: string;
      startTime: string;
      endTime: string;
      categoryId?: string;
      entry: TimetableEntry;
    }
  | {
      kind: 'task';
      id: string;
      title: string;
      startTime: string;
      endTime: string;
      categoryId?: string;
      task: Task;
    };

export function parseHhMm(raw?: string): number | null {
  if (!raw) return null;
  const trimmed = raw.trim();
  const match = /^(\d{2}):(\d{2})/.exec(trimmed);
  if (!match) return null;
  const h = Number(match[1]);
  const m = Number(match[2]);
  if (h < 0 || h > 23 || m < 0 || m > 59) return null;
  return h * 60 + m;
}

export function formatHhMm(totalMinutes: number): string {
  const clamped = Math.max(0, Math.min(23 * 60 + 59, Math.floor(totalMinutes)));
  const h = Math.floor(clamped / 60);
  const m = clamped % 60;
  return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`;
}

export function computeTaskEndTime(startTime: string, estimatedTimeMinutes?: number): string {
  const start = parseHhMm(startTime);
  if (start === null) return startTime;
  const duration = estimatedTimeMinutes && estimatedTimeMinutes > 0 ? estimatedTimeMinutes : 30;
  return formatHhMm(start + duration);
}

export function computeDurationMinutes(startTime: string, endTime: string): number {
  const start = parseHhMm(startTime);
  const end = parseHhMm(endTime);
  if (start === null || end === null || end <= start) return 45;
  return end - start;
}

export function getScheduledTasksForDate(
  tasks: Task[],
  dateStr: string,
  pinnedTaskIds?: Set<string>
): Task[] {
  return tasks
    .filter(t => {
      if (t.date !== dateStr) return false;
      if (parseHhMm(t.time) === null) return false;
      if (pinnedTaskIds && pinnedTaskIds.has(t.id)) return false;
      return true;
    })
    .sort((a, b) => (a.time || '').localeCompare(b.time || ''));
}

export function buildTimetableDayItems(
  entries: TimetableEntry[],
  tasks: Task[],
  dateStr: string,
  isHoliday: boolean
): TimetableDayItem[] {
  const pinnedTaskIds = new Set<string>();
  const items: TimetableDayItem[] = [];

  for (const e of entries) {
    if (!isHoliday && e.taskId) {
      pinnedTaskIds.add(e.taskId);
    }
    items.push({
      kind: 'entry',
      id: `entry-${e.id}`,
      title: e.title,
      startTime: e.startTime,
      endTime: e.endTime,
      categoryId: e.categoryId,
      entry: isHoliday ? { ...e, isHolidayEntry: true } : e,
    });
  }

  for (const t of getScheduledTasksForDate(tasks, dateStr, pinnedTaskIds)) {
    const startTime = t.time!.trim().slice(0, 5);
    items.push({
      kind: 'task',
      id: `task-${t.id}`,
      title: t.title,
      startTime,
      endTime: computeTaskEndTime(startTime, t.estimatedTimeMinutes),
      categoryId: t.categoryId,
      task: t,
    });
  }

  return items.sort((a, b) => {
    const timeCmp = a.startTime.localeCompare(b.startTime);
    if (timeCmp !== 0) return timeCmp;
    if (a.kind !== b.kind) return a.kind === 'entry' ? -1 : 1;
    return a.title.localeCompare(b.title);
  });
}

export function resolveActivityLinkSelection(
  current: { taskId: string; learningAreaId: string; roadmapTopicId: string },
  change: { taskId?: string; learningAreaId?: string; roadmapTopicId?: string },
  tasks: Task[],
  roadmaps: Roadmap[]
): { taskId: string; learningAreaId: string; roadmapTopicId: string } {
  const topicMap = buildTopicLookup(roadmaps);
  const taskMap = new Map(tasks.map(t => [t.id, t]));

  if (change.taskId !== undefined) {
    const nextTaskId = change.taskId;
    if (!nextTaskId) {
      return {
        taskId: '',
        learningAreaId: current.learningAreaId,
        roadmapTopicId: current.roadmapTopicId,
      };
    }
    const t = taskMap.get(nextTaskId);
    return {
      taskId: nextTaskId,
      learningAreaId: t?.learningAreaId || current.learningAreaId,
      roadmapTopicId: t?.roadmapTopicId || current.roadmapTopicId,
    };
  }

  if (change.roadmapTopicId !== undefined) {
    const nextTopicId = change.roadmapTopicId;
    const found = nextTopicId ? topicMap.get(nextTopicId) : undefined;
    const nextAreaId = found?.roadmap.learningAreaId || current.learningAreaId;
    let nextTaskId = current.taskId;
    if (nextTaskId) {
      const t = taskMap.get(nextTaskId);
      if (t?.roadmapTopicId && t.roadmapTopicId !== nextTopicId) {
        nextTaskId = '';
      }
      if (t?.learningAreaId && nextAreaId && t.learningAreaId !== nextAreaId) {
        nextTaskId = '';
      }
    }
    return {
      taskId: nextTaskId,
      learningAreaId: nextAreaId,
      roadmapTopicId: nextTopicId,
    };
  }

  if (change.learningAreaId !== undefined) {
    const nextAreaId = change.learningAreaId;
    let nextTopicId = current.roadmapTopicId;
    if (nextAreaId && nextTopicId) {
      const found = topicMap.get(nextTopicId);
      if (found?.roadmap.learningAreaId && found.roadmap.learningAreaId !== nextAreaId) {
        nextTopicId = '';
      }
    }
    let nextTaskId = current.taskId;
    if (nextAreaId && nextTaskId) {
      const t = taskMap.get(nextTaskId);
      if (t?.learningAreaId && t.learningAreaId !== nextAreaId) {
        nextTaskId = '';
      }
    }
    return {
      taskId: nextTaskId,
      learningAreaId: nextAreaId,
      roadmapTopicId: nextTopicId,
    };
  }

  return current;
}
