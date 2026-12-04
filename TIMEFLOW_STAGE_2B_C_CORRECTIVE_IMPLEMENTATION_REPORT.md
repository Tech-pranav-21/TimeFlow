# TimeFlow — Stage 2B-C: Corrective Implementation Report

**Date:** 2026-12-04  
**Scope:** Corrective fixes for Multiple Roadmaps & Topic Management, Learning ↔ Task Timer Switching, and Decoupling Learning Progress from Hours

---

## 1. Root Cause of Each Issue

### Issue 1: Multiple Roadmaps and Manual Topic Management
- **Root Cause:**
  1. `RoadmapView.tsx` had no `selectedRoadmapId` state; `activeRoadmap` was derived solely from `monthlySelections[selectedMonth]` or `roadmaps[0]`. Creating a second or third roadmap did not select it, so the UI kept showing the first roadmap.
  2. There was no visible multi-roadmap switcher showing all user roadmaps outside the monthly dropdown, and changing the monthly dropdown immediately mutated `POST /api/roadmaps/monthly-selections`.
  3. `RoadmapController.java` did not expose topic reordering (`PUT /api/roadmaps/{id}/topics/reorder` or `orderIndex` updates in `updateTopic`), and `addTopic` used `x.topics.size()` which could collide after deleting middle topics.

### Issue 2: Learning Timer to Task Timer Switching
- **Root Cause:**
  1. `LearningView.tsx` disabled its **Start timer** button (`disabled={!!activeTimer}`) whenever any timer was active.
  2. `TimeTrackingController.start(...)` enforces one active timer per user (`throw IllegalArgumentException("A timer is already active")`), while `TimeFlowContext.startTimer(...)` called `api.startTimer(payload)` directly without stopping and saving the active timer first. Attempting to start a Task timer while a Learning timer was active (or vice versa) failed with HTTP `400`.

### Issue 3: Learning Progress Must Not Depend on Hours
- **Root Cause:**
  1. While `LearningController` and `LearningView.tsx` already stored `progressPercentage` separately from `totalHoursSpent` and `trackedMinutes`, the UI surfaced **Hours invested** (`trackedMinutes` + manual hours) as a primary KPI card next to **Average completion** and placed tracked/manual hours inside the card progress footer—visually conflating time spent with learning completion.
  2. Future Stage 3 Learning Hub integration (courses, multiple roadmaps, YouTube, GitHub, LeetCode, practice, resources, revision, learning analytics) requires completion, mastery, and external platform activity to be cleanly separated from optional time tracking.

---

## 2. Files Inspected

- `backend/src/main/java/com/timeflow/controller/RoadmapController.java`
- `backend/src/main/java/com/timeflow/controller/TimeTrackingController.java`
- `backend/src/main/java/com/timeflow/controller/LearningController.java`
- `frontend/src/components/roadmap/RoadmapView.tsx`
- `frontend/src/components/learning/LearningView.tsx`
- `frontend/src/components/tasks/TasksView.tsx`
- `frontend/src/context/TimeFlowContext.tsx`
- `frontend/src/api.ts`

---

## 3. Files Changed

### Created
- `frontend/src/lib/timerSwitch.ts`
- `frontend/src/lib/timerSwitch.test.ts`
- `frontend/src/components/learning/LearningView.test.ts`
- `backend/src/test/java/com/timeflow/controller/Stage2BCCorrectiveTest.java`
- `TIMEFLOW_STAGE_2B_C_CORRECTIVE_IMPLEMENTATION_REPORT.md` (this report)

### Modified
- `backend/src/main/java/com/timeflow/controller/RoadmapController.java`
- `frontend/src/api.ts`
- `frontend/src/components/roadmap/RoadmapView.tsx`
- `frontend/src/context/TimeFlowContext.tsx`
- `frontend/src/components/learning/LearningView.tsx`

---

## 4. Database Changes

- **None.** No Flyway migration was required. Existing `roadmaps`, `roadmap_topics.order_index`, `active_timers`, `time_records`, and `learning_areas` columns/constraints already supported all corrective changes while preserving historical data.

---

## 5. Behavior Before and After

| Area | Before | After |
|---|---|---|
| **Multiple Roadmaps** | Creating a 2nd roadmap kept showing the 1st roadmap; no multi-roadmap switcher bar; switching mutated `monthlySelections`. | `RoadmapView` displays an **All your roadmaps (N)** switcher bar with topic counts and focus indicators, auto-selects newly created roadmaps, and allows switching freely without overwriting monthly focus unless explicitly set. |
| **Manual Topic Management** | Topics could be added/edited/deleted, but could not be reordered; `orderIndex` used `x.topics.size()`. | Added `PUT /api/roadmaps/{id}/topics/reorder` (`reorderRoadmapTopics`) + `orderIndex` support in `updateTopic`, **Move up / Move down** buttons in `RoadmapView`, safe `max(orderIndex) + 1` on create, and blocked-prerequisite UI enforcement. |
| **Learning ↔ Task Timer Switching** | `LearningView` disabled Start Timer when another timer ran; starting a Task timer while a Learning timer ran failed with `400 "A timer is already active"`. | `switchOrStartTimer(...)` in `TimeFlowContext` safely stops and persists the active timer (excluding paused time) before starting the new timer, handles stop/start failures without losing the active session or desyncing state, guards against concurrent clicks, and shows **Switch timer** / **Tracking now** in `LearningView`. |
| **Learning Progress vs. Hours** | Hours were presented as a primary KPI (**Hours invested**) alongside completion. | `computeLearningProgressSummary` and `LearningView` keep **Completion progress** (`progressPercentage`) strictly independent of hours, relabel time as **Optional study time** (`trackedMinutes` + optional manual hours), and preserve all historical `TimeRecord`s and `totalHoursSpent`. |

### Stage 3 Replacement / Expansion Notes (Documented for Future Learning Hub)
- `LearningView.tsx` currently models a single flat `LearningItem` (`progressPercentage` slider + manual status + notes) and basic `Roadmap` topic lists.
- In Stage 3 (Integrated Personal Learning Management System), the following will be replaced/expanded:
  - Replace the single percentage slider with multi-dimensional **completion, mastery, and revision** tracking.
  - Integrate external platform activity (YouTube, GitHub, LeetCode, practice logs, resources) and multi-roadmap curriculum views inside the unified Learning Hub, keeping optional study time decoupled from mastery/completion.

---

## 6. Tests Executed and Exact Results

1. **Full Backend Test Suite (`$env:TIMEFLOW_JWT_SECRET="..."; cd backend; mvn test`):**
   - **Passed:** `Tests run: 1073, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`)
   - Includes `Stage2BCCorrectiveTest` (multiple roadmaps, reordering, cross-user reorder rejection, paused Learning-to-Task sequential switching), `Phase2AReferenceValidationTest`, `Phase2BLearningIntegrationTest`, `InsightsAnalyticsTest`, `TimerMidnightRecordDateTest`, Flyway `V1`–`V19`, and all `Postgres*Test` suites.
2. **Frontend TypeScript Check (`cd frontend; npm run lint`):**
   - **Passed:** `tsc --noEmit` exited with code `0`.
3. **Frontend Unit Tests (`cd frontend; npm test`):**
   - **Passed:** `670` passed, `0` failed, `0` skipped across `17` suites (including `timerSwitch.test.ts` and `LearningView.test.ts`).
4. **Frontend Production Build (`cd frontend; npm run build`):**
   - **Passed:** `vite build` transformed `2357` modules in `6.38s` into `frontend/dist/`.

---

## 7. Known Limitations

- `RoadmapView` still scopes the topic list by `selectedMonth` when viewing a month (by design of the monthly roadmap view), while the **All your roadmaps** switcher now lets users switch to any roadmap and see its total topic count across months.
- If a user starts a timer in a *different* browser tab, `activeTimer` in the current tab won't know until `refreshTimer()` runs; if `api.startTimer` receives `"A timer is already active"`, `TimeFlowContext` automatically calls `refreshTimer()` so the user sees the active timer and can switch on retry.

---

## 8. Confirmation

No code was pushed to GitHub and no deployment was performed. Stopping after Stage 2B-C for your manual testing and approval before starting Stage 2C.
