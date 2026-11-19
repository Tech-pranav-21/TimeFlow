import React, { useState, useEffect, useCallback } from 'react';
import {
  MessageSquare,
  Paperclip,
  Save,
  X,
  ChevronRight,
  RefreshCw,
  Search,
} from 'lucide-react';
import { adminApi } from './adminApi.js';
import { AdminPage } from './AdminPage.js';
import type { AdminSection } from './adminRoute.js';
import { ADMIN_CARD, adminButton, adminBadge, ADMIN_CONTROL, ADMIN_TABLE_SCROLLER, ADMIN_TH } from './adminStyles.js';
import type { FeedbackCategory, FeedbackItem, FeedbackStats, FeedbackStatus } from '../types.js';

interface AdminFeedbackPageProps {
  onNavigate: (section: AdminSection) => void;
}

const CATEGORY_LABELS: Record<FeedbackCategory, string> = {
  BUG_REPORT: 'Bug Report',
  FEATURE_REQUEST: 'Feature Request',
  GENERAL_FEEDBACK: 'General Feedback',
  UI_UX_SUGGESTION: 'UI/UX Suggestion',
  ACCOUNT_PROBLEM: 'Account Problem',
  OTHER: 'Other',
};

const STATUS_LABELS: Record<FeedbackStatus, string> = {
  NEW: 'New',
  UNDER_REVIEW: 'Under Review',
  IN_PROGRESS: 'In Progress',
  RESOLVED: 'Resolved',
  REJECTED: 'Rejected',
};

const STATUS_BADGE_STYLES: Record<FeedbackStatus, string> = {
  NEW: 'bg-blue-500/10 text-blue-400 border border-blue-500/20',
  UNDER_REVIEW: 'bg-amber-500/10 text-amber-400 border border-amber-500/20',
  IN_PROGRESS: 'bg-purple-500/10 text-purple-400 border border-purple-500/20',
  RESOLVED: 'bg-emerald-500/10 text-emerald-400 border border-emerald-500/20',
  REJECTED: 'bg-rose-500/10 text-rose-400 border border-rose-500/20',
};

export const AdminFeedbackPage: React.FC<AdminFeedbackPageProps> = ({ onNavigate }) => {
  const [feedbacks, setFeedbacks] = useState<FeedbackItem[]>([]);
  const [stats, setStats] = useState<FeedbackStats | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  // Filters
  const [categoryFilter, setCategoryFilter] = useState<string>('');
  const [statusFilter, setStatusFilter] = useState<string>('');
  const [searchTerm, setSearchTerm] = useState<string>('');

  // Selected feedback for detail modal
  const [selectedFeedback, setSelectedFeedback] = useState<FeedbackItem | null>(null);
  const [editStatus, setEditStatus] = useState<FeedbackStatus>('NEW');
  const [editNotes, setEditNotes] = useState<string>('');
  const [saving, setSaving] = useState(false);
  const [toast, setToast] = useState<string | null>(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await adminApi.getFeedbackList(
        categoryFilter || undefined,
        statusFilter || undefined
      );
      setFeedbacks(res.feedbacks || []);
      setStats(res.stats || null);
    } catch (e: any) {
      setError(e.message || 'Failed to load feedback');
    } finally {
      setLoading(false);
    }
  }, [categoryFilter, statusFilter]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const handleOpenDetail = (item: FeedbackItem) => {
    setSelectedFeedback(item);
    setEditStatus(item.status);
    setEditNotes(item.adminNotes || '');
  };

  const handleSaveChanges = async () => {
    if (!selectedFeedback) return;
    setSaving(true);
    try {
      const res = await adminApi.updateFeedback(selectedFeedback.id, editStatus, editNotes);
      const updated = res.feedback;
      setFeedbacks(prev => prev.map(f => (f.id === updated.id ? updated : f)));
      setSelectedFeedback(updated);
      setToast('Feedback updated successfully');
      setTimeout(() => setToast(null), 3000);
      // Reload stats
      const statsRes = await adminApi.getFeedbackStats();
      setStats(statsRes.stats);
    } catch (e: any) {
      alert(e.message || 'Failed to update feedback');
    } finally {
      setSaving(false);
    }
  };

  const filteredFeedbacks = feedbacks.filter(f => {
    if (!searchTerm) return true;
    const term = searchTerm.toLowerCase();
    return (
      f.subject.toLowerCase().includes(term) ||
      f.description.toLowerCase().includes(term) ||
      (f.userEmail && f.userEmail.toLowerCase().includes(term)) ||
      (f.userName && f.userName.toLowerCase().includes(term))
    );
  });

  return (
    <AdminPage title="Feedback & Inquiries" section="feedback" onNavigate={onNavigate}>
      {toast && (
        <div role="status" className="mb-4 rounded-control bg-emerald-500/10 border border-emerald-500/20 px-4 py-3 text-sm text-emerald-300">
          {toast}
        </div>
      )}

      {/* Stats Row */}
      {stats && (
        <div className="mb-8 grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-6">
          <div className={`${ADMIN_CARD} p-4`}>
            <p className="text-xs font-medium text-slate-400">Total</p>
            <p className="text-2xl font-bold text-white mt-1">{stats.total}</p>
          </div>
          <div className={`${ADMIN_CARD} p-4`}>
            <p className="text-xs font-medium text-blue-400">New</p>
            <p className="text-2xl font-bold text-blue-300 mt-1">{stats.new}</p>
          </div>
          <div className={`${ADMIN_CARD} p-4`}>
            <p className="text-xs font-medium text-amber-400">Under Review</p>
            <p className="text-2xl font-bold text-amber-300 mt-1">{stats.underReview}</p>
          </div>
          <div className={`${ADMIN_CARD} p-4`}>
            <p className="text-xs font-medium text-purple-400">In Progress</p>
            <p className="text-2xl font-bold text-purple-300 mt-1">{stats.inProgress}</p>
          </div>
          <div className={`${ADMIN_CARD} p-4`}>
            <p className="text-xs font-medium text-emerald-400">Resolved</p>
            <p className="text-2xl font-bold text-emerald-300 mt-1">{stats.resolved}</p>
          </div>
          <div className={`${ADMIN_CARD} p-4`}>
            <p className="text-xs font-medium text-rose-400">Rejected</p>
            <p className="text-2xl font-bold text-rose-300 mt-1">{stats.rejected}</p>
          </div>
        </div>
      )}

      {/* Controls Row */}
      <div className={`${ADMIN_CARD} p-4 mb-6 flex flex-wrap items-center justify-between gap-4`}>
        <div className="flex flex-wrap items-center gap-3">
          <div>
            <label htmlFor="categoryFilter" className="sr-only">Filter by Category</label>
            <select
              id="categoryFilter"
              value={categoryFilter}
              onChange={e => setCategoryFilter(e.target.value)}
              className={`${ADMIN_CONTROL} text-sm`}
            >
              <option value="">All Categories</option>
              <option value="BUG_REPORT">Bug Report</option>
              <option value="FEATURE_REQUEST">Feature Request</option>
              <option value="GENERAL_FEEDBACK">General Feedback</option>
              <option value="UI_UX_SUGGESTION">UI/UX Suggestion</option>
              <option value="ACCOUNT_PROBLEM">Account Problem</option>
              <option value="OTHER">Other</option>
            </select>
          </div>

          <div>
            <label htmlFor="statusFilter" className="sr-only">Filter by Status</label>
            <select
              id="statusFilter"
              value={statusFilter}
              onChange={e => setStatusFilter(e.target.value)}
              className={`${ADMIN_CONTROL} text-sm`}
            >
              <option value="">All Statuses</option>
              <option value="NEW">New</option>
              <option value="UNDER_REVIEW">Under Review</option>
              <option value="IN_PROGRESS">In Progress</option>
              <option value="RESOLVED">Resolved</option>
              <option value="REJECTED">Rejected</option>
            </select>
          </div>

          <div>
            <label htmlFor="feedbackSearch" className="sr-only">Search</label>
            <input
              id="feedbackSearch"
              type="text"
              placeholder="Search subject or user…"
              value={searchTerm}
              onChange={e => setSearchTerm(e.target.value)}
              className={`${ADMIN_CONTROL} text-sm w-48 sm:w-64`}
            />
          </div>
        </div>

        <button
          type="button"
          onClick={loadData}
          className={adminButton('secondary', 'sm', 'flex items-center gap-1.5')}
        >
          <RefreshCw className="h-4 w-4" /> Refresh
        </button>
      </div>

      {/* Feedbacks Table / List */}
      <div className={`${ADMIN_CARD} overflow-hidden`}>
        {loading ? (
          <div className="p-12 text-center text-sm text-slate-400">Loading feedback…</div>
        ) : error ? (
          <div className="p-12 text-center text-sm text-rose-400">
            {error}
            <div className="mt-4">
              <button type="button" onClick={loadData} className={adminButton('secondary', 'sm')}>
                Try Again
              </button>
            </div>
          </div>
        ) : filteredFeedbacks.length === 0 ? (
          <div className="p-12 text-center text-sm text-slate-400">
            No feedback entries found.
          </div>
        ) : (
          <div className={ADMIN_TABLE_SCROLLER}>
            <table className="w-full text-left text-sm">
              <caption className="sr-only">Feedback Submissions</caption>
              <thead className="border-b border-slate-800 bg-slate-900/50">
                <tr>
                  <th scope="col" className={ADMIN_TH}>Category</th>
                  <th scope="col" className={ADMIN_TH}>Subject</th>
                  <th scope="col" className={ADMIN_TH}>User</th>
                  <th scope="col" className={ADMIN_TH}>Status</th>
                  <th scope="col" className={ADMIN_TH}>Date</th>
                  <th scope="col" className={`${ADMIN_TH} text-right`}>Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800">
                {filteredFeedbacks.map(item => (
                  <tr key={item.id} className="hover:bg-slate-900/40 transition-colors">
                    <td className="px-3 py-3 whitespace-nowrap">
                      <span className="text-xs font-medium text-slate-300">
                        {CATEGORY_LABELS[item.category] || item.category}
                      </span>
                    </td>
                    <td className="px-3 py-3 max-w-xs truncate font-medium text-white">
                      {item.subject}
                      {item.attachmentName && (
                        <Paperclip className="inline-block ml-1.5 h-3.5 w-3.5 text-slate-400" />
                      )}
                    </td>
                    <td className="px-3 py-3 whitespace-nowrap text-xs text-slate-300">
                      {item.userEmail ? (
                        <div>
                          <div>{item.userEmail}</div>
                          {item.userName && <div className="text-slate-500">{item.userName}</div>}
                        </div>
                      ) : (
                        <span className="text-slate-500">Anonymous visitor</span>
                      )}
                    </td>
                    <td className="px-3 py-3 whitespace-nowrap">
                      <span className={`inline-flex items-center px-2 py-0.5 rounded-full text-xs font-medium ${STATUS_BADGE_STYLES[item.status]}`}>
                        {STATUS_LABELS[item.status] || item.status}
                      </span>
                    </td>
                    <td className="px-3 py-3 whitespace-nowrap text-xs text-slate-400">
                      {new Date(item.createdAt).toLocaleDateString()}
                    </td>
                    <td className="px-3 py-3 whitespace-nowrap text-right">
                      <button
                        type="button"
                        onClick={() => handleOpenDetail(item)}
                        className={adminButton('secondary', 'sm', 'inline-flex items-center gap-1')}
                      >
                        View <ChevronRight className="h-3.5 w-3.5" />
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {/* Detail / Update Dialog */}
      {selectedFeedback && (
        <div
          role="dialog"
          aria-modal="true"
          aria-labelledby="feedbackDetailTitle"
          className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/70 backdrop-blur-sm"
        >
          <div className="w-full max-w-2xl max-h-[90vh] overflow-y-auto rounded-dialog border border-slate-800 bg-slate-900 p-6 shadow-2xl">
            <div className="flex items-start justify-between gap-4 border-b border-slate-800 pb-4">
              <div>
                <span className={`inline-flex items-center px-2 py-0.5 rounded-full text-xs font-medium mb-2 ${STATUS_BADGE_STYLES[selectedFeedback.status]}`}>
                  {STATUS_LABELS[selectedFeedback.status]}
                </span>
                <h2 id="feedbackDetailTitle" className="text-lg font-semibold text-white">
                  {selectedFeedback.subject}
                </h2>
                <p className="text-xs text-slate-400 mt-1">
                  Submitted on {new Date(selectedFeedback.createdAt).toLocaleString()} by{' '}
                  <span className="text-slate-200">{selectedFeedback.userEmail || 'Anonymous'}</span>
                  {selectedFeedback.userName && ` (${selectedFeedback.userName})`}
                </p>
              </div>
              <button
                type="button"
                onClick={() => setSelectedFeedback(null)}
                className="text-slate-400 hover:text-white p-1"
                aria-label="Close"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <div className="py-4 space-y-4">
              <div>
                <h3 className="text-xs font-medium uppercase tracking-wider text-slate-400 mb-1">Category</h3>
                <p className="text-sm text-slate-200">{CATEGORY_LABELS[selectedFeedback.category]}</p>
              </div>

              <div>
                <h3 className="text-xs font-medium uppercase tracking-wider text-slate-400 mb-1">Description</h3>
                <div className="p-3 bg-slate-950 rounded-control border border-slate-800 text-sm text-slate-200 whitespace-pre-wrap leading-relaxed">
                  {selectedFeedback.description}
                </div>
              </div>

              {selectedFeedback.attachmentName && (
                <div>
                  <h3 className="text-xs font-medium uppercase tracking-wider text-slate-400 mb-1">Attachment</h3>
                  <div className="flex items-center gap-2 p-2.5 bg-slate-950 rounded-control border border-slate-800 text-xs text-slate-300">
                    <Paperclip className="h-4 w-4 text-brand-400" />
                    <span className="font-medium">{selectedFeedback.attachmentName}</span>
                    {selectedFeedback.attachmentSize && (
                      <span className="text-slate-500">
                        ({Math.round(selectedFeedback.attachmentSize / 1024)} KB)
                      </span>
                    )}
                  </div>
                </div>
              )}

              <hr className="border-slate-800 my-4" />

              {/* Status Update & Internal Notes */}
              <div className="space-y-4 bg-slate-950/60 p-4 rounded-card border border-slate-800">
                <h3 className="text-sm font-semibold text-white">Administrative Actions</h3>

                <div>
                  <label htmlFor="updateStatusSelect" className="block text-xs font-medium text-slate-300 mb-1">
                    Update Status
                  </label>
                  <select
                    id="updateStatusSelect"
                    value={editStatus}
                    onChange={e => setEditStatus(e.target.value as FeedbackStatus)}
                    className={`${ADMIN_CONTROL} w-full text-sm`}
                  >
                    <option value="NEW">New</option>
                    <option value="UNDER_REVIEW">Under Review</option>
                    <option value="IN_PROGRESS">In Progress</option>
                    <option value="RESOLVED">Resolved</option>
                    <option value="REJECTED">Rejected</option>
                  </select>
                </div>

                <div>
                  <label htmlFor="adminNotesText" className="block text-xs font-medium text-slate-300 mb-1">
                    Internal Administrative Notes (Private to Admins)
                  </label>
                  <textarea
                    id="adminNotesText"
                    rows={4}
                    value={editNotes}
                    onChange={e => setEditNotes(e.target.value)}
                    placeholder="Enter notes, tracking references, or engineering updates here…"
                    className={`${ADMIN_CONTROL} h-auto py-2 w-full text-sm`}
                  />
                  <p className="text-xs text-slate-500 mt-1">
                    These notes are internal and never shown to normal users.
                  </p>
                </div>
              </div>
            </div>

            <div className="flex justify-end gap-3 border-t border-slate-800 pt-4">
              <button
                type="button"
                onClick={() => setSelectedFeedback(null)}
                className={adminButton('secondary', 'md')}
              >
                Close
              </button>
              <button
                type="button"
                onClick={handleSaveChanges}
                disabled={saving}
                className={adminButton('primary', 'md', 'flex items-center gap-1.5')}
              >
                <Save className="h-4 w-4" />
                {saving ? 'Saving…' : 'Save Changes'}
              </button>
            </div>
          </div>
        </div>
      )}
    </AdminPage>
  );
};
