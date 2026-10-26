import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ArrowLeft } from 'lucide-react';
import { adminApi, type AdminUserActivity } from './adminApi.js';
import { AdminEmpty, AdminNotice } from './adminComponents.js';
import { AdminPage } from './AdminPage.js';
import { ADMIN_CARD, ADMIN_SECTION_LABEL, adminButton } from './adminStyles.js';
import {
  USAGE_ITEMS,
  activityStateForError,
  banExpiryToShow,
  isUsageEmpty,
  loadingActivityState,
  readyActivityState,
  type ActivityState,
} from './adminUserActivity.js';
import { formatAccountAge, formatDate, formatDateTime } from './adminFormat.js';
import { adminPathForSection, isPlainLeftClick, type AdminSection } from './adminRoute.js';
import { statusLabels, statusStyles } from './adminStatus.js';

/**
 * TIMEFLOW-FIX-30 Stage 6: Admin User Activity & Usage - one user's account information and usage
 * counts, read-only. Every figure comes from GET /api/admin/users/{id}/activity (real database
 * figures computed by the backend); this page decides nothing about them, it only lays them out.
 * Styling reuses the Admin User Management page's own dark slate / indigo vocabulary - the same
 * cards, borders, status badge and rose error box - with no new design system.
 *
 * It opens one user with one request when it mounts (and only again if the administrator presses
 * "Try again" after a failure): it never loads the user list and never polls.
 *
 * UI/UX pass: same data and states. The back link is a larger target, the secondary text is readable on the dark cards,
 * and the error / not-found states use the shared notice and empty-state pieces.
 */

export interface AdminUserActivityViewProps {
  state: ActivityState;
  onRetry: () => void;
  onBack: () => void;
}

/** Everything below the page header. Pure props in, markup out - the container owns the data fetching. */
export const AdminUserActivityView: React.FC<AdminUserActivityViewProps> = ({ state, onRetry, onBack }) => (
  <div>
    <BackLink onBack={onBack} />

    {state.status === 'loading' && <LoadingSkeleton />}

    {state.status === 'error' && (
      <div>
        <AdminNotice tone="danger">{state.message}</AdminNotice>
        <button type="button" onClick={onRetry} className={adminButton('secondary', 'md', 'mt-3')}>
          Try again
        </button>
      </div>
    )}

    {state.status === 'not_found' && <AdminEmpty role="alert" title="User not found" hint="This user does not exist. They may have been deleted." />}

    {state.status === 'ready' && <ActivityDetails activity={state.activity} />}
  </div>
);

const BackLink: React.FC<{ onBack: () => void }> = ({ onBack }) => (
  // A real anchor, like the header navigation: an ordinary click returns in place, a modified
  // click is left to the browser.
  <a
    href={adminPathForSection('users')}
    onClick={e => {
      if (!isPlainLeftClick(e)) return;
      e.preventDefault();
      onBack();
    }}
    className="-ml-2 mb-4 inline-flex items-center gap-1.5 rounded-control px-2 py-2 text-sm font-semibold text-slate-300 hover:bg-slate-800 hover:text-white"
  >
    <ArrowLeft aria-hidden="true" className="h-4 w-4" />
    Back to User Management
  </a>
);

const LoadingSkeleton: React.FC = () => (
  <div className="space-y-6" aria-busy="true">
    <p className="text-sm text-slate-400" aria-live="polite">
      Loading user activity...
    </p>
    <div className={`${ADMIN_CARD} space-y-3 p-5`}>
      {[0, 1, 2, 3].map(i => (
        <div key={i} className="h-3 animate-pulse rounded bg-slate-800" aria-hidden="true" />
      ))}
    </div>
    <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
      {USAGE_ITEMS.map(item => (
        <div key={item.key} className={`${ADMIN_CARD} p-4 sm:p-5`}>
          <p className="text-sm leading-snug text-slate-300">{item.label}</p>
          <p className="mt-2 animate-pulse text-3xl font-semibold tabular-nums text-slate-700" aria-hidden="true">
            –
          </p>
        </div>
      ))}
    </div>
  </div>
);

const ActivityDetails: React.FC<{ activity: AdminUserActivity }> = ({ activity }) => {
  const { user, usage } = activity;
  const banExpiry = banExpiryToShow(user);

  return (
    <div className="space-y-6">
      <section aria-labelledby="activity-user-information">
        <h2 id="activity-user-information" className={`${ADMIN_SECTION_LABEL} mb-3`}>
          User Information
        </h2>
        <div className={`${ADMIN_CARD} p-4 sm:p-5`}>
          <div className="flex items-start justify-between gap-3">
            <div className="min-w-0">
              <p className="text-xs font-semibold uppercase tracking-wider text-slate-400">Username</p>
              <p className="mt-0.5 truncate text-lg font-semibold">{user.username}</p>
            </div>
            <span className={`shrink-0 ${statusStyles[user.status]}`}>{statusLabels[user.status]}</span>
          </div>

          {/* The <dt> elements carry no classes of their own (tests read them as bare <dt>label</dt>); the look is set here. */}
          <dl className="mt-4 grid grid-cols-[auto_1fr] gap-x-6 gap-y-2.5 text-sm [&_dt]:text-slate-400 [&_dd]:min-w-0 [&_dd]:text-right [&_dd]:text-slate-100 sm:[&_dd]:text-left">
            <dt>Email</dt>
            <dd className="break-all">{user.email}</dd>
            <dt>Created</dt>
            <dd>
              {formatDate(user.createdAt)} · {formatAccountAge(user.createdAt)}
            </dd>
            <dt>Last Login</dt>
            <dd>{user.lastLoginAt ? formatDateTime(user.lastLoginAt) : 'Never'}</dd>
            {banExpiry && (
              <>
                <dt>Ban Expiry</dt>
                <dd className="font-medium text-amber-300!">{formatDateTime(banExpiry)}</dd>
              </>
            )}
          </dl>

          {user.demoSession && (
            <p className="mt-4 border-t border-slate-800 pt-3 text-sm leading-snug text-slate-400">
              This is a public demo session, not a registered account. Demo sessions and their data are deleted automatically
              when they expire.
            </p>
          )}
        </div>
      </section>

      <section aria-labelledby="activity-usage">
        <h2 id="activity-usage" className={`${ADMIN_SECTION_LABEL} mb-3`}>
          Usage
        </h2>
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
          {USAGE_ITEMS.map((item, i) => (
            <div
              key={item.key}
              // An odd last card spans both columns on a phone instead of leaving a hole.
              className={`${ADMIN_CARD} p-4 sm:p-5 ${
                USAGE_ITEMS.length % 2 === 1 && i === USAGE_ITEMS.length - 1 ? 'col-span-2 sm:col-span-1' : ''
              }`}
            >
              <p className="text-sm leading-snug text-slate-300">{item.label}</p>
              <p className="mt-2 text-3xl font-semibold tabular-nums text-white">{item.format(usage[item.key])}</p>
            </div>
          ))}
        </div>
        {isUsageEmpty(usage) && <p className="mt-3 text-sm text-slate-400">This user has not created any data yet.</p>}
      </section>
    </div>
  );
};

export interface AdminUserActivityPageProps {
  userId: string;
  onNavigate: (section: AdminSection) => void;
}

export const AdminUserActivityPage: React.FC<AdminUserActivityPageProps> = ({ userId, onNavigate }) => {
  const [state, setState] = useState<ActivityState>(loadingActivityState);
  // Only the most recent request may update the page: a slower, older response (a retry, or a
  // different user opened meanwhile) must never overwrite newer content, and nothing updates after unmount.
  const latestRequest = useRef(0);

  const load = useCallback(async () => {
    const requestId = ++latestRequest.current;
    setState(loadingActivityState);
    try {
      const activity = await adminApi.getUserActivity(userId);
      if (requestId === latestRequest.current) {
        setState(readyActivityState(activity));
      }
    } catch (e: unknown) {
      if (requestId === latestRequest.current) {
        setState(activityStateForError(e));
      }
    }
  }, [userId]);

  useEffect(() => {
    load();
    return () => {
      latestRequest.current = -1;
    };
  }, [load]);

  return (
    <AdminPage title="User Activity" section="users" onNavigate={onNavigate}>
      <AdminUserActivityView state={state} onRetry={load} onBack={() => onNavigate('users')} />
    </AdminPage>
  );
};
