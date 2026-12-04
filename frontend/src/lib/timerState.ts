import type { ActiveTimer } from '../types.js';

export const TIMER_PAUSE_STORAGE_KEY = 'timeflow-timer-pause-state';

export interface TimerPauseState {
  timerId: string;
  isPaused: boolean;
  pausedAt: number | null;
  accumulatedPausedMs: number;
}

export interface StorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

export function createInitialPauseState(timerId: string): TimerPauseState {
  return {
    timerId,
    isPaused: false,
    pausedAt: null,
    accumulatedPausedMs: 0,
  };
}

export function pauseStateFromActiveTimer(active: ActiveTimer): TimerPauseState | null {
  if (typeof active.isPaused !== 'boolean') return null;
  const pausedAtMs = active.pausedAt ? new Date(active.pausedAt).getTime() : null;
  const validPausedAt = pausedAtMs !== null && !Number.isNaN(pausedAtMs) ? pausedAtMs : null;
  const accumulatedSec = typeof active.accumulatedPausedSeconds === 'number' && Number.isFinite(active.accumulatedPausedSeconds)
    ? Math.max(0, active.accumulatedPausedSeconds)
    : 0;
  return {
    timerId: active.id,
    isPaused: active.isPaused,
    pausedAt: active.isPaused ? validPausedAt : null,
    accumulatedPausedMs: accumulatedSec * 1000,
  };
}

export function pauseTimerState(state: TimerPauseState, nowMs: number = Date.now()): TimerPauseState {
  if (state.isPaused) return state;
  return {
    ...state,
    isPaused: true,
    pausedAt: nowMs,
  };
}

export function resumeTimerState(state: TimerPauseState, nowMs: number = Date.now()): TimerPauseState {
  if (!state.isPaused) return state;
  const pausedDuration = state.pausedAt !== null ? Math.max(0, nowMs - state.pausedAt) : 0;
  return {
    ...state,
    isPaused: false,
    pausedAt: null,
    accumulatedPausedMs: state.accumulatedPausedMs + pausedDuration,
  };
}

export function computeElapsedSeconds(
  activeTimer: Pick<ActiveTimer, 'startTime'> | null,
  pauseState: TimerPauseState | null,
  nowMs: number = Date.now()
): number {
  if (!activeTimer) return 0;
  const startMs = new Date(activeTimer.startTime).getTime();
  if (Number.isNaN(startMs)) return 0;

  const currentPauseMs =
    pauseState?.isPaused && pauseState.pausedAt !== null
      ? Math.max(0, nowMs - pauseState.pausedAt)
      : 0;
  const totalPausedMs = (pauseState?.accumulatedPausedMs ?? 0) + currentPauseMs;
  const elapsedMs = Math.max(0, nowMs - startMs - totalPausedMs);
  return Math.floor(elapsedMs / 1000);
}

export function loadTimerPauseState(
  timerId: string,
  storage?: StorageLike | null
): TimerPauseState {
  if (!storage) return createInitialPauseState(timerId);
  try {
    const raw = storage.getItem(TIMER_PAUSE_STORAGE_KEY);
    if (!raw) return createInitialPauseState(timerId);
    const parsed = JSON.parse(raw) as Partial<TimerPauseState>;
    if (
      parsed &&
      parsed.timerId === timerId &&
      typeof parsed.isPaused === 'boolean' &&
      typeof parsed.accumulatedPausedMs === 'number' &&
      Number.isFinite(parsed.accumulatedPausedMs) &&
      parsed.accumulatedPausedMs >= 0 &&
      (parsed.pausedAt === null || (typeof parsed.pausedAt === 'number' && Number.isFinite(parsed.pausedAt)))
    ) {
      return {
        timerId: parsed.timerId,
        isPaused: parsed.isPaused,
        pausedAt: parsed.isPaused ? parsed.pausedAt : null,
        accumulatedPausedMs: parsed.accumulatedPausedMs,
      };
    }
  } catch {
    // Ignore malformed storage entries
  }
  return createInitialPauseState(timerId);
}

export function saveTimerPauseState(
  state: TimerPauseState,
  storage?: StorageLike | null
): void {
  if (!storage) return;
  try {
    storage.setItem(TIMER_PAUSE_STORAGE_KEY, JSON.stringify(state));
  } catch {
    // Ignore storage quota / private-mode failures
  }
}

export function clearTimerPauseState(storage?: StorageLike | null): void {
  if (!storage) return;
  try {
    storage.removeItem(TIMER_PAUSE_STORAGE_KEY);
  } catch {
    // Ignore storage failures
  }
}
