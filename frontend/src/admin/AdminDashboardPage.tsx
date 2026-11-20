import React, { useCallback, useEffect, useReducer, useRef, useState } from 'react';
import {
  Activity,
  ArrowRight,
  BarChart3,
  CheckCircle2,
  Clock,
  History,
  Layers,
  RefreshCw,
  Server,
  ShieldCheck,
  TrendingUp,
  UserX,
  Users,
} from 'lucide-react';
import { Area, AreaChart, ResponsiveContainer, Tooltip, XAxis } from 'recharts';
import {
  adminApi,
  type AdminAnalyticsData,
  type AdminDashboardStats,
  type AdminOverviewExtra,
  type AdminSystemHealth,
} from './adminApi.js';
import { AdminNotice } from './adminComponents.js';
import { AdminPage } from './AdminPage.js';
import { ADMIN_CARD, ADMIN_SECTION_LABEL, adminBadge, adminButton } from './adminStyles.js';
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

const valueTone: Record<StatTone, string> = {
  neutral: 'text-white',
  active: 'text-emerald-400',
  banned: 'text-amber-400',
  disabled: 'text-rose-400',
};

function formatUpdatedAt(epochMs: number): string {
  return new Date(epochMs).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
}

function formatUptime(seconds?: number): string {
  if (!seconds || seconds <= 0) return '0m';
  const d = Math.floor(seconds / 86400);
  const h = Math.floor((seconds % 86400) / 3600);
  const m = Math.floor((seconds % 3600) / 60);
  if (d > 0) return `${d}d ${h}h`;
  if (h > 0) return `${h}h ${m}m`;
  return `${m}m`;
}

export interface AdminDashboardViewProps {
  state: DashboardState;
  onRefresh: () => void;
  onManageDemos?: () => void;
  extra?: AdminOverviewExtra | null;
  analytics?: AdminAnalyticsData | null;
  systemHealth?: AdminSystemHealth | null;
  onNavigateSection?: (section: AdminSection) => void;
}

export const AdminDashboardView: React.FC<AdminDashboardViewProps> = ({
  state,
  onRefresh,
  onManageDemos,
  extra,
  analytics,
  systemHealth,
  onNavigateSection,
}) => {
  const { stats, loading, error, updatedAt } = state;
  const firstLoad = isInitialLoading(state);

  return (
    <div>
      {/* Top Header / Update timestamp */}
      <div className="mb-5 flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-slate-400" aria-live="polite">
          {firstLoad ? 'Loading statistics...' : updatedAt !== null ? `Updated ${formatUpdatedAt(updatedAt)}` : ''}
        </p>
        <button
          type="button"
          onClick={onRefresh}
          disabled={loading}
          className={adminButton('secondary')}
          aria-label="Refresh statistics"
        >
          <RefreshCw aria-hidden="true" className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} />
          Refresh
        </button>
      </div>

      {error && (
        <AdminNotice tone="danger" className="mb-5">
          {error}
        </AdminNotice>
      )}

      {/* System Status Overview Banner */}
      {systemHealth && (
        <div className="mb-6 rounded-card border border-slate-800 bg-slate-900/60 p-4">
          <div className="flex flex-wrap items-center justify-between gap-4">
            <div className="flex items-center gap-3">
              <span className="flex h-10 w-10 items-center justify-center rounded-control bg-slate-800 text-brand-300">
                <Server className="h-5 w-5" />
              </span>
              <div>
                <div className="flex items-center gap-2">
                  <h3 className="text-sm font-semibold text-white">System Status Overview</h3>
                  <span
                    className={
                      systemHealth.status === 'UP'
                        ? adminBadge('success')
                        : systemHealth.status === 'DEGRADED'
                        ? adminBadge('warning')
                        : adminBadge('danger')
                    }
                  >
                    {systemHealth.status}
                  </span>
                </div>
                <p className="text-xs text-slate-400 mt-0.5">
                  Database: {systemHealth.database?.status || 'UP'}
                  {systemHealth.database?.responseTimeMs ? ` (${systemHealth.database.responseTimeMs}ms)` : ''} · Uptime: {formatUptime(systemHealth.uptimeSeconds)}
                </p>
              </div>
            </div>

            {onNavigateSection && (
              <button
                type="button"
                onClick={() => onNavigateSection('system-health')}
                className="inline-flex items-center gap-1.5 text-xs font-semibold text-brand-300 hover:text-brand-200"
              >
                Health Details <ArrowRight className="h-3.5 w-3.5" />
              </button>
            )}
          </div>
        </div>
      )}

      {/* Extra KPI Highlights (Inactive & Blocked Users) */}
      {extra && stats && (
        <div className="mb-6 grid grid-cols-2 gap-3 sm:grid-cols-4">
          <div className={`${ADMIN_CARD} p-4`}>
            <p className="text-xs font-medium text-slate-400">Inactive Users (&gt; 30d)</p>
            <p className="mt-1 text-2xl font-bold text-amber-400 tabular-nums">
              {formatCount(extra.inactiveUsers)}
            </p>
          </div>
          <div className={`${ADMIN_CARD} p-4`}>
            <p className="text-xs font-medium text-slate-400">Total Blocked Users</p>
            <p className="mt-1 text-2xl font-bold text-rose-400 tabular-nums">
              {formatCount(extra.blockedUsers)}
            </p>
          </div>
          <div className={`${ADMIN_CARD} p-4`}>
            <p className="text-xs font-medium text-slate-400">Verified Email Accounts</p>
            <p className="mt-1 text-2xl font-bold text-emerald-400 tabular-nums">
              {formatCount(extra.verifiedUsers)}
            </p>
          </div>
          <div className={`${ADMIN_CARD} p-4`}>
            <p className="text-xs font-medium text-slate-400">Active Demo Sessions</p>
            <p className="mt-1 text-2xl font-bold text-brand-300 tabular-nums">
              {formatCount(stats.activeDemoSessions)}
            </p>
          </div>
        </div>
      )}

      {/* Mini Trend Sparkline / Analytics Preview */}
      {analytics && analytics.registrationTrends && analytics.registrationTrends.length > 0 && (
        <div className={`${ADMIN_CARD} mb-8 p-4 sm:p-5`}>
          <div className="mb-3 flex items-center justify-between">
            <div className="flex items-center gap-2">
              <TrendingUp className="h-4 w-4 text-brand-400" />
              <h3 className="text-sm font-semibold text-white">Daily Registration Growth Trend</h3>
            </div>
            {onNavigateSection && (
              <button
                type="button"
                onClick={() => onNavigateSection('analytics')}
                className="inline-flex items-center gap-1 text-xs font-semibold text-brand-300 hover:text-brand-200"
              >
                Deep Analytics &rarr;
              </button>
            )}
          </div>
          <div className="h-32 w-full">
            <ResponsiveContainer width="100%" height="100%">
              <AreaChart data={analytics.registrationTrends.slice(-14)} margin={{ top: 5, right: 0, left: 0, bottom: 0 }}>
                <defs>
                  <linearGradient id="regGradient" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="5%" stopColor="#6366f1" stopOpacity={0.6} />
                    <stop offset="95%" stopColor="#6366f1" stopOpacity={0.0} />
                  </linearGradient>
                </defs>
                <XAxis dataKey="label" stroke="#64748b" fontSize={10} tickLine={false} />
                <Tooltip
                  contentStyle={{ backgroundColor: '#0f172a', borderColor: '#334155', borderRadius: '6px' }}
                  itemStyle={{ color: '#f8fafc', fontSize: '12px' }}
                />
                <Area type="monotone" dataKey="count" name="Signups" stroke="#6366f1" fillOpacity={1} fill="url(#regGradient)" />
              </AreaChart>
            </ResponsiveContainer>
          </div>
        </div>
      )}

      {stats === null && !firstLoad ? (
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
  const [extra, setExtra] = useState<AdminOverviewExtra | null>(null);
  const [analytics, setAnalytics] = useState<AdminAnalyticsData | null>(null);
  const [systemHealth, setSystemHealth] = useState<AdminSystemHealth | null>(null);
  const latestRequest = useRef(0);

  const load = useCallback(async () => {
    const requestId = ++latestRequest.current;
    dispatch({ type: 'load_started' });
    try {
      const [stats, extraData, analyticsData, healthData] = await Promise.allSettled([
        adminApi.getDashboardStats(),
        adminApi.getOverviewExtra(),
        adminApi.getAnalytics('14d'),
        adminApi.getSystemHealth(),
      ]);

      if (requestId === latestRequest.current) {
        if (stats.status === 'fulfilled') {
          dispatch({ type: 'load_succeeded', stats: stats.value, at: Date.now() });
        } else {
          dispatch({
            type: 'load_failed',
            message: (stats.reason as any)?.message || 'Failed to load dashboard statistics',
          });
        }

        if (extraData.status === 'fulfilled') {
          setExtra(extraData.value);
        }
        if (analyticsData.status === 'fulfilled') {
          setAnalytics(analyticsData.value);
        }
        if (healthData.status === 'fulfilled') {
          setSystemHealth(healthData.value);
        }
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
      <AdminDashboardView
        state={state}
        onRefresh={load}
        onManageDemos={() => onNavigate('demos')}
        extra={extra}
        analytics={analytics}
        systemHealth={systemHealth}
        onNavigateSection={onNavigate}
      />
    </AdminPage>
  );
};
