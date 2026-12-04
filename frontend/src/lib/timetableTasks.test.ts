import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildTimetableDayItems,
  computeDurationMinutes,
  computeTaskEndTime,
  getScheduledTasksForDate,
  resolveActivityLinkSelection,
} from './timetableTasks.js';
import type { Roadmap, Task, TimetableEntry } from '../types.js';

function makeTask(overrides: Partial<Task> = {}): Task {
  return {
    id: 'task-1',
    userId: 'u1',
    title: 'Solve Trees',
    date: '2026-12-05',
    time: '10:00',
    priority: 'medium',
    estimatedTimeMinutes: 45,
    status: 'pending',
    createdAt: '2026-12-01T00:00:00Z',
    ...overrides,
  };
}

function makeEntry(overrides: Partial<TimetableEntry> = {}): TimetableEntry {
  return {
    id: 'entry-1',
    dayOfWeek: 6,
    date: '2026-12-05',
    title: 'Morning Study',
    startTime: '09:00',
    endTime: '10:00',
    isOverride: true,
    ...overrides,
  };
}

test('computeTaskEndTime and computeDurationMinutes handle normal and clamped times', () => {
  assert.equal(computeTaskEndTime('10:00', 45), '10:45');
  assert.equal(computeTaskEndTime('23:30', 60), '23:59');
  assert.equal(computeDurationMinutes('09:00', '10:30'), 90);
  assert.equal(computeDurationMinutes('10:00', '09:00'), 45);
});

test('getScheduledTasksForDate ignores unscheduled tasks and deduplicates pinned tasks', () => {
  const scheduled = makeTask({ id: 't-sched', time: '14:00' });
  const unscheduled = makeTask({ id: 't-unsched', time: undefined });
  const otherDate = makeTask({ id: 't-other', date: '2026-12-06', time: '14:00' });
  const pinned = makeTask({ id: 't-pinned', time: '09:00' });

  const result = getScheduledTasksForDate(
    [scheduled, unscheduled, otherDate, pinned],
    '2026-12-05',
    new Set(['t-pinned'])
  );
  assert.deepEqual(
    result.map(t => t.id),
    ['t-sched']
  );
});

test('buildTimetableDayItems merges entries and scheduled tasks chronologically without duplicating pinned tasks', () => {
  const pinnedEntry = makeEntry({ id: 'e1', startTime: '09:00', endTime: '10:00', taskId: 't-pinned' });
  const pinnedTask = makeTask({ id: 't-pinned', title: 'Pinned Task', time: '09:00' });
  const standaloneTask = makeTask({ id: 't-free', title: 'Standalone Task', time: '11:00', estimatedTimeMinutes: 30 });

  const items = buildTimetableDayItems([pinnedEntry], [pinnedTask, standaloneTask], '2026-12-05', false);
  assert.equal(items.length, 2);
  assert.equal(items[0].kind, 'entry');
  assert.equal(items[0].id, 'entry-e1');
  assert.equal(items[1].kind, 'task');
  assert.equal(items[1].id, 'task-t-free');
  assert.equal(items[1].endTime, '11:30');
});

test('buildTimetableDayItems marks holiday entries with isHolidayEntry=true while keeping scheduled tasks', () => {
  const holidayEntry = makeEntry({ id: 'h1', title: 'Holiday Brunch', startTime: '10:00', endTime: '11:00', taskId: 't1' });
  const scheduledTask = makeTask({ id: 't1', title: 'Review Notes', time: '12:00' });

  const items = buildTimetableDayItems([holidayEntry], [scheduledTask], '2026-12-05', true);
  assert.equal(items.length, 2);
  assert.equal(items[0].kind, 'entry');
  if (items[0].kind === 'entry') {
    assert.equal(items[0].entry.isHolidayEntry, true);
  }
  assert.equal(items[1].kind, 'task');
});

test('resolveActivityLinkSelection inherits task links and prevents contradictions', () => {
  const tasks: Task[] = [
    makeTask({ id: 't1', learningAreaId: 'area-1', roadmapTopicId: 'topic-1' }),
  ];
  const roadmaps: Roadmap[] = [
    {
      id: 'rm-1',
      userId: 'u1',
      title: 'DSA',
      learningAreaId: 'area-1',
      createdAt: '2026-12-01',
      topics: [
        {
          id: 'topic-1',
          roadmapId: 'rm-1',
          userId: 'u1',
          title: 'Trees',
          month: '2026-12',
          status: 'pending',
          originalMonth: '2026-12',
          orderIndex: 0,
        },
      ],
    },
  ];

  const linked = resolveActivityLinkSelection(
    { taskId: '', learningAreaId: '', roadmapTopicId: '' },
    { taskId: 't1' },
    tasks,
    roadmaps
  );
  assert.deepEqual(linked, { taskId: 't1', learningAreaId: 'area-1', roadmapTopicId: 'topic-1' });

  // Changing learningAreaId to area-2 clears incompatible taskId and roadmapTopicId
  const cleared = resolveActivityLinkSelection(linked, { learningAreaId: 'area-2' }, tasks, roadmaps);
  assert.deepEqual(cleared, { taskId: '', learningAreaId: 'area-2', roadmapTopicId: '' });
});
