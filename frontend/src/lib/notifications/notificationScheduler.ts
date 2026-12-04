import type { AppNotification } from '../../types.js';
import type { StorageLike } from '../timerState.js';

const STATE_STORAGE_PREFIX = 'timeflow-smart-notif-state:';

export interface SmartNotificationStoreState {
  /** Dedup keys that have already been queued/seen (prevents duplicates). */
  seenDedupKeys: string[];
  /** Dedup keys marked as read by the user. */
  readDedupKeys: string[];
  /** Dedup keys or entity stop keys dismissed/deleted by the user. */
  dismissedKeys: string[];
  /** Snoozed notifications waiting to re-appear at `snoozedUntil`. */
  snoozed: Array<{
    notification: AppNotification;
    snoozedUntil: string;
  }>;
}

const EMPTY_STATE: SmartNotificationStoreState = {
  seenDedupKeys: [],
  readDedupKeys: [],
  dismissedKeys: [],
  snoozed: [],
};

export function loadSmartNotificationState(
  userId: string,
  storage?: StorageLike | null
): SmartNotificationStoreState {
  if (!storage || !userId) {
    return { seenDedupKeys: [], readDedupKeys: [], dismissedKeys: [], snoozed: [] };
  }
  try {
    const raw = storage.getItem(`${STATE_STORAGE_PREFIX}${userId}`);
    if (!raw) return { seenDedupKeys: [], readDedupKeys: [], dismissedKeys: [], snoozed: [] };
    const parsed = JSON.parse(raw) as Partial<SmartNotificationStoreState>;
    return {
      seenDedupKeys: Array.isArray(parsed.seenDedupKeys) ? parsed.seenDedupKeys.slice(-500) : [],
      readDedupKeys: Array.isArray(parsed.readDedupKeys) ? parsed.readDedupKeys.slice(-500) : [],
      dismissedKeys: Array.isArray(parsed.dismissedKeys) ? parsed.dismissedKeys.slice(-500) : [],
      snoozed: Array.isArray(parsed.snoozed) ? parsed.snoozed : [],
    };
  } catch {
    return { ...EMPTY_STATE };
  }
}

export function saveSmartNotificationState(
  userId: string,
  state: SmartNotificationStoreState,
  storage?: StorageLike | null
): void {
  if (!storage || !userId) return;
  try {
    storage.setItem(
      `${STATE_STORAGE_PREFIX}${userId}`,
      JSON.stringify({
        seenDedupKeys: state.seenDedupKeys.slice(-500),
        readDedupKeys: state.readDedupKeys.slice(-500),
        dismissedKeys: state.dismissedKeys.slice(-500),
        snoozed: state.snoozed.slice(-100),
      })
    );
  } catch {
    // Ignore storage quota errors
  }
}

/**
 * Reconciles generated smart notifications against deduplication, dismissal, read state, and snooze queue.
 * Ensures zero duplicate notifications and stops escalation when dismissed.
 */
export function scheduleAndDeduplicateNotifications(
  generated: AppNotification[],
  state: SmartNotificationStoreState,
  now: Date = new Date()
): {
  activeNotifications: AppNotification[];
  newlyTriggered: AppNotification[];
  nextState: SmartNotificationStoreState;
} {
  const seenSet = new Set(state.seenDedupKeys);
  const readSet = new Set(state.readDedupKeys);
  const dismissedSet = new Set(state.dismissedKeys);

  const newlyTriggered: AppNotification[] = [];
  const activeMap = new Map<string, AppNotification>();

  // 1. Re-activate due snoozed notifications
  const stillSnoozed: SmartNotificationStoreState['snoozed'] = [];
  for (const item of state.snoozed) {
    const dueMs = new Date(item.snoozedUntil).getTime();
    if (!Number.isNaN(dueMs) && dueMs <= now.getTime()) {
      const key = item.notification.dedupKey || item.notification.id;
      if (!dismissedSet.has(key)) {
        const woke: AppNotification = {
          ...item.notification,
          read: false,
          createdAt: now.toISOString(),
          snoozedUntil: undefined,
        };
        activeMap.set(key, woke);
        newlyTriggered.push(woke);
      }
    } else {
      stillSnoozed.push(item);
    }
  }

  // 2. Process generated notifications
  for (const n of generated) {
    const key = n.dedupKey || n.id;
    if (dismissedSet.has(key)) continue;
    // Skip if currently snoozed
    if (stillSnoozed.some(s => (s.notification.dedupKey || s.notification.id) === key)) continue;

    const isNew = !seenSet.has(key);
    if (isNew) {
      seenSet.add(key);
      newlyTriggered.push(n);
    }

    activeMap.set(key, {
      ...n,
      read: readSet.has(key),
    });
  }

  return {
    activeNotifications: Array.from(activeMap.values()).sort(
      (a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime()
    ),
    newlyTriggered,
    nextState: {
      seenDedupKeys: Array.from(seenSet),
      readDedupKeys: Array.from(readSet),
      dismissedKeys: Array.from(dismissedSet),
      snoozed: stillSnoozed,
    },
  };
}

export function snoozeSmartNotification(
  state: SmartNotificationStoreState,
  notification: AppNotification,
  snoozeMinutes: number,
  now: Date = new Date()
): SmartNotificationStoreState {
  const key = notification.dedupKey || notification.id;
  const snoozedUntil = new Date(now.getTime() + Math.max(1, snoozeMinutes) * 60_000).toISOString();
  const filtered = state.snoozed.filter(s => (s.notification.dedupKey || s.notification.id) !== key);
  return {
    ...state,
    readDedupKeys: Array.from(new Set([...state.readDedupKeys, key])),
    snoozed: [
      ...filtered,
      {
        notification: { ...notification, snoozedUntil },
        snoozedUntil,
      },
    ],
  };
}

export function dismissSmartNotification(
  state: SmartNotificationStoreState,
  notification: AppNotification,
  todayStr?: string
): SmartNotificationStoreState {
  const key = notification.dedupKey || notification.id;
  const extraStopKeys: string[] = [key];

  // Stop further escalation for this timetable entry or task today
  if (todayStr && notification.referenceType === 'timetable' && notification.referenceId) {
    extraStopKeys.push(`TIMETABLE_STOP:${notification.referenceId}:${todayStr}`);
  }
  if (todayStr && notification.referenceType === 'task' && notification.referenceId) {
    extraStopKeys.push(`TASK_DISMISSED:${notification.referenceId}:${todayStr}`);
  }

  return {
    ...state,
    dismissedKeys: Array.from(new Set([...state.dismissedKeys, ...extraStopKeys])),
    snoozed: state.snoozed.filter(s => (s.notification.dedupKey || s.notification.id) !== key),
  };
}
