import type { NotificationCategory, NotificationPreference } from '../../types.js';
import type { StorageLike } from '../timerState.js';

const SETTINGS_STORAGE_PREFIX = 'timeflow-notif-settings:';

export const AVAILABLE_REMINDER_TIMINGS = [
  { minutes: 0, label: 'At activity start' },
  { minutes: 5, label: '5 minutes before' },
  { minutes: 10, label: '10 minutes before' },
  { minutes: 15, label: '15 minutes before' },
  { minutes: 30, label: '30 minutes before' },
] as const;

export interface ExtendedNotificationSettings {
  allEnabled: boolean;
  trackingReminders: boolean;
  learningReminders: boolean;
  systemNotifications: boolean;
  aiReminders: boolean;
  reminderTimings: number[];
  quietHoursEnabled: boolean;
  quietHoursStart: string;
  quietHoursEnd: string;
  soundEnabled: boolean;
  vibrationEnabled: boolean;
  snoozeMinutes: number;
  escalationEnabled: boolean;
  historyRetentionDays: number;
}

export const DEFAULT_EXTENDED_SETTINGS: ExtendedNotificationSettings = {
  allEnabled: true,
  trackingReminders: true,
  learningReminders: true,
  systemNotifications: true,
  aiReminders: true,
  reminderTimings: [0, 15],
  quietHoursEnabled: false,
  quietHoursStart: '22:00',
  quietHoursEnd: '07:00',
  soundEnabled: true,
  vibrationEnabled: true,
  snoozeMinutes: 10,
  escalationEnabled: true,
  historyRetentionDays: 30,
};

export type FullNotificationPreference = NotificationPreference & ExtendedNotificationSettings;

export function mergeNotificationPreferences(
  serverPref: NotificationPreference,
  localExt?: Partial<ExtendedNotificationSettings> | null
): FullNotificationPreference {
  return {
    ...serverPref,
    allEnabled: serverPref.allEnabled ?? localExt?.allEnabled ?? DEFAULT_EXTENDED_SETTINGS.allEnabled,
    trackingReminders: serverPref.trackingReminders ?? localExt?.trackingReminders ?? DEFAULT_EXTENDED_SETTINGS.trackingReminders,
    learningReminders: serverPref.learningReminders ?? localExt?.learningReminders ?? DEFAULT_EXTENDED_SETTINGS.learningReminders,
    systemNotifications: serverPref.systemNotifications ?? localExt?.systemNotifications ?? DEFAULT_EXTENDED_SETTINGS.systemNotifications,
    aiReminders: serverPref.aiReminders ?? localExt?.aiReminders ?? DEFAULT_EXTENDED_SETTINGS.aiReminders,
    reminderTimings:
      Array.isArray(serverPref.reminderTimings) && serverPref.reminderTimings.length > 0
        ? serverPref.reminderTimings
        : Array.isArray(localExt?.reminderTimings) && localExt.reminderTimings.length > 0
        ? localExt.reminderTimings
        : [0, serverPref.reminderLeadTimeMinutes || 15],
    quietHoursEnabled: serverPref.quietHoursEnabled ?? localExt?.quietHoursEnabled ?? DEFAULT_EXTENDED_SETTINGS.quietHoursEnabled,
    quietHoursStart: serverPref.quietHoursStart ?? localExt?.quietHoursStart ?? DEFAULT_EXTENDED_SETTINGS.quietHoursStart,
    quietHoursEnd: serverPref.quietHoursEnd ?? localExt?.quietHoursEnd ?? DEFAULT_EXTENDED_SETTINGS.quietHoursEnd,
    soundEnabled: serverPref.soundEnabled ?? localExt?.soundEnabled ?? DEFAULT_EXTENDED_SETTINGS.soundEnabled,
    vibrationEnabled: serverPref.vibrationEnabled ?? localExt?.vibrationEnabled ?? DEFAULT_EXTENDED_SETTINGS.vibrationEnabled,
    snoozeMinutes: serverPref.snoozeMinutes ?? localExt?.snoozeMinutes ?? DEFAULT_EXTENDED_SETTINGS.snoozeMinutes,
    escalationEnabled: serverPref.escalationEnabled ?? localExt?.escalationEnabled ?? DEFAULT_EXTENDED_SETTINGS.escalationEnabled,
    historyRetentionDays: serverPref.historyRetentionDays ?? localExt?.historyRetentionDays ?? DEFAULT_EXTENDED_SETTINGS.historyRetentionDays,
  };
}

export function loadExtendedNotificationSettings(
  userId: string,
  storage?: StorageLike | null
): ExtendedNotificationSettings {
  if (!storage || !userId) return { ...DEFAULT_EXTENDED_SETTINGS };
  try {
    const raw = storage.getItem(`${SETTINGS_STORAGE_PREFIX}${userId}`);
    if (!raw) return { ...DEFAULT_EXTENDED_SETTINGS };
    const parsed = JSON.parse(raw) as Partial<ExtendedNotificationSettings>;
    return {
      ...DEFAULT_EXTENDED_SETTINGS,
      ...parsed,
      reminderTimings:
        Array.isArray(parsed.reminderTimings) && parsed.reminderTimings.length > 0
          ? parsed.reminderTimings.filter((n): n is number => typeof n === 'number' && n >= 0 && n <= 1440)
          : [...DEFAULT_EXTENDED_SETTINGS.reminderTimings],
    };
  } catch {
    return { ...DEFAULT_EXTENDED_SETTINGS };
  }
}

export function saveExtendedNotificationSettings(
  userId: string,
  settings: ExtendedNotificationSettings,
  storage?: StorageLike | null
): void {
  if (!storage || !userId) return;
  try {
    storage.setItem(`${SETTINGS_STORAGE_PREFIX}${userId}`, JSON.stringify(settings));
  } catch {
    // Ignore storage errors
  }
}

function parseMinutes(hhmm: string): number | null {
  const match = /^(\d{1,2}):(\d{2})$/.exec((hhmm || '').trim());
  if (!match) return null;
  const h = Number(match[1]);
  const m = Number(match[2]);
  if (h < 0 || h > 23 || m < 0 || m > 59) return null;
  return h * 60 + m;
}

/**
 * Checks whether `now` falls inside the user's configured quiet hours in their timezone.
 * Handles overnight ranges (e.g. 22:00 to 07:00) as well as same-day ranges (e.g. 13:00 to 15:00).
 */
export function isWithinQuietHours(
  pref: Pick<FullNotificationPreference, 'quietHoursEnabled' | 'quietHoursStart' | 'quietHoursEnd' | 'timezone'>,
  now: Date = new Date()
): boolean {
  if (!pref.quietHoursEnabled) return false;
  const startMin = parseMinutes(pref.quietHoursStart);
  const endMin = parseMinutes(pref.quietHoursEnd);
  if (startMin === null || endMin === null || startMin === endMin) return false;

  let currentMin: number;
  try {
    const fmt = new Intl.DateTimeFormat('en-GB', {
      timeZone: pref.timezone || 'UTC',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
    });
    const parts = fmt.formatToParts(now);
    const h = Number(parts.find(p => p.type === 'hour')?.value ?? '0') % 24;
    const m = Number(parts.find(p => p.type === 'minute')?.value ?? '0');
    currentMin = h * 60 + m;
  } catch {
    currentMin = now.getHours() * 60 + now.getMinutes();
  }

  if (startMin < endMin) {
    return currentMin >= startMin && currentMin < endMin;
  }
  // Overnight quiet hours (e.g. 22:00 -> 07:00)
  return currentMin >= startMin || currentMin < endMin;
}

export function isCategoryEnabled(
  pref: FullNotificationPreference,
  category: NotificationCategory
): boolean {
  if (!pref.allEnabled || !pref.inAppEnabled) return false;
  switch (category) {
    case 'TASK':
      return pref.taskReminders || pref.deadlineReminders || pref.overdueReminders;
    case 'TIMETABLE':
      return pref.timetableReminders;
    case 'TRACKING':
      return pref.trackingReminders;
    case 'ROADMAP':
      return pref.roadmapReminders;
    case 'LEARNING':
      return pref.learningReminders;
    case 'DAILY':
      return pref.dailyDigestEnabled;
    case 'SYSTEM':
      return pref.systemNotifications;
    case 'AI':
      return pref.aiReminders;
    case 'CUSTOM':
      return pref.customRemindersEnabled;
    default:
      return true;
  }
}
