# TimeFlow Architecture

This document describes the software architecture, design patterns, component relationships, and data flows of TimeFlow.

---

## 1. System Overview

TimeFlow is a full-stack personal productivity and time-management system designed for structured daily planning, calendar and timetable tracking, learning roadmaps, and analytics. It features a complete administrative management suite and a sandboxed public demo mode.

```
                      +---------------------------------------+
                      |       Vercel Hosting Platform        |
                      |   Frontend (React + TypeScript + Vite) |
                      +-------------------+-------------------+
                                          |
                                          | HTTPS / REST (JSON)
                                          | [Authorization: Bearer <JWT>]
                                          v
                      +---------------------------------------+
                      |        Render Hosting Platform        |
                      |     Backend (Spring Boot 3 + Java 21) |
                      |                                       |
                      |  [User Filter Chain]  [Admin Chain]   |
                      |         |                   |         |
                      |         +---------+---------+         |
                      |                   |                   |
                      |        Spring Data JPA / HikariCP     |
                      +-------------------+-------------------+
                                          |
                                          | JDBC + SSL (Port 5432)
                                          v
                      +---------------------------------------+
                      |       Supabase Cloud Platform         |
                      |        PostgreSQL 15+ Database        |
                      |       (Flyway V1..V11 Migrations)     |
                      +---------------------------------------+
```

---

## 2. Frontend Architecture

### 2.1 Technology Stack & Build System
- **Core Library**: React 19.0.1 with functional components and hooks.
- **Language**: TypeScript 5.8 (strict type definitions in `src/types.ts` and `src/vite-env.d.ts`).
- **Build Tool**: Vite 6.2 with `@vitejs/plugin-react` and `@tailwindcss/vite`.
- **Styling**: Tailwind CSS v4 using CSS-first theme tokens defined in `src/index.css`.
- **Animation & Transitions**: Motion 12 (`motion/react`) with accessible fallbacks respecting `prefers-reduced-motion`.
- **Data Visualization**: Recharts 3.10 (lazy-loaded for performance).
- **Icons**: Lucide React 0.546.

### 2.2 Application Structure & Routing
- Single-page application (SPA) routed conditionally by state in `src/App.tsx`.
- Separate user and administrator views:
  - **User App**: Dashboard, Timetable, Tasks, Roadmaps, Learning Areas, Time Tracker, Analytics, Settings, Profile.
  - **Admin App**: Dashboard Stats, User Management, User Activity & Usage, Demo Management, Audit Logs, System Health, Admin Settings.
- Central state managed via React Context:
  - `AuthContext`: Session state, JWT token storage, user profile, demo session expiration listeners.
  - `AdminAuthContext`: Dedicated administrator authentication state and token management.
  - `TimeFlowContext`: Core application data caching, optimistic updates, and CRUD coordination.

### 2.3 Shared UI Kit & Design System
All user interface views are constructed using a cohesive design system located in `src/components/ui/` and documented in the project design guidelines:
- **Design Tokens**: Standardized palette (`brand-600` action color, neutral slate scales, WCAG 2.1 AA compliant contrast ratios), uniform radii (`rounded-control: 8px`, `rounded-card: 12px`, `rounded-dialog: 16px`), and uniform shadows (`shadow-card`, `shadow-dialog`).
- **Core UI Components**: `Button`, `IconButton`, `Field`, `Input`, `Select`, `Textarea`, `SearchInput`, `PasswordInput`, `Card`, `SectionHeading`, `PageHeader`, `Badge`, `CategoryChip`, `PriorityBadge`, `Alert`, `LoadingState`, `Skeleton`, `EmptyState`, `ErrorState`, `SegmentedControl`, `ProgressBar`, `Switch`, `ChoiceButton`, `ToastRegion`.
- **Accessible Modal Dialogs**: `Dialog` component using `useModalBehavior`:
  - Enforces `role="dialog"` or `role="alertdialog"` with `aria-modal="true"`.
  - Traps Tab navigation within dialog bounds.
  - Restores focus to the triggering element on dismissal.
  - Responsive layout: Centered modal on desktop, bottom sheet on mobile screens (`< 640px`).
- **Confirmation System**: `useConfirm()` provider replacing native browser popups with accessible in-app confirmation dialogs.

---

## 3. Backend Architecture

### 3.1 Framework & Runtime
- **Runtime**: Java 21 LTS.
- **Framework**: Spring Boot 3.4.5 (`spring-boot-starter-web`, `spring-boot-starter-security`, `spring-boot-starter-data-jpa`, `spring-boot-starter-validation`).
- **Persistence Driver**: PostgreSQL JDBC driver (`org.postgresql:postgresql`).
- **Migration Engine**: Flyway Database Migrations (`flyway-core`, `flyway-database-postgresql`).
- **JWT Provider**: JJWT 0.12.6 (`jjwt-api`, `jjwt-impl`, `jjwt-jackson`).

### 3.2 Layered Modular Design
The backend follows clean layered architecture principles:
```
com.timeflow
├── config/              # Security and Spring MVC configuration
├── controller/          # REST API endpoints (user-facing)
├── admin/               # Administrator REST API controllers
├── service/             # Domain business logic and orchestration
├── repository/          # Spring Data JPA data access interfaces
├── entity/              # JPA domain entities mapped to PostgreSQL
├── security/            # JWT filters, token issuers, and password encoders
├── ratelimit/           # Database-backed distributed rate limiter
├── audit/               # Immutable administrative audit logging
├── demo/                # Public demo session manager, scheduler, and seeder
├── settings/            # Persisted administrative application settings
├── insights/            # Analytical aggregation and reporting engines
└── exception/           # Unified API exception handler (ApiExceptionHandler)
```

### 3.3 Security & Dual Filter Chains
Spring Security is configured with two distinct, ordered `SecurityFilterChain` beans:
1. **Admin Security Filter Chain** (`AdminSecurityConfig`, `@Order(1)`):
   - Scoped strictly to `/api/admin/**`.
   - Deny-by-default: Only `POST /api/admin/auth/login` is `permitAll`.
   - Requires `ROLE_ADMIN` granted only by `AdminJwtAuthenticationFilter`.
   - Validates the dedicated administrator JWT (signed with a fixed non-UUID subject and `role: ADMIN` claim).
2. **User Security Filter Chain** (`SecurityConfig`, `@Order(2)`):
   - Handles all non-admin `/api/**` traffic.
   - Publicly permits: `POST /api/auth/signup`, `POST /api/auth/login`, `POST /api/demo/start`, `GET /api/health`, and `/actuator/health`.
   - Requires valid user JWT authenticated via `JwtAuthenticationFilter`.
   - Resolves the user's UUID from the JWT subject and verifies tenant isolation on all domain queries.
- **Servlet Filter Registration Protection**:
  Both filter components are wrapped in disabled `FilterRegistrationBean` instances to prevent Spring Boot's default servlet container auto-registration from running them outside their designated filter chains.

### 3.4 API Communication & Error Normalization
- **HTTP Transport**: Stateless RESTful JSON over HTTPS.
- **Client Error Normalization**:
  - Frontend client (`src/api.ts` and `src/admin/adminApi.ts`) routes requests through `safeFetch` (`src/lib/apiErrors.ts`).
  - Network disconnects, proxy HTML error pages, and rate limits are intercepted and mapped to human-readable strings before reaching UI state.
- **Backend Error Uniformity**:
  - `ApiExceptionHandler` maps exceptions to a standard JSON body: `{"error": "<message>"}`.
  - Internal stack traces, SQL syntax, and database credentials are never exposed in responses.

---

## 4. Authentication Architecture

| Attribute | User Authentication | Administrator Authentication | Public Demo Mode |
|---|---|---|---|
| **Entry Point** | `POST /api/auth/login` | `POST /api/admin/auth/login` | `POST /api/demo/start` |
| **Credentials** | Email & Password (BCrypt) | Single admin account via env vars | No credentials required |
| **Storage** | Database (`users` table) | In-memory env verification (`ADMIN_PASSWORD_HASH`) | Real isolated row in `users` (`is_demo = true`) |
| **JWT Subject** | User UUID | Static string `"admin"` | Generated Demo User UUID |
| **JWT Claims** | Standard expiry claims | `role: "ADMIN"` | Standard expiry claims |
| **Session Lifetime**| Configurable (`JWT_EXPIRY_MINUTES`, default 24h) | Shorter lifetime (`ADMIN_JWT_EXPIRY_MINUTES`, default 8h) | 30m inactivity, 2h max lifetime (configurable by admin) |
| **Filter Chain** | User Chain (`@Order(2)`) | Admin Chain (`@Order(1)`) | User Chain (`@Order(2)`) |

---

## 5. Database Interaction & Data Flow

### 5.1 Connection Management
- HikariCP connection pool manages PostgreSQL connections.
- Connection URL, credentials, and parameters are passed via environment variables.
- Standard PostgreSQL timezone is locked to UTC (`hibernate.jdbc.time_zone: UTC`).
- Hibernate schema auto-generation is disabled in favor of strict validation (`hibernate.ddl-auto: validate`).

### 5.2 Schema Migrations
- Flyway executes migrations automatically at startup from `classpath:db/migration` (`V1` to `V11`).
- Migrations run in sequential order before the JPA `EntityManagerFactory` initializes.
- Schema changes are append-only and backwards-compatible with existing data.

### 5.3 Tenant Isolation
- TimeFlow implements logical multi-tenancy at the row level.
- Every application entity (`tasks`, `timetable_entries`, `time_records`, `learning_areas`, `roadmaps`, `categories`, `profiles`, `user_settings`) possesses a foreign key referencing `users(id)`.
- Repositories enforce user isolation on every query:
  ```java
  List<Task> findByUserIdAndTaskDate(UUID userId, LocalDate date);
  ```
- Unauthorized access attempts to resources belonging to other users return `404 Not Found` (deliberately indistinguishable from non-existent resources).

---

## 6. Main Application Modules

### 6.1 Authentication & Profile
- User registration, login, logout, and token refresh.
- Profile customization: Display name, position, role, daily goal hours, avatar, work style.
- User settings: Notifications, reminders, time format (12h/24h), week start day (Monday/Sunday), holiday timetable prompts.

### 6.2 Timetable & Scheduling
- Reusable weekly pattern builder (`weekday_patterns`, `weekday_pattern_items`).
- Month-level timetable generation (`timetable_months`, `timetable_entries`).
- Per-date overrides (`holiday_overrides`, `date-override` entries with `is_override = true`).
- Designated holiday schedules (`holiday_schedules`, `holiday_schedule_entries`).

### 6.3 Task Management
- Prioritized task tracking (`priority: low | medium | high | urgent`).
- Status state machine (`pending` -> `in_progress` -> `completed` -> `cancelled`).
- Category assignment with customizable color chips.
- Direct association with roadmap topics and learning areas.

### 6.4 Roadmaps & Learning Areas
- Long-term skill tracking via Learning Areas (`type: course | certification | project | book | skill`).
- Structured Monthly Roadmaps with sequential topics (`roadmap_topics`).
- Automatic carry-forward of incomplete topics across months (`POST /api/roadmaps/rollover`).

### 6.5 Time Tracking & Productivity Analytics
- Manual time records (`time_records`) recording planned vs. actual minutes.
- Real-time stopwatch timer (`active_timers`) persisting running timers across sessions.
- Dynamic productivity analytics aggregated for Daily, Weekly, and Monthly intervals:
  - Planned vs. actual time comparison.
  - Completion rates and consistency scoring.
  - Category time distribution charts.

### 6.6 Administrator Management Portal
- **Admin Dashboard**: Real-time aggregated statistics across user accounts, active sessions, and demo accounts.
- **User Management**: Search, temporary ban (with automatic expiration), permanent disable, and account deletion.
- **User Activity Inspector**: Deep dive into individual user data consumption without altering user state.
- **Demo Sessions Manager**: Real-time inspection of active demo sessions, manual termination, and cleanup trigger.
- **Audit Logs**: Immutable append-only audit trail of all administrative actions with filtering and pagination.
- **System Health Monitor**: Live database latency and connection validation check (`Connection.isValid`) without third-party dependencies.
- **Admin Settings**: Dynamic runtime control over public demo enablement and session lifetime limits.
