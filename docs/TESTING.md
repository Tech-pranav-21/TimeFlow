# TimeFlow Testing & Quality Assurance Guide

This guide describes how to run test suites, linting, type checks, and integration tests across TimeFlow, along with current verification status.

---

## 1. Test Commands Quick Reference

### Frontend
Execute from the `frontend/` directory:

| Command | Tool | Purpose | Typical Duration |
|---|---|---|---|
| `npm test` | Node Test Runner (`--import tsx --test`) | Executes all 559 frontend unit & integration tests | ~3 seconds |
| `npm run lint` | TypeScript Compiler (`tsc --noEmit`) | Strict static type check across all `.ts` and `.tsx` files | ~2 seconds |
| `npm run build` | Vite (`vite build`) | Validates full production bundle compilation & minification | ~5 seconds |

### Backend
Execute from the `backend/` directory:

| Command | Tool | Purpose | Typical Duration |
|---|---|---|---|
| `mvn test-compile` | Maven Compiler Plugin | Verifies Java 21 compilation of source and test classes | ~2 seconds |
| `mvn test` | Surefire / JUnit 5 | Runs all unit and slice tests (skips DB tests if URL unset) | ~10 seconds |
| `mvn test -Dtest=ClassName` | Maven Surefire | Runs an individual test class | ~3 seconds |

---

## 2. Frontend Test Suite

The frontend test suite is located in `frontend/src/` and subdirectories (`*.test.ts`).

### Key Covered Areas:
- **Design System & UI Components** (`src/components/ui/ui.test.ts`):
  - Accessible name generation for controls, buttons, icons.
  - ARIA attributes (`aria-expanded`, `aria-modal`, `aria-describedby`, `aria-invalid`).
  - Focus trapping and restoration in `Dialog`.
  - Contrast ratios and styling variants.
- **Client Error & Rate Limiting** (`src/lib/apiErrors.test.ts`):
  - Interception of HTTP 429 with custom user-facing messages.
  - Extraction of server error details without leaking technical terms.
  - Handling of non-JSON proxy error pages.
- **Session Expiration & Demo Expiry** (`src/lib/demoSession.test.ts`, `src/api.test.ts`):
  - Dispatch of `timeflow_unauthorized` on 401.
  - Differentiated demo expiration vs. standard session expiration.
- **Administrator Module Tests** (`src/admin/*.test.ts`):
  - Dashboard stats computation.
  - User activity, ban, disable, and delete flows.
  - Audit logs query formatting and filtering.
  - System health polling and response mapping.
  - Admin settings validation.

---

## 3. Backend Test Suite

The backend test suite is located in `backend/src/test/java/com/timeflow/`.

### 3.1 Unit & Slice Tests (Zero Database Dependencies)
These tests run in any environment with JDK 21 without needing a running database:
- `AuthControllerTest`: Authentication controller contract tests using MockMvc.
- `JwtServiceTest`: JWT token generation, signature validation, and fail-fast constructor tests.
- `AdminSecurityConfigTest`: Verification of dual filter chain behavior and role authorization.
- `RateLimitConfigTest`: Rate limit window calculations.
- `AdminSettingsValidatorTest`: Range and bounds validation for runtime settings.

### 3.2 Real PostgreSQL Integration Tests (`com.timeflow.postgres.*`)
TimeFlow includes opt-in integration tests that run Flyway migrations and execute JDBC statements against a real PostgreSQL instance:
- `PostgresMigrationTest`: Applies migrations `V1` through `V11` sequentially and validates schema structure, indexes, and constraints.
- `PostgresApplicationFlowTest`: Verifies complete multi-tenant CRUD flows and foreign key cascade rules.
- `PostgresRateLimitStoreTest`: Tests concurrency and row-locking (`INSERT ... ON CONFLICT DO UPDATE`).
- `PostgresAuditLogTest`: Confirms audit log permanence across user deletion.
- `PostgresAdminSystemHealthTest`: Tests live database response time measurement.

### Prerequisites for PostgreSQL Integration Tests:
To run these tests locally, set the following environment variables:
```powershell
$env:TIMEFLOW_TEST_DATABASE_URL = "jdbc:postgresql://localhost:5432/timeflow_it"
$env:TIMEFLOW_TEST_DATABASE_USERNAME = "timeflow"
$env:TIMEFLOW_TEST_DATABASE_PASSWORD = "change-me"
```

> [!CAUTION]
> Safety Guard: `PostgresTestDatabase.requireDisposableDatabase()` strictly requires the database name to end in `_test` or `_it` (e.g., `timeflow_it`). The test harness automatically executes `DROP SCHEMA public CASCADE` and `CREATE SCHEMA public` before running. If pointed at a database without `_test` or `_it`, it fails loudly to prevent accidental data destruction.

---

## 4. Test Verification Status Matrix

| Component / Test Suite | Status | Execution Detail |
|---|---|---|
| **Frontend Unit Tests** | **VERIFIED (PASSED)** | **559 passed, 0 failed, 0 skipped** across all test files via `npm test`. |
| **Frontend Type Checking** | **VERIFIED (PASSED)** | `tsc --noEmit` exited with code `0`. Zero type errors. |
| **Frontend Production Build** | **VERIFIED (PASSED)** | `vite build` produced optimized bundle with no warnings or broken imports. |
| **Backend Java 21 Build** | **VERIFIED (PASSED)** | `mvn test-compile` passed with `BUILD SUCCESS`. |
| **Local PostgreSQL Integration Tests** | **SKIPPED (OPT-IN)** | Skipped locally because `TIMEFLOW_TEST_DATABASE_URL` is unset. |
| **Remote Supabase PostgreSQL Migrations** | **UNVERIFIED** | Must be verified during live deployment against remote Supabase database. |
| **Render Reverse Proxy IP Resolution** | **UNVERIFIED** | Requires live deployment on Render to confirm `TIMEFLOW_TRUSTED_PROXY_HOPS=3` with real traffic. |
| **Cross-Origin Vercel-to-Render HTTPS** | **UNVERIFIED** | Requires both live production endpoints to confirm CORS preflight and cookie/header transport. |
