# TimeFlow REST API Reference

All TimeFlow endpoints are prefixed with `/api`. Unless explicitly designated as `permitAll`, all endpoints require a Bearer token in the HTTP `Authorization` header:
```http
Authorization: Bearer <JWT>
```

---

## 1. Authentication & Security Architecture

TimeFlow maintains strict separation between standard user operations and administrative operations via two independent Spring Security filter chains:

| Area | Base Path | Filter Chain | Required Authority | Token Structure |
|---|---|---|---|---|
| **Public / User Endpoints** | `/api/**` | `SecurityConfig` (`@Order(2)`) | Authenticated User | UUID Subject, standard expiration |
| **Admin Endpoints** | `/api/admin/**` | `AdminSecurityConfig` (`@Order(1)`) | `ROLE_ADMIN` | Subject `"admin"`, Claim `role: "ADMIN"` |

---

## 2. Public Endpoints (No Authentication Required)

| Method | Endpoint | Description | Rate Limit |
|---|---|---|---|
| `POST` | `/api/auth/signup` | Register a new user account | 5 requests / 1 hour per IP |
| `POST` | `/api/auth/login` | Authenticate with email/password | 5 failed attempts / 15 min per IP |
| `POST` | `/api/demo/start` | Launch an isolated public demo session | 10 sessions / 1 hour per IP |
| `GET` | `/api/health` | Lightweight service liveness check | None |
| `GET` | `/actuator/health` | Spring Boot Actuator liveness check | None |
| `POST` | `/api/admin/auth/login` | Administrator sign-in | 5 failed attempts / 24 hours per IP |

---

## 3. User API Endpoints

### 3.1 Authentication & Session
- `POST /api/auth/logout`: Invalidates the local session.
- `GET /api/auth/me`: Returns the authenticated user's profile and settings.

### 3.2 Profile & Preferences
- `GET /api/profile`: Retrieve user profile details.
- `PUT /api/profile`: Update profile information (name, avatar, goal, work hours).
- `GET /api/settings`: Retrieve user preferences.
- `PUT /api/settings`: Update settings (reminders, time format, theme, week start).

### 3.3 Categories
- `GET /api/categories`: List user categories.
- `POST /api/categories`: Create category (`name`, `color`, `icon`).
- `PUT /api/categories/{id}`: Update category.
- `DELETE /api/categories/{id}`: Delete category (dependent items set `category_id = NULL`).

### 3.4 Tasks
- `GET /api/tasks`: List tasks. Supports filtering by date (`?date=YYYY-MM-DD`).
- `POST /api/tasks`: Create task (`title`, `taskDate`, `time`, `priority`, `categoryId`, `estimatedTimeMinutes`).
- `PUT /api/tasks/{id}`: Update task properties.
- `PATCH /api/tasks/{id}/status`: Fast status transition (`pending`, `in_progress`, `completed`, `cancelled`).
- `DELETE /api/tasks/{id}`: Delete task (orphaned time records set `task_id = NULL`).

### 3.5 Timetable & Holiday Schedules
- `GET /api/timetable`: Retrieve timetable for month (`?month=YYYY-MM`).
- `POST /api/timetable/complete-setup`: Mark initial setup complete.
- `POST /api/timetable/weekday-pattern`: Save weekly recurring pattern.
- `POST /api/timetable/date-override`: Apply custom schedule for a specific date.
- `POST /api/timetable/date-override/reset`: Clear date override and restore pattern.
- `POST /api/timetable/entry`: Create single timetable entry.
- `PUT /api/timetable/entry/{id}`: Edit timetable entry.
- `DELETE /api/timetable/entry/{id}`: Remove timetable entry.
- `GET /api/timetable/holiday`: Retrieve reusable holiday schedule.
- `POST /api/timetable/holiday`: Save reusable holiday schedule.
- `GET /api/timetable/holiday-overrides`: List active holiday date overrides.
- `POST /api/timetable/holiday-override`: Save decision for holiday date.

### 3.6 Roadmaps & Learning Areas
- `GET /api/learning`: List learning areas.
- `POST /api/learning`: Create learning area (`title`, `goal`, `type`, `targetCompletionDate`).
- `PUT /api/learning/{id}`: Update learning area.
- `DELETE /api/learning/{id}`: Remove learning area.
- `GET /api/roadmaps`: List roadmaps.
- `POST /api/roadmaps`: Create roadmap.
- `PUT /api/roadmaps/{id}`: Update roadmap.
- `DELETE /api/roadmaps/{id}`: Delete roadmap.
- `POST /api/roadmaps/{id}/topics`: Add topic to roadmap.
- `PUT /api/roadmaps/topics/{id}`: Update topic.
- `DELETE /api/roadmaps/topics/{id}`: Delete topic.
- `POST /api/roadmaps/rollover`: Carry forward incomplete topics to next month.

### 3.7 Time Tracking & Stopwatch
- `GET /api/time-records`: List historical time records (`?startDate=&endDate=`).
- `POST /api/time-records`: Create manual time record (`title`, `actualMinutes`, `date`, `startTime`, `endTime`).
- `DELETE /api/time-records/{id}`: Delete time record.
- `GET /api/timer/active`: Get currently running stopwatch (or 204 if none).
- `POST /api/timer/start`: Start stopwatch (`title`, `taskId`, `categoryId`, `plannedMinutes`).
- `POST /api/timer/stop`: Stop active timer and automatically convert to a `time_record`.

### 3.8 Dashboard & Analytics
- `GET /api/dashboard`: Summary counts and today's schedule for dashboard.
- `GET /api/analytics/daily`: Daily planned vs. actual productivity breakdown.
- `GET /api/analytics/weekly`: Weekly consistency and category distribution.
- `GET /api/analytics/monthly`: Monthly trend analysis.

### 3.9 Data Privacy & Account
- `GET /api/data/export`: Export all user data as JSON.
- `POST /api/data/reset`: Purge productivity records while preserving account.
- `DELETE /api/data/account`: Permanently delete account and all associated data.

---

## 4. Admin API Endpoints

All admin endpoints require an Administrator Bearer JWT.

### 4.1 Authentication & Session
- `POST /api/admin/auth/login`: Administrator login using `ADMIN_EMAIL` and password.
- `POST /api/admin/auth/logout`: Administrator logout.
- `GET /api/admin/auth/me`: Confirm admin token validity.

### 4.2 Dashboard Statistics
- `GET /api/admin/dashboard/stats`: Returns system statistics:
  ```json
  {
    "totalUsers": 120,
    "activeUsers": 100,
    "temporarilyBannedUsers": 12,
    "disabledUsers": 8,
    "newUsersToday": 3,
    "newUsersLast7Days": 14,
    "newUsersLast30Days": 41,
    "activeDemoSessions": 2,
    "demoSessionsToday": 6,
    "demoSessionsThisWeek": 9
  }
  ```

### 4.3 User Governance
- `GET /api/admin/users`: List users with optional search query (`?q=`).
- `GET /api/admin/users/{id}/activity`: Detailed usage breakdown (tasks, learning areas, tracked minutes) without altering user state.
- `POST /api/admin/users/{id}/ban`: Place a temporary ban (`bannedUntil`).
- `POST /api/admin/users/{id}/unban`: Lift temporary ban.
- `POST /api/admin/users/{id}/disable`: Disable account indefinitely.
- `POST /api/admin/users/{id}/enable`: Re-enable disabled account.
- `DELETE /api/admin/users/{id}`: Permanently delete user and cascade data.

### 4.4 Demo Session Management
- `GET /api/admin/demos`: List active public demo sessions and expiry timers.
- `POST /api/admin/demos/{id}/terminate`: Force-expire and delete an individual demo session.
- `POST /api/admin/demos/cleanup`: Trigger on-demand sweep of expired demo rows.

### 4.5 System Health
- `GET /api/admin/system-health`: Live real-time check of backend and database liveness:
  ```json
  {
    "status": "UP",
    "checkedAt": "2026-10-18T12:00:00Z",
    "version": "1.0.0",
    "uptimeSeconds": 3600,
    "backend": { "status": "UP" },
    "database": { "status": "UP", "responseTimeMs": 4 }
  }
  ```

### 4.6 Application Settings
- `GET /api/admin/settings`: Retrieve current configurable limits:
  ```json
  {
    "settings": {
      "demoEnabled": true,
      "demoMaxLifetimeMinutes": 120,
      "demoInactivityTimeoutMinutes": 30
    },
    "limits": {
      "demoMaxLifetimeMinutes": { "min": 15, "max": 480, "defaultValue": 120 },
      "demoInactivityTimeoutMinutes": { "min": 5, "max": 120, "defaultValue": 30 },
      "demoEnabledDefault": true
    },
    "updatedAt": "2026-10-18T10:00:00Z"
  }
  ```
- `PATCH /api/admin/settings`: Partial update to demo rules:
  ```json
  {
    "demoMaxLifetimeMinutes": 90,
    "demoInactivityTimeoutMinutes": 20
  }
  ```

### 4.7 Audit Logs
- `GET /api/admin/audit-logs`: Paginated, filtered view of administrative actions:
  - Query parameters: `action`, `result` (`SUCCESS`/`FAILURE`), `target`, `page`, `size`.
  - Response:
    ```json
    {
      "items": [
        {
          "id": "123e4567-e89b-12d3-a456-426614174000",
          "timestamp": "2026-10-18T12:30:00Z",
          "action": "USER_BANNED",
          "result": "SUCCESS",
          "admin": "admin@example.com",
          "targetUserId": "...",
          "targetUser": "user@example.com",
          "details": "Temporary ban: 7 days"
        }
      ],
      "page": 0,
      "size": 25,
      "totalItems": 1,
      "totalPages": 1
    }
    ```

---

## 5. Unified Error Response Handling

All error responses strictly return a JSON object with an `error` key:
```json
{
  "error": "Human-readable error explanation"
}
```

### Standard HTTP Status Codes:
- `400 Bad Request`: Validation failure, missing required fields, or malformed JSON syntax.
- `401 Unauthorized`: Token missing, expired, or invalid. For demo sessions past their lifetime, returns:
  `"Your demo session has expired. Please start a new demo."`
- `403 Forbidden`: Authenticated caller lacks permissions, or demo creation attempted when disabled.
- `404 Not Found`: Resource does not exist or belongs to another user (tenant isolation).
- `405 Method Not Allowed`: Incorrect HTTP verb used.
- `415 Unsupported Media Type`: Non-JSON `Content-Type` submitted.
- `429 Too Many Requests`: Rate limit exceeded. Accompanied by standard `Retry-After: <seconds>` header.
- `500 Internal Server Error`: Generic unexpected server fault. Technical diagnostics are logged server-side and never returned in the payload.
