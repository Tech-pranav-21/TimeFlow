import { AdminUserNotFoundError, type AdminUserActivity, type AdminUserUsage } from './adminApi.js';
import { formatCount } from './adminDashboard.js';

/**
 * TIMEFLOW-FIX-30 Stage 6: the Admin User Activity view's framework-free logic - the four things the
 * page can be showing, how a failed request maps onto them, how total tracked time is written, and
 * which usage figures there are. Kept free of React and the DOM, like adminDashboard.ts, so every rule is
 * unit testable under the project's plain `node --test` setup; AdminUserActivityPage.tsx only
 * renders what this module decides.
 *
 * Nothing here computes a statistic: every figure is read as-is from the backend response.
 */

/**
 * Exactly one of these at a time, so the page can never show numbers next to an error: when the
 * request fails there is no `activity` to show at all.
 */
export type ActivityState =
  | { status: 'loading' }
  | { status: 'ready'; activity: AdminUserActivity }
  | { status: 'not_found' }
  | { status: 'error'; message: string };

export const loadingActivityState: ActivityState = { status: 'loading' };

export function readyActivityState(activity: AdminUserActivity): ActivityState {
  return { status: 'ready', activity };
}

/** A rejected request: "no such user" gets its own state; anything else shows the (already friendly) message. */
export function activityStateForError(error: unknown): ActivityState {
  if (error instanceof AdminUserNotFoundError) {
    return { status: 'not_found' };
  }
  const message = error instanceof Error && error.message ? error.message : 'Failed to load user activity';
  return { status: 'error', message };
}

/**
 * Total tracked time in a human-readable form: 2535 -> "42h 15m", 60 -> "1h 0m", 45 -> "45m",
 * 0 -> "0m". The backend sends whole minutes (the sum of the user's time records); a value that is
 * not a usable non-negative number is shown as "0m" rather than "NaNh NaNm".
 */
export function formatTrackedMinutes(totalMinutes: number): string {
  if (!Number.isFinite(totalMinutes) || totalMinutes <= 0) return '0m';
  const whole = Math.floor(totalMinutes);
  const hours = Math.floor(whole / 60);
  const minutes = whole % 60;
  return hours === 0 ? `${minutes}m` : `${hours}h ${minutes}m`;
}

export interface UsageItem {
  key: keyof AdminUserUsage;
  label: string;
  format: (value: number) => string;
}

/** The usage figures, in display order. */
export const USAGE_ITEMS: UsageItem[] = [
  { key: 'totalTasks', label: 'Total Tasks', format: formatCount },
  { key: 'completedTasks', label: 'Completed Tasks', format: formatCount },
  { key: 'pendingTasks', label: 'Pending Tasks', format: formatCount },
  { key: 'learningAreas', label: 'Learning Areas', format: formatCount },
  { key: 'roadmapTopics', label: 'Roadmap Topics', format: formatCount },
  { key: 'timeRecords', label: 'Time Records', format: formatCount },
  { key: 'totalTrackedMinutes', label: 'Total Tracked Time', format: formatTrackedMinutes },
];

/** True when the user has no tasks, learning areas, topics or time records at all - the view then shows a note. */
export function isUsageEmpty(usage: AdminUserUsage): boolean {
  return (
    usage.totalTasks === 0 &&
    usage.learningAreas === 0 &&
    usage.roadmapTopics === 0 &&
    usage.timeRecords === 0
  );
}

/** The ban-expiry row appears only while a ban is in force (the backend only sends bannedUntil then). */
export function banExpiryToShow(user: AdminUserActivity['user']): string | null {
  return user.status === 'TEMPORARILY_BANNED' && user.bannedUntil ? user.bannedUntil : null;
}
