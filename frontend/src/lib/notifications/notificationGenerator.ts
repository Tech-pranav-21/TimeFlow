import type {
  ActiveTimer,
  AppNotification,
  LearningArea,
  NotificationAction,
  RoadmapTopic,
  Task,
  TimeRecord,
  TimetableEntry,
} from '../../types.js';
import { isCategoryEnabled, isWithinQuietHours, type FullNotificationPreference } from './notificationSettings.js';

export interface NotificationGenerationInput {
  userId: string;
  now: Date;
  preferences: FullNotificationPreference;
  tasks: Task[];
  timetableEntries: TimetableEntry[];
  roadmapTopics: RoadmapTopic[];
  learningAreas: LearningArea[];
  timeRecords: TimeRecord[];
  activeTimer: ActiveTimer | null;
  /** Dedup keys or entity keys (e.g. `TIMETABLE_DISMISSED:<id>:<date>`) that the user explicitly dismissed or completed */
  dismissedKeys?: Set<string>;
}

function getLocalDateAndMinutes(now: Date, timezone: string): { dateStr: string; minutesOfDay: number; monthStr: string; dayOfWeek: number } {
  try {
    const parts = new Intl.DateTimeFormat('en-CA', {
      timeZone: timezone || 'UTC',
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
    }).formatToParts(now);

    const get = (type: string) => parts.find(p => p.type === type)?.value ?? '00';
    const year = get('year');
    const month = get('month');
    const day = get('day');
    const hour = Number(get('hour')) % 24;
    const minute = Number(get('minute'));
    const dateStr = `${year}-${month}-${day}`;
    const d = new Date(`${dateStr}T12:00:00Z`);
    return {
      dateStr,
      monthStr: `${year}-${month}`,
      minutesOfDay: hour * 60 + minute,
      dayOfWeek: d.getUTCDay(),
    };
  } catch {
    const y = now.getFullYear();
    const m = String(now.getMonth() + 1).padStart(2, '0');
    const d = String(now.getDate()).padStart(2, '0');
    return {
      dateStr: `${y}-${m}-${d}`,
      monthStr: `${y}-${m}`,
      minutesOfDay: now.getHours() * 60 + now.getMinutes(),
      dayOfWeek: now.getDay(),
    };
  }
}

function parseTimeToMinutes(hhmm?: string | null): number | null {
  if (!hhmm) return null;
  const match = /^(\d{1,2}):(\d{2})/.exec(hhmm.trim());
  if (!match) return null;
  const h = Number(match[1]);
  const m = Number(match[2]);
  if (h < 0 || h > 23 || m < 0 || m > 59) return null;
  return h * 60 + m;
}

function makeNotif(
  userId: string,
  partial: Omit<AppNotification, 'id' | 'userId' | 'read' | 'createdAt' | 'source'> & { createdAt?: string }
): AppNotification {
  return {
    id: `smart:${partial.dedupKey ?? `${partial.category}:${Date.now()}`}`,
    userId,
    read: false,
    source: 'smart',
    createdAt: partial.createdAt ?? new Date().toISOString(),
    ...partial,
  };
}

/**
 * Pure, deterministic smart notification generator reading from existing TimeFlow modules.
 * Respects user timezone, quiet hours, category preferences, escalation toggles, and dismissed/completed items.
 */
export function generateSmartNotifications(input: NotificationGenerationInput): AppNotification[] {
  const {
    userId,
    now,
    preferences,
    tasks,
    timetableEntries,
    roadmapTopics,
    learningAreas,
    timeRecords,
    activeTimer,
    dismissedKeys = new Set<string>(),
  } = input;

  if (!preferences.allEnabled || !preferences.inAppEnabled) {
    return [];
  }

  const quietHours = isWithinQuietHours(preferences, now);
  const { dateStr: todayStr, monthStr: currentMonthStr, minutesOfDay, dayOfWeek } = getLocalDateAndMinutes(
    now,
    preferences.timezone
  );

  const results: AppNotification[] = [];
  const createdAt = now.toISOString();

  // 1. TIMETABLE REMINDERS & ESCALATION
  if (isCategoryEnabled(preferences, 'TIMETABLE')) {
    const todaysEntries = timetableEntries.filter(entry =>
      entry.date ? entry.date === todayStr : entry.dayOfWeek === dayOfWeek
    );

    const timings = [...new Set(preferences.reminderTimings.length > 0 ? preferences.reminderTimings : [0, 15])]
      .filter(m => m >= 0)
      .sort((a, b) => b - a);

    for (const entry of todaysEntries) {
      const startMin = parseTimeToMinutes(entry.startTime);
      const endMin = parseTimeToMinutes(entry.endTime);
      if (startMin === null) continue;

      const activityStopKey = `TIMETABLE_STOP:${entry.id}:${todayStr}`;
      if (dismissedKeys.has(activityStopKey)) continue;

      // Do not remind if already actively tracking or already logged today
      const isTrackingNow = activeTimer?.timetableEntryId === entry.id || activeTimer?.title === entry.title;
      const isAlreadyLogged = timeRecords.some(
        r => r.date === todayStr && (r.timetableEntryId === entry.id || r.title === entry.title)
      );
      if (isTrackingNow || isAlreadyLogged) continue;

      const minsUntilStart = startMin - minutesOfDay;

      // Upcoming lead-time reminders (e.g. 30m, 15m, 10m, 5m before)
      for (const lead of timings) {
        if (lead === 0) continue;
        if (minsUntilStart <= lead && minsUntilStart > 0) {
          const dedupKey = `TIMETABLE_UPCOMING_${lead}:${entry.id}:${todayStr}`;
          if (!quietHours) {
            results.push(
              makeNotif(userId, {
                title: `Upcoming: ${entry.title}`,
                message: `Your ${entry.title} session starts in ${minsUntilStart} minute${minsUntilStart === 1 ? '' : 's'} (${entry.startTime}). Get ready!`,
                category: 'TIMETABLE',
                priority: lead <= 5 ? 'HIGH' : 'NORMAL',
                referenceType: 'timetable',
                referenceId: entry.id,
                dedupKey,
                createdAt,
                metadata: { entryTitle: entry.title, categoryId: entry.categoryId, startTime: entry.startTime, endTime: entry.endTime },
                actions: [
                  { id: 'start_now', label: 'Start Now', variant: 'primary' },
                  { id: 'remind_later', label: 'Remind Me Later', variant: 'secondary' },
                  { id: 'dismiss', label: 'Dismiss', variant: 'ghost' },
                ],
              })
            );
          }
          break; // Emit only the most relevant upcoming lead window at this moment
        }
      }

      // At activity start (0m to +9m window)
      if (timings.includes(0) && minsUntilStart <= 0 && minsUntilStart > -10 && !quietHours) {
        const dedupKey = `TIMETABLE_START:${entry.id}:${todayStr}`;
        results.push(
          makeNotif(userId, {
            title: `Activity Starting: ${entry.title}`,
            message: `Your scheduled ${entry.title} session is starting (${entry.startTime} - ${entry.endTime}). Would you like to start tracking?`,
            category: 'TIMETABLE',
            priority: 'HIGH',
            referenceType: 'timetable',
            referenceId: entry.id,
            dedupKey,
            createdAt,
            metadata: { entryTitle: entry.title, categoryId: entry.categoryId, startTime: entry.startTime, endTime: entry.endTime },
            actions: [
              { id: 'start_now', label: 'Start Now', variant: 'primary' },
              { id: 'remind_later', label: 'Remind Me Later', variant: 'secondary' },
              { id: 'dismiss', label: 'Dismiss', variant: 'ghost' },
            ],
          })
        );
      }

      // Escalation step 3: 10 minutes after start -> Missed start reminder
      if (preferences.escalationEnabled && minsUntilStart <= -10 && (endMin === null || minutesOfDay < endMin) && !quietHours) {
        const dedupKey = `TIMETABLE_MISSED_START:${entry.id}:${todayStr}`;
        results.push(
          makeNotif(userId, {
            title: `Missed Start: ${entry.title}`,
            message: `Your ${entry.title} session started ${Math.abs(minsUntilStart)}m ago. Would you like to begin tracking now?`,
            category: 'TIMETABLE',
            priority: 'HIGH',
            referenceType: 'timetable',
            referenceId: entry.id,
            dedupKey,
            createdAt,
            metadata: { entryTitle: entry.title, categoryId: entry.categoryId, startTime: entry.startTime, endTime: entry.endTime },
            actions: [
              { id: 'start_now', label: 'Start Now', variant: 'primary' },
              { id: 'remind_later', label: 'Remind Me Later', variant: 'secondary' },
              { id: 'dismiss', label: 'Dismiss', variant: 'ghost' },
            ],
          })
        );
      }

      // Escalation step 4: After scheduled end -> Completion check
      if (preferences.escalationEnabled && endMin !== null && minutesOfDay >= endMin && minutesOfDay <= endMin + 120 && !quietHours) {
        const dedupKey = `TIMETABLE_POST_END:${entry.id}:${todayStr}`;
        results.push(
          makeNotif(userId, {
            title: `Session Ended: ${entry.title}`,
            message: `Your ${entry.title} block (${entry.startTime} - ${entry.endTime}) has finished. Was it completed?`,
            category: 'TIMETABLE',
            priority: 'NORMAL',
            referenceType: 'timetable',
            referenceId: entry.id,
            dedupKey,
            createdAt,
            metadata: { entryTitle: entry.title, categoryId: entry.categoryId },
            actions: [
              { id: 'open_tracking', label: 'Log Time', variant: 'primary' },
              { id: 'dismiss', label: 'Dismiss', variant: 'ghost' },
            ],
          })
        );
      }
    }
  }

  // 2. TASK NOTIFICATIONS
  if (isCategoryEnabled(preferences, 'TASK')) {
    const taskActions: NotificationAction[] = [
      { id: 'complete_task', label: 'Complete', variant: 'primary' },
      { id: 'snooze', label: 'Snooze', variant: 'secondary' },
      { id: 'view_task', label: 'View Task', variant: 'ghost' },
      { id: 'dismiss', label: 'Dismiss', variant: 'ghost' },
    ];

    const pendingTasks = tasks.filter(t => t.status !== 'completed');

    for (const task of pendingTasks) {
      if (dismissedKeys.has(`TASK_DISMISSED:${task.id}:${todayStr}`)) continue;

      // Upcoming & Reached deadline
      if (preferences.deadlineReminders && task.deadline && task.date === todayStr) {
        const deadlineMin = parseTimeToMinutes(task.deadline);
        if (deadlineMin !== null) {
          const minsUntil = deadlineMin - minutesOfDay;
          if (minsUntil > 0 && minsUntil <= preferences.reminderLeadTimeMinutes && !quietHours) {
            results.push(
              makeNotif(userId, {
                title: `Deadline Approaching: ${task.title}`,
                message: `Due in ${minsUntil} minute${minsUntil === 1 ? '' : 's'} at ${task.deadline}.`,
                category: 'TASK',
                priority: 'HIGH',
                referenceType: 'task',
                referenceId: task.id,
                dedupKey: `SMART_TASK_DEADLINE_UPCOMING:${task.id}:${todayStr}`,
                createdAt,
                actions: taskActions,
              })
            );
          } else if (minsUntil <= 0 && minsUntil >= -60 && !quietHours) {
            results.push(
              makeNotif(userId, {
                title: `Deadline Reached: ${task.title}`,
                message: `The ${task.deadline} deadline for "${task.title}" has arrived.`,
                category: 'TASK',
                priority: 'URGENT',
                referenceType: 'task',
                referenceId: task.id,
                dedupKey: `SMART_TASK_DEADLINE_REACHED:${task.id}:${todayStr}`,
                createdAt,
                actions: taskActions,
              })
            );
          }
        }
      }

      // Overdue task
      if (preferences.overdueReminders && task.date < todayStr) {
        results.push(
          makeNotif(userId, {
            title: `Overdue Task: ${task.title}`,
            message: `Scheduled for ${task.date} and still pending.`,
            category: 'TASK',
            priority: 'URGENT',
            referenceType: 'task',
            referenceId: task.id,
            dedupKey: `SMART_TASK_OVERDUE:${task.id}:${todayStr}`,
            createdAt,
            actions: taskActions,
          })
        );
      }

      // High-priority reminder for today
      if (
        preferences.taskReminders &&
        task.date === todayStr &&
        (task.priority === 'urgent' || task.priority === 'high') &&
        !quietHours
      ) {
        results.push(
          makeNotif(userId, {
            title: `High-Priority Task: ${task.title}`,
            message: `Priority is ${task.priority.toUpperCase()} for today.${task.time ? ` Planned at ${task.time}.` : ''}`,
            category: 'TASK',
            priority: 'HIGH',
            referenceType: 'task',
            referenceId: task.id,
            dedupKey: `SMART_TASK_HIGH_PRIORITY:${task.id}:${todayStr}`,
            createdAt,
            actions: taskActions,
          })
        );
      }

      // Unfinished evening check-in (after 18:00 local)
      if (preferences.taskReminders && task.date === todayStr && minutesOfDay >= 18 * 60 && !quietHours) {
        results.push(
          makeNotif(userId, {
            title: `Unfinished Task: ${task.title}`,
            message: `Still pending for today. Wrap it up or reschedule if needed.`,
            category: 'TASK',
            priority: 'NORMAL',
            referenceType: 'task',
            referenceId: task.id,
            dedupKey: `SMART_TASK_UNFINISHED:${task.id}:${todayStr}`,
            createdAt,
            actions: taskActions,
          })
        );
      }
    }

    // Daily task summary
    const todayPendingCount = pendingTasks.filter(t => t.date === todayStr).length;
    if (preferences.dailyDigestEnabled && todayPendingCount > 0 && !quietHours) {
      const digestMin = parseTimeToMinutes(preferences.dailyDigestTime) ?? 9 * 60;
      if (minutesOfDay >= digestMin) {
        results.push(
          makeNotif(userId, {
            title: 'Daily Task Summary',
            message: `You have ${todayPendingCount} pending task${todayPendingCount === 1 ? '' : 's'} scheduled for today.`,
            category: 'TASK',
            priority: 'LOW',
            referenceType: 'task',
            dedupKey: `SMART_TASK_SUMMARY:${userId}:${todayStr}`,
            createdAt,
            actions: [
              { id: 'view_task', label: 'Open Tasks', variant: 'primary' },
              { id: 'dismiss', label: 'Dismiss', variant: 'ghost' },
            ],
          })
        );
      }
    }
  }

  // 3. ROADMAP NOTIFICATIONS
  if (isCategoryEnabled(preferences, 'ROADMAP') && !quietHours) {
    const [y, m] = currentMonthStr.split('-').map(Number);
    const daysInMonth = new Date(y, m, 0).getDate();
    const dayOfMonth = Number(todayStr.split('-')[2]);
    const daysLeft = daysInMonth - dayOfMonth;

    for (const topic of roadmapTopics) {
      if (topic.status === 'completed') {
        results.push(
          makeNotif(userId, {
            title: `Milestone Completed: ${topic.title}`,
            message: `Great work completing your ${topic.month} roadmap milestone!`,
            category: 'ROADMAP',
            priority: 'LOW',
            referenceType: 'roadmap',
            referenceId: topic.id,
            dedupKey: `SMART_ROADMAP_COMPLETED:${topic.id}`,
            createdAt,
            actions: [{ id: 'view_roadmap', label: 'View Roadmap', variant: 'primary' }],
          })
        );
      } else if (topic.month === currentMonthStr && daysLeft === 0) {
        results.push(
          makeNotif(userId, {
            title: `Milestone Deadline Today: ${topic.title}`,
            message: `Today is the last day of ${topic.month} for this roadmap milestone.`,
            category: 'ROADMAP',
            priority: 'HIGH',
            referenceType: 'roadmap',
            referenceId: topic.id,
            dedupKey: `SMART_ROADMAP_DEADLINE:${topic.id}:${topic.month}`,
            createdAt,
            actions: [
              { id: 'view_roadmap', label: 'View Roadmap', variant: 'primary' },
              { id: 'snooze', label: 'Snooze', variant: 'secondary' },
            ],
          })
        );
      } else if (topic.month === currentMonthStr && daysLeft > 0 && daysLeft <= 3) {
        results.push(
          makeNotif(userId, {
            title: `Upcoming Milestone: ${topic.title}`,
            message: `${daysLeft} day${daysLeft === 1 ? '' : 's'} remaining in ${topic.month} to finish this milestone.`,
            category: 'ROADMAP',
            priority: 'NORMAL',
            referenceType: 'roadmap',
            referenceId: topic.id,
            dedupKey: `SMART_ROADMAP_UPCOMING:${topic.id}:${topic.month}`,
            createdAt,
            actions: [{ id: 'view_roadmap', label: 'View Roadmap', variant: 'primary' }],
          })
        );
      } else if (topic.month < currentMonthStr) {
        results.push(
          makeNotif(userId, {
            title: `Delayed Milestone: ${topic.title}`,
            message: `Planned for ${topic.month} and still pending.`,
            category: 'ROADMAP',
            priority: 'HIGH',
            referenceType: 'roadmap',
            referenceId: topic.id,
            dedupKey: `SMART_ROADMAP_DELAYED:${topic.id}:${currentMonthStr}`,
            createdAt,
            actions: [{ id: 'view_roadmap', label: 'View Roadmap', variant: 'primary' }],
          })
        );
      }
    }
  }

  // 4. LEARNING NOTIFICATIONS
  if (isCategoryEnabled(preferences, 'LEARNING') && !quietHours) {
    for (const area of learningAreas) {
      if (area.status === 'completed' || area.progressPercentage >= 100) {
        results.push(
          makeNotif(userId, {
            title: `Learning Milestone Completed: ${area.title}`,
            message: `You reached 100% progress in ${area.title}!`,
            category: 'LEARNING',
            priority: 'LOW',
            referenceType: 'learning',
            referenceId: area.id,
            dedupKey: `SMART_LEARNING_COMPLETED:${area.id}`,
            createdAt,
            actions: [{ id: 'start_learning', label: 'View Learning', variant: 'primary' }],
          })
        );
      } else if (area.status === 'active') {
        if (area.targetCompletionDate && area.targetCompletionDate >= todayStr) {
          const targetMs = new Date(`${area.targetCompletionDate}T12:00:00Z`).getTime();
          const todayMs = new Date(`${todayStr}T12:00:00Z`).getTime();
          const daysToTarget = Math.round((targetMs - todayMs) / 86_400_000);
          if (daysToTarget <= 3) {
            results.push(
              makeNotif(userId, {
                title: `Learning Goal Approaching: ${area.title}`,
                message: `Target date ${area.targetCompletionDate} is ${daysToTarget === 0 ? 'today' : `in ${daysToTarget}d`} (${area.progressPercentage}% complete).`,
                category: 'LEARNING',
                priority: daysToTarget === 0 ? 'HIGH' : 'NORMAL',
                referenceType: 'learning',
                referenceId: area.id,
                dedupKey: `SMART_LEARNING_GOAL:${area.id}:${todayStr}`,
                createdAt,
                actions: [
                  { id: 'start_learning', label: 'Start Learning', variant: 'primary' },
                  { id: 'snooze', label: 'Snooze', variant: 'secondary' },
                ],
              })
            );
          }
        }
      }
    }

    // Study streak reminder if user has active learning areas but no time logged today after 17:00
    const hasActiveLearning = learningAreas.some(a => a.status === 'active');
    const loggedToday = timeRecords.some(r => r.date === todayStr);
    if (hasActiveLearning && !loggedToday && minutesOfDay >= 17 * 60) {
      results.push(
        makeNotif(userId, {
          title: 'Keep Your Study Streak Alive',
          message: 'You have not logged a study session today. Even 15 minutes keeps your momentum going.',
          category: 'LEARNING',
          priority: 'NORMAL',
          referenceType: 'learning',
          dedupKey: `SMART_LEARNING_STREAK:${userId}:${todayStr}`,
          createdAt,
          actions: [
            { id: 'start_learning', label: 'Start Learning', variant: 'primary' },
            { id: 'snooze', label: 'Snooze', variant: 'secondary' },
          ],
        })
      );
    }
  }

  // 5. TIME TRACKING NOTIFICATIONS
  if (isCategoryEnabled(preferences, 'TRACKING') && activeTimer && !quietHours) {
    const startMs = new Date(activeTimer.startTime).getTime();
    if (!Number.isNaN(startMs)) {
      const runningMinutes = Math.floor((now.getTime() - startMs) / 60_000);
      if (runningMinutes >= Math.max(60, activeTimer.plannedMinutes + 15)) {
        results.push(
          makeNotif(userId, {
            title: `Timer Still Running: ${activeTimer.title}`,
            message: `Your timer has been active for ${runningMinutes} minutes (planned ${activeTimer.plannedMinutes}m). Remember to pause or stop when done.`,
            category: 'TRACKING',
            priority: 'NORMAL',
            referenceType: 'tracking',
            referenceId: activeTimer.id,
            dedupKey: `SMART_TRACKING_LONG:${activeTimer.id}`,
            createdAt,
            actions: [
              { id: 'open_tracking', label: 'Open Tracking', variant: 'primary' },
              { id: 'dismiss', label: 'Dismiss', variant: 'ghost' },
            ],
          })
        );
      }
    }
  }

  // 6. AI ASSISTANT SUGGESTION
  if (isCategoryEnabled(preferences, 'AI') && !quietHours) {
    const highTasks = tasks.filter(t => t.status !== 'completed' && t.date === todayStr && (t.priority === 'urgent' || t.priority === 'high'));
    if (highTasks.length > 0 && !activeTimer) {
      results.push(
        makeNotif(userId, {
          title: 'AI Focus Suggestion',
          message: `You have ${highTasks.length} high-priority task${highTasks.length === 1 ? '' : 's'} today. Starting "${highTasks[0].title}" first will maximize focus.`,
          category: 'AI',
          priority: 'LOW',
          referenceType: 'task',
          referenceId: highTasks[0].id,
          dedupKey: `SMART_AI_FOCUS:${userId}:${todayStr}`,
          createdAt,
          actions: [
            { id: 'start_now', label: 'Start Now', variant: 'primary' },
            { id: 'dismiss', label: 'Dismiss', variant: 'ghost' },
          ],
          metadata: { entryTitle: highTasks[0].title, taskId: highTasks[0].id, categoryId: highTasks[0].categoryId },
        })
      );
    }
  }

  return results;
}
