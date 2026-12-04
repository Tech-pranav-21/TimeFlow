# TimeFlow — Daily Schedule Management Audit & Implementation Plan

**Mode:** Inspection & Architecture Planning Only (no code, migrations, or deployments modified)  
**Date:** 2026-12-05  
**Scope:** Evolving Timetable into a Daily Schedule Planner supporting Personal Activities (with per-occurrence status), Fixed Commitments, Breaks, and Free Periods while preserving Global Timer, Tasks, Learning, Roadmaps, and Android APK compatibility.

---

## 1. Current Timetable Architecture

- **Frontend Views & Modals:**
  - `TimetableView.tsx` (`frontend/src/components/timetable/TimetableView.tsx`): Top-level coordinator supporting `normal` vs `holiday` mode and four sub-views (`calendar`, `patterns`, `week`, `day`), plus `MonthRolloverModal` and `DateScheduleModal`. Integrates scheduled `Task`s (`timetableTasks.ts`) and Global Timer (`startTimer`) from Stage 2C.4.
  - `MonthlyCalendarView.tsx`: Month grid + Selected Day Agenda Panel merging `TimetableEntry` rows (or `HolidayScheduleEntry` rows on holiday overrides) with scheduled `Task`s.
  - `WeeklyPatternView.tsx`: Weekday (`0..6`) recurring template editor calling `POST /api/timetable/weekday-pattern`.
  - `DateScheduleModal.tsx`: Per-date override editor calling `POST /api/timetable/date-override` and `POST /api/timetable/date-override/reset`, displaying scheduled tasks and `AvailableTimeSlots`.
  - `AddActivityModal.tsx`: Global/Timetable modal supporting both `"month"` (recurring via `weekday-pattern` for `weekly` / `weekdays` / `daily`) and `"single"` (single date via `POST /api/timetable/entry`, with optional `taskId`, `learningAreaId`, `roadmapTopicId`).
- **Backend Controllers & Services:**
  - `TimetableController.java`: Manages `TimetableMonth`, `WeekdayPattern`/`PatternItem`, `TimetableEntry`, `HolidaySchedule`/`HolidayScheduleEntry`, `HolidayOverride`, and month rollover (`POST /api/timetable/rollover`). Enforces `ensureDateIsEditable(LocalDate)` (today is locked for structural edits/deletes) and `validateNoOverlaps` / `validateNoOverlapWithExisting`.
  - `AvailableSlotsService.java` + `AvailableSlotsCalculator.java`: Computes `occupiedSlots` (from `TimetableEntry` or `HolidayScheduleEntry`, plus non-pinned scheduled `Task`s) and `freeSlots` within the user's `Profile` day window (`dayStart`–`dayEnd`).
  - `InsightsController.java`: Computes `dashboard` `todaySchedule`, `currentActivity`, and `plannedTimeMinutes` (from `TimetableEntry` or `HolidayScheduleEntry`).

---

## 2. Existing Database Structure

Relevant Flyway tables (`V1__initial_timeflow_schema.sql`, `V6`, `V19`):
- `timetable_months (id, user_id, month, type, initial_setup_completed, updated_at)` — unique `(user_id, month, type)`.
- `weekday_patterns (id, timetable_month_id, day_of_week)` — unique `(timetable_month_id, day_of_week)`.
- `weekday_pattern_items (id, pattern_id, title, start_time, end_time, category_id, description)` — check `start_time < end_time`.
- `timetable_entries (id, timetable_month_id, entry_date, day_of_week, title, start_time, end_time, category_id, description, is_override, task_id, learning_area_id, roadmap_topic_id)` — unique `(timetable_month_id, entry_date, start_time, title)`, check `start_time < end_time`.
- `holiday_schedules (id, user_id, title, updated_at)` and `holiday_schedule_entries (id, schedule_id, title, start_time, end_time, category_id, description)`.
- `holiday_overrides (id, user_id, holiday_date, use_holiday_schedule, prompt_answered)`.
- `active_timers` & `time_records`: both hold `task_id`, `timetable_entry_id`, `learning_area_id`, `roadmap_topic_id` with `ON DELETE SET NULL`.

---

## 3. Existing Recurrence Implementation

- Recurrence is **materialized per month** inside `TimetableController`:
  1. `WeekdayPattern` + `PatternItem` stores the recurring template for each weekday (`0..6`) in a `TimetableMonth`.
  2. `POST /api/timetable/weekday-pattern` replaces `PatternItem`s for that `dayOfWeek`, **deletes all non-override `TimetableEntry` rows** (`!e.isOverride && e.dayOfWeek == day`), and inserts a materialized `TimetableEntry` row for every non-overridden date of that weekday in the month.
  3. `AddActivityModal` implements `weekly`, `weekdays` (Mon–Fri), and `daily` (Sun–Sat) by sequentially calling `POST /api/timetable/weekday-pattern` for each affected `dayOfWeek`.
  4. `POST /api/timetable/rollover` copies `WeekdayPattern`s from `fromMonth` to `toMonth` and materializes non-override `TimetableEntry` rows for `toMonth` (preserving existing `isOverride` dates).
- **Key Implication:** Every recurring occurrence **already has its own `TimetableEntry` row and `UUID id` per calendar date**, which is ideal for per-occurrence status tracking — **except** `POST /api/timetable/weekday-pattern` currently deletes and recreates `!isOverride` entries, which would wipe per-occurrence statuses unless handled carefully (see Section 8 & 11).

---

## 4. Existing Schedule and Timer Relationships

- `TimetableEntry` represents planned schedule blocks (`startTime`, `endTime`).
- `ActiveTimer` and `TimeRecord` optionally reference `timetable_entry_id` (`ON DELETE SET NULL`), `task_id`, `learning_area_id`, `roadmap_topic_id`.
- `TimetableView` and `DashboardView` allow starting the Global Timer from a normal `TimetableEntry` (`timetableEntryId`), while `HolidayScheduleEntry` rows are flagged `isHolidayEntry: true` and never passed as `timetableEntryId`.
- Changing a `TimetableEntry`'s planned schedule or status does **not** touch `ActiveTimer` or historical `TimeRecord` rows.

---

## 5. Missing Functionality

1. **Schedule Types:** `TimetableEntry`, `PatternItem`, and `HolidayScheduleEntry` have no `scheduleType` (`personal` | `fixed` | `break`). All entries look and behave identically.
2. **Per-Occurrence Status for Personal Activities:** `TimetableEntry` has no `status` (`pending` | `done` | `delayed` | `not_done`).
3. **Today-Date Status Updates:** `TimetableController.ensureDateIsEditable` blocks all mutations on today's date (`LocalDate.now(zone)`), so there is no endpoint allowing users to mark today's Personal Activity as `Done`, `Delayed`, or `Not Done` without breaking the planned-baseline lock.
4. **Visual Distinction & Inline Free Periods:**
   - Calendar, Week, Day, and `DateScheduleModal` do not visually distinguish **Personal Activity**, **Fixed Commitment**, **Break**, and **Free Time**.
   - Day view renders `freeSlots` in a separate right-hand panel, not inline as **Free Time** blocks between scheduled entries with one-click Task/Learning planning.
5. **Status Preservation Across Pattern Edits:** `POST /api/timetable/weekday-pattern` deletes and recreates non-override `TimetableEntry` rows without carrying over occurrence `status`.

---

## 6. Recommended Architecture

- **Reuse the existing `TimetableEntry` materialized-occurrence model** rather than inventing a separate `activity_occurrences` table:
  - Because `TimetableEntry` already creates one row per `(timetable_month_id, entry_date, start_time, title)`, storing `schedule_type` and `status` directly on `timetable_entries` keeps every query, FK (`time_records.timetable_entry_id`, `active_timers.timetable_entry_id`), overlap check, and `AvailableSlotsService` intact.
- **Schedule Types (`scheduleType`):**
  - `'personal'` (default for backward compatibility): Personal Activities; supports `status` (`pending` | `done` | `delayed` | `not_done`) and Global Timer tracking.
  - `'fixed'`: Fixed Commitments (College, Classes, Meetings, Appointments); occupies time in `AvailableSlotsService`; **no completion status** shown/required; timer optional or omitted (no timer required).
  - `'break'`: Explicit Breaks (Lunch break, Personal break); occupies time in `AvailableSlotsService` so tasks/learning aren't scheduled over lunch; **no completion status** and no timer.
  - **Free Time:** Not stored in DB; dynamically computed from `AvailableSlotsService` / `AvailableSlotsCalculator` gaps between scheduled blocks (Personal, Fixed, Break, and scheduled Tasks), displayed inline in Day view (and summary in `DateScheduleModal`) with **Plan Task** and **Schedule Learning** actions.
- **Schedule vs. Actual Time Separation:**
  - `PATCH /api/timetable/entry/{entryId}/status` updates **only** `TimetableEntry.status` (only allowed when `scheduleType == 'personal'`). It **never** creates a `TimeRecord`, **never** modifies `ActiveTimer`, **never** alters `startTime`/`endTime`/`plannedMinutes`, and **never** mutates `Task`/`LearningArea`/`RoadmapTopic` progress.

---

## 7. Database Changes

A **single minimal, backward-compatible Flyway migration (`V20__daily_schedule_types_and_status.sql`)** is genuinely required:

```sql
ALTER TABLE timetable_entries
    ADD COLUMN IF NOT EXISTS schedule_type VARCHAR(20) NOT NULL DEFAULT 'personal',
    ADD COLUMN IF NOT EXISTS status VARCHAR(20) NOT NULL DEFAULT 'pending',
    ADD COLUMN IF NOT EXISTS pattern_item_id UUID REFERENCES weekday_pattern_items(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS commitment_group_id UUID;

ALTER TABLE weekday_pattern_items
    ADD COLUMN IF NOT EXISTS schedule_type VARCHAR(20) NOT NULL DEFAULT 'personal',
    ADD COLUMN IF NOT EXISTS commitment_group_id UUID;

ALTER TABLE holiday_schedule_entries
    ADD COLUMN IF NOT EXISTS schedule_type VARCHAR(20) NOT NULL DEFAULT 'personal',
    ADD COLUMN IF NOT EXISTS commitment_group_id UUID;

CREATE TABLE IF NOT EXISTS holiday_entry_statuses (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    holiday_entry_id UUID NOT NULL REFERENCES holiday_schedule_entries(id) ON DELETE CASCADE,
    holiday_date DATE NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'pending',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, holiday_entry_id, holiday_date)
);

CREATE INDEX IF NOT EXISTS idx_holiday_entry_statuses_user_date
    ON holiday_entry_statuses(user_id, holiday_date);

CREATE INDEX IF NOT EXISTS idx_timetable_entries_commitment_group
    ON timetable_entries(commitment_group_id)
    WHERE commitment_group_id IS NOT NULL;
```

- **Why minimal & safe:** All existing `timetable_entries`, `weekday_pattern_items`, and `holiday_schedule_entries` rows default to `schedule_type = 'personal'` and `status = 'pending'`. `pattern_item_id` uses `ON DELETE SET NULL` so deleting a pattern item never deletes historical or overridden entries. `holiday_entry_statuses` stores per-date statuses for reusable holiday templates without mutating `holiday_schedule_entries`.

---

## 8. Backend Implementation Requirements

1. **Entity & Validation (`TimetableController.java`):**
   - Validate `scheduleType` in `Set.of("personal", "fixed", "break")` (default `"personal"`).
   - Validate `status` in `Set.of("pending", "done", "delayed", "not_done")` (default `"pending"`). For `fixed` or `break` entries, keep `status = "pending"` (or reject non-`pending` status updates with HTTP 400).
   - Include `scheduleType` and `status` in `TimetableController.entry(...)`, `timetable(...)` `weekdayPatterns`, and `holiday(...)`.
2. **New Status Endpoint (`PATCH /api/timetable/entry/{entryId}/status`):**
   - Look up `TimetableEntry` owned by `me(u).id` (`TimetableEntryRepository.findByIdAndTimetableMonthUserId`).
   - **Do NOT call `ensureDateIsEditable(e.date)`** so users can mark today's (and past/future) Personal Activities `done` / `delayed` / `not_done` without bypassing the today-lock on start/end times!
   - Reject status updates on `fixed` or `break` entries with HTTP 400 (`IllegalArgumentException`).
   - Never create or modify `TimeRecord` or `ActiveTimer`.
3. **Preserve Status & Links on Pattern/Rollover/Override:**
   - In `TimetableController.pattern(...)` (`POST /weekday-pattern`): before removing `!e.isOverride && e.dayOfWeek == day`, snapshot existing `(date, startTime, title) -> status` (and `taskId`, `learningAreaId`, `roadmapTopicId`), and restore them if the rebuilt occurrence matches `(date, startTime, title)`!
   - In `TimetableController.rollover(...)` (`POST /rollover`): copy `src.scheduleType` into `PatternItem` and materialized `TimetableEntry` rows.
   - In `TimetableController.override(...)` (`POST /date-override`): accept and persist `scheduleType` and `status` on each entry.
   - In `TimetableController.reset(...)` (`POST /date-override/reset`): copy `x.scheduleType` from `PatternItem`.
4. **`InsightsController.java`:**
   - Include `scheduleType` and `status` in `entry(...)` and `getScheduleForDate(...)` (`HolidayScheduleEntry` items include `scheduleType`).
   - Planned time (`getEffectivePlannedMinutes`) and `AvailableSlotsService` continue to include all scheduled blocks (`personal`, `fixed`, `break`).
5. **`DataController.java`:**
   - Include `scheduleType` on `weekdayPatterns[].items`, `timetableMonths[].entries`, and `holidaySchedule.entries`, and `status` on `timetableMonths[].entries`.

---

## 9. Frontend Implementation Requirements

1. **Types & API (`types.ts`, `api.ts`):**
   - Add `ScheduleType = 'personal' | 'fixed' | 'break'` and `ScheduleEntryStatus = 'pending' | 'done' | 'delayed' | 'not_done'`.
   - Add `scheduleType?: ScheduleType` to `TimetablePatternItem`, `TimetableEntry`, and `HolidaySchedule['entries'][number]`; add `status?: ScheduleEntryStatus` to `TimetableEntry`.
   - Add `api.updateTimetableEntryStatus(entryId: string, status: ScheduleEntryStatus)` calling `PATCH /api/timetable/entry/{entryId}/status`.
2. **Creation & Editing (`AddActivityModal.tsx`, `WeeklyPatternView.tsx`, `DateScheduleModal.tsx`):**
   - Add a **Schedule Type** selector (`Personal Activity`, `Fixed Commitment`, `Break`) in `AddActivityModal`, `WeeklyPatternView` (add & edit), `DateScheduleModal` (add & edit), and `TimetableView` Holiday schedule form.
   - When `scheduleType === 'fixed'` or `'break'`, hide or simplify optional Learning/Roadmap/Task linking if desired (or keep optional) and never show completion status controls.
   - Preserve `scheduleType` and `status` in `DateScheduleModal` `handleSaveEdit` / `handleDeleteEntry` and `WeeklyPatternView` edits.
3. **Visual Distinction & Status Controls (`TimetableView.tsx`, `MonthlyCalendarView.tsx`, `DateScheduleModal.tsx`):**
   - Distinct visual badges/accents for:
     - **Personal Activity** (brand/indigo accent + status pill: `Pending` / `Done` / `Delayed` / `Not Done`).
     - **Fixed Commitment** (slate/amber-lock or indigo-outline badge `Fixed`, no status buttons).
     - **Break** (teal/emerald-soft badge `Break`, no status buttons).
     - **Free Time** (dashed emerald/neutral gap block showing duration, e.g. `11:00 AM – 12:00 PM · Free Time (60m)`).
   - **One-Click Status Control** on Personal Activities (e.g., quick segmented/pill buttons or compact status dropdown: `Pending`, `Done`, `Delayed`, `Not Done`) in Day view, Week view, and `DateScheduleModal`, calling `PATCH /api/timetable/entry/{id}/status` (works on today's date!).
4. **Inline Free Periods & Planning (`TimetableView.tsx`, `DateScheduleModal.tsx`):**
   - In Day view, interleave `dayAvailableSlots.freeSlots` (computed by backend `AvailableSlotsService`) between scheduled items as **Free Time** cards with:
     - Duration badge (`60m free`).
     - **Plan task** button -> `openAddTaskModal({ initialDate, initialTime: slot.startTime })`.
     - **Schedule learning** button -> `openAddActivityModal({ initialDate, scheduleType: 'personal' ... })` (and prefill `startTime`/`endTime` if `AddActivityModal` accepts `initialStartTime`/`initialEndTime`).

---

## 10. API Changes Required

- **New endpoint:**
  - `PATCH /api/timetable/entry/{entryId}/status` — Request: `{ "status": "pending" | "done" | "delayed" | "not_done" }`. Response: updated `TimetableEntry` map.
- **Backward-compatible additions to existing payloads:**
  - `POST /api/timetable/entry`, `PUT /api/timetable/entry/{entryId}`, `POST /api/timetable/date-override`, `POST /api/timetable/weekday-pattern`, `POST /api/timetable/holiday`: accept optional `scheduleType` (defaults to `"personal"`) and `status` (defaults to `"pending"`).
  - `GET /api/timetable`, `GET /api/timetable/holiday`, `GET /api/dashboard`, `GET /api/data/export`: include `scheduleType` (and `status` on `TimetableEntry`).

---

## 11. Edge Cases and Risks

1. **Repeating personal activities:** Materialized per-date `TimetableEntry` rows already give each date its own `id` and independent `status`.
2. **Updating one occurrence without changing all:** `DateScheduleModal` (`POST /date-override`) or `PUT /entry/{entryId}` marks that date `isOverride = true`, leaving other dates untouched.
3. **Changing a recurring activity's schedule:** `POST /weekday-pattern` rebuilds `!isOverride` entries; preserving `(date, startTime, title) -> status` during rebuild prevents losing statuses on unchanged occurrences.
4. **Deleting one occurrence:** `DELETE /entry/{entryId}` or `DateScheduleModal` delete (`POST /date-override`) affects only that date.
5. **Overlapping schedule entries:** Existing `TimetableController.validateNoOverlaps` / `validateNoOverlapWithExisting` rejects overlapping `TimetableEntry` blocks across all schedule types.
6. **Free-time calculations & Fixed commitments containing free periods:** `AvailableSlotsService` merges all occupied blocks (`personal`, `fixed`, `break`, and non-pinned `Task`s); gaps between e.g. `10:00–11:00 College` and `12:00–13:00 College` automatically surface as `11:00–12:00 (60m)` in `freeSlots`.
7. **Breaks between activities:** Stored as `scheduleType = 'break'`, so they occupy that slot in `AvailableSlotsService` and render distinctly from `Free Time`.
8. **Tasks pinned to timetable entries:** Pinned entries (`taskId != null`) preserve their `taskId` across status updates and `DateScheduleModal` edits; `AvailableSlotsService` already avoids double-counting pinned tasks.
9. **Learning activities linked to roadmaps:** Preserved on `TimetableEntry` (`learningAreaId`, `roadmapTopicId`) and never auto-completed when `TimetableEntry.status` becomes `'done'`.
10. **Starting Global Timer from a planned activity:** `startTimer` uses `timetableEntryId` (or `taskId`/`learningAreaId`/`roadmapTopicId`). Marking an entry `done` or `delayed` never starts, stops, or alters `ActiveTimer` or `TimeRecord`.
11. **Changing schedule status while a timer is running:** `PATCH /entry/{id}/status` only updates `timetable_entries.status`; `ActiveTimer` continues running uninterrupted.
12. **Timezone & date handling:** Today's date uses `appTodayStr(appTimezone)` on frontend and `LocalDate.now(zone)` on backend. Status updates are permitted on today's date while structural edits remain locked.
13. **Desktop & mobile layout:** Status pills and Free Time action buttons must wrap cleanly (`flex-wrap`, `min-w-0`) with `min-h-11` (`44px`) touch targets on mobile (`360px`–`390px`).
14. **Export compatibility:** `DataController.export` adds `scheduleType` and `status` without removing or renaming existing fields.

---

## 12. Testing Strategy

- **Backend Unit & Integration Tests:**
  - `Stage2CDailyScheduleTest`: `PATCH /entry/{id}/status` on today/past/future dates; rejecting invalid status and rejecting status updates on `fixed`/`break` entries (400); verifying `TimeRecord` and `ActiveTimer` are untouched; ownership validation (cross-user 404); `POST /weekday-pattern` preserving matching occurrence statuses; `POST /rollover` preserving `scheduleType`; `AvailableSlotsService` returning free gaps between `fixed` and `break` blocks.
  - `PostgresMigrationTest` / `Postgres*`: verify `V20__daily_schedule_types_and_status.sql` applies cleanly and defaults existing rows.
- **Frontend Unit Tests:**
  - Extend `timetableTasks.test.ts` (or add `dailySchedule.test.ts`) to test interleaving `freeSlots` with `TimetableDayItem`s, `scheduleType` defaults, and status badge/filtering logic.
  - Run `tsc --noEmit`, `npm test`, and `vite build`.

---

## 13. Android Compatibility Considerations

- All UI changes are in the shared `frontend/` React codebase; **no native Android code changes** are required.
- A backend deployment + Flyway `V20` migration is required before the updated frontend uses `scheduleType` and `status`.
- If the Android APK bundles static `frontend/dist/` assets, a new APK build will be needed after implementation.
- Physical Android APK testing is currently unavailable and will need to be performed on-device later (verifying 360px–390px cards, 44px status buttons, and inline Free Time planning actions).

---

## 14. Implementation Phases (Recommended Order) & 16. Estimated Complexity

| Phase | Scope | Complexity |
| :--- | :--- | :--- |
| **Phase A — DB Migration & Backend** | `V20` migration, entity fields (`scheduleType`, `status`), `PATCH /entry/{id}/status`, pattern status preservation, rollover, `InsightsController`, `DataController`, backend tests | **Medium** |
| **Phase B — Frontend Types, API & Helpers** | `types.ts`, `api.ts`, `AddActivityModal` (`scheduleType` + `initialStartTime`/`initialEndTime`), pure Free-Time interleaving helpers + unit tests | **Low–Medium** |
| **Phase C — Timetable UI & Status Controls** | `WeeklyPatternView`, `DateScheduleModal`, `MonthlyCalendarView`, `TimetableView` (visual type badges, 1-click status updates, inline Free Time blocks with Plan Task / Schedule Learning) | **Medium–High** |
| **Phase D — Full Verification** | Full backend Maven + PostgreSQL suite, `tsc --noEmit`, frontend unit tests, production build, mobile viewport check | **Low** |

---

## 15. Files Likely to Require Modification

- **Database:** `backend/src/main/resources/db/migration/V20__daily_schedule_types_and_status.sql` *(new)*
- **Backend:** `TimetableEntry.java`, `PatternItem.java`, `HolidayScheduleEntry.java`, `HolidayEntryStatus.java` *(new)*, `HolidayEntryStatusRepository.java` *(new)*, `TimetableController.java`, `InsightsController.java`, `DataController.java`, plus new backend test class.
- **Frontend:** `types.ts`, `api.ts`, `TimeFlowContext.tsx` (optional `initialStartTime`/`initialEndTime` on `activityModalDraft`), `AddActivityModal.tsx`, `WeeklyPatternView.tsx`, `DateScheduleModal.tsx`, `MonthlyCalendarView.tsx`, `TimetableView.tsx`, `timetableTasks.ts` & `timetableTasks.test.ts`.

---

## 17. Architecture Clarifications

### Clarification 1: Fixed Commitments with Internal Free Periods
- **Problem:** A single continuous `TimetableEntry` (e.g., `College 09:00–17:00`) blocks the entire interval in `TimetableController.validateNoOverlapWithExisting` and `AvailableSlotsService`, making internal free periods (`11:00–12:00`, `14:00–15:00`) unavailable for planning Tasks or Learning sessions.
- **Decision — Segment Splitting (Non-Overlapping `fixed` Segments):**
  - Represent a Fixed Commitment that has internal free periods as contiguous non-overlapping `TimetableEntry` / `PatternItem` segments with `scheduleType = 'fixed'` (e.g., `09:00–11:00 College`, `12:00–14:00 College`, `15:00–17:00 College`).
  - Provide an optional **"Internal free periods"** builder in the Fixed Commitment creation/edit UI (`AddActivityModal`, `WeeklyPatternView`, `DateScheduleModal`) — and a **"Carve free period"** helper for existing `fixed` blocks — that splits the outer range around user-specified free-period cutouts before saving.
- **Why this fits the existing architecture:**
  - `AvailableSlotsService` and `AvailableSlotsCalculator` automatically expose `11:00–12:00` and `14:00–15:00` as `freeSlots` without any algorithm changes.
  - `InsightsController.getEffectivePlannedMinutes` accurately counts `6h` of planned commitment instead of `8h`.
  - Users can schedule both `Task`s (via `task.time`) and Learning `TimetableEntry` sessions inside `11:00–12:00` and `14:00–15:00` without triggering overlap errors.
  - Never automatically creates Tasks, Learning sessions, or `TimeRecord`s.
- **Database Implications:** None beyond `schedule_type` in `V20`.
- **Affected Files:** `frontend/src/lib/timetableTasks.ts` (pure `splitFixedCommitmentByFreePeriods` helper), `AddActivityModal.tsx`, `WeeklyPatternView.tsx`, `DateScheduleModal.tsx`.
- **Required Tests:**
  - Frontend unit tests for `splitFixedCommitmentByFreePeriods` (single cutout, multiple cutouts, boundary validation, invalid/overlapping cutouts).
  - Backend `AvailableSlotsService` test verifying `09:00–11:00`, `12:00–14:00`, `15:00–17:00` (`fixed`) yields `11:00–12:00` and `14:00–15:00` in `freeSlots`.

### Clarification 2: Holiday Schedule Occurrence Status
- **Problem:** `HolidaySchedule` (`holiday_schedules` -> `holiday_schedule_entries`) is a single reusable template per user. Storing `status` on `holiday_schedule_entries` would overwrite status across all holiday dates (e.g., Dec 10, Dec 15, Dec 20).
- **Decision — Per-Date Overlay Table (`holiday_entry_statuses`):**
  - Keep `HolidayScheduleEntry` as a pure reusable template (with `scheduleType`, no `status` column).
  - Add `holiday_entry_statuses (id, user_id, holiday_entry_id, holiday_date, status, updated_at)` with `UNIQUE(user_id, holiday_entry_id, holiday_date)` and `ON DELETE CASCADE` on `user_id` and `holiday_entry_id`.
  - Missing row = `'pending'`.
  - Add `PATCH /api/timetable/holiday-entry/{entryId}/status` accepting `{ "date": "YYYY-MM-DD", "status": "pending" | "done" | "delayed" | "not_done" }`:
    - Validates ownership (`holiday_entry.schedule.user.id == me(u).id`).
    - Rejects non-`'personal'` entries (`fixed`/`break`) with HTTP 400.
    - Permits updates on today's date (no `ensureDateIsEditable` block) and never creates `TimeRecord`s or touches `ActiveTimer`.
  - Add `GET /api/timetable/holiday-statuses?month=YYYY-MM` (and include `status` in `InsightsController.getScheduleForDate` for holiday dates and in `DataController.export`).
- **Database Implications:** New `holiday_entry_statuses` table + `idx_holiday_entry_statuses_user_date` index in `V20`.
- **Affected Files:** `V20__daily_schedule_types_and_status.sql`, `HolidayEntryStatus.java` *(new)*, `HolidayEntryStatusRepository.java` *(new)*, `TimetableController.java`, `InsightsController.java`, `DataController.java`, `api.ts`, `TimetableView.tsx`, `MonthlyCalendarView.tsx`, `DateScheduleModal.tsx`.
- **Required Tests:**
  - Backend tests verifying Dec 10 = `done`, Dec 15 = `delayed`, Dec 20 = `not_done` remain independent for the same `HolidayScheduleEntry`, reject `fixed`/`break` status updates (400), reject cross-user updates (404), and leave `TimeRecord`/`ActiveTimer` untouched.

### Clarification 3: Recurring Pattern Update Preservation
- **Problem:** `POST /api/timetable/weekday-pattern` currently clears `p.items` and deletes/recreates all `!e.isOverride && e.dayOfWeek == day` `TimetableEntry` rows. Matching only by `(date, startTime, title)` loses `status` and cross-module links (`taskId`, `learningAreaId`, `roadmapTopicId`) whenever the user edits a recurring activity's title or start time, whereas naive index matching would wrongly transfer status to an unrelated new activity.
- **Decision — Stable `pattern_item_id` Identity + In-Place `PatternItem` Updates:**
  - Add nullable `pattern_item_id UUID REFERENCES weekday_pattern_items(id) ON DELETE SET NULL` to `timetable_entries` (`V20`).
  - Frontend (`WeeklyPatternView.tsx`, `AddActivityModal.tsx`) sends existing `PatternItem.id` when editing an existing pattern item; newly created items omit `id`.
  - Backend (`TimetableController.pattern`):
    1. Updates existing `PatternItem`s in place by `id`, deletes only removed `PatternItem`s, and inserts new `PatternItem`s (instead of `p.items.clear()`).
    2. Before rebuilding `!e.isOverride && e.dayOfWeek == day` entries, snapshots each existing entry's `status`, `taskId`, `learningAreaId`, and `roadmapTopicId` keyed by `(date, patternItemId)` (and a fallback map keyed by `(date, startTime, title)` for legacy rows with `patternItemId == null`).
    3. When materializing the updated entries:
       - **Matched by `(date, patternItemId)`:** Preserves `taskId`, `learningAreaId`, `roadmapTopicId`, and preserves `status` if `scheduleType` remains `'personal'` (resets `status = 'pending'` if `scheduleType` changes to `'fixed'` or `'break'`).
       - **Unmatched (newly added `PatternItem`):** Starts fresh with `status = 'pending'` and no links — **never** transfers status from a deleted item.
       - **Overridden dates (`isOverride == true`):** Untouched.
- **Database Implications:** `timetable_entries.pattern_item_id` (`ON DELETE SET NULL`) in `V20`.
- **Affected Files:** `V20__daily_schedule_types_and_status.sql`, `TimetableEntry.java`, `TimetableController.java`, `WeeklyPatternView.tsx`, `AddActivityModal.tsx`.
- **Required Tests:**
  - Backend tests verifying:
    1. Editing a recurring `PatternItem`'s title, `startTime`, or `endTime` preserves per-date `status` and `taskId`/`learningAreaId`/`roadmapTopicId`.
    2. Changing `scheduleType` from `'personal'` to `'fixed'` resets `status` to `'pending'`.
    3. Deleting a `PatternItem` and adding a different `PatternItem` in the same slot does **not** transfer the old status to the new item.
    4. Changing `taskId` / unpinning on a specific occurrence (`isOverride = true`) is preserved across subsequent pattern updates.

---

## 18. Final Architectural Safeguards

### Safeguard 1: Fixed Commitment Grouping (`commitment_group_id`)
- **Design:** Add a lightweight nullable `commitment_group_id UUID` column to `timetable_entries`, `weekday_pattern_items`, and `holiday_schedule_entries` in `V20` (with a partial index `idx_timetable_entries_commitment_group` on `timetable_entries(commitment_group_id) WHERE commitment_group_id IS NOT NULL`).
- **Behavior:**
  - When a Fixed Commitment is split into multiple segments (e.g., `College 09:00–11:00`, `12:00–14:00`, `15:00–17:00`), all segments share the same `commitment_group_id`.
  - Users can manage the segments as one logical commitment (**Edit commitment** / **Delete commitment** / **Carve free period**) via `commitment_group_id`, without fragile title-matching heuristics.
  - Standalone single-block entries can leave `commitment_group_id = null`.
  - Pattern rollover (`POST /api/timetable/rollover`) copies `commitmentGroupId` from `PatternItem` to the new month's `PatternItem` and materialized `TimetableEntry` rows.

### Safeguard 2: Atomic Multi-Segment & Multi-Day Operations
- **Problem:** Sequential client-side loops (calling `POST /api/timetable/entry` per segment or `POST /api/timetable/weekday-pattern` per weekday) can commit earlier requests and fail on a later overlap, leaving partial segments or partial weekday patterns saved.
- **Transactional Solution (`TimetableController` `@Transactional`):**
  - **Single-date Fixed Commitments:** Add `POST /api/timetable/commitment-group`, `PUT /api/timetable/commitment-group/{groupId}`, and `DELETE /api/timetable/commitment-group/{groupId}?month=YYYY-MM` executing inside a single `@Transactional` method:
    - Validates `ensureDateIsEditable(date)`, ownership, `scheduleType`, non-overlap among incoming segments, and non-overlap against existing entries on that date (excluding the group's own existing segments on `PUT`), flushes deletes before inserts, and rolls back the entire operation if any segment fails.
  - **Recurring Patterns:** Add `POST /api/timetable/weekday-patterns/batch` (accepting `{ month, days: [...], addItems / patternItems }`) so `AddActivityModal` (`daily` / `weekdays` recurrence and multi-segment Fixed Commitments) updates all affected weekdays and rebuilds their `!isOverride` entries in **one atomic `@Transactional` request**.

### Safeguard 3: Export and Import / Backup Restoration Compatibility
- **Current State:** `DataController.java` provides `GET /api/data/export` (`exportVersion: 2`) and `POST /api/data/reset`; there is no `POST /api/data/import` endpoint in the current repository.
- **Export Updates (`DataController.export`):**
  - Add `scheduleType` and `commitmentGroupId` to `weekdayPatterns[].items`, `timetableMonths[].entries`, and `holidaySchedule.entries`.
  - Add `status` and `patternItemId` to `timetableMonths[].entries`.
  - Add top-level `holidayEntryStatuses: [{ id, holidayEntryId, holidayDate, status, updatedAt }]` scoped to `me(u).id`.
- **Import / Backup Restoration Contract (Backward & Forward Compatibility):**
  - **Older backups** lacking `scheduleType`, `status`, `patternItemId`, `commitmentGroupId`, or `holidayEntryStatuses` must default safely to `scheduleType = 'personal'`, `status = 'pending'`, `patternItemId = null`, `commitmentGroupId = null`, and `holidayEntryStatuses = []`.
  - **Restored `holiday_entry_statuses`:** Must remap `holidayEntryId` via `oldHolidayEntryId -> newHolidayEntryId` during import, bind `user_id` strictly to `me(u)` (never trusting a backup-supplied `userId`), validate `status` in `{'pending','done','delayed','not_done'}`, and preserve `(user_id, holiday_entry_id, holiday_date)` uniqueness.
  - **Restored `timetable_entries.pattern_item_id`:** Must remap via `oldPatternItemId -> newPatternItemId` (or `null` if absent).
- **Required Safeguard Tests:**
  - `TimetableController` `@Transactional` rollback test: multi-segment `commitment-group` create/update where segment 2 overlaps an existing entry rolls back segment 1 (0 segments persisted).
  - `TimetableController` batch weekday-pattern rollback test: `daily`/`weekdays` batch where one day overlaps rolls back all days.
  - `DataController.export` test verifying `holidayEntryStatuses`, `scheduleType`, `status`, `patternItemId`, and `commitmentGroupId` are exported, plus backward-compatible restoration mapping tests for both old (v2) and new backup payloads.


