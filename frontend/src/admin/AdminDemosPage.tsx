import React, { useEffect, useRef, useState } from 'react';
import { Eraser, RefreshCw } from 'lucide-react';
import { adminApi, type AdminDemoSession, type AdminDemoSummary } from './adminApi.js';
import { AdminEmpty, AdminNotice, AdminSkeletonRows } from './adminComponents.js';
import { AdminPage } from './AdminPage.js';
import { ConfirmModal } from './AdminUserActionModals.js';
import {
  INITIAL_DEMOS_VIEW,
  canCleanUp,
  cleanupSuccess,
  confirmCopy,
  demoActionError,
  demoListNote,
  demoStatusLabel,
  demoStatusTone,
  demoSummaryCards,
  emptyDemosMessage,
  formatDemoTime,
  formatRemaining,
  formatUpdatedAt,
  loadingDemosView,
  shortDemoId,
  shownDemos,
  terminateSuccess,
  type DemoFeedback,
  type DemosView,
  type PendingDemoAction,
} from './adminDemos.js';
import type { AdminSection } from './adminRoute.js';
import { ADMIN_CARD, ADMIN_TABLE_SCROLLER, ADMIN_TH, adminBadge, adminButton } from './adminStyles.js';

/**
 * TIMEFLOW-FIX-30 Stage 8: Admin Demo Management - the public demo sessions that currently exist, with a way to end
 * one early and to run the expired-session clean-up. Data comes from GET /api/admin/demos; the page decides nothing
 * about expiry (the backend applies the one Stage 3 rule and reports a status), and it shows only what the backend
 * sends: no email, username, token or hash exists in the response.
 *
 * Refreshing is manual (a Refresh button; the list also reloads after every action) - no polling. The remaining
 * time shown is as of the last refresh, and the page says when that was. Ending a session and cleaning up both ask
 * for confirmation first, then report success or failure in a banner.
 *
 * UI/UX pass: same data, same two confirmed actions, same wording. The sessions table now scrolls sideways inside its own
 * panel on a narrow screen (it used to push the whole page wider than the phone), that panel can be scrolled with the
 * keyboard, and the confirmations are the shared accessible dialog. "End session" stays a red-outlined button with its
 * words, and nothing is removed without a confirmation first.
 */

const STATUS_BADGE = {
  ok: adminBadge('success'),
  warning: adminBadge('warning'),
  expired: adminBadge('neutral'),
} as const;

const CARD_ACCENT: Record<string, string> = {
  active: 'text-emerald-400',
  expiringSoon: 'text-amber-300',
  expired: 'text-slate-300',
};

export interface AdminDemosViewProps {
  view: DemosView;
  pending: PendingDemoAction | null;
  /** An action (end / clean up) is in flight. */
  busy: boolean;
  feedback: DemoFeedback | null;
  onRefresh: () => void;
  onRequestTerminate: (id: string) => void;
  onRequestCleanup: () => void;
  onConfirm: () => void;
  onCancel: () => void;
  onDismissFeedback: () => void;
}

/** Everything below the page header. Pure props in, markup out - the container owns fetching and actions. */
export const AdminDemosView: React.FC<AdminDemosViewProps> = ({
  view,
  pending,
  busy,
  feedback,
  onRefresh,
  onRequestTerminate,
  onRequestCleanup,
  onConfirm,
  onCancel,
  onDismissFeedback,
}) => {
  const loading = view.status === 'loading';
  const shown = shownDemos(view);
  const copy = pending ? confirmCopy(pending) : null;

  return (
    <div>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-slate-400" aria-live="polite">
          {shown ? `Updated ${formatUpdatedAt(shown.loadedAt)}` : loading ? 'Loading...' : ''}
        </p>
        <div className="flex gap-2">
          <button type="button" onClick={onRefresh} disabled={loading || busy} className={adminButton('secondary')}>
            <RefreshCw aria-hidden="true" className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} /> Refresh
          </button>
          <button
            type="button"
            onClick={onRequestCleanup}
            disabled={loading || busy || !shown || !canCleanUp(shown.data.summary)}
            className={adminButton('secondary')}
          >
            <Eraser aria-hidden="true" className="h-4 w-4" /> Clean up expired
          </button>
        </div>
      </div>

      {feedback && (
        <AdminNotice tone={feedback.kind === 'error' ? 'danger' : 'success'} role={feedback.kind === 'error' ? 'alert' : 'status'} onDismiss={onDismissFeedback} className="mt-4">
          {feedback.message}
        </AdminNotice>
      )}

      {view.status === 'error' && (
        <div className="mt-4">
          <AdminNotice tone="danger">{view.message}</AdminNotice>
          <button type="button" onClick={onRefresh} className={adminButton('secondary', 'md', 'mt-3')}>
            Try again
          </button>
        </div>
      )}

      {loading && shown === null && <LoadingSkeleton />}

      {shown !== null && (
        <div aria-busy={loading} className={`mt-4 ${loading ? 'opacity-60 transition-opacity' : 'transition-opacity'}`}>
          <SummaryCards summary={shown.data.summary} />
          {shown.data.sessions.length === 0 ? (
            !loading && <EmptyState />
          ) : (
            <SessionsTable sessions={shown.data.sessions} disabled={loading || busy} onTerminate={onRequestTerminate} />
          )}
          {demoListNote(shown.data) && <p className="mt-3 text-sm text-slate-400">{demoListNote(shown.data)}</p>}
        </div>
      )}

      {pending && copy && (
        <ConfirmModal
          title={copy.title}
          description={copy.description}
          confirmLabel={copy.confirmLabel}
          tone="warning"
          busy={busy}
          onClose={onCancel}
          onConfirm={onConfirm}
        />
      )}
    </div>
  );
};

const SummaryCards: React.FC<{ summary: AdminDemoSummary }> = ({ summary }) => (
  <div className="mb-5 grid grid-cols-3 gap-3">
    {demoSummaryCards(summary).map(card => (
      <div key={card.key} className={`${ADMIN_CARD} p-3 sm:p-4`}>
        <div className="text-xs font-semibold uppercase tracking-wider text-slate-300">{card.label}</div>
        <div className={`mt-1.5 text-3xl font-semibold tabular-nums ${CARD_ACCENT[card.key]}`}>{card.value}</div>
        <div className="mt-1 text-xs leading-snug text-slate-400">{card.hint}</div>
      </div>
    ))}
  </div>
);

const LoadingSkeleton: React.FC = () => (
  <div className="mt-4" aria-busy="true">
    <p className="mb-3 text-sm text-slate-400" role="status">
      Loading demo sessions...
    </p>
    <AdminSkeletonRows rows={3} />
  </div>
);

const EmptyState: React.FC = () => {
  const { title, hint } = emptyDemosMessage();
  return <AdminEmpty title={title} hint={hint} />;
};

const SessionsTable: React.FC<{ sessions: AdminDemoSession[]; disabled: boolean; onTerminate: (id: string) => void }> = ({
  sessions,
  disabled,
  onTerminate,
}) => (
  // role="region" + tabIndex: the table can be wider than the screen, and a keyboard user must be able to scroll it.
  // "relative" keeps the visually hidden text inside the table from widening the page.
  <div role="region" aria-label="Demo sessions table" tabIndex={0} className={ADMIN_TABLE_SCROLLER}>
    <table className="w-full min-w-[52rem] text-left text-sm">
      <caption className="sr-only">Demo sessions, newest first</caption>
      <thead className="bg-slate-900">
        <tr>
          <th scope="col" className={ADMIN_TH}>Session</th>
          <th scope="col" className={ADMIN_TH}>Status</th>
          <th scope="col" className={ADMIN_TH}>Started</th>
          <th scope="col" className={ADMIN_TH}>Last activity</th>
          <th scope="col" className={ADMIN_TH}>Expires</th>
          <th scope="col" className={ADMIN_TH}>Time left (at refresh)</th>
          <th scope="col" className={ADMIN_TH}>
            <span className="sr-only">Actions</span>
          </th>
        </tr>
      </thead>
      <tbody className="divide-y divide-slate-800">
        {sessions.map(session => (
          <tr key={session.id} className="align-top hover:bg-slate-900/60">
            <td className="whitespace-nowrap px-4 py-3 font-mono text-xs text-white" title={session.id}>
              {shortDemoId(session.id)}
            </td>
            <td className="px-4 py-3">
              <span className={STATUS_BADGE[demoStatusTone(session.status)]}>{demoStatusLabel(session.status)}</span>
            </td>
            <td className="whitespace-nowrap px-4 py-3 text-slate-200">{formatDemoTime(session.createdAt)}</td>
            <td className="whitespace-nowrap px-4 py-3 text-slate-200">{formatDemoTime(session.lastActivityAt)}</td>
            <td className="whitespace-nowrap px-4 py-3 text-slate-200">
              <div>{formatDemoTime(session.expiresAt)}</div>
              <div className="mt-0.5 text-xs text-slate-400">Max lifetime: {formatDemoTime(session.maxLifetimeExpiresAt)}</div>
            </td>
            <td className="whitespace-nowrap px-4 py-3 text-slate-200">{session.status === 'EXPIRED' ? 'Expired' : formatRemaining(session.remainingSeconds)}</td>
            <td className="px-4 py-3 text-right">
              <button
                type="button"
                onClick={() => onTerminate(session.id)}
                disabled={disabled}
                aria-label={`End demo session ${shortDemoId(session.id)}`}
                className={adminButton('danger', 'sm')}
              >
                End session
              </button>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  </div>
);

export interface AdminDemosPageProps {
  onNavigate: (section: AdminSection) => void;
}

export const AdminDemosPage: React.FC<AdminDemosPageProps> = ({ onNavigate }) => {
  const [view, setView] = useState<DemosView>(INITIAL_DEMOS_VIEW);
  const [pending, setPending] = useState<PendingDemoAction | null>(null);
  const [busy, setBusy] = useState(false);
  const [feedback, setFeedback] = useState<DemoFeedback | null>(null);
  // Bumped by Refresh, Try again, and after every action, to load the list again.
  const [reloadKey, setReloadKey] = useState(0);
  const mounted = useRef(true);
  // A synchronous lock for "an action is in flight": unlike the `busy` state (which only changes on the next render and
  // is what disables the buttons), this closes the window in which a second confirm could slip in before that render.
  const inFlight = useRef(false);

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  // One request per reload - and nothing else: no polling. Each run owns its own `cancelled` flag, so a slow response
  // for an older request can never overwrite a newer one, nor update after unmount.
  useEffect(() => {
    let cancelled = false;
    setView(loadingDemosView);
    adminApi
      .getDemoSessions()
      .then(data => {
        if (!cancelled) setView({ status: 'ready', data, loadedAt: Date.now() });
      })
      .catch((e: unknown) => {
        if (!cancelled) {
          setView({ status: 'error', message: e instanceof Error && e.message ? e.message : 'Failed to load demo sessions' });
        }
      });
    return () => {
      cancelled = true;
    };
  }, [reloadKey]);

  const shown = shownDemos(view);

  const confirm = async () => {
    if (!pending || inFlight.current) return;
    inFlight.current = true;
    const action = pending;
    setBusy(true);
    try {
      if (action.kind === 'terminate') {
        await adminApi.terminateDemoSession(action.id);
        if (mounted.current) setFeedback(terminateSuccess(action.id));
      } else {
        const { removed } = await adminApi.cleanupDemoSessions();
        if (mounted.current) setFeedback(cleanupSuccess(removed));
      }
      if (mounted.current) setReloadKey(k => k + 1);
    } catch (e: unknown) {
      if (mounted.current) {
        const { staleList, ...message } = demoActionError(e);
        setFeedback(message);
        // "No longer exists" means the list on screen is out of date: refresh it.
        if (staleList) setReloadKey(k => k + 1);
      }
    } finally {
      inFlight.current = false;
      if (mounted.current) {
        setBusy(false);
        setPending(null);
      }
    }
  };

  return (
    <AdminPage title="Demo Sessions" section="demos" onNavigate={onNavigate}>
        <AdminDemosView
          view={view}
          pending={pending}
          busy={busy}
          feedback={feedback}
          onRefresh={() => setReloadKey(k => k + 1)}
          onRequestTerminate={id => {
            setFeedback(null);
            setPending({ kind: 'terminate', id });
          }}
          onRequestCleanup={() => {
            if (!shown) return;
            setFeedback(null);
            setPending({ kind: 'cleanup', expired: shown.data.summary.expired });
          }}
          onConfirm={confirm}
          onCancel={() => !busy && setPending(null)}
          onDismissFeedback={() => setFeedback(null)}
        />
    </AdminPage>
  );
};
