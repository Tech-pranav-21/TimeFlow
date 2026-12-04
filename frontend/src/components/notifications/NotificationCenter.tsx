import React, { useState, useEffect, useCallback } from 'react';
import {
  Bell,
  BellOff,
  Check,
  CheckCheck,
  Calendar,
  CheckSquare,
  Clock,
  ExternalLink,
  Milestone,
  RefreshCw,
  Settings,
  Sparkles,
  Trash2,
  X,
  AlertTriangle
} from 'lucide-react';
import { api } from '../../api.js';
import type { AppNotification, NotificationCategory } from '../../types.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { Badge, Button, IconButton, Spinner, cn } from '../ui/index.js';

interface NotificationCenterProps {
  isOpen: boolean;
  onClose: () => void;
}

export const NotificationCenter: React.FC<NotificationCenterProps> = ({ isOpen, onClose }) => {
  const { setActiveTab, refreshUnreadNotificationCount } = useTimeFlow();

  const [notifications, setNotifications] = useState<AppNotification[]>([]);
  const [loading, setLoading] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [filter, setFilter] = useState<'ALL' | NotificationCategory>('ALL');
  const [page, setPage] = useState(0);
  const [hasMore, setHasMore] = useState(false);
  const [totalCount, setTotalCount] = useState(0);
  const [error, setError] = useState<string | null>(null);

  const fetchNotifications = useCallback(async (pageNum = 0, isRefresh = false) => {
    if (isRefresh) setRefreshing(true);
    else if (pageNum === 0) setLoading(true);

    try {
      setError(null);
      const res = await api.listNotifications(false, pageNum, 20, filter === 'ALL' ? undefined : filter);
      if (pageNum === 0) {
        setNotifications(res.items || []);
      } else {
        setNotifications(prev => [...prev, ...(res.items || [])]);
      }
      setTotalCount(res.totalElements);
      setHasMore(pageNum + 1 < res.totalPages);
      setPage(pageNum);
      refreshUnreadNotificationCount();
    } catch (err) {
      console.error('Failed to load notifications:', err);
      setError(err instanceof Error ? err.message : 'Failed to load notifications');
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  }, [filter, refreshUnreadNotificationCount]);

  useEffect(() => {
    if (isOpen) {
      fetchNotifications(0);
    }
  }, [isOpen, fetchNotifications]);

  const handleMarkAsRead = async (id: string, e: React.MouseEvent) => {
    e.stopPropagation();
    try {
      await api.markNotificationAsRead(id);
      setNotifications(prev =>
        prev.map(n => (n.id === id ? { ...n, read: true, readAt: new Date().toISOString() } : n))
      );
      refreshUnreadNotificationCount();
    } catch (err) {
      console.error('Failed to mark read:', err);
    }
  };

  const handleMarkAllRead = async () => {
    try {
      await api.markAllNotificationsAsRead();
      setNotifications(prev =>
        prev.map(n => ({ ...n, read: true, readAt: new Date().toISOString() }))
      );
      refreshUnreadNotificationCount();
    } catch (err) {
      console.error('Failed to mark all read:', err);
    }
  };

  const handleDelete = async (id: string, e: React.MouseEvent) => {
    e.stopPropagation();
    try {
      await api.deleteNotification(id);
      setNotifications(prev => prev.filter(n => n.id !== id));
      refreshUnreadNotificationCount();
    } catch (err) {
      console.error('Failed to delete notification:', err);
    }
  };

  const handleNotificationClick = (n: AppNotification) => {
    if (!n.read) {
      api.markNotificationAsRead(n.id).catch(console.error);
      setNotifications(prev =>
        prev.map(item => (item.id === n.id ? { ...item, read: true } : item))
      );
      refreshUnreadNotificationCount();
    }

    if (n.referenceType === 'task') {
      setActiveTab('tasks');
      onClose();
    } else if (n.referenceType === 'timetable') {
      setActiveTab('timetable');
      onClose();
    } else if (n.referenceType === 'roadmap') {
      setActiveTab('roadmap');
      onClose();
    } else if (n.referenceType === 'dashboard') {
      setActiveTab('dashboard');
      onClose();
    } else if (n.referenceType === 'custom_reminder') {
      setActiveTab('settings');
      onClose();
    }
  };

  const filteredItems = notifications;

  const unreadFilteredCount = notifications.filter(n => !n.read).length;

  const formatRelativeTime = (isoString: string) => {
    try {
      const d = new Date(isoString);
      const now = new Date();
      const diffMs = now.getTime() - d.getTime();
      const diffMins = Math.floor(diffMs / 60000);
      const diffHours = Math.floor(diffMins / 60);
      const diffDays = Math.floor(diffHours / 24);

      if (diffMins < 1) return 'Just now';
      if (diffMins < 60) return `${diffMins}m ago`;
      if (diffHours < 24) return `${diffHours}h ago`;
      if (diffDays === 1) return 'Yesterday';
      if (diffDays < 7) return `${diffDays}d ago`;
      return d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
    } catch (e) {
      return '';
    }
  };

  const getCategoryIcon = (category: NotificationCategory) => {
    switch (category) {
      case 'TASK':
        return <CheckSquare className="h-4 w-4 text-blue-500" />;
      case 'TIMETABLE':
        return <Calendar className="h-4 w-4 text-emerald-500" />;
      case 'ROADMAP':
        return <Milestone className="h-4 w-4 text-purple-500" />;
      case 'DAILY':
        return <Sparkles className="h-4 w-4 text-amber-500" />;
      case 'CUSTOM':
        return <Clock className="h-4 w-4 text-indigo-500" />;
      default:
        return <Bell className="h-4 w-4 text-slate-500" />;
    }
  };

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 overflow-hidden bg-black/40 backdrop-blur-xs transition-opacity animate-fade-in">
      <div className="fixed inset-y-0 right-0 flex max-w-full pl-10">
        <div
          role="dialog"
          aria-label="Notifications center"
          className="w-screen max-w-md bg-surface border-l border-line shadow-2xl flex flex-col pt-[env(safe-area-inset-top)] pb-[env(safe-area-inset-bottom)]"
        >
          {/* Header */}
          <div className="flex items-center justify-between border-b border-line px-5 py-4 bg-surface">
            <div className="flex items-center gap-2.5">
              <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-blue-50 text-blue-600 dark:bg-blue-950/50 dark:text-blue-400">
                <Bell className="h-4 w-4" />
              </span>
              <div>
                <h2 className="text-base font-bold text-ink flex items-center gap-2">
                  Notifications
                  {unreadFilteredCount > 0 && (
                    <span className="inline-flex items-center px-2 py-0.5 rounded-full text-xs font-semibold bg-rose-100 text-rose-700 dark:bg-rose-900/50 dark:text-rose-300">
                      {unreadFilteredCount} new
                    </span>
                  )}
                </h2>
                <p className="text-xs text-ink-muted">Stay on track with smart reminders</p>
              </div>
            </div>

            <div className="flex items-center gap-1">
              <IconButton
                label="Refresh notifications"
                size="sm"
                icon={<RefreshCw className={cn("h-4 w-4", refreshing && "animate-spin")} />}
                onClick={() => fetchNotifications(0, true)}
              />
              <IconButton
                label="Close panel"
                size="sm"
                icon={<X className="h-4 w-4" />}
                onClick={onClose}
              />
            </div>
          </div>

          {/* Quick Actions & Category Filters */}
          <div className="border-b border-line px-5 py-2.5 bg-surface-sunken/40 flex flex-col gap-2.5">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium text-ink-muted">
                {totalCount} total reminder{totalCount === 1 ? '' : 's'}
              </span>
              {unreadFilteredCount > 0 && (
                <button
                  type="button"
                  onClick={handleMarkAllRead}
                  className="inline-flex items-center gap-1.5 text-xs font-semibold text-blue-600 hover:text-blue-700 dark:text-blue-400 transition-colors"
                >
                  <CheckCheck className="h-3.5 w-3.5" />
                  Mark all as read
                </button>
              )}
            </div>

            {/* Category pills */}
            <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar py-0.5">
              {(['ALL', 'TASK', 'TIMETABLE', 'ROADMAP', 'DAILY', 'CUSTOM'] as const).map(cat => (
                <button
                  key={cat}
                  type="button"
                  onClick={() => setFilter(cat)}
                  className={cn(
                    "px-2.5 py-1 text-xs font-medium rounded-full transition-all shrink-0",
                    filter === cat
                      ? "bg-blue-600 text-white shadow-xs"
                      : "bg-surface border border-line text-ink-muted hover:text-ink hover:bg-surface-sunken"
                  )}
                >
                  {cat === 'ALL' ? 'All' : cat.charAt(0) + cat.slice(1).toLowerCase()}
                </button>
              ))}
            </div>
          </div>

          {/* Notifications List */}
          <div className="flex-1 overflow-y-auto px-4 py-3 divide-y divide-line/60">
            {loading ? (
              <div className="flex flex-col items-center justify-center h-64 gap-3 text-ink-muted">
                <Spinner size="md" />
                <span className="text-xs">Loading your reminders...</span>
              </div>
            ) : error ? (
              <div className="flex flex-col items-center justify-center h-64 gap-3 text-center text-ink-muted">
                <AlertTriangle className="h-6 w-6 text-rose-500" />
                <p className="text-xs">{error}</p>
                <Button size="sm" variant="secondary" onClick={() => fetchNotifications(0, true)}>Try again</Button>
              </div>
            ) : filteredItems.length === 0 ? (
              <div className="flex flex-col items-center justify-center h-72 px-6 text-center">
                <div className="flex h-12 w-12 items-center justify-center rounded-full bg-surface-sunken text-ink-muted mb-3">
                  <BellOff className="h-6 w-6 text-ink-subtle" />
                </div>
                <h3 className="text-sm font-semibold text-ink">No notifications</h3>
                <p className="text-xs text-ink-muted mt-1 max-w-[16rem]">
                  {filter === 'ALL'
                    ? "You're all caught up! Upcoming tasks, timetable events, and roadmap milestones will appear here."
                    : `No ${filter.toLowerCase()} reminders recorded at this time.`}
                </p>
              </div>
            ) : (
              filteredItems.map(n => (
                <div
                  key={n.id}
                  onClick={() => handleNotificationClick(n)}
                  role="button"
                  tabIndex={0}
                  onKeyDown={e => (e.key === 'Enter' || e.key === ' ') && handleNotificationClick(n)}
                  className={cn(
                    "group relative flex items-start gap-3 p-3 rounded-xl transition-all cursor-pointer my-1 text-left",
                    !n.read
                      ? "bg-blue-50/60 dark:bg-blue-950/20 hover:bg-blue-100/60 dark:hover:bg-blue-950/40"
                      : "hover:bg-surface-sunken"
                  )}
                >
                  {/* Category icon */}
                  <span className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-surface border border-line shadow-2xs">
                    {getCategoryIcon(n.category)}
                  </span>

                  {/* Content */}
                  <div className="flex-1 min-w-0">
                    <div className="flex items-center justify-between gap-1 mb-0.5">
                      <div className="flex items-center gap-1.5 truncate">
                        <span className={cn("text-xs font-semibold truncate", !n.read ? "text-ink font-bold" : "text-ink")}>
                          {n.title}
                        </span>
                        {n.priority === 'URGENT' && (
                          <span className="inline-flex items-center px-1.5 py-0.2 rounded text-[10px] font-bold bg-rose-100 text-rose-700 dark:bg-rose-900/60 dark:text-rose-300">
                            Urgent
                          </span>
                        )}
                        {n.priority === 'HIGH' && (
                          <span className="inline-flex items-center px-1.5 py-0.2 rounded text-[10px] font-semibold bg-amber-100 text-amber-700 dark:bg-amber-900/60 dark:text-amber-300">
                            High
                          </span>
                        )}
                      </div>
                      <span className="text-[11px] text-ink-subtle shrink-0">
                        {formatRelativeTime(n.createdAt)}
                      </span>
                    </div>

                    <p className="text-xs text-ink-muted leading-relaxed line-clamp-2">
                      {n.message}
                    </p>

                    {n.referenceType && (
                      <div className="mt-1.5 flex items-center gap-1 text-[11px] font-medium text-blue-600 dark:text-blue-400 group-hover:underline">
                        <span>Go to {n.referenceType}</span>
                        <ExternalLink className="h-3 w-3" />
                      </div>
                    )}
                  </div>

                  {/* Actions & Unread Indicator */}
                  <div className="flex flex-col items-end gap-1.5 shrink-0 self-center">
                    {!n.read && (
                      <span className="h-2 w-2 rounded-full bg-blue-600 ring-2 ring-surface" title="Unread" />
                    )}
                    <div className="flex items-center gap-1 opacity-0 group-hover:opacity-100 transition-opacity">
                      {!n.read && (
                        <IconButton
                          label="Mark as read"
                          size="sm"
                          icon={<Check className="h-3 w-3" />}
                          onClick={e => handleMarkAsRead(n.id, e)}
                        />
                      )}
                      <IconButton
                        label="Delete notification"
                        size="sm"
                        variant="ghost"
                        icon={<Trash2 className="h-3 w-3 text-rose-500" />}
                        onClick={e => handleDelete(n.id, e)}
                      />
                    </div>
                  </div>
                </div>
              ))
            )}

            {hasMore && !loading && (
              <div className="pt-3 pb-2 text-center">
                <Button
                  size="sm"
                  variant="secondary"
                  onClick={() => fetchNotifications(page + 1)}
                >
                  Load previous notifications
                </Button>
              </div>
            )}
          </div>

          {/* Footer with settings shortcut */}
          <div className="border-t border-line px-5 py-3 bg-surface-sunken/60 flex items-center justify-between">
            <button
              type="button"
              onClick={() => {
                setActiveTab('settings');
                onClose();
              }}
              className="inline-flex items-center gap-1.5 text-xs font-semibold text-ink-muted hover:text-ink transition-colors"
            >
              <Settings className="h-3.5 w-3.5" />
              Notification Settings
            </button>
            <span className="text-[11px] text-ink-subtle">
              TimeFlow Reminders
            </span>
          </div>
        </div>
      </div>
    </div>
  );
};
