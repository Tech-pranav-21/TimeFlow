# TimeFlow — Complete Application Functionality Audit

**Audit Date:** 2026-12-04  
**Auditor:** Senior Software Architect  
**Scope:** Full-stack source-code inspection (Frontend React/TypeScript, Backend Spring Boot/Java, PostgreSQL/Flyway Schema, Security, Background Schedulers, Admin Portal)

---

## Executive Summary

TimeFlow is a full-stack personal productivity and time-management platform built with a **React 19 / TypeScript / Vite / Tailwind CSS** frontend and a **Spring Boot / Java / PostgreSQL (Flyway)** backend. The application features two isolated surfaces:
1. **User Productivity Workspace** (`/`) — Dashboard, Timetable (Calendar, Weekly Patterns, Week, Day, Holiday), Tasks, Actual Time Tracking (Stopwatch + Manual Log), Monthly Roadmap, Learning Tracker, Analytics, Profile, Settings, Smart Notifications, Custom Reminders, and Feedback/Support.
2. **Admin Portal** (`/admin/*`) — Isolated authentication, Dashboard, User Management (ban/unban/disable/enable/delete/activity), Demo Session Management, Platform Activity, Feedback Management, Audit Logs, System Health, Analytics, and Demo Settings.

Overall, the **core backend architecture, security boundaries, data isolation, and database schema (V1–V16)** are well-engineered. However, the audit uncovered **several concrete bugs, broken or mismatched frontend-backend contracts, missing cross-module integrations, duplicated settings stores, and UI-only placeholders** that impact user experience and data integrity.

---

## 1. Complete Application Module Inventory

| # | Module | Frontend Location | Backend Controller(s) / Service(s) | Route / Entry Point |
|---|---|---|---|---|
| 1 | **Authentication & Registration** | `AuthPage.tsx`, `PasswordResetModal.tsx`, `AuthContext.tsx` | `AuthController`, `OtpService`, `PasswordResetService`, `DemoController`, `DemoDataSeeder` | `/` (unauthenticated) |
| 2 | **Shell, Navigation & Quick Add** | `App.tsx`, `Navbar.tsx`, `Sidebar.tsx`, `MobileBottomNav.tsx`, `navigation.ts` | N/A (shell state in `TimeFlowContext.tsx`) | `/` (authenticated) |
| 3 | **Dashboard** | `DashboardView.tsx`, `MonthRolloverModal.tsx`, `HolidayPromptModal.tsx` | `InsightsController` (`GET /api/dashboard`) | Tab: `dashboard` |
| 4 | **Timetable & Calendar** | `TimetableView.tsx`, `MonthlyCalendarView.tsx`, `WeeklyPatternView.tsx`, `DateScheduleModal.tsx`, `AddActivityModal.tsx` | `TimetableController`, `AvailableSlotsService`, `AvailableSlotsCalculator` | Tab: `timetable` |
| 5 | **Tasks** | `TasksView.tsx`, `AddTaskModal.tsx` | `TaskController`, `AvailableSlotsService` | Tab: `tasks` |
| 6 | **Actual Time / Tracking** | `TrackingView.tsx`, `TimeFlowContext.tsx`, `timerState.ts` | `TimeTrackingController` | Tab: `tracking` |
| 7 | **Roadmap** | `RoadmapView.tsx` | `RoadmapController` | Tab: `roadmap` |
| 8 | **Learning** | `LearningView.tsx` | `LearningController` | Tab: `learning` |
| 9 | **Analytics** | `AnalyticsView.tsx`, `api.ts` (`assembleAnalytics`) | `InsightsController`, `AnalyticsCalculator` | Tab: `analytics` |
| 10 | **Profile** | `ProfileView.tsx` | `ProfileController` (`/api/profile`) | Tab: `profile` |
| 11 | **Settings & Categories** | `SettingsView.tsx`, `NotificationSettingsSection.tsx`, `CategoriesModal.tsx` | `ProfileController` (`/api/settings`), `CategoryController`, `DataController`, `NotificationController` | Tab: `settings` |
| 12 | **Notifications & Custom Reminders** | `NotificationCenter.tsx`, `CustomRemindersModal.tsx`, `lib/notifications/*`, `pushNotifications.ts` | `NotificationController`, `NotificationService`, `NotificationSchedulerService`, `NotificationDeliveryService`, `PushNotificationService`, `InternalSchedulerController` | Navbar Bell / Settings |
| 13 | **Messaging / Feedback & Support** | `FeedbackModal.tsx` | `FeedbackController`, `FeedbackService` | Navbar icon / AuthPage link |
| 14 | **Public Demo & Personal Mode** | `AuthPage.tsx`, `Navbar.tsx`, `Sidebar.tsx`, `useDemoTimeLabel.ts` | `DemoController`, `DemoDataSeeder`, `DemoSessionPolicy`, `DemoSessionCleanupService`, `JwtAuthenticationFilter` | "Try Demo" button |
| 15 | **Admin Portal** | `admin/AdminApp.tsx`, `AdminDashboardPage.tsx`, `AdminUsersPage.tsx`, `AdminUserActivityPage.tsx`, `AdminDemosPage.tsx`, `AdminAuditLogsPage.tsx`, `AdminFeedbackPage.tsx`, `AdminSettingsPage.tsx`, `AdminSystemHealthPage.tsx`, `AdminAnalyticsPage.tsx`, `AdminActivityPage.tsx` | `AdminAuthController`, `AdminDashboardController`, `AdminUserController`, `AdminUserActivityController`, `AdminDemoController`, `AdminAuditLogController`, `AdminFeedbackController`, `AdminSettingsController`, `AdminSystemHealthController`, `AdminPlatformActivityController` | `/admin`, `/admin/*` |
| 16 | **404 / Routing** | `main.tsx` (`RootRouter`), `NotFoundPage.tsx`, `appRoute.ts` | `ApiExceptionHandler` | Any unmapped path |

---

## 2. Detailed Functionality List for Every Module

### 2.1 Authentication & Registration
- **Features:** Sign In (email or username + password), Create Account (direct or 6-digit OTP verification depending on `REGISTRATION_OTP_ENABLED`), Password Reset (3-step OTP flow: email → 6-digit OTP → new password, or `?resetToken=...` URL deep link), Public "Try Demo" session creation, Opt-in Quick Demo Login (`alex@example.com` when `VITE_ENABLE_DEMO_LOGIN=true`), Public Contact/Feedback modal, Admin Login link (`/admin/login`).
- **Validations:** Frontend checks email format (`includes('@')`), non-blank username, password length ≥ 8 (≤ 128 on reset), matching confirm password. Backend validates `@Email`, `@NotBlank`, `@Size(min=8, max=128)`, rate limits by IP (`login`, `signup`, `demo-start`, `password-reset-verify`, `username-check`), and rejects disabled/banned accounts.
- **Loading / Empty / Error States:** Full-page splash spinner during boot `getMe()`, button loading spinners, inline `Alert` banners for errors, `demoExpiredMessage`, `sessionExpiredMessage`, and unverified-email prompt.
- **Incomplete / Unused:** `GET /api/auth/check-username` and `api.checkUsername()` exist on backend and frontend API client, but `AuthPage.tsx` never calls them for live username availability feedback.

### 2.2 Sidebar, Navbar, Mobile Bottom Navigation & Quick Add
- **Desktop Sidebar (`Sidebar.tsx`):** Sticky left sidebar with Workspace group (`Dashboard`, `Timetable`, `Tasks`, `Actual Time`, `Roadmap`, `Learning`, `Analytics`) and Account group (`Profile`, `Settings`), active demo badge with countdown, user avatar/name/position button (navigates to Profile), and Sign Out button.
- **Top Navbar (`Navbar.tsx`):** Mobile menu hamburger, mobile brand button, **non-functional global search input** (`searchVal` state is never read or wired to any search), Demo Mode badge, live Active Timer pill (elapsed time, Pause/Resume, Stop), Notification Bell with unread badge (caps at `9+`), Quick Add Task (`+`) button, Quick Add Schedule (`Calendar`) button, Feedback & Support (`MessageSquare`) button, and User Profile button.
- **Mobile Bottom Nav (`MobileBottomNav.tsx`):** Fixed bottom bar with 4 primary tabs (`Dashboard`, `Tasks`, `Timetable`, `Tracking` with live timer indicator dot) + `More` button that opens the `MobileDrawer` containing all 9 nav items.
- **Dead Code / Bugs:**
  - `Navbar.tsx` has a search input (`placeholder="Search anything..."`) that does nothing.
  - `Navbar.tsx` imports `Tags` and destructures `setIsCategoriesModalOpen` without using either.
  - `Navbar.tsx` line 43 falls back display name to `'dark'` instead of `'Account'`.

### 2.3 Dashboard (`DashboardView.tsx`)
- **Features:** Time-of-day greeting, 4 KPI cards (Tasks Today, Planned Time, Actual Time, Focus Score), Holiday Mode banner, Current Focus card (shows active timetable block based on current time, progress bar, "Start tracking" & "View details" buttons), Today's Schedule list (with per-item Play button to start timer), Today's Tasks list (checkbox toggle complete/pending, priority badge, estimated duration, Play button), Productivity Overview bar chart (Recharts Planned vs Actual across 6 3-hour buckets), and auto-triggered `MonthRolloverModal` / `HolidayPromptModal`.
- **Bugs & Placeholders:**
  - **Fake Focus Score fallback:** Line 247 computes `Math.round(data.completionPercentage * 0.5 + data.plannedVsActualRatio * 0.5) || 75`. When both metrics are `0`, it displays `75%` ("Good progress") instead of `0%`.
  - **Hardcoded name fallback:** Line 251 falls back to `'Pranav'` if `profile.fullName` and `user.username` are empty.
  - **Synthetic hourly chart distribution:** `chartData` (lines 168–213) does not plot actual `TimeRecord` timestamps; it distributes total `actualTimeMinutes` proportionally across planned buckets (or evenly across all 6 buckets if no schedule exists).
  - **Broken duration calculation:** Line 526 uses `(parseInt(item.endTime) - parseInt(item.startTime)) * 60 || 30`, ignoring minutes (e.g., `09:30`–`10:00` displays `60m` instead of `30m`).
  - **Unused backend fields:** `InsightsController.dashboard()` computes and returns `timeSpentByCategory`, `weeklyProductivity`, `monthlyProductivity`, `roadmapProgress`, and `consistency` (streak, productiveDaysThisWeek), **none of which are rendered** in `DashboardView.tsx`.

### 2.4 Timetable & Calendar (`TimetableView.tsx`, `MonthlyCalendarView.tsx`, `WeeklyPatternView.tsx`, `DateScheduleModal.tsx`, `AddActivityModal.tsx`)
- **Features:**
  - **Modes:** Normal Monthly Timetable vs. Independent Holiday Timetable.
  - **4 Views:** Month (Calendar grid + Selected Day Agenda panel), Patterns (Weekly recurring template per weekday Mon–Sun), Week (7-day column view), Day (Selected weekday schedule + Available Free Slots).
  - **Business Rules:** Today's timetable is locked (`ensureDateIsEditable` in `TimetableController` rejects edits/deletes for `LocalDate.now(zone)`), while tomorrow and future dates are editable. Overlap validation prevents overlapping blocks in patterns, date overrides, holiday schedules, and single entries.
  - **Month Rollover & Holiday Overrides:** `POST /api/timetable/rollover` copies weekday patterns (`continued`) or creates a blank month (`new`). `DateScheduleModal` supports per-date overrides, resetting an override back to the weekday pattern, and toggling a date's holiday override.
- **Bugs & Gaps:**
  - **Past dates in Week/Day/Patterns:** Backend `ensureDateIsEditable` only blocks `date.equals(LocalDate.now(zone))`, **not past dates** (`date.isBefore(LocalDate.now(zone))`), even though the UI states "Past dates remain historical records" and `DateScheduleModal` disables editing for `isPastDate`. Furthermore, `WeeklyPatternView` regenerates all non-overridden entries for the entire month—including past dates and today!
  - **Day View "Plan task" button:** `TimetableView.tsx` line 688 calls `setIsAddTaskOpen(true)` without passing the selected date or slot start time, even though `openAddTaskModal(date, time)` exists.
  - **Holiday Schedule editing:** Supports add and delete, but no inline edit for existing holiday entries.

### 2.5 Tasks (`TasksView.tsx`, `AddTaskModal.tsx`)
- **Features:** Create tasks (`AddTaskModal` with title, description, date, scheduled time, clickable free timetable slot chips from `/api/timetable/available-slots`, category, priority, estimated minutes, deadline), toggle status (`pending` ↔ `completed`), delete task with confirmation, start timer from task, filter by category/priority/search, sort by date/priority/estimated time.
- **Critical Bug:**
  - **Mismatched Filter Tabs (`TasksView.tsx` lines 115–116 & 187–190):** The tab labels read `Pending (${pendingCount})` and `In Progress (${inProgressCount})`, but their `value`s are `'today'` and `'upcoming'` and the filter logic filters by `t.date === todayStr` and `t.date > todayStr` instead of `t.status === 'pending'` and `t.status === 'in_progress'`.
- **Missing Features:**
  - **No Edit Task UI:** `PUT /api/tasks/{id}` exists on the backend and `api.updateTask()` exists in `api.ts`, but there is **no Edit Task modal or inline edit** anywhere in the frontend.
  - **No `in_progress` status toggle:** Users can only toggle `pending` ↔ `completed` in the UI (`in_progress` cannot be set from the UI).
  - **Missing Roadmap/Learning links:** `Task` supports `roadmapTopicId` and `learningAreaId` in the DB and `TaskController`, but `AddTaskModal` has no fields to link a task to a roadmap topic or learning area.

### 2.6 Actual Time / Tracking (`TrackingView.tsx`, `TimeFlowContext.tsx`)
- **Features:** Server-persisted `ActiveTimer` (single active timer per user, survives refresh), client-side pause/resume state persisted in `localStorage` (`timerState.ts`), live navbar timer pill, manual past-session logging (`POST /api/time-records`), Today's Summary cards (total tracked, sessions completed, most productive session), Recent Sessions list (top 10) with delete.
- **Bugs & Gaps:**
  - **Hero Stopwatch Start Form lacks Category & Planned Minutes:** When starting a timer directly from `TrackingView.tsx` (lines 384–399), there is no category selector or planned duration input—it silently uses `categories[0]?.id` and `45` minutes.
  - **Stop Notes input missing in UI:** `stopNotes` state exists in `TrackingView.tsx` (line 54) and is passed to `stopTimer(stopNotes)`, **but there is no `<Input>` rendered in the UI for `stopNotes`**! Users can never enter reflection notes when stopping a timer.
  - **Pause state is client-only:** Pausing/resuming is stored only in `localStorage` (`timerState.ts`). On backend `POST /api/timer/stop`, `actualMinutes` is computed strictly as `Duration.between(t.startTime, Instant.now()).toMinutes()`, **completely ignoring client-side pause duration**!
  - **Truncated history:** `records.slice(0, 10)` only shows 10 records with no pagination or "Show all".

### 2.7 Roadmap (`RoadmapView.tsx`)
- **Features:** Month selector & timeline scroller, monthly roadmap selection (`MonthlyRoadmapSelection`), create/delete roadmap, add/inline-edit/toggle-complete/delete `RoadmapTopic`, filter topics (`all`, `incomplete`, `completed`), month-end rollover (`POST /api/roadmaps/rollover-month` moves incomplete topics to next month without duplicates), "What have I completed?" / "What remains?" summary cards.
- **Missing Features / Unused Backend Fields:**
  - Backend `Roadmap` supports `learningAreaId` and `RoadmapTopic` supports `notes`, `estimatedHours`, `actualHoursSpent`, `progressPercentage` (0–100), and `categoryId`. None of these fields are exposed in `RoadmapView.tsx` (topics are strictly binary `pending`/`completed` in the UI, displaying hardcoded `0/1` and `0%` or `1/1` and `100%`).
  - No `Update Roadmap` UI (only create and delete), despite `PUT /api/roadmaps/{id}` existing.

### 2.8 Learning (`LearningView.tsx`)
- **Features:** Create/edit/delete learning goals (`course`, `certification`, `project`, `skill`, `book`), filter by status (`all`, `in_progress`, `completed`), filter by type, search by title/notes, interactive progress slider (0–100% in steps of 5), quick Complete/Reopen button, inline `totalHoursSpent` number input (saves on blur), summary stats (active count, completed count, total hours invested, average completion).
- **Gaps & Mismatches:**
  - `api.ts` maps `LearningArea.status` (`'active' | 'completed' | 'paused'`) to `'in_progress' | 'completed'`, hiding the `'paused'` status and dropping `categoryId` and `goal`.
  - No integration with `TimeRecord` (hours spent are manually typed rather than summed from tracked sessions) or `Roadmap` (`roadmaps.learningAreaId`).

### 2.9 Analytics (`AnalyticsView.tsx`)
- **Features:** Timeframe selector (`Today`, `This week`, `This month`), 4 KPI cards (Task Completion %, Planned vs Actual %, Most Productive Day, Consistency %), Recharts BarChart (Planned vs Actual hours) with accessible `sr-only` data table, Category Allocation Donut/PieChart + breakdown bars, Daily Breakdown & Adherence table, Data-driven Productivity Insights list.
- **Notes:** Computed strictly from real backend data (`InsightsController` + `AnalyticsCalculator`). Frontend `assembleAnalytics()` in `api.ts` transforms `/api/analytics/{daily,weekly,monthly}` into `ProductivityAnalytics` and generates the `insights` strings client-side.

### 2.10 Profile (`ProfileView.tsx`)
- **Features:** Displays user identity card (avatar initial, name, position, role badge, email), weekly/daily target overview, and edit form (`fullName`, `role`, `position`, `weeklyTargetHours`, `workStyle`, `primaryGoals`).
- **Critical Bug (Contract Mismatch):**
  - `ProfileView.tsx` reads and submits `primaryGoals: string[]`, but `ProfileController.java` has **no `primaryGoals` field**—it only persists `mainGoal: String`. Thus, **Primary Goals entered on the Profile page are silently discarded and never saved or loaded**.
  - Conversely, `ProfileController` supports `typicalDayStartTime`, `typicalDayEndTime`, `dailyProductivityGoalHours`, `mainGoal`, and `avatarUrl`, none of which are exposed in `ProfileView.tsx`.

### 2.11 Settings & Categories (`SettingsView.tsx`, `NotificationSettingsSection.tsx`, `CategoriesModal.tsx`)
- **Features:** Custom Categories modal (create/edit/delete with 9-color palette; prevents deleting last category), Appearance & Format (`theme`: light/dark/system, `timeFormat`: 12h/24h, `firstDayOfWeek`: monday/sunday), Work Schedule (`workingDays` toggles, `defaultWorkDurationMinutes`), Data Backup (`GET /api/data/export` JSON download), Designated Holiday Dates list + `askBeforeApplyingHolidaySchedule` switch, Notification & Reminder Center settings, Custom Reminders modal, Danger Zone (Reset productivity data, Delete account with `"DELETE"` confirmation).
- **Bugs & Architectural Issues:**
  - **Duplicate/Orphaned Notification Settings:** `SettingsView.tsx` still holds and submits legacy notification fields (`timetableReminders`, `taskReminders`, `deadlineReminders`, `incompleteReminders`, `reminderTimingMinutes`, `deadlineReminderTiming`, `notificationsEnabled`) to `PUT /api/settings` (`user_settings` table), even though the UI for notifications was moved to `NotificationSettingsSection.tsx` which reads/writes `PUT /api/notifications/preferences` (`notification_preferences` table).
  - **Local-only Notification Preferences:** 14 settings in `NotificationSettingsSection.tsx` (`allEnabled`, `trackingReminders`, `learningReminders`, `systemNotifications`, `aiReminders`, `reminderTimings`, `quietHoursEnabled`, `quietHoursStart`, `quietHoursEnd`, `soundEnabled`, `vibrationEnabled`, `snoozeMinutes`, `escalationEnabled`, `historyRetentionDays`) are stored **only in `localStorage`** and ignored by the backend `NotificationService`.

### 2.12 Notifications & Custom Reminders (`NotificationCenter.tsx`, `CustomRemindersModal.tsx`)
- **Features:**
  - **Hybrid Architecture:** Combines server-persisted notifications (generated by `NotificationSchedulerService` every 60s + on boot + via `POST /api/internal/scheduler/trigger`) with client-side "smart notifications" (`notificationGenerator.ts`) generated when opening the drawer.
  - **Drawer Actions:** Filter by category, Mark as read, Mark all read, Delete single, Clear history, interactive action buttons (`complete_task`, `start_now`, `remind_later`/`snooze`, `dismiss`, `view_task`, `view_roadmap`, `start_learning`, `open_tracking`, `open_dashboard`).
  - **Custom Reminders:** Create/toggle-active/delete one-time or recurring (`NONE`, `DAILY`, `WEEKLY`, `MONTHLY`) reminders with channel (`IN_APP`, `EMAIL`, `BOTH`, `PUSH`).
  - **Web Push:** VAPID public key + `/api/notifications/push/subscribe` & `unsubscribe` + `sw.js`.
- **Critical Bug:**
  - **Broken "Clear" button:** `NotificationCenter.tsx` calls `api.clearAllNotifications()` (`DELETE /api/notifications`), which **does not exist** in `NotificationController.java`. The request fails with `405 Method Not Allowed`, silently swallowed by `.catch(() => null)`, so server notifications reappear on next open/refresh.

### 2.13 Messaging / Feedback & Support (`FeedbackModal.tsx`)
- **Features:** Accessible from `AuthPage` ("Contact Us" → `POST /api/feedback/public`) and `Navbar` (authenticated → `POST /api/feedback`). Supports 6 categories, subject, description, optional file attachment (max 2MB base64), and "My Submissions" history tab (`GET /api/feedback/my`) showing status pills.
- **Note:** There is no user-to-user messaging or live chat; "Messaging" in TimeFlow refers to the Feedback & Support inquiry system and Transactional Email delivery (Resend API).

### 2.14 Public Demo & Personal Mode
- **Features:** `POST /api/demo/start` creates an isolated `AppUser` (`isDemo = true`), seeds categories, profile, settings, tasks, timetable, learning areas, roadmap, and time records (`DemoDataSeeder`). Enforces configurable `demoMaxLifetimeMinutes` (default 120m) and `demoInactivityTimeoutMinutes` (default 30m) in `JwtAuthenticationFilter`, updating `demoLastActivityAt` on each authenticated request. `DemoSessionCleanupScheduler` sweeps expired sessions.

### 2.15 Admin Portal (`/admin/*`)
- **Features:** Separate JWT auth (`AdminAuthController`, `AdminSecurityConfig`, `ADMIN_EMAIL` + `ADMIN_PASSWORD_HASH` env vars).
  - **Dashboard:** System health banner, KPI highlights, 14-day signup sparkline, user/demo/activity stat sections.
  - **User Management:** Search, filter by status/date, sort, paginate, table/card view, inspect modal, Ban (duration presets/custom), Unban, Disable, Enable, Delete (with audit trail).
  - **User Activity:** Per-user counts (tasks, completed tasks, learning areas, roadmap topics, time records, tracked minutes) audited as `USER_ACTIVITY_VIEWED`.
  - **Demo Management:** List active/expiring/expired demo sessions, terminate early, run expired cleanup.
  - **Feedback Management:** Filter by category/status, search, view details, update status & private admin notes. *(Gap: attachment metadata is shown, but `attachmentData` cannot be downloaded/previewed in the modal.)*
  - **Platform Activity:** Unified feed of audit logs, OTP verifications, user registrations, and logins.
  - **Audit Logs:** Paginated, filterable (`action`, `result`, `target`) read-only log viewer.
  - **System Health:** Bounded DB connectivity check (`UP`/`DEGRADED`/`DOWN`), uptime, version. *(Note: `GET /api/admin/system-health/metrics` exists in backend controller but is not wired in `adminApi.ts` / `AdminSystemHealthPage.tsx`.)*
  - **Analytics:** Range selector (`7d`, `14d`, `30d`, `90d`), signup area chart, monthly bar chart, status pie chart, platform-wide task/time/roadmap aggregates.
  - **Settings:** Edit `demoEnabled`, `demoMaxLifetimeMinutes` (15–480), `demoInactivityTimeoutMinutes` (5–120), view read-only scheduler/rate-limit facts.

---

## 3. Frontend-to-Backend API Mapping

| Frontend API Method (`api.ts` / `adminApi.ts`) | HTTP Method & Endpoint | Backend Controller | Auth |
|---|---|---|---|
| `getAuthConfig()` | `GET /api/auth/config` | `AuthController` | Public |
| `checkUsername()` | `GET /api/auth/check-username` | `AuthController` | Public |
| `signup()` | `POST /api/auth/signup` | `AuthController` | Public |
| `login()` | `POST /api/auth/login` | `AuthController` | Public |
| `requestRegistrationOtp()` | `POST /api/auth/register/send-otp` | `AuthController` | Public |
| `verifyRegistrationOtp()` | `POST /api/auth/register/verify-otp` | `AuthController` | Public |
| `resendRegistrationOtp()` | `POST /api/auth/register/resend-otp` | `AuthController` | Public |
| `requestPasswordReset()` | `POST /api/auth/forgot-password` | `AuthController` | Public |
| `verifyPasswordResetOtp()` | `POST /api/auth/forgot-password/verify-otp` | `AuthController` | Public |
| `resendPasswordResetOtp()` | `POST /api/auth/forgot-password/resend-otp` | `AuthController` | Public |
| `resetPassword()` | `POST /api/auth/reset-password` | `AuthController` | Public |
| `logout()` | `POST /api/auth/logout` | `AuthController` | User JWT |
| `getMe()` | `GET /api/auth/me` | `AuthController` | User JWT |
| `startDemo()` | `POST /api/demo/start` | `DemoController` | Public |
| `getProfile()` / `updateProfile()` | `GET`, `PUT /api/profile` | `ProfileController` | User JWT |
| `getSettings()` / `updateSettings()` | `GET`, `PUT /api/settings` | `ProfileController` | User JWT |
| `getCategories()` / `createCategory()` / `updateCategory()` / `deleteCategory()` | `GET`, `POST /api/categories`, `PUT`, `DELETE /api/categories/{id}` | `CategoryController` | User JWT |
| `getTimetable()` | `GET /api/timetable?month=` | `TimetableController` | User JWT |
| `getAvailableSlots()` | `GET /api/timetable/available-slots?date=` | `TimetableController` | User JWT |
| `completeTimetableSetup()` | `POST /api/timetable/complete-setup` | `TimetableController` | User JWT |
| `addTimetableEntry()` / `updateTimetableEntry()` / `deleteTimetableEntry()` | `POST /api/timetable/entry`, `PUT`, `DELETE /api/timetable/entry/{id}` | `TimetableController` | User JWT |
| `updateWeekdayPattern()` | `POST /api/timetable/weekday-pattern` | `TimetableController` | User JWT |
| `setDateOverride()` / `resetDateOverride()` | `POST /api/timetable/date-override`, `/reset` | `TimetableController` | User JWT |
| `getHolidaySchedule()` / `updateHolidaySchedule()` | `GET`, `POST /api/timetable/holiday` | `TimetableController` | User JWT |
| `getHolidayOverridesForMonth()` / `getHolidayOverride()` / `setHolidayOverride()` | `GET /api/timetable/holiday-overrides`, `GET`, `POST /api/timetable/holiday-override` | `TimetableController` | User JWT |
| `handleMonthRollover()` | `POST /api/timetable/rollover` | `TimetableController` | User JWT |
| `getTasks()` / `createTask()` / `updateTask()` / `updateTaskStatus()` / `deleteTask()` | `GET`, `POST /api/tasks`, `PUT`, `DELETE /api/tasks/{id}`, `PATCH /api/tasks/{id}/status` | `TaskController` | User JWT |
| `getTimeRecords()` / `addTimeRecord()` / `deleteTimeRecord()` | `GET`, `POST /api/time-records`, `DELETE /api/time-records/{id}` | `TimeTrackingController` | User JWT |
| `getActiveTimer()` / `startTimer()` / `stopTimer()` | `GET /api/timer/active`, `POST /api/timer/start`, `POST /api/timer/stop` | `TimeTrackingController` | User JWT |
| `getRoadmaps()` / `createRoadmap()` / `updateRoadmap()` / `deleteRoadmap()` | `GET`, `POST /api/roadmaps`, `PUT`, `DELETE /api/roadmaps/{id}` | `RoadmapController` | User JWT |
| `addRoadmapTopic()` / `updateRoadmapTopic()` / `deleteRoadmapTopic()` | `POST /api/roadmaps/{id}/topics`, `PUT`, `DELETE /api/roadmaps/topics/{id}` | `RoadmapController` | User JWT |
| `getMonthlyRoadmapSelections()` / `setMonthlyRoadmapSelection()` | `GET`, `POST /api/roadmaps/monthly-selections` | `RoadmapController` | User JWT |
| `rolloverRoadmapMonth()` | `POST /api/roadmaps/rollover-month` | `RoadmapController` | User JWT |
| `getLearningAreas()` / `createLearningArea()` / `updateLearningArea()` / `deleteLearningArea()` | `GET`, `POST /api/learning`, `PUT`, `DELETE /api/learning/{id}` | `LearningController` | User JWT |
| `getDashboard()` | `GET /api/dashboard?date=` | `InsightsController` | User JWT |
| `getDailyAnalytics()` / `getWeeklyAnalytics()` / `getMonthlyAnalytics()` | `GET /api/analytics/{daily,weekly,monthly}` | `InsightsController` | User JWT |
| `exportData()` / `resetAllData()` / `deleteAccount()` | `GET /api/data/export`, `POST /api/data/reset`, `DELETE /api/data/account` | `DataController` | User JWT |
| `submitFeedback()` / `getMyFeedbacks()` | `POST /api/feedback`, `GET /api/feedback/my` | `FeedbackController` | User JWT |
| `submitPublicFeedback()` | `POST /api/feedback/public` | `FeedbackController` | Public |
| `listNotifications()` / `getUnreadNotificationCount()` / `markNotificationAsRead()` / `markAllNotificationsAsRead()` / `deleteNotification()` | `GET /api/notifications`, `/unread-count`, `PATCH /api/notifications/{id}/read`, `POST /mark-all-read`, `DELETE /api/notifications/{id}` | `NotificationController` | User JWT |
| `clearAllNotifications()` | `DELETE /api/notifications` | **MISSING on backend (405)** | User JWT |
| `getNotificationPreferences()` / `updateNotificationPreferences()` | `GET`, `PUT /api/notifications/preferences` | `NotificationController` | User JWT |
| `listCustomReminders()` / `createCustomReminder()` / `updateCustomReminder()` / `deleteCustomReminder()` | `GET`, `POST /api/reminders`, `PUT`, `DELETE /api/reminders/{id}` | `NotificationController` | User JWT |
| `getPushPublicKey()` / `subscribePush()` / `unsubscribePush()` | `GET /api/notifications/push/public-key`, `POST /subscribe`, `/unsubscribe` | `NotificationController` | User JWT |
| *(External Cron)* | `POST /api/internal/scheduler/trigger` | `InternalSchedulerController` | `SCHEDULER_SECRET_KEY` |
| *(Health)* | `GET /api/health` | `HealthController` | Public |
| **Admin APIs** (`adminApi.ts`) | `/api/admin/auth/*`, `/api/admin/dashboard/*`, `/api/admin/users/**`, `/api/admin/demos/**`, `/api/admin/audit-logs`, `/api/admin/settings`, `/api/admin/system-health`, `/api/admin/feedback/**`, `/api/admin/activity` | `Admin*Controller` | Admin JWT (`ROLE_ADMIN`) |

---

## 4. Database Structure & Relationships (Flyway V1–V16)

### Tables & Ownership (26 Tables Total)
1. **Core Identity & Config:**
   - `users` (PK `id`, unique `email`, unique `username`, `disabled`, `banned_until`, `last_login_at`, `is_demo`, `demo_expires_at`, `demo_last_activity_at`, `demo_inactivity_timeout_minutes`, `email_verified`)
   - `profiles` (PK/FK `user_id` → `users.id` CASCADE)
   - `user_settings` (PK/FK `user_id` → `users.id` CASCADE)
   - `working_days` (PK `id`, FK `user_id` → `users.id` CASCADE, unique `(user_id, day_of_week)`)
   - `designated_holiday_dates` (PK `id`, FK `user_id` → `users.id` CASCADE, unique `(user_id, holiday_date)`)
   - `categories` (PK `id`, FK `user_id` → `users.id` CASCADE, unique `(user_id, name)`)
2. **Timetable & Holidays:**
   - `timetable_months` (PK `id`, FK `user_id` → `users.id` CASCADE, unique `(user_id, month, type)`)
   - `weekday_patterns` (PK `id`, FK `timetable_month_id` → `timetable_months.id` CASCADE, unique `(timetable_month_id, day_of_week)`)
   - `weekday_pattern_items` (PK `id`, FK `pattern_id` → `weekday_patterns.id` CASCADE, FK `category_id` → `categories.id` SET NULL)
   - `timetable_entries` (PK `id`, FK `timetable_month_id` → `timetable_months.id` CASCADE, FK `category_id` → `categories.id` SET NULL, unique `(timetable_month_id, entry_date, start_time, title)`)
   - `holiday_schedules` (PK `id`, unique FK `user_id` → `users.id` CASCADE)
   - `holiday_schedule_entries` (PK `id`, FK `schedule_id` → `holiday_schedules.id` CASCADE, FK `category_id` → `categories.id` SET NULL)
   - `holiday_overrides` (PK `id`, FK `user_id` → `users.id` CASCADE, unique `(user_id, holiday_date)`)
3. **Productivity, Learning & Roadmaps:**
   - `learning_areas` (PK `id`, FK `user_id` → `users.id` CASCADE, FK `category_id` → `categories.id` SET NULL)
   - `roadmaps` (PK `id`, FK `user_id` → `users.id` CASCADE, FK `learning_area_id` → `learning_areas.id` SET NULL)
   - `roadmap_topics` (PK `id`, FK `roadmap_id` → `roadmaps.id` CASCADE, FK `category_id` → `categories.id` SET NULL, unique `(roadmap_id, month, title)`)
   - `monthly_roadmap_selections` (PK `id`, FK `user_id` → `users.id` CASCADE, FK `roadmap_id` → `roadmaps.id` CASCADE, unique `(user_id, month)`)
   - `tasks` (PK `id`, FK `user_id` → `users.id` CASCADE, FK `category_id` → `categories.id` SET NULL, FK `roadmap_topic_id` → `roadmap_topics.id` SET NULL, FK `learning_area_id` → `learning_areas.id` SET NULL)
   - `time_records` (PK `id`, FK `user_id` → `users.id` CASCADE, FK `category_id` → `categories.id` SET NULL, FK `task_id` → `tasks.id` SET NULL, FK `timetable_entry_id` → `timetable_entries.id` SET NULL)
   - `active_timers` (PK `id`, unique FK `user_id` → `users.id` CASCADE, FK `category_id` → `categories.id` SET NULL, FK `task_id` → `tasks.id` SET NULL, FK `timetable_entry_id` → `timetable_entries.id` SET NULL)
4. **Auth, Feedback, Notifications & Platform Ops:**
   - `feedbacks` (PK `id`, FK `user_id` → `users.id` SET NULL)
   - `password_reset_tokens` (PK `id`, FK `user_id` → `users.id` CASCADE, unique `token_hash`)
   - `otp_verifications` (PK `id`, `email`, `purpose`, `otp_hash`, `metadata`)
   - `notification_preferences` (PK/FK `user_id` → `users.id` CASCADE)
   - `notifications` (PK `id`, FK `user_id` → `users.id` CASCADE, unique `(user_id, dedup_key)`)
   - `custom_reminders` (PK `id`, FK `user_id` → `users.id` CASCADE)
   - `notification_deliveries` (PK `id`, FK `user_id` → `users.id` CASCADE, unique `(user_id, channel, dedup_key)`)
   - `push_subscriptions` (PK `id`, FK `user_id` → `users.id` CASCADE, unique `endpoint`)
   - `rate_limit_counters` (PK `(bucket, client_key)`)
   - `admin_audit_logs` (PK `id`, intentionally no FK to `users` so deletion logs survive)
   - `admin_settings` (PK `id = 1` singleton)
   - `scheduler_job_leases` (PK `job_name`)

### Data Integrity & Schema Observations
- **Duplicate / Redundant Notification Config:** `user_settings` (V1) and `notification_preferences` (V14) both store `timetable_reminders`, `task_reminders`, `deadline_reminders`, and `reminder_timing_minutes`/`reminder_lead_time_minutes`. Only `notification_preferences` is read by `NotificationSchedulerService`.
- **Missing `active_timers` / `time_records` link to `roadmap_topics` / `learning_areas`:** Time records can link to `tasks` or `timetable_entries`, but not directly to `roadmap_topics` or `learning_areas`.
- **No `holiday_overrides` cleanup on `user_settings`:** Designated holidays and holiday overrides are independent tables; removing a designated holiday date in Settings does not clear past/future `holiday_overrides`.
- **Missing indexes on `roadmaps(user_id)` and `learning_areas(user_id)`:** Unlike `tasks` and `time_records`, these rely on sequential scans for small per-user datasets (acceptable at small scale, worth indexing at scale).

---

## 5. Module Integration Map

### Working Integrations
- **Tasks ↔ Timetable:** `AddTaskModal` queries `GET /api/timetable/available-slots?date=` to suggest free intervals between scheduled timetable blocks and tasks. `DateScheduleModal` and `TimetableView` can open `AddTaskModal`.
- **Tasks & Timetable ↔ Time Tracking:** `DashboardView` and `TasksView` can start the `ActiveTimer` pre-populated with `taskId` / `timetableEntryId` / `categoryId` / `plannedMinutes`. Stopping the timer dispatches `timeflow_record_updated` and `timeflow_task_updated` events to refresh Dashboard and Tracking.
- **Tracking & Timetable & Tasks ↔ Analytics / Dashboard:** `InsightsController` aggregates `TimeRecord` actual minutes, `Task` completion counts, and `TimetableEntry` / `HolidaySchedule` planned minutes into `/api/dashboard` and `/api/analytics/{daily,weekly,monthly}`.
- **Settings ↔ Timetable & Dashboard:** `workingDays`, `holidayDates`, `appTimezone`, `timeFormat`, and `firstDayOfWeek` directly govern `AvailableSlotsService`, `DashboardView` holiday prompts, `MonthlyCalendarView` week start, and time formatting.
- **Notifications ↔ All Core Modules:** `NotificationSchedulerService` evaluates `tasks`, `timetable_entries`, `roadmap_topics`, `custom_reminders`, and daily digests; `NotificationCenter` generates client-side smart alerts and deep-links to `tasks`, `timetable`, `tracking`, `roadmap`, `learning`, `dashboard`, and `settings`.

### Missing / Broken Integrations
- **Learning ↔ Time Tracking:** `LearningArea.totalHoursSpent` is manually entered; tracked `TimeRecord`s do not automatically increment learning hours.
- **Learning ↔ Roadmap ↔ Tasks:** Foreign keys (`roadmaps.learning_area_id`, `tasks.roadmap_topic_id`, `tasks.learning_area_id`) exist in PostgreSQL and backend controllers, **but no frontend UI exposes them**.
- **NotificationCenter ↔ Tracking:** Clicking `start_now` in `NotificationCenter` sets `pendingTrackingDraft` and switches to `tracking`, which pre-fills the form—good—but `NotificationCenter`'s `Clear` button fails to clear server notifications due to missing `DELETE /api/notifications`.
- **Global Search ↔ All Modules:** `Navbar.tsx` search bar is disconnected.

---

## 6. Working, Partial, and Missing Functionality Report

| Classification | Features |
|---|---|
| **Fully Implemented & Working** | • Email/Password Login & Signup (with optional OTP & Rate Limiting)<br>• Password Reset via 6-digit OTP<br>• Public Demo Mode (isolated seeded session, inactivity & max-lifetime expiry, cleanup)<br>• Categories CRUD (create, edit, delete)<br>• Monthly Timetable Calendar, Weekly Patterns, Week/Day views, Date Overrides, Holiday Schedule & Holiday Overrides, Month Rollover<br>• Analytics (Daily/Weekly/Monthly charts, adherence table, insights)<br>• Data Export (JSON), Reset Data, Delete Account<br>• Custom Reminders CRUD & Background Notification Scheduler (In-app, Email, Push)<br>• Feedback Submission & "My Submissions" history<br>• Admin Portal (Auth, Dashboard, User Management, User Activity, Demo Management, Audit Logs, Feedback Management, System Health, Analytics, Settings) |
| **Implemented but Needs Improvement** | • **Dashboard:** Real KPIs/schedule/tasks work, but Focus Score falls back to `75%` when empty, hourly chart fakes actual distribution, duration calc ignores minutes, and `Pranav` is hardcoded as fallback.<br>• **Tasks:** Create/complete/delete/filter/sort work, but filter tab labels ("Pending", "In Progress") don't match their filter logic ("today", "upcoming").<br>• **Actual Time Tracking:** Server stopwatch & manual log work, but stopwatch start lacks category/planned-minutes inputs, pause is client-only (ignored on stop), and stop-notes input is missing.<br>• **Timetable Past-Date Protection:** Backend only locks today, allowing `WeeklyPatternView` to overwrite past dates in the current month.<br>• **Admin Feedback:** Displays attachment metadata but has no download/preview for `attachmentData`. |
| **Partially Implemented** | • **Profile:** Basic fields work, but `primaryGoals` is sent by frontend and dropped by backend, while `mainGoal`, `typicalDayStartTime`, `typicalDayEndTime`, `dailyProductivityGoalHours`, `avatarUrl` are missing from UI.<br>• **Roadmap:** Create/delete roadmap and add/edit/toggle/delete/rollover topics work, but `learningAreaId`, topic `notes`, `estimatedHours`, `actualHoursSpent`, `progressPercentage`, and `categoryId` are not exposed.<br>• **Learning:** CRUD + slider + hours work, but `paused` status, `categoryId`, `goal`, and automatic time-tracking integration are missing.<br>• **Notification Settings:** Core backend fields save, but 14 extended settings in `NotificationSettingsSection` are `localStorage`-only. |
| **UI Only / Placeholder** | • **Navbar Global Search (`Navbar.tsx`):** Input renders and accepts text (`searchVal`), but has zero search/filter/navigation behavior. |
| **Not Implemented (Backend Exists, No UI)** | • **Edit Task UI** (`PUT /api/tasks/{id}`)<br>• **Task `in_progress` status toggle** (`PATCH /api/tasks/{id}/status`)<br>• **Update Roadmap UI** (`PUT /api/roadmaps/{id}`)<br>• **Live Username Availability Check** (`GET /api/auth/check-username`)<br>• **Clear All Notifications endpoint** (`DELETE /api/notifications` called by UI, missing on backend)<br>• **Admin System Health Metrics endpoint** (`GET /api/admin/system-health/metrics` exists on backend, unused by UI) |

---

## 7. Problems Ranked by Severity

### Critical
1. **Broken "Clear" Notifications Action (`NotificationCenter.tsx` ↔ `NotificationController.java`):** `api.clearAllNotifications()` sends `DELETE /api/notifications`, which does not exist on the backend (405 error silently swallowed). Server notifications remain in the database and reappear.
2. **Profile `primaryGoals` Silently Dropped (`ProfileView.tsx` ↔ `ProfileController.java`):** Frontend reads/writes `primaryGoals: string[]`, while backend only supports `mainGoal: string`. User goals entered on Profile are lost on save.

### High
3. **Tasks Filter Tab Mismatch (`TasksView.tsx`):** Tabs labeled `Pending (N)` and `In Progress (M)` actually filter by `date === todayStr` and `date > todayStr`, displaying wrong tasks and mismatched counts.
4. **Client-Side Timer Pause Ignored by Backend (`TimeFlowContext.tsx` ↔ `TimeTrackingController.java`):** Pausing the stopwatch only updates `localStorage`. Stopping the timer computes `actualMinutes` from `Instant.now() - startTime`, inflating logged time with paused duration.
5. **Fake `75%` Focus Score Fallback (`DashboardView.tsx`):** Displays `75% — Good progress` when tasks and tracked time are both `0`.
6. **Legacy vs. New Notification Settings Split (`SettingsView.tsx` vs `NotificationSettingsSection.tsx`):** Duplicate settings in `user_settings` and `notification_preferences`, plus 14 extended preferences stored only in `localStorage` (not synced across devices or used by backend scheduler).

### Medium
7. **Non-Functional Navbar Search (`Navbar.tsx`):** Renders a search bar that does nothing.
8. **Dashboard Chart & Duration Bugs (`DashboardView.tsx`):** Hourly chart fabricates actual-time distribution across planned buckets; schedule item duration uses `parseInt("09:30")` ignoring minutes; hardcoded `'Pranav'` fallback; `Navbar.tsx` falls back to `'dark'`.
9. **Missing Stop-Notes Input & Stopwatch Category/Duration Controls (`TrackingView.tsx`):** `stopNotes` state exists with no input field; stopwatch start form has no category or planned-minutes selector; history truncated to 10 items.
10. **Past-Date Timetable Modification via Weekday Patterns (`TimetableController.java`):** `POST /api/timetable/weekday-pattern` regenerates all non-overridden entries for the month, including past dates and today (only `date-override` and `entry` check `ensureDateIsEditable`).
11. **Missing Edit Task & Edit Roadmap UIs:** Backend endpoints (`PUT /api/tasks/{id}`, `PUT /api/roadmaps/{id}`) exist but have no frontend UI.
12. **N+1 Query Pattern in `InsightsController.java`:** `weekly()`, `monthly()`, and `calculateStreak()` query `records.findByUserIdAndDateBetween` and `tasks.findByUserIdAndDateBetween` inside per-day loops (up to 31+ queries per monthly analytics call).

### Low
13. **Unused Backend Data on Dashboard:** `InsightsController.dashboard()` computes `timeSpentByCategory`, `weeklyProductivity`, `monthlyProductivity`, `roadmapProgress`, and `consistency`, which `DashboardView.tsx` ignores.
14. **Unused `Tags` / `setIsCategoriesModalOpen` in `Navbar.tsx`**, and unused `api.checkUsername()` in `AuthPage.tsx`.
15. **Admin Feedback Attachment Viewing:** `AdminFeedbackPage.tsx` shows attachment name/size without a download/preview action.

---

## 8. Recommended Improvements for Every Module

- **Dashboard:** Remove `|| 75` fallback (show `0%`), replace `'Pranav'` with `'there'`/`'Account'`, compute actual hourly buckets from `TimeRecord.startTime`, fix `HH:mm` duration parsing, and surface the already-computed `consistency.currentStreak` and `roadmapProgress` from `/api/dashboard`.
- **Navbar / Shell:** Wire the global search bar to a command/search modal across tasks, timetable, roadmaps, and learning—or remove it. Fix `'dark'` fallback to `'Account'` and clean up unused `Tags` import.
- **Tasks:** Fix `TasksView` filter tabs so `Pending`/`In Progress` filter by `status` (or rename tabs to `Today`/`Upcoming`), add an Edit Task modal (`PUT /api/tasks/{id}`), allow setting `in_progress` status, and expose `roadmapTopicId` / `learningAreaId` selectors in `AddTaskModal`.
- **Actual Time Tracking:** Persist `pausedSeconds` / `pausedAt` on `ActiveTimer` in PostgreSQL so pause duration is respected across devices and on `POST /api/timer/stop`. Add Category & Planned Minutes selectors to the stopwatch form, render the `stopNotes` input when a timer is active, and add pagination/"Show all" to Recent Sessions.
- **Timetable:** Protect past dates and today in `POST /api/timetable/weekday-pattern` (only regenerate future dates ≥ tomorrow), pass `(date, slot.startTime)` to `openAddTaskModal` from Day View's free slots, and add inline editing for Holiday Schedule entries.
- **Roadmap & Learning:** Expose `learningAreaId`, topic `notes`, `estimatedHours`, `actualHoursSpent`, and `progressPercentage` in `RoadmapView`. Preserve `'paused'` status, `categoryId`, and `goal` in `LearningView`, and auto-aggregate `TimeRecord` minutes linked to learning tasks/topics.
- **Profile & Settings:** Align `ProfileView` and `ProfileController` on `primaryGoals` vs `mainGoal`, expose `typicalDayStartTime`/`typicalDayEndTime`/`dailyProductivityGoalHours`, and remove dead notification fields from `SettingsView`/`user_settings` in favor of `NotificationSettingsSection`/`notification_preferences`.
- **Notifications:** Implement `DELETE /api/notifications` in `NotificationController` (or remove `clearAllNotifications`), and persist `quietHoursEnabled`/`quietHoursStart`/`quietHoursEnd` and `snoozeMinutes` in `notification_preferences`.
- **Analytics & Backend Performance:** Batch-load `TimeRecord` and `Task` rows for the full date range in `InsightsController.weekly()` and `monthly()` and group in memory to eliminate N+1 queries.
- **Admin Portal:** Add attachment preview/download to `AdminFeedbackPage` and wire `/api/admin/system-health/metrics` into `AdminSystemHealthPage`.

---

## 9. Suggested Development Roadmap

1. **Phase 1 — Quick Bug Fixes & Contract Alignment (1–2 days):**
   - Fix `TasksView` filter tabs, `DashboardView` `75%` & `'Pranav'` fallbacks, `Navbar` `'dark'` fallback, `DashboardView` duration parsing, and add `DELETE /api/notifications` to `NotificationController`.
   - Align `ProfileController` & `ProfileView` (`primaryGoals` / `mainGoal`).
2. **Phase 2 — Core UX & Timer Integrity (3–5 days):**
   - Add server-side pause tracking to `ActiveTimer`, add category/planned-minutes/stop-notes UI to `TrackingView`.
   - Add Edit Task modal (`PUT /api/tasks/{id}`) and `in_progress` status action.
   - Fix `TimetableController.pattern()` so past/today entries are never overwritten on pattern edits.
3. **Phase 3 — Cross-Module Integrations & Performance (1 week):**
   - Expose `learningAreaId` on Roadmaps and `roadmapTopicId` / `learningAreaId` in `AddTaskModal`; auto-aggregate tracked hours into Learning & Roadmap topics.
   - Wire Navbar global search across modules (or remove placeholder).
   - Eliminate N+1 queries in `InsightsController`.
4. **Phase 4 — Settings Consolidation & Polish (3–4 days):**
   - Consolidate `user_settings` and `notification_preferences`; persist quiet hours & snooze duration on backend; add attachment download in `AdminFeedbackPage`.

---

## 10. Overall TimeFlow Architecture Assessment

TimeFlow has a **strong, disciplined architectural foundation**:
- **Security & Isolation:** Dual `SecurityFilterChain` (`SecurityConfig` vs `AdminSecurityConfig`), stateless JWTs with distinct secrets/principals, BCrypt hashing, DB-backed IP rate limiting (`rate_limit_counters`), `OwnedReferences` cross-entity ownership checks, and `ON DELETE CASCADE` / `ON DELETE SET NULL` foreign keys (V6) provide robust multi-tenant user isolation.
- **Resilience:** `ControllerTransactionsConfig`, `SchedulerLeaseService` (V16) for multi-instance cron safety, `NotificationDelivery` retry lifecycle (V15), and `SystemHealthService` transaction-isolated DB checks show production-grade backend engineering.
- **Main Architectural Debt:** The primary weaknesses are **incremental UI-to-backend drift** (e.g., `ProfileView.primaryGoals`, `NotificationCenter.clearAllNotifications`, `TasksView` filter tabs, `SettingsView` vs `NotificationSettingsSection`) and **under-utilized relational links** (the database supports Task ↔ Roadmap ↔ Learning ↔ TimeRecord linking, but the frontend only uses a fraction of those relationships). Addressing the prioritized defects above will bring the user-facing experience up to the same high standard as the backend infrastructure.
