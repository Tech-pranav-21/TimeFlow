import type { AdminDemoSessions, AdminDemoStatus, AdminDemoSummary } from './adminApi.js';
import { formatAuditTimestamp } from './adminAuditLogs.js';

/**
 * TIMEFLOW-FIX-30 Stage 8: the pure, React-free logic behind the Admin Demo Management page - status wording,
 * time formatting, the summary cards, the confirmation and feedback texts, and the view-state shape. Kept out of
 * the component (the same split as adminAuditLogs.ts / adminDashboard.ts) so every rule is unit tested without a DOM.
 *
 * Nothing here decides whether a demo session is expired or when it ends: the backend does, with the one Stage 3
 * rule. This module only labels what the backend reports.
 */

export const DEMO_STATUS_LABEL: Record<AdminDemoStatus, string> = {
  ACTIVE: 'Active',
  EXPIRING_SOON: 'Expiring soon',
  EXPIRED: 'Expired',
};

export type DemoStatusTone = 'ok' | 'warning' | 'expired';

export function demoStatusTone(status: AdminDemoStatus): DemoStatusTone {
  if (status === 'EXPIRED') return 'expired';
  if (status === 'EXPIRING_SOON') return 'warning';
  return 'ok';
}

/** The label for a status, falling back to the raw text for one a newer backend might add. */
export function demoStatusLabel(status: string): string {
  return (DEMO_STATUS_LABEL as Record<string, string>)[status] ?? status;
}

/**
 * A demo session's identifier is a UUID. The page shows the first eight characters (enough to tell sessions apart
 * at a glance) and keeps the full id in a tooltip and in the action it sends.
 */
export function shortDemoId(id: string): string {
  return id.slice(0, 8);
}

/** "1 h 05 min", "12 min 30 s", "45 s"; "-" when the backend sent no figure. */
export function formatRemaining(seconds: number | undefined): string {
  if (seconds === undefined || !Number.isFinite(seconds)) return '—';
  const total = Math.max(0, Math.floor(seconds));
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const secs = total % 60;
  if (hours > 0) return `${hours} h ${String(minutes).padStart(2, '0')} min`;
  if (minutes > 0) return `${minutes} min ${String(secs).padStart(2, '0')} s`;
  return `${secs} s`;
}

/** Date and time to the second - the same format the Audit Logs page uses; '-' when absent. */
export function formatDemoTime(iso: string | undefined): string {
  return iso ? formatAuditTimestamp(iso) : '—';
}

/** The time of the last refresh, for "Updated hh:mm:ss". */
export function formatUpdatedAt(epochMs: number): string {
  return new Date(epochMs).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit', second: '2-digit' });
}

export interface DemoSummaryCard {
  key: 'active' | 'expiringSoon' | 'expired';
  label: string;
  value: number;
  hint: string;
}

/**
 * The three summary figures, in display order. "Active" counts every session that is still valid - including the
 * expiring-soon ones - so it matches the Dashboard's "Active Demo Sessions".
 */
export function demoSummaryCards(summary: AdminDemoSummary): DemoSummaryCard[] {
  return [
    { key: 'active', label: 'Active', value: summary.active, hint: 'Still valid' },
    { key: 'expiringSoon', label: 'Expiring soon', value: summary.expiringSoon, hint: 'Under 5 minutes left' },
    { key: 'expired', label: 'Awaiting cleanup', value: summary.expired, hint: 'Expired, not yet removed' },
  ];
}

/** Cleanup only does something when at least one session is expired. */
export function canCleanUp(summary: AdminDemoSummary): boolean {
  return summary.expired > 0;
}

/** Shown under the list when the backend capped it: the summary still counts everything. */
export function demoListNote(data: AdminDemoSessions): string | null {
  return data.truncated
    ? `Showing the newest ${data.sessions.length} of ${data.summary.total} demo sessions. The counts above include all of them.`
    : null;
}

export function emptyDemosMessage(): { title: string; hint: string } {
  return { title: 'No demo sessions', hint: 'When a visitor presses Try Demo, their temporary session will appear here.' };
}

/**
 * What the page is showing. 'loading' remembers the previous data so the list can stay on screen (dimmed) during a
 * refresh instead of collapsing; 'error' keeps nothing stale on screen.
 */
export type DemosView =
  | { status: 'loading'; previous: { data: AdminDemoSessions; loadedAt: number } | null }
  | { status: 'ready'; data: AdminDemoSessions; loadedAt: number }
  | { status: 'error'; message: string };

export const INITIAL_DEMOS_VIEW: DemosView = { status: 'loading', previous: null };

export function loadingDemosView(current: DemosView): DemosView {
  if (current.status === 'ready') return { status: 'loading', previous: { data: current.data, loadedAt: current.loadedAt } };
  if (current.status === 'loading') return current;
  return { status: 'loading', previous: null };
}

/** The data on screen right now (current, or the previous while a refresh loads), if any. */
export function shownDemos(view: DemosView): { data: AdminDemoSessions; loadedAt: number } | null {
  if (view.status === 'ready') return { data: view.data, loadedAt: view.loadedAt };
  if (view.status === 'loading') return view.previous;
  return null;
}

// ---- management actions ---------------------------------------------------------------------------

/** An action waiting for the administrator's confirmation. */
export type PendingDemoAction = { kind: 'terminate'; id: string } | { kind: 'cleanup'; expired: number };

export function confirmCopy(action: PendingDemoAction): { title: string; description: string; confirmLabel: string } {
  if (action.kind === 'terminate') {
    return {
      title: 'End this demo session?',
      description:
        `This ends demo session ${shortDemoId(action.id)} immediately and deletes its demo data. ` +
        'The visitor is signed out and cannot continue. This cannot be undone. Other sessions and registered users are not affected.',
      confirmLabel: 'End session',
    };
  }
  const noun = action.expired === 1 ? 'expired demo session' : 'expired demo sessions';
  return {
    title: 'Clean up expired demo sessions?',
    description:
      `This removes the ${action.expired} ${noun} now, instead of waiting for the automatic clean-up. ` +
      'Sessions that are still valid are not affected.',
    confirmLabel: 'Clean up',
  };
}

export interface DemoFeedback {
  kind: 'success' | 'error';
  message: string;
}

export function terminateSuccess(id: string): DemoFeedback {
  return { kind: 'success', message: `Demo session ${shortDemoId(id)} ended.` };
}

export function cleanupSuccess(removed: number): DemoFeedback {
  return {
    kind: 'success',
    message: removed === 0 ? 'No expired demo sessions to remove.' : `Removed ${removed} expired demo ${removed === 1 ? 'session' : 'sessions'}.`,
  };
}

/** An error as feedback. A "no longer exists" answer is a normal race (it just ended), so the list is refreshed too. */
export function demoActionError(error: unknown): DemoFeedback & { staleList: boolean } {
  const message = error instanceof Error && error.message ? error.message : 'Something went wrong. Please try again.';
  return { kind: 'error', message, staleList: error instanceof Error && error.name === 'AdminDemoNotFoundError' };
}
