import test from 'node:test';
import assert from 'node:assert/strict';
import { isSameTimerTarget, switchOrStartTimer, TimerSwitchStartError } from './timerSwitch.js';
import type { ActiveTimer, TimeRecord } from '../types.js';

function makeActive(overrides: Partial<ActiveTimer> = {}): ActiveTimer {
  return {
    id: 'timer-1',
    title: 'System Design',
    plannedMinutes: 45,
    startTime: '2026-12-04T10:00:00Z',
    isPaused: false,
    accumulatedPausedSeconds: 0,
    ...overrides,
  };
}

function makeRecord(overrides: Partial<TimeRecord> = {}): TimeRecord {
  return {
    id: 'rec-1',
    userId: 'user-1',
    title: 'System Design',
    plannedMinutes: 45,
    actualMinutes: 25,
    startTime: '2026-12-04T10:00:00Z',
    endTime: '2026-12-04T10:25:00Z',
    date: '2026-12-04',
    createdAt: '2026-12-04T10:25:00Z',
    ...overrides,
  };
}

test('switchOrStartTimer starts directly when no timer is active', async () => {
  let stopCalled = false;
  const started = makeActive({ id: 'timer-task', title: 'Task A', taskId: 'task-1' });

  const res = await switchOrStartTimer(
    null,
    { title: 'Task A', taskId: 'task-1', plannedMinutes: 30 },
    {
      stopCurrentTimer: async () => {
        stopCalled = true;
        return makeRecord();
      },
      startNewTimer: async () => started,
    }
  );

  assert.equal(stopCalled, false);
  assert.equal(res.switchedFrom, null);
  assert.equal(res.stoppedRecord, null);
  assert.equal(res.active.id, 'timer-task');
});

test('switchOrStartTimer safely switches Learning -> Task -> Learning in order', async () => {
  const events: string[] = [];
  const learningTimer = makeActive({ id: 't-learn', title: 'Course', learningAreaId: 'area-1', isPaused: true });
  const taskTimer = makeActive({ id: 't-task', title: 'Fix bug', taskId: 'task-1' });
  const nextLearningTimer = makeActive({ id: 't-learn-2', title: 'Course 2', learningAreaId: 'area-2' });

  // Learning -> Task
  const res1 = await switchOrStartTimer(
    learningTimer,
    { title: 'Fix bug', taskId: 'task-1', plannedMinutes: 30 },
    {
      stopCurrentTimer: async () => {
        events.push('stop:learning');
        return makeRecord({ title: 'Course', learningAreaId: 'area-1', actualMinutes: 18 });
      },
      startNewTimer: async p => {
        events.push(`start:${p.title}`);
        return taskTimer;
      },
    }
  );
  assert.deepEqual(events, ['stop:learning', 'start:Fix bug']);
  assert.equal(res1.stoppedRecord?.actualMinutes, 18);
  assert.equal(res1.active.taskId, 'task-1');

  // Task -> Learning
  const res2 = await switchOrStartTimer(
    res1.active,
    { title: 'Course 2', learningAreaId: 'area-2', plannedMinutes: 45 },
    {
      stopCurrentTimer: async () => {
        events.push('stop:task');
        return makeRecord({ title: 'Fix bug', taskId: 'task-1', actualMinutes: 12 });
      },
      startNewTimer: async p => {
        events.push(`start:${p.title}`);
        return nextLearningTimer;
      },
    }
  );
  assert.deepEqual(events, ['stop:learning', 'start:Fix bug', 'stop:task', 'start:Course 2']);
  assert.equal(res2.stoppedRecord?.actualMinutes, 12);
  assert.equal(res2.active.learningAreaId, 'area-2');
});

test('switchOrStartTimer aborts without starting new timer if stopCurrentTimer fails', async () => {
  let startCalled = false;
  const active = makeActive({ id: 't-learn', learningAreaId: 'area-1' });

  await assert.rejects(
    () =>
      switchOrStartTimer(
        active,
        { title: 'Task B', taskId: 'task-2', plannedMinutes: 30 },
        {
          stopCurrentTimer: async () => {
            throw new Error('Network error during stop');
          },
          startNewTimer: async () => {
            startCalled = true;
            return makeActive();
          },
        }
      ),
    /Network error during stop/
  );
  assert.equal(startCalled, false);
});

test('switchOrStartTimer throws TimerSwitchStartError with stoppedRecord if start fails after stop', async () => {
  const active = makeActive({ id: 't-learn', learningAreaId: 'area-1' });
  const saved = makeRecord({ id: 'rec-saved', actualMinutes: 22 });

  let caught: unknown;
  try {
    await switchOrStartTimer(
      active,
      { title: 'Task C', taskId: 'task-3', plannedMinutes: 30 },
      {
        stopCurrentTimer: async () => saved,
        startNewTimer: async () => {
          throw new Error('Start rejected');
        },
      }
    );
  } catch (err) {
    caught = err;
  }

  assert.ok(caught instanceof TimerSwitchStartError);
  assert.equal(caught.stoppedRecord.id, 'rec-saved');
  assert.equal(caught.stoppedRecord.actualMinutes, 22);
});

test('isSameTimerTarget detects same task/learning/timetable vs different work', () => {
  const activeTask = makeActive({ taskId: 'task-jsbs', title: 'Jsbs' });
  assert.equal(isSameTimerTarget(activeTask, { title: 'Jsbs', taskId: 'task-jsbs', plannedMinutes: 30 }), true);
  assert.equal(isSameTimerTarget(activeTask, { title: 'Other', taskId: 'task-2', plannedMinutes: 30 }), false);
  assert.equal(isSameTimerTarget(activeTask, { title: 'Course', learningAreaId: 'area-1', plannedMinutes: 45 }), false);

  const activeLearning = makeActive({ learningAreaId: 'area-1', title: 'DSA' });
  assert.equal(isSameTimerTarget(activeLearning, { title: 'DSA', learningAreaId: 'area-1', plannedMinutes: 45 }), true);
  assert.equal(isSameTimerTarget(activeLearning, { title: 'Jsbs', taskId: 'task-jsbs', plannedMinutes: 30 }), false);

  assert.equal(isSameTimerTarget(null, { title: 'Jsbs', taskId: 'task-jsbs', plannedMinutes: 30 }), false);
});

test('isSameTimerTarget detects roadmapTopicId and preserves target precedence', () => {
  const activeTopic = makeActive({
    roadmapTopicId: 'topic-1',
    learningAreaId: 'area-1',
    title: 'Trees',
  });
  // Same roadmap topic -> same target
  assert.equal(
    isSameTimerTarget(activeTopic, { title: 'Trees', roadmapTopicId: 'topic-1', learningAreaId: 'area-1', plannedMinutes: 45 }),
    true
  );
  // Different roadmap topic under same learning area -> switch
  assert.equal(
    isSameTimerTarget(activeTopic, { title: 'Graphs', roadmapTopicId: 'topic-2', learningAreaId: 'area-1', plannedMinutes: 45 }),
    false
  );
  // Switching from LearningArea to a specific RoadmapTopic -> switch
  const activeArea = makeActive({ learningAreaId: 'area-1', title: 'DSA' });
  assert.equal(
    isSameTimerTarget(activeArea, { title: 'Trees', roadmapTopicId: 'topic-1', learningAreaId: 'area-1', plannedMinutes: 45 }),
    false
  );
  // Switching from Task (with inherited learningAreaId) to LearningArea -> switch
  const activeTaskWithArea = makeActive({ taskId: 'task-1', learningAreaId: 'area-1', title: 'Task 1' });
  assert.equal(
    isSameTimerTarget(activeTaskWithArea, { title: 'DSA', learningAreaId: 'area-1', plannedMinutes: 45 }),
    false
  );
});
