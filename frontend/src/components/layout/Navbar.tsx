import React, { useState } from 'react';
import { Bell, Clock, Compass, LogOut, Menu, MessageSquare, Pause, Play, Plus, Calendar, Search, Square, Tags } from 'lucide-react';
import { useAuth } from '../../context/AuthContext.js';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { Badge, Button, IconButton, cn } from '../ui/index.js';
import { initialOf } from './navigation.js';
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
    pauseTimer,
    resumeTimer,
    stopTimer,
    setIsAddTaskOpen,
    setIsAddActivityOpen,
    setIsCategoriesModalOpen,
    setIsFeedbackModalOpen,
    setActiveTab,
    profile,
    isMobileMenuOpen,
    setIsMobileMenuOpen,
    unreadNotificationCount,
    isNotificationsOpen,
    setIsNotificationsOpen,
  } = useTimeFlow();

  const [searchVal, setSearchVal] = useState('');
  const demoTimeLabel = useDemoTimeLabel(user);
  const displayName = profile?.fullName || user?.username || 'Account';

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
            className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-blue-600 text-white shadow-sm"
          >
            <Clock className="h-3.5 w-3.5" />
          </span>
          <span className="text-sm font-bold tracking-tight text-ink">TimeFlow</span>
        </button>

        {/* Search input */}
        <div className="relative hidden w-64 md:block lg:w-72">
          <Search
            aria-hidden="true"
            className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-subtle"
          />
          <input
            type="search"
            aria-label="Search"
            placeholder="Search anything..."
            value={searchVal}
            onChange={e => setSearchVal(e.target.value)}
            className="h-8 w-full rounded-full border border-line bg-surface-sunken/60 pl-9 pr-3 text-sm text-ink placeholder:text-ink-subtle focus:border-brand-500 focus:bg-surface focus:outline-none focus:ring-1 focus:ring-brand-500 transition-colors"
          />
        </div>

        {user?.isDemo && (
          <Badge tone="warning" pill icon={<Compass aria-hidden="true" />} className="max-sm:hidden">
            Demo mode{demoTimeLabel ? ` · ${demoTimeLabel}` : ''}
          </Badge>
        )}
      </div>

      {/* Right: Active timer + Actions + User avatar */}
      <div className="flex shrink-0 items-center gap-1.5 sm:gap-2">
        {/* Active Timer Pill if running or paused */}
        {activeTimer && (
          <div
            role="timer"
            aria-label={`Timer ${isTimerPaused ? 'paused' : 'running'}: ${activeTimer.title}`}
            className={cn(
              'flex items-center gap-1.5 rounded-xl border py-1 pl-2.5 pr-1 sm:gap-2',
              isTimerPaused
                ? 'border-amber-200 bg-amber-50'
                : 'border-rose-200 bg-rose-50'
            )}
          >
            <span aria-hidden="true" className="relative flex h-2 w-2">
              {!isTimerPaused && (
                <span className="absolute inline-flex h-full w-full animate-ping rounded-full bg-rose-500 opacity-60" />
              )}
              <span className={cn('relative inline-flex h-2 w-2 rounded-full', isTimerPaused ? 'bg-amber-500' : 'bg-rose-600')} />
            </span>
            <span className={cn('hidden max-w-[9rem] truncate text-xs font-medium sm:inline', isTimerPaused ? 'text-amber-950' : 'text-rose-950')}>
              {activeTimer.title}
            </span>
            <span className={cn('font-mono text-xs font-semibold tabular-nums', isTimerPaused ? 'text-amber-800' : 'text-rose-800')}>
              {formatSeconds(elapsedSeconds)}
            </span>
            <IconButton
              label={isTimerPaused ? 'Resume timer' : 'Pause timer'}
              size="sm"
              variant="ghost"
              icon={isTimerPaused ? <Play aria-hidden="true" className="h-3 w-3 fill-current" /> : <Pause aria-hidden="true" className="h-3 w-3" />}
              onClick={() => (isTimerPaused ? resumeTimer() : pauseTimer())}
            />
            <IconButton
              label="Stop timer and save time"
              size="sm"
              variant="danger-subtle"
              icon={<Square aria-hidden="true" className="h-3 w-3 fill-current" />}
              onClick={() => stopTimer()}
            />
          </div>
        )}

        {/* Notification Bell with unread count badge */}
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

        {/* Quick actions dropdown — add task */}
        <IconButton
          label="Add new task"
          size="sm"
          icon={<Plus aria-hidden="true" className="h-4 w-4" />}
          onClick={() => setIsAddTaskOpen(true)}
          className="hidden sm:flex text-ink-muted hover:text-ink"
        />

        {/* Add activity / schedule */}
        <IconButton
          label="Add schedule block"
          size="sm"
          icon={<Calendar aria-hidden="true" className="h-4 w-4" />}
          onClick={() => setIsAddActivityOpen(true)}
          className="hidden sm:flex text-ink-muted hover:text-ink"
        />

        {/* Feedback & Support */}
        <IconButton
          label="Contact & Feedback"
          size="sm"
          icon={<MessageSquare aria-hidden="true" className="h-4 w-4" />}
          onClick={() => setIsFeedbackModalOpen(true)}
          className="text-ink-muted hover:text-ink"
        />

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
    </header>
  );
};
