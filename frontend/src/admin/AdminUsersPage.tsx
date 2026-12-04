import React, { useCallback, useEffect, useState } from 'react';
import {
  Ban,
  Calendar,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Eye,
  Filter,
  Grid,
  List,
  RefreshCw,
  Search,
  ShieldCheck,
  ShieldOff,
  Trash2,
  UserCheck,
  UserX,
  Users,
  X,
} from 'lucide-react';
import { Spinner } from '../components/ui/Spinner.js';
import { adminApi, type AdminUserListResponse, type AdminUserSummary } from './adminApi.js';
import { AdminEmpty, AdminNotice } from './adminComponents.js';
import { AdminPage } from './AdminPage.js';
import type { AdminSection } from './adminRoute.js';
import { ADMIN_CARD, ADMIN_CONTROL, adminBadge, adminButton } from './adminStyles.js';
import { formatAccountAge, formatDate, formatDateTime } from './adminFormat.js';
import { BanModal, ConfirmModal, DeleteModal } from './AdminUserActionModals.js';
import { statusLabels, statusStyles } from './adminStatus.js';
import { AdminViewActivityLink } from './AdminViewActivityLink.js';
import { useAdminToast } from './AdminToastContext.js';

export type ActionKind = 'ban' | 'unban' | 'disable' | 'enable' | 'delete';

export interface AdminUsersPageProps {
  onNavigate: (section: AdminSection) => void;
  onViewActivity: (userId: string) => void;
}

const STATUS_FILTERS = [
  { id: 'ALL', label: 'All Statuses' },
  { id: 'ACTIVE', label: 'Active' },
  { id: 'TEMPORARILY_BANNED', label: 'Banned' },
  { id: 'DISABLED', label: 'Disabled' },
  { id: 'BLOCKED', label: 'Blocked (Banned / Disabled)' },
];

const DATE_FILTERS = [
  { id: 'ALL', label: 'All Time' },
  { id: 'TODAY', label: 'Registered Today' },
  { id: '7D', label: 'Last 7 Days' },
  { id: '30D', label: 'Last 30 Days' },
];

const SORT_OPTIONS = [
  { id: 'created_desc', label: 'Newest registered' },
  { id: 'created_asc', label: 'Oldest registered' },
  { id: 'login_desc', label: 'Recently active' },
  { id: 'login_asc', label: 'Least active' },
];

export const AdminUsersPage: React.FC<AdminUsersPageProps> = ({ onNavigate, onViewActivity }) => {
  const { showSuccess, showError } = useAdminToast();

  const [users, setUsers] = useState<AdminUserSummary[]>([]);
  const [totalUsers, setTotalUsers] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [page, setPage] = useState(0);
  const [pageSize, setPageSize] = useState(20);

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [query, setQuery] = useState('');
  const [searchInput, setSearchInput] = useState('');

  const [statusFilter, setStatusFilter] = useState('ALL');
  const [dateFilter, setDateFilter] = useState('ALL');
  const [sortOption, setSortOption] = useState('created_desc');
  const [viewMode, setViewMode] = useState<'cards' | 'table'>('table');

  const [action, setAction] = useState<{ kind: ActionKind; user: AdminUserSummary } | null>(null);
  const [actionBusy, setActionBusy] = useState(false);
  const [actionError, setActionError] = useState('');

  const [inspectedUser, setInspectedUser] = useState<AdminUserSummary | null>(null);

  const load = useCallback(async (
    q: string,
    st: string,
    df: string,
    sort: string,
    p: number,
    sz: number
  ) => {
    setLoading(true);
    setError('');
    try {
      let startDate: string | undefined;
      const now = new Date();
      if (df === 'TODAY') {
        const start = new Date(now.getFullYear(), now.getMonth(), now.getDate());
        startDate = start.toISOString();
      } else if (df === '7D') {
        const start = new Date(Date.now() - 7 * 24 * 60 * 60 * 1000);
        startDate = start.toISOString();
      } else if (df === '30D') {
        const start = new Date(Date.now() - 30 * 24 * 60 * 60 * 1000);
        startDate = start.toISOString();
      }

      let sortBy = 'createdAt';
      let sortDir: 'asc' | 'desc' = 'desc';
      if (sort === 'created_asc') {
        sortBy = 'createdAt';
        sortDir = 'asc';
      } else if (sort === 'login_desc') {
        sortBy = 'lastLoginAt';
        sortDir = 'desc';
      } else if (sort === 'login_asc') {
        sortBy = 'lastLoginAt';
        sortDir = 'asc';
      }

      const res = await adminApi.getPagedUsers({
        q: q.trim() || undefined,
        status: st !== 'ALL' ? st : undefined,
        startDate,
        sortBy,
        sortDir,
        page: p,
        size: sz,
      });

      setUsers(res.users);
      setTotalUsers(res.totalUsers);
      setTotalPages(res.totalPages);
    } catch (e: any) {
      setError(e.message || 'Failed to load users');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load(query, statusFilter, dateFilter, sortOption, page, pageSize);
  }, [load, query, statusFilter, dateFilter, sortOption, page, pageSize]);

  const handleSearchSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setPage(0);
    setQuery(searchInput);
  };

  const closeAction = () => {
    if (actionBusy) return;
    setAction(null);
    setActionError('');
  };

  const runAction = async (fn: () => Promise<AdminUserSummary | void>, successMsg: string) => {
    setActionBusy(true);
    setActionError('');
    try {
      const updated = await fn();
      if (updated) {
        setUsers(prev => prev.map(u => (u.id === updated.id ? updated : u)));
        if (inspectedUser?.id === updated.id) {
          setInspectedUser(updated);
        }
      } else if (action) {
        setUsers(prev => prev.filter(u => u.id !== action.user.id));
        setTotalUsers(t => Math.max(0, t - 1));
        if (inspectedUser?.id === action.user.id) {
          setInspectedUser(null);
        }
      }
      setAction(null);
      showSuccess(successMsg);
    } catch (e: any) {
      const err = e.message || 'That action failed. Please try again.';
      setActionError(err);
      showError(err);
    } finally {
      setActionBusy(false);
    }
  };

  return (
    <AdminPage title="User Management" section="users" onNavigate={onNavigate}>
      {/* Top Filter and Search Bar */}
      <div className="mb-5 space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <form role="search" aria-label="Search users" onSubmit={handleSearchSubmit} className="flex min-w-0 flex-1 max-w-lg items-center gap-2">
            <div className="relative min-w-0 flex-1">
              <Search aria-hidden="true" className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
              <input
                type="search"
                value={searchInput}
                onChange={e => setSearchInput(e.target.value)}
                placeholder="Search by username or email"
                aria-label="Search by username or email"
                autoComplete="off"
                className={`${ADMIN_CONTROL} pl-9`}
              />
            </div>
            <button type="submit" className={adminButton('primary', 'md')}>
              Search
            </button>
          </form>

          <div className="flex items-center gap-2">
            {/* View Mode Switcher */}
            <div className="flex rounded-control border border-slate-800 bg-slate-900/60 p-0.5">
              <button
                type="button"
                onClick={() => setViewMode('table')}
                className={`rounded-control p-1.5 transition-colors ${
                  viewMode === 'table' ? 'bg-slate-800 text-white' : 'text-slate-400 hover:text-white'
                }`}
                title="Table view"
                aria-label="Table view"
              >
                <List className="h-4 w-4" />
              </button>
              <button
                type="button"
                onClick={() => setViewMode('cards')}
                className={`rounded-control p-1.5 transition-colors ${
                  viewMode === 'cards' ? 'bg-slate-800 text-white' : 'text-slate-400 hover:text-white'
                }`}
                title="Card view"
                aria-label="Card view"
              >
                <Grid className="h-4 w-4" />
              </button>
            </div>

            <button
              type="button"
              onClick={() => load(query, statusFilter, dateFilter, sortOption, page, pageSize)}
              className={adminButton('secondary', 'md', 'w-10 shrink-0 px-0 pointer-coarse:w-11')}
              aria-label="Refresh"
              title="Refresh the list"
            >
              <RefreshCw aria-hidden="true" className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} />
            </button>
          </div>
        </div>

        {/* Filters Row */}
        <div className="flex flex-wrap items-center gap-2.5 pt-1">
          {/* Status Filter */}
          <select
            value={statusFilter}
            onChange={e => {
              setPage(0);
              setStatusFilter(e.target.value);
            }}
            className="rounded-control border border-slate-800 bg-slate-900/80 px-2.5 py-1.5 text-xs font-medium text-slate-200 hover:border-slate-700 focus:border-brand-500"
            aria-label="Filter by account status"
          >
            {STATUS_FILTERS.map(f => (
              <option key={f.id} value={f.id}>
                {f.label}
              </option>
            ))}
          </select>

          {/* Registration Date Filter */}
          <select
            value={dateFilter}
            onChange={e => {
              setPage(0);
              setDateFilter(e.target.value);
            }}
            className="rounded-control border border-slate-800 bg-slate-900/80 px-2.5 py-1.5 text-xs font-medium text-slate-200 hover:border-slate-700 focus:border-brand-500"
            aria-label="Filter by registration date"
          >
            {DATE_FILTERS.map(f => (
              <option key={f.id} value={f.id}>
                {f.label}
              </option>
            ))}
          </select>

          {/* Sort By */}
          <select
            value={sortOption}
            onChange={e => {
              setPage(0);
              setSortOption(e.target.value);
            }}
            className="rounded-control border border-slate-800 bg-slate-900/80 px-2.5 py-1.5 text-xs font-medium text-slate-200 hover:border-slate-700 focus:border-brand-500"
            aria-label="Sort users"
          >
            {SORT_OPTIONS.map(s => (
              <option key={s.id} value={s.id}>
                Sort: {s.label}
              </option>
            ))}
          </select>

          {(statusFilter !== 'ALL' || dateFilter !== 'ALL' || query) && (
            <button
              type="button"
              onClick={() => {
                setStatusFilter('ALL');
                setDateFilter('ALL');
                setQuery('');
                setSearchInput('');
                setPage(0);
              }}
              className="text-xs font-semibold text-slate-400 hover:text-white"
            >
              Clear filters
            </button>
          )}
        </div>
      </div>

      {error && (
        <AdminNotice tone="danger" className="mb-4">
          <span>{error}</span>{' '}
          <button
            type="button"
            onClick={() => load(query, statusFilter, dateFilter, sortOption, page, pageSize)}
            className="font-semibold underline underline-offset-2 hover:text-white"
          >
            Try again
          </button>
        </AdminNotice>
      )}

      {/* Main Content Area */}
      <div className="mt-4">
        {loading && users.length === 0 ? (
          <p role="status" className="flex items-center justify-center gap-2 py-12 text-sm text-slate-300">
            <Spinner size="sm" />
            Loading users...
          </p>
        ) : users.length === 0 ? (
          error ? null : (
            <AdminEmpty
              title="No users found."
              hint={query.trim() || statusFilter !== 'ALL' || dateFilter !== 'ALL' ? 'Try adjusting your search or filters.' : undefined}
            />
          )
        ) : (
          <>
            <div className="mb-3 flex items-center justify-between text-sm text-slate-400">
              <p role="status">
                {totalUsers === 1 ? '1 registered user' : `${totalUsers.toLocaleString()} registered users`}
                {query.trim() ? ` matching "${query.trim()}"` : ''}
              </p>
              <div className="flex items-center gap-2">
                <span className="text-xs text-slate-500">Per page:</span>
                <select
                  value={pageSize}
                  onChange={e => {
                    setPage(0);
                    setPageSize(Number(e.target.value));
                  }}
                  className="rounded-control border border-slate-800 bg-slate-900 px-2 py-1 text-xs text-slate-300"
                >
                  <option value={10}>10</option>
                  <option value={20}>20</option>
                  <option value={50}>50</option>
                </select>
              </div>
            </div>

            {/* Table View (desktop) / Card fallback (mobile) */}
            {viewMode === 'table' && (
              <div className={`${ADMIN_CARD} hidden overflow-hidden md:block`}>
                <div className="overflow-x-auto">
                  <table className="w-full text-left text-sm text-slate-200">
                    <thead className="border-b border-slate-800 bg-slate-900/80 text-xs uppercase tracking-wider text-slate-400">
                      <tr>
                        <th scope="col" className="px-4 py-3 sm:px-6">User</th>
                        <th scope="col" className="px-4 py-3 sm:px-6">Status</th>
                        <th scope="col" className="px-4 py-3 sm:px-6">Email Verified</th>
                        <th scope="col" className="px-4 py-3 sm:px-6">Created</th>
                        <th scope="col" className="px-4 py-3 sm:px-6">Last Active</th>
                        <th scope="col" className="px-4 py-3 text-right sm:px-6">Actions</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-800/60">
                      {users.map(u => (
                        <tr key={u.id} className="transition-colors hover:bg-slate-800/30">
                          <td className="px-4 py-3 sm:px-6">
                            <div className="min-w-0">
                              <button
                                type="button"
                                onClick={() => setInspectedUser(u)}
                                className="truncate font-semibold text-white hover:text-brand-300 hover:underline text-left block"
                              >
                                {u.username}
                              </button>
                              <p className="truncate text-xs text-slate-400">{u.email}</p>
                            </div>
                          </td>
                          <td className="whitespace-nowrap px-4 py-3 sm:px-6">
                            <span className={statusStyles[u.status]}>{statusLabels[u.status]}</span>
                          </td>
                          <td className="whitespace-nowrap px-4 py-3 sm:px-6 text-xs">
                            {u.emailVerified ? (
                              <span className="inline-flex items-center gap-1 text-emerald-400">
                                <CheckCircle2 className="h-3.5 w-3.5" /> Verified
                              </span>
                            ) : (
                              <span className="text-slate-500">Unverified</span>
                            )}
                          </td>
                          <td className="whitespace-nowrap px-4 py-3 text-xs text-slate-300 sm:px-6">
                            {formatDate(u.createdAt)}
                          </td>
                          <td className="whitespace-nowrap px-4 py-3 text-xs text-slate-300 sm:px-6">
                            {u.lastLoginAt ? formatDateTime(u.lastLoginAt) : 'Never'}
                          </td>
                          <td className="whitespace-nowrap px-4 py-3 text-right sm:px-6">
                            <div className="flex items-center justify-end gap-1.5">
                              <button
                                type="button"
                                onClick={() => setInspectedUser(u)}
                                className={adminButton('secondary', 'sm')}
                                title="View details"
                                aria-label={`View details for ${u.username}`}
                              >
                                <Eye className="h-3.5 w-3.5" />
                              </button>
                              <AdminViewActivityLink userId={u.id} username={u.username} onOpen={onViewActivity} />
                              {u.status === 'ACTIVE' && (
                                <ActionButton subject={u.username} icon={Ban} label="Ban" onClick={() => setAction({ kind: 'ban', user: u })} />
                              )}
                              {u.status === 'TEMPORARILY_BANNED' && (
                                <ActionButton subject={u.username} icon={ShieldCheck} label="Unban" onClick={() => setAction({ kind: 'unban', user: u })} />
                              )}
                              {u.status === 'ACTIVE' && (
                                <ActionButton subject={u.username} icon={ShieldOff} label="Disable" onClick={() => setAction({ kind: 'disable', user: u })} />
                              )}
                              {u.status === 'DISABLED' && (
                                <ActionButton subject={u.username} icon={UserCheck} label="Enable" onClick={() => setAction({ kind: 'enable', user: u })} />
                              )}
                              <ActionButton subject={u.username} icon={Trash2} label="Delete" danger onClick={() => setAction({ kind: 'delete', user: u })} />
                            </div>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            )}

            {/* Card Grid View (always on mobile, or when selected on desktop) */}
            <ul className={`grid grid-cols-1 gap-3 lg:grid-cols-2 ${viewMode === 'table' ? 'md:hidden' : ''}`}>
                {users.map(u => (
                  <li key={u.id} className={`${ADMIN_CARD} flex flex-col p-4 sm:p-5`}>
                    <div className="flex items-start justify-between gap-3">
                      <div className="min-w-0">
                        <button
                          type="button"
                          onClick={() => setInspectedUser(u)}
                          className="truncate text-base font-semibold text-white hover:text-brand-300 text-left block"
                        >
                          {u.username}
                        </button>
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

            {/* Pagination Controls */}
            {totalPages > 1 && (
              <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-slate-800 pt-4">
                <p className="text-xs text-slate-400">
                  Page {page + 1} of {totalPages}
                </p>
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => setPage(p => Math.max(0, p - 1))}
                    disabled={page <= 0 || loading}
                    className={adminButton('secondary', 'sm')}
                  >
                    <ChevronLeft className="h-4 w-4" /> Previous
                  </button>
                  <button
                    type="button"
                    onClick={() => setPage(p => p + 1)}
                    disabled={page + 1 >= totalPages || loading}
                    className={adminButton('secondary', 'sm')}
                  >
                    Next <ChevronRight className="h-4 w-4" />
                  </button>
                </div>
              </div>
            )}
          </>
        )}
      </div>

      {/* Individual User Detail Modal */}
      {inspectedUser && (
        <div
          role="dialog"
          aria-modal="true"
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4"
        >
          <div className={`${ADMIN_CARD} w-full max-w-lg p-6 space-y-4`}>
            <div className="flex items-start justify-between border-b border-slate-800 pb-3">
              <div>
                <h3 className="text-lg font-semibold text-white">{inspectedUser.username}</h3>
                <p className="text-xs text-slate-400">{inspectedUser.email}</p>
              </div>
              <button
                type="button"
                onClick={() => setInspectedUser(null)}
                className="text-slate-400 hover:text-white"
                aria-label="Close user modal"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <dl className="grid grid-cols-2 gap-3 text-sm">
              <div>
                <dt className="text-xs text-slate-400">Account Status</dt>
                <dd className="mt-1">
                  <span className={statusStyles[inspectedUser.status]}>{statusLabels[inspectedUser.status]}</span>
                </dd>
              </div>

              <div>
                <dt className="text-xs text-slate-400">Email Verification</dt>
                <dd className="mt-1 text-xs">
                  {inspectedUser.emailVerified ? (
                    <span className="inline-flex items-center gap-1 text-emerald-400 font-medium">
                      <CheckCircle2 className="h-3.5 w-3.5" /> Verified
                    </span>
                  ) : (
                    <span className="text-slate-400">Pending OTP Verification</span>
                  )}
                </dd>
              </div>

              <div className="col-span-2">
                <dt className="text-xs text-slate-400">User ID</dt>
                <dd className="mt-0.5 font-mono text-xs text-slate-300">{inspectedUser.id}</dd>
              </div>

              <div>
                <dt className="text-xs text-slate-400">Registered</dt>
                <dd className="mt-0.5 text-xs text-slate-200">
                  {formatDate(inspectedUser.createdAt)} ({formatAccountAge(inspectedUser.createdAt)})
                </dd>
              </div>

              <div>
                <dt className="text-xs text-slate-400">Last Login Activity</dt>
                <dd className="mt-0.5 text-xs text-slate-200">
                  {inspectedUser.lastLoginAt ? formatDateTime(inspectedUser.lastLoginAt) : 'Never'}
                </dd>
              </div>

              {inspectedUser.status === 'TEMPORARILY_BANNED' && inspectedUser.bannedUntil && (
                <div className="col-span-2 rounded-control bg-amber-500/10 p-3 border border-amber-500/30">
                  <dt className="text-xs font-semibold text-amber-300">Ban Active Until</dt>
                  <dd className="mt-0.5 text-xs text-amber-200">{formatDateTime(inspectedUser.bannedUntil)}</dd>
                </div>
              )}
            </dl>

            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-slate-800 pt-4">
              <AdminViewActivityLink
                userId={inspectedUser.id}
                username={inspectedUser.username}
                onOpen={id => {
                  setInspectedUser(null);
                  onViewActivity(id);
                }}
              />

              <div className="flex items-center gap-2">
                {inspectedUser.status === 'ACTIVE' && (
                  <ActionButton
                    subject={inspectedUser.username}
                    icon={Ban}
                    label="Ban"
                    onClick={() => {
                      const u = inspectedUser;
                      setInspectedUser(null);
                      setAction({ kind: 'ban', user: u });
                    }}
                  />
                )}
                {inspectedUser.status === 'TEMPORARILY_BANNED' && (
                  <ActionButton
                    subject={inspectedUser.username}
                    icon={ShieldCheck}
                    label="Unban"
                    onClick={() => {
                      const u = inspectedUser;
                      setInspectedUser(null);
                      setAction({ kind: 'unban', user: u });
                    }}
                  />
                )}
                {inspectedUser.status === 'ACTIVE' && (
                  <ActionButton
                    subject={inspectedUser.username}
                    icon={ShieldOff}
                    label="Disable"
                    onClick={() => {
                      const u = inspectedUser;
                      setInspectedUser(null);
                      setAction({ kind: 'disable', user: u });
                    }}
                  />
                )}
                {inspectedUser.status === 'DISABLED' && (
                  <ActionButton
                    subject={inspectedUser.username}
                    icon={UserCheck}
                    label="Enable"
                    onClick={() => {
                      const u = inspectedUser;
                      setInspectedUser(null);
                      setAction({ kind: 'enable', user: u });
                    }}
                  />
                )}
                <ActionButton
                  subject={inspectedUser.username}
                  icon={Trash2}
                  label="Delete"
                  danger
                  onClick={() => {
                    const u = inspectedUser;
                    setInspectedUser(null);
                    setAction({ kind: 'delete', user: u });
                  }}
                />
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Action Modals */}
      {action?.kind === 'ban' && (
        <BanModal
          user={action.user}
          busy={actionBusy}
          error={actionError}
          onClose={closeAction}
          onConfirm={minutes =>
            runAction(
              () => adminApi.banUser(action.user.id, minutes),
              `${action.user.username} has been temporarily banned.`
            )
          }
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
          onConfirm={() =>
            runAction(
              () => adminApi.unbanUser(action.user.id),
              `${action.user.username} has been unbanned.`
            )
          }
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
          onConfirm={() =>
            runAction(
              () => adminApi.disableUser(action.user.id),
              `${action.user.username}'s account has been disabled.`
            )
          }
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
          onConfirm={() =>
            runAction(
              () => adminApi.enableUser(action.user.id),
              `${action.user.username}'s account has been re-enabled.`
            )
          }
        />
      )}
      {action?.kind === 'delete' && (
        <DeleteModal
          user={action.user}
          busy={actionBusy}
          error={actionError}
          onClose={closeAction}
          onConfirm={() =>
            runAction(async () => {
              await adminApi.deleteUser(action.user.id);
            }, `${action.user.username} has been permanently deleted.`)
          }
        />
      )}
    </AdminPage>
  );
};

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
    <ActionButton subject={u.username} icon={Trash2} label="Delete" danger onClick={() => onAction('delete')} className="sm:ml-auto" />
  </div>
);

const ActionButton: React.FC<{
  icon: React.ComponentType<{ className?: string }>;
  label: string;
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
