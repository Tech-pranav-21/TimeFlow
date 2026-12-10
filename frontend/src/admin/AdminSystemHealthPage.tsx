import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Activity, AlertTriangle, Ban, CheckCircle2, Circle, Layers, RefreshCw } from 'lucide-react';
import { adminApi, type AdminPoolMetrics } from './adminApi.js';
import { AdminPage } from './AdminPage.js';
import {
  INITIAL_SYSTEM_HEALTH_VIEW,
  STATUS_LABEL,
  createSystemHealthController,
  lastRefreshText,
  summarizeSystemHealth,
  type ComponentSummary,
  type DisplayStatus,
  type SystemHealthController,
  type SystemHealthView,
} from './adminSystemHealth.js';
import type { AdminSection } from './adminRoute.js';
import { ADMIN_CARD, ADMIN_SECTION_LABEL, adminButton } from './adminStyles.js';

/**
 * TIMEFLOW-FIX-30 Stage 9: Admin System Health - whether the backend and the database are working, read from
 * GET /api/admin/system-health (a real check, run by the backend on every request). The page decides nothing about
 * health: it words what the backend reports and never shows a component as healthy unless the backend said so (see
 * adminSystemHealth.ts).
 *
 * Refreshing is manual (a Refresh button; the check also runs once when the page opens) - no polling, so the status
 * never changes behind the administrator's back, and at most one request is in flight (the Refresh button does nothing
 * while a check is running). While a check runs the statuses read "Checking" rather than showing the previous result;
 * if a check fails, no status is shown at all - only the error and the time of the last successful refresh.
 *
 * Status is never colour alone: every status has a word, and an icon of its own shape.
 *
 * UI/UX pass: same checks, same wording, same rules (nothing is shown as healthy unless the backend said so). Only the
 * presentation changed: shared button and card styles, secondary text readable on the dark cards, and the failed-check
 * message uses the shared notice.
 */

const TONE: Record<DisplayStatus, { badge: string; panel: string }> = {
  healthy: {
    badge: 'bg-emerald-500/10 text-emerald-300 border-emerald-500/30',
    panel: 'bg-emerald-500/5 border-emerald-500/30',
  },
  degraded: {
    badge: 'bg-amber-500/10 text-amber-300 border-amber-500/30',
    panel: 'bg-amber-500/5 border-amber-500/30',
  },
  unhealthy: {
    badge: 'bg-rose-500/10 text-rose-300 border-rose-500/30',
    panel: 'bg-rose-500/5 border-rose-500/30',
  },
  unknown: {
    badge: 'bg-slate-800 text-slate-300 border-slate-600',
    panel: 'bg-slate-900 border-slate-700',
  },
};

// Icons are limited to ones the rest of the app already imports from lucide-react, so this page adds no new export the
// build could fail to find. Each status has its own shape (tick / triangle / slashed circle / empty circle), and the
// word beside it is what carries the meaning.
const ICON: Record<DisplayStatus, React.ComponentType<{ className?: string }>> = {
  healthy: CheckCircle2,
  degraded: AlertTriangle,
  unhealthy: Ban,
  unknown: Circle,
};

/** A status as an icon plus its word - the word is the information, the icon and colour only reinforce it. */
const StatusBadge: React.FC<{ status: DisplayStatus }> = ({ status }) => {
  const Icon = ICON[status];
  return (
    <span className={`inline-flex items-center gap-1.5 whitespace-nowrap rounded-full border px-2.5 py-1 text-xs font-semibold ${TONE[status].badge}`}>
      <Icon className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
      {STATUS_LABEL[status]}
    </span>
  );
};

export interface AdminSystemHealthViewProps {
  view: SystemHealthView;
  onRefresh: () => void;
  pool?: AdminPoolMetrics | null;
  poolError?: string | null;
  poolLoading?: boolean;
}

/** Everything below the page header. Pure props in, markup out - the container owns the request. */
export const AdminSystemHealthView: React.FC<AdminSystemHealthViewProps> = ({
  view,
  onRefresh,
  pool,
  poolError,
  poolLoading,
}) => {
  const loading = view.status === 'loading';
  const summary = view.status === 'ready' ? summarizeSystemHealth(view.data) : null;

  return (
    <div>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-slate-400" aria-live="polite">
          {lastRefreshText(view)}
        </p>
        <button
          type="button"
          // aria-disabled, not disabled: the button keeps keyboard focus while a check runs, and the click is ignored.
          aria-disabled={loading}
          onClick={() => {
            if (!loading) onRefresh();
          }}
          className={adminButton('secondary')}
        >
          <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} aria-hidden="true" />
          {loading ? 'Refreshing...' : 'Refresh'}
        </button>
      </div>

      <section aria-labelledby="health-overall-heading" aria-busy={loading} className="mt-4">
        <h2 id="health-overall-heading" className="sr-only">
          Overall status
        </h2>

        {view.status === 'loading' && (
          <div role="status" className={`${ADMIN_CARD} p-4 sm:p-5`}>
            <p className="text-sm font-semibold">Checking system health...</p>
            <p className="mt-1 text-sm text-slate-400">The backend and the database are being checked now.</p>
          </div>
        )}

        {view.status === 'error' && (
          <div role="alert" className="rounded-card border border-rose-500/30 bg-rose-500/10 p-4 sm:p-5">
            <p className="flex items-center gap-2 text-sm font-semibold text-rose-200">
              <AlertTriangle aria-hidden="true" className="h-4 w-4 shrink-0" />
              Could not check system health
            </p>
            <p className="mt-1 text-sm text-rose-200">{view.message}</p>
            <p className="mt-2 text-sm text-slate-300">
              The current status is unknown. Nothing is shown as healthy because no check has succeeded just now.
            </p>
            <button type="button" onClick={onRefresh} className={adminButton('secondary', 'md', 'mt-3')}>
              Try again
            </button>
          </div>
        )}

        {summary && (
          <div role="status" className={`rounded-card border p-4 sm:p-5 ${TONE[summary.overall].panel}`}>
            <div className="flex flex-wrap items-center gap-3">
              <StatusBadge status={summary.overall} />
              <p className="text-base font-semibold">Overall: {summary.label}</p>
            </div>
            <p className="mt-2 text-sm text-slate-300">{summary.headline}</p>
          </div>
        )}
      </section>

      {summary && (
        <>
          <ul className="mt-4 grid grid-cols-1 sm:grid-cols-2 gap-3" aria-label="Component status">
            {summary.components.map(component => (
              <li key={component.key}>
                <ComponentCard component={component} />
              </li>
            ))}
          </ul>

          <section aria-labelledby="health-info-heading" className={`mt-4 ${ADMIN_CARD} p-4 sm:p-5`}>
            <h2 id="health-info-heading" className={ADMIN_SECTION_LABEL}>
              Application
            </h2>
            <dl className="mt-3 grid grid-cols-1 gap-3 text-sm sm:grid-cols-3">
              <InfoItem label="Version" value={summary.version} />
              <InfoItem label="Uptime" value={summary.uptime} />
              <InfoItem label="Checked by the server at" value={summary.checkedAt} />
            </dl>
          </section>
        </>
      )}

      {loading && (
        <ul className="mt-4 grid grid-cols-1 sm:grid-cols-2 gap-3" aria-label="Component status (checking)">
          {['Backend', 'Database connectivity'].map(title => (
            <li key={title}>
              <div className={`${ADMIN_CARD} p-4 sm:p-5`}>
                <h3 className="text-sm font-semibold">{title}</h3>
                <p className="mt-2 inline-flex items-center gap-1.5 text-sm font-medium text-slate-300">
                  <RefreshCw className="h-4 w-4 animate-spin" aria-hidden="true" />
                  Checking...
                </p>
              </div>
            </li>
          ))}
        </ul>
      )}

      {(poolLoading || poolError || pool) && (
        <ConnectionPoolCard pool={pool ?? null} error={poolError ?? null} loading={Boolean(poolLoading)} />
      )}
    </div>
  );
};

const formatTimingPair = (summary?: { avgMs: number; maxMs: number }): string =>
  summary ? `${summary.avgMs} ms avg / ${summary.maxMs} ms max` : 'Not available';

const ConnectionPoolCard: React.FC<{
  pool: AdminPoolMetrics | null;
  error: string | null;
  loading: boolean;
}> = ({ pool, error, loading }) => (
  <section aria-labelledby="health-pool-heading" className={`mt-4 ${ADMIN_CARD} p-4 sm:p-5`}>
    <div className="flex flex-wrap items-center justify-between gap-2">
      <h2 id="health-pool-heading" className={ADMIN_SECTION_LABEL}>
        Connection Pool
      </h2>
      {pool?.available && (
        <span className="text-xs font-medium text-slate-300">
          Utilization: {pool.utilizationPercent ?? 0}%
        </span>
      )}
    </div>

    {loading && !pool && !error && (
      <p className="mt-3 inline-flex items-center gap-1.5 text-sm text-slate-300">
        <RefreshCw className="h-4 w-4 animate-spin" aria-hidden="true" />
        Loading connection pool metrics...
      </p>
    )}

    {error && (
      <p role="alert" className="mt-3 text-sm text-rose-200">
        Connection pool metrics unavailable: {error}
      </p>
    )}

    {!loading && !error && pool && !pool.available && (
      <p className="mt-3 text-sm text-slate-400">
        Connection pool metrics are currently unavailable.
      </p>
    )}

    {pool?.available && (
      <dl className="mt-3 grid grid-cols-2 gap-3 text-sm sm:grid-cols-4">
        <InfoItem label="Active connections" value={String(pool.activeConnections ?? 0)} />
        <InfoItem label="Idle connections" value={String(pool.idleConnections ?? 0)} />
        <InfoItem label="Total connections" value={String(pool.totalConnections ?? 0)} />
        <InfoItem label="Maximum pool size" value={String(pool.maximumPoolSize ?? 0)} />
        <InfoItem label="Pending threads" value={String(pool.pendingThreads ?? 0)} />
        <InfoItem label="Connection timeouts" value={String(pool.connectionTimeoutCount ?? 0)} />
        <InfoItem label="Acquisition time" value={formatTimingPair(pool.acquisitionTimeMs)} />
        <InfoItem label="Connection usage time" value={formatTimingPair(pool.usageTimeMs)} />
      </dl>
    )}
  </section>
);

const ComponentCard: React.FC<{ component: ComponentSummary }> = ({ component }) => {
  const Icon = component.key === 'database' ? Layers : Activity;
  const headingId = `health-${component.key}-heading`;
  return (
    <section aria-labelledby={headingId} className={`h-full rounded-card border p-4 sm:p-5 ${TONE[component.status].panel}`}>
      <div className="flex items-start justify-between gap-3">
        <h3 id={headingId} className="flex items-center gap-2 text-base font-semibold">
          <Icon className="h-4 w-4 shrink-0 text-slate-400" aria-hidden="true" />
          {component.title}
        </h3>
        <StatusBadge status={component.status} />
      </div>
      <p className="mt-3 text-sm text-slate-300">{component.detail}</p>
      {component.responseTime && (
        <dl className="mt-3 text-sm">
          <div className="flex gap-2">
            <dt className="text-slate-400">Response time</dt>
            <dd className="text-slate-100">{component.responseTime}</dd>
          </div>
        </dl>
      )}
    </section>
  );
};

const InfoItem: React.FC<{ label: string; value: string | null }> = ({ label, value }) => (
  <div>
    <dt className="text-slate-400">{label}</dt>
    <dd className="mt-0.5 break-words text-slate-100">{value ?? 'Not available'}</dd>
  </div>
);

export interface AdminSystemHealthPageProps {
  onNavigate: (section: AdminSection) => void;
}

export const AdminSystemHealthPage: React.FC<AdminSystemHealthPageProps> = ({ onNavigate }) => {
  const [view, setView] = useState<SystemHealthView>(INITIAL_SYSTEM_HEALTH_VIEW);
  const [pool, setPool] = useState<AdminPoolMetrics | null>(null);
  const [poolError, setPoolError] = useState<string | null>(null);
  const [poolLoading, setPoolLoading] = useState<boolean>(false);
  const controller = useRef<SystemHealthController | null>(null);
  const disposedRef = useRef<boolean>(false);

  const loadPoolMetrics = useCallback(() => {
    setPoolLoading(true);
    setPoolError(null);
    adminApi
      .getPoolMetrics()
      .then(data => {
        if (disposedRef.current) return;
        setPool(data);
        setPoolLoading(false);
      })
      .catch((e: unknown) => {
        if (disposedRef.current) return;
        setPool(null);
        setPoolError(e instanceof Error && e.message ? e.message : 'Unable to load pool metrics');
        setPoolLoading(false);
      });
  }, []);

  // One check when the page opens - and then only when the administrator asks. The controller allows a single request
  // at a time and ignores a response that arrives after the page was left (no state update on an unmounted page).
  useEffect(() => {
    disposedRef.current = false;
    const created = createSystemHealthController({
      load: () => adminApi.getSystemHealth(),
      now: () => Date.now(),
      onChange: setView,
    });
    controller.current = created;
    created.refresh();
    loadPoolMetrics();
    return () => {
      disposedRef.current = true;
      created.dispose();
      controller.current = null;
    };
  }, [loadPoolMetrics]);

  const refresh = useCallback(() => {
    if (controller.current?.refresh()) {
      loadPoolMetrics();
    }
  }, [loadPoolMetrics]);

  return (
    <AdminPage title="System Health" section="system-health" onNavigate={onNavigate}>
      <AdminSystemHealthView
        view={view}
        onRefresh={refresh}
        pool={pool}
        poolError={poolError}
        poolLoading={poolLoading}
      />
    </AdminPage>
  );
};
