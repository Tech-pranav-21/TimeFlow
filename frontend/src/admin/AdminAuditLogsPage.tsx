import React, { useEffect, useState } from 'react';
import { ChevronLeft, ChevronRight, Search } from 'lucide-react';
import { adminApi, type AuditAction, type AuditLogEntry, type AuditLogPage, type AuditResult } from './adminApi.js';
import { AdminEmpty, AdminNotice, AdminSkeletonRows } from './adminComponents.js';
import { AdminPage } from './AdminPage.js';
import {
  AUDIT_ACTIONS,
  AUDIT_RESULTS,
  INITIAL_AUDIT_VIEW,
  NO_AUDIT_FILTERS,
  auditEmptyMessage,
  auditPageSummary,
  auditResultTone,
  auditTargetLabel,
  canGoToNextPage,
  canGoToPreviousPage,
  formatAuditTimestamp,
  hasActiveAuditFilters,
  isAuditAction,
  isAuditResult,
  loadingView,
  queryForFilters,
  type AuditFilters,
  type AuditLogsView,
} from './adminAuditLogs.js';
import type { AdminSection } from './adminRoute.js';
import { ADMIN_CONTROL, ADMIN_FIELD_LABEL, ADMIN_TABLE_SCROLLER, ADMIN_TH, adminBadge, adminButton } from './adminStyles.js';

/**
 * TIMEFLOW-FIX-30 Stage 7: the Admin Audit Log viewer - a read-only table of administrative actions,
 * newest first, from GET /api/admin/audit-logs. It decides nothing about the records: filtering by action,
 * result and target user, and paging, are all done by the backend (database-side) - the page only holds the
 * current filters and page number and asks for exactly one page at a time. It never downloads the log and
 * never polls. Styling reuses the other admin pages' dark slate / indigo vocabulary; no charts - this is a
 * log viewer, not an analytics dashboard.
 *
 * Filters: the Action and Result selects apply as soon as they change; the target search applies on
 * Search / Enter (so typing does not fire a request per keystroke). Any filter change returns to page 1.
 *
 * UI/UX pass: same filters (same names, same values sent to the backend), same paging, same records. The table keeps its
 * natural column widths and scrolls sideways inside its own panel on a narrow screen instead of squeezing every column;
 * long emails, ids and details wrap instead of running out of the table; the result is a word ("SUCCESS" / "FAILURE"),
 * with the tint only reinforcing it.
 */

const RESULT_BADGE: Record<string, string> = {
  success: adminBadge('success'),
  failure: adminBadge('danger'),
  other: adminBadge('neutral'),
};

/** Long unbroken strings (an email, a uuid, a very long detail) wrap anywhere rather than widening the table. */
const WRAP = '[overflow-wrap:anywhere]';

export interface AdminAuditLogsViewProps {
  view: AuditLogsView;
  /** The filters currently applied to what is on screen. */
  filters: AuditFilters;
  /** The search box's text, which is applied only on Search / Enter. */
  targetDraft: string;
  onActionChange: (action: AuditAction | '') => void;
  onResultChange: (result: AuditResult | '') => void;
  onTargetDraftChange: (text: string) => void;
  onSearch: () => void;
  onClear: () => void;
  onPrevious: () => void;
  onNext: () => void;
  onRetry: () => void;
}

/** Everything below the page header. Pure props in, markup out - the container owns the data fetching. */
export const AdminAuditLogsView: React.FC<AdminAuditLogsViewProps> = ({
  view,
  filters,
  targetDraft,
  onActionChange,
  onResultChange,
  onTargetDraftChange,
  onSearch,
  onClear,
  onPrevious,
  onNext,
  onRetry,
}) => {
  const canClear = hasActiveAuditFilters(filters) || targetDraft.trim() !== '';
  const loading = view.status === 'loading';
  const shown: AuditLogPage | null = view.status === 'ready' ? view.data : view.status === 'loading' ? view.previous : null;

  return (
    <div>
      <form
        role="search"
        aria-label="Filter audit logs"
        onSubmit={e => {
          e.preventDefault();
          onSearch();
        }}
        className="grid items-end gap-3 sm:grid-cols-2 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_minmax(0,1.6fr)_auto]"
      >
        <label className="block">
          <span className={ADMIN_FIELD_LABEL}>Action</span>
          <select
            value={filters.action}
            onChange={e => onActionChange(isAuditAction(e.target.value) ? e.target.value : '')}
            className={ADMIN_CONTROL}
          >
            <option value="">All actions</option>
            {AUDIT_ACTIONS.map(action => (
              <option key={action} value={action}>
                {action}
              </option>
            ))}
          </select>
        </label>

        <label className="block">
          <span className={ADMIN_FIELD_LABEL}>Result</span>
          <select
            value={filters.result}
            onChange={e => onResultChange(isAuditResult(e.target.value) ? e.target.value : '')}
            className={ADMIN_CONTROL}
          >
            <option value="">All results</option>
            {AUDIT_RESULTS.map(result => (
              <option key={result} value={result}>
                {result === 'SUCCESS' ? 'Success' : 'Failure'}
              </option>
            ))}
          </select>
        </label>

        <label className="block sm:col-span-2 lg:col-span-1">
          <span className={ADMIN_FIELD_LABEL}>Target user</span>
          <input
            type="search"
            value={targetDraft}
            onChange={e => onTargetDraftChange(e.target.value)}
            maxLength={254}
            placeholder="Email or user ID"
            autoComplete="off"
            className={ADMIN_CONTROL}
          />
        </label>

        <div className="flex gap-2 sm:col-span-2 lg:col-span-1">
          <button type="submit" className={adminButton('primary')}>
            <Search aria-hidden="true" className="h-4 w-4" /> Search
          </button>
          <button type="button" onClick={onClear} disabled={!canClear} className={adminButton('secondary')}>
            Clear filters
          </button>
        </div>
      </form>

      <div className="mt-6">
        {view.status === 'error' && (
          <div>
            <AdminNotice tone="danger">{view.message}</AdminNotice>
            <button type="button" onClick={onRetry} className={adminButton('secondary', 'md', 'mt-3')}>
              Try again
            </button>
          </div>
        )}

        {loading && shown === null && <LoadingSkeleton />}

        {shown !== null && shown.items.length === 0 && !loading && <EmptyState filtered={hasActiveAuditFilters(filters)} />}

        {shown !== null && (shown.items.length > 0 || loading) && (
          <div aria-busy={loading} className={loading ? 'opacity-60 transition-opacity' : 'transition-opacity'}>
            {loading && (
              <p className="mb-2 text-sm text-slate-400" role="status">
                Loading audit logs...
              </p>
            )}
            {shown.items.length > 0 && <RecordsTable items={shown.items} />}
            <Pagination page={shown} loading={loading} onPrevious={onPrevious} onNext={onNext} />
          </div>
        )}
      </div>
    </div>
  );
};

const LoadingSkeleton: React.FC = () => (
  <div aria-busy="true">
    <p className="mb-3 text-sm text-slate-400" role="status">
      Loading audit logs...
    </p>
    <AdminSkeletonRows rows={5} />
  </div>
);

const EmptyState: React.FC<{ filtered: boolean }> = ({ filtered }) => {
  const { title, hint } = auditEmptyMessage(filtered);
  return <AdminEmpty title={title} hint={hint} />;
};

/**
 * A phone cannot show six columns, so below the md breakpoint the same table is laid out as one card per record: each cell
 * shows its column name (from data-label) beside its value. It is still the one table - same cells, same order, same
 * content - restyled with CSS, so nothing is rendered twice. Because a table that is no longer display:table loses its
 * meaning in some browsers, the table roles are stated explicitly.
 */
const CELL = 'px-3 py-3 max-md:grid max-md:grid-cols-[6rem_minmax(0,1fr)] max-md:items-baseline max-md:gap-2.5 max-md:p-0';
const CELL_LABEL =
  'max-md:before:font-sans max-md:before:text-xs max-md:before:font-semibold max-md:before:uppercase max-md:before:tracking-wider max-md:before:text-slate-400 ' +
  "max-md:before:content-[attr(data-label)]";

const RecordsTable: React.FC<{ items: AuditLogEntry[] }> = ({ items }) => (
  // role="region" + tabIndex: the table scrolls sideways on a narrow desktop window, so a keyboard user must be able to focus and scroll it.
  <div role="region" aria-label="Audit log records" tabIndex={0} className={ADMIN_TABLE_SCROLLER}>
    <table role="table" className="w-full text-left text-sm md:min-w-[56rem] max-md:block">
      <caption className="sr-only">Audit log records, newest first</caption>
      <thead role="rowgroup" className="bg-slate-900 max-md:sr-only">
        <tr role="row">
          <th scope="col" role="columnheader" className={ADMIN_TH}>Timestamp</th>
          <th scope="col" role="columnheader" className={ADMIN_TH}>Action</th>
          <th scope="col" role="columnheader" className={ADMIN_TH}>Admin</th>
          <th scope="col" role="columnheader" className={ADMIN_TH}>Target user</th>
          <th scope="col" role="columnheader" className={ADMIN_TH}>Result</th>
          <th scope="col" role="columnheader" className={ADMIN_TH}>Details</th>
        </tr>
      </thead>
      <tbody role="rowgroup" className="divide-y divide-slate-800 max-md:block">
        {items.map(entry => {
          const target = auditTargetLabel(entry);
          return (
            <tr key={entry.id} role="row" className="align-top hover:bg-slate-900/60 max-md:block max-md:space-y-1.5 max-md:p-3.5">
              <td role="cell" data-label="Timestamp" className={`whitespace-nowrap text-slate-200 max-md:whitespace-normal ${CELL} ${CELL_LABEL}`}>
                <time dateTime={entry.timestamp} title={entry.timestamp}>
                  {formatAuditTimestamp(entry.timestamp)}
                </time>
              </td>
              <td role="cell" data-label="Action" className={`whitespace-nowrap font-mono text-xs text-white max-md:whitespace-normal max-md:break-all ${CELL} ${CELL_LABEL}`}>{entry.action}</td>
              <td role="cell" data-label="Admin" className={`break-words text-slate-200 ${CELL} ${CELL_LABEL}`}>{entry.admin}</td>
              <td role="cell" data-label="Target user" className={`min-w-[16rem] max-w-[20rem] max-md:min-w-0 max-md:max-w-none ${WRAP} ${CELL} ${CELL_LABEL}`}>
                <div>
                  <div className="text-slate-100">{target.primary}</div>
                  {target.secondary && <div className="mt-0.5 font-mono text-xs text-slate-400">{target.secondary}</div>}
                </div>
              </td>
              <td role="cell" data-label="Result" className={`${CELL} ${CELL_LABEL}`}>
                <span className={`${RESULT_BADGE[auditResultTone(entry.result)]} max-md:justify-self-start`}>{entry.result}</span>
              </td>
              <td role="cell" data-label="Details" className={`min-w-[11rem] max-w-[24rem] text-slate-200 max-md:min-w-0 max-md:max-w-none ${WRAP} ${CELL} ${CELL_LABEL}`}>{entry.details ?? '—'}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  </div>
);

const Pagination: React.FC<{ page: AuditLogPage; loading: boolean; onPrevious: () => void; onNext: () => void }> = ({
  page,
  loading,
  onPrevious,
  onNext,
}) => (
  <nav aria-label="Audit log pages" className="mt-4 flex flex-wrap items-center justify-between gap-3">
    <p className="text-sm text-slate-400" aria-live="polite">
      {auditPageSummary(page)}
    </p>
    <div className="flex gap-2">
      <button type="button" onClick={onPrevious} disabled={loading || !canGoToPreviousPage(page)} className={adminButton('secondary')}>
        <ChevronLeft aria-hidden="true" className="h-4 w-4" /> Previous
      </button>
      <button type="button" onClick={onNext} disabled={loading || !canGoToNextPage(page)} className={adminButton('secondary')}>
        Next <ChevronRight aria-hidden="true" className="h-4 w-4" />
      </button>
    </div>
  </nav>
);

export interface AdminAuditLogsPageProps {
  onNavigate: (section: AdminSection) => void;
}

export const AdminAuditLogsPage: React.FC<AdminAuditLogsPageProps> = ({ onNavigate }) => {
  const [filters, setFilters] = useState<AuditFilters>(NO_AUDIT_FILTERS);
  const [targetDraft, setTargetDraft] = useState('');
  const [page, setPage] = useState(0);
  const [view, setView] = useState<AuditLogsView>(INITIAL_AUDIT_VIEW);
  // Bumped by Try again / a repeated Search, to ask for the same page again.
  const [reloadKey, setReloadKey] = useState(0);

  // One request per change of filters, page or reloadKey - and nothing else: no polling. Each run owns its own
  // `cancelled` flag, so a slow response for an older request can never overwrite a newer one, nor update after unmount.
  useEffect(() => {
    let cancelled = false;
    setView(loadingView);
    adminApi
      .getAuditLogs(queryForFilters(filters, page))
      .then(data => {
        if (!cancelled) setView({ status: 'ready', data });
      })
      .catch((e: unknown) => {
        if (!cancelled) {
          setView({ status: 'error', message: e instanceof Error && e.message ? e.message : 'Failed to load audit logs' });
        }
      });
    return () => {
      cancelled = true;
    };
  }, [filters, page, reloadKey]);

  const shown = view.status === 'ready' ? view.data : view.status === 'loading' ? view.previous : null;

  return (
    <AdminPage title="Audit Logs" section="audit-logs" onNavigate={onNavigate}>
        <AdminAuditLogsView
          view={view}
          filters={filters}
          targetDraft={targetDraft}
          onActionChange={action => {
            setFilters(f => ({ ...f, action }));
            setPage(0);
          }}
          onResultChange={result => {
            setFilters(f => ({ ...f, result }));
            setPage(0);
          }}
          onTargetDraftChange={setTargetDraft}
          onSearch={() => {
            setFilters(f => ({ ...f, target: targetDraft.trim() }));
            setPage(0);
            setReloadKey(k => k + 1);
          }}
          onClear={() => {
            setFilters(NO_AUDIT_FILTERS);
            setTargetDraft('');
            setPage(0);
          }}
          onPrevious={() => shown && canGoToPreviousPage(shown) && setPage(shown.page - 1)}
          onNext={() => shown && canGoToNextPage(shown) && setPage(shown.page + 1)}
          onRetry={() => setReloadKey(k => k + 1)}
        />
    </AdminPage>
  );
};
