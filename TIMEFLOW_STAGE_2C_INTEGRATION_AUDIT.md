# TimeFlow — Stage 2C Cross-Module Integration Audit

**Audit Date:** 2026-12-04  
**Scope:** Tasks, Timetable, Roadmaps, Learning, Global Timer, and Android APK compatibility  
**Mode:** Read-only architectural & code audit (no source code, migrations, or deployments modified)

---

## Status Legend

- **Already implemented:** End-to-end support exists in database, backend, and frontend UI.
- **Partially implemented:** Schema/API/backend support or partial UI exists, but key user workflows, UI controls, or cross-module links are missing or incomplete.
- **Not implemented:** Feature or integration does not exist in the current codebase.
- **Needs verification:** Behavior depends on runtime environment, deployment/APK packaging, or edge cases not exercised in static inspection.

---

## 1. Current Architecture

### Backend (Java 21, Spring Boot 3.4.5, Spring Data JPA, Flyway, PostgreSQL)
- **Pattern:** Controller-centric architecture (`@RestController` + `@Transactional` via `ControllerTransactionsConfig` and `ApiSupport`) interacting directly with Spring Data JPA repositories, plus focused domain services (`AvailableSlotsService`, `OwnedReferences`, `NotificationService`).
- **Core Entities & Cross-Module Foreign Keys:**
  - `Task` (`backend/src/main/java/com/timeflow/entity/Task.java`, table `tasks`): owns `roadmapTopicId` (`FK -> roadmap_topics.id ON DELETE SET NULL`) and `learningAreaId` (`FK -> learning_areas.id ON DELETE SET NULL`), plus `date` (`task_date`), `time`, `estimatedTimeMinutes`, `status` (`pending` | `in_progress` | `completed`).
  - `TimetableEntry` (`TimetableEntry.java`, table `timetable_entries`): owns `taskId` (`FK -> tasks.id ON DELETE SET NULL`), `learningAreaId` (`FK -> learning_areas.id ON DELETE SET NULL`), and `roadmapTopicId` (`FK -> roadmap_topics.id ON DELETE SET NULL`).
  - `Roadmap` (`Roadmap.java`, table `roadmaps`): owns `learningAreaId` (`FK -> learning_areas.id ON DELETE SET NULL`) and `topics` (`OneToMany` to `RoadmapTopic`).
  - `RoadmapTopic` (`RoadmapTopic.java`, table `roadmap_topics`): owns `prerequisiteTopicId` (`FK -> roadmap_topics.id ON DELETE SET NULL`), `status`, `progressPercentage`, `estimatedHours`, `actualHoursSpent`, `month`, `originalMonth`, `transferredFromMonth`, `orderIndex`.
  - `LearningArea` (`LearningArea.java`, table `learning_areas`): owns `title`, `type`, `status`, `goal`, `progressPercentage`, `totalHoursSpent`, `targetCompletionDate`.
  - `ActiveTimer` (`ActiveTimer.java`, table `active_timers`) & `TimeRecord` (`TimeRecord.java`, table `time_records`): both store `taskId`, `timetableEntryId`, `learningAreaId`, `roadmapTopicId` with `ON DELETE SET NULL` FKs.
- **Ownership & Reference Resolution:** `OwnedReferences.resolveCrossModuleRefs(...)` (`backend/src/main/java/com/timeflow/security/OwnedReferences.java`) validates ownership of all cross-module IDs, inherits omitted parent links (`TimetableEntry -> Task -> RoadmapTopic -> LearningArea`), and rejects contradictory explicit IDs with HTTP 400.

### Frontend (React 19, TypeScript 5.8, Vite 6, Tailwind CSS v4)
- **State & Navigation:** `TimeFlowContext` (`frontend/src/context/TimeFlowContext.tsx`) manages `activeTab` (`dashboard` | `timetable` | `tasks` | `tracking` | `roadmap` | `learning` | `analytics` | `profile` | `settings`), `focusedEntity` (`{ tab, id }`), global modals (`AddTaskModal`, `AddActivityModal`), and the Global Timer (`activeTimer`, `elapsedSeconds`, `isTimerPaused`, `timerBusy`, `startTimer`, `pauseTimer`, `resumeTimer`, `stopTimer`).
- **Views:** Lazy-loaded per tab in `frontend/src/App.tsx`: `TasksView`, `TimetableView` (with `MonthlyCalendarView`, `WeeklyPatternView`, `DateScheduleModal`), `RoadmapView`, `LearningView`, `TrackingView`, `DashboardView`, `AnalyticsView`.
- **Android APK / Mobile Web:** Shared frontend codebase with PWA manifest (`frontend/public/manifest.webmanifest`), Web Push service worker (`frontend/public/sw.js`), responsive `MobileBottomNav` (`frontend/src/components/layout/MobileBottomNav.tsx`), and `FloatingTimerBubble` (`frontend/src/components/layout/FloatingTimerBubble.tsx`).

---

## 2. Existing Working Integrations

| Area | Integration | Status | Supporting Files / Symbols |
| :--- | :--- | :--- | :--- |
| **DB Schema** | Cross-module `ON DELETE SET NULL` FKs & partial indexes | **Already implemented** | `V6__fk_constraints_for_soft_references.sql`, `V19__cross_module_integration_links.sql` |
| **Ownership** | Server-side ownership validation & parent link inheritance | **Already implemented** | `OwnedReferences.resolveCrossModuleRefs`, `TaskController.apply`, `TimetableController.entry`/`updateEntry`, `TimeTrackingController.resolveRefs` |
| **Tasks ↔ Timetable** | Free-slot calculation accounts for both timetable entries and scheduled tasks | **Already implemented** | `AvailableSlotsService.availableSlots` (`timetableBlocks` + `taskBlocks`), `TimetableView`, `AddTaskModal` |
| **Learning ↔ Tracking** | `trackedMinutes` computed across direct `TimeRecord.learningAreaId`, linked `RoadmapTopic`, and linked `Task` | **Already implemented** | `LearningController.computeTrackedMinutesByArea`, `LearningView` (`trackedMinutes` displayed separately from `progressPercentage` and `totalHoursSpent`) |
| **Learning ↔ Global Timer** | Start/Switch timer from Learning cards (`learningAreaId` preserved, `FloatingTimerBubble` & `TrackingView` show badges) | **Already implemented** | `LearningView` (`startTimer`), `TimeFlowContext.startTimer`, `FloatingTimerBubble`, `TrackingView` |
| **Learning ↔ Timetable** | Schedule study session from Learning (`openAddActivityModal` prefills `learningAreaId`), Timetable displays `learningAreaTitle` & `roadmapTopicTitle`, clicking `learningAreaTitle` navigates to Learning | **Partially implemented** | `LearningView` (`openAddActivityModal`), `AddActivityModal`, `TimetableView` (Week/Day views), `LearningView` (`focusedEntity` highlight) |
| **Global Timer** | Atomic timer switching (`POST /api/timer/switch`), pause/resume persistence, multi-tab sync, `TimeRecord` preservation | **Already implemented** | `TimeTrackingController.switchTimer`/`pause`/`resume`/`stop`, `TimeFlowContext`, `timerSwitch.ts`, `timerState.ts` |
| **Roadmaps** | Prerequisite cycle detection & UI completion lock when prerequisite is incomplete | **Partially implemented** | `RoadmapController.validatePrerequisite`, `RoadmapView.tsx` (`Blocked by:` badge & disabled checkbox) |

---

## 3. Missing Integrations

### A. Tasks ↔ Roadmaps
- **Linking tasks to roadmap topics in UI:** **Not implemented.** `AddTaskModal.tsx` has no `roadmapTopicId` selector or prop; `TasksView.tsx` has no task edit modal/UI at all.
- **Creating tasks from roadmap topics:** **Not implemented.** `RoadmapView.tsx` has zero references to `tasks` or `openAddTaskModal`. `TimeFlowContext.openAddTaskModal` only accepts `(initialDate, initialTime)`.
- **Viewing related tasks from roadmap topics:** **Not implemented.** `RoadmapView.tsx` does not fetch `api.getTasks()` or display task counts/lists per topic.
- **Task completion and roadmap progress:** **Not implemented.** Completing a linked task does not surface task-completion progress on the roadmap topic (e.g., `2/3 tasks done`), nor does `RoadmapView` show linked task status.

### B. Tasks ↔ Timetable
- **Displaying scheduled tasks in the timetable:** **Not implemented.** `TimetableView.tsx`, `MonthlyCalendarView.tsx`, and `DateScheduleModal.tsx` only render `TimetableEntry` items; tasks with `task.time` are never fetched or rendered in Calendar, Week, or Day views.
- **Task date and time handling in Timetable & Tasks:** **Partially implemented.** `TasksView.tsx` does not even display `task.time` on task cards/rows. `TimetableView.tsx` line 726 (`Plan task` button in free slots) calls `setIsAddTaskOpen(true)` instead of `openAddTaskModal(dayDate, slot.startTime)`, losing both date and slot time prefill.
- **Pinned timetable sessions (`TimetableEntry.taskId`):** **Not implemented in UI.** Backend `TimetableController` supports `taskId` on `TimetableEntry`, and `V19` added `ON DELETE SET NULL`, but `AddActivityModal.tsx` has no `taskId` field, and `TimetableView.tsx` / `DateScheduleModal.tsx` do not display `entry.taskId` or allow pinning/unpinning a task session.
- **Editing task schedules / timetable entries:** **Not implemented in UI.** `TasksView.tsx` has no edit dialog for `Task` (`date`, `time`, `estimatedTimeMinutes`, links), and `TimetableView.tsx` / `AddActivityModal.tsx` has no edit mode for an existing `TimetableEntry` (even though `PUT /api/timetable/entry/{entryId}` exists).

### C. Learning ↔ Roadmaps
- **Linking Roadmaps to LearningAreas in UI:** **Not implemented.** `RoadmapController` supports `learningAreaId`, and `api.createRoadmap` accepts `learningAreaId`, but `RoadmapView.tsx` passes `undefined` (lines 209, 237) and provides no UI to select or change `learningAreaId`.
- **Navigation between LearningAreas and Roadmaps/Topics:** **Not implemented.** `LearningView.tsx` does not fetch or show linked roadmaps/topics, and `RoadmapView.tsx` does not show the linked `LearningArea` or link to it. `RoadmapView.tsx` also does not consume `focusedEntity`.
- **Prerequisite creation/editing UI:** **Not implemented.** `RoadmapController` supports `prerequisiteTopicId` on `POST /{id}/topics` and `PUT /topics/{id}`, and `RoadmapView.tsx` renders `Blocked by: {topic.prerequisiteTitle}`, but there is **no UI** anywhere to assign or clear `prerequisiteTopicId`.

### D. Learning ↔ Tasks
- **Creating tasks from learning goals:** **Not implemented.** `LearningView.tsx` has no "Add task" action; `AddTaskModal.tsx` has no `learningAreaId` field/prop.
- **Displaying related tasks in Learning:** **Not implemented.** `LearningView.tsx` does not fetch `api.getTasks()` or display linked tasks or task completion counts on learning cards.

### E. Timetable ↔ Learning
- **Navigating from Timetable entries to Roadmap topics:** **Not implemented.** In `TimetableView.tsx` (lines 550–554, 665–669), `learningAreaTitle` is a clickable button calling `navigateToItem('learning', entry.learningAreaId)`, whereas `roadmapTopicTitle` is a static `<span>` with no click action.
- **Displaying linked info in `DateScheduleModal.tsx`:** **Not implemented.** `DateScheduleModal.tsx` does not render `learningAreaTitle`, `roadmapTopicTitle`, `taskId`, or scheduled tasks.
- **Starting Global Timer from TimetableView:** **Not implemented.** `TimetableView.tsx` has no Play/Track button on timetable entries (unlike `DashboardView.tsx` and `LearningView.tsx`).

### F. Global Timer Integration
- **Starting timer from RoadmapView:** **Not implemented.** `RoadmapView.tsx` has no `startTimer` action on roadmap topics.
- **Pass-through of `learningAreaId` / `roadmapTopicId` from Tasks:** **Partially implemented.** `TasksView.tsx` and `DashboardView.tsx` pass `taskId` without `learningAreaId`/`roadmapTopicId`; backend `OwnedReferences` resolves and inherits them on `ActiveTimer` and `TimeRecord`, which works server-side, but `DashboardView` `currentActivity` (line 530) omits `timetableEntryId` altogether.

---

## 4. Broken or Incomplete Workflows

1. **Holiday Schedule + Dashboard Timer Bug (`InsightsController.java` + `DashboardView.tsx`):**
   - `InsightsController.getScheduleForDate` (lines 346–362) returns `HolidayScheduleEntry` rows with `"id": id(e.id)` when `useHolidaySchedule` is true.
   - `DashboardView.tsx` (line 615) passes `timetableEntryId: item.id` to `startTimer(...)`.
   - `OwnedReferences.resolveCrossModuleRefs` checks `TimetableEntryRepository.findByIdAndTimetableMonthUserId`, which fails with HTTP 404 (`NoSuchElementException("Not found")`) on holiday schedule days because `HolidayScheduleEntry.id` is not a `TimetableEntry.id`.
2. **Dashboard "Current Activity" Timer Loses Links (`InsightsController.java` + `DashboardView.tsx`):**
   - `InsightsController.dashboard` (lines 77–84) builds `currentActivity` without `timetableEntryId`, `learningAreaId`, or `roadmapTopicId`.
   - `DashboardView.tsx` (lines 530–534) starts a timer with only `title`, `categoryId`, `plannedMinutes`, dropping all cross-module links.
3. **Duplicate Record Risk on RoadmapTopic Timer Re-click (`frontend/src/lib/timerSwitch.ts`):**
   - `isSameTimerTarget` (lines 32–54) checks `taskId`, `timetableEntryId`, and `learningAreaId` (only when `!roadmapTopicId`), but has **no branch for `roadmapTopicId`**. Once RoadmapView gets a timer button, clicking Track twice on the same topic will stop the active timer and create a duplicate `TimeRecord` instead of recognizing the same target.
4. **Backend Does Not Enforce Prerequisite Completion (`RoadmapController.java`):**
   - `RoadmapView.tsx` disables the completion checkbox when `topic.prerequisiteStatus !== 'completed'`, but `RoadmapController.updateTopic` (`PUT /api/roadmaps/topics/{id}`) allows setting `status = "completed"` even if the prerequisite topic is not completed.
5. **Data Export Incomplete (`DataController.java`):**
   - `DataController.export` (`/api/data/export`) omits `learningAreaId` and `roadmapTopicId` from `timeRecordsOut`, omits `taskId`, `learningAreaId`, `roadmapTopicId` from `timetableMonthsOut` entries, and omits `prerequisiteTopicId` from `roadmapsOut` topics.
6. **TypeScript Model Drift (`frontend/src/types.ts`):**
   - `RoadmapTopic` in `types.ts` (lines 204–220) is missing `prerequisiteTopicId`, `prerequisiteTitle`, and `prerequisiteStatus`, even though `RoadmapController.topic` returns them and `RoadmapView.tsx` reads them.

---

## 5. Frontend Findings

- **`frontend/src/types.ts`:** `RoadmapTopic` lacks `prerequisiteTopicId?: string`, `prerequisiteTitle?: string`, `prerequisiteStatus?: TopicStatus`. `Task` already has `roadmapTopicId` and `learningAreaId`; `TimetableEntry` already has `taskId`, `learningAreaId`, `learningAreaTitle`, `roadmapTopicId`, `roadmapTopicTitle`.
- **`frontend/src/api.ts`:** `addRoadmapTopic(roadmapId, title, month)` only accepts 3 positional arguments and cannot send `prerequisiteTopicId`, `notes`, `estimatedHours`, or `categoryId`. `updateTask` and `updateRoadmap` and `updateTimetableEntry` exist in `api.ts` but are underused/unused in UI.
- **`frontend/src/context/TimeFlowContext.tsx`:**
  - `openAddTaskModal(initialDate?, initialTime?)` needs an options/draft object (matching `openAddActivityModal`) to accept `title`, `categoryId`, `learningAreaId`, `roadmapTopicId`, `estimatedTimeMinutes`, `description`.
  - `focusedEntity` is only consumed by `LearningView.tsx`; `RoadmapView.tsx`, `TasksView.tsx`, and `TimetableView.tsx` ignore it.
  - Cross-view refresh events: `timeflow_task_updated`, `timeflow_timetable_updated`, `timeflow_record_updated` exist, but there is no `timeflow_roadmap_updated` or `timeflow_learning_updated` event, so cross-module updates won't auto-refresh sibling views if mounted/cached.
- **`frontend/src/components/modals/AddTaskModal.tsx` & `TasksView.tsx`:** No edit task UI; no `learningAreaId` or `roadmapTopicId` selectors; `task.time` and cross-module badges are not rendered in `TasksView`.
- **`frontend/src/components/timetable/TimetableView.tsx`, `MonthlyCalendarView.tsx`, `DateScheduleModal.tsx`, `AddActivityModal.tsx`:**
  - Scheduled tasks (`task.time`) are not merged into Calendar/Week/Day/DateSchedule views.
  - No `TimetableEntry` edit UI.
  - No `taskId` selector in `AddActivityModal.tsx` for pinning a task session.
  - `Plan task` button in `TimetableView.tsx` (line 726) fails to pass date/time to `openAddTaskModal`.
- **`frontend/src/components/roadmap/RoadmapView.tsx`:** Isolated from Tasks, Learning, Timetable, and Global Timer; no `learningAreaId` selector; no `prerequisiteTopicId` selector; `progressPercentage` UI is hardcoded to `0%`/`100%` based on `status === 'completed'`.
- **`frontend/src/components/learning/LearningView.tsx`:** Cleanly separates `trackedMinutes` from `progressPercentage` and `totalHoursSpent`, and integrates with Timer and Timetable, but lacks linked Tasks and linked Roadmaps sections/actions.

---

## 6. Backend Findings

- **`TaskController.java`:** Supports `roadmapTopicId` and `learningAreaId` with `OwnedReferences.requireOwned` on create/update. **Gap:** Does not validate if `task.roadmapTopicId` and `task.learningAreaId` conflict with each other (unlike `OwnedReferences.resolveCrossModuleRefs`, which enforces consistency when a `RoadmapTopic` belongs to a `Roadmap` with a `learningAreaId`). Also does not return `roadmapTopicTitle` or `learningAreaTitle` in `out(Task)` (forcing extra frontend lookups).
- **`TimetableController.java`:**
  - Supports `taskId`, `learningAreaId`, `roadmapTopicId` on `POST /entry`, `POST /date-override`, `POST /weekday-pattern` (entries), and `PUT /entry/{entryId}` using `OwnedReferences.resolveCrossModuleRefs`.
  - **Gap:** `AvailableSlotsService.java` computes occupied slots from both `timetableBlocks` and `taskBlocks` — if a `TimetableEntry` has `taskId` set (a pinned session for a task that also has `task.time` at the same slot), `AvailableSlotsService` could count both the `TimetableEntry` and the `Task` as separate occupied blocks unless deduplicated or handled cleanly in `AvailableSlotsCalculator.compute` (note: `AvailableSlotsCalculator` merges overlapping occupied intervals for free-slot calculation, which prevents double-counting free minutes, **but** `occupiedSlots` array will list both).
  - **Note:** Today's timetable is locked (`ensureDateIsEditable`), which must be respected when creating/editing pinned `TimetableEntry` sessions for today (scheduled tasks via `Tasks` remain editable on today's date, since `TaskController` has no today-lock).
- **`RoadmapController.java`:**
  - `validatePrerequisite` prevents self-dependency, cross-roadmap prerequisites, and cycles.
  - **Gap:** `updateTopic` does not reject `status = "completed"` when `prerequisiteTopicId != null` and prerequisite is not `"completed"`.
  - **Gap:** `roadmap()` and `topic()` responses do not include linked task counts or tracked study minutes.
- **`LearningController.java`:**
  - `computeTrackedMinutesByArea` accurately aggregates `TimeRecord.actualMinutes` across direct `learningAreaId`, `roadmapTopicId -> Roadmap.learningAreaId`, and `taskId -> Task` without double-counting a record that matches multiple paths (`Set<UUID> matchedAreas`).
  - Manual `progressPercentage` and `totalHoursSpent` are never overwritten by `TimeRecord` or `Task` updates.
- **`InsightsController.java`:**
  - `getScheduleForDate` mixes `HolidayScheduleEntry` IDs into the same `id` field as `TimetableEntry` IDs without a flag (e.g. `isHolidayEntry: true`), causing `DashboardView` timer starts on holidays to 404.
  - `currentActivity` omits `timetableEntryId`, `learningAreaId`, `roadmapTopicId`.
- **`DataController.java`:** Export omits Stage 2A/2B cross-module columns (`time_records.learning_area_id`, `time_records.roadmap_topic_id`, `timetable_entries.task_id/learning_area_id/roadmap_topic_id`, `roadmap_topics.prerequisite_topic_id`).

---

## 7. Database Findings

- **Flyway Migrations (`V1`–`V19`):**
  - `tasks`: `roadmap_topic_id` (`FK -> roadmap_topics(id) ON DELETE SET NULL`), `learning_area_id` (`FK -> learning_areas(id) ON DELETE SET NULL`). Partial indexes `idx_tasks_roadmap_topic_id`, `idx_tasks_learning_area_id` exist.
  - `timetable_entries`: `task_id` (`FK -> tasks(id) ON DELETE SET NULL`), `learning_area_id` (`FK -> learning_areas(id) ON DELETE SET NULL`), `roadmap_topic_id` (`FK -> roadmap_topics(id) ON DELETE SET NULL`). Partial index `idx_timetable_entries_task_id` exists.
  - `roadmaps`: `learning_area_id` (`FK -> learning_areas(id) ON DELETE SET NULL`). Partial index `idx_roadmaps_learning_area_id` exists.
  - `roadmap_topics`: `prerequisite_topic_id` (`FK -> roadmap_topics(id) ON DELETE SET NULL`).
  - `active_timers` & `time_records`: `task_id`, `timetable_entry_id`, `learning_area_id`, `roadmap_topic_id` all have `FK ... ON DELETE SET NULL`.
- **Rule Compliance:**
  - Deleting a `Task` sets `timetable_entries.task_id = NULL`, `active_timers.task_id = NULL`, and `time_records.task_id = NULL` — **preserving** independent pinned `TimetableEntry` rows and historical `TimeRecord` rows.
  - Deleting a `TimetableEntry` sets `active_timers.timetable_entry_id = NULL` and `time_records.timetable_entry_id = NULL` — **preserving** the associated `Task` and historical `TimeRecord` rows.
- **No new migrations are strictly required for Stage 2C**, as all cross-module columns, foreign keys, and partial indexes were already added in `V6` and `V19`.

---

## 8. Android APK Compatibility Findings

1. **Shared Codebase & Build Impact:**
   - **Shared frontend:** The Android APK wraps/serves the exact same `frontend/` React + Vite + Tailwind CSS application. Any Stage 2C UI changes in `frontend/src/` automatically apply to both web and Android.
   - **APK Rebuild Requirement:** **Needs verification** based on packaging mode:
     - If the APK is a **Trusted Web Activity (TWA)** or remote-URL WebView pointing to the deployed Vercel URL, deploying the updated frontend updates the APK automatically without a new APK build.
     - If the APK bundles the compiled `frontend/dist/` static assets locally (e.g., Capacitor/asset-bundled WebView), **a new APK build is required** after Stage 2C frontend changes, though **no native Android (Kotlin/Java) code changes are required**.
2. **Android Phone Navigation (`MobileBottomNav.tsx` & `navigation.ts`):**
   - `MOBILE_PRIMARY_TABS` pins `dashboard`, `tasks`, `timetable`, `tracking` to the bottom bar; `roadmap` and `learning` are inside the "More" drawer (`Sidebar` mobile sheet).
   - Cross-module `navigateToItem('roadmap' | 'learning' | 'tasks' | 'timetable', id)` works seamlessly on mobile because `TimeFlowContext.setActiveTab` switches the active view regardless of whether the tab is in the bottom bar or the "More" drawer.
3. **Responsive Layouts & Touch Interactions:**
   - `TasksView.tsx` has dedicated mobile card layouts (`md:hidden`) with `min-h-11` (`44px`) touch targets. Adding edit buttons, scheduled time, and cross-module chips must preserve `min-h-11` touch targets and avoid horizontal overflow (`min-w-0`, `flex-wrap`).
   - `TimetableView.tsx` Day/Week views stack vertically on mobile; rendering scheduled tasks inline in Day/Week/Calendar views must keep compact badges and `44px` tap targets.
   - `LearningView.tsx` uses a range slider (`onPointerUp` / `onKeyUp` — note: on Android touchscreens, `onPointerUp` works, though `onTouchEnd` or debounced `onChange` is worth verifying for reliable slider commits on all Android WebViews).
   - `FloatingTimerBubble.tsx` is positioned at `bottom-[calc(4.75rem+env(safe-area-inset-bottom))]` above `MobileBottomNav` and `App.tsx` reserves `pb-[calc(9.5rem+env(safe-area-inset-bottom))]` when `activeTimer` is non-null.
4. **Offline Behaviour & Synchronization:**
   - `frontend/public/sw.js` only handles `push` and `notificationclick` events; **there is no offline API caching or offline mutation queue** (IndexedDB/Cache API).
   - Offline behavior is currently limited to `localStorage` persistence for `TimerPauseState` (`timerState.ts`) and theme preferences (`userPreferences.ts`). All Stage 2C CRUD and timer operations require network connectivity to the Spring Boot backend, with `visibilitychange` / `focus` listeners in `TimeFlowContext` reconciling `ActiveTimer` state when the app returns to the foreground.

---

## 9. Required Changes Grouped by Module

### Shared / Core (`TimeFlowContext`, `types.ts`, `api.ts`, `timerSwitch.ts`)
- Add `prerequisiteTopicId`, `prerequisiteTitle`, `prerequisiteStatus` to `RoadmapTopic` in `frontend/src/types.ts`.
- Extend `AddTaskModal` & `TimeFlowContext.openAddTaskModal` to accept a draft object (`initialDate`, `initialTime`, `title`, `categoryId`, `learningAreaId`, `roadmapTopicId`, `estimatedTimeMinutes`, `description`).
- Update `api.addRoadmapTopic` in `frontend/src/api.ts` to accept optional topic metadata (`prerequisiteTopicId`, `notes`, `estimatedHours`, `categoryId`).
- Add `roadmapTopicId` matching to `isSameTimerTarget` in `frontend/src/lib/timerSwitch.ts`.
- Add `focusedEntity` consumption to `RoadmapView.tsx`, `TasksView.tsx`, and `TimetableView.tsx`.

### Tasks (`TasksView.tsx`, `AddTaskModal.tsx`, `TaskController.java`)
- Add `learningAreaId` and `roadmapTopicId` selectors to `AddTaskModal.tsx` (with auto-filtering/auto-linking consistent with `AddActivityModal.tsx`).
- Add an **Edit Task** modal/mode (or reuse `AddTaskModal` in edit mode) in `TasksView.tsx` wired to `api.updateTask`.
- Display `task.time`, `learningAreaTitle`, and `roadmapTopicTitle` badges (clickable to navigate) in `TasksView.tsx`.
- In `TaskController.java`, use `OwnedReferences.resolveCrossModuleRefs` so `task.roadmapTopicId` and `task.learningAreaId` are consistency-checked and inherited, and optionally include `learningAreaTitle` / `roadmapTopicTitle` in `out(Task)`.

### Timetable (`TimetableView.tsx`, `MonthlyCalendarView.tsx`, `DateScheduleModal.tsx`, `AddActivityModal.tsx`, `InsightsController.java`)
- Fetch tasks in `TimetableView.tsx` (listening to `timeflow_task_updated`) and display **scheduled tasks** (`task.time` present) directly in Day, Week, Calendar, and `DateScheduleModal` views as distinct task items (authoritative from `Task.date` + `Task.time`, editable/completable without creating duplicate `TimetableEntry` rows).
- Keep pinned `TimetableEntry` rows (`entry.taskId != null`) visually distinguished as reserved timetable sessions with clickable link to the task.
- Add `taskId` selector to `AddActivityModal.tsx` (for single-date pinned sessions) and add **Edit Entry** support in `TimetableView.tsx` / `AddActivityModal.tsx` wired to `api.updateTimetableEntry`.
- Make `roadmapTopicTitle` badge in `TimetableView.tsx` clickable (`navigateToItem('roadmap', entry.roadmapTopicId)`), add `learningAreaTitle` / `roadmapTopicTitle` / `taskId` display to `DateScheduleModal.tsx`, and add a Play/Track timer button on `TimetableEntry` rows.
- Fix `TimetableView.tsx` line 726 (`Plan task` button) to call `openAddTaskModal({ initialDate: getSelectedDayDateStr(), initialTime: slot.startTime })`.
- Fix `InsightsController.getScheduleForDate` / `dashboard` so holiday entries are flagged (`isHolidayEntry: true`) and not sent as `timetableEntryId` to `/api/timer/switch`, and include `timetableEntryId`, `learningAreaId`, `roadmapTopicId` in `currentActivity`.

### Roadmaps (`RoadmapView.tsx`, `RoadmapController.java`)
- Add `learningAreaId` selector when creating/editing roadmaps in `RoadmapView.tsx`, and display a clickable badge to navigate to the linked `LearningArea`.
- Add `prerequisiteTopicId` selector when adding/editing topics in `RoadmapView.tsx`.
- Enforce prerequisite completion in `RoadmapController.updateTopic` (`PUT /api/roadmaps/topics/{id}`) when `status` is set to `"completed"`.
- Fetch `api.getTasks()` in `RoadmapView.tsx` to display related tasks per topic (completion ratio `done/total` alongside topic status, without overwriting manual topic status), plus quick actions on each topic: **Create task**, **Schedule in timetable** (`openAddActivityModal`), and **Start/Switch timer** (`startTimer`).

### Learning (`LearningView.tsx`)
- Fetch `api.getTasks()` and `api.getRoadmaps()` in `LearningView.tsx` to display linked roadmaps/topics and related tasks (with completion count, separate from `progressPercentage` and `trackedMinutes`) on each `LearningArea` card.
- Add **Create task** (`openAddTaskModal({ learningAreaId: item.id, categoryId: item.categoryId })`) and clickable navigation to linked Roadmaps (`navigateToItem('roadmap', roadmap.id)`).

### Data Export (`DataController.java`)
- Include `learningAreaId` and `roadmapTopicId` in `timeRecordsOut`, `taskId`/`learningAreaId`/`roadmapTopicId` in `timetableMonthsOut` entries, and `prerequisiteTopicId` in `roadmapsOut` topics.

---

## 10. Recommended Implementation Phases

1. **Phase 1 — Foundation, Bug Fixes & Shared Contracts (Low Risk):**
   - Fix `InsightsController.java` (`currentActivity` links + holiday entry flag so `DashboardView` never sends `HolidayScheduleEntry.id` as `timetableEntryId`) and `DataController.java` export completeness.
   - Update `TaskController.apply` to use `OwnedReferences.resolveCrossModuleRefs` and `RoadmapController.updateTopic` to enforce prerequisite completion.
   - Update `frontend/src/types.ts` (`RoadmapTopic` prerequisite fields), `api.ts` (`addRoadmapTopic` options), `timerSwitch.ts` (`roadmapTopicId` in `isSameTimerTarget`), and `TimeFlowContext.tsx` (`openAddTaskModal` draft object + `timeflow_roadmap_updated` / `timeflow_learning_updated` events).

2. **Phase 2 — Tasks ↔ Roadmaps & Learning ↔ Tasks:**
   - Upgrade `AddTaskModal.tsx` with `learningAreaId` / `roadmapTopicId` selectors and edit mode.
   - Upgrade `TasksView.tsx` with Edit Task action, `task.time` display, cross-module badges/navigation, and `focusedEntity` support.
   - Upgrade `LearningView.tsx` with "Create task" button, related tasks summary, and linked roadmaps navigation.

3. **Phase 3 — Learning ↔ Roadmaps & Roadmap Actionability:**
   - Upgrade `RoadmapView.tsx` with `learningAreaId` linking, `prerequisiteTopicId` picker, related tasks per topic, "Create task" / "Schedule study" / "Track time" actions, and `focusedEntity` support.

4. **Phase 4 — Tasks ↔ Timetable & Timetable ↔ Learning:**
   - Display scheduled tasks (`task.time`) directly in `TimetableView.tsx` (Day, Week), `MonthlyCalendarView.tsx`, and `DateScheduleModal.tsx`.
   - Add `taskId` pinning and edit mode to `AddActivityModal.tsx` / `TimetableView.tsx`.
   - Add clickable `roadmapTopicTitle` navigation, `DateScheduleModal` cross-module badges, Play/Track timer button on timetable entries, and fix `Plan task` prefill.

5. **Phase 5 — Verification & Android APK Check:**
   - Run full backend JUnit + PostgreSQL integration tests, frontend `tsc --noEmit` + `npm test`, and mobile viewport / Android WebView verification.

---

## 11. Dependencies Between Phases

- **Phase 1 → Phases 2, 3, 4:** All UI modules depend on updated `types.ts`, `api.ts`, `TimeFlowContext.openAddTaskModal` draft signature, and `timerSwitch.ts` `roadmapTopicId` handling.
- **Phase 2 (`AddTaskModal` links & edit mode) → Phase 3 & Phase 4:** Creating/editing tasks from `RoadmapView`, `LearningView`, and `TimetableView` free slots depends on the upgraded `AddTaskModal` and `openAddTaskModal`.
- **Phase 3 (`RoadmapView` `learningAreaId` & `focusedEntity`) → Phase 4 (`TimetableView` topic click navigation):** Navigating from a `TimetableEntry` to a `RoadmapTopic` only works once `RoadmapView` consumes `focusedEntity`.

---

## 12. Potential Risks and Regression Areas

1. **Duplicate Representation in Timetable vs. AvailableSlots:**
   - Rendering scheduled `Task`s in `TimetableView` alongside `TimetableEntry` rows must clearly distinguish Tasks (authored in Tasks, authoritative `date` + `time`) from `TimetableEntry` rows (including pinned sessions where `entry.taskId != null`). If a user pins a `TimetableEntry` for a `Task` that also has `task.time`, the UI should avoid confusing the user or letting a timetable delete action delete the underlying `Task`.
2. **Today-Lock Rule Interaction:**
   - `TimetableController` forbids modifying `TimetableEntry` rows for `LocalDate.now(zone)`, whereas `TaskController` allows creating/editing/completing tasks for today. UI in `TimetableView` must keep scheduled tasks completable/editable on today's date while keeping `TimetableEntry` rows locked.
3. **Timer Target Deduplication & Historical Records:**
   - Updating `isSameTimerTarget` must preserve existing `taskId` > `timetableEntryId` > `roadmapTopicId` > `learningAreaId` precedence so switching from a `LearningArea` to a specific `RoadmapTopic` under that area still switches properly instead of being treated as the same target.
4. **Learning Progress Isolation:**
   - Displaying task completion counts on `LearningView` and `RoadmapView` must remain strictly informational and never mutate `LearningArea.progressPercentage` or `totalHoursSpent`.
5. **Mobile Layout Overflow:**
   - Adding cross-module chips and action buttons to `TasksView`, `RoadmapView`, and `TimetableView` cards can cause horizontal overflow or cramped tap targets on 360px–390px Android screens if `flex-wrap`, `min-w-0`, and `min-h-11` are not maintained.

---

## 13. Testing Plan

### Backend (`backend/src/test/`)
- **Unit & Integration Tests:**
  - `TaskController`: verify `OwnedReferences.resolveCrossModuleRefs` rejects conflicting `roadmapTopicId` + `learningAreaId` (400) and inherits `learningAreaId` from `roadmapTopicId`.
  - `RoadmapController`: verify `PUT /api/roadmaps/topics/{id}` rejects `status = "completed"` when `prerequisiteTopicId` is not completed (400), and succeeds once prerequisite is completed.
  - `TimetableController` & `TaskController`: verify deleting a `Task` preserves a pinned `TimetableEntry` with `taskId = null`, and deleting a `TimetableEntry` preserves the `Task`.
  - `InsightsController`: verify `dashboard` `currentActivity` includes `timetableEntryId` / `learningAreaId` / `roadmapTopicId` for normal entries and marks holiday schedule items without a `timetableEntryId`.
  - `TimeTrackingController`: verify `switchTimer` from Task, Timetable, RoadmapTopic, and LearningArea preserves all references and creates exactly one `TimeRecord` on switch/stop.

### Frontend (`frontend/src/**/*.test.ts`)
- `tsc --noEmit` (`npm run lint`) and `npm test` (`node --import tsx --test`).
- Unit tests for `timerSwitch.ts` (`isSameTimerTarget` with `roadmapTopicId`, `learningAreaId`, `taskId`, `timetableEntryId`).
- Unit tests for timetable task-merging & deduplication helpers (scheduled tasks + pinned `TimetableEntry` sessions).
- Unit tests for `computeLearningProgressSummary` confirming manual progress and task completion remain decoupled.

### Manual & Android APK E2E Verification
- Test on 360px–390px mobile viewport (and Android APK):
  - Navigate via `MobileBottomNav` and "More" drawer between Dashboard, Tasks, Timetable, Tracking, Roadmap, Learning.
  - Create task from Roadmap topic and from Learning goal; verify `learningAreaId`/`roadmapTopicId` persist and appear in Tasks and Timetable.
  - Edit task date/time in Tasks; verify Timetable reflects the change immediately.
  - Delete a task that has a pinned `TimetableEntry`; verify the `TimetableEntry` remains with its `taskId` cleared. Delete a `TimetableEntry`; verify the `Task` remains.
  - Start/pause/switch/stop Global Timer from Tasks, Timetable, Roadmap, Learning, and Dashboard (including on a holiday-override day).

---

## 14. Files Likely to Require Modification

### Backend
- `backend/src/main/java/com/timeflow/controller/TaskController.java`
- `backend/src/main/java/com/timeflow/controller/RoadmapController.java`
- `backend/src/main/java/com/timeflow/controller/InsightsController.java`
- `backend/src/main/java/com/timeflow/controller/DataController.java`

### Frontend
- `frontend/src/types.ts`
- `frontend/src/api.ts`
- `frontend/src/context/TimeFlowContext.tsx`
- `frontend/src/lib/timerSwitch.ts`
- `frontend/src/App.tsx`
- `frontend/src/components/modals/AddTaskModal.tsx`
- `frontend/src/components/modals/AddActivityModal.tsx`
- `frontend/src/components/tasks/TasksView.tsx`
- `frontend/src/components/timetable/TimetableView.tsx`
- `frontend/src/components/timetable/MonthlyCalendarView.tsx`
- `frontend/src/components/timetable/DateScheduleModal.tsx`
- `frontend/src/components/roadmap/RoadmapView.tsx`
- `frontend/src/components/learning/LearningView.tsx`
- `frontend/src/components/dashboard/DashboardView.tsx`
