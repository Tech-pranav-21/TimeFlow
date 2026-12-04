# TimeFlow — Stage 2C Phase 2 Test Stability Report

**Date:** 2026-12-04  
**Subject:** Investigation and resolution of `PostgresSchedulerLeaseServiceTest.restartCanRecoverAnExpiredLeaseAndCompletionIsIdempotent` failure during the full backend Maven test suite.

---

## 1. Root Cause Analysis

1. **What failed:**
   - `PostgresSchedulerLeaseServiceTest.restartCanRecoverAnExpiredLeaseAndCompletionIsIdempotent` threw `java.util.NoSuchElementException: No value present` at line 89 (`secondInstance.claim(...).orElseThrow()`).
2. **Why it failed in the full test suite (and passed in isolation):**
   - `PostgresNotificationIntegrationTest` (which runs earlier in the same Surefire JVM) boots a full `@SpringBootTest` `ApplicationContext` where `@EnableScheduling` is active on `TimeFlowApplication`.
   - Spring's `TestContextManager` caches that `ApplicationContext` for the remainder of the Maven Surefire JVM run, so `NotificationSchedulerService.scheduledEvaluation()` (`@Scheduled(fixedDelayString = "${app.notifications.scheduler.rate-ms:60000}")`) continues firing every 60 seconds on the cached `scheduling-1` background thread.
   - `NotificationSchedulerService` claims the lease row with `job_name = 'notification-reminder-evaluation'` in `scheduler_job_leases`.
   - Previously, `PostgresSchedulerLeaseServiceTest` also used `job_name = 'notification-reminder-evaluation'`. During the ~2m40s full test run, the cached `scheduling-1` thread fired right between `PostgresSchedulerLeaseServiceTest` expiring the lease (`UPDATE scheduler_job_leases SET locked_until = clock_timestamp() - interval '1 second'`) and `secondInstance.claim(...)`, legitimately claiming the expired lease and causing `secondInstance.claim(...)` to return `Optional.empty()`.
3. **Classification:**
   - **Test-environment / cross-test interference**, **not** a production concurrency or timing bug in `SchedulerLeaseService`. `SchedulerLeaseService` behaved exactly as designed by allowing only one worker to claim the expired lease.

---

## 2. Targeted Correction

- **File modified:** `backend/src/test/java/com/timeflow/postgres/PostgresSchedulerLeaseServiceTest.java`
- **Change:** Replaced the production job name `"notification-reminder-evaluation"` with a dedicated test job name `TEST_JOB_NAME = "postgres-lease-service-test-job"`, and scoped the `SELECT count(*) FROM scheduler_job_leases` assertion in `staleWorkerCannotCompleteAReclaimedLease()` to `WHERE job_name = '" + TEST_JOB_NAME + "'`.
- **Production code / schema / Phase 2 UI:** Unchanged (`SchedulerLeaseService`, `NotificationSchedulerService`, Flyway migrations, and frontend files untouched).

---

## 3. Final Test Results

1. **Targeted test (`PostgresSchedulerLeaseServiceTest`):**
   - Command: `$env:TIMEFLOW_OTP_SECRET="..."; mvn -f backend/pom.xml test "-Dtest=PostgresSchedulerLeaseServiceTest"`
   - Result: **4/4 passed** (`Failures: 0, Errors: 0, Skipped: 0`).
2. **Complete backend test suite (`mvn -f backend/pom.xml test`):**
   - Command: `$env:TIMEFLOW_OTP_SECRET="..."; mvn -f backend/pom.xml test`
   - Result: **1,084/1,084 passed** (`Failures: 0, Errors: 0, Skipped: 0`, `BUILD SUCCESS` in 02:47 min).

---

## 4. Restrictions Confirmation

- No scheduler redesign, no production code changes, no Phase 2 UI changes, no database migrations, no Phase 3/4 work, no GitHub push, and no deployment occurred.
