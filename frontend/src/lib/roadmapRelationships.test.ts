import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildRoadmapsByLearningArea,
  getAvailablePrerequisites,
  isTopicBlockedByPrerequisite,
  wouldCreatePrerequisiteCycle,
} from './roadmapRelationships.js';
import type { Roadmap, RoadmapTopic } from '../types.js';

function makeTopic(id: string, title: string, overrides: Partial<RoadmapTopic> = {}): RoadmapTopic {
  return {
    id,
    roadmapId: 'rm-1',
    userId: 'u1',
    title,
    month: '2026-12',
    status: 'pending',
    originalMonth: '2026-12',
    orderIndex: 0,
    ...overrides,
  };
}

test('buildRoadmapsByLearningArea groups multiple roadmaps per Learning Area and skips unlinked', () => {
  const rms: Roadmap[] = [
    { id: 'rm-1', userId: 'u1', title: 'DSA Part 1', learningAreaId: 'area-1', createdAt: '2026-12-01', topics: [] },
    { id: 'rm-2', userId: 'u1', title: 'DSA Part 2', learningAreaId: 'area-1', createdAt: '2026-12-02', topics: [] },
    { id: 'rm-3', userId: 'u1', title: 'Standalone', createdAt: '2026-12-03', topics: [] },
  ];
  const grouped = buildRoadmapsByLearningArea(rms);
  assert.equal(grouped.size, 1);
  assert.deepEqual(
    grouped.get('area-1')?.map(r => r.id),
    ['rm-1', 'rm-2']
  );
});

test('wouldCreatePrerequisiteCycle and getAvailablePrerequisites prevent self and circular dependencies', () => {
  const t1 = makeTopic('t1', 'Arrays', { status: 'completed' });
  const t2 = makeTopic('t2', 'Trees', { prerequisiteTopicId: 't1' });
  const t3 = makeTopic('t3', 'Graphs', { prerequisiteTopicId: 't2' });
  const t4 = makeTopic('t4', 'DP');
  const topics = [t1, t2, t3, t4];

  assert.equal(wouldCreatePrerequisiteCycle(topics, 't1', 't1'), true);
  assert.equal(wouldCreatePrerequisiteCycle(topics, 't1', 't2'), true);
  assert.equal(wouldCreatePrerequisiteCycle(topics, 't1', 't3'), true);
  assert.equal(wouldCreatePrerequisiteCycle(topics, 't1', 't4'), false);

  // When editing t1, neither t1, t2, nor t3 can be selected as prerequisite
  assert.deepEqual(
    getAvailablePrerequisites(topics, 't1').map(t => t.id),
    ['t4']
  );
  // When creating a new topic (no currentTopicId), all existing topics are valid prerequisites
  assert.equal(getAvailablePrerequisites(topics).length, 4);
});

test('isTopicBlockedByPrerequisite checks prerequisite completion status', () => {
  const t1 = makeTopic('t1', 'Arrays', { status: 'pending' });
  const t2 = makeTopic('t2', 'Trees', { prerequisiteTopicId: 't1', prerequisiteStatus: 'pending' });
  const byId = new Map([[t1.id, t1], [t2.id, t2]]);

  assert.equal(isTopicBlockedByPrerequisite(t2, byId), true);
  t1.status = 'completed';
  assert.equal(isTopicBlockedByPrerequisite(t2, byId), false);
  assert.equal(isTopicBlockedByPrerequisite(t1, byId), false);
});
