import React, { useState, useEffect, useCallback, useMemo } from 'react';
import {
  AlertTriangle,
  Bell,
  BellOff,
  Bot,
  Calendar,
  Check,
  CheckCheck,
  CheckSquare,
  Clock,
  ExternalLink,
  GraduationCap,
  Milestone,
  RefreshCw,
  Settings,
  Sparkles,
  Timer,
  Trash2,
  X,
} from 'lucide-react';
import { api } from '../../api.js';
import { useAuth } from '../../context/AuthContext.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import type {
  AppNotification,
  NotificationAction,
  NotificationActionId,
  NotificationCategory,
} from '../../types.js';
import { appTodayStr, monthStrOf } from '../../lib/appDate.js';
import { ALL_NOTIFICATION_FILTER_OPTIONS } from '../../lib/notifications/notificationCategories.js';
import {
  loadExtendedNotificationSettings,
  mergeNotificationPreferences,
  type FullNotificationPreference,
} from '../../lib/notifications/notificationSettings.js';
import { generateSmartNotifications } from '../../lib/notifications/notificationGenerator.js';
import {
  dismissSmartNotification,
  loadSmartNotificationState,
  saveSmartNotificationState,
  scheduleAndDeduplicateNotifications,
  snoozeSmartNotification,
} from '../../lib/notifications/notificationScheduler.js';
import { Button, IconButton, Spinner, cn } from '../ui/index.js';

interface NotificationCenterProps {
  isOpen: boolean;
  onClose: () => void;
}

export function getCategoryIcon(category: NotificationCategory): React.ReactNode {
  switch (category) {
    case 'TASK':
      return <CheckSquare aria-hidden="true" className="h-4 w-4 text-blue-500" />;
    case 'TIMETABLE':
      return <Calendar aria-hidden="true" className="h-4 w-4 text-emerald-500" />;
    case 'TRACKING':
      return <Timer aria-hidden="true" className="h-4 w-4 text-orange-500" />;
    case 'ROADMAP':
      return <Milestone aria-hidden="true" className="h-4 w-4 text-purple-500" />;
    case 'LEARNING':
      return <GraduationCap aria-hidden="true" className="h-4 w-4 text-cyan-500" />;
    case 'DAILY':
      return <Sparkles aria-hidden="true" className="h-4 w-4 text-amber-500" />;
    case 'AI':
      return <Bot aria-hidden="true" className="h-4 w-4 text-violet-500" />;
    case 'CUSTOM':
      return <Clock aria-hidden="true" className="h-4 w-4 text-indigo-500" />;
    default:
      return <Bell aria-hidden="true" className="h-4 w-4 text-slate-500" />;
  }
}

export function formatRelativeNotificationTime(isoString: string, now: Date = new Date()): string {
  try {
    const d = new Date(isoString);
    if (Number.isNaN(d.getTime())) return '';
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
  } catch {
    return '';
  }
}

export const NotificationCenter: React.FC<NotificationCenterProps> = ({ isOpen, onClose }) => {
  const { user } = useAuth();
  const {
    setActiveTab,
    refreshUnreadNotificationCount,
    activeTimer,
    appTimezone,
    showToast,
    setPendingTrackingDraft,
  } = useTimeFlow();

  const [serverNotifications, setServerNotifications] = useState<AppNotification[]>([]);
  const [smartNotifications, setSmartNotifications] = useState<AppNotification[]>([]);
  const [preferences, setPreferences] = useState<FullNotificationPreference | null>(null);
  const [loading, setLoading] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [filter, setFilter] = useState<'ALL' | NotificationCategory>('ALL');
  const [page, setPage] = useState(0);
  const [hasMore, setHasMore] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const userId = user?.id ?? '';
  const todayStr = appTodayStr(appTimezone);

  const loadSmartAndServer = useCallback(
    async (pageNum = 0, isRefresh = false) => {
      if (!userId) return;
      if (isRefresh) setRefreshing(true);
      else if (pageNum === 0) setLoading(true);

      try {
        setError(null);
        const serverCategory =
          filter === 'ALL' || filter === 'TRACKING' || filter === 'LEARNING' || filter === 'AI'
            ? undefined
            : filter;

        const [notifRes, prefRes] = await Promise.all([
          api.listNotifications(false, pageNum, 20, serverCategory),
          api.getNotificationPreferences().catch(() => null),
        ]);

        if (pageNum === 0) {
          setServerNotifications(notifRes.items || []);
        } else {
          setServerNotifications(prev => [...prev, ...(notifRes.items || [])]);
        }
        setHasMore(pageNum + 1 < notifRes.totalPages);
        setPage(pageNum);

        // Evaluate smart client-side reminders using existing TimeFlow modules
        if (pageNum === 0 && prefRes) {
          const ext = loadExtendedNotificationSettings(userId, window.localStorage);
          const mergedPref = mergeNotificationPreferences(prefRes, ext);
          setPreferences(mergedPref);

          const currentMonth = monthStrOf(todayStr);
          const [tasks, timetable, roadmaps, learningAreas, timeRecords] = await Promise.all([
            api.getTasks().catch(() => []),
            api.getTimetable(currentMonth).catch(() => null),
            api.getRoadmaps().catch(() => []),
            api.getLearningAreas().catch(() => []),
            api.getTimeRecords().catch(() => []),
          ]);

          const storeState = loadSmartNotificationState(userId, window.localStorage);
          const generated = generateSmartNotifications({
            userId,
            now: new Date(),
            preferences: mergedPref,
            tasks,
            timetableEntries: timetable?.entries || [],
            roadmapTopics: roadmaps.flatMap(r => r.topics || []),
            learningAreas,
            timeRecords,
            activeTimer,
            dismissedKeys: new Set(storeState.dismissedKeys),
          });

          const { activeNotifications, nextState } = scheduleAndDeduplicateNotifications(
            generated,
            storeState,
            new Date()
          );
          saveSmartNotificationState(userId, nextState, window.localStorage);
          setSmartNotifications(activeNotifications);
        }

        refreshUnreadNotificationCount();
      } catch (err) {
        console.error('Failed to load notifications:', err);
        setError(err instanceof Error ? err.message : 'Failed to load notifications');
      } finally {
        setLoading(false);
        setRefreshing(false);
      }
    },
    [userId, filter, todayStr, activeTimer, refreshUnreadNotificationCount]
  );

  useEffect(() => {
    if (isOpen) {
      loadSmartAndServer(0);
    }
  }, [isOpen, loadSmartAndServer]);

  const combinedNotifications = useMemo(() => {
    const serverKeys = new Set(serverNotifications.map(n => n.dedupKey).filter(Boolean));
    const uniqueSmart = smartNotifications.filter(n => !n.dedupKey || !serverKeys.has(n.dedupKey));
    const merged = [...uniqueSmart, ...serverNotifications].sort(
      (a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime()
    );
    if (filter === 'ALL') return merged;
    return merged.filter(n => n.category === filter);
  }, [serverNotifications, smartNotifications, filter]);

  const unreadCount = useMemo(
    () => combinedNotifications.filter(n => !n.read).length,
    [combinedNotifications]
  );

  const markNotificationReadLocalAndServer = async (n: AppNotification) => {
    if (n.source === 'smart') {
      const key = n.dedupKey || n.id;
      const st = loadSmartNotificationState(userId, window.localStorage);
      if (!st.readDedupKeys.includes(key)) {
        saveSmartNotificationState(
          userId,
          { ...st, readDedupKeys: [...st.readDedupKeys, key] },
          window.localStorage
        );
      }
      setSmartNotifications(prev =>
        prev.map(item => (item.id === n.id ? { ...item, read: true, readAt: new Date().toISOString() } : item))
      );
      return;
    }

    await api.markNotificationAsRead(n.id);
    setServerNotifications(prev =>
      prev.map(item => (item.id === n.id ? { ...item, read: true, readAt: new Date().toISOString() } : item))
    );
    refreshUnreadNotificationCount();
  };

  const handleMarkAsRead = async (n: AppNotification, e: React.MouseEvent) => {
    e.stopPropagation();
    try {
      await markNotificationReadLocalAndServer(n);
    } catch (err) {
      console.error('Failed to mark read:', err);
    }
  };

  const handleMarkAllRead = async () => {
    try {
      await api.markAllNotificationsAsRead();
      setServerNotifications(prev =>
        prev.map(n => ({ ...n, read: true, readAt: new Date().toISOString() }))
      );

      if (userId) {
        const st = loadSmartNotificationState(userId, window.localStorage);
        const allSmartKeys = smartNotifications.map(n => n.dedupKey || n.id);
        saveSmartNotificationState(
          userId,
          { ...st, readDedupKeys: Array.from(new Set([...st.readDedupKeys, ...allSmartKeys])) },
          window.localStorage
        );
        setSmartNotifications(prev =>
          prev.map(n => ({ ...n, read: true, readAt: new Date().toISOString() }))
        );
      }
      refreshUnreadNotificationCount();
    } catch (err) {
      console.error('Failed to mark all read:', err);
    }
  };

  const handleDelete = async (n: AppNotification, e: React.MouseEvent) => {
    e.stopPropagation();
    try {
      if (n.source === 'smart') {
        const st = loadSmartNotificationState(userId, window.localStorage);
        const next = dismissSmartNotification(st, n, todayStr);
        saveSmartNotificationState(userId, next, window.localStorage);
        setSmartNotifications(prev => prev.filter(item => item.id !== n.id));
        return;
      }
      await api.deleteNotification(n.id);
      setServerNotifications(prev => prev.filter(item => item.id !== n.id));
      refreshUnreadNotificationCount();
    } catch (err) {
      console.error('Failed to delete notification:', err);
    }
  };

  const handleClearHistory = async () => {
    try {
      await api.clearAllNotifications().catch(() => null);
      setServerNotifications([]);
      if (userId) {
        const st = loadSmartNotificationState(userId, window.localStorage);
        const keys = smartNotifications.map(n => n.dedupKey || n.id);
        saveSmartNotificationState(
          userId,
          { ...st, dismissedKeys: Array.from(new Set([...st.dismissedKeys, ...keys])), snoozed: [] },
          window.localStorage
        );
        setSmartNotifications([]);
      }
      refreshUnreadNotificationCount();
      showToast('Notification history cleared', 'success');
    } catch (err) {
      showToast('Could not clear notification history', 'error');
    }
  };

  const navigateForNotification = (n: AppNotification) => {
    switch (n.referenceType) {
      case 'task':
        setActiveTab('tasks');
        onClose();
        break;
      case 'timetable':
        setActiveTab('timetable');
        onClose();
        break;
      case 'tracking':
        setActiveTab('tracking');
        onClose();
        break;
      case 'roadmap':
        setActiveTab('roadmap');
        onClose();
        break;
      case 'learning':
        setActiveTab('learning');
        onClose();
        break;
      case 'dashboard':
        setActiveTab('dashboard');
        onClose();
        break;
      case 'custom_reminder':
        setActiveTab('settings');
        onClose();
        break;
      default:
        break;
    }
  };

  const handleNotificationClick = (n: AppNotification) => {
    if (!n.read) {
      markNotificationReadLocalAndServer(n).catch(console.error);
    }
    navigateForNotification(n);
  };

  const handleAction = async (
    n: AppNotification,
    action: NotificationAction,
    e: React.MouseEvent
  ) => {
    e.stopPropagation();
    const actionId: NotificationActionId = action.id;

    try {
      if (actionId === 'complete_task' && n.referenceId) {
        await api.updateTaskStatus(n.referenceId, 'completed');
        window.dispatchEvent(new CustomEvent('timeflow_task_updated'));
        if (n.source === 'smart') {
          const st = loadSmartNotificationState(userId, window.localStorage);
          saveSmartNotificationState(userId, dismissSmartNotification(st, n, todayStr), window.localStorage);
          setSmartNotifications(prev => prev.filter(item => item.id !== n.id));
        } else {
          await markNotificationReadLocalAndServer(n);
        }
        showToast('Task marked as completed', 'success');
        return;
      }

      if (actionId === 'start_now') {
        const draftTitle =
          (typeof n.metadata?.entryTitle === 'string' && n.metadata.entryTitle) ||
          n.title.replace(/^(Upcoming|Activity Starting|Missed Start|AI Focus Suggestion):\s*/i, '');
        setPendingTrackingDraft({
          title: draftTitle,
          categoryId: typeof n.metadata?.categoryId === 'string' ? n.metadata.categoryId : undefined,
          timetableEntryId: n.referenceType === 'timetable' ? n.referenceId : undefined,
          taskId: n.referenceType === 'task' ? n.referenceId : undefined,
        });
        await markNotificationReadLocalAndServer(n);
        setActiveTab('tracking');
        onClose();
        return;
      }

      if (actionId === 'remind_later' || actionId === 'snooze') {
        const snoozeMins = preferences?.snoozeMinutes ?? 10;
        const st = loadSmartNotificationState(userId, window.localStorage);
        saveSmartNotificationState(userId, snoozeSmartNotification(st, n, snoozeMins, new Date()), window.localStorage);
        if (n.source === 'smart') {
          setSmartNotifications(prev => prev.filter(item => item.id !== n.id));
        } else {
          await markNotificationReadLocalAndServer(n);
        }
        showToast(`Reminder snoozed for ${snoozeMins} minutes`, 'info');
        return;
      }

      if (actionId === 'dismiss') {
        await handleDelete(n, e);
        return;
      }

      await markNotificationReadLocalAndServer(n);
      if (actionId === 'view_task') setActiveTab('tasks');
      else if (actionId === 'view_roadmap') setActiveTab('roadmap');
      else if (actionId === 'start_learning') setActiveTab('learning');
      else if (actionId === 'open_tracking') setActiveTab('tracking');
      else if (actionId === 'open_dashboard') setActiveTab('dashboard');
      onClose();
    } catch (err: any) {
      showToast(err?.message || 'Could not complete notification action', 'error');
    }
  };

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 overflow-hidden bg-black/40 backdrop-blur-xs transition-opacity animate-fade-in">
      <div className="fixed inset-y-0 right-0 flex w-full max-w-full pl-0 sm:w-auto sm:pl-10">
        <div
          role="dialog"
          aria-modal="true"
          aria-label="Notifications center"
          className="flex h-full w-full max-w-full flex-col overflow-x-hidden border-l border-line bg-surface pt-[env(safe-area-inset-top)] pb-[env(safe-area-inset-bottom)] shadow-2xl sm:w-screen sm:max-w-md"
        >
          {/* Header */}
          <div className="flex items-center justify-between gap-2 border-b border-line bg-surface px-4 py-3.5 sm:px-5 sm:py-4">
            <div className="flex min-w-0 items-center gap-2.5">
              <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-blue-50 text-blue-600 dark:bg-blue-950/50 dark:text-blue-400">
                <Bell className="h-4 w-4" />
              </span>
              <div className="min-w-0">
                <h2 className="flex items-center gap-2 text-base font-bold text-ink">
                  <span className="truncate">Notifications</span>
                  {unreadCount > 0 && (
                    <span className="inline-flex shrink-0 items-center rounded-full bg-rose-100 px-2 py-0.5 text-xs font-semibold text-rose-700 dark:bg-rose-900/50 dark:text-rose-300">
                      {unreadCount} new
                    </span>
                  )}
                </h2>
                <p className="truncate text-xs text-ink-muted">Smart alerts &amp; productivity reminders</p>
              </div>
            </div>

            <div className="flex shrink-0 items-center gap-1">
              <IconButton
                label="Refresh notifications"
                size="sm"
                icon={<RefreshCw className={cn('h-4 w-4', refreshing && 'animate-spin')} />}
                onClick={() => loadSmartAndServer(0, true)}
                className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
              />
              <IconButton
                label="Close panel"
                size="sm"
                icon={<X className="h-4 w-4" />}
                onClick={onClose}
                className="min-h-11 min-w-11 sm:min-h-0 sm:min-w-0"
              />
            </div>
          </div>

          {/* Quick Actions & Category Filters */}
          <div className="flex flex-col gap-2 border-b border-line bg-surface-sunken/40 px-4 py-2.5 sm:px-5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-xs font-medium text-ink-muted">
                {combinedNotifications.length} reminder{combinedNotifications.length === 1 ? '' : 's'}
              </span>
              <div className="flex items-center gap-3">
                {unreadCount > 0 && (
                  <button
                    type="button"
                    onClick={handleMarkAllRead}
                    className="inline-flex min-h-9 items-center gap-1 text-xs font-semibold text-blue-600 transition-colors hover:text-blue-700 dark:text-blue-400"
                  >
                    <CheckCheck className="h-3.5 w-3.5" />
                    Mark all read
                  </button>
                )}
                {combinedNotifications.length > 0 && (
                  <button
                    type="button"
                    onClick={handleClearHistory}
                    className="inline-flex min-h-9 items-center gap-1 text-xs font-semibold text-ink-muted transition-colors hover:text-rose-600"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                    Clear
                  </button>
                )}
              </div>
            </div>

            {/* Category pills (horizontally scrollable, no page overflow) */}
            <div
              role="tablist"
              aria-label="Notification categories"
              className="flex w-full items-center gap-1.5 overflow-x-auto py-0.5"
            >
              {ALL_NOTIFICATION_FILTER_OPTIONS.map(cat => (
                <button
                  key={cat.id}
                  type="button"
                  role="tab"
                  aria-selected={filter === cat.id}
                  onClick={() => setFilter(cat.id)}
                  className={cn(
                    'min-h-9 shrink-0 whitespace-nowrap rounded-full px-3 py-1 text-xs font-medium transition-all',
                    filter === cat.id
                      ? 'bg-blue-600 text-white shadow-xs'
                      : 'border border-line bg-surface text-ink-muted hover:bg-surface-sunken hover:text-ink'
                  )}
                >
                  {cat.label}
                </button>
              ))}
            </div>
          </div>

          {/* Notifications List */}
          <div className="min-h-0 flex-1 divide-y divide-line/60 overflow-y-auto overflow-x-hidden px-3 py-2 sm:px-4 sm:py-3">
            {loading ? (
              <div className="flex h-64 flex-col items-center justify-center gap-3 text-ink-muted">
                <Spinner size="md" />
                <span className="text-xs">Loading your reminders...</span>
              </div>
            ) : error ? (
              <div className="flex h-64 flex-col items-center justify-center gap-3 px-4 text-center text-ink-muted">
                <AlertTriangle className="h-6 w-6 text-rose-500" />
                <p className="text-xs">{error}</p>
                <Button size="sm" variant="secondary" onClick={() => loadSmartAndServer(0, true)}>
                  Try again
                </Button>
              </div>
            ) : combinedNotifications.length === 0 ? (
              <div className="flex h-72 flex-col items-center justify-center px-6 text-center">
                <div className="mb-3 flex h-12 w-12 items-center justify-center rounded-full bg-surface-sunken text-ink-muted">
                  <BellOff className="h-6 w-6 text-ink-subtle" />
                </div>
                <h3 className="text-sm font-semibold text-ink">No notifications</h3>
                <p className="mt-1 max-w-[16rem] text-xs text-ink-muted">
                  {filter === 'ALL'
                    ? "You're all caught up! Upcoming tasks, timetable events, learning goals, and milestones will appear here."
                    : `No ${filter.toLowerCase()} notifications right now.`}
                </p>
              </div>
            ) : (
              combinedNotifications.map(n => (
                <div
                  key={n.id}
                  onClick={() => handleNotificationClick(n)}
                  role="button"
                  tabIndex={0}
                  onKeyDown={e => (e.key === 'Enter' || e.key === ' ') && handleNotificationClick(n)}
                  className={cn(
                    'group relative my-1 flex cursor-pointer items-start gap-2.5 rounded-xl p-2.5 text-left transition-all sm:gap-3 sm:p-3',
                    !n.read
                      ? 'bg-blue-50/60 hover:bg-blue-100/60 dark:bg-blue-950/20 dark:hover:bg-blue-950/40'
                      : 'hover:bg-surface-sunken'
                  )}
                >
                  {/* Category icon */}
                  <span className="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-line bg-surface shadow-2xs">
                    {getCategoryIcon(n.category)}
                  </span>

                  {/* Content */}
                  <div className="min-w-0 flex-1">
                    <div className="mb-0.5 flex items-start justify-between gap-2">
                      <div className="flex min-w-0 flex-wrap items-center gap-1.5">
                        {!n.read && (
                          <span
                            className="h-2 w-2 shrink-0 rounded-full bg-blue-600"
                            title="Unread"
                            aria-label="Unread"
                          />
                        )}
                        <span className={cn('break-words text-xs font-semibold', !n.read && 'font-bold text-ink')}>
                          {n.title}
                        </span>
                        {n.priority === 'URGENT' && (
                          <span className="inline-flex shrink-0 items-center rounded bg-rose-100 px-1.5 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-900/60 dark:text-rose-300">
                            Urgent
                          </span>
                        )}
                        {n.priority === 'HIGH' && (
                          <span className="inline-flex shrink-0 items-center rounded bg-amber-100 px-1.5 py-0.5 text-[10px] font-semibold text-amber-700 dark:bg-amber-900/60 dark:text-amber-300">
                            High
                          </span>
                        )}
                      </div>
                      <span className="shrink-0 whitespace-nowrap text-[11px] text-ink-subtle">
                        {formatRelativeNotificationTime(n.createdAt)}
                      </span>
                    </div>

                    <p className="break-words text-xs leading-relaxed text-ink-muted">
                      {n.message}
                    </p>

                    {/* Interactive Actions */}
                    {n.actions && n.actions.length > 0 ? (
                      <div className="mt-2 flex flex-wrap items-center gap-1.5">
                        {n.actions.map(act => (
                          <button
                            key={act.id}
                            type="button"
                            onClick={e => handleAction(n, act, e)}
                            className={cn(
                              'min-h-8 rounded-lg px-2.5 py-1 text-[11px] font-semibold transition-colors',
                              act.variant === 'primary'
                                ? 'bg-brand-600 text-white hover:bg-brand-700'
                                : act.variant === 'secondary'
                                ? 'border border-line bg-surface text-ink-soft hover:bg-surface-sunken'
                                : 'text-ink-muted hover:bg-surface-sunken hover:text-ink'
                            )}
                          >
                            {act.label}
                          </button>
                        ))}
                      </div>
                    ) : (
                      n.referenceType && (
                        <div className="mt-1.5 flex items-center gap-1 text-[11px] font-medium text-blue-600 group-hover:underline dark:text-blue-400">
                          <span>Go to {n.referenceType.replace('_', ' ')}</span>
                          <ExternalLink className="h-3 w-3" />
                        </div>
                      )
                    )}
                  </div>

                  {/* Read & Delete controls (always accessible on touch) */}
                  <div className="flex shrink-0 flex-col items-end gap-1 sm:opacity-0 sm:transition-opacity sm:group-hover:opacity-100 sm:group-focus-within:opacity-100">
                    {!n.read && (
                      <IconButton
                        label="Mark as read"
                        size="sm"
                        icon={<Check className="h-3.5 w-3.5" />}
                        onClick={e => handleMarkAsRead(n, e)}
                        className="min-h-10 min-w-10 sm:min-h-0 sm:min-w-0"
                      />
                    )}
                    <IconButton
                      label="Delete notification"
                      size="sm"
                      variant="ghost"
                      icon={<Trash2 className="h-3.5 w-3.5 text-rose-500" />}
                      onClick={e => handleDelete(n, e)}
                      className="min-h-10 min-w-10 sm:min-h-0 sm:min-w-0"
                    />
                  </div>
                </div>
              ))
            )}

            {hasMore && !loading && (
              <div className="pt-3 pb-2 text-center">
                <Button size="sm" variant="secondary" onClick={() => loadSmartAndServer(page + 1)}>
                  Load previous notifications
                </Button>
              </div>
            )}
          </div>

          {/* Footer with settings shortcut */}
          <div className="flex items-center justify-between border-t border-line bg-surface-sunken/60 px-4 py-3 sm:px-5">
            <button
              type="button"
              onClick={() => {
                setActiveTab('settings');
                onClose();
              }}
              className="inline-flex min-h-10 items-center gap-1.5 text-xs font-semibold text-ink-muted transition-colors hover:text-ink"
            >
              <Settings className="h-3.5 w-3.5" />
              Notification Settings
            </button>
            <span className="text-[11px] text-ink-subtle">TimeFlow Reminders</span>
          </div>
        </div>
      </div>
    </div>
  );
};
