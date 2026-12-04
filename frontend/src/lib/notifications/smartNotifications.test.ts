import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { LearningArea, NotificationPreference, RoadmapTopic, Task, TimeRecord, TimetableEntry } from '../../types.js';
import type { StorageLike } from '../timerState.js';
import { ALL_NOTIFICATION_FILTER_OPTIONS, NOTIFICATION_CATEGORIES } from './notificationCategories.js';
import {
  DEFAULT_EXTENDED_SETTINGS,
  isWithinQuietHours,
  loadExtendedNotificationSettings,
  mergeNotificationPreferences,
  saveExtendedNotificationSettings,
  type FullNotificationPreference,
} from './notificationSettings.js';
import { generateSmartNotifications } from './notificationGenerator.js';
import {
  dismissSmartNotification,
  loadSmartNotificationState,
  saveSmartNotificationState,
  scheduleAndDeduplicateNotifications,
  snoozeSmartNotification,
} from './notificationScheduler.js';
import { buildSafeDeliveryBody, channelForCategory } from './notificationDelivery.js';

function makeMemoryStorage(): StorageLike {
  const map = new Map<string, string>();
  return {
    getItem: (k) => map.get(k) ?? null,
    setItem: (k, v) => {
      map.set(k, v);
    },
    removeItem: (k) => {
      map.delete(k);
    },
  };
}

function makeBasePref(overrides: Partial<FullNotificationPreference> = {}): FullNotificationPreference {
  const server: NotificationPreference = {
    userId: 'user-1',
    inAppEnabled: true,
    emailEnabled: true,
    pushEnabled: false,
    taskReminders: true,
    deadlineReminders: true,
    overdueReminders: true,
    timetableReminders: true,
    roadmapReminders: true,
    dailyDigestEnabled: true,
    dailyDigestTime: '09:00',
    customRemindersEnabled: true,
    reminderLeadTimeMinutes: 15,
    timezone: 'UTC',
    updatedAt: '2026-12-04T00:00:00Z',
  };
  return {
    ...mergeNotificationPreferences(server, DEFAULT_EXTENDED_SETTINGS),
    ...overrides,
  };
}

describe('Smart Notification System', () => {
  it('defines all 8 required notification categories plus filter options', () => {
    const ids = NOTIFICATION_CATEGORIES.map(c => c.id);
    assert.deepEqual(ids, ['TASK', 'TIMETABLE', 'TRACKING', 'ROADMAP', 'LEARNING', 'DAILY', 'SYSTEM', 'AI']);
    assert.ok(ALL_NOTIFICATION_FILTER_OPTIONS.some(f => f.id === 'ALL'));
  });

  it('NotificationCenter uses responsive mobile layout classes without horizontal overflow', () => {
    const src = readFileSync(resolve(process.cwd(), 'src/components/notifications/NotificationCenter.tsx'), 'utf8');
    assert.match(src, /pl-0 sm:w-auto sm:pl-10/);
    assert.match(src, /w-full max-w-full flex-col overflow-x-hidden/);
    assert.match(src, /overflow-x-auto/);
    assert.match(src, /No notifications/);
  });

  describe('Timetable Smart Reminders & Escalation', () => {
    const javaEntry: TimetableEntry = {
      id: 'tt-1',
      dayOfWeek: 5,
      date: '2026-12-04',
      title: 'Java Practice',
      startTime: '18:00',
      endTime: '19:00',
    };

    it('generates 5:45 PM upcoming, 6:00 PM starting, 6:10 PM missed-start, and post-end reminders', () => {
      const pref = makeBasePref({ reminderTimings: [0, 15], escalationEnabled: true });
      const baseInput = {
        userId: 'user-1',
        preferences: pref,
        tasks: [],
        timetableEntries: [javaEntry],
        roadmapTopics: [],
        learningAreas: [],
        timeRecords: [],
        activeTimer: null,
      };

      // 5:45 PM (17:45 UTC) -> Upcoming
      const upcoming = generateSmartNotifications({ ...baseInput, now: new Date('2026-12-04T17:45:00Z') });
      assert.equal(upcoming.length, 1);
      assert.match(upcoming[0].title, /Upcoming: Java Practice/);
      assert.deepEqual(upcoming[0].actions?.map(a => a.id), ['start_now', 'remind_later', 'dismiss']);

      // 6:00 PM (18:00 UTC) -> Activity Starting
      const starting = generateSmartNotifications({ ...baseInput, now: new Date('2026-12-04T18:00:00Z') });
      assert.equal(starting.length, 1);
      assert.match(starting[0].title, /Activity Starting: Java Practice/);

      // 6:10 PM (18:10 UTC) -> Missed Start
      const missed = generateSmartNotifications({ ...baseInput, now: new Date('2026-12-04T18:10:00Z') });
      assert.equal(missed.length, 1);
      assert.match(missed[0].title, /Missed Start: Java Practice/);

      // 7:05 PM (19:05 UTC) -> Post-end completion check
      const postEnd = generateSmartNotifications({ ...baseInput, now: new Date('2026-12-04T19:05:00Z') });
      assert.equal(postEnd.length, 1);
      assert.match(postEnd[0].title, /Session Ended: Java Practice/);
    });

    it('supports multiple scheduled activities and respects escalationEnabled = false', () => {
      const pref = makeBasePref({ reminderTimings: [0, 15], escalationEnabled: false });
      const entries: TimetableEntry[] = [
        javaEntry,
        { id: 'tt-2', dayOfWeek: 5, date: '2026-12-04', title: 'System Design', startTime: '18:00', endTime: '19:00' },
      ];

      // At 18:00 both fire
      const starting = generateSmartNotifications({
        userId: 'user-1',
        now: new Date('2026-12-04T18:00:00Z'),
        preferences: pref,
        tasks: [],
        timetableEntries: entries,
        roadmapTopics: [],
        learningAreas: [],
        timeRecords: [],
        activeTimer: null,
      });
      assert.equal(starting.length, 2);

      // At 18:10 missed-start does NOT fire when escalationEnabled is false
      const missed = generateSmartNotifications({
        userId: 'user-1',
        now: new Date('2026-12-04T18:10:00Z'),
        preferences: pref,
        tasks: [],
        timetableEntries: entries,
        roadmapTopics: [],
        learningAreas: [],
        timeRecords: [],
        activeTimer: null,
      });
      assert.equal(missed.length, 0);
    });

    it('skips completed/tracked or deleted/cancelled activities', () => {
      const pref = makeBasePref({ reminderTimings: [0, 15] });
      const completedRecord: TimeRecord = {
        id: 'rec-1',
        userId: 'user-1',
        title: 'Java Practice',
        timetableEntryId: 'tt-1',
        plannedMinutes: 60,
        actualMinutes: 60,
        startTime: '2026-12-04T18:00:00Z',
        endTime: '2026-12-04T19:00:00Z',
        date: '2026-12-04',
        createdAt: '2026-12-04T19:00:00Z',
      };

      const withCompleted = generateSmartNotifications({
        userId: 'user-1',
        now: new Date('2026-12-04T18:00:00Z'),
        preferences: pref,
        tasks: [],
        timetableEntries: [javaEntry],
        roadmapTopics: [],
        learningAreas: [],
        timeRecords: [completedRecord],
        activeTimer: null,
      });
      assert.equal(withCompleted.length, 0);

      // Deleted/cancelled activity (absent from entries)
      const withDeleted = generateSmartNotifications({
        userId: 'user-1',
        now: new Date('2026-12-04T18:00:00Z'),
        preferences: pref,
        tasks: [],
        timetableEntries: [],
        roadmapTopics: [],
        learningAreas: [],
        timeRecords: [],
        activeTimer: null,
      });
      assert.equal(withDeleted.length, 0);
    });

    it('prevents duplicates, handles snooze, and stops escalation on dismiss', () => {
      const pref = makeBasePref({ reminderTimings: [0, 15] });
      const now = new Date('2026-12-04T18:00:00Z');
      const generated = generateSmartNotifications({
        userId: 'user-1',
        now,
        preferences: pref,
        tasks: [],
        timetableEntries: [javaEntry],
        roadmapTopics: [],
        learningAreas: [],
        timeRecords: [],
        activeTimer: null,
      });

      const emptyState = loadSmartNotificationState('user-1', null);
      const first = scheduleAndDeduplicateNotifications(generated, emptyState, now);
      assert.equal(first.newlyTriggered.length, 1);

      // Second evaluation does NOT re-trigger as new
      const second = scheduleAndDeduplicateNotifications(generated, first.nextState, now);
      assert.equal(second.newlyTriggered.length, 0);

      // Snooze for 10 minutes
      const snoozedState = snoozeSmartNotification(second.nextState, first.activeNotifications[0], 10, now);
      const beforeDue = scheduleAndDeduplicateNotifications(generated, snoozedState, new Date('2026-12-04T18:05:00Z'));
      assert.equal(beforeDue.activeNotifications.length, 0);

      const atDue = scheduleAndDeduplicateNotifications(generated, beforeDue.nextState, new Date('2026-12-04T18:10:00Z'));
      assert.equal(atDue.newlyTriggered.length, 1);

      // Dismiss stops further escalation for that timetable entry today
      const dismissedState = dismissSmartNotification(atDue.nextState, atDue.activeNotifications[0], '2026-12-04');
      const missedAfterDismiss = generateSmartNotifications({
        userId: 'user-1',
        now: new Date('2026-12-04T18:15:00Z'),
        preferences: pref,
        tasks: [],
        timetableEntries: [javaEntry],
        roadmapTopics: [],
        learningAreas: [],
        timeRecords: [],
        activeTimer: null,
        dismissedKeys: new Set(dismissedState.dismissedKeys),
      });
      assert.equal(missedAfterDismiss.length, 0);
    });
  });

  describe('Task, Roadmap, and Learning Reminders', () => {
    it('generates deadline, overdue, high-priority, and summary task notifications', () => {
      const pref = makeBasePref();
      const tasks: Task[] = [
        {
          id: 't-1',
          userId: 'user-1',
          title: 'Submit Report',
          date: '2026-12-04',
          deadline: '10:00',
          priority: 'urgent',
          estimatedTimeMinutes: 30,
          status: 'pending',
          createdAt: '2026-12-04T06:00:00Z',
        },
        {
          id: 't-2',
          userId: 'user-1',
          title: 'Overdue Bugfix',
          date: '2026-12-02',
          priority: 'medium',
          estimatedTimeMinutes: 45,
          status: 'pending',
          createdAt: '2026-12-01T06:00:00Z',
        },
      ];

      const notifs = generateSmartNotifications({
        userId: 'user-1',
        now: new Date('2026-12-04T09:50:00Z'),
        preferences: pref,
        tasks,
        timetableEntries: [],
        roadmapTopics: [],
        learningAreas: [],
        timeRecords: [],
        activeTimer: null,
      });

      assert.ok(notifs.some(n => n.title.includes('Deadline Approaching: Submit Report')));
      assert.ok(notifs.some(n => n.title.includes('Overdue Task: Overdue Bugfix')));
      assert.ok(notifs.some(n => n.title.includes('High-Priority Task: Submit Report')));
      assert.ok(notifs.some(n => n.title === 'Daily Task Summary'));
    });

    it('generates roadmap milestone and learning goal/streak notifications', () => {
      const pref = makeBasePref();
      const topics: RoadmapTopic[] = [
        { id: 'rm-1', userId: 'user-1', roadmapId: 'r-1', title: 'Spring Security', month: '2026-11', originalMonth: '2026-11', orderIndex: 0, status: 'in_progress' },
        { id: 'rm-2', userId: 'user-1', roadmapId: 'r-1', title: 'Docker Basics', month: '2026-12', originalMonth: '2026-12', orderIndex: 1, status: 'completed' },
      ];
      const learning: LearningArea[] = [
        {
          id: 'la-1',
          userId: 'user-1',
          title: 'TypeScript Deep Dive',
          status: 'active',
          type: 'course',
          targetCompletionDate: '2026-12-05',
          progressPercentage: 70,
          createdAt: '2026-11-01T00:00:00Z',
        },
      ];

      const notifs = generateSmartNotifications({
        userId: 'user-1',
        now: new Date('2026-12-04T18:00:00Z'),
        preferences: pref,
        tasks: [],
        timetableEntries: [],
        roadmapTopics: topics,
        learningAreas: learning,
        timeRecords: [],
        activeTimer: null,
      });

      assert.ok(notifs.some(n => n.title.includes('Delayed Milestone: Spring Security')));
      assert.ok(notifs.some(n => n.title.includes('Milestone Completed: Docker Basics')));
      assert.ok(notifs.some(n => n.title.includes('Learning Goal Approaching: TypeScript Deep Dive')));
      assert.ok(notifs.some(n => n.title === 'Keep Your Study Streak Alive'));
    });
  });

  describe('Settings, Quiet Hours, and Security Isolation', () => {
    it('suppresses notifications when globally disabled or category disabled', () => {
      const disabledPref = makeBasePref({ allEnabled: false });
      const tasks: Task[] = [
        {
          id: 't-1',
          userId: 'user-1',
          title: 'Urgent Task',
          date: '2026-12-04',
          priority: 'urgent',
          estimatedTimeMinutes: 30,
          status: 'pending',
          createdAt: '2026-12-04T06:00:00Z',
        },
      ];

      const none = generateSmartNotifications({
        userId: 'user-1',
        now: new Date('2026-12-04T10:00:00Z'),
        preferences: disabledPref,
        tasks,
        timetableEntries: [],
        roadmapTopics: [],
        learningAreas: [],
        timeRecords: [],
        activeTimer: null,
      });
      assert.equal(none.length, 0);

      const noTasksPref = makeBasePref({
        taskReminders: false,
        deadlineReminders: false,
        overdueReminders: false,
      });
      const noTaskNotifs = generateSmartNotifications({
        userId: 'user-1',
        now: new Date('2026-12-04T10:00:00Z'),
        preferences: noTasksPref,
        tasks,
        timetableEntries: [],
        roadmapTopics: [],
        learningAreas: [],
        timeRecords: [],
        activeTimer: null,
      });
      assert.equal(noTaskNotifs.filter(n => n.category === 'TASK').length, 0);
    });

    it('evaluates overnight and same-day quiet hours accurately', () => {
      const overnight = makeBasePref({
        quietHoursEnabled: true,
        quietHoursStart: '22:00',
        quietHoursEnd: '07:00',
        timezone: 'UTC',
      });
      assert.equal(isWithinQuietHours(overnight, new Date('2026-12-04T23:30:00Z')), true);
      assert.equal(isWithinQuietHours(overnight, new Date('2026-12-04T06:15:00Z')), true);
      assert.equal(isWithinQuietHours(overnight, new Date('2026-12-04T12:00:00Z')), false);
    });

    it('isolates notification state and preferences per user across account switching', () => {
      const storage = makeMemoryStorage();

      saveExtendedNotificationSettings('user-A', { ...DEFAULT_EXTENDED_SETTINGS, snoozeMinutes: 30 }, storage);
      saveExtendedNotificationSettings('user-B', { ...DEFAULT_EXTENDED_SETTINGS, snoozeMinutes: 5 }, storage);

      assert.equal(loadExtendedNotificationSettings('user-A', storage).snoozeMinutes, 30);
      assert.equal(loadExtendedNotificationSettings('user-B', storage).snoozeMinutes, 5);

      const stateA = loadSmartNotificationState('user-A', storage);
      saveSmartNotificationState('user-A', { ...stateA, dismissedKeys: ['SECRET_KEY_A'] }, storage);

      const stateB = loadSmartNotificationState('user-B', storage);
      assert.deepEqual(stateB.dismissedKeys, []);
    });

    it('redacts system notification content for lock-screen delivery and maps Android channels', () => {
      const sysNotif = {
        id: 'n-sys',
        userId: 'user-1',
        title: 'Security Notice',
        message: 'Token refreshed from IP 10.0.0.1',
        category: 'SYSTEM' as const,
        priority: 'NORMAL' as const,
        read: false,
        createdAt: '2026-12-04T10:00:00Z',
      };
      assert.doesNotMatch(buildSafeDeliveryBody(sysNotif), /10\.0\.0\.1/);
      assert.equal(channelForCategory('TIMETABLE'), 'timeflow_timetable');
      assert.equal(channelForCategory('LEARNING'), 'timeflow_roadmap');
    });
  });
});
