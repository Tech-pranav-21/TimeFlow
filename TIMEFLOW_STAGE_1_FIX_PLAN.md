# TimeFlow — Stage 1 Fix Implementation Plan

**Created:** 2026-12-04  
**Status:** Pending Review & Approval (No files modified; no code implemented)  
**Scope:** Targeted remediation of the 5 core defects identified in `TIMEFLOW_COMPLETE_FUNCTIONALITY_AUDIT.md`, preserving all existing functionality and data.

---

## Summary of Problems & Execution Order

| Order | Problem | Primary Impact | DB Migration? |
|---|---|---|---|
| **1** | **Notifications (`DELETE /api/notifications`)** | Fixes silent 405 failure when clearing notification history | No |
| **2** | **Tasks (Status Filter Tabs)** | Fixes mismatched Pending / In Progress tabs & counts | No |
| **3** | **Dashboard (Real Data & Math)** | Removes fake 75% score, hardcoded `'Pranav'`, synthetic chart, and broken duration math | No |
| **4** | **Profile (`primaryGoals` vs `mainGoal`)** | Fixes silent data loss on Profile save | Optional (column length expansion) |
| **5** | **Time Tracking (Server Pause/Resume)** | Prevents inflated `actualMinutes` and cross-device pause loss | Yes (`V17` on `active_timers`) |

---

## Problem 1: Notifications — Missing `DELETE /api/notifications` Endpoint

### Root Cause
`frontend/src/api.ts` (`clearAllNotifications`, lines 984–988) sends `DELETE /api/notifications`, and `NotificationCenter.tsx` (`handleClearHistory`, line 295) invokes it with `.catch(() => null)`. However, `NotificationController.java` only exposes `@DeleteMapping("/notifications/{id}")` (line 76) and has no `@DeleteMapping("/notifications")` handler. Every "Clear" click returns `HTTP 405 Method Not Allowed`, which is silently swallowed while server notifications remain in PostgreSQL and reappear on refresh.

### Files Involved
- `backend/src/main/java/com/timeflow/controller/NotificationController.java`
- `backend/src/main/java/com/timeflow/notification/NotificationService.java`
- `backend/src/main/java/com/timeflow/repository/NotificationRepository.java`
- `frontend/src/components/notifications/NotificationCenter.tsx`
- `frontend/src/api.ts` (already defines `clearAllNotifications()` with `{ success, deletedCount, unreadCount }`)

### Existing Behavior
- Clicking **Clear** in `NotificationCenter` calls `DELETE /api/notifications` → backend returns `405` → `.catch(() => null)` ignores it → local React state is cleared and toast says `"Notification history cleared"`, but DB rows are untouched and return on next load.

### Expected Behavior
- Clicking **Clear** sends `DELETE /api/notifications` authenticated with the user's JWT.
- Backend deletes all `notifications` rows owned by `me(user).id` inside a transaction and returns `{ "success": true, "deletedCount": <n>, "unreadCount": 0 }`.
- If the request fails, `NotificationCenter` surfaces the error toast instead of clearing local state and claiming success.

### Required Frontend Changes
- **`NotificationCenter.tsx` (`handleClearHistory`):** Remove `.catch(() => null)` on `api.clearAllNotifications()` so failures jump to the `catch` block and display `showToast('Could not clear notification history', 'error')`.

### Required Backend Changes
- **`NotificationRepository.java`:** Add an atomic bulk delete query scoped to `userId`:
  ```java
  @Modifying
  @Query("DELETE FROM Notification n WHERE n.user.id = :userId")
  int deleteAllForUser(@Param("userId") UUID userId);
  ```
- **`NotificationService.java`:** Add `public int clearAllNotifications(UUID userId)` calling `notificationRepo.deleteAllForUser(userId)`.
- **`NotificationController.java`:** Add:
  ```java
  @DeleteMapping("/notifications")
  public Map<String, Object> clearAllNotifications(@AuthenticationPrincipal AppUser user) {
      AppUser me = me(user);
      int deletedCount = notificationService.clearAllNotifications(me.id);
      return m("success", true, "deletedCount", deletedCount, "unreadCount", 0L);
  }
  ```
- **Authorization:** Already protected by `SecurityConfig` (`anyRequest().authenticated()`) and `me(user)` in `ApiSupport`, ensuring strict per-user isolation (`n.user.id = :userId`).

### Required Database Changes
- None.

### Backward Compatibility Risks
- **Deduplication side effect:** `notifications` has `UNIQUE (user_id, dedup_key)`. Deleting `notifications` rows removes their `dedup_key`s, meaning `NotificationSchedulerService` could re-create notifications for still-pending tasks/events within the 24h recovery window on its next run. `notification_deliveries` retains its own `dedup_key`, so duplicate emails/pushes will **not** be re-sent. This is safe and consistent with existing single-notification `DELETE /api/notifications/{id}` behavior.

### Testing Requirements
- **Backend Unit/Controller Test (`NotificationControllerTest.java`):** Verify `DELETE /api/notifications` returns `200`, calls `clearAllNotifications(user.id)`, returns `{ success: true, deletedCount, unreadCount: 0 }`, and rejects unauthenticated callers with `401`.
- **Backend Integration Test (`PostgresNotificationIntegrationTest.java`):** Verify deleting all notifications for User A leaves User B's notifications untouched.
- **Frontend Test:** Verify `handleClearHistory` does not show success toast if `clearAllNotifications()` rejects.

### Implementation Order
1. Add `deleteAllForUser` to `NotificationRepository.java`.
2. Add `clearAllNotifications` to `NotificationService.java`.
3. Add `@DeleteMapping("/notifications")` to `NotificationController.java`.
4. Remove `.catch(() => null)` in `NotificationCenter.tsx`.
5. Run backend & frontend tests.

---

## Problem 2: Profile — `primaryGoals: string[]` vs `mainGoal: string` Mismatch

### Root Cause
`profiles` table (`V1__initial_timeflow_schema.sql`) defines `main_goal VARCHAR(1000) NOT NULL DEFAULT ''`. `Profile.java` and `ProfileController.java` read/write `mainGoal` (String), and `DemoDataSeeder.java` populates `profile.mainGoal`. However, `frontend/src/types.ts` added `primaryGoals?: string[]` alongside `mainGoal: string`, and `ProfileView.tsx` only reads/writes `primaryGoals` (splitting/joining on `\n`), never `mainGoal`. `ProfileController.updateProfile()` ignores `primaryGoals`, causing user goals entered in `ProfileView` to be silently discarded.

### Files Involved
- `backend/src/main/java/com/timeflow/controller/ProfileController.java`
- `backend/src/main/java/com/timeflow/entity/Profile.java`
- `backend/src/main/resources/db/migration/V17__profile_main_goal_length.sql` *(optional/recommended)*
- `frontend/src/components/profile/ProfileView.tsx`
- `frontend/src/types.ts`

### Existing Behavior
- `GET /api/profile` returns `mainGoal: "..."` and omits `primaryGoals`.
- `ProfileView.tsx` initializes `goals` from `profile?.primaryGoals || []` (always empty!), and `PUT /api/profile` sends `{ primaryGoals: [...] }`, which `ProfileController` ignores.

### Expected Behavior
- Existing `mainGoal` data is preserved and immediately visible in `ProfileView.tsx`.
- Updating goals in `ProfileView.tsx` persists to PostgreSQL and survives page reloads and JSON data exports (`DataController.export()` delegates to `ProfileController.getProfile()`).
- Both `mainGoal` (`string`) and `primaryGoals` (`string[]`) stay in sync on the API contract.

### Required Frontend Changes
- **`ProfileView.tsx`:**
  - Initialize `goals` from `profile.primaryGoals?.length ? profile.primaryGoals.join('\n') : (profile.mainGoal || '')`.
  - On submit, send both `primaryGoals: parsedGoals` and `mainGoal: parsedGoals.join('\n')` in `api.updateProfile(...)`.
  - Add client-side length guard (e.g., max 2000 characters) with clear toast/validation feedback.

### Required Backend Changes
- **`ProfileController.java`:**
  - In `updateProfile()`:
    - If `r.containsKey("primaryGoals")` and `r.get("primaryGoals") instanceof List<?> list`: normalize each non-null item (`.toString().trim()`), filter blanks, join with `"\n"`, validate length, and assign to `p.mainGoal`.
    - Else if `r.containsKey("mainGoal")`: assign `text(r, "mainGoal")` (defaulting `null` to `""` since `main_goal` is `NOT NULL`).
  - In `profile(Profile p)`:
    - Continue returning `"mainGoal", p.mainGoal`.
    - Also return `"primaryGoals", parsePrimaryGoals(p.mainGoal)` (splitting `p.mainGoal` on `\r?\n`, trimming, and filtering blank lines into `List<String>`).

### Required Database Changes
- **Optional (Recommended) Migration `V17__profile_main_goal_length.sql`:**
  ```sql
  ALTER TABLE profiles ALTER COLUMN main_goal TYPE VARCHAR(2000);
  ```
  Prevents `DataIntegrityViolationException` (HTTP 500) if a user enters multiple multi-line goals exceeding 1000 characters, while keeping all existing rows intact (`ddl-auto: validate` compatible if `@Column(length = 2000)` is set on `Profile.mainGoal`).

### Backward Compatibility Risks
- **Low:** Existing callers reading `mainGoal` continue to receive the exact same string. Demo accounts seeded with `profile.mainGoal = "See what a productive week looks like in TimeFlow"` will now also expose `primaryGoals: ["See what a productive week looks like in TimeFlow"]`.
- **Null safety:** `profiles.main_goal` is `NOT NULL`; backend must ensure `p.mainGoal` is never set to `null` (use `""` when empty).

### Testing Requirements
- **Backend Test:** Verify `PUT /api/profile` with `primaryGoals: ["Goal A", "Goal B"]` persists `mainGoal = "Goal A\nGoal B"` and `GET /api/profile` returns both `mainGoal` and `primaryGoals`. Verify `PUT /api/profile` with `mainGoal: "Single goal"` returns `primaryGoals: ["Single goal"]`. Verify `DataController.export()` includes both fields.
- **Frontend Test:** Verify `ProfileView` loads `mainGoal` fallback when `primaryGoals` is absent and sends normalized goals on save.

### Implementation Order
1. (If expanding length) Add Flyway migration + `@Column(length = 2000)` on `Profile.java`.
2. Update `ProfileController.java` to read/write `primaryGoals` ↔ `mainGoal`.
3. Update `ProfileView.tsx` to read `primaryGoals` with `mainGoal` fallback and send both on save.
4. Run backend and frontend tests.

---

## Problem 3: Tasks — Status Filter Tabs & `in_progress` Support

### Root Cause
In `frontend/src/components/tasks/TasksView.tsx`:
- Lines 187–190 define filter tabs with labels `Pending (${pendingCount})` (value `'today'`) and `In Progress (${inProgressCount})` (value `'upcoming'`).
- Lines 115–116 filter `'today'` by `t.date !== todayStr` and `'upcoming'` by `t.date <= todayStr` instead of `t.status === 'pending'` and `t.status === 'in_progress'`.
- Furthermore, `TasksView.tsx` only offers a binary checkbox (`pending` ↔ `completed`), giving users no way to transition a task to `in_progress` despite `TaskController` and `DemoDataSeeder` supporting `'pending' | 'in_progress' | 'completed'`.

### Files Involved
- `frontend/src/components/tasks/TasksView.tsx`
- *(Backend `TaskController.java` and `Task.java` already support `pending`, `in_progress`, `completed` — no backend changes required.)*

### Existing Behavior
- Clicking **Pending (3)** shows tasks scheduled for today (including completed or in-progress tasks).
- Clicking **In Progress (1)** shows future-dated tasks (regardless of status).
- Tab badge counts (`pendingCount`, `inProgressCount`) do not match the list rendered below them.

### Expected Behavior
- `TaskFilterMode` filters strictly by `status`:
  - `all`: all tasks (`totalCount`)
  - `pending`: `t.status === 'pending'` (`pendingCount`)
  - `in_progress`: `t.status === 'in_progress'` (`inProgressCount`)
  - `completed`: `t.status === 'completed'` (`completedCount`)
- Optional secondary date filter (`All dates` / `Today` / `Upcoming` / `Overdue`) can be offered alongside Category and Priority dropdowns so users do not lose the ability to filter by today/upcoming dates.
- Each non-completed task row provides a lightweight way to toggle `pending` ↔ `in_progress` (e.g., a status badge/button or compact action) in addition to the completion checkbox.

### Required Frontend Changes
- **`TasksView.tsx`:**
  - Change `TaskFilterMode` to `'all' | 'pending' | 'in_progress' | 'completed'`.
  - Update tab options to use `value: 'pending'` and `value: 'in_progress'`.
  - Update `filteredTasks` predicate to check `t.status === 'pending'` and `t.status === 'in_progress'`.
  - Add an optional `selectedDateScope` (`'all' | 'today' | 'upcoming' | 'overdue'`) `<Select>` next to Category/Priority so date-based filtering remains available.
  - Add a status toggle/pill action on pending/in-progress tasks calling `handleStatusChange(task, task.status === 'in_progress' ? 'pending' : 'in_progress')`.

### Required Backend Changes
- None. `PATCH /api/tasks/{id}/status` in `TaskController.java` already validates `List.of("pending", "in_progress", "completed")` and manages `completedAt`.

### Required Database Changes
- None. All existing `tasks` rows already use `'pending'`, `'in_progress'`, or `'completed'`.

### Backward Compatibility Risks
- None. Preserves all existing task records and backend APIs.

### Testing Requirements
- **Frontend Unit Test:** Extract or test task filtering logic to verify:
  - `'pending'` returns only `status === 'pending'` tasks and matches `pendingCount`.
  - `'in_progress'` returns only `status === 'in_progress'` tasks and matches `inProgressCount`.
  - `'completed'` returns only `status === 'completed'` tasks and matches `completedCount`.
  - Optional date scope filter (`today`, `upcoming`, `overdue`) composes cleanly with status, category, priority, and search.

### Implementation Order
1. Update `TaskFilterMode`, tab values, and filter predicate in `TasksView.tsx`.
2. Add optional date-scope `<Select>` and `in_progress` toggle button in `TasksView.tsx`.
3. Add/run unit tests for task filtering.

---

## Problem 4: Time Tracking — Server-Persisted Pause/Resume Accounting

### Root Cause
`ActiveTimer.java` (`active_timers` table) only stores `start_time` and has no pause fields. Pause/resume (`isPaused`, `pausedAt`, `accumulatedPausedMs`) is stored exclusively in `localStorage` (`frontend/src/lib/timerState.ts`). When `POST /api/timer/stop` is called, `TimeTrackingController.stop()` computes `actualMinutes = (int) Math.max(0, Duration.between(t.startTime, end).toMinutes())`, counting all paused time as active work time and losing pause state across browsers/devices.

### Files Involved
- `backend/src/main/resources/db/migration/V17__active_timer_pause_state.sql` *(or `V18` if Profile migration is `V17`)*
- `backend/src/main/java/com/timeflow/entity/ActiveTimer.java`
- `backend/src/main/java/com/timeflow/controller/TimeTrackingController.java`
- `frontend/src/types.ts`
- `frontend/src/api.ts`
- `frontend/src/lib/timerState.ts`
- `frontend/src/context/TimeFlowContext.tsx`

### Existing Behavior
- `pauseTimer()` / `resumeTimer()` in `TimeFlowContext.tsx` never call the backend; they only mutate `localStorage`.
- Stopping a timer that ran 10m and was paused 20m logs `30m` in `time_records`.

### Expected Behavior
- Pause and resume transitions are persisted on `active_timers` via `POST /api/timer/pause` and `POST /api/timer/resume`.
- `GET /api/timer/active` and `/timer/start`, `/timer/pause`, `/timer/resume` return `{ ..., isPaused, pausedAt, accumulatedPausedSeconds }`.
- `POST /api/timer/stop` excludes all paused seconds (both `accumulatedPausedSeconds` and any ongoing pause interval `[t.pausedAt, end]`) when calculating `actualMinutes`:
  - `activeSeconds = max(0, Duration.between(t.startTime, end).getSeconds() - totalPausedSeconds)`
  - `actualMinutes = (int) (activeSeconds / 60)`
- `TimeRecord.startTime` (`t.startTime`), `TimeRecord.endTime` (`end`), and `TimeRecord.date` (`t.startTime.atZone(zone).toLocalDate()`) remain unchanged so midnight-crossing invariants stay intact.

### Required Database Changes
- New Flyway migration:
  ```sql
  ALTER TABLE active_timers
      ADD COLUMN is_paused BOOLEAN NOT NULL DEFAULT FALSE,
      ADD COLUMN paused_at TIMESTAMPTZ,
      ADD COLUMN accumulated_paused_seconds BIGINT NOT NULL DEFAULT 0 CHECK (accumulated_paused_seconds >= 0);
  ```

### Required Backend Changes
- **`ActiveTimer.java`:** Add `isPaused` (`boolean`), `pausedAt` (`Instant`), `accumulatedPausedSeconds` (`long`).
- **`TimeTrackingController.java`:**
  - Update `timer(ActiveTimer x)` serializer to include `isPaused`, `pausedAt` (`iso(x.pausedAt)`), and `accumulatedPausedSeconds`.
  - Add `@PostMapping("/api/timer/pause")`:
    - Load `ActiveTimer` for `me(u).id` (404 if none).
    - Idempotent: if `!t.isPaused`, set `t.isPaused = true`, `t.pausedAt = Instant.now()`, save.
    - Return `timer(t)`.
  - Add `@PostMapping("/api/timer/resume")`:
    - Load `ActiveTimer` for `me(u).id` (404 if none).
    - Idempotent: if `t.isPaused`, add `Math.max(0, Duration.between(t.pausedAt, Instant.now()).getSeconds())` to `t.accumulatedPausedSeconds` (if `pausedAt != null`), set `t.isPaused = false`, `t.pausedAt = null`, save.
    - Return `timer(t)`.
  - Update `stop()`:
    - Compute `currentPauseSeconds = (t.isPaused && t.pausedAt != null) ? Math.max(0, Duration.between(t.pausedAt, end).getSeconds()) : 0`.
    - Compute `totalPausedSeconds = Math.max(0, t.accumulatedPausedSeconds + currentPauseSeconds)`.
    - Compute `activeSeconds = Math.max(0, Duration.between(t.startTime, end).getSeconds() - totalPausedSeconds)`.
    - Set `x.actualMinutes = (int) (activeSeconds / 60)`.

### Required Frontend Changes
- **`types.ts`:** Add optional `isPaused?: boolean; pausedAt?: string | null; accumulatedPausedSeconds?: number;` to `ActiveTimer`.
- **`api.ts`:** Add `pauseTimer(): Promise<ActiveTimer>` (`POST /timer/pause`) and `resumeTimer(): Promise<ActiveTimer>` (`POST /timer/resume`).
- **`timerState.ts`:** Add a helper `pauseStateFromActiveTimer(active: ActiveTimer): TimerPauseState | null` (converting `pausedAt` ISO string to ms and `accumulatedPausedSeconds * 1000` to `accumulatedPausedMs`) so `computeElapsedSeconds()` uses server state as the primary source of truth, falling back to `localStorage` only if server fields are absent.
- **`TimeFlowContext.tsx`:**
  - Update `pauseTimer()` and `resumeTimer()` to call `api.pauseTimer()` / `api.resumeTimer()`, update `activeTimer` and `pauseState` from the server response, and handle errors cleanly with `showToast`.
  - In `refreshTimer()`, derive `pauseState` from `active` server fields when present.

### Backward Compatibility Risks
- **Existing active timers during deploy:** Migration defaults `is_paused = FALSE`, `paused_at = NULL`, `accumulated_paused_seconds = 0`, so any in-flight timer continues running seamlessly.
- **Note on `TimeRecord` timestamps:** `TimeRecord` stores `startTime`, `endTime`, and `actualMinutes`. With pause support, `actualMinutes` may be less than `endTime - startTime` (which is already allowed by DB constraint `CHECK(end_time >= start_time)` and `CHECK(actual_minutes >= 0)`).

### Testing Requirements
- **Backend Unit Tests (`TimerPauseAccountingTest.java` + existing `TimerMidnightRecordDateTest.java`):**
  - Pause/resume idempotency (pausing twice, resuming twice).
  - Stopping while running after pause/resume excludes `accumulatedPausedSeconds`.
  - Stopping while currently paused excludes both `accumulatedPausedSeconds` and `[pausedAt, end]`.
  - `actualMinutes` never becomes negative.
  - All existing `TimerMidnightRecordDateTest` cases continue to pass.
- **Frontend Tests (`timerState.test.ts`):** Verify `pauseStateFromActiveTimer` conversion and `computeElapsedSeconds` accuracy.

### Implementation Order
1. Add Flyway migration for `active_timers` pause columns.
2. Update `ActiveTimer.java` and `TimeTrackingController.java` (`/pause`, `/resume`, `stop()`, `timer()`).
3. Update `types.ts`, `api.ts`, `timerState.ts`, and `TimeFlowContext.tsx`.
4. Run backend & frontend test suites.

---

## Problem 5: Dashboard — Name Fallback, Hourly Chart, Schedule Durations & Focus Score

### Root Cause
In `frontend/src/components/dashboard/DashboardView.tsx` (and `InsightsController.java`):
1. **Hardcoded name fallback (`DashboardView.tsx` line 251):** `profile?.fullName?.trim().split(' ')[0] || user?.username || 'Pranav'` (plus `Navbar.tsx` line 43 `'dark'`).
2. **Default 75% Focus Score (`DashboardView.tsx` line 247):** `Math.round(data.completionPercentage * 0.5 + data.plannedVsActualRatio * 0.5) || 75` shows `75%` ("Good progress") when both metrics are `0`. Also, `plannedVsActualRatio` is uncapped, so over-tracking (e.g., 200%) can inflate the score.
3. **Inaccurate schedule duration (`DashboardView.tsx` line 526):** `(parseInt(item.endTime) - parseInt(item.startTime)) * 60 || 30` parses only the hour prefix (`"09:30"` → `9`), making `09:30–10:00` render as `60m` and `09:00–09:30` default to `30m` by coincidence.
4. **Artificial hourly distribution (`DashboardView.tsx` lines 168–213):** `chartData` distributes `data.actualTimeMinutes` proportionally across planned buckets (or evenly across all 6 buckets if no schedule exists), rather than plotting actual `TimeRecord` intervals.

### Files Involved
- `backend/src/main/java/com/timeflow/controller/InsightsController.java`
- `frontend/src/types.ts`
- `frontend/src/components/dashboard/DashboardView.tsx`
- `frontend/src/components/dashboard/DashboardView.test.ts`
- `frontend/src/components/layout/Navbar.tsx` (line 43 `'dark'` fallback)

### Existing Behavior
- New/empty user sees `"Focus score: 75% Good progress"`.
- Tracking 2h at 8 PM with a 9 AM–12 PM schedule plots 2h at 9 AM–12 PM instead of 6 PM–9 PM.
- Schedule block `09:30–10:15` displays `60m` instead of `45m`.
- Missing profile/username displays `"Good morning, Pranav"`.

### Expected Behavior
1. **Name fallback:** Use `profile?.fullName?.trim().split(' ')[0] || user?.username || ''`, rendering `"Good {greeting}, {firstName} 👋"` when `firstName` is non-empty and `"Good {greeting} 👋"` when empty. In `Navbar.tsx`, use `'Account'` instead of `'dark'`.
2. **Focus Score:**
   - Clamp `plannedScore = Math.min(100, Math.max(0, data.plannedVsActualRatio))` and `taskScore = Math.min(100, Math.max(0, data.completionPercentage))`.
   - Compute `focusScore = Math.round(taskScore * 0.5 + plannedScore * 0.5)` with **no `|| 75` fallback**.
   - Display a truthful sub-label: `'No activity yet'` when `data.totalTasksCount === 0 && data.actualTimeMinutes === 0 && data.plannedTimeMinutes === 0`, `'Needs focus'` when `< 40`, `'Building momentum'` when `< 75`, and `'Good progress'` when `>= 75`.
3. **Schedule durations:** Compute exact minutes from `"HH:mm"` strings: `(eh * 60 + em) - (sh * 60 + sm)` (adding `1440` if `end < start`), formatted cleanly (`45m`, `1h 30m`, etc.).
4. **Real hourly chart (`todayTimeRecords` / `hourlyOverview`):**
   - Backend `InsightsController.dashboard()` already fetches `List<TimeRecord> rec = records.findByUserIdAndDateBetween(user.id, d, d);`.
   - Add `todayHourlyActualMinutes` (or `todayRecords` with `startTime`, `endTime`, `actualMinutes`) to `GET /api/dashboard` response, bucketed in `appTimezone` (`zone`), OR compute the 6 buckets (`6AM–9AM`, `9AM–12PM`, `12PM–3PM`, `3PM–6PM`, `6PM–9PM`, `9PM–12AM`) directly on the backend from `rec` (clamping/splitting each `TimeRecord` across `[startTime, endTime]` in `zone`, and placing manual records whose `startTime == d.atStartOfDay(zone)` into a dedicated bucket or their `[startTime, startTime + actualMinutes]` interval).
   - **Recommended:** Return `todayRecords` (minimal projection: `id`, `title`, `startTime`, `endTime`, `actualMinutes`, `categoryId`) in `InsightsController.dashboard()` so `DashboardView` can plot real actual hours per 3-hour bucket using `appTimezone` without fabricating values. (Note: Manual records anchored at `00:00` via `TimeTrackingController.from()` won't falsely appear in `9AM–12PM`; if `00:00–06:00` has actual minutes, we can either include an `Early` bucket or only plot records in their actual time-of-day buckets.)

### Required Frontend Changes
- **`types.ts`:** Add optional `todayRecords?: Array<{ id: string; title: string; startTime: string; endTime: string; actualMinutes: number; categoryId?: string }>` to `DashboardData`.
- **`DashboardView.tsx`:**
  - Extract pure helpers (`computeFocusScore`, `formatBlockDuration`, `buildProductivityChartData`) so they can be unit-tested in `DashboardView.test.ts`.
  - Remove `|| 75` and `'Pranav'`.
  - Fix `formatBlockDuration(startTime, endTime)`.
  - Compute `Actual` hours per bucket from `data.todayRecords` (using `appTimezone` via `Intl.DateTimeFormat`) instead of proportional distribution.
- **`Navbar.tsx`:** Replace `'dark'` fallback on line 43 with `'Account'`.

### Required Backend Changes
- **`InsightsController.java` (`dashboard()`):** Include `"todayRecords"` in the returned map, projecting `rec` to `{ id, title, startTime, endTime, actualMinutes, categoryId }`.

### Required Database Changes
- None.

### Backward Compatibility Risks
- **Low:** Adding `"todayRecords"` to `/api/dashboard` is purely additive. If `todayRecords` is absent (e.g., in existing mock tests), `DashboardView.tsx` safely treats it as `[]` (`0` actual hours per bucket rather than fabricating fake bars).

### Testing Requirements
- **Backend Test (`InsightsAnalyticsTest.java`):** Verify `GET /api/dashboard` returns `todayRecords` with accurate `startTime`, `endTime`, `actualMinutes`.
- **Frontend Unit Test (`DashboardView.test.ts`):**
  - `computeFocusScore` returns `0` for empty dashboard (never `75`), and caps `plannedVsActualRatio` at `100`.
  - `formatBlockDuration("09:30", "10:00")` returns `"30m"`, `formatBlockDuration("09:00", "10:30")` returns `"1h 30m"`.
  - `buildProductivityChartData` plots `TimeRecord` intervals into their true time-of-day buckets without proportional fabrication.

### Implementation Order
1. Add `todayRecords` projection to `InsightsController.dashboard()`.
2. Update `types.ts` (`DashboardData`).
3. Update `DashboardView.tsx` (helpers + UI) and `Navbar.tsx` (`'Account'` fallback).
4. Add unit tests in `DashboardView.test.ts` and `InsightsAnalyticsTest.java`.
5. Run backend & frontend test suites.

---

## Verification Checklist (Post-Implementation)
- [ ] Run backend test suite (`mvn test`) — all existing + new tests pass.
- [ ] Run frontend test suite (`npm test` / `node --test`) and TypeScript check (`tsc --noEmit`) — zero errors.
- [ ] Manual smoke test: clear notifications, save multi-line Profile goals, filter Pending/In Progress tasks, pause/resume/stop timer, and inspect empty & populated Dashboard.
