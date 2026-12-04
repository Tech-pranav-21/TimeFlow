import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  TIMER_PAUSE_STORAGE_KEY,
  clearTimerPauseState,
  computeElapsedSeconds,
  createInitialPauseState,
  loadTimerPauseState,
  pauseStateFromActiveTimer,
  pauseTimerState,
  resumeTimerState,
  saveTimerPauseState,
  type StorageLike,
} from './timerState.js';

function makeMemoryStorage(): StorageLike {
  const store = new Map<string, string>();
  return {
    getItem: (key) => store.get(key) ?? null,
    setItem: (key, value) => {
      store.set(key, value);
    },
    removeItem: (key) => {
      store.delete(key);
    },
  };
}

describe('timerState pause/resume & backgrounding', () => {
  const startIso = '2026-12-04T10:00:00.000Z';
  const startMs = new Date(startIso).getTime();
  const activeTimer = { id: 'timer-1', startTime: startIso };

  it('computes elapsed seconds accurately while running', () => {
    const state = createInitialPauseState('timer-1');
    assert.equal(computeElapsedSeconds(activeTimer, state, startMs), 0);
    assert.equal(computeElapsedSeconds(activeTimer, state, startMs + 45_000), 45);
    assert.equal(computeElapsedSeconds(activeTimer, state, startMs + 125_900), 125);
  });

  it('freezes elapsed time when paused and excludes paused duration after resume', () => {
    let state = createInitialPauseState('timer-1');

    // Run for 2 minutes (120s), then pause
    const pauseAt = startMs + 120_000;
    state = pauseTimerState(state, pauseAt);
    assert.equal(state.isPaused, true);
    assert.equal(state.pausedAt, pauseAt);

    // 10 minutes pass while paused -> elapsed stays 120s
    assert.equal(computeElapsedSeconds(activeTimer, state, pauseAt + 600_000), 120);

    // Resume after 10 minutes paused
    const resumeAt = pauseAt + 600_000;
    state = resumeTimerState(state, resumeAt);
    assert.equal(state.isPaused, false);
    assert.equal(state.pausedAt, null);
    assert.equal(state.accumulatedPausedMs, 600_000);
    assert.equal(computeElapsedSeconds(activeTimer, state, resumeAt), 120);

    // Run for another 90 seconds -> total active = 210s
    assert.equal(computeElapsedSeconds(activeTimer, state, resumeAt + 90_000), 210);
  });

  it('handles multiple pause/resume cycles and idempotent transitions', () => {
    let state = createInitialPauseState('timer-1');

    // Cycle 1: 60s work, 30s pause
    state = pauseTimerState(state, startMs + 60_000);
    // Calling pause again while already paused is a no-op
    state = pauseTimerState(state, startMs + 70_000);
    assert.equal(state.pausedAt, startMs + 60_000);

    state = resumeTimerState(state, startMs + 90_000);
    // Calling resume again while running is a no-op
    state = resumeTimerState(state, startMs + 100_000);
    assert.equal(state.accumulatedPausedMs, 30_000);

    // Cycle 2: 40s work (at 130s wall), 20s pause
    state = pauseTimerState(state, startMs + 130_000);
    state = resumeTimerState(state, startMs + 150_000);
    assert.equal(state.accumulatedPausedMs, 50_000);

    // 10s more work (at 160s wall) -> active = 60 + 40 + 10 = 110s
    assert.equal(computeElapsedSeconds(activeTimer, state, startMs + 160_000), 110);
  });

  it('persists and restores pause state across reloads and backgrounding', () => {
    const storage = makeMemoryStorage();
    let state = createInitialPauseState('timer-1');

    // User pauses at 3m, then backgrounds/closes app for 15m
    const pauseAt = startMs + 180_000;
    state = pauseTimerState(state, pauseAt);
    saveTimerPauseState(state, storage);

    // App reopens / foregrounds 15m later
    const restored = loadTimerPauseState('timer-1', storage);
    assert.deepEqual(restored, state);
    assert.equal(computeElapsedSeconds(activeTimer, restored, pauseAt + 900_000), 180);

    // Different timer ID ignores stale state
    const otherTimerState = loadTimerPauseState('timer-2', storage);
    assert.equal(otherTimerState.timerId, 'timer-2');
    assert.equal(otherTimerState.isPaused, false);
    assert.equal(otherTimerState.accumulatedPausedMs, 0);

    // Clearing removes persisted state
    clearTimerPauseState(storage);
    assert.equal(storage.getItem(TIMER_PAUSE_STORAGE_KEY), null);
  });

  it('accounts for backgrounding while timer is running', () => {
    const storage = makeMemoryStorage();
    const state = createInitialPauseState('timer-1');
    saveTimerPauseState(state, storage);

    // App is backgrounded while running for 12 minutes
    const foregroundAt = startMs + 720_000;
    const restored = loadTimerPauseState('timer-1', storage);
    assert.equal(computeElapsedSeconds(activeTimer, restored, foregroundAt), 720);
  });

  it('safely falls back when storage contains malformed JSON', () => {
    const storage = makeMemoryStorage();
    storage.setItem(TIMER_PAUSE_STORAGE_KEY, '{bad-json');
    const state = loadTimerPauseState('timer-1', storage);
    assert.equal(state.isPaused, false);
    assert.equal(state.accumulatedPausedMs, 0);
  });

  it('derives authoritative pause state from server ActiveTimer fields', () => {
    const pausedTimer = {
      id: 'timer-9',
      title: 'Focus',
      plannedMinutes: 45,
      startTime: startIso,
      isPaused: true,
      pausedAt: new Date(startMs + 120_000).toISOString(),
      accumulatedPausedSeconds: 60,
    };
    const fromServer = pauseStateFromActiveTimer(pausedTimer);
    assert.ok(fromServer);
    assert.equal(fromServer.timerId, 'timer-9');
    assert.equal(fromServer.isPaused, true);
    assert.equal(fromServer.pausedAt, startMs + 120_000);
    assert.equal(fromServer.accumulatedPausedMs, 60_000);
    // 120s initial + 60s accumulated pause + ongoing pause -> elapsed freezes at 60s
    assert.equal(computeElapsedSeconds(pausedTimer, fromServer, startMs + 500_000), 60);

    // Returns null when server pause fields are absent
    assert.equal(pauseStateFromActiveTimer({ id: 't', title: 'x', plannedMinutes: 10, startTime: startIso }), null);
  });
});
