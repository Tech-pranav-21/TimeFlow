# TimeFlow — Stage 2C Phase 1 Implementation Report

**Phase:** Stage 2C.1 — Foundation, Backend Fixes & Shared Contracts  
**Date:** 2026-12-04  
**Scope:** Backend cross-module fixes, data export completeness, frontend shared types/contracts, and targeted regression tests (no Phase 2–4 UI changes, no database migrations, no GitHub push, no deployment).

---

## 1. Root Causes

1. **Holiday vs. Normal Timetable Entry Ambiguity (`InsightsController` + `DashboardView`):**
   - `InsightsController.getScheduleForDate` returned `HolidayScheduleEntry` items with `"id": id(e.id)` in the same `todaySchedule` list as normal `TimetableEntry` items without distinguishing them.
   - `DashboardView.tsx` passed `item.id` as `timetableEntryId` to `startTimer`, causing `OwnedReferences.resolveCrossModuleRefs` to fail with HTTP 404 (`NoSuchElementException`) on holiday-override days.
   - `InsightsController.dashboard` built `currentActivity` without `timetableEntryId`, `learningAreaId`, or `roadmapTopicId`, so starting a timer from the Dashboard "Current Activity" card dropped all cross-module links.
2. **Incomplete Data Export (`DataController`):**
   - `/api/data/export` omitted Stage 2A/2B cross-module columns (`TimeRecord.learningAreaId`, `TimeRecord.roadmapTopicId`, `TimetableEntry.taskId`, `TimetableEntry.learningAreaId`, `TimetableEntry.roadmapTopicId`, and `RoadmapTopic.prerequisiteTopicId`).
3. **Inconsistent Task Cross-Module Validation (`TaskController`):**
   - `TaskController.apply` validated `roadmapTopicId` and `learningAreaId` independently with `OwnedReferences.requireOwned`, so it did not inherit `learningAreaId` from a linked `RoadmapTopic`/`Roadmap` or reject contradictory `roadmapTopicId` + `learningAreaId` pairs.
4. **Missing Backend Prerequisite Enforcement (`RoadmapController`):**
   - `RoadmapController.updateTopic` checked prerequisite cycles when setting `prerequisiteTopicId`, and `RoadmapView.tsx` disabled the completion checkbox in UI, but the backend allowed `PUT /api/roadmaps/topics/{id}` with `status = "completed"` even when the prerequisite topic was incomplete.
5. **Frontend Shared Contract Gaps (`types.ts`, `api.ts`, `TimeFlowContext.tsx`, `timerSwitch.ts`):**
   - `RoadmapTopic` in `types.ts` lacked `prerequisiteTopicId`, `prerequisiteTitle`, and `prerequisiteStatus`.
   - `api.addRoadmapTopic` only accepted `(roadmapId, title, month)`.
   - `TimeFlowContext.openAddTaskModal` only accepted `(initialDate?, initialTime?)`, preventing future phases from prefilling `learningAreaId`, `roadmapTopicId`, `title`, `categoryId`, `estimatedTimeMinutes`, or `description`.
   - `isSameTimerTarget` in `timerSwitch.ts` lacked `roadmapTopicId` detection.

---

## 2. Files Changed

### Backend
- `backend/src/main/java/com/timeflow/controller/InsightsController.java`
- `backend/src/main/java/com/timeflow/controller/DataController.java`
- `backend/src/main/java/com/timeflow/controller/TaskController.java`
- `backend/src/main/java/com/timeflow/controller/RoadmapController.java`
- `backend/src/test/java/com/timeflow/controller/Stage2CPhase1IntegrationTest.java` *(new)*

### Frontend
- `frontend/src/types.ts`
- `frontend/src/api.ts`
- `frontend/src/lib/timerSwitch.ts`
- `frontend/src/lib/timerSwitch.test.ts`
- `frontend/src/context/TimeFlowContext.tsx`
- `frontend/src/App.tsx`
- `frontend/src/components/dashboard/DashboardView.tsx`

---

## 3. Implementation Details

### Backend
- **`InsightsController.java`:**
  - `getScheduleForDate` now marks holiday schedule items with `"isHolidayEntry": true` and normal `TimetableEntry` items with `"isHolidayEntry": false` plus `"taskId"`, `"learningAreaId"`, and `"roadmapTopicId"`.
  - `dashboard` `currentActivity` now includes `"isHolidayEntry"`, and when `isHolidayEntry` is `false`, includes `"timetableEntryId"`, `"learningAreaId"`, and `"roadmapTopicId"` (all `null` when `isHolidayEntry` is `true`).
- **`DataController.java`:**
  - `export()` now includes `"learningAreaId"` and `"roadmapTopicId"` on each `timeRecords` item; `"taskId"`, `"learningAreaId"`, and `"roadmapTopicId"` on each `timetableMonths[].entries` item; and `"prerequisiteTopicId"` on each `roadmaps[].topics` item. No existing keys were removed or renamed.
- **`TaskController.java`:**
  - `apply()` now delegates cross-module reference resolution to `OwnedReferences.resolveCrossModuleRefs(u.id, null, null, rawAreaId, rawTopicId, tasks, null, areas, topics)`, validating ownership of both IDs, inheriting `learningAreaId` from the linked `RoadmapTopic`/`Roadmap` when omitted, and rejecting contradictory `learningAreaId` vs `roadmapTopicId` with `IllegalArgumentException` (HTTP 400).
- **`RoadmapController.java`:**
  - `updateTopic()` now validates `prerequisiteTopicId` before `status`, and if `status` is `"completed"` while `t.prerequisiteTopicId != null` and the prerequisite topic's status is not `"completed"`, throws `IllegalArgumentException` (HTTP 400). Cycle detection, ownership checks, title/notes editing, and reordering remain intact.

### Frontend
- **`frontend/src/types.ts`:**
  - Added `isHolidayEntry?: boolean` to `TimetableEntry`.
  - Added `prerequisiteTopicId?: string`, `prerequisiteTitle?: string`, `prerequisiteStatus?: TopicStatus` to `RoadmapTopic`.
  - Added `isHolidayEntry?: boolean`, `timetableEntryId?: string`, `learningAreaId?: string`, `roadmapTopicId?: string` to `DashboardData['currentActivity']`.
- **`frontend/src/api.ts`:**
  - Extended `addRoadmapTopic(roadmapId, title, month, options?)` to accept optional `{ prerequisiteTopicId?, notes?, estimatedHours?, categoryId? }` while remaining 100% backward-compatible with 3-argument callers.
- **`frontend/src/lib/timerSwitch.ts`:**
  - Updated `isSameTimerTarget` to enforce strict target precedence: `taskId > timetableEntryId > roadmapTopicId > learningAreaId`. Switching from a `LearningArea` to a specific `RoadmapTopic` (or from a `Task` with inherited `learningAreaId` to a `LearningArea`) now correctly creates a new timer target.
- **`frontend/src/context/TimeFlowContext.tsx` & `frontend/src/App.tsx`:**
  - Added `TaskModalDraft` and extended `openAddTaskModal(dateOrDraft?: string | TaskModalDraft, initialTime?: string)` plus `taskModalDraft` and `clearTaskModalDraft` (invoked on `AddTaskModal` close in `App.tsx`). Existing `(initialDate, initialTime)` callers continue to work unchanged.
  - Added conditional `timeflow_roadmap_updated` and `timeflow_learning_updated` event dispatches in `startTimer` (on switch stop) and `stopTimer` only when the stopped `TimeRecord` actually carried `roadmapTopicId` or `learningAreaId`.
- **`frontend/src/components/dashboard/DashboardView.tsx`:**
  - Updated both timer start buttons (`currentActivity` and `todaySchedule`) to omit `timetableEntryId` when `isHolidayEntry` / `isHolidayToday` is true, and to pass `timetableEntryId`, `taskId`, `learningAreaId`, and `roadmapTopicId` when present.

---

## 4. API and Data Contract Changes

- **`GET /api/dashboard`:**
  - `todaySchedule[]`: added `isHolidayEntry` (`boolean`), and on normal entries `taskId`, `learningAreaId`, `roadmapTopicId`.
  - `currentActivity`: added `isHolidayEntry` (`boolean`), `timetableEntryId` (`string | null`), `learningAreaId` (`string | null`), `roadmapTopicId` (`string | null`).
- **`GET /api/data/export`:**
  - `timeRecords[]`: added `learningAreaId`, `roadmapTopicId`.
  - `timetableMonths[].entries[]`: added `taskId`, `learningAreaId`, `roadmapTopicId`.
  - `roadmaps[].topics[]`: added `prerequisiteTopicId`.
- **`POST /api/tasks` & `PUT /api/tasks/{id}`:**
  - Now inherits `learningAreaId` from `roadmapTopicId -> Roadmap.learningAreaId` when omitted and returns HTTP 400 on contradictory explicit `learningAreaId` + `roadmapTopicId`.
- **`PUT /api/roadmaps/topics/{id}`:**
  - Now returns HTTP 400 when attempting to set `status: "completed"` while the linked prerequisite topic is not `"completed"`.

---

## 5. Tests and Results

### Backend
1. **Non-Postgres Unit & HTTP Suite (`mvn -f backend/pom.xml test`):**
   - `Stage2CPhase1IntegrationTest`: **4/4 passed** (holiday vs. normal `InsightsController`, `DataController.export` links, `TaskController` inheritance/contradiction/ownership, `RoadmapController` prerequisite completion enforcement).
   - All 1,013 non-Postgres unit and MockMvc HTTP tests passed (**0 failures, 0 errors**).
   - *(Note: On that initial run without `TIMEFLOW_OTP_SECRET`, 68 `Postgres*` tests errored due to missing `TIMEFLOW_OTP_SECRET` env var.)*
2. **PostgreSQL Integration Suite (`$env:TIMEFLOW_OTP_SECRET=...; mvn -f backend/pom.xml test "-Dtest=Postgres*"`):**
   - **156/156 passed** (**0 failures, 0 errors, 0 skipped**), including all 19 Flyway migrations (`V1`–`V19`).

### Frontend
1. **TypeScript Check (`npm --prefix frontend run lint` / `tsc --noEmit`):** **Passed (0 errors).**
2. **Unit Tests (`npm --prefix frontend test` / `node --import tsx --test`):** **675/675 passed** across 17 suites (**0 failures, 0 skipped**), including the new `isSameTimerTarget` precedence and `roadmapTopicId` tests in `frontend/src/lib/timerSwitch.test.ts`.
3. **Production Build (`npm --prefix frontend run build` / `vite build`):** **Passed** (`dist/` built in 6.11s).

---

## 6. Website Compatibility

- **Desktop & Mobile Web:** All changes are backward-compatible with existing views (`TasksView`, `TimetableView`, `RoadmapView`, `LearningView`, `TrackingView`, `DashboardView`). No layout or CSS regressions were introduced, and `DashboardView` timer actions now work safely on both normal and holiday-override days.

---

## 7. Android APK Compatibility Considerations

- The Android APK shares the `frontend/` codebase; no separate Android frontend or native code changes are needed.
- **Verification required in later stages / on physical Android device:**
  - Verify `DashboardView` timer start on a holiday-override day and on a normal timetable day in the APK WebView.
  - Verify `openAddTaskModal` draft prefilling and `timeflow_roadmap_updated` / `timeflow_learning_updated` refreshes once Phases 2–4 UI screens are wired.
  - If the APK bundles static `frontend/dist/` assets rather than loading the hosted web URL, a new APK build will be required after all Stage 2C frontend phases are complete.

---

## 8. Known Limitations

- Phase 1 intentionally does **not** add UI controls for task editing, roadmap-task linking, timetable scheduled-task rendering, or `TaskModalDraft` consumption inside `AddTaskModal.tsx` (deferred to Phases 2–4).
- `DataController` has export (`GET /api/data/export`) and reset (`POST /api/data/reset`); there is no import endpoint in the repository.

---

## 9. Confirmation

- **No `git push` or deployment occurred.**
- **No database migrations were added.**
- Only Stage 2C Phase 1 changes and this report were created.
