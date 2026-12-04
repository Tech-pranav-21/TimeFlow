# TimeFlow — Global Timer Persistence, Dashboard Bug & Mobile UI Fix Report

**Date:** 2026-12-04  
**Scope:** Targeted fixes for Dashboard same-task / timer-switching error, multi-tab & app-return persistence, and mobile floating timer UI

---

## 1. Root Causes Found

1. **Dashboard `"A timer is already active"` / Same-Task Restart Behavior:**
   - When a user started a timer on Tasks (e.g. `"Jsbs"`), navigated to Dashboard, and pressed Play on the same task `"Jsbs"`, there was no same-target guard (`isSameTimerTarget`), and `DashboardView` / `TasksView` did not reflect the active task state or disable Play/Track buttons while a switch was in flight (`timerBusy`). Additionally, any stale/older frontend bundle or direct call to `POST /api/timer/start` hit the strict `"A timer is already active"` exception in `TimeTrackingController.start(...)`.
2. **Duplicate Top Toolbar & Bottom Floating Timer Controls:**
   - `Navbar.tsx` rendered a full interactive timer pill (title, elapsed time, Pause/Resume button, and Stop button) at the top of the screen while `FloatingTimerBubble.tsx` simultaneously rendered the primary floating timer bubble at the bottom—creating duplicate controls on both desktop and mobile.
3. **Mobile Floating Bubble & Expanded Panel Positioning:**
   - `FloatingTimerBubble.tsx` used `bottom-20 right-4` without `env(safe-area-inset-bottom)` awareness and without a mobile backdrop, while `<main>` in `App.tsx` only had `pb-[calc(4.5rem+env(safe-area-inset-bottom))]`—allowing the bottom bubble/expanded panel to cover bottom task card actions and sit too close to `MobileBottomNav`.
4. **Multi-Tab & App-Return Synchronization:**
   - `TimeFlowContext.tsx` only recalculated elapsed time on `visibilitychange`/`focus` without refreshing from `GET /api/timer/active` or listening to cross-tab `localStorage` sync events.

---

## 2. Files Changed

### Modified
- `frontend/src/lib/timerSwitch.ts` (added `isSameTimerTarget`)
- `frontend/src/lib/timerSwitch.test.ts` (added `isSameTimerTarget` tests)
- `frontend/src/context/TimeFlowContext.tsx` (added `isSameTimerTarget` handling, `TIMER_SYNC_KEY` cross-tab broadcast/listener, throttled `refreshTimer()` on `visibilitychange`/`focus`)
- `frontend/src/components/layout/Navbar.tsx` (removed duplicate Pause/Resume/Stop buttons; retained compact status indicator pill linking to `tracking`)
- `frontend/src/components/layout/FloatingTimerBubble.tsx` (safe-area positioning above `MobileBottomNav`, viewport-bounded scrollable expanded panel, mobile tap-outside backdrop, zero horizontal overflow)
- `frontend/src/App.tsx` (extra `<main>` bottom padding when `activeTimer` is active so bottom task cards scroll clear of the floating bubble)
- `frontend/src/components/dashboard/DashboardView.tsx` (wired `activeTimer` & `timerBusy` to disable during in-flight requests and highlight active task Play buttons)
- `frontend/src/components/tasks/TasksView.tsx` (wired `activeTimer` & `timerBusy` to disable during in-flight requests and show `Tracking` state on active task)
- `backend/src/test/java/com/timeflow/controller/GlobalTimerSwitchTest.java` (added Task-to-Task, Task-to-Learning, and paused active timer restoration tests)

### Created
- `TIMEFLOW_GLOBAL_TIMER_UI_FIX_REPORT.md` (this report)

---

## 3. Exact Timer Flow Used by Each UI Entry Point

All UI entry points call the shared `TimeFlowContext.startTimer(payload)`:
- **Dashboard (`DashboardView.tsx`):**
  - `Today's tasks` Play button -> `startTimer({ title, taskId, categoryId, plannedMinutes })`
  - `Current Focus` "Start tracking" -> `startTimer({ title, categoryId, plannedMinutes })`
  - `Today's schedule` Play button -> `startTimer({ title, timetableEntryId, categoryId, plannedMinutes })`
- **Tasks (`TasksView.tsx`):**
  - `Track` button (desktop & mobile card) -> `startTimer({ title, taskId, categoryId, plannedMinutes })`
- **Learning (`LearningView.tsx`):**
  - `Start timer` / `Switch timer` -> `startTimer({ title, learningAreaId, categoryId, plannedMinutes })`
- **Tracking (`TrackingView.tsx`):**
  - Stopwatch form -> `startTimer({ title, categoryId, plannedMinutes, learningAreaId, roadmapTopicId })`

Inside `TimeFlowContext.startTimer(payload)`:
1. Rejects concurrent clicks via `timerSwitchInFlight` / `timerBusy`.
2. Checks `isSameTimerTarget(activeTimer, payload)`: if already tracking the same task/learning/timetable item, resumes if paused or shows `"Already tracking \"<title>\""` without creating a `0m` duplicate record or error.
3. Otherwise calls `api.switchTimer(payload)` (`POST /api/timer/switch`), which validates the new timer first, atomically stops & saves any active timer (excluding paused time), and starts the new timer.
4. Updates `activeTimer`, `pauseState`, `localStorage`, broadcasts `timeflow_timer_sync` to other tabs, and dispatches `timeflow_record_updated` / `timeflow_task_updated`.

---

## 4. Mobile UI Changes

- **Single Primary Control:** Removed duplicate Pause/Resume/Stop buttons from `Navbar.tsx`, keeping only a compact `hidden sm:inline-flex` status pill (pulsing dot + `MM:SS` linking to `tracking`).
- **Safe-Area & Bottom-Nav Clearance:** Positioned `FloatingTimerBubble` at `bottom-[calc(4.75rem+env(safe-area-inset-bottom))] right-3 z-40 lg:bottom-6 lg:right-6`, clearing `MobileBottomNav` (`h-16 + env(safe-area-inset-bottom)`).
- **Viewport-Safe Expanded Panel:** Constrained expanded dialog to `w-[min(calc(100vw-1.5rem),22rem)] max-h-[calc(100dvh-11rem)] overflow-y-auto` with a mobile backdrop (`fixed inset-0 z-30 bg-slate-950/25 lg:hidden`) so tapping outside collapses it without hitting underlying cards.
- **Scroll Clearance:** Increased `<main>` bottom padding when `activeTimer` is active (`pb-[calc(9.5rem+env(safe-area-inset-bottom))] lg:pb-24`) so the last task card scrolls above the collapsed bubble.

---

## 5. Persistence and Multi-Tab Behaviour Verified

- **Backend Authoritative Elapsed Time:** Elapsed seconds are computed from persisted `ActiveTimer.startTime`, `isPaused`, `pausedAt`, and `accumulatedPausedSeconds` via `computeElapsedSeconds(...)`, surviving page navigation, browser refresh, device sleep, and app reopening.
- **Multi-Tab Sync:** Writing `timeflow_timer_sync` to `localStorage` on timer mutations triggers `refreshTimer()` in other open tabs via the `storage` event, and throttled `visibilitychange`/`focus` listeners resync with `GET /api/timer/active` when returning to the app.
- **Logout Isolation:** Signing out clears `activeTimer`, `pauseState`, `elapsedSeconds`, and `clearTimerPauseState(window.localStorage)`.

---

## 6. Tests Executed and Results

1. **Full Backend Test Suite (`$env:TIMEFLOW_JWT_SECRET="..."; cd backend; mvn test`):**
   - **Passed:** `Tests run: 1077, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`)
   - Includes `GlobalTimerSwitchTest` (4 tests: idle start, paused Learning -> Task switch, invalid new timer preserves active session, Task -> Task & Task -> Learning & paused `GET /api/timer/active` restoration), `Stage2BCCorrectiveTest`, `TimerMidnightRecordDateTest`, Flyway `V1`–`V19`, and all `Postgres*Test` integration suites.
2. **Frontend TypeScript Check (`cd frontend; npm run lint`):**
   - **Passed:** `tsc --noEmit` exited with code `0`.
3. **Frontend Unit Tests (`cd frontend; npm test`):**
   - **Passed:** `674` passed, `0` failed, `0` skipped across `17` suites (including `timerSwitch.test.ts` and `FloatingTimerBubble.test.ts`).
4. **Frontend Production Build (`cd frontend; npm run build`):**
   - **Passed:** `vite build` transformed `2358` modules in `6.66s` into `frontend/dist/`.

---

## 7. Known Limitations

- A web application cannot render an OS-level overlay above unrelated Android applications; native Android foreground-service notifications and external-app controls remain separate future Android work.
- If a user switches to an older cached browser tab that still holds pre-fix JS in memory, reloading the tab picks up the new `POST /api/timer/switch` flow.

---

## 8. Confirmation

No code was pushed to GitHub and no deployment was performed.
