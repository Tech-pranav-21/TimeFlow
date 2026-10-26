import type { AdminDashboardStats } from './adminApi.js';

/**
 * TIMEFLOW-FIX-30 Stage 5: the Admin Dashboard's framework-free logic - what each section shows,
 * how a number is formatted, when a "nothing here yet" note applies, and the loading / error /
 * refresh state machine. Kept free of React and the DOM so every rule is unit testable under the
 * project's plain `node --test` setup (see adminDashboard.test.ts); AdminDashboardPage.tsx only
 * renders what this module decides.
 *
 * Nothing here computes a statistic: every figure is read as-is from the backend response.
 */

export type StatTone = 'neutral' | 'active' | 'banned' | 'disabled';

export interface DashboardStatItem {
  key: keyof AdminDashboardStats;
  label: string;
  tone: StatTone;
}

export interface DashboardSection {
  id: 'users' | 'registrations' | 'demo';
  title: string;
  items: DashboardStatItem[];
  /** Shown under the cards when every figure in this section is zero. */
  emptyNote: string;
  /** Always shown under the cards, when present - for a caveat the numbers need. */
  footnote?: string;
}

export const DASHBOARD_SECTIONS: DashboardSection[] = [
  {
    id: 'users',
    title: 'User Statistics',
    items: [
      { key: 'totalUsers', label: 'Total Users', tone: 'neutral' },
      { key: 'activeUsers', label: 'Active Users', tone: 'active' },
      { key: 'temporarilyBannedUsers', label: 'Temporarily Banned Users', tone: 'banned' },
      { key: 'disabledUsers', label: 'Disabled Users', tone: 'disabled' },
    ],
    emptyNote: 'No registered users yet.',
  },
  {
    id: 'registrations',
    title: 'Registration Statistics',
    items: [
      { key: 'newUsersToday', label: 'New Users Today', tone: 'neutral' },
      { key: 'newUsersLast7Days', label: 'New Users in the Last 7 Days', tone: 'neutral' },
      { key: 'newUsersLast30Days', label: 'New Users in the Last 30 Days', tone: 'neutral' },
    ],
    emptyNote: 'No new registrations in the last 30 days.',
  },
  {
    id: 'demo',
    title: 'Demo Statistics',
    items: [
      { key: 'activeDemoSessions', label: 'Active Demo Sessions', tone: 'neutral' },
      { key: 'demoSessionsToday', label: 'Demo Sessions Started Today', tone: 'neutral' },
      { key: 'demoSessionsThisWeek', label: 'Demo Sessions Started This Week', tone: 'neutral' },
    ],
    emptyNote: 'No demo sessions right now.',
    // Truthful about the data source: demo sessions are deleted automatically once they expire
    // (Stage 3) and no history is kept, so "started" can only count sessions still stored.
    footnote: 'Expired demo sessions are deleted automatically, so "started" counts include only sessions that have not yet been cleaned up.',
  },
];

/** A whole-number count for display, with locale digit grouping (1,234). */
export function formatCount(value: number): string {
  return Number.isFinite(value) ? Math.round(value).toLocaleString('en-US') : '0';
}

/** True when every figure in the section is zero - the dashboard then shows the section's empty note. */
export function isSectionEmpty(section: DashboardSection, stats: AdminDashboardStats): boolean {
  return section.items.every(item => stats[item.key] === 0);
}

// ---- loading / error / refresh ---------------------------------------------------------------

export interface DashboardState {
  /** The most recent successful result. Kept while refreshing and after a failed refresh. */
  stats: AdminDashboardStats | null;
  loading: boolean;
  error: string;
  /** Epoch ms of the last successful load, for the "Updated" label. */
  updatedAt: number | null;
}

export type DashboardAction =
  | { type: 'load_started' }
  | { type: 'load_succeeded'; stats: AdminDashboardStats; at: number }
  | { type: 'load_failed'; message: string };

/** Loading on mount: nothing to show yet, so the page renders its first-load placeholder. */
export const initialDashboardState: DashboardState = { stats: null, loading: true, error: '', updatedAt: null };

export function dashboardReducer(state: DashboardState, action: DashboardAction): DashboardState {
  switch (action.type) {
    case 'load_started':
      // Refresh keeps the numbers on screen (no flash to empty) and clears the previous error.
      return { ...state, loading: true, error: '' };
    case 'load_succeeded':
      return { stats: action.stats, loading: false, error: '', updatedAt: action.at };
    case 'load_failed':
      // A failed refresh must not throw away the last good numbers; they are shown with the error.
      return { ...state, loading: false, error: action.message || 'Failed to load dashboard statistics' };
  }
}

/** First load, before any result exists - distinct from a refresh, which keeps showing old numbers. */
export function isInitialLoading(state: DashboardState): boolean {
  return state.loading && state.stats === null;
}
