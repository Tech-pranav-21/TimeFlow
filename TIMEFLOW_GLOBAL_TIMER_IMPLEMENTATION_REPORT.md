# TimeFlow — Global Timer System Implementation Report

**Date:** 2026-12-04  
**Scope:** Centralized Global Timer Manager, Floating Timer Bubble, Atomic Backend Timer Switching, Recovery & Android Readiness (Stage 2B-C)

---

## 1. Root Cause of the Original `"A timer is already active"` Problem

1. `TimeTrackingController.start(...)` (`POST /api/timer/start`) enforces a strict one-active-timer-per-user invariant by throwing `IllegalArgumentException("A timer is already active")` whenever `timers.findByUserId(user.id).isPresent()`.
2. Prior to Stage 2B-C, `TimeFlowContext.startTimer(...)` called `POST /api/timer/start` directly without stopping and saving any already-running timer, and `LearningView.tsx` disabled its **Start timer** button (`disabled={!!activeTimer}`).
3. Even with a two-call client-side switch (`POST /api/timer/stop` then `POST /api/timer/start`), a network drop between calls, stale tab state, or an invalid new-timer payload could leave the user without an active timer or trigger `"A timer is already active"`.

---

## 2. Architecture Before and After

| Aspect | Before | After |
|---|---|---|
| **Timer Switching** | `POST /api/timer/start` threw `400 "A timer is already active"`; client had no atomic server switch. | `POST /api/timer/switch` validates the new timer first, atomically stops/saves any active timer (excluding paused intervals) in the same `@Transactional` boundary, flushes the delete, and starts the new timer. |
| **Global UI** | Only a small Navbar pill existed; no persistent expandable floating timer bubble above mobile bottom nav. | Single reusable `<FloatingTimerBubble />` mounted at the application root (`App.tsx`), reading `TimeFlowContext`, visible across all screens while running or paused. |
| **Logout Safety** | `localStorage` pause cache was not explicitly cleared when `user` became `null`. | `TimeFlowContext` explicitly calls `clearTimerPauseState(window.localStorage)` on logout/session clear. |
| **Concurrency** | Rapid clicks could fire overlapping pause/resume/stop/start requests. | `timerSwitchInFlight` ref + `timerBusy` state in `TimeFlowContext` serialize timer mutations and disable action buttons while in flight. |

---

## 3. Global Timer Manager Design

- **Root Mount:** `TimeFlowProvider` (`frontend/src/context/TimeFlowContext.tsx`) wraps the entire authenticated workspace in `App.tsx`.
- **Single Source of Truth:** Dashboard, Tasks, Learning, Tracking, Navbar, and `FloatingTimerBubble` all consume `activeTimer`, `elapsedSeconds`, `isTimerPaused`, `timerBusy`, `startTimer`, `pauseTimer`, `resumeTimer`, `stopTimer`, and `refreshTimer` from `TimeFlowContext`.
- **Authoritative Elapsed Calculation:** Elapsed seconds are computed from persisted backend `startTime`, `isPaused`, `pausedAt`, and `accumulatedPausedSeconds` via `computeElapsedSeconds(...)` (`frontend/src/lib/timerState.ts`). The 1-second JS interval and `visibilitychange` / `focus` listeners only trigger display recalculation—surviving browser refresh, device sleep, and app reopening.
- **Recovery & Isolation:** On boot/login, `refreshTimer()` fetches `GET /api/timer/active` and restores running/paused state and `FloatingTimerBubble`. On logout (`user === null`), `activeTimer`, `pauseState`, `elapsedSeconds`, and `localStorage` pause cache are cleared immediately.

---

## 4. Floating Bubble Behavior

Implemented in `frontend/src/components/layout/FloatingTimerBubble.tsx` (mounted once at root in `App.tsx`):
- **Collapsed State:**
  - Visible whenever `activeTimer != null` (both running and paused); hidden automatically after `stopTimer` confirms save.
  - Displays pulsing status dot (rose when running, amber when paused), `Working on: <title>`, `HH:MM:SS` elapsed time, `· Paused` label when paused, and an expand button.
  - Positioned `fixed bottom-20 right-4 z-40 md:bottom-6 md:right-6` so it clears `MobileBottomNav` on mobile and sidebar/navbar on desktop.
- **Expanded Popup:**
  - Displays status badge (`Running` / `Paused`), category pill (`category.name` or `Uncategorized` with color dot), linked Learning/Topic badges if present, full work title, `HH:MM:SS` elapsed time, formatted start time (`timeFormat` + `appTimezone`), **Pause / Resume** button, **Stop & save** button, and **Collapse** button (`Escape` key also collapses).
  - Operates without causing unwanted page navigation.

---

## 5. Timer Switching Implementation

- **Backend (`TimeTrackingController.switchTimer`):**
  1. Builds and validates the new `ActiveTimer` (`req(r, "title")`, `OwnedReferences.resolveCrossModuleRefs(...)`, `category(...)`) **before** touching any existing `ActiveTimer`. If validation/ownership fails, the transaction rolls back and the existing timer is untouched.
  2. Checks `timers.findByUserId(user.id)`. If present, calls shared `stopActiveTimer(existing, previousNotes)` helper—excluding `accumulatedPausedSeconds` and ongoing `[pausedAt, now]`—then `timers.delete(t); timers.flush();` and saves the `TimeRecord`.
  3. Saves the new `ActiveTimer` and returns `{ active, stoppedRecord }`.
- **Frontend (`TimeFlowContext.startTimer`):**
  - Calls `api.switchTimer(payload)` (`POST /api/timer/switch`) guarded by `timerSwitchInFlight` / `timerBusy`.
  - If `stoppedRecord` is returned, dispatches `timeflow_record_updated` and `timeflow_task_updated` and shows `"Saved \"...\" (Xm) and started \"...\""`.
  - If the request fails, `activeTimer` and `pauseState` remain preserved and an error toast is shown.

---

## 6. Backend and Database Changes

- **Backend:**
  - Added `POST /api/timer/switch` (`switchTimer`) and `switchIfActive` support in `POST /api/timer/start`, plus shared `buildActiveTimer(...)` and `stopActiveTimer(...)` helpers in `TimeTrackingController.java`.
- **Database:**
  - **No new Flyway migration required.** Existing `active_timers` (`UNIQUE (user_id)`, `is_paused`, `paused_at`, `accumulated_paused_seconds`, `task_id`, `timetable_entry_id`, `learning_area_id`, `roadmap_topic_id`) and `time_records` (`V1`–`V19`) support atomic switching and pause accounting.

---

## 7. Files Created and Modified

### Created
- `frontend/src/components/layout/FloatingTimerBubble.tsx`
- `frontend/src/components/layout/FloatingTimerBubble.test.ts`
- `backend/src/test/java/com/timeflow/controller/GlobalTimerSwitchTest.java`
- `TIMEFLOW_GLOBAL_TIMER_IMPLEMENTATION_REPORT.md` (this report)

### Modified
- `backend/src/main/java/com/timeflow/controller/TimeTrackingController.java`
- `frontend/src/api.ts`
- `frontend/src/context/TimeFlowContext.tsx`
- `frontend/src/App.tsx`
- `frontend/src/components/tracking/TrackingView.tsx`

---

## 8. Test Results (Exact Counts)

1. **Full Backend Test Suite (`$env:TIMEFLOW_JWT_SECRET="..."; cd backend; mvn test`):**
   - **Passed:** `Tests run: 1076, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`)
   - Includes `GlobalTimerSwitchTest` (3 tests: start when idle, paused Learning -> Task atomic switch, validation failure preserves active timer), `Stage2BCCorrectiveTest`, `Phase2AReferenceValidationTest`, `Phase2BLearningIntegrationTest`, `TimerMidnightRecordDateTest`, `ManualTimeRecordIntegrityTest`, Flyway `V1`–`V19`, and all `Postgres*Test` integration suites.
2. **Frontend TypeScript Check (`cd frontend; npm run lint`):**
   - **Passed:** `tsc --noEmit` exited with code `0`.
3. **Frontend Unit Tests (`cd frontend; npm test`):**
   - **Passed:** `673` passed, `0` failed, `0` skipped across `17` suites (including `FloatingTimerBubble.test.ts`, `timerSwitch.test.ts`, `timerState.test.ts`).
4. **Frontend Production Build (`cd frontend; npm run build`):**
   - **Passed:** `vite build` transformed `2357` modules in `6.34s` into `frontend/dist/`.

---

## 9. Known Limitations

- No `android/` native project exists in the repository yet; native Android foreground service and notification actions are planned below in Section 10.
- `stopTimer` from `FloatingTimerBubble` or `Navbar` saves without prompting for optional reflection notes (`stopNotes` remains available in `TrackingView`).

---

## 10. Android Readiness

- Because all timer timestamps (`startTime`, `pausedAt`, `accumulatedPausedSeconds`) and atomic switching (`POST /api/timer/switch`) live on the Spring Boot backend, a future Android client (Capacitor or native Kotlin wrapper) can:
  1. Run a **Foreground Service** with `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` / timer notification displaying `Working on: <title>` and live `Chronometer` offset computed from `startTime + accumulatedPausedSeconds`.
  2. Wire notification **Pause**, **Resume**, and **Stop** actions directly to `POST /api/timer/pause`, `POST /api/timer/resume`, and `POST /api/timer/stop` using the same authenticated JWT.
  3. Sync with `GET /api/timer/active` on app resume so web and Android clients share the exact same single active timer without an above-other-apps overlay.

---

## 11. Confirmation

No code was pushed to GitHub and no deployment was performed. Stopping here for your manual testing and approval.
