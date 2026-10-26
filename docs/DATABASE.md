# TimeFlow Database & Migration Guide

This document details the database architecture, table schemas, relationships, Flyway migration execution rules, and backup/recovery strategies for TimeFlow.

---

## 1. PostgreSQL Configuration

TimeFlow is built natively for **PostgreSQL 15+**.

### 1.1 Spring Boot DataSource Configuration
Database connection properties are configured in [backend/src/main/resources/application.yml](../backend/src/main/resources/application.yml):
```yaml
spring:
  datasource:
    url: ${DATABASE_URL}
    username: ${DATABASE_USERNAME}
    password: ${DATABASE_PASSWORD}
  jpa:
    open-in-view: false
    hibernate:
      ddl-auto: validate
    properties:
      hibernate.jdbc.time_zone: UTC
  flyway:
    enabled: true
    locations: classpath:db/migration
```

### Key Architectural Decisions:
- **`hibernate.ddl-auto: validate`**: Hibernate is strictly forbidden from altering or creating database structures at runtime. All schema changes must be authored and managed exclusively through versioned Flyway SQL migration scripts.
- **`open-in-view: false`**: Spring OSIV is disabled. Database connections and transactions are closed promptly at the service layer boundary, preventing connection leaks.
- **`hibernate.jdbc.time_zone: UTC`**: All timestamps are normalized to UTC in the database, while user-facing date logic respects `app.timezone` (`Asia/Kolkata` by default).

---

## 2. Database Schema Overview

The database uses UUID primary keys across all domain tables.

### 2.1 Entity Relationship Diagram

```
                 +-----------------------+
                 |         users         |
                 +-----------+-----------+
                             |
         +-------------------+-------------------+-------------------+
         | 1:1               | 1:1               | 1:N               | 1:N
         v                   v                   v                   v
   +-----------+       +---------------+   +------------+      +------------+
   | profiles  |       | user_settings |   | categories |      |   tasks    |
   +-----------+       +---------------+   +-----+------+      +-----+------+
                                                 |                   |
                         +-----------------------+                   |
                         |                                           |
         +---------------+---------------+                           |
         | 1:N           | 1:N           | 1:N                       |
         v               v               v                           |
  +--------------+ +-----------+ +---------------+                   |
  |timetable_    | | learning_ | |   roadmaps    |                   |
  |months        | | areas     | +-------+-------+                   |
  +-------+------+ +-----+-----+         | 1:N                       |
          | 1:N          |               v                           |
          v              |       +---------------+                   |
  +--------------+       |       |roadmap_topics |                   |
  |weekday_      |       |       +-------+-------+                   |
  |patterns      |       |               |                           |
  +-------+------+       +-------+-------+                           |
          | 1:N                  |                                   |
          v                      +-----------------+                 |
  +--------------+                                 |                 |
  |weekday_      |                                 v                 v
  |pattern_items |                         +---------------+ +---------------+
  +--------------+                         |  time_records | | active_timers |
                                           +---------------+ +---------------+

Independent / System Tables:
  - designated_holiday_dates, working_days, holiday_schedules, holiday_schedule_entries, holiday_overrides
  - rate_limit_counters (Distributed rate limiting cache)
  - admin_audit_logs (Append-only administrator action audit trail)
  - admin_settings (Singleton application settings configuration, id = 1)
```

---

## 3. Table Definitions & Schemas

### Core Authentication & Profiles
- **`users`**: Core account entity.
  - `id` (UUID, PK), `email` (VARCHAR 254, UNIQUE), `username` (VARCHAR 64, UNIQUE), `password_hash` (VARCHAR 255), `created_at` (TIMESTAMPTZ).
  - Admin management fields (V7): `disabled` (BOOLEAN), `banned_until` (TIMESTAMPTZ), `last_login_at` (TIMESTAMPTZ).
  - Demo fields (V8, V11): `is_demo` (BOOLEAN), `demo_expires_at` (TIMESTAMPTZ), `demo_last_activity_at` (TIMESTAMPTZ), `demo_inactivity_timeout_minutes` (INTEGER).
- **`profiles`**: User profile information.
  - `user_id` (UUID, PK, FK -> `users(id)` ON DELETE CASCADE), `full_name`, `position`, `role`, `main_goal`, `day_start`, `day_end`, `daily_goal_hours`, `weekly_target_hours`, `work_style`, `avatar_url`, `updated_at`.
- **`user_settings`**: User application preferences.
  - `user_id` (UUID, PK, FK -> `users(id)` ON DELETE CASCADE), `timetable_reminders`, `task_reminders`, `deadline_reminders`, `incomplete_reminders`, `reminder_timing_minutes`, `deadline_reminder_timing`, `time_format` (12h/24h), `first_day_of_week` (monday/sunday), `ask_before_applying_holiday_schedule`, `theme` (light/dark/system), `working_days_configured`.

### Scheduling & Timetable
- **`categories`**: User-defined color labels for grouping activities.
  - `id` (UUID, PK), `user_id` (UUID, FK -> `users(id)` ON DELETE CASCADE), `name`, `color`, `icon`, `created_at`. UNIQUE(`user_id`, `name`).
- **`timetable_months`**: Monthly schedule containers.
  - `id` (UUID, PK), `user_id` (UUID, FK), `month` (VARCHAR 7, format `YYYY-MM`), `type`, `initial_setup_completed`, `updated_at`. UNIQUE(`user_id`, `month`, `type`).
- **`weekday_patterns`**: Recurring weekly pattern for a timetable month.
  - `id` (UUID, PK), `timetable_month_id` (UUID, FK), `day_of_week` (INTEGER 0..6).
- **`weekday_pattern_items`**: Time blocks inside a weekday pattern.
  - `id` (UUID, PK), `pattern_id` (UUID, FK), `title`, `start_time` (HH:MM), `end_time` (HH:MM), `category_id` (UUID, FK -> `categories(id)` ON DELETE SET NULL), `description`.
- **`timetable_entries`**: Generated calendar entries for specific dates.
  - `id` (UUID, PK), `timetable_month_id` (UUID, FK), `entry_date` (DATE), `day_of_week`, `title`, `start_time`, `end_time`, `category_id` (FK), `is_override` (BOOLEAN).
- **`holiday_schedules`**, **`holiday_schedule_entries`**, **`holiday_overrides`**, **`designated_holiday_dates`**, **`working_days`**: Supporting holiday calendars and working day configurations.

### Task Management & Roadmaps
- **`tasks`**: User task items.
  - `id` (UUID, PK), `user_id` (UUID, FK), `title`, `description`, `task_date` (DATE), `time`, `priority` (low/medium/high/urgent), `category_id` (FK), `estimated_time_minutes`, `deadline`, `status` (pending/in_progress/completed/cancelled), `completed_at`, `roadmap_topic_id` (FK -> `roadmap_topics(id)` ON DELETE SET NULL), `learning_area_id` (FK -> `learning_areas(id)` ON DELETE SET NULL), `created_at`.
- **`learning_areas`**: Skill and course tracking areas.
  - `id` (UUID, PK), `user_id` (UUID, FK), `title`, `description`, `category_id` (FK), `goal`, `status`, `type` (course/certification/project/book/skill), `target_completion_date`, `progress_percentage`, `total_hours_spent`, `created_at`.
- **`roadmaps`**: Monthly roadmap containers.
  - `id` (UUID, PK), `user_id` (UUID, FK), `title`, `description`, `learning_area_id` (FK), `month`, `created_at`.
- **`roadmap_topics`**: Sequential milestones within a roadmap.
  - `id` (UUID, PK), `roadmap_id` (UUID, FK), `title`, `month`, `status`, `completed_at`, `original_month`, `order_index`, `estimated_hours`, `actual_hours_spent`, `progress_percentage`, `transferred_from_month`, `category_id` (FK).
- **`monthly_roadmap_selections`**: Tracks the selected roadmap for each calendar month.

### Time Tracking
- **`time_records`**: Historical completed time tracking sessions.
  - `id` (UUID, PK), `user_id` (UUID, FK), `title`, `task_id` (FK -> `tasks(id)` ON DELETE SET NULL), `timetable_entry_id` (FK -> `timetable_entries(id)` ON DELETE SET NULL), `category_id` (FK), `planned_minutes`, `actual_minutes`, `start_time`, `end_time`, `date`, `notes`, `created_at`.
- **`active_timers`**: Real-time persisted stopwatch session (one per user).
  - `id` (UUID, PK), `user_id` (UUID, UNIQUE, FK), `title`, `task_id` (FK), `timetable_entry_id` (FK), `category_id` (FK), `planned_minutes`, `start_time`.

### Infrastructure & Administrative Tables
- **`rate_limit_counters`** (V9):
  - Distributed fixed-window rate limiter state.
  - `bucket` (VARCHAR 32), `client_key` (VARCHAR 64), `window_start` (TIMESTAMPTZ), `expires_at` (TIMESTAMPTZ), `attempt_count` (INTEGER).
  - PK: (`bucket`, `client_key`). Cleaned periodically by `RateLimitCleanupScheduler`.
- **`admin_audit_logs`** (V10):
  - Append-only permanent record of administrative operations.
  - `id` (UUID, PK), `occurred_at` (TIMESTAMPTZ DEFAULT `clock_timestamp()`), `action` (VARCHAR 40), `result` (SUCCESS / FAILURE), `admin_identity` (VARCHAR 254), `target_user_id` (UUID), `target_user_identifier` (VARCHAR 254), `details` (VARCHAR 500).
  - Deliberately possesses no foreign keys to `users` so audit entries permanently persist even after a user account is deleted.
- **`admin_settings`** (V11):
  - Application-level dynamic settings (enforced single row via `id = 1` CHECK constraint).
  - `id` (SMALLINT, PK, DEFAULT 1), `demo_enabled` (BOOLEAN), `demo_max_lifetime_minutes` (INTEGER 15..480), `demo_inactivity_timeout_minutes` (INTEGER 5..120), `updated_at` (TIMESTAMPTZ).

---

## 4. Flyway Migrations

Migrations are located in `backend/src/main/resources/db/migration/`:

| Migration File | Description | Schema Impact |
|---|---|---|
| `V1__initial_timeflow_schema.sql` | Baseline TimeFlow schema | Tables: `users`, `profiles`, `user_settings`, `categories`, `timetable_months`, `weekday_patterns`, `weekday_pattern_items`, `timetable_entries`, `holiday_schedules`, `holiday_schedule_entries`, `holiday_overrides`, `learning_areas`, `roadmaps`, `roadmap_topics`, `monthly_roadmap_selections`, `tasks`, `time_records`, `active_timers`. |
| `V2__add_designated_holiday_dates.sql` | Explicit holiday calendar dates | Table: `designated_holiday_dates`. |
| `V3__add_working_days.sql` | Working days configuration | Table: `working_days`. |
| `V4__add_working_days_configured_flag.sql` | Working days setup indicator | Column: `user_settings.working_days_configured`. |
| `V5__add_learning_area_tracking_fields.sql` | Learning area progress metrics | Columns: `learning_areas.type`, `target_completion_date`, `progress_percentage`, `total_hours_spent`. |
| `V6__fk_constraints_for_soft_references.sql` | Orphan remediation & FK constraints | Nulls orphan references and adds foreign keys with `ON DELETE SET NULL` on `time_records`, `active_timers`, `tasks`, `roadmaps`. |
| `V7__admin_user_management.sql` | Administrator user governance | Columns: `users.disabled`, `users.banned_until`, `users.last_login_at`. |
| `V8__demo_sessions.sql` | Public demo session support | Columns: `users.is_demo`, `users.demo_expires_at`, `users.demo_last_activity_at`, partial index `idx_users_is_demo`. |
| `V9__rate_limit_counters.sql` | Distributed rate limiting counters | Table: `rate_limit_counters`. |
| `V10__admin_audit_logs.sql` | Administrative audit logging | Table: `admin_audit_logs`, composite indexes on `(action, occurred_at)`, `(result, occurred_at)`, `(target_user_id, occurred_at)`. |
| `V11__admin_settings.sql` | Configurable demo limits | Table: `admin_settings`, Column: `users.demo_inactivity_timeout_minutes`. |

### Execution Behavior:
- Migrations run automatically during Spring Boot startup when `spring.flyway.enabled: true`.
- Migration state is recorded in `public.flyway_schema_history`.
- Flyway applies an advisory lock to prevent race conditions during multi-instance deployments.
- Each migration script is executed in its own transaction.

---

## 5. Database Backup and Recovery Considerations

### 5.1 Cloud Provider Backups (Supabase)
- **Automated Physical Backups**: Supabase performs daily automated physical backups with point-in-time recovery (PITR) available on Pro tiers.
- **Manual Logical Dumps (`pg_dump`)**:
  To generate a complete logical backup from terminal:
  ```bash
  pg_dump "postgres://postgres:<PASSWORD>@db.<REF>.supabase.co:5432/postgres" \
    --clean --if-exists --no-owner --no-privileges -F c -f timeflow_backup.dump
  ```
- **Restoring from Dump (`pg_restore`)**:
  ```bash
  pg_restore -d "postgres://postgres:<PASSWORD>@db.<REF>.supabase.co:5432/postgres" \
    --clean --if-exists --no-owner --no-privileges timeflow_backup.dump
  ```

### 5.2 Ephemeral Tables & Cleanup Policy
- **Demo Accounts (`users.is_demo = true`)**: Demo accounts and their cascaded data are designed to be temporary. A missing or purged demo row causes no application inconsistency.
- **Rate Limit Counters (`rate_limit_counters`)**: Data is short-lived. In the event of data loss or reset of this table, counters merely restart for their respective windows.
- **Audit Logs (`admin_audit_logs`)**: This table contains critical permanent records. It should always be included in backups and should never be truncated.
