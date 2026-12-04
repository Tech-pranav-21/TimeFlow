import type { NotificationCategory } from '../../types.js';

export interface NotificationCategoryMeta {
  id: NotificationCategory;
  label: string;
  shortLabel: string;
  description: string;
  accentClass: string;
}

/**
 * The 8 core notification categories required by TimeFlow, plus CUSTOM for user-created reminders.
 */
export const NOTIFICATION_CATEGORIES: NotificationCategoryMeta[] = [
  {
    id: 'TASK',
    label: 'Tasks',
    shortLabel: 'Tasks',
    description: 'Upcoming deadlines, overdue tasks, and priority reminders',
    accentClass: 'text-blue-600 dark:text-blue-400',
  },
  {
    id: 'TIMETABLE',
    label: 'Timetable',
    shortLabel: 'Timetable',
    description: 'Upcoming blocks, start alerts, and missed-start check-ins',
    accentClass: 'text-emerald-600 dark:text-emerald-400',
  },
  {
    id: 'TRACKING',
    label: 'Time Tracking',
    shortLabel: 'Tracking',
    description: 'Active timer check-ins and session completion reminders',
    accentClass: 'text-orange-600 dark:text-orange-400',
  },
  {
    id: 'ROADMAP',
    label: 'Roadmap',
    shortLabel: 'Roadmap',
    description: 'Monthly milestones, approaching deadlines, and completions',
    accentClass: 'text-purple-600 dark:text-purple-400',
  },
  {
    id: 'LEARNING',
    label: 'Learning',
    shortLabel: 'Learning',
    description: 'Study sessions, learning goals, and streak reminders',
    accentClass: 'text-cyan-600 dark:text-cyan-400',
  },
  {
    id: 'DAILY',
    label: 'Daily Briefing',
    shortLabel: 'Briefing',
    description: 'Morning overview of tasks and scheduled timetable blocks',
    accentClass: 'text-amber-600 dark:text-amber-400',
  },
  {
    id: 'SYSTEM',
    label: 'System',
    shortLabel: 'System',
    description: 'Account, sync, and platform updates',
    accentClass: 'text-slate-600 dark:text-slate-400',
  },
  {
    id: 'AI',
    label: 'AI Assistant',
    shortLabel: 'AI',
    description: 'Smart focus suggestions and workload insights',
    accentClass: 'text-violet-600 dark:text-violet-400',
  },
];

export const ALL_NOTIFICATION_FILTER_OPTIONS: Array<{ id: 'ALL' | NotificationCategory; label: string }> = [
  { id: 'ALL', label: 'All' },
  ...NOTIFICATION_CATEGORIES.map(c => ({ id: c.id, label: c.shortLabel })),
  { id: 'CUSTOM', label: 'Custom' },
];

export function getNotificationCategoryMeta(category: NotificationCategory): NotificationCategoryMeta {
  const found = NOTIFICATION_CATEGORIES.find(c => c.id === category);
  if (found) return found;
  return {
    id: 'CUSTOM',
    label: 'Custom Reminder',
    shortLabel: 'Custom',
    description: 'Personal scheduled reminder',
    accentClass: 'text-indigo-600 dark:text-indigo-400',
  };
}
