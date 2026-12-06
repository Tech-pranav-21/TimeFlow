import React, { useEffect, useState } from 'react';
import { Bell, CheckSquare, Clock, Compass, GraduationCap, Loader2, Menu, MessageSquare, Milestone, Plus, Calendar, Search, Tags } from 'lucide-react';
import { api } from '../../api.js';
import { useAuth } from '../../context/AuthContext.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import type { LearningItem, Roadmap, Task } from '../../types.js';
import { Badge, IconButton, cn } from '../ui/index.js';
import {
  CommandDialog,
  CommandEmpty,
  CommandGroup,
  CommandInput,
  CommandItem,
  CommandList,
  CommandSeparator,
} from '@/src/components/shadcn/command';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/src/components/shadcn/tooltip';
import { NAV_ITEMS, initialOf } from './navigation.js';
import { useDemoTimeLabel } from './useDemoTimeLabel.js';

const formatSeconds = (sec: number) => {
  const h = Math.floor(sec / 3600);
  const m = Math.floor((sec % 3600) / 60);
  const s = sec % 60;
  if (h > 0) {
    return `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
  }
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
};

export const Navbar: React.FC = () => {
  const { user, logout } = useAuth();
  const {
    activeTimer,
    elapsedSeconds,
    isTimerPaused,
    setIsAddTaskOpen,
    setIsAddActivityOpen,
    setIsCategoriesModalOpen,
    setIsFeedbackModalOpen,
    setActiveTab,
    navigateToItem,
    profile,
    isMobileMenuOpen,
    setIsMobileMenuOpen,
    unreadNotificationCount,
    isNotificationsOpen,
    setIsNotificationsOpen,
  } = useTimeFlow();

  const [commandOpen, setCommandOpen] = useState(false);
  const [searchLoading, setSearchLoading] = useState(false);
  const [searchTasks, setSearchTasks] = useState<Task[]>([]);
  const [searchLearning, setSearchLearning] = useState<LearningItem[]>([]);
  const [searchRoadmaps, setSearchRoadmaps] = useState<Roadmap[]>([]);
  const demoTimeLabel = useDemoTimeLabel(user);
  const displayName = profile?.fullName || user?.username || 'Account';

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setCommandOpen(prev => !prev);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);

  useEffect(() => {
    if (!commandOpen) return;
    let cancelled = false;
    setSearchLoading(true);
    Promise.all([
      api.getTasks().catch(() => [] as Task[]),
      api.getLearningItems().catch(() => [] as LearningItem[]),
      api.getRoadmaps().catch(() => [] as Roadmap[]),
    ])
      .then(([tasksData, learningData, roadmapsData]) => {
        if (cancelled) return;
        setSearchTasks(tasksData);
        setSearchLearning(learningData);
        setSearchRoadmaps(roadmapsData);
      })
      .finally(() => {
        if (!cancelled) setSearchLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [commandOpen]);

  return (
    <header className="sticky top-0 z-20 border-b border-line bg-surface/95 pt-[env(safe-area-inset-top)] backdrop-blur-sm">
      <div className="flex min-h-14 items-center justify-between gap-2 px-3 sm:gap-4 sm:px-6 lg:px-8">
      {/* Left: Mobile menu toggle + Search Bar */}
      <div className="flex min-w-0 flex-1 items-center gap-3">
        <IconButton
          label={isMobileMenuOpen ? 'Close navigation menu' : 'Open navigation menu'}
          icon={<Menu aria-hidden="true" className="h-5 w-5" />}
          aria-expanded={isMobileMenuOpen}
          aria-controls="mobile-navigation"
          onClick={() => setIsMobileMenuOpen(!isMobileMenuOpen)}
          className="lg:hidden text-ink-muted hover:text-ink"
        />

        {/* Mobile brand */}
        <button
          type="button"
          onClick={() => setActiveTab('dashboard')}
          aria-label="TimeFlow, go to dashboard"
          className="flex items-center gap-2 rounded-lg py-1 lg:hidden"
        >
          <span
            aria-hidden="true"
            className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-brand-600 text-white shadow-sm"
          >
            <Clock className="h-3.5 w-3.5" />
          </span>
          <span className="text-sm font-bold tracking-tight text-ink">TimeFlow</span>
        </button>

        {/* Global Command Search Trigger */}
        <button
          type="button"
          onClick={() => setCommandOpen(true)}
          aria-label="Search workspace (Ctrl+K)"
          className="hidden h-8 w-64 items-center justify-between gap-2 rounded-full border border-line bg-surface-sunken/60 px-3 text-sm text-ink-subtle transition-colors hover:border-line-strong hover:bg-surface hover:text-ink md:flex lg:w-72"
        >
          <span className="flex items-center gap-2 truncate">
            <Search aria-hidden="true" className="h-4 w-4 shrink-0 text-ink-subtle" />
            <span className="truncate">Search workspace...</span>
          </span>
          <kbd className="rounded border border-line bg-surface px-1.5 py-0.5 text-[10px] font-semibold text-ink-muted">
            Ctrl K
          </kbd>
        </button>

        {user?.isDemo && (
          <Badge tone="warning" pill icon={<Compass aria-hidden="true" />} className="max-sm:hidden">
            Demo mode{demoTimeLabel ? ` · ${demoTimeLabel}` : ''}
          </Badge>
        )}
      </div>

      {/* Right: Active timer + Actions + User avatar */}
      <div className="flex shrink-0 items-center gap-1.5 sm:gap-2">
        {/* Mobile search trigger */}
        <IconButton
          label="Search workspace"
          size="sm"
          icon={<Search aria-hidden="true" className="h-4 w-4" />}
          onClick={() => setCommandOpen(true)}
          className="md:hidden text-ink-muted hover:text-ink"
        />

        {/* Compact Active Timer status indicator (primary controls live in FloatingTimerBubble) */}
        {activeTimer && (
          <button
            type="button"
            onClick={() => setActiveTab('tracking')}
            aria-label={`Active timer (${isTimerPaused ? 'paused' : 'running'}): ${activeTimer.title}, ${formatSeconds(elapsedSeconds)}. Open time tracking`}
            title={`${activeTimer.title} (${isTimerPaused ? 'Paused' : 'Running'})`}
            className={cn(
              'hidden sm:inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-xs font-semibold transition-colors',
              isTimerPaused
                ? 'border-amber-200 bg-amber-50 text-amber-900 hover:bg-amber-100'
                : 'border-rose-200 bg-rose-50 text-rose-900 hover:bg-rose-100'
            )}
          >
            <span aria-hidden="true" className="relative flex h-2 w-2">
              {!isTimerPaused && (
                <span className="absolute inline-flex h-full w-full animate-ping rounded-full bg-rose-500 opacity-60" />
              )}
              <span className={cn('relative inline-flex h-2 w-2 rounded-full', isTimerPaused ? 'bg-amber-500' : 'bg-rose-600')} />
            </span>
            <span className="font-mono tabular-nums">{formatSeconds(elapsedSeconds)}</span>
          </button>
        )}

        {/* Notification Bell with unread count badge */}
        <Tooltip>
          <TooltipTrigger asChild>
            <button
              type="button"
              aria-label={unreadNotificationCount > 0 ? `${unreadNotificationCount} unread notifications` : 'Notifications'}
              onClick={() => setIsNotificationsOpen(!isNotificationsOpen)}
              className={cn(
                "relative flex h-10 w-10 items-center justify-center rounded-full text-ink-muted transition-colors hover:bg-surface-sunken hover:text-ink pointer-coarse:h-11 pointer-coarse:w-11 sm:h-8 sm:w-8",
                isNotificationsOpen && "bg-surface-sunken text-ink"
              )}
            >
              <Bell className="h-4 w-4" />
              {unreadNotificationCount > 0 && (
                <span className="absolute -top-1 -right-1 flex h-4 min-w-[1rem] items-center justify-center rounded-full bg-rose-600 px-1 text-[10px] font-bold text-white shadow-xs">
                  {unreadNotificationCount > 9 ? '9+' : unreadNotificationCount}
                </span>
              )}
            </button>
          </TooltipTrigger>
          <TooltipContent>
            {unreadNotificationCount > 0 ? `${unreadNotificationCount} unread notifications` : 'Notifications'}
          </TooltipContent>
        </Tooltip>

        {/* Quick actions — add task */}
        <Tooltip>
          <TooltipTrigger asChild>
            <IconButton
              label="Add new task"
              size="sm"
              icon={<Plus aria-hidden="true" className="h-4 w-4" />}
              onClick={() => setIsAddTaskOpen(true)}
              className="hidden sm:flex text-ink-muted hover:text-ink"
            />
          </TooltipTrigger>
          <TooltipContent>Add new task</TooltipContent>
        </Tooltip>

        {/* Add activity / schedule */}
        <Tooltip>
          <TooltipTrigger asChild>
            <IconButton
              label="Add schedule block"
              size="sm"
              icon={<Calendar aria-hidden="true" className="h-4 w-4" />}
              onClick={() => setIsAddActivityOpen(true)}
              className="hidden sm:flex text-ink-muted hover:text-ink"
            />
          </TooltipTrigger>
          <TooltipContent>Add schedule block</TooltipContent>
        </Tooltip>

        {/* Feedback & Support */}
        <Tooltip>
          <TooltipTrigger asChild>
            <IconButton
              label="Contact & Feedback"
              size="sm"
              icon={<MessageSquare aria-hidden="true" className="h-4 w-4" />}
              onClick={() => setIsFeedbackModalOpen(true)}
              className="text-ink-muted hover:text-ink"
            />
          </TooltipTrigger>
          <TooltipContent>Contact &amp; Feedback</TooltipContent>
        </Tooltip>

        {/* Divider */}
        <div className="h-6 w-px bg-line mx-1 hidden sm:block" />

        {/* User profile button */}
        <button
          type="button"
          onClick={() => setActiveTab('profile')}
          aria-label={`Profile: ${displayName}`}
          className="flex items-center gap-2 rounded-xl p-1 text-left transition-colors hover:bg-surface-sunken"
        >
          <div className="relative">
            <span
              aria-hidden="true"
              className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-purple-100 text-xs font-bold text-purple-700 dark:bg-purple-900/40 dark:text-purple-300"
            >
              {initialOf(displayName)}
            </span>
            <span
              aria-hidden="true"
              className="absolute bottom-0 right-0 h-2 w-2 rounded-full bg-emerald-500 ring-2 ring-surface"
            />
          </div>
          <div className="hidden min-w-0 md:block">
            <span className="block max-w-[8rem] truncate text-xs font-bold leading-tight text-ink">
              {displayName}
            </span>
            <span className="block max-w-[8rem] truncate text-[11px] leading-tight text-ink-muted">
              {profile?.position || 'Personal mode'}
            </span>
          </div>
        </button>
      </div>
      </div>

      <CommandDialog
        open={commandOpen}
        onOpenChange={setCommandOpen}
        title="Search TimeFlow"
        description="Jump to pages, tasks, learning goals, or roadmap topics."
      >
        <CommandInput placeholder="Search pages, tasks, learning goals, topics..." />
        <CommandList>
          {searchLoading ? (
            <div role="status" className="flex items-center justify-center gap-2 py-8 text-sm text-muted-foreground">
              <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
              <span>Loading workspace items...</span>
            </div>
          ) : (
            <CommandEmpty>No matching pages, tasks, learning goals, or topics found.</CommandEmpty>
          )}

          <CommandGroup heading="Pages">
            {NAV_ITEMS.map(item => {
              const Icon = item.icon;
              return (
                <CommandItem
                  key={item.id}
                  value={`page-${item.id}`}
                  keywords={[item.label, item.shortLabel ?? '']}
                  onSelect={() => {
                    setActiveTab(item.id);
                    setCommandOpen(false);
                  }}
                >
                  <Icon className="h-4 w-4" aria-hidden="true" />
                  <span>{item.label}</span>
                </CommandItem>
              );
            })}
          </CommandGroup>

          <CommandSeparator />

          <CommandGroup heading="Quick Actions">
            <CommandItem
              value="action-new-task"
              keywords={['add', 'create', 'task']}
              onSelect={() => {
                setCommandOpen(false);
                setIsAddTaskOpen(true);
              }}
            >
              <Plus className="h-4 w-4" aria-hidden="true" />
              <span>New task</span>
            </CommandItem>
            <CommandItem
              value="action-new-schedule"
              keywords={['add', 'timetable', 'schedule', 'block']}
              onSelect={() => {
                setCommandOpen(false);
                setIsAddActivityOpen(true);
              }}
            >
              <Calendar className="h-4 w-4" aria-hidden="true" />
              <span>Add schedule block</span>
            </CommandItem>
            <CommandItem
              value="action-categories"
              keywords={['categories', 'tags', 'colors']}
              onSelect={() => {
                setCommandOpen(false);
                setIsCategoriesModalOpen(true);
              }}
            >
              <Tags className="h-4 w-4" aria-hidden="true" />
              <span>Manage categories</span>
            </CommandItem>
          </CommandGroup>

          {searchTasks.length > 0 && (
            <>
              <CommandSeparator />
              <CommandGroup heading="Tasks">
                {searchTasks.map(t => (
                  <CommandItem
                    key={t.id}
                    value={`task-${t.id}`}
                    keywords={[t.title, t.status, t.date, t.description ?? '']}
                    onSelect={() => {
                      navigateToItem('tasks', t.id);
                      setCommandOpen(false);
                    }}
                  >
                    <CheckSquare className="h-4 w-4" aria-hidden="true" />
                    <span className="truncate flex-1">{t.title}</span>
                    <span className="text-xs text-muted-foreground tabular-nums">{t.date}</span>
                  </CommandItem>
                ))}
              </CommandGroup>
            </>
          )}

          {searchLearning.length > 0 && (
            <>
              <CommandSeparator />
              <CommandGroup heading="Learning Goals">
                {searchLearning.map(area => (
                  <CommandItem
                    key={area.id}
                    value={`learning-${area.id}`}
                    keywords={[area.title, area.type, area.status]}
                    onSelect={() => {
                      navigateToItem('learning', area.id);
                      setCommandOpen(false);
                    }}
                  >
                    <GraduationCap className="h-4 w-4" aria-hidden="true" />
                    <span className="truncate flex-1">{area.title}</span>
                    <span className="text-xs text-muted-foreground tabular-nums">{area.progressPercentage}%</span>
                  </CommandItem>
                ))}
              </CommandGroup>
            </>
          )}

          {searchRoadmaps.some(r => r.topics.length > 0) && (
            <>
              <CommandSeparator />
              <CommandGroup heading="Roadmap Topics">
                {searchRoadmaps.flatMap(rm =>
                  rm.topics.map(topic => (
                    <CommandItem
                      key={topic.id}
                      value={`topic-${topic.id}`}
                      keywords={[topic.title, rm.title, topic.month]}
                      onSelect={() => {
                        navigateToItem('roadmap', topic.id);
                        setCommandOpen(false);
                      }}
                    >
                      <Milestone className="h-4 w-4" aria-hidden="true" />
                      <span className="truncate flex-1">{topic.title}</span>
                      <span className="truncate max-w-28 text-xs text-muted-foreground">{rm.title}</span>
                    </CommandItem>
                  ))
                )}
              </CommandGroup>
            </>
          )}
        </CommandList>
      </CommandDialog>
    </header>
  );
};
