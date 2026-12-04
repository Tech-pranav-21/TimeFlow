import type { LearningArea, Roadmap, RoadmapTopic, Task } from '../types.js';

export interface TopicWithRoadmap {
  topic: RoadmapTopic;
  roadmap: Roadmap;
}

export interface RelatedTaskStats {
  total: number;
  completed: number;
  pending: number;
  inProgress: number;
  incomplete: number;
  upcoming: number;
  ratioLabel: string;
}

export function buildTopicLookup(roadmaps: Roadmap[]): Map<string, TopicWithRoadmap> {
  const map = new Map<string, TopicWithRoadmap>();
  for (const roadmap of roadmaps) {
    for (const topic of roadmap.topics || []) {
      map.set(topic.id, { topic, roadmap });
    }
  }
  return map;
}

export function buildLearningAreaLookup(areas: LearningArea[]): Map<string, LearningArea> {
  return new Map(areas.map(a => [a.id, a]));
}

export function filterRoadmapsForLearningArea(
  roadmaps: Roadmap[],
  learningAreaId?: string
): Roadmap[] {
  if (!learningAreaId) return roadmaps;
  return roadmaps.filter(r => !r.learningAreaId || r.learningAreaId === learningAreaId);
}

/**
 * Resolves interactive Learning Area / Roadmap Topic selection in Task forms:
 * - Selecting a topic whose roadmap belongs to a Learning Area automatically inherits that Learning Area.
 * - Switching to a different Learning Area clears an incompatible Roadmap Topic so contradictory pairs cannot be submitted.
 */
export function resolveTaskLinkSelection(
  current: { learningAreaId: string; roadmapTopicId: string },
  change: { learningAreaId?: string; roadmapTopicId?: string },
  roadmaps: Roadmap[]
): { learningAreaId: string; roadmapTopicId: string } {
  const topicMap = buildTopicLookup(roadmaps);

  if (change.roadmapTopicId !== undefined) {
    const nextTopicId = change.roadmapTopicId;
    if (!nextTopicId) {
      return { learningAreaId: current.learningAreaId, roadmapTopicId: '' };
    }
    const found = topicMap.get(nextTopicId);
    const inheritedAreaId = found?.roadmap.learningAreaId;
    return {
      learningAreaId: inheritedAreaId || current.learningAreaId,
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
    return {
      learningAreaId: nextAreaId,
      roadmapTopicId: nextTopicId,
    };
  }

  return current;
}

export function hasContradictoryTaskLinks(
  learningAreaId: string | undefined,
  roadmapTopicId: string | undefined,
  roadmaps: Roadmap[]
): boolean {
  if (!learningAreaId || !roadmapTopicId) return false;
  const found = buildTopicLookup(roadmaps).get(roadmapTopicId);
  if (!found?.roadmap.learningAreaId) return false;
  return found.roadmap.learningAreaId !== learningAreaId;
}

export function computeRelatedTaskStats(
  tasks: Task[],
  todayStr?: string
): RelatedTaskStats {
  const total = tasks.length;
  const completed = tasks.filter(t => t.status === 'completed').length;
  const inProgress = tasks.filter(t => t.status === 'in_progress').length;
  const pending = tasks.filter(t => t.status === 'pending').length;
  const incomplete = total - completed;
  const upcoming = todayStr
    ? tasks.filter(t => t.status !== 'completed' && t.date >= todayStr).length
    : incomplete;

  return {
    total,
    completed,
    pending,
    inProgress,
    incomplete,
    upcoming,
    ratioLabel: `${completed}/${total}`,
  };
}
