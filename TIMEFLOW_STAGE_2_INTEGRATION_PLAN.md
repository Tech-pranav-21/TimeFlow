# TimeFlow — Stage 2: Cross-Module Integration Plan (Revised)

**Date:** 2026-12-04  
**Author:** Senior Software Architect  
**Status:** Revised Proposal for Architectural Review (No source code or migrations modified)  
**Baseline:** Post-Stage 1 (`V1`–`V18` migrations applied; Stage 1 core bug fixes complete)

---

## Executive Summary

TimeFlow's database schema (`V6__fk_constraints_for_soft_references.sql`) and backend controllers already contain several cross-module foreign keys (`tasks.roadmap_topic_id`, `tasks.learning_area_id`, `roadmaps.learning_area_id`, `time_records.task_id`, `time_records.timetable_entry_id`) that are **not exposed in the frontend UI** and **do not roll up progress or hours**. Meanwhile, other key connections—especially **Learning ↔ Tracking**, **Learning ↔ Timetable**, and **Tasks ↔ Timetable** schedule visibility—lack database references or UI workflows altogether.

This revised plan evaluates all nine cross-module connections (`A`–`I`), establishes strict data-ownership, reference-consistency, progress-ownership, prerequisite-validation, notification-deduplication, and analytics-reconciliation rules, and defines a 4-phase implementation sequence.

---

## 1. Existing Integration Inventory & Quality Assessment

| ID | Connection | Classification | What Already Works | What Is Missing or Unreliable |
|---|---|---|---|---|
| **A** | **Tasks ↔ Timetable** | **Partially integrated** | `AddTaskModal` fetches `GET /api/timetable/available-slots?date=`. `AvailableSlotsService` subtracts both `TimetableEntry`/`HolidayScheduleEntry` and scheduled `Task` blocks. `DateScheduleModal` and `TimetableView` (`openAddTaskModal(date)`) can open `AddTaskModal`. | • `TimetableView.tsx:688` Day View "Plan task" calls `setIsAddTaskOpen(true)` without passing `(date, slot.startTime)`.<br>• Scheduled tasks (`task.date`, `task.time`, `task.deadline`) do **not** appear inside Timetable's Month/Week/Day/Date views.<br>• `TimetableEntry` has no optional `taskId` link for explicit time-blocked pinning.<br>• No navigation from a scheduled task to its timetable day/slot or vice versa. |
| **B** | **Tasks ↔ Roadmap** | **Backend implemented, frontend missing** (link) / **Not implemented** (derived progress) | `tasks.roadmap_topic_id` (`FK -> roadmap_topics.id ON DELETE SET NULL`) exists in PostgreSQL (`V6`), and `TaskController` validates ownership via `OwnedReferences.requireOwned` and serializes `roadmapTopicId`. | • `AddTaskModal` and `TasksView` have no `roadmapTopicId` selector or display badge.<br>• `RoadmapView` cannot create a task from a topic or view linked tasks.<br>• Linked task completion counts are not surfaced on `RoadmapTopic`. |
| **C** | **Tasks ↔ Learning** | **Backend implemented, frontend missing** (link) / **Not implemented** (derived counts) | `tasks.learning_area_id` (`FK -> learning_areas.id ON DELETE SET NULL`) exists in PostgreSQL (`V6`), and `TaskController` validates ownership and serializes `learningAreaId`. `LearningArea` has `targetCompletionDate`; `Task` has `date` and `deadline`. | • Neither `LearningView` nor `AddTaskModal` exposes `learningAreaId`.<br>• Users cannot create study/assignment tasks directly from a learning item.<br>• Linked task counts are not surfaced on `LearningArea`. |
| **D** | **Learning ↔ Roadmap** | **Backend implemented, frontend missing** (link) / **Not implemented** (prerequisites & derived summary) | `roadmaps.learning_area_id` (`FK -> learning_areas.id ON DELETE SET NULL`) exists in PostgreSQL (`V6`), and `RoadmapController` validates ownership (`ownedArea`) and serializes `learningAreaId`. | • `RoadmapView` and `LearningView` do not expose `learningAreaId` in create/edit/list UIs.<br>• `RoadmapTopic` backend fields (`notes`, `estimatedHours`, `actualHoursSpent`, `progressPercentage`, `categoryId`) are unused in `RoadmapView`.<br>• Prerequisites (`prerequisiteTopicId`) are not implemented anywhere. |
| **E** | **Learning ↔ Timetable** | **Not implemented** | Both modules share user `Category` (`category_id`). | • `TimetableEntry`, `PatternItem`, and `HolidayScheduleEntry` have no `learningAreaId` or `roadmapTopicId` reference.<br>• Users cannot schedule a study session from `LearningView`.<br>• Clicking a study session in Timetable cannot open the linked learning item in `LearningView`. |
| **F** | **Learning ↔ Tracking** | **Not implemented** | `LearningArea.totalHoursSpent` exists as a manually editable number in `LearningController` and `LearningView`. | • `ActiveTimer` and `TimeRecord` have **no** `learningAreaId` (or `roadmapTopicId`) reference.<br>• Users cannot start a timer directly from `LearningView`.<br>• Tracked `TimeRecord` sessions are not aggregated as read-only tracked study time on `LearningArea` or `RoadmapTopic`. |
| **G** | **Tracking ↔ Analytics** | **Partially integrated** | `InsightsController` (`/api/analytics/{daily,weekly,monthly}`) aggregates `TimeRecord.actualMinutes` by `Category` and compares total actual vs. timetable planned minutes. | • `InsightsController.byCategory()` silently **drops uncategorized `TimeRecord`s** (`category == null`), causing category totals to be less than `actualMinutes`.<br>• `TrackingView` stopwatch start form lacks a category selector (defaults to `categories[0]`).<br>• Analytics lacks a mutually exclusive `timeBySource` breakdown (`learning`, `roadmap`, `task`, `timetable`, `general`).<br>• N+1 per-day queries in `InsightsController` (`weekly`, `monthly`, `calculateStreak`). |
| **H** | **Notifications ↔ All Modules** | **Partially integrated / Implemented but unreliable** (dedup & prefs) | `NotificationSchedulerService` evaluates `TASK`, `TIMETABLE`, `ROADMAP`, `DAILY`, and `CUSTOM` with DB unique constraint `(user_id, dedup_key)`. `NotificationCenter` routes `referenceType` to tabs and pre-fills `pendingTrackingDraft` on `start_now`. | • **Hybrid duplication:** Client `notificationGenerator.ts` (`smart:...`) and backend `NotificationSchedulerService` evaluate the same `TASK`, `TIMETABLE`, and `ROADMAP` items with different dedup keys, producing duplicate alerts.<br>• **No backend `LEARNING` reminders:** `NotificationSchedulerService` does not evaluate `LearningArea` (`targetCompletionDate`).<br>• **Tab-level navigation only:** Clicking a notification opens the module tab without focusing/highlighting `referenceId`.<br>• Push notification URLs are hardcoded to `"/dashboard"`.<br>• Legacy notification columns in `user_settings` are still submitted by `SettingsView.tsx`, while `notification_preferences` drives the scheduler and 14 extra toggles live in `localStorage`. |
| **I** | **Dashboard ↔ All Modules** | **Partially integrated** | `InsightsController.dashboard()` aggregates `Task`, `TimeRecord`, `TimetableEntry`/`HolidaySchedule`, `HolidayOverride`, `DesignatedHolidayDate`, and `Roadmap`. Stage 1 fixed `todayRecords` hourly chart, `Focus Score`, and `HH:mm` block durations. | • `DashboardView.tsx` ignores `timeSpentByCategory`, `weeklyProductivity`, `monthlyProductivity`, `roadmapProgress`, and `consistency` (`currentStreak`, `productiveDaysThisWeek`) already returned by `GET /api/dashboard`.<br>• **Learning module is absent** from `GET /api/dashboard` and `DashboardView.tsx`.<br>• No item-level deep-link navigation from Dashboard cards to Tasks/Timetable/Roadmap/Learning. |

---

## 2. Core Architectural Rules (Stage 2 Invariants)

### 2.1 Task and Timetable Data Ownership & Synchronization
- **Single Source of Truth:** `Task.date` and `Task.time` remain the authoritative source of truth for scheduled tasks.
- **No Duplicate Schedule Records:** Scheduled tasks (`task.date` + `task.time`) must render directly in Timetable views (`TimetableView` Month/Week/Day and `DateScheduleModal`) from `Task` data—**without** automatically creating a duplicate `TimetableEntry` row whenever a task is created or given a time.
- **Exact Meaning of a Pinned `TimetableEntry` (`TimetableEntry.taskId != null`):**
  - A pinned `TimetableEntry` represents an **explicitly reserved work session / time-block** in the Timetable linked to that `Task` (not a synchronized mirror of `Task.date`/`Task.time`).
  - `TimetableEntry.taskId` (`UUID REFERENCES tasks(id) ON DELETE SET NULL`) is only populated when a user explicitly pins/creates a dedicated Timetable work block for a task.
- **Edit & Deletion Behavior:**
  - Updating `Task.title`, `Task.date`, or `Task.time` updates the `Task` directly and **does not** silently rewrite or move any pinned `TimetableEntry` work session.
  - Deleting a `Task` triggers `ON DELETE SET NULL` on `timetable_entries.task_id`, preserving the historical `TimetableEntry` work session.
  - Deleting a `TimetableEntry` removes only that timetable block and leaves the `Task` intact.
- **Preventing Duplicate Display & Double-Counting:**
  - **UI Agenda Display:** On any given date `d`, Timetable views render all `TimetableEntry` blocks for `d` (including any pinned `TimetableEntry` with `taskId`), and render unpinned scheduled `Task` items (`task.date == d && task.time != null`) whose `task.id` is **not** already represented by a `TimetableEntry.taskId` on that same date `d`. Thus, a task is never shown twice on the same day. (If a pinned `TimetableEntry` is on a different date than `task.date`, `task.date` shows the task's scheduled time and `entry.date` shows the work session.)
  - **Deadline-Only Tasks (`task.time == null && task.deadline != null`):** Displayed in a dedicated **"Deadlines"** badge/section on `task.date` inside Timetable Day/Week/Date views without inventing a `startTime`/`endTime` time-block and without occupying a time slot in `AvailableSlotsService`.
  - **Slot Calculation (`AvailableSlotsService`):** `AvailableSlotsService.availableSlots(user, date)` collects `Set<UUID> pinnedTaskIds` from `TimetableEntry` rows on `date` where `entry.taskId != null`, and skips any `Task` in `taskBlocks(user, date)` whose `id` is in `pinnedTaskIds` so free slots are never double-counted.

### 2.2 Timetable & Tracking Reference Consistency
- **Supported Cross-Module References:**
  - `ActiveTimer` & `TimeRecord`: `taskId`, `timetableEntryId`, `learningAreaId`, `roadmapTopicId`
  - `TimetableEntry`: `taskId`, `learningAreaId`, `roadmapTopicId`
  - All FKs use `ON DELETE SET NULL` in PostgreSQL.
- **Ownership Validation:** Every non-null reference supplied to `POST /api/timer/start`, `POST /api/time-records`, `POST /api/timetable/entry`, or `PUT /api/timetable/entry/{id}` must be validated via `OwnedReferences.requireOwned(..., user.id)`.
- **Consistency & Inheritance Rules (Preventing Contradictory Relationships):**
  1. **Task-linked records/entries (`taskId != null`):**
     - Load the owned `Task`.
     - If `learningAreaId` is omitted, inherit `task.learningAreaId`. If `learningAreaId` is explicitly supplied and `task.learningAreaId != null` and `!learningAreaId.equals(task.learningAreaId)`, **reject with `400 Bad Request`** (`IllegalArgumentException`).
     - If `roadmapTopicId` is omitted, inherit `task.roadmapTopicId`. If `roadmapTopicId` is explicitly supplied and `task.roadmapTopicId != null` and `!roadmapTopicId.equals(task.roadmapTopicId)`, **reject with `400 Bad Request`**.
  2. **Roadmap-topic-linked records/entries (`roadmapTopicId != null`):**
     - Load the owned `RoadmapTopic`.
     - If `topic.roadmap.learningAreaId != null`: inherit `learningAreaId` if omitted, or **reject with `400 Bad Request`** if an explicit `learningAreaId` differs from `topic.roadmap.learningAreaId`.
  3. **Timetable-entry-linked tracking (`timetableEntryId != null` on `ActiveTimer` / `TimeRecord`):**
     - Load the owned `TimetableEntry`.
     - Inherit `entry.taskId`, `entry.learningAreaId`, and `entry.roadmapTopicId` when omitted; **reject with `400 Bad Request`** if any explicitly provided reference contradicts a non-null reference already stored on `entry`.
- **Historical Preservation:** Because all FKs use `ON DELETE SET NULL`, deleting a `Task`, `TimetableEntry`, `LearningArea`, or `RoadmapTopic` never deletes or corrupts historical `TimeRecord`s (`title`, `actualMinutes`, `startTime`, `endTime`, `category`).
- **Manual vs. Tracked Learning Hours:**
  - `LearningArea.totalHoursSpent` remains intact as the user's manually entered/baseline hours field and is **never overwritten** by time-tracking operations.
  - Derived tracked study time is exposed separately as read-only `trackedMinutes` (computed from **distinct `TimeRecord.id`s** linked via any of: (a) directly `TimeRecord.learningAreaId = area.id`, (b) `TimeRecord.roadmapTopicId` belonging to a `Roadmap` with `roadmap.learningAreaId = area.id`, or (c) legacy `TimeRecord.taskId` whose `Task` has `task.learningAreaId = area.id` or `task.roadmapTopicId` in a roadmap for `area.id` — never counting the same `TimeRecord` twice).

---

### 2.3 Progress Ownership
Every module maintains a strict boundary between **user-owned manual progress** and **backend-derived read-only progress**:

| Metric | Owner / Source of Truth | Editable? | Calculation / Rule |
|---|---|---|---|
| **Manual Learning Progress** | `LearningArea.progressPercentage` (0–100) & `LearningArea.status` (`active`, `paused`, `completed`) | Yes (user slider / modal) | User-controlled. **Never silently overwritten** by task completion or time tracking. |
| **Manual Roadmap Topic Progress** | `RoadmapTopic.status` (`pending`, `completed`) & `RoadmapTopic.progressPercentage` (0–100) | Yes (user toggle / edit) | User-controlled. **Never silently overwritten** by linked task completion. |
| **Manual Learning Hours** | `LearningArea.totalHoursSpent` | Yes (user input) | Preserved as-is for backward compatibility / manual baseline. |
| **Linked Task Completion Progress** | Derived from `tasks` (`roadmap_topic_id` or `learning_area_id`) | **No (read-only)** | Exposed as `linkedTaskCount`, `completedTaskCount`, and `taskProgressPercentage` (`Math.round(completedTaskCount * 100.0 / linkedTaskCount)`, or `null` when `linkedTaskCount == 0`). For `LearningArea`, aggregate **distinct `Task.id`s** matching either `tasks.learning_area_id = area.id` **or** `tasks.roadmap_topic_id IN (topics of roadmaps where roadmaps.learning_area_id = area.id)` so a task linked through both paths is counted **only once**. |
| **Tracked Learning / Topic Time** | Derived from `time_records` | **No (read-only)** | Exposed as `trackedMinutes` (sum of `actualMinutes` for distinct `TimeRecord`s linked to that `LearningArea` or `RoadmapTopic`). |
| **Learning Derived Overall Progress** | Derived summary on `LearningArea` | **No (read-only)** | Exposed optionally as `linkedRoadmapProgressPercentage` (completed topics / total topics across roadmaps where `roadmap.learningAreaId = area.id`, or `null` if no linked roadmap topics) alongside `taskProgressPercentage` and `trackedMinutes`. |

---

### 2.4 Roadmap Prerequisites
- **Initial Model:** Retain one optional prerequisite per topic via `roadmap_topics.prerequisite_topic_id UUID REFERENCES roadmap_topics(id) ON DELETE SET NULL`.
- **Backend Validation Rules (`POST /api/roadmaps/{id}/topics` & `PUT /api/roadmaps/topics/{id}`):**
  1. **Same-user & same-roadmap ownership:** Load `prerequisiteTopic` and verify `prerequisiteTopic.roadmap.id.equals(topic.roadmap.id)` and `prerequisiteTopic.roadmap.user.id.equals(me(u).id)`. Reject cross-user or cross-roadmap IDs.
  2. **Self-reference rejection:** Reject `prerequisiteTopicId.equals(topic.id)` with `400 Bad Request` (`"A topic cannot depend on itself"`).
  3. **Circular dependency detection:** Traverse `current = prerequisiteTopic.prerequisiteTopicId` with a `Set<UUID> visited` (bounded by roadmap topic count). If `topic.id` is reached or a cycle is encountered, reject with `400 Bad Request` (`"Circular prerequisite dependency detected"`).
  4. **Deletion behavior:** `ON DELETE SET NULL` ensures deleting a prerequisite topic cleanly unblocks dependent topics rather than failing or cascading deletes.
- **Blocked-Topic UI Behavior (`RoadmapView.tsx`) & Response Payload:**
  - `RoadmapController.topic(RoadmapTopic t)` returns `prerequisiteTopicId`, `prerequisiteTitle`, and **`prerequisiteStatus`** (`"pending"` / `"completed"` / `null`) directly in the topic DTO (resolved in-memory from `t.roadmap.topics`), avoiding unnecessary per-topic API requests.
  - If `topic.prerequisiteTopicId != null` and `topic.prerequisiteStatus !== 'completed'`, render a `"Blocked by: <Prerequisite Title>"` badge.
  - Disable the one-click completion checkbox/button with an accessible tooltip (`"Complete '<Prerequisite Title>' first"`) while still allowing the user to edit `title`, `notes`, `estimatedHours`, or clear/change `prerequisiteTopicId`.

---

### 2.5 Notification Architecture
- **Backend as Single Source of Truth for Scheduled Reminders:**
  - `NotificationSchedulerService` is the authoritative generator for all scheduled reminders: `TASK` (due, deadline, overdue), `TIMETABLE` (starting soon), `ROADMAP` (due soon, overdue), `LEARNING` (target completion date approaching/overdue — new in Stage 2), `DAILY` (digest), and `CUSTOM` (`CustomReminder`).
- **Consistent Event & Deduplication Keys (`uq_notifications_user_dedup` on `(user_id, dedup_key)`):**
  - `TASK_DUE:<taskId>:<date>:<time>`
  - `TASK_DEADLINE:<taskId>:<date>:<deadline>`
  - `TASK_OVERDUE:<taskId>:<date>`
  - `TIMETABLE_ENTRY:<entryId>:<date>:<startTime>`
  - `ROADMAP_DUE_SOON:<topicId>:<month>`
  - `ROADMAP_OVERDUE:<topicId>:<month>`
  - `LEARNING_DUE:<areaId>:<targetCompletionDate>`
  - `LEARNING_OVERDUE:<areaId>:<targetCompletionDate>`
  - `DAILY_DIGEST:<userId>:<date>`
  - `CUSTOM_REMINDER:<reminderId>:<occurrenceEpochMs>`
- **Eliminating Duplicate Client-Generated Reminders:**
  - Remove scheduled reminder duplication from `notificationGenerator.ts`: client-side generation must **not** emit `TASK`, `TIMETABLE`, `ROADMAP`, or `LEARNING` reminders that duplicate backend-evaluated events.
  - **What genuinely remains client-side:** Only ephemeral, in-session UI alerts that cannot be evaluated by a background 60s server cron without noise—specifically:
    1. **Live Active Timer (`TRACKING`) nudges** when the currently running stopwatch exceeds `plannedMinutes` in the active browser session.
    2. **Session-only UI hints** (if any), filtered against `serverNotifications` by `(referenceType, referenceId, category)` so no duplicate alert is ever shown.
- **Preference Source of Truth & Compatibility Strategy (`user_settings` vs. `notification_preferences` vs. `localStorage`):**
  - `notification_preferences` (PostgreSQL) is the **single backend source of truth** for reminder & delivery settings (`taskReminders`, `deadlineReminders`, `overdueReminders`, `timetableReminders`, `roadmapReminders`, `learningReminders` [new in `V19`], `dailyDigestEnabled`, `dailyDigestTime`, `customRemindersEnabled`, `reminderLeadTimeMinutes`, `inAppEnabled`, `emailEnabled`, `pushEnabled`, `timezone`).
  - **Safe Migration for Existing Users (`V19`):** `ALTER TABLE notification_preferences ADD COLUMN IF NOT EXISTS learning_reminders BOOLEAN NOT NULL DEFAULT TRUE;` preserves all existing `notification_preferences` rows, gives `learning_reminders` a safe `TRUE` default, and never resets any existing user preference.
  - **Frontend & Legacy Compatibility:** `SettingsView.tsx` loads and saves notification settings exclusively through `GET/PUT /api/notifications/preferences` (`NotificationSettingsSection`) and stops submitting legacy notification booleans to `PUT /api/settings`. Existing `user_settings` legacy notification columns remain untouched in PostgreSQL during Stage 2 (no destructive drops or silent resets).
  - `localStorage` in `NotificationSettingsSection` is restricted strictly to client-device presentation preferences (sound, vibration, browser-only snooze interval, quiet-hours client display) and never overrides backend scheduler eligibility.

---

### 2.6 Analytics Source Attribution
- **Mutually Exclusive Classification Rule (`timeBySource`):**
  Every `TimeRecord` contributes its `actualMinutes` **exactly once** to `timeBySource`, evaluated in strict precedence order:
  1. **`learning`** — `record.learningAreaId != null` (directly set or inherited from task/roadmap/timetable at creation; or legacy fallback where `record.taskId` links to a `Task` with `learningAreaId != null`)
  2. **`roadmap`** — else if `record.roadmapTopicId != null` (or legacy fallback via `Task.roadmapTopicId != null`)
  3. **`task`** — else if `record.taskId != null`
  4. **`timetable`** — else if `record.timetableEntryId != null`
  5. **`general`** — else (unlinked stopwatch or manual time record)
- **Strict Reconciliation Invariants (Daily, Weekly, Monthly):**
  - **Source reconciliation:** `learning + roadmap + task + timetable + general == totalActualMinutes`.
  - **Category reconciliation:** `InsightsController.byCategory()` / `categoryMinutes()` includes an `"Uncategorized"` bucket (color `#64748b`) whenever `TimeRecord.category == null` and `actualMinutes > 0`, ensuring `sum(categoryDistribution.minutes) == totalActualMinutes`.

---

## 3. Database & API Investigation Summary

### 3.1 Relationships Already Implemented
- `tasks.category_id -> categories.id` (`ON DELETE SET NULL`)
- `tasks.roadmap_topic_id -> roadmap_topics.id` (`ON DELETE SET NULL`, V6)
- `tasks.learning_area_id -> learning_areas.id` (`ON DELETE SET NULL`, V6)
- `roadmaps.learning_area_id -> learning_areas.id` (`ON DELETE SET NULL`, V6)
- `roadmap_topics.category_id -> categories.id` (`ON DELETE SET NULL`)
- `learning_areas.category_id -> categories.id` (`ON DELETE SET NULL`)
- `time_records.task_id -> tasks.id` (`ON DELETE SET NULL`, V6)
- `time_records.timetable_entry_id -> timetable_entries.id` (`ON DELETE SET NULL`, V6)
- `active_timers.task_id -> tasks.id` (`ON DELETE SET NULL`, V6)
- `active_timers.timetable_entry_id -> timetable_entries.id` (`ON DELETE SET NULL`, V6)

### 3.2 Proposed Database Migration (`V19__cross_module_integration_links.sql`)
1. **`active_timers` & `time_records`:**
   - `learning_area_id UUID REFERENCES learning_areas(id) ON DELETE SET NULL`
   - `roadmap_topic_id UUID REFERENCES roadmap_topics(id) ON DELETE SET NULL`
2. **`timetable_entries`:**
   - `task_id UUID REFERENCES tasks(id) ON DELETE SET NULL`
   - `learning_area_id UUID REFERENCES learning_areas(id) ON DELETE SET NULL`
   - `roadmap_topic_id UUID REFERENCES roadmap_topics(id) ON DELETE SET NULL`
3. **`roadmap_topics`:**
   - `prerequisite_topic_id UUID REFERENCES roadmap_topics(id) ON DELETE SET NULL`
4. **`notification_preferences`:**
   - `learning_reminders BOOLEAN NOT NULL DEFAULT TRUE`
5. **Justified Indexes (based on actual query patterns):**
   - `idx_time_records_user_learning ON time_records(user_id, learning_area_id) WHERE learning_area_id IS NOT NULL` (Learning tracked-time queries)
   - `idx_time_records_user_roadmap_topic ON time_records(user_id, roadmap_topic_id) WHERE roadmap_topic_id IS NOT NULL` (Roadmap topic tracked-time queries)
   - `idx_timetable_entries_task_id ON timetable_entries(task_id) WHERE task_id IS NOT NULL` (AvailableSlotsService / Timetable pinned-task lookups)
   - `idx_tasks_roadmap_topic_id ON tasks(roadmap_topic_id) WHERE roadmap_topic_id IS NOT NULL` (Roadmap topic linked-task aggregation)
   - `idx_tasks_learning_area_id ON tasks(learning_area_id) WHERE learning_area_id IS NOT NULL` (Learning area linked-task aggregation)
   - `idx_roadmaps_learning_area_id ON roadmaps(learning_area_id) WHERE learning_area_id IS NOT NULL` (Learning-linked roadmap lookups)
   - *Omitted intentionally:* `active_timers.learning_area_id` / `active_timers.roadmap_topic_id` (`active_timers` has at most 1 row per user via unique `user_id`), `timetable_entries.learning_area_id` / `timetable_entries.roadmap_topic_id` (queried via `timetable_month_id`), and `roadmap_topics.prerequisite_topic_id` (loaded in-memory via `roadmap_id`).

*(Every new FK uses `ON DELETE SET NULL` and every write path enforces `OwnedReferences.requireOwned` against `me(u).id`.)*

---

### 3.3 Required Backend & API Changes

1. **`TimeTrackingController`:**
   - Accept optional `learningAreaId` and `roadmapTopicId` on `POST /api/timer/start` and `POST /api/time-records`.
   - Enforce ownership + consistency/inheritance rules (Section 2.2) across `taskId`, `timetableEntryId`, `learningAreaId`, and `roadmapTopicId`.
   - Copy `learningAreaId` and `roadmapTopicId` from `ActiveTimer` to `TimeRecord` in `POST /api/timer/stop`.
   - Include `learningAreaId` and `roadmapTopicId` in `ActiveTimer` and `TimeRecord` responses.

2. **`LearningController`:**
   - Compute and return read-only `trackedMinutes`, `linkedTaskCount`, `completedTaskCount`, `taskProgressPercentage` (using distinct `Task.id`s across `tasks.learning_area_id` and `tasks.roadmap_topic_id` belonging to roadmaps linked to that `LearningArea`), `linkedRoadmapCount`, and `linkedRoadmapProgressPercentage` in `GET /api/learning` (while keeping `totalHoursSpent` and `progressPercentage` manual).

3. **`RoadmapController`:**
   - Accept `notes`, `estimatedHours`, `categoryId`, `progressPercentage`, and `prerequisiteTopicId` on `POST /api/roadmaps/{id}/topics` and `PUT /api/roadmaps/topics/{id}`.
   - Enforce same-user, same-roadmap, non-self, acyclic validation on `prerequisiteTopicId` (Section 2.4).
   - Return read-only `linkedTaskCount`, `completedTaskCount`, `taskProgressPercentage`, `trackedMinutes`, `prerequisiteTopicId`, `prerequisiteTitle`, and `prerequisiteStatus` in `topic()` serialization.

4. **`TaskController`:**
   - Support optional `?learningAreaId=` and `?roadmapTopicId=` filters on `GET /api/tasks` and include lightweight linked titles (`learningAreaTitle`, `roadmapTopicTitle`) so `TasksView` renders context badges without N+1 calls.

5. **`TimetableController` & `AvailableSlotsService`:**
   - Accept optional `taskId`, `learningAreaId`, and `roadmapTopicId` on `POST /api/timetable/entry` and `PUT /api/timetable/entry/{id}` with `OwnedReferences` + inheritance/conflict-rejection (`400 Bad Request`) validation (Section 2.2).
   - Deduplicate `taskBlocks` against `timetableEntries` with `entry.taskId != null` in `AvailableSlotsService` (Section 2.1).

6. **`InsightsController` (`/api/dashboard` & `/api/analytics/*`):**
   - Fix `byCategory()` to include `"Uncategorized"` when `r.category == null`.
   - Add mutually exclusive `timeBySource` (`learning`, `roadmap`, `task`, `timetable`, `general`) to `/api/analytics/{daily,weekly,monthly}` (Section 2.6).
   - Add `learningSummary` (`activeCount`, `completedCount`, `trackedMinutesToday`, `topActiveAreas`) to `GET /api/dashboard`.
   - Batch per-day queries in `weekly()`, `monthly()`, and `calculateStreak()` to eliminate N+1 queries.

7. **`NotificationSchedulerService` & `NotificationController`:**
   - Add `evaluateLearning(...)` using `LEARNING_DUE` / `LEARNING_OVERDUE` dedup keys and `NotificationPreference.learningReminders`.
   - Use module-aware deep-link URLs (`/?tab=...&id=...`) in push payloads instead of hardcoded `"/dashboard"`.

---

### 3.4 Required Frontend Changes

1. **Navigation & Deep-Linking (`TimeFlowContext.tsx`, `types.ts`):**
   - Add `navigateToItem(tab, itemId?)` and `focusedEntity` state so any module and `NotificationCenter` can open and highlight a specific item.
   - Extend `pendingTrackingDraft` with `learningAreaId?: string` and `roadmapTopicId?: string`.

2. **Tasks ↔ Timetable (`TimetableView.tsx`, `DateScheduleModal.tsx`, `TasksView.tsx`, `AddTaskModal.tsx`):**
   - Fix `TimetableView.tsx:688` to call `openAddTaskModal(getSelectedDayDateStr(), slot.startTime)`.
   - Render unpinned scheduled `Task` items (`task.date` + `task.time`) directly in Timetable Day/Week/Month views and `DateScheduleModal` without creating duplicate `TimetableEntry` rows, and render deadline-only tasks (`task.time == null && task.deadline != null`) in a dedicated **"Deadlines"** section without inventing a time-block. Allow clicking to jump to `TasksView`.

3. **Tasks ↔ Roadmap & Learning (`AddTaskModal.tsx`, `TasksView.tsx`, `RoadmapView.tsx`, `LearningView.tsx`):**
   - Add optional `learningAreaId` and `roadmapTopicId` selectors in `AddTaskModal` (plus prefill support from `LearningView` / `RoadmapView`).
   - Show clickable Learning/Roadmap badges on task cards in `TasksView`.
   - Add **"Create Task"** and read-only task-progress counters (`X/Y tasks`) on `RoadmapTopic` and `LearningItem`.

4. **Learning ↔ Roadmap (`LearningView.tsx`, `RoadmapView.tsx`, `api.ts`):**
   - Fix `api.ts` `getLearningItems()` mapping to preserve `categoryId`, `goal`, and `paused` status.
   - Expose `learningAreaId`, topic `notes`/`estimatedHours`/`progressPercentage`, and `prerequisiteTopicId` in `RoadmapView`, using `prerequisiteStatus` for blocked-topic UI indicators (Section 2.4).
   - Show read-only `trackedMinutes` alongside manual `totalHoursSpent` in `LearningView`.

5. **Learning & Roadmap ↔ Timetable & Tracking (`LearningView.tsx`, `RoadmapView.tsx`, `AddActivityModal.tsx`, `TrackingView.tsx`):**
   - Add **"Start Timer"** in `LearningView` and **"Schedule Study"** in both `LearningView` and `RoadmapView` (per `RoadmapTopic`).
   - Accept and preserve optional `learningAreaId`, `roadmapTopicId`, `taskId`, and `categoryId` in `AddActivityModal` and `TrackingView` (plus Category selector and `stopNotes` input in `TrackingView`).

6. **Tracking ↔ Analytics (`AnalyticsView.tsx`, `api.ts`):**
   - Render `"Uncategorized"` in category charts and add a **"Time by Activity Source"** (`timeBySource`) card/chart.

7. **Notifications & Dashboard (`NotificationCenter.tsx`, `notificationGenerator.ts`, `SettingsView.tsx`, `DashboardView.tsx`):**
   - Remove duplicate client-side `TASK`/`TIMETABLE`/`ROADMAP`/`LEARNING` generation from `notificationGenerator.ts` (keep only active-timer `TRACKING` nudges, filtered against `serverNotifications`).
   - Stop submitting legacy notification flags in `SettingsView.tsx` (`PUT /api/settings`).
   - Surface `consistency.currentStreak`, `roadmapProgress`, `timeSpentByCategory`, and `learningSummary` in `DashboardView.tsx`.

---

## 4. Files Likely to Require Changes

### Backend
- `backend/src/main/resources/db/migration/V19__cross_module_integration_links.sql` *(new)*
- `backend/src/main/java/com/timeflow/entity/ActiveTimer.java`
- `backend/src/main/java/com/timeflow/entity/TimeRecord.java`
- `backend/src/main/java/com/timeflow/entity/TimetableEntry.java`
- `backend/src/main/java/com/timeflow/entity/RoadmapTopic.java`
- `backend/src/main/java/com/timeflow/entity/NotificationPreference.java`
- `backend/src/main/java/com/timeflow/repository/TimeRecordRepository.java`
- `backend/src/main/java/com/timeflow/repository/TaskRepository.java`
- `backend/src/main/java/com/timeflow/repository/RoadmapRepository.java`
- `backend/src/main/java/com/timeflow/controller/TimeTrackingController.java`
- `backend/src/main/java/com/timeflow/controller/LearningController.java`
- `backend/src/main/java/com/timeflow/controller/RoadmapController.java`
- `backend/src/main/java/com/timeflow/controller/TaskController.java`
- `backend/src/main/java/com/timeflow/controller/TimetableController.java`
- `backend/src/main/java/com/timeflow/controller/NotificationController.java`
- `backend/src/main/java/com/timeflow/timetable/AvailableSlotsService.java`
- `backend/src/main/java/com/timeflow/controller/InsightsController.java`
- `backend/src/main/java/com/timeflow/notification/NotificationSchedulerService.java`

### Frontend
- `frontend/src/types.ts`
- `frontend/src/api.ts`
- `frontend/src/context/TimeFlowContext.tsx`
- `frontend/src/components/modals/AddTaskModal.tsx`
- `frontend/src/components/modals/AddActivityModal.tsx`
- `frontend/src/components/tasks/TasksView.tsx`
- `frontend/src/components/timetable/TimetableView.tsx`
- `frontend/src/components/timetable/DateScheduleModal.tsx`
- `frontend/src/components/learning/LearningView.tsx`
- `frontend/src/components/roadmap/RoadmapView.tsx`
- `frontend/src/components/tracking/TrackingView.tsx`
- `frontend/src/components/analytics/AnalyticsView.tsx`
- `frontend/src/components/dashboard/DashboardView.tsx`
- `frontend/src/components/notifications/NotificationCenter.tsx`
- `frontend/src/components/settings/SettingsView.tsx`
- `frontend/src/lib/notifications/notificationGenerator.ts`

---

## 5. User Workflows & Expected Behavior

1. **Learning → Timetable → Tracking → Analytics:**
   - User schedules a study block from `LearningView` (`AddActivityModal` pre-filled with `learningAreaId` + `categoryId`).
   - Starting a timer from `LearningView` or that `TimetableEntry` sets `learningAreaId` on `ActiveTimer`, which persists onto `TimeRecord` on stop.
   - `LearningView` shows `trackedMinutes` alongside manual `totalHoursSpent`; `AnalyticsView` reconciles `timeBySource` and `categoryDistribution` (including `"Uncategorized"`) to `totalActualMinutes`.
2. **Learning → Roadmap → Tasks → Progress:**
   - User links a Roadmap to a Learning item, optionally sets `prerequisiteTopicId` on topics, and creates tasks from topics or learning items.
   - Completing tasks updates derived `completedTaskCount` / `taskProgressPercentage` without overwriting manual `progressPercentage` or `status`.
   - Incomplete prerequisites visually block dependent topic completion in `RoadmapView`.
3. **Tasks ↔ Timetable:**
   - Day View free-slot "Plan task" pre-fills both `date` and `slot.startTime`.
   - Scheduled tasks (`Task.date` + `Task.time`) appear in Timetable views directly from `Task` data; pinned `TimetableEntry` rows with `taskId` are never double-counted in `AvailableSlotsService`.
4. **Notifications → Exact Item:**
   - Backend `NotificationSchedulerService` is the sole generator of scheduled `TASK`, `TIMETABLE`, `ROADMAP`, `LEARNING`, `DAILY`, and `CUSTOM` alerts. Clicking any notification opens and focuses the target item.

---

## 6. Integration Risks & Mitigations

| Risk | Mitigation |
|---|---|
| **Double-counting occupied time in `AvailableSlotsService`** when a `TimetableEntry` has `taskId` | Skip `Task` blocks whose `id` is referenced by a `TimetableEntry.taskId` on that date. |
| **Contradictory references on `ActiveTimer` / `TimeRecord`** | Validate inheritance and reject conflicting explicit IDs with `400 Bad Request` (Section 2.2). |
| **Circular or cross-roadmap prerequisites on `RoadmapTopic`** | Enforce same-roadmap ownership, non-self ID, and visited-set cycle check in `RoadmapController`. |
| **Silently overwriting manual progress or manual learning hours** | Keep `progressPercentage` and `totalHoursSpent` user-owned; expose derived task progress and `trackedMinutes` as separate read-only fields. |
| **Cross-user IDOR via new foreign keys** | Validate every `taskId`, `timetableEntryId`, `learningAreaId`, `roadmapTopicId`, and `prerequisiteTopicId` via `OwnedReferences.requireOwned(..., user.id)`. |
| **Analytics totals mismatch** | Include `"Uncategorized"` in category distribution and enforce mutually exclusive `timeBySource` precedence so both equal `totalActualMinutes`. |
| **Client/Server notification duplication** | Restrict `notificationGenerator.ts` to ephemeral in-session `TRACKING` timer nudges, filtered against `serverNotifications`. |
| **Flyway migration count assertions in tests** | Update `PostgresDemoManagementTest` expected migration count when `V19` is added and verify `V1`–`V19` on PostgreSQL. |

---

## 7. Testing Strategy

1. **Backend Unit & Controller Tests:**
   - `OwnershipValidationTest` / `TimeTrackingController` / `TimetableController`: verify cross-user IDOR rejection (`404`/`400`) and contradictory-reference rejection (`400`) for `taskId`, `timetableEntryId`, `learningAreaId`, and `roadmapTopicId` (including `RoadmapTopic` study scheduling).
   - `AvailableSlotsServiceTest`: verify `TimetableEntry` with `taskId` is not double-counted against `Task` blocks, and deadline-only tasks do not occupy time slots.
   - `LearningControllerTest`: verify distinct-ID task aggregation across `tasks.learning_area_id` and `tasks.roadmap_topic_id` without double-counting, and read-only `trackedMinutes` alongside preserved `totalHoursSpent`.
   - `RoadmapControllerTest`: verify `prerequisiteTopicId` self-reference, cross-roadmap, and cycle (`A -> B -> A`) rejection, plus `prerequisiteStatus` in topic responses.
   - `InsightsAnalyticsTest`: verify `"Uncategorized"` bucket and mutually exclusive `timeBySource` both reconcile exactly to `totalActualMinutes`.
   - `NotificationSchedulerServiceTest`: verify `LEARNING_DUE` / `LEARNING_OVERDUE` dedup keys, idempotent scheduler runs, and preserved `notification_preferences` defaults on `V19`.
2. **PostgreSQL + Flyway Integration Tests:**
   - Run full `mvn test` with `TIMEFLOW_JWT_SECRET` set to validate `V19`, `ON DELETE SET NULL` behavior, and all `Postgres*Test` suites.
3. **Frontend Unit & Build Verification:**
   - Unit tests for `notificationGenerator.ts` (no duplicate scheduled alerts), `assembleAnalytics` (`Uncategorized` + `timeBySource`), and `LearningItem` mapping in `api.ts`.
   - `npm run lint` (`tsc --noEmit`), `npm test`, and `npm run build` (`vite build`).

---

## 8. Recommended Implementation Order

Execute Stage 2 in **4 sequential, independently testable phases**:

1. **Phase 2A — Database & Core Reference Plumbing** *(Prerequisite for 2B–2D)*
   - Add `V19__cross_module_integration_links.sql` (`ActiveTimer`, `TimeRecord`, `TimetableEntry`, `RoadmapTopic.prerequisite_topic_id`, `NotificationPreference.learning_reminders`, indexes).
   - Implement `OwnedReferences` + consistency/inheritance validation in `TimeTrackingController`, `TimetableController`, and `RoadmapController` (including prerequisite cycle detection).
   - Update `InsightsController` (`Uncategorized` bucket, mutually exclusive `timeBySource`, N+1 query batching).

2. **Phase 2B — Learning ↔ Tracking ↔ Timetable ↔ Analytics** *(Depends on 2A)*
   - Preserve `categoryId`, `goal`, `paused` in `api.ts` `LearningItem` mapping.
   - Expose read-only `trackedMinutes` on `LearningController` (keeping `totalHoursSpent` manual) and add *"Start Timer"* / *"Schedule Study"* in `LearningView`.
   - Add `learningAreaId` / `taskId` support to `AddActivityModal`, Category selector + `stopNotes` in `TrackingView`, and `timeBySource` + `"Uncategorized"` display in `AnalyticsView`.

3. **Phase 2C — Tasks ↔ Timetable ↔ Roadmap ↔ Learning** *(Depends on 2A; integrates with 2B)*
   - Fix `TimetableView.tsx:688` Day View slot prefill; render scheduled `Task`s in Timetable views directly from `Task` data; deduplicate pinned `TimetableEntry.taskId` in `AvailableSlotsService`.
   - Expose `learningAreaId` & `roadmapTopicId` in `AddTaskModal` and `TasksView` badges.
   - Expose `learningAreaId`, topic `notes`/`estimatedHours`/`progressPercentage`, `prerequisiteTopicId` (with blocked-topic UI), *"Create Task"*, and read-only task-completion counters in `RoadmapView` & `LearningView`.

4. **Phase 2D — Dashboard & Notifications Integration** *(Depends on 2A–2C)*
   - Add `learningSummary` to `/api/dashboard` and surface `consistency.currentStreak`, `roadmapProgress`, `timeSpentByCategory`, and `learningSummary` in `DashboardView.tsx`.
   - Add `evaluateLearning` to `NotificationSchedulerService`, restrict `notificationGenerator.ts` to ephemeral `TRACKING` nudges, stop submitting legacy notification flags in `SettingsView.tsx`, and wire `navigateToItem(tab, id)` deep-linking.

---

## 9. Change Summary (Plan Revision)

1. **Task & Timetable Ownership & Synchronization (Section 2.1):** Clarified `Task.date`/`Task.time` as source of truth, pinned `TimetableEntry.taskId` as an independent work session (not auto-mutated when `Task` changes), duplicate-display suppression on the same date, deadline-only task rendering without invented time slots, and `AvailableSlotsService` deduplication.
2. **Timetable & Tracking Reference Consistency (Section 2.2):** Extended inheritance + `400 Bad Request` conflict-rejection rules across both `TimetableEntry` and `ActiveTimer`/`TimeRecord` (`taskId`, `timetableEntryId`, `learningAreaId`, `roadmapTopicId`), `ON DELETE SET NULL` preservation, and read-only `trackedMinutes` separate from manual `LearningArea.totalHoursSpent`.
3. **Progress Ownership & Learning Task Aggregation (Section 2.3):** Separated user-editable manual progress from read-only derived metrics, and defined distinct-ID `LearningArea` task aggregation across both `tasks.learning_area_id` and linked roadmap topics.
4. **Roadmap Prerequisites & Response DTO (Section 2.4):** Specified same-user/same-roadmap ownership, self-reference rejection, cycle detection, `ON DELETE SET NULL` deletion, `prerequisiteStatus` alongside `prerequisiteTopicId`/`prerequisiteTitle` in topic responses, and blocked-topic UI behavior.
5. **Roadmap Topic Study Scheduling (Section 3.4):** Enabled *"Schedule Study"* from both `LearningArea` and `RoadmapTopic`, preserving and validating `learningAreaId`, `roadmapTopicId`, and `categoryId` in `AddActivityModal` and `TimetableController`.
6. **Notification Architecture & Preference Compatibility (Section 2.5):** Designated `NotificationSchedulerService` as sole source of truth for scheduled reminders, standardized `dedupKey` formats, restricted `notificationGenerator.ts` to ephemeral `TRACKING` alerts, and defined a non-destructive `V19` migration (`learning_reminders` default `TRUE`) preserving all existing `notification_preferences` and leaving legacy `user_settings` columns untouched.
7. **Analytics Source Attribution (Section 2.6):** Defined a mutually exclusive `learning > roadmap > task > timetable > general` precedence rule for `timeBySource` and `"Uncategorized"` category handling so both totals reconcile exactly to `totalActualMinutes`.
