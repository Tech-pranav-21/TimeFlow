import React, { useState, useEffect, useRef } from 'react';
import {
  MessageSquare,
  X,
  Paperclip,
  Send,
  History,
  CheckCircle2,
  Clock,
  AlertCircle,
  FileText,
  Trash2,
} from 'lucide-react';
import { api } from '../../api.js';
import { useAuth } from '../../context/AuthContext.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { Button, Field, Input, Spinner, cn, useModalBehavior } from '../ui/index.js';
import type { FeedbackCategory, FeedbackItem, FeedbackStatus } from '../../types.js';

export interface FeedbackModalProps {
  isOpen: boolean;
  onClose: () => void;
  initialCategory?: FeedbackCategory;
}

const CATEGORIES: { value: FeedbackCategory; label: string }[] = [
  { value: 'BUG_REPORT', label: 'Bug Report' },
  { value: 'FEATURE_REQUEST', label: 'Feature Request' },
  { value: 'GENERAL_FEEDBACK', label: 'General Feedback' },
  { value: 'UI_UX_SUGGESTION', label: 'UI/UX Suggestion' },
  { value: 'ACCOUNT_PROBLEM', label: 'Account Problem' },
  { value: 'OTHER', label: 'Other' },
];

const STATUS_PILL: Record<FeedbackStatus, { label: string; className: string }> = {
  NEW: { label: 'New', className: 'bg-blue-50 text-blue-700 border-blue-200 dark:bg-blue-900/30 dark:text-blue-300 dark:border-blue-800' },
  UNDER_REVIEW: { label: 'Under Review', className: 'bg-amber-50 text-amber-700 border-amber-200 dark:bg-amber-900/30 dark:text-amber-300 dark:border-amber-800' },
  IN_PROGRESS: { label: 'In Progress', className: 'bg-purple-50 text-purple-700 border-purple-200 dark:bg-purple-900/30 dark:text-purple-300 dark:border-purple-800' },
  RESOLVED: { label: 'Resolved', className: 'bg-emerald-50 text-emerald-700 border-emerald-200 dark:bg-emerald-900/30 dark:text-emerald-300 dark:border-emerald-800' },
  REJECTED: { label: 'Rejected', className: 'bg-rose-50 text-rose-700 border-rose-200 dark:bg-rose-900/30 dark:text-rose-300 dark:border-rose-800' },
};

export const FeedbackModal: React.FC<FeedbackModalProps> = ({ isOpen, onClose, initialCategory = 'GENERAL_FEEDBACK' }) => {
  const { user } = useAuth();
  const { showToast } = useTimeFlow();

  const [activeTab, setActiveTab] = useState<'submit' | 'history'>('submit');
  const [category, setCategory] = useState<FeedbackCategory>(initialCategory);
  const [subject, setSubject] = useState('');
  const [description, setDescription] = useState('');

  // Unauthenticated visitor fields
  const [visitorEmail, setVisitorEmail] = useState('');
  const [visitorName, setVisitorName] = useState('');

  // Attachment state
  const [attachment, setAttachment] = useState<{
    name: string;
    type: string;
    size: number;
    data: string;
  } | null>(null);

  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [submittedId, setSubmittedId] = useState<string | null>(null);

  // User feedback history
  const [myFeedbacks, setMyFeedbacks] = useState<FeedbackItem[]>([]);
  const [loadingHistory, setLoadingHistory] = useState(false);

  const modalRef = useRef<HTMLDivElement>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);

  useModalBehavior(isOpen, modalRef, onClose);

  useEffect(() => {
    if (isOpen) {
      setError(null);
      setSubmittedId(null);
      if (user && activeTab === 'history') {
        loadHistory();
      }
    }
  }, [isOpen, activeTab, user]);

  const loadHistory = async () => {
    if (!user) return;
    setLoadingHistory(true);
    try {
      const items = await api.getMyFeedbacks();
      setMyFeedbacks(items);
    } catch (e: any) {
      console.error('Failed to load feedback history:', e);
    } finally {
      setLoadingHistory(false);
    }
  };

  const handleFileChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;

    if (file.size > 2 * 1024 * 1024) {
      setError('File size must not exceed 2MB');
      return;
    }

    const reader = new FileReader();
    reader.onload = () => {
      setAttachment({
        name: file.name,
        type: file.type || 'application/octet-stream',
        size: file.size,
        data: reader.result as string,
      });
      setError(null);
    };
    reader.onerror = () => {
      setError('Failed to read file');
    };
    reader.readAsDataURL(file);
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);

    if (subject.trim().length < 3) {
      setError('Subject must be at least 3 characters');
      return;
    }
    if (description.trim().length < 10) {
      setError('Description must be at least 10 characters');
      return;
    }

    setLoading(true);
    try {
      if (user) {
        const res = await api.submitFeedback({
          category,
          subject: subject.trim(),
          description: description.trim(),
          attachmentName: attachment?.name,
          attachmentType: attachment?.type,
          attachmentSize: attachment?.size,
          attachmentData: attachment?.data,
        });
        setSubmittedId(res.feedback.id);
        showToast('Feedback submitted successfully. Thank you!', 'success');
      } else {
        if (!visitorEmail.trim() || !visitorEmail.includes('@')) {
          setError('Please provide a valid email address');
          setLoading(false);
          return;
        }
        const res = await api.submitPublicFeedback({
          email: visitorEmail.trim(),
          name: visitorName.trim() || undefined,
          category,
          subject: subject.trim(),
          description: description.trim(),
          attachmentName: attachment?.name,
          attachmentType: attachment?.type,
          attachmentSize: attachment?.size,
          attachmentData: attachment?.data,
        });
        setSubmittedId(res.feedback.id);
        showToast('Your message has been sent. Thank you!', 'success');
      }

      // Reset form
      setSubject('');
      setDescription('');
      setAttachment(null);
      if (fileInputRef.current) fileInputRef.current.value = '';
    } catch (err: any) {
      setError(err.message || 'Failed to submit feedback');
    } finally {
      setLoading(false);
    }
  };

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-950/70 backdrop-blur-sm animate-fade-in">
      <div
        ref={modalRef}
        role="dialog"
        aria-modal="true"
        aria-labelledby="feedbackModalTitle"
        className="w-full max-w-lg rounded-dialog border border-line bg-surface p-6 shadow-dialog text-ink"
      >
        <div className="flex items-center justify-between border-b border-line pb-4 mb-4">
          <div className="flex items-center gap-2.5">
            <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-brand-50 text-brand-600 dark:bg-brand-900/30 dark:text-brand-300">
              <MessageSquare className="h-4 w-4" />
            </span>
            <div>
              <h2 id="feedbackModalTitle" className="text-base font-semibold text-ink">
                Contact & Feedback
              </h2>
              <p className="text-xs text-ink-muted">
                {user ? 'We value your input and suggestions' : 'Send us a message or report an issue'}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close dialog"
            className="flex h-8 w-8 items-center justify-center rounded-control text-ink-muted hover:bg-surface-sunken hover:text-ink"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Tab switch for authenticated users */}
        {user && (
          <div className="flex gap-2 mb-4 border-b border-line pb-2">
            <button
              type="button"
              onClick={() => setActiveTab('submit')}
              className={cn(
                'px-3 py-1.5 text-xs font-semibold rounded-control transition-colors',
                activeTab === 'submit'
                  ? 'bg-brand-600 text-white shadow-sm'
                  : 'text-ink-muted hover:bg-surface-sunken hover:text-ink'
              )}
            >
              Submit Feedback
            </button>
            <button
              type="button"
              onClick={() => {
                setActiveTab('history');
                loadHistory();
              }}
              className={cn(
                'flex items-center gap-1.5 px-3 py-1.5 text-xs font-semibold rounded-control transition-colors',
                activeTab === 'history'
                  ? 'bg-brand-600 text-white shadow-sm'
                  : 'text-ink-muted hover:bg-surface-sunken hover:text-ink'
              )}
            >
              <History className="h-3.5 w-3.5" /> My Submissions
            </button>
          </div>
        )}

        {submittedId ? (
          <div className="py-6 text-center space-y-3">
            <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-emerald-50 text-emerald-600 dark:bg-emerald-950/40 dark:text-emerald-300">
              <CheckCircle2 className="h-6 w-6" />
            </span>
            <h3 className="text-base font-semibold text-ink">Submission Received</h3>
            <p className="text-xs text-ink-muted max-w-sm mx-auto">
              Thank you! Your reference ID is{' '}
              <code className="px-1.5 py-0.5 rounded bg-surface-sunken font-mono text-brand-600">
                {submittedId.substring(0, 8)}
              </code>
              . A confirmation has been triggered.
            </p>
            <div className="pt-3 flex justify-center gap-2">
              <Button variant="secondary" size="sm" onClick={() => setSubmittedId(null)}>
                Submit Another
              </Button>
              <Button variant="primary" size="sm" onClick={onClose}>
                Done
              </Button>
            </div>
          </div>
        ) : activeTab === 'history' && user ? (
          <div className="max-h-80 overflow-y-auto space-y-2.5 pr-1">
            {loadingHistory ? (
              <div className="py-12 text-center text-xs text-ink-muted flex items-center justify-center gap-2">
                <Spinner size="sm" /> Loading submissions…
              </div>
            ) : myFeedbacks.length === 0 ? (
              <div className="py-12 text-center text-xs text-ink-muted">
                You haven't submitted any feedback yet.
              </div>
            ) : (
              myFeedbacks.map(item => (
                <div
                  key={item.id}
                  className="p-3 rounded-control border border-line bg-surface-sunken/40 space-y-1.5 text-xs"
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="font-semibold text-ink truncate">{item.subject}</span>
                    <span
                      className={cn(
                        'shrink-0 px-2 py-0.5 rounded-full text-[10px] font-semibold border',
                        STATUS_PILL[item.status]?.className || 'bg-slate-100 text-slate-700'
                      )}
                    >
                      {STATUS_PILL[item.status]?.label || item.status}
                    </span>
                  </div>
                  <p className="text-ink-muted line-clamp-2">{item.description}</p>
                  <div className="flex items-center justify-between text-[11px] text-ink-subtle pt-1">
                    <span>{CATEGORIES.find(c => c.value === item.category)?.label || item.category}</span>
                    <span>{new Date(item.createdAt).toLocaleDateString()}</span>
                  </div>
                </div>
              ))
            )}
          </div>
        ) : (
          <form onSubmit={handleSubmit} className="space-y-4">
            {error && (
              <div role="alert" className="flex items-center gap-2 rounded-control bg-rose-50 border border-rose-200 p-3 text-xs text-rose-800 dark:bg-rose-950/40 dark:border-rose-900 dark:text-rose-200">
                <AlertCircle className="h-4 w-4 shrink-0 text-rose-600" />
                <span>{error}</span>
              </div>
            )}

            {!user && (
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <Field label="Your Email" htmlFor="feedbackEmail" required>
                  <Input
                    id="feedbackEmail"
                    type="email"
                    value={visitorEmail}
                    onChange={e => setVisitorEmail(e.target.value)}
                    placeholder="you@example.com"
                    required
                  />
                </Field>
                <Field label="Your Name (Optional)" htmlFor="feedbackName">
                  <Input
                    id="feedbackName"
                    type="text"
                    value={visitorName}
                    onChange={e => setVisitorName(e.target.value)}
                    placeholder="Jane Doe"
                  />
                </Field>
              </div>
            )}

            <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
              <div className="sm:col-span-1">
                <Field label="Category" htmlFor="feedbackCategory" required>
                  <select
                    id="feedbackCategory"
                    value={category}
                    onChange={e => setCategory(e.target.value as FeedbackCategory)}
                    className="w-full h-9 rounded-control border border-field bg-surface px-3 py-1.5 text-xs text-ink focus:border-brand-500 focus:outline-none focus:ring-1 focus:ring-brand-500"
                  >
                    {CATEGORIES.map(c => (
                      <option key={c.value} value={c.value}>
                        {c.label}
                      </option>
                    ))}
                  </select>
                </Field>
              </div>

              <div className="sm:col-span-2">
                <Field label="Subject" htmlFor="feedbackSubject" required>
                  <Input
                    id="feedbackSubject"
                    type="text"
                    value={subject}
                    onChange={e => setSubject(e.target.value)}
                    placeholder="Brief summary…"
                    maxLength={150}
                    required
                  />
                </Field>
              </div>
            </div>

            <Field label="Description" htmlFor="feedbackDescription" required hint="Provide details, steps to reproduce, or suggestions">
              <textarea
                id="feedbackDescription"
                rows={4}
                value={description}
                onChange={e => setDescription(e.target.value)}
                placeholder="Describe your feedback or issue clearly…"
                className="w-full rounded-control border border-field bg-surface p-2.5 text-xs text-ink focus:border-brand-500 focus:outline-none focus:ring-1 focus:ring-brand-500 placeholder:text-ink-subtle resize-none"
                maxLength={4000}
                required
              />
            </Field>

            {/* Optional attachment */}
            <div>
              <label className="block text-xs font-medium text-ink mb-1">
                Optional Attachment <span className="text-ink-subtle font-normal">(PNG, JPG, WebP, PDF, TXT · Max 2MB)</span>
              </label>

              {attachment ? (
                <div className="flex items-center justify-between p-2 rounded-control border border-line bg-surface-sunken text-xs text-ink">
                  <div className="flex items-center gap-2 truncate">
                    <FileText className="h-4 w-4 text-brand-600 shrink-0" />
                    <span className="truncate font-medium">{attachment.name}</span>
                    <span className="text-ink-subtle">({Math.round(attachment.size / 1024)} KB)</span>
                  </div>
                  <button
                    type="button"
                    onClick={() => {
                      setAttachment(null);
                      if (fileInputRef.current) fileInputRef.current.value = '';
                    }}
                    className="p-1 text-ink-muted hover:text-rose-600 transition-colors"
                    aria-label="Remove attachment"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                  </button>
                </div>
              ) : (
                <div>
                  <input
                    ref={fileInputRef}
                    type="file"
                    id="feedbackFile"
                    accept="image/png,image/jpeg,image/webp,image/gif,application/pdf,text/plain"
                    onChange={handleFileChange}
                    className="hidden"
                  />
                  <button
                    type="button"
                    onClick={() => fileInputRef.current?.click()}
                    className="flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium text-ink-muted rounded-control border border-line hover:bg-surface-sunken hover:text-ink transition-colors"
                  >
                    <Paperclip className="h-3.5 w-3.5" />
                    Attach file or screenshot
                  </button>
                </div>
              )}
            </div>

            <div className="flex justify-end gap-2.5 pt-2 border-t border-line">
              <Button type="button" variant="secondary" size="sm" onClick={onClose}>
                Cancel
              </Button>
              <Button type="submit" variant="primary" size="sm" disabled={loading} className="flex items-center gap-1.5">
                {loading ? <Spinner size="sm" /> : <Send className="h-3.5 w-3.5" />}
                {loading ? 'Submitting…' : 'Send Feedback'}
              </Button>
            </div>
          </form>
        )}
      </div>
    </div>
  );
};
