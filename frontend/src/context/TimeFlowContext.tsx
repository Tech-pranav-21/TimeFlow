import React, { createContext, useContext, useState, useEffect, useCallback, useRef } from 'react';
import type { Category, UserProfile, UserSettings, ActiveTimer, TimeRecord, ScheduleType } from '../types.js';
import { api } from '../api.js';
import { useAuth } from './AuthContext.js';
import { applyTheme, storedTheme } from '../lib/userPreferences.js';
import {
  type TimerPauseState,
  clearTimerPauseState,
  computeElapsedSeconds,
  createInitialPauseState,
  loadTimerPauseState,
  pauseStateFromActiveTimer,
  pauseTimerState,
  resumeTimerState,
  saveTimerPauseState,
} from '../lib/timerState.js';
import { isSameTimerTarget } from '../lib/timerSwitch.js';

const TIMER_SYNC_KEY = 'timeflow_timer_sync';

function notifyTimerTabs() {
  try {
    window.localStorage.setItem(TIMER_SYNC_KEY, String(Date.now()));
  } catch {
    // Ignore storage quota/privacy mode errors
  }
}

export type NavTab =
  | 'dashboard'
  | 'timetable'
  | 'tasks'
  | 'tracking'
  | 'roadmap'
  | 'learning'
  | 'analytics'
  | 'profile'
  | 'settings';

// Tracks the lifecycle of the settings fetch so consumers (e.g. SettingsView)
// can tell "still loading" and "failed to load" apart from "loaded", instead
// of treating a null `settings` value as if it were valid, empty data.
export type SettingsStatus = 'idle' | 'loading' | 'loaded' | 'error';

export interface TaskModalDraft {
  initialDate?: string;
  initialTime?: string;
  title?: string;
  categoryId?: string;
  learningAreaId?: string;
  roadmapTopicId?: string;
  estimatedTimeMinutes?: number;
  description?: string;
}

interface TimeFlowContextType {
  activeTab: NavTab;
  setActiveTab: (tab: NavTab) => void;
  categories: Category[];
  refreshCategories: () => Promise<void>;
  profile: UserProfile | null;
  refreshProfile: () => Promise<void>;
  settings: UserSettings | null;
  settingsStatus: SettingsStatus;
  settingsError: string | null;
  refreshSettings: () => Promise<void>;
  // The application's configured timezone (see UserSettings.appTimezone),
  // null until settings have loaded. Pass this to lib/appDate.ts's helpers
  // instead of computing "today" from the browser's own clock (Issue 24).
  appTimezone: string | null;
  timeFormat: UserSettings['timeFormat'];
  activeTimer: ActiveTimer | null;
  elapsedSeconds: number;
  isTimerPaused: boolean;
  timerBusy: boolean;
  startTimer: (payload: {
    title: string;
    taskId?: string;
    timetableEntryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
    categoryId?: string;
    plannedMinutes: number;
  }) => Promise<void>;
  pauseTimer: () => Promise<void>;
  resumeTimer: () => Promise<void>;
  stopTimer: (notes?: string) => Promise<TimeRecord | null>;
  refreshTimer: () => Promise<void>;
  isAddActivityOpen: boolean;
  setIsAddActivityOpen: (open: boolean) => void;
  activityModalDraft: {
    initialDate?: string;
    initialStartTime?: string;
    initialEndTime?: string;
    initialScheduleType?: ScheduleType;
    title?: string;
    categoryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
  } | null;
  openAddActivityModal: (draft?: {
    initialDate?: string;
    initialStartTime?: string;
    initialEndTime?: string;
    initialScheduleType?: ScheduleType;
    title?: string;
    categoryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
  }) => void;
  clearActivityModalDraft: () => void;
  isAddTaskOpen: boolean;
  setIsAddTaskOpen: (open: boolean) => void;
  taskModalInitialDate?: string;
  taskModalInitialTime?: string;
  taskModalDraft: TaskModalDraft | null;
  openAddTaskModal: (dateOrDraft?: string | TaskModalDraft, initialTime?: string) => void;
  clearTaskModalDraft: () => void;
  focusedEntity: { tab: NavTab; id: string } | null;
  navigateToItem: (tab: NavTab, id?: string) => void;
  clearFocusedEntity: () => void;
  isCategoriesModalOpen: boolean;
  setIsCategoriesModalOpen: (open: boolean) => void;
  isFeedbackModalOpen: boolean;
  setIsFeedbackModalOpen: (open: boolean) => void;
  isMobileMenuOpen: boolean;
  setIsMobileMenuOpen: (open: boolean) => void;
  unreadNotificationCount: number;
  refreshUnreadNotificationCount: () => Promise<void>;
  isNotificationsOpen: boolean;
  setIsNotificationsOpen: (open: boolean) => void;
  pendingTrackingDraft: {
    title: string;
    categoryId?: string;
    taskId?: string;
    timetableEntryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
    plannedMinutes?: number;
  } | null;
  setPendingTrackingDraft: (draft: {
    title: string;
    categoryId?: string;
    taskId?: string;
    timetableEntryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
    plannedMinutes?: number;
  } | null) => void;
  toastMessage: { id: number; text: string; type: 'success' | 'info' | 'warning' | 'error' } | null;
  showToast: (text: string, type?: 'success' | 'info' | 'warning' | 'error') => void;
  dismissToast: () => void;
}

const TimeFlowContext = createContext<TimeFlowContextType | undefined>(undefined);

export function TimeFlowProvider({ children }: { children: React.ReactNode }) {
  const { user } = useAuth();
  const [activeTab, setActiveTab] = useState<NavTab>('dashboard');
  const [categories, setCategories] = useState<Category[]>([]);
  const [profile, setProfile] = useState<UserProfile | null>(null);
  const [settings, setSettings] = useState<UserSettings | null>(null);
  const [settingsStatus, setSettingsStatus] = useState<SettingsStatus>('idle');
  const [settingsError, setSettingsError] = useState<string | null>(null);
  const [activeTimer, setActiveTimer] = useState<ActiveTimer | null>(null);
  const [pauseState, setPauseState] = useState<TimerPauseState | null>(null);
  const [elapsedSeconds, setElapsedSeconds] = useState<number>(0);
  const [timerBusy, setTimerBusy] = useState<boolean>(false);
  const timerSwitchInFlight = useRef(false);
  const appTimezone = settings?.appTimezone ?? null;
  const timeFormat = settings?.timeFormat ?? '24h';

  useEffect(() => {
    const preference = settings?.theme ?? storedTheme(localStorage) ?? 'system';
    const media = window.matchMedia?.('(prefers-color-scheme: dark)');
    const apply = () => applyTheme(preference, media?.matches ?? false);
    apply();
    if (preference !== 'system' || !media) return;
    media.addEventListener('change', apply);
    return () => media.removeEventListener('change', apply);
  }, [settings?.theme]);

  const [isAddActivityOpen, setIsAddActivityOpen] = useState(false);
  const [activityModalDraft, setActivityModalDraft] = useState<{
    initialDate?: string;
    initialStartTime?: string;
    initialEndTime?: string;
    initialScheduleType?: ScheduleType;
    title?: string;
    categoryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
  } | null>(null);
  const [isAddTaskOpen, setIsAddTaskOpen] = useState(false);
  const [taskModalInitialDate, setTaskModalInitialDate] = useState<string | undefined>(undefined);
  const [taskModalInitialTime, setTaskModalInitialTime] = useState<string | undefined>(undefined);
  const [taskModalDraft, setTaskModalDraft] = useState<TaskModalDraft | null>(null);
  const [focusedEntity, setFocusedEntity] = useState<{ tab: NavTab; id: string } | null>(null);
  const [isCategoriesModalOpen, setIsCategoriesModalOpen] = useState(false);
  const [isFeedbackModalOpen, setIsFeedbackModalOpen] = useState(false);
  const [isMobileMenuOpen, setIsMobileMenuOpen] = useState(false);
  const [unreadNotificationCount, setUnreadNotificationCount] = useState<number>(0);
  const [isNotificationsOpen, setIsNotificationsOpen] = useState<boolean>(false);
  const [pendingTrackingDraft, setPendingTrackingDraft] = useState<{
    title: string;
    categoryId?: string;
    taskId?: string;
    timetableEntryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
    plannedMinutes?: number;
  } | null>(null);

  const userId = user?.id ?? null;
  const userIdRef = useRef<string | null>(userId);
  userIdRef.current = userId;

  const refreshUnreadNotificationCount = useCallback(async () => {
    const activeUserId = userId;
    if (!activeUserId) {
      setUnreadNotificationCount(0);
      return;
    }
    try {
      const res = await api.getUnreadNotificationCount();
      if (userIdRef.current !== activeUserId) return;
      setUnreadNotificationCount(res.unreadCount || 0);
    } catch (e) {
      // Fail silently for background unread count fetch
    }
  }, [userId]);

  const openAddTaskModal = useCallback((dateOrDraft?: string | TaskModalDraft, initialTime?: string) => {
    if (typeof dateOrDraft === 'object' && dateOrDraft !== null) {
      setTaskModalDraft(dateOrDraft);
      setTaskModalInitialDate(dateOrDraft.initialDate);
      setTaskModalInitialTime(dateOrDraft.initialTime);
    } else {
      const dateStr = typeof dateOrDraft === 'string' ? dateOrDraft : undefined;
      const draft: TaskModalDraft | null =
        dateStr !== undefined || initialTime !== undefined
          ? { initialDate: dateStr, initialTime }
          : null;
      setTaskModalDraft(draft);
      setTaskModalInitialDate(dateStr);
      setTaskModalInitialTime(initialTime);
    }
    setIsAddTaskOpen(true);
  }, []);

  const clearTaskModalDraft = useCallback(() => {
    setTaskModalDraft(null);
    setTaskModalInitialDate(undefined);
    setTaskModalInitialTime(undefined);
  }, []);

  const openAddActivityModal = useCallback((draft?: {
    initialDate?: string;
    initialStartTime?: string;
    initialEndTime?: string;
    initialScheduleType?: ScheduleType;
    title?: string;
    categoryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
  }) => {
    setActivityModalDraft(draft ?? null);
    setIsAddActivityOpen(true);
  }, []);

  const clearActivityModalDraft = useCallback(() => {
    setActivityModalDraft(null);
  }, []);

  const navigateToItem = useCallback((tab: NavTab, id?: string) => {
    setFocusedEntity(id ? { tab, id } : null);
    setActiveTab(tab);
  }, []);

  const clearFocusedEntity = useCallback(() => {
    setFocusedEntity(null);
  }, []);

  const [toastMessage, setToastMessage] = useState<{
    id: number;
    text: string;
    type: 'success' | 'info' | 'warning' | 'error';
  } | null>(null);
  const toastTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const toastSeq = useRef(0);

  const dismissToast = useCallback(() => {
    if (toastTimer.current) {
      clearTimeout(toastTimer.current);
      toastTimer.current = null;
    }
    setToastMessage(null);
  }, []);

  // A new toast replaces the current one and restarts the clock (previously the first toast's timer could dismiss
  // the second one early). Errors stay a little longer so they can be read; each toast has a new id so a repeated
  // message is announced again by screen readers.
  const showToast = useCallback(
    (text: string, type: 'success' | 'info' | 'warning' | 'error' = 'info') => {
      if (toastTimer.current) clearTimeout(toastTimer.current);
      toastSeq.current += 1;
      setToastMessage({ id: toastSeq.current, text, type });
      toastTimer.current = setTimeout(() => {
        toastTimer.current = null;
        setToastMessage(null);
      }, type === 'error' ? 7000 : 4500);
    },
    []
  );

  useEffect(
    () => () => {
      if (toastTimer.current) clearTimeout(toastTimer.current);
    },
    []
  );

  const refreshCategories = useCallback(async () => {
    const activeUserId = userId;
    if (!activeUserId) return;
    try {
      const cats = await api.getCategories();
      if (userIdRef.current !== activeUserId) return;
      setCategories(cats);
    } catch (e: any) {
      console.error('Failed to load categories:', e);
    }
  }, [userId]);

  const refreshProfile = useCallback(async () => {
    const activeUserId = userId;
    if (!activeUserId) return;
    try {
      const p = await api.getProfile();
      if (userIdRef.current !== activeUserId) return;
      setProfile(p);
    } catch (e: any) {
      console.error('Failed to load profile:', e);
    }
  }, [userId]);

  const refreshSettings = useCallback(async () => {
    const activeUserId = userId;
    if (!activeUserId) return;
    setSettingsStatus('loading');
    setSettingsError(null);
    try {
      const s = await api.getSettings();
      if (userIdRef.current !== activeUserId) return;
      setSettings(s);
      setSettingsStatus('loaded');
    } catch (e: any) {
      if (userIdRef.current !== activeUserId) return;
      console.error('Failed to load settings:', e);
      // Intentionally do NOT clear `settings` here: if we previously loaded
      // real settings, a later failed refresh should not wipe them out from
      // under an open Settings screen. Consumers use `settingsStatus` to
      // decide whether it's safe to show/edit/save the settings form.
      setSettingsStatus('error');
      setSettingsError(e?.message || 'Failed to load settings');
    }
  }, [userId]);

  const refreshTimer = useCallback(async () => {
    const activeUserId = userId;
    if (!activeUserId) {
      setActiveTimer(null);
      setPauseState(null);
      return;
    }
    try {
      const { active } = await api.getActiveTimer();
      if (userIdRef.current !== activeUserId) return;
      setActiveTimer(active);
      if (active) {
        const serverPause = pauseStateFromActiveTimer(active);
        const nextPause = serverPause ?? loadTimerPauseState(active.id, window.localStorage);
        setPauseState(nextPause);
        saveTimerPauseState(nextPause, window.localStorage);
      } else {
        setPauseState(null);
        clearTimerPauseState(window.localStorage);
      }
    } catch (e: any) {
      console.error('Failed to load active timer:', e);
    }
  }, [userId]);

  useEffect(() => {
    if (userId) {
      refreshCategories();
      refreshProfile();
      refreshSettings();
      refreshTimer();
      refreshUnreadNotificationCount();
      const interval = setInterval(refreshUnreadNotificationCount, 60000);
      return () => clearInterval(interval);
    } else {
      setCategories([]);
      setProfile(null);
      setSettings(null);
      setSettingsStatus('idle');
      setSettingsError(null);
      setActiveTimer(null);
      setPauseState(null);
      clearTimerPauseState(window.localStorage);
      setElapsedSeconds(0);
      setUnreadNotificationCount(0);
    }
  }, [userId, refreshCategories, refreshProfile, refreshSettings, refreshTimer, refreshUnreadNotificationCount]);

  // Live timer tick & background/foreground reconciliation
  useEffect(() => {
    if (!activeTimer) {
      setElapsedSeconds(0);
      return;
    }

    const calcElapsed = () => {
      setElapsedSeconds(computeElapsedSeconds(activeTimer, pauseState, Date.now()));
    };

    calcElapsed();

    const handleVisibilityOrFocus = () => {
      if (document.visibilityState === 'visible') {
        calcElapsed();
      }
    };

    document.addEventListener('visibilitychange', handleVisibilityOrFocus);
    window.addEventListener('focus', calcElapsed);

    if (pauseState?.isPaused) {
      return () => {
        document.removeEventListener('visibilitychange', handleVisibilityOrFocus);
        window.removeEventListener('focus', calcElapsed);
      };
    }

    const interval = setInterval(calcElapsed, 1000);
    return () => {
      clearInterval(interval);
      document.removeEventListener('visibilitychange', handleVisibilityOrFocus);
      window.removeEventListener('focus', calcElapsed);
    };
  }, [activeTimer, pauseState]);

  // Multi-tab and app-return synchronization: re-fetch server timer when tab
  // regains focus/visibility or another tab updates TIMER_SYNC_KEY.
  useEffect(() => {
    if (!userId) return;
    let lastSyncAt = 0;
    const syncFromServer = () => {
      const now = Date.now();
      if (now - lastSyncAt < 2000) return;
      lastSyncAt = now;
      void refreshTimer();
    };
    const onVisibility = () => {
      if (document.visibilityState === 'visible') syncFromServer();
    };
    const onStorage = (e: StorageEvent) => {
      if (e.key === TIMER_SYNC_KEY) {
        void refreshTimer();
      }
    };
    document.addEventListener('visibilitychange', onVisibility);
    window.addEventListener('focus', syncFromServer);
    window.addEventListener('storage', onStorage);
    return () => {
      document.removeEventListener('visibilitychange', onVisibility);
      window.removeEventListener('focus', syncFromServer);
      window.removeEventListener('storage', onStorage);
    };
  }, [userId, refreshTimer]);

  const startTimer = async (payload: {
    title: string;
    taskId?: string;
    timetableEntryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
    categoryId?: string;
    plannedMinutes: number;
  }) => {
    if (timerSwitchInFlight.current) {
      showToast('Timer update already in progress, please wait…', 'info');
      return;
    }

    if (isSameTimerTarget(activeTimer, payload)) {
      if (pauseState?.isPaused) {
        await resumeTimer();
      } else {
        showToast(`Already tracking "${activeTimer?.title}"`, 'info');
      }
      return;
    }

    timerSwitchInFlight.current = true;
    setTimerBusy(true);
    try {
      const result = await api.switchTimer(payload);

      if (result.stoppedRecord) {
        window.dispatchEvent(new CustomEvent('timeflow_record_updated'));
        window.dispatchEvent(new CustomEvent('timeflow_task_updated'));
        if (result.stoppedRecord.roadmapTopicId) {
          window.dispatchEvent(new CustomEvent('timeflow_roadmap_updated'));
        }
        if (result.stoppedRecord.learningAreaId) {
          window.dispatchEvent(new CustomEvent('timeflow_learning_updated'));
        }
      }

      const initialPause = pauseStateFromActiveTimer(result.active) ?? createInitialPauseState(result.active.id);
      setActiveTimer(result.active);
      setPauseState(initialPause);
      saveTimerPauseState(initialPause, window.localStorage);
      notifyTimerTabs();

      if (result.stoppedRecord) {
        showToast(
          `Saved "${result.stoppedRecord.title}" (${result.stoppedRecord.actualMinutes}m) and started "${payload.title}"`,
          'success'
        );
      } else {
        showToast(`Started tracking: "${payload.title}"`, 'success');
      }
    } catch (e: any) {
      showToast(e?.message || 'Failed to start timer', 'error');
      throw e;
    } finally {
      timerSwitchInFlight.current = false;
      setTimerBusy(false);
    }
  };

  const pauseTimer = useCallback(async () => {
    if (!activeTimer || timerSwitchInFlight.current) return;
    timerSwitchInFlight.current = true;
    setTimerBusy(true);
    try {
      const updated = await api.pauseTimer();
      const next = pauseStateFromActiveTimer(updated) ?? pauseTimerState(
        pauseState && pauseState.timerId === activeTimer.id ? pauseState : createInitialPauseState(activeTimer.id),
        Date.now()
      );
      setActiveTimer(updated);
      setPauseState(next);
      saveTimerPauseState(next, window.localStorage);
      setElapsedSeconds(computeElapsedSeconds(updated, next, Date.now()));
      notifyTimerTabs();
      showToast('Timer paused', 'info');
    } catch (e: any) {
      showToast(e.message || 'Failed to pause timer', 'error');
    } finally {
      timerSwitchInFlight.current = false;
      setTimerBusy(false);
    }
  }, [activeTimer, pauseState, showToast]);

  const resumeTimer = useCallback(async () => {
    if (!activeTimer || timerSwitchInFlight.current) return;
    timerSwitchInFlight.current = true;
    setTimerBusy(true);
    try {
      const updated = await api.resumeTimer();
      const next = pauseStateFromActiveTimer(updated) ?? resumeTimerState(
        pauseState && pauseState.timerId === activeTimer.id ? pauseState : createInitialPauseState(activeTimer.id),
        Date.now()
      );
      setActiveTimer(updated);
      setPauseState(next);
      saveTimerPauseState(next, window.localStorage);
      setElapsedSeconds(computeElapsedSeconds(updated, next, Date.now()));
      notifyTimerTabs();
      showToast('Timer resumed', 'success');
    } catch (e: any) {
      showToast(e.message || 'Failed to resume timer', 'error');
    } finally {
      timerSwitchInFlight.current = false;
      setTimerBusy(false);
    }
  }, [activeTimer, pauseState, showToast]);

  const stopTimer = async (notes?: string): Promise<TimeRecord | null> => {
    if (timerSwitchInFlight.current) return null;
    timerSwitchInFlight.current = true;
    setTimerBusy(true);
    try {
      const record = await api.stopTimer(notes);
      setActiveTimer(null);
      setPauseState(null);
      clearTimerPauseState(window.localStorage);
      setElapsedSeconds(0);
      notifyTimerTabs();
      showToast(`Logged ${record.actualMinutes}m for "${record.title}"`, 'success');
      window.dispatchEvent(new CustomEvent('timeflow_record_updated'));
      window.dispatchEvent(new CustomEvent('timeflow_task_updated'));
      if (record.roadmapTopicId) {
        window.dispatchEvent(new CustomEvent('timeflow_roadmap_updated'));
      }
      if (record.learningAreaId) {
        window.dispatchEvent(new CustomEvent('timeflow_learning_updated'));
      }
      return record;
    } catch (e: any) {
      showToast(e.message || 'Failed to stop timer', 'error');
      return null;
    } finally {
      timerSwitchInFlight.current = false;
      setTimerBusy(false);
    }
  };

  return (
    <TimeFlowContext.Provider
      value={{
        activeTab,
        setActiveTab,
        categories,
        refreshCategories,
        profile,
        refreshProfile,
        settings,
        settingsStatus,
        settingsError,
        refreshSettings,
        appTimezone,
        timeFormat,
        activeTimer,
        elapsedSeconds,
        isTimerPaused: Boolean(pauseState?.isPaused),
        timerBusy,
        startTimer,
        pauseTimer,
        resumeTimer,
        stopTimer,
        refreshTimer,
        isAddActivityOpen,
        setIsAddActivityOpen,
        activityModalDraft,
        openAddActivityModal,
        clearActivityModalDraft,
        isAddTaskOpen,
        setIsAddTaskOpen,
        taskModalInitialDate,
        taskModalInitialTime,
        taskModalDraft,
        openAddTaskModal,
        clearTaskModalDraft,
        focusedEntity,
        navigateToItem,
        clearFocusedEntity,
        isCategoriesModalOpen,
        setIsCategoriesModalOpen,
        isFeedbackModalOpen,
        setIsFeedbackModalOpen,
        isMobileMenuOpen,
        setIsMobileMenuOpen,
        unreadNotificationCount,
        refreshUnreadNotificationCount,
        isNotificationsOpen,
        setIsNotificationsOpen,
        pendingTrackingDraft,
        setPendingTrackingDraft,
        toastMessage,
        showToast,
        dismissToast,
      }}
    >
      {children}
    </TimeFlowContext.Provider>
  );
}

export function useTimeFlow(): TimeFlowContextType {
  const context = useContext(TimeFlowContext);
  if (!context) {
    throw new Error('useTimeFlow must be used within a TimeFlowProvider');
  }
  return context;
}
