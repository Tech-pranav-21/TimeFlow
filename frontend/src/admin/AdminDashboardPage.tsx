import React, { useCallback, useEffect, useReducer, useRef } from 'react';
import { RefreshCw } from 'lucide-react';
import { adminApi, type AdminDashboardStats } from './adminApi.js';
import { AdminNotice } from './adminComponents.js';
import { AdminPage } from './AdminPage.js';
import { ADMIN_CARD, ADMIN_SECTION_LABEL, adminButton } from './adminStyles.js';
import {
  DASHBOARD_SECTIONS,
  dashboardReducer,
  formatCount,
  initialDashboardState,
  isInitialLoading,
  isSectionEmpty,
  type DashboardState,
  type DashboardStatItem,
  type StatTone,
} from './adminDashboard.js';
import { adminPathForSection, isPlainLeftClick, type AdminSection } from './adminRoute.js';

/**
 * TIMEFLOW-FIX-30 Stage 5: the Admin Dashboard - a read-only overview of TimeFlow usage. Every
 * number comes from GET /api/admin/dashboard/stats (real database figures, computed by the
 * backend on each request); this page decides nothing about them, it only lays them out.
 * Styling reuses the Admin User Management page's own dark slate / indigo vocabulary - cards,
 * borders, status colours and the rose error box are the same classes - with no new design system.
 *
 * UI/UX pass: same figures, same sections, same refresh behaviour. The layout now uses the page width, the secondary text
 * is readable on the dark cards (slate-400, not slate-500) and the error is a shared notice with an icon.
 */

const valueTone: Record<StatTone, string> = {
  neutral: 'text-white',
  active: 'text-emerald-400',
  banned: 'text-amber-400',
  disabled: 'text-rose-400',
};

function formatUpdatedAt(epochMs: number): string {
  return new Date(epochMs).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
}

export interface AdminDashboardViewProps {
  state: DashboardState;
  onRefresh: () => void;
  /**
   * TIMEFLOW-FIX-30 Stage 8: when given, the Demo Statistics section gets a small "Manage demo sessions" link to
   * Admin Demo Management. Optional so every existing caller (and test) is unchanged.
   */
  onManageDemos?: () => void;
}

/** Everything below the page header. Pure props in, markup out - the container owns the data fetching. */
export const AdminDashboardView: React.FC<AdminDashboardViewProps> = ({ state, onRefresh, onManageDemos }) => {
  const { stats, loading, error, updatedAt } = state;
  const firstLoad = isInitialLoading(state);

  return (
    <div>
      <div className="mb-5 flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-slate-400" aria-live="polite">
          {firstLoad ? 'Loading statistics...' : updatedAt !== null ? `Updated ${formatUpdatedAt(updatedAt)}` : ''}
        </p>
        <button type="button" onClick={onRefresh} disabled={loading} className={adminButton('secondary')} aria-label="Refresh statistics">
          <RefreshCw aria-hidden="true" className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} />
          Refresh
        </button>
      </div>

      {error && (
        <AdminNotice tone="danger" className="mb-5">
          {error}
        </AdminNotice>
      )}

      {stats === null && !firstLoad ? (
        // The first load failed: nothing to show but the error above and the Refresh button.
        <p className="py-10 text-center text-sm text-slate-400">Statistics are unavailable right now.</p>
      ) : (
        <div className="space-y-8" aria-busy={firstLoad}>
          {DASHBOARD_SECTIONS.map(section => (
            <section key={section.id} aria-labelledby={`dashboard-${section.id}`}>
              <h2 id={`dashboard-${section.id}`} className={`${ADMIN_SECTION_LABEL} mb-3`}>
                {section.title}
              </h2>
              <div className={`grid grid-cols-2 gap-3 ${section.items.length === 4 ? 'sm:grid-cols-4' : 'sm:grid-cols-3'}`}>
                {section.items.map((item, i) => (
                  <StatCard
                    key={item.key}
                    item={item}
                    stats={stats}
                    // An odd last card spans both columns on a phone instead of leaving a hole.
                    wide={section.items.length % 2 === 1 && i === section.items.length - 1}
                  />
                ))}
              </div>
              {stats !== null && isSectionEmpty(section, stats) && (
                <p className="mt-3 text-sm text-slate-400">{section.emptyNote}</p>
              )}
              {section.footnote && <p className="mt-3 text-xs leading-snug text-slate-400">{section.footnote}</p>}
              {section.id === 'demo' && onManageDemos && (
                <a
                  href={adminPathForSection('demos')}
                  onClick={e => {
                    if (isPlainLeftClick(e)) {
                      e.preventDefault();
                      onManageDemos();
                    }
                  }}
                  className="mt-3 inline-block text-sm font-semibold text-brand-300 underline-offset-4 hover:text-brand-200 hover:underline"
                >
                  Manage demo sessions &rarr;
                </a>
              )}
            </section>
          ))}
        </div>
      )}
    </div>
  );
};

const StatCard: React.FC<{ item: DashboardStatItem; stats: AdminDashboardStats | null; wide: boolean }> = ({ item, stats, wide }) => (
  <div className={`${ADMIN_CARD} p-4 sm:p-5 ${wide ? 'col-span-2 sm:col-span-1' : ''}`}>
    <p className="text-sm leading-snug text-slate-300">{item.label}</p>
    {stats === null ? (
      <p className="mt-2 animate-pulse text-3xl font-semibold tabular-nums text-slate-700" aria-hidden="true">–</p>
    ) : (
      <p className={`mt-2 text-3xl font-semibold tabular-nums ${valueTone[item.tone]}`}>{formatCount(stats[item.key])}</p>
    )}
  </div>
);

export const AdminDashboardPage: React.FC<{ onNavigate: (section: AdminSection) => void }> = ({ onNavigate }) => {
  const [state, dispatch] = useReducer(dashboardReducer, initialDashboardState);
  // Only the most recent request may update the page: a slower, older response (e.g. from a
  // double refresh) must never overwrite newer numbers, and nothing updates after unmount.
  const latestRequest = useRef(0);

  const load = useCallback(async () => {
    const requestId = ++latestRequest.current;
    dispatch({ type: 'load_started' });
    try {
      const stats = await adminApi.getDashboardStats();
      if (requestId === latestRequest.current) {
        dispatch({ type: 'load_succeeded', stats, at: Date.now() });
      }
    } catch (e: any) {
      if (requestId === latestRequest.current) {
        dispatch({ type: 'load_failed', message: e?.message || 'Failed to load dashboard statistics' });
      }
    }
  }, []);

  useEffect(() => {
    load();
    return () => {
      latestRequest.current = -1;
    };
  }, [load]);

  return (
    <AdminPage title="Dashboard" section="dashboard" onNavigate={onNavigate}>
      <AdminDashboardView state={state} onRefresh={load} onManageDemos={() => onNavigate('demos')} />
    </AdminPage>
  );
};
