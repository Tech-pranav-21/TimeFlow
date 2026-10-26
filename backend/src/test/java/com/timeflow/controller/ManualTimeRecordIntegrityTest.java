package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;

/**
 * Issue 15: a manually-logged time record must represent the date the user
 * actually selected - the stored startTime/endTime must fall on that date
 * (in the app's configured timezone), not on whatever day the HTTP request
 * happened to arrive. Before this fix, TimeTrackingController.from() defaulted
 * startTime/endTime to Instant.now() whenever the request omitted them - which
 * the manual-entry UI always does, since it only collects a date and a
 * duration, no time-of-day. Logging time for a past date therefore silently
 * stored today's timestamp instead of the selected date's.
 *
 * Uses a fixed non-UTC, non-machine-local zone ("Asia/Kolkata", the same
 * convention already used elsewhere in this test suite) so results never
 * depend on the machine running the tests.
 */
class ManualTimeRecordIntegrityTest {

    static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    TimeRecordRepository records;
    ActiveTimerRepository timers;
    CategoryRepository categories;
    TaskRepository tasks;
    TimetableEntryRepository entries;
    TimeTrackingController controller;

    AppUser userA;
    AppUser userB;

    @BeforeEach
    void setup() {
        records = mock(TimeRecordRepository.class);
        timers = mock(ActiveTimerRepository.class);
        categories = mock(CategoryRepository.class);
        tasks = mock(TaskRepository.class);
        entries = mock(TimetableEntryRepository.class);
        controller = new TimeTrackingController(records, timers, categories, tasks, entries, ZONE.getId());

        userA = user("usera@example.com", "usera");
        userB = user("userb@example.com", "userb");

        when(records.save(any())).thenAnswer(inv -> {
            TimeRecord t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(timers.save(any())).thenAnswer(inv -> {
            ActiveTimer t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
    }

    // ---------- helpers ----------

    static AppUser user(String email, String username) {
        AppUser u = new AppUser(email, username, "hash");
        u.id = UUID.randomUUID();
        return u;
    }

    static Map<String, Object> manualRecord(String title, String date, int actualMinutes, int plannedMinutes) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("title", title);
        r.put("date", date);
        r.put("actualMinutes", actualMinutes);
        r.put("plannedMinutes", plannedMinutes);
        return r;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> body(ResponseEntity<?> resp) {
        return (Map<String, Object>) resp.getBody();
    }

    // ---------- A. Manual record for today ----------

    @Test
    void manualRecordForTodayIsConsistent() {
        LocalDate today = LocalDate.now(ZONE);
        ResponseEntity<?> resp = controller.add(userA, manualRecord("Reading", today.toString(), 30, 30));
        assertEquals(201, resp.getStatusCode().value());

        Map<String, Object> out = body(resp);
        assertEquals(today.toString(), out.get("date"));
        Instant startTime = Instant.parse((String) out.get("startTime"));
        assertEquals(today, startTime.atZone(ZONE).toLocalDate(), "startTime must fall on today in the app's timezone");
    }

    // ---------- B. Manual record for a past date ----------

    @Test
    void manualRecordForPastDateIsAnchoredToThatDateNotToday() {
        LocalDate pastDate = LocalDate.parse("2026-01-10"); // clearly before "today" in this test environment
        ResponseEntity<?> resp = controller.add(userA, manualRecord("Offline reading", pastDate.toString(), 45, 45));
        assertEquals(201, resp.getStatusCode().value());

        Map<String, Object> out = body(resp);
        assertEquals(pastDate.toString(), out.get("date"));

        Instant startTime = Instant.parse((String) out.get("startTime"));
        Instant endTime = Instant.parse((String) out.get("endTime"));
        assertEquals(pastDate, startTime.atZone(ZONE).toLocalDate(),
                "regression check: startTime must belong to the selected past date, not the real current date");
        assertEquals(pastDate, endTime.atZone(ZONE).toLocalDate());
    }

    // ---------- C. Manual record for a future date (the API does not block this) ----------

    @Test
    void manualRecordForFutureDateIsAcceptedAndConsistent() {
        LocalDate futureDate = LocalDate.parse("2027-03-01");
        ResponseEntity<?> resp = controller.add(userA, manualRecord("Planned prep", futureDate.toString(), 20, 20));
        assertEquals(201, resp.getStatusCode().value());

        Map<String, Object> out = body(resp);
        assertEquals(futureDate.toString(), out.get("date"));
        Instant startTime = Instant.parse((String) out.get("startTime"));
        assertEquals(futureDate, startTime.atZone(ZONE).toLocalDate());
    }

    // ---------- D. Selected date and stored timestamp remain consistent ----------

    @Test
    void selectedDateAndStoredStartTimeAlwaysAgree() {
        for (String date : List.of("2025-12-25", "2026-02-28", "2026-09-17", "2026-11-30")) {
            ResponseEntity<?> resp = controller.add(userA, manualRecord("Task", date, 15, 15));
            Map<String, Object> out = body(resp);
            Instant startTime = Instant.parse((String) out.get("startTime"));
            assertEquals(LocalDate.parse(date), startTime.atZone(ZONE).toLocalDate(),
                    "date=" + date + " must match startTime's calendar date");
        }
    }

    @Test
    void explicitStartTimeInconsistentWithDateIsRejected() {
        Map<String, Object> r = manualRecord("Bad request", "2026-09-10", 30, 30);
        // A startTime that actually falls on a different date than the one selected.
        r.put("startTime", "2026-09-17T09:00:00Z");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> controller.add(userA, r));
        assertEquals("startTime must fall on the selected date", ex.getMessage());
        verify(records, never()).save(any());
    }

    @Test
    void explicitEndTimeBeforeStartTimeIsRejected() {
        Map<String, Object> r = manualRecord("Bad request", "2026-09-10", 30, 30);
        r.put("startTime", "2026-09-10T10:00:00Z");
        r.put("endTime", "2026-09-10T09:00:00Z");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> controller.add(userA, r));
        assertEquals("endTime must not be before startTime", ex.getMessage());
    }

    // ---------- E. Duration/minutes remain unchanged ----------

    @Test
    void actualAndPlannedMinutesAreStoredExactlyAsSubmitted() {
        ResponseEntity<?> resp = controller.add(userA, manualRecord("Deep work", "2026-06-01", 37, 50));
        Map<String, Object> out = body(resp);
        assertEquals(37, out.get("actualMinutes"));
        assertEquals(50, out.get("plannedMinutes"));

        // Derived endTime must be exactly startTime + actualMinutes.
        Instant startTime = Instant.parse((String) out.get("startTime"));
        Instant endTime = Instant.parse((String) out.get("endTime"));
        assertEquals(37, Duration.between(startTime, endTime).toMinutes());
    }

    // ---------- F. Analytics assigns the record to the selected date ----------
    // Analytics (InsightsController) buckets TimeRecords with TimeRecordRepository.
    // findByUserIdAndDateBetween, which filters on the entity's `date` column - so
    // "assigned to the selected date" means the persisted `date` field must exactly
    // equal what the user picked, independent of the (now-corrected) timestamp.

    @Test
    void persistedDateFieldExactlyMatchesSelectedDateForAnalyticsBucketing() {
        LocalDate selected = LocalDate.parse("2026-04-05");
        ResponseEntity<?> resp = controller.add(userA, manualRecord("Study", selected.toString(), 25, 25));
        Map<String, Object> out = body(resp);
        assertEquals(selected.toString(), out.get("date"));
    }

    // ---------- G. Another user's records cannot be affected ----------

    @Test
    void manualRecordsAreScopedToTheAuthenticatedUserOnly() {
        ResponseEntity<?> respA = controller.add(userA, manualRecord("A's session", "2026-05-01", 30, 30));
        ResponseEntity<?> respB = controller.add(userB, manualRecord("B's session", "2026-05-01", 30, 30));

        // Verify each save() call carried the correct owning user.
        ArgumentCaptor<TimeRecord> saved = ArgumentCaptor.forClass(TimeRecord.class);
        verify(records, times(2)).save(saved.capture());
        List<TimeRecord> savedRecords = saved.getAllValues();
        assertEquals(userA.id, savedRecords.get(0).user.id);
        assertEquals(userB.id, savedRecords.get(1).user.id);

        Map<String, Object> outA = body(respA);
        Map<String, Object> outB = body(respB);
        assertEquals(userA.id.toString(), outA.get("userId"));
        assertEquals(userB.id.toString(), outB.get("userId"));
        assertNotEquals(outA.get("id"), outB.get("id"));
    }

    @Test
    void deletingAnotherUsersRecordIsRejected() {
        UUID recordId = UUID.randomUUID();
        when(records.findByIdAndUserId(recordId, userB.id)).thenReturn(Optional.empty());

        assertThrows(NoSuchElementException.class, () -> controller.delete(userB, recordId));
        verify(records, never()).delete(any());
    }

    @Test
    void ownerCanDeleteTheirOwnRecord() {
        UUID recordId = UUID.randomUUID();
        TimeRecord existing = new TimeRecord();
        existing.id = recordId;
        existing.user = userA;
        when(records.findByIdAndUserId(recordId, userA.id)).thenReturn(Optional.of(existing));

        Map<String, Object> result = controller.delete(userA, recordId);
        assertEquals(true, result.get("success"));
        verify(records).delete(existing);
    }

    // ---------- H. Existing timer-generated records continue working ----------

    @Test
    void timerStopStillProducesConsistentRecordUnaffectedByManualEntryFix() {
        when(timers.findByUserId(userA.id)).thenReturn(Optional.empty());
        Map<String, Object> startBody = new LinkedHashMap<>();
        startBody.put("title", "Live session");
        startBody.put("plannedMinutes", 25);
        Map<String, Object> started = controller.start(userA, startBody);
        Instant actualStart = Instant.parse((String) started.get("startTime"));

        ArgumentCaptor<ActiveTimer> timerCaptor = ArgumentCaptor.forClass(ActiveTimer.class);
        verify(timers).save(timerCaptor.capture());
        ActiveTimer savedTimer = timerCaptor.getValue();
        when(timers.findByUserId(userA.id)).thenReturn(Optional.of(savedTimer));

        Map<String, Object> stopped = controller.stop(userA, null);

        // date must be "today" (in app zone) - the timer-stop path is untouched
        // by this fix and must keep working exactly as before.
        assertEquals(LocalDate.now(ZONE).toString(), stopped.get("date"));
        assertEquals(iso(actualStart), stopped.get("startTime"));
        assertNotNull(stopped.get("endTime"));
        assertTrue((int) stopped.get("actualMinutes") >= 0);
    }

    static String iso(Instant i) {
        return i.toString();
    }

    // ---------- I. Existing API behavior remains compatible where possible ----------

    @Test
    void omittingDateStillDefaultsToToday() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("title", "No date given");
        r.put("actualMinutes", 10);
        r.put("plannedMinutes", 10);

        ResponseEntity<?> resp = controller.add(userA, r);
        Map<String, Object> out = body(resp);
        assertEquals(LocalDate.now(ZONE).toString(), out.get("date"));
    }

    @Test
    void explicitConsistentStartTimeIsHonoredAsGiven() {
        Map<String, Object> r = manualRecord("Custom timestamp", "2026-09-10", 30, 30);
        r.put("startTime", "2026-09-10T04:30:00Z"); // 10:00 IST on the same calendar date
        r.put("endTime", "2026-09-10T05:00:00Z");

        ResponseEntity<?> resp = controller.add(userA, r);
        Map<String, Object> out = body(resp);
        assertEquals("2026-09-10T04:30:00Z", out.get("startTime"));
        assertEquals("2026-09-10T05:00:00Z", out.get("endTime"));
    }

    // ---------- Timezone-specific behavior (must not depend on the test machine's zone) ----------

    @Test
    void startOfDayIsComputedInTheConfiguredTimezoneNotUtc() {
        // 2026-09-10 00:00 in Asia/Kolkata (UTC+5:30) is 2026-09-09T18:30:00Z in UTC.
        // If the fix ever used UTC (or the JVM's default zone) instead of the
        // configured app.timezone, this would fail.
        ResponseEntity<?> resp = controller.add(userA, manualRecord("Zone check", "2026-09-10", 10, 10));
        Map<String, Object> out = body(resp);
        assertEquals("2026-09-09T18:30:00Z", out.get("startTime"));
    }
}
