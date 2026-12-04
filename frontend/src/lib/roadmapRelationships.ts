import type { Roadmap, RoadmapTopic } from '../types.js';

export function buildRoadmapsByLearningArea(roadmaps: Roadmap[]): Map<string, Roadmap[]> {
  const map = new Map<string, Roadmap[]>();
  for (const rm of roadmaps) {
    if (!rm.learningAreaId) continue;
    const list = map.get(rm.learningAreaId);
    if (list) list.push(rm);
    else map.set(rm.learningAreaId, [rm]);
  }
  return map;
}

export function wouldCreatePrerequisiteCycle(
  topics: RoadmapTopic[],
  topicId: string | undefined,
  candidatePrereqId: string | undefined
): boolean {
  if (!topicId || !candidatePrereqId) return false;
  if (topicId === candidatePrereqId) return true;

  const byId = new Map(topics.map(t => [t.id, t]));
  const visited = new Set<string>();
  let cursor: string | undefined = candidatePrereqId;
  while (cursor) {
    if (cursor === topicId) return true;
    if (!visited.add(cursor)) return true;
    cursor = byId.get(cursor)?.prerequisiteTopicId;
  }
  return false;
}

export function getAvailablePrerequisites(
  topics: RoadmapTopic[],
  currentTopicId?: string
): RoadmapTopic[] {
  return topics.filter(t => {
    if (currentTopicId && t.id === currentTopicId) return false;
    return !wouldCreatePrerequisiteCycle(topics, currentTopicId, t.id);
  });
}

export function isTopicBlockedByPrerequisite(
  topic: RoadmapTopic,
  topicsById?: Map<string, RoadmapTopic>
): boolean {
  if (!topic.prerequisiteTopicId) return false;
  const prereq = topicsById?.get(topic.prerequisiteTopicId);
  const status = prereq?.status ?? topic.prerequisiteStatus;
  return status !== 'completed';
}
