import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildLearningAreaLookup,
  buildTopicLookup,
  computeRelatedTaskStats,
  filterRoadmapsForLearningArea,
  hasContradictoryTaskLinks,
  resolveTaskLinkSelection,
} from './taskRelationships.js';
import type { LearningArea, Roadmap, Task } from '../types.js';

const area1: LearningArea = {
  id: 'area-1',
  userId: 'u1',
  title: 'DSA Mastery',
  status: 'active',
  type: 'course',
  progressPercentage: 40,
  createdAt: '2026-12-01T00:00:00Z',
};

const area2: LearningArea = {
  id: 'area-2',
  userId: 'u1',
  title: 'System Design',
  status: 'active',
  type: 'book',
  progressPercentage: 20,
  createdAt: '2026-12-01T00:00:00Z',
};

const roadmap1: Roadmap = {
  id: 'rm-1',
  userId: 'u1',
  title: 'December DSA',
  learningAreaId: 'area-1',
  month: '2026-12',
  createdAt: '2026-12-01T00:00:00Z',
  topics: [
    {
      id: 'topic-1',
      roadmapId: 'rm-1',
      userId: 'u1',
      title: 'Binary Trees',
      month: '2026-12',
      status: 'pending',
      originalMonth: '2026-12',
      orderIndex: 0,
    },
  ],
};

const roadmapUnlinked: Roadmap = {
  id: 'rm-2',
  userId: 'u1',
  title: 'General Prep',
  month: '2026-12',
  createdAt: '2026-12-01T00:00:00Z',
  topics: [
    {
      id: 'topic-2',
      roadmapId: 'rm-2',
      userId: 'u1',
      title: 'Mock Interviews',
      month: '2026-12',
      status: 'pending',
      originalMonth: '2026-12',
      orderIndex: 0,
    },
  ],
};

const roadmaps = [roadmap1, roadmapUnlinked];

test('resolveTaskLinkSelection inherits learningAreaId from selected roadmap topic', () => {
  const next = resolveTaskLinkSelection(
    { learningAreaId: '', roadmapTopicId: '' },
    { roadmapTopicId: 'topic-1' },
    roadmaps
  );
  assert.deepEqual(next, { learningAreaId: 'area-1', roadmapTopicId: 'topic-1' });
});

test('resolveTaskLinkSelection clears incompatible roadmapTopicId when learningAreaId changes', () => {
  const next = resolveTaskLinkSelection(
    { learningAreaId: 'area-1', roadmapTopicId: 'topic-1' },
    { learningAreaId: 'area-2' },
    roadmaps
  );
  assert.deepEqual(next, { learningAreaId: 'area-2', roadmapTopicId: '' });
});

test('resolveTaskLinkSelection keeps unlinked roadmap topic when learningAreaId changes', () => {
  const next = resolveTaskLinkSelection(
    { learningAreaId: '', roadmapTopicId: 'topic-2' },
    { learningAreaId: 'area-2' },
    roadmaps
  );
  assert.deepEqual(next, { learningAreaId: 'area-2', roadmapTopicId: 'topic-2' });
});

test('hasContradictoryTaskLinks detects mismatch between learningAreaId and topic roadmap area', () => {
  assert.equal(hasContradictoryTaskLinks('area-2', 'topic-1', roadmaps), true);
  assert.equal(hasContradictoryTaskLinks('area-1', 'topic-1', roadmaps), false);
  assert.equal(hasContradictoryTaskLinks('area-2', 'topic-2', roadmaps), false);
  assert.equal(hasContradictoryTaskLinks(undefined, 'topic-1', roadmaps), false);
});

test('filterRoadmapsForLearningArea includes matching and unlinked roadmaps', () => {
  assert.deepEqual(
    filterRoadmapsForLearningArea(roadmaps, 'area-1').map(r => r.id),
    ['rm-1', 'rm-2']
  );
  assert.deepEqual(
    filterRoadmapsForLearningArea(roadmaps, 'area-2').map(r => r.id),
    ['rm-2']
  );
});

test('buildTopicLookup and buildLearningAreaLookup index entities cleanly', () => {
  const topicMap = buildTopicLookup(roadmaps);
  assert.equal(topicMap.get('topic-1')?.roadmap.title, 'December DSA');
  assert.equal(topicMap.get('topic-2')?.topic.title, 'Mock Interviews');

  const areaMap = buildLearningAreaLookup([area1, area2]);
  assert.equal(areaMap.get('area-1')?.title, 'DSA Mastery');
});

test('computeRelatedTaskStats counts total, completed, pending, inProgress, and upcoming tasks', () => {
  const sampleTasks: Task[] = [
    {
      id: 't1',
      userId: 'u1',
      title: 'Done task',
      date: '2026-12-03',
      priority: 'medium',
      estimatedTimeMinutes: 30,
      status: 'completed',
      createdAt: '2026-12-01T00:00:00Z',
    },
    {
      id: 't2',
      userId: 'u1',
      title: 'Pending past',
      date: '2026-12-03',
      priority: 'high',
      estimatedTimeMinutes: 45,
      status: 'pending',
      createdAt: '2026-12-01T00:00:00Z',
    },
    {
      id: 't3',
      userId: 'u1',
      title: 'In progress today',
      date: '2026-12-04',
      priority: 'urgent',
      estimatedTimeMinutes: 60,
      status: 'in_progress',
      createdAt: '2026-12-01T00:00:00Z',
    },
    {
      id: 't4',
      userId: 'u1',
      title: 'Upcoming pending',
      date: '2026-12-06',
      priority: 'low',
      estimatedTimeMinutes: 20,
      status: 'pending',
      createdAt: '2026-12-01T00:00:00Z',
    },
  ];

  const stats = computeRelatedTaskStats(sampleTasks, '2026-12-04');
  assert.equal(stats.total, 4);
  assert.equal(stats.completed, 1);
  assert.equal(stats.pending, 2);
  assert.equal(stats.inProgress, 1);
  assert.equal(stats.incomplete, 3);
  assert.equal(stats.upcoming, 2);
  assert.equal(stats.ratioLabel, '1/4');
});
