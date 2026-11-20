import React, { useCallback, useEffect, useState } from 'react';
import {
  Activity,
  AlertCircle,
  Ban,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Filter,
  History,
  LogIn,
  RefreshCw,
  Search,
  ShieldCheck,
  UserCheck,
  UserPlus,
  Users,
} from 'lucide-react';
import { adminApi, type PlatformActivityItem, type PlatformActivityResponse } from './adminApi.js';
import { AdminEmpty, AdminNotice } from './adminComponents.js';
import { AdminPage } from './AdminPage.js';
import { ADMIN_CARD, ADMIN_CONTROL, ADMIN_SECTION_LABEL, adminBadge, adminButton } from './adminStyles.js';
import { formatDateTime } from './adminFormat.js';
import type { AdminSection } from './adminRoute.js';

const EVENT_TYPES = [
  { id: 'ALL', label: 'All Activities' },
  { id: 'REGISTRATION', label: 'Registrations' },
  { id: 'LOGIN', label: 'Logins' },
  { id: 'VERIFICATION', label: 'Email Verifications' },
  { id: 'BLOCK', label: 'Bans & Disables' },
  { id: 'UNBLOCK', label: 'Unbans & Enables' },
  { id: 'ADMIN_ACTION', label: 'Admin Actions' },
];

export const AdminActivityPage: React.FC<{ onNavigate: (section: AdminSection) => void }> = ({ onNavigate }) => {
  const [items, setItems] = useState<PlatformActivityItem[]>([]);
  const [totalItems, setTotalItems] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [typeFilter, setTypeFilter] = useState('ALL');
  const [search, setSearch] = useState('');
  const [searchInput, setSearchInput] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [selectedItem, setSelectedItem] = useState<PlatformActivityItem | null>(null);

  const load = useCallback(async (p: number, t: string, s: string, sz: number) => {
    setLoading(true);
    setError('');
    try {
      const res = await adminApi.getActivityFeed({
        page: p,
        type: t === 'ALL' ? undefined : t,
        search: s.trim() ? s.trim() : undefined,
        size: sz,
      });
      setItems(res.items);
      setTotalItems(res.totalItems);
      setTotalPages(res.totalPages);
    } catch (e: any) {
      setError(e.message || 'Failed to load platform activity.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load(page, typeFilter, search, size);
  }, [load, page, typeFilter, search, size]);

  const handleSearchSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setPage(0);
    setSearch(searchInput);
  };

  const handleTypeChange = (t: string) => {
    setPage(0);
    setTypeFilter(t);
  };

  const getEventIcon = (type: string) => {
    switch (type) {
      case 'REGISTRATION':
        return <UserPlus className="h-4 w-4 text-brand-400" />;
      case 'LOGIN':
        return <LogIn className="h-4 w-4 text-emerald-400" />;
      case 'VERIFICATION':
        return <CheckCircle2 className="h-4 w-4 text-indigo-400" />;
      case 'BLOCK':
        return <Ban className="h-4 w-4 text-rose-400" />;
      case 'UNBLOCK':
        return <UserCheck className="h-4 w-4 text-emerald-400" />;
      default:
        return <ShieldCheck className="h-4 w-4 text-amber-400" />;
    }
  };

  const getBadgeStyle = (type: string, result: string) => {
    if (result === 'FAILURE') return adminBadge('danger');
    switch (type) {
      case 'REGISTRATION':
        return adminBadge('primary');
      case 'LOGIN':
        return adminBadge('success');
      case 'VERIFICATION':
        return adminBadge('info');
      case 'BLOCK':
        return adminBadge('warning');
      case 'UNBLOCK':
        return adminBadge('success');
      default:
        return adminBadge('neutral');
    }
  };

  return (
    <AdminPage title="User Activity Monitoring" section="activity" onNavigate={onNavigate}>
      {/* Top Filter Bar */}
      <div className="mb-6 space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <form onSubmit={handleSearchSubmit} className="flex min-w-0 flex-1 max-w-md items-center gap-2">
            <div className="relative flex-1">
              <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
              <input
                type="search"
                value={searchInput}
                onChange={e => setSearchInput(e.target.value)}
                placeholder="Search user email or action..."
                className={`${ADMIN_CONTROL} pl-9`}
              />
            </div>
            <button type="submit" className={adminButton('primary', 'md')}>
              Search
            </button>
          </form>

          <button
            type="button"
            onClick={() => load(page, typeFilter, search, size)}
            disabled={loading}
            className={adminButton('secondary')}
            aria-label="Refresh activity"
          >
            <RefreshCw aria-hidden="true" className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} />
            Refresh
          </button>
        </div>

        {/* Filter Pills */}
        <div className="flex flex-wrap items-center gap-1.5 overflow-x-auto py-1">
          {EVENT_TYPES.map(t => (
            <button
              key={t.id}
              type="button"
              onClick={() => handleTypeChange(t.id)}
              className={`rounded-control px-3 py-1.5 text-xs font-semibold transition-colors ${
                typeFilter === t.id
                  ? 'bg-brand-500 text-white shadow-sm'
                  : 'border border-slate-800 bg-slate-900/60 text-slate-400 hover:text-white'
              }`}
            >
              {t.label}
            </button>
          ))}
        </div>
      </div>

      {error && (
        <AdminNotice tone="danger" className="mb-6">
          {error}
        </AdminNotice>
      )}

      {/* Activity Timeline Table */}
      <div className={`${ADMIN_CARD} overflow-hidden`}>
        {loading && items.length === 0 ? (
          <div className="p-8 text-center text-sm text-slate-400 animate-pulse">
            Loading activity stream...
          </div>
        ) : items.length === 0 ? (
          <div className="p-8">
            <AdminEmpty
              title="No activity records found"
              hint={search || typeFilter !== 'ALL' ? 'Try clearing your search or filter.' : 'Platform events will appear here as they occur.'}
            />
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm text-slate-200">
              <thead className="border-b border-slate-800 bg-slate-900/80 text-xs uppercase tracking-wider text-slate-400">
                <tr>
                  <th scope="col" className="px-4 py-3 sm:px-6">Event</th>
                  <th scope="col" className="px-4 py-3 sm:px-6">User / Actor</th>
                  <th scope="col" className="px-4 py-3 sm:px-6">Category</th>
                  <th scope="col" className="px-4 py-3 sm:px-6">Details</th>
                  <th scope="col" className="px-4 py-3 sm:px-6">Time</th>
                  <th scope="col" className="px-4 py-3 text-right sm:px-6">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800/60">
                {items.map(item => (
                  <tr
                    key={item.id}
                    onClick={() => setSelectedItem(item)}
                    className="cursor-pointer transition-colors hover:bg-slate-800/40"
                  >
                    <td className="whitespace-nowrap px-4 py-3.5 sm:px-6">
                      <div className="flex items-center gap-2.5">
                        <span className="flex h-7 w-7 items-center justify-center rounded-control bg-slate-800">
                          {getEventIcon(item.type)}
                        </span>
                        <span className="font-semibold text-white">{item.type}</span>
                      </div>
                    </td>
                    <td className="px-4 py-3.5 sm:px-6">
                      <div className="min-w-0">
                        <p className="truncate font-medium text-slate-100">{item.userEmail}</p>
                        {item.username && (
                          <p className="truncate text-xs text-slate-400">@{item.username}</p>
                        )}
                      </div>
                    </td>
                    <td className="whitespace-nowrap px-4 py-3.5 text-xs text-slate-400 sm:px-6">
                      {item.category}
                    </td>
                    <td className="max-w-xs truncate px-4 py-3.5 text-xs text-slate-300 sm:px-6">
                      {item.details}
                    </td>
                    <td className="whitespace-nowrap px-4 py-3.5 text-xs text-slate-400 sm:px-6">
                      {formatDateTime(item.timestamp)}
                    </td>
                    <td className="whitespace-nowrap px-4 py-3.5 text-right sm:px-6">
                      <span className={getBadgeStyle(item.type, item.result)}>
                        {item.result}
                      </span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {/* Pagination Footer */}
        {totalItems > 0 && (
          <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-800 px-4 py-3 sm:px-6">
            <p className="text-xs text-slate-400">
              Showing page {page + 1} of {Math.max(1, totalPages)} ({totalItems.toLocaleString()} total events)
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
      </div>

      {/* Detail Modal */}
      {selectedItem && (
        <div
          role="dialog"
          aria-modal="true"
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4"
        >
          <div className={`${ADMIN_CARD} w-full max-w-lg p-6 space-y-4`}>
            <div className="flex items-center justify-between border-b border-slate-800 pb-3">
              <div className="flex items-center gap-2">
                {getEventIcon(selectedItem.type)}
                <h3 className="text-base font-semibold text-white">Event Details</h3>
              </div>
              <span className={getBadgeStyle(selectedItem.type, selectedItem.result)}>
                {selectedItem.result}
              </span>
            </div>

            <dl className="grid grid-cols-2 gap-3 text-sm">
              <div>
                <dt className="text-xs text-slate-400">Event Type</dt>
                <dd className="font-medium text-white">{selectedItem.type}</dd>
              </div>
              <div>
                <dt className="text-xs text-slate-400">Category</dt>
                <dd className="font-medium text-white">{selectedItem.category}</dd>
              </div>
              <div className="col-span-2">
                <dt className="text-xs text-slate-400">User / Identity</dt>
                <dd className="font-medium text-white break-all">{selectedItem.userEmail}</dd>
              </div>
              {selectedItem.userId && (
                <div className="col-span-2">
                  <dt className="text-xs text-slate-400">User ID</dt>
                  <dd className="font-mono text-xs text-slate-300 break-all">{selectedItem.userId}</dd>
                </div>
              )}
              <div className="col-span-2">
                <dt className="text-xs text-slate-400">Timestamp</dt>
                <dd className="text-slate-300">{formatDateTime(selectedItem.timestamp)}</dd>
              </div>
              <div className="col-span-2 rounded-control bg-slate-900/80 p-3 border border-slate-800">
                <dt className="text-xs font-semibold text-slate-400">Details</dt>
                <dd className="mt-1 text-sm text-slate-200">{selectedItem.details}</dd>
              </div>
            </dl>

            <div className="flex justify-end pt-2">
              <button
                type="button"
                onClick={() => setSelectedItem(null)}
                className={adminButton('secondary', 'md')}
              >
                Close
              </button>
            </div>
          </div>
        </div>
      )}
    </AdminPage>
  );
};
