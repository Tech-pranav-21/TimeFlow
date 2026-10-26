import React, { useCallback, useEffect, useState } from 'react';
import { Ban, RefreshCw, Search, ShieldCheck, ShieldOff, Trash2, UserCheck } from 'lucide-react';
import { Spinner } from '../components/ui/Spinner.js';
import { adminApi, type AdminUserSummary } from './adminApi.js';
import { AdminEmpty, AdminNotice } from './adminComponents.js';
import { AdminPage } from './AdminPage.js';
import type { AdminSection } from './adminRoute.js';
import { ADMIN_CARD, ADMIN_CONTROL, adminButton } from './adminStyles.js';
import { formatAccountAge, formatDate, formatDateTime } from './adminFormat.js';
import { BanModal, ConfirmModal, DeleteModal } from './AdminUserActionModals.js';
import { statusLabels, statusStyles } from './adminStatus.js';
import { AdminViewActivityLink } from './AdminViewActivityLink.js';

/**
 * TIMEFLOW-FIX-30 Stage 2: Admin User Management. Every action here (ban/unban/disable/
 * enable/delete) calls the backend's /api/admin/users/** endpoints, which are the actual
 * authority - this page only reflects what the backend allows and returns; it never decides
 * on its own that an action is permitted.
 */

type ActionKind = 'ban' | 'unban' | 'disable' | 'enable' | 'delete';

export interface AdminUsersPageProps {
  onNavigate: (section: AdminSection) => void;
  /** Stage 6: open the read-only User Activity view for this user. Changes nothing about the account. */
  onViewActivity: (userId: string) => void;
}

export const AdminUsersPage: React.FC<AdminUsersPageProps> = ({ onNavigate, onViewActivity }) => {
  const [users, setUsers] = useState<AdminUserSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [query, setQuery] = useState('');
  const [action, setAction] = useState<{ kind: ActionKind; user: AdminUserSummary } | null>(null);
  const [actionBusy, setActionBusy] = useState(false);
  const [actionError, setActionError] = useState('');

  const load = useCallback(async (q?: string) => {
    setLoading(true);
    setError('');
    try {
      setUsers(await adminApi.listUsers(q));
    } catch (e: any) {
      setError(e.message || 'Failed to load users');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  const handleSearchSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    load(query);
  };

  const closeAction = () => {
    if (actionBusy) return;
    setAction(null);
    setActionError('');
  };

  const runAction = async (fn: () => Promise<AdminUserSummary | void>) => {
    setActionBusy(true);
    setActionError('');
    try {
      const updated = await fn();
      if (updated) {
        setUsers(prev => prev.map(u => (u.id === updated.id ? updated : u)));
      } else if (action) {
        setUsers(prev => prev.filter(u => u.id !== action.user.id));
      }
      setAction(null);
    } catch (e: any) {
      setActionError(e.message || 'That action failed. Please try again.');
    } finally {
      setActionBusy(false);
    }
  };

  return (
    // Stage 5: title / signed-in line / Sign out are unchanged but now live in the shared header,
    // which also provides the Dashboard / Users navigation.
    <AdminPage title="User Management" section="users" onNavigate={onNavigate}>
      <form role="search" aria-label="Search users" onSubmit={handleSearchSubmit} className="flex flex-wrap gap-2 sm:flex-nowrap">
        <div className="relative min-w-0 flex-1 max-sm:basis-full">
          <Search aria-hidden="true" className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
          <input
            type="search"
            value={query}
            onChange={e => setQuery(e.target.value)}
            placeholder="Search by username or email"
            aria-label="Search by username or email"
            autoComplete="off"
            className={`${ADMIN_CONTROL} pl-9`}
          />
        </div>
        <button type="submit" className={adminButton('primary', 'md', 'max-sm:flex-1')}>
          Search
        </button>
        <button
          type="button"
          onClick={() => load(query)}
          className={adminButton('secondary', 'md', 'w-10 shrink-0 px-0 pointer-coarse:w-11')}
          aria-label="Refresh"
          title="Refresh the list"
        >
          <RefreshCw aria-hidden="true" className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} />
        </button>
      </form>

      {error && (
        <AdminNotice tone="danger" className="mt-4">
          <span>{error}</span>{' '}
          <button type="button" onClick={() => load(query)} className="font-semibold underline underline-offset-2 hover:text-white">
            Try again
          </button>
        </AdminNotice>
      )}

      <div className="mt-5">
        {loading && users.length === 0 ? (
          <p role="status" className="flex items-center justify-center gap-2 py-12 text-sm text-slate-300">
            <Spinner size="sm" />
            Loading users...
          </p>
        ) : users.length === 0 ? (
          error ? null : <AdminEmpty title="No users found." hint={query.trim() ? 'Try a different username or email address.' : undefined} />
        ) : (
          <>
            <p role="status" className="mb-3 text-sm text-slate-400">
              {users.length === 1 ? '1 user' : `${users.length} users`}
              {query.trim() ? ` matching "${query.trim()}"` : ''}
            </p>
            <ul className="grid grid-cols-1 gap-3 lg:grid-cols-2">
              {users.map(u => (
                <li key={u.id} className={`${ADMIN_CARD} flex flex-col p-4 sm:p-5`}>
                  <div className="flex items-start justify-between gap-3">
                    <div className="min-w-0">
                      <p className="truncate text-base font-semibold text-white">{u.username}</p>
                      <p className="truncate text-sm text-slate-400">{u.email}</p>
                    </div>
                    <span className={`shrink-0 ${statusStyles[u.status]}`}>{statusLabels[u.status]}</span>
                  </div>

                  <dl className="mb-4 mt-4 grid grid-cols-1 gap-2 text-sm sm:grid-cols-2">
                    <div className="flex items-baseline justify-between gap-3 sm:block">
                      <dt className="text-xs font-semibold uppercase tracking-wider text-slate-400">Created</dt>
                      <dd className="text-slate-100 sm:mt-0.5">{formatDate(u.createdAt)} · {formatAccountAge(u.createdAt)}</dd>
                    </div>
                    <div className="flex items-baseline justify-between gap-3 sm:block">
                      <dt className="text-xs font-semibold uppercase tracking-wider text-slate-400">Last login</dt>
                      <dd className="text-slate-100 sm:mt-0.5">{u.lastLoginAt ? formatDateTime(u.lastLoginAt) : 'Never'}</dd>
                    </div>
                    {u.status === 'TEMPORARILY_BANNED' && u.bannedUntil && (
                      <div className="flex items-baseline justify-between gap-3 sm:col-span-2 sm:block">
                        <dt className="text-xs font-semibold uppercase tracking-wider text-slate-400">Ban expires</dt>
                        <dd className="font-medium text-amber-300 sm:mt-0.5">{formatDateTime(u.bannedUntil)}</dd>
                      </div>
                    )}
                  </dl>

                  <UserActionRow
                    user={u}
                    onAction={kind => setAction({ kind, user: u })}
                    onViewActivity={onViewActivity}
                  />
                </li>
              ))}
            </ul>
          </>
        )}
      </div>

      {action?.kind === 'ban' && (
        <BanModal
          user={action.user}
          busy={actionBusy}
          error={actionError}
          onClose={closeAction}
          onConfirm={minutes => runAction(() => adminApi.banUser(action.user.id, minutes))}
        />
      )}
      {action?.kind === 'unban' && (
        <ConfirmModal
          title={`Unban ${action.user.username}?`}
          description="Their account becomes usable again immediately."
          confirmLabel="Unban"
          busy={actionBusy}
          error={actionError}
          onClose={closeAction}
          onConfirm={() => runAction(() => adminApi.unbanUser(action.user.id))}
        />
      )}
      {action?.kind === 'disable' && (
        <ConfirmModal
          title={`Disable ${action.user.username}?`}
          description="They won't be able to sign in or use their account until you re-enable it. Their data is kept."
          confirmLabel="Disable"
          tone="warning"
          busy={actionBusy}
          error={actionError}
          onClose={closeAction}
          onConfirm={() => runAction(() => adminApi.disableUser(action.user.id))}
        />
      )}
      {action?.kind === 'enable' && (
        <ConfirmModal
          title={`Re-enable ${action.user.username}?`}
          description="Their account becomes usable again immediately."
          confirmLabel="Enable"
          busy={actionBusy}
          error={actionError}
          onClose={closeAction}
          onConfirm={() => runAction(() => adminApi.enableUser(action.user.id))}
        />
      )}
      {action?.kind === 'delete' && (
        <DeleteModal
          user={action.user}
          busy={actionBusy}
          error={actionError}
          onClose={closeAction}
          onConfirm={() => runAction(async () => {
            await adminApi.deleteUser(action.user.id);
          })}
        />
      )}
    </AdminPage>
  );
};

/**
 * The row of actions on one user's card. The five account actions and their conditions are exactly
 * what the card rendered inline before Stage 6 (moved here unchanged so they can be rendered and
 * tested on their own); Stage 6 adds "View Activity" as the first, read-only entry.
 */
export const UserActionRow: React.FC<{
  user: AdminUserSummary;
  onAction: (kind: ActionKind) => void;
  onViewActivity: (userId: string) => void;
}> = ({ user: u, onAction, onViewActivity }) => (
  <div className="mt-auto flex flex-wrap gap-2 border-t border-slate-800 pt-4">
    <AdminViewActivityLink userId={u.id} username={u.username} onOpen={onViewActivity} />
    {u.status === 'ACTIVE' && <ActionButton subject={u.username} icon={Ban} label="Ban" onClick={() => onAction('ban')} />}
    {u.status === 'TEMPORARILY_BANNED' && <ActionButton subject={u.username} icon={ShieldCheck} label="Unban" onClick={() => onAction('unban')} />}
    {u.status === 'ACTIVE' && <ActionButton subject={u.username} icon={ShieldOff} label="Disable" onClick={() => onAction('disable')} />}
    {u.status === 'DISABLED' && <ActionButton subject={u.username} icon={UserCheck} label="Enable" onClick={() => onAction('enable')} />}
    {/* The destructive action sits apart from the routine ones, outlined in red, and says "Delete" in words. */}
    <ActionButton subject={u.username} icon={Trash2} label="Delete" danger onClick={() => onAction('delete')} className="sm:ml-auto" />
  </div>
);

const ActionButton: React.FC<{
  icon: React.ComponentType<{ className?: string }>;
  label: string;
  /** Whose card the button is on: gives every "Ban" / "Delete" on the page a distinct accessible name ("Ban alice"). */
  subject: string;
  danger?: boolean;
  className?: string;
  onClick: () => void;
}> = ({ icon: Icon, label, subject, danger, className, onClick }) => (
  <button type="button" aria-label={`${label} ${subject}`} onClick={onClick} className={adminButton(danger ? 'danger' : 'secondary', 'sm', className)}>
    <Icon aria-hidden="true" className="h-3.5 w-3.5" />
    {label}
  </button>
);
