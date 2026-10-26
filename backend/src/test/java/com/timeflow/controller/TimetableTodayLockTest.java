package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.timetable.AvailableSlotsService;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Issue 20: `forceAllowToday` was found to be dead everywhere it appeared -
 * declared as a @RequestParam on DELETE /entry/{id} but never read in that
 * method body, and sent as a body field on four other endpoints
 * (POST /entry, PUT /entry/{id}, POST /weekday-pattern, POST /date-override)
 * that never read it either. ensureDateIsEditable() has always enforced the
 * today-lock unconditionally, with no bypass input of any kind.
 *
 * The frontend derived the value it sent from isFirstTimeSetup (itself
 * `!timetable.initialSetupCompleted`), which looked like an intentional
 * "unlock today during setup" feature - but the setup-mode banner in
 * TimetableView explicitly tells the user "Today's date is locked" during
 * setup too. So the parameter didn't correspond to any real product rule;
 * it was removed rather than wired up, per the security rule against a
 * client-controlled lock bypass.
 *
 * These tests lock down the lock's actual, unchanged behavior across every
 * write endpoint that enforces it (add, update, delete, date-override,
 * date-override/reset), confirm today's boundary is enforced the same way
 * regardless of the target month's initialSetupCompleted state, confirm
 * future and past dates are unaffected, and confirm there is no remaining
 * parameter of any kind that can bypass it. Called directly against
 * TimetableController with mocked repositories, the same style already
 * used by TimetableOverlapValidationTest, so no Spring context is needed.
 */
class TimetableTodayLockTest {

    static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    TimetableMonthRepository months;
    CategoryRepository categories;
    HolidayScheduleRepository holidays;
    HolidayOverrideRepository overrides;
    AvailableSlotsService availableSlotsService;
    TimetableController controller;

    AppUser userA;

    @BeforeEach
    void setup() {
        months = mock(TimetableMonthRepository.class);
        categories = mock(CategoryRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        overrides = mock(HolidayOverrideRepository.class);
        availableSlotsService = mock(AvailableSlotsService.class);
        controller = new TimetableController(months, categories, holidays, overrides, availableSlotsService, "Asia/Kolkata");
        userA = user("usera@example.com", "usera");
    }

    // ---------- helpers ----------

    static AppUser user(String email, String username) {
        AppUser u = new AppUser(email, username, "hash");
        u.id = UUID.randomUUID();
        return u;
    }

    static Map<String, Object> item(String title, String start, String end) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", title);
        m.put("startTime", start);
        m.put("endTime", end);
        return m;
    }

    void stubMonth(AppUser u, String month, TimetableMonth m) {
        when(months.findByUserIdAndMonthAndType(u.id, month, "normal")).thenReturn(Optional.of(m));
    }

    Map<String, Object> overrideRequest(String month, String date, List<Map<String, Object>> entries) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("month", month);
        r.put("date", date);
        r.put("entries", entries);
        return r;
    }

    Map<String, Object> resetRequest(String month, String date) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("month", month);
        r.put("date", date);
        return r;
    }

    Map<String, Object> addEntryRequest(String month, String targetDateOnly, Map<String, Object> entry) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("month", month);
        r.put("targetDateOnly", targetDateOnly);
        r.put("entry", entry);
        return r;
    }

    Map<String, Object> updateEntryRequest(String month, Map<String, Object> updates) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("month", month);
        r.put("updates", updates);
        return r;
    }

    // ---------- A. Today's lock still works, on every write endpoint ----------

    @Test
    void addingEntryForTodayIsRejected() {
        LocalDate today = LocalDate.now(ZONE);
        String month = YearMonth.from(today).toString();
        TimetableMonth m = new TimetableMonth(userA, month);
        stubMonth(userA, month, m);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                controller.add(userA, addEntryRequest(month, today.toString(), item("Gym", "07:00", "08:00"))));
        assertTrue(ex.getMessage().toLowerCase().contains("locked"));
        assertEquals(0, m.entries.size());
    }

    @Test
    void addingEntryForTodayIsRejectedDuringInitialSetupToo() {
        // isFirstTimeSetup (initialSetupCompleted == false) must not relax the lock -
        // this is the exact scenario the old dead parameter looked like it covered.
        LocalDate today = LocalDate.now(ZONE);
        String month = YearMonth.from(today).toString();
        TimetableMonth m = new TimetableMonth(userA, month);
        m.initialSetupCompleted = false;
        stubMonth(userA, month, m);

        assertThrows(IllegalArgumentException.class, () ->
                controller.add(userA, addEntryRequest(month, today.toString(), item("Gym", "07:00", "08:00"))));
    }

    @Test
    void settingDateOverrideForTodayIsRejected() {
        LocalDate today = LocalDate.now(ZONE);
        String month = YearMonth.from(today).toString();
        TimetableMonth m = new TimetableMonth(userA, month);
        stubMonth(userA, month, m);

        assertThrows(IllegalArgumentException.class, () ->
                controller.override(userA, overrideRequest(month, today.toString(), List.of(item("Gym", "07:00", "08:00")))));
    }

    @Test
    void resettingDateOverrideForTodayIsRejected() {
        LocalDate today = LocalDate.now(ZONE);
        String month = YearMonth.from(today).toString();
        TimetableMonth m = new TimetableMonth(userA, month);
        stubMonth(userA, month, m);

        assertThrows(IllegalArgumentException.class, () ->
                controller.reset(userA, resetRequest(month, today.toString())));
    }

    @Test
    void updatingEntryDatedTodayIsRejected() {
        LocalDate today = LocalDate.now(ZONE);
        String month = YearMonth.from(today).toString();
        TimetableMonth m = new TimetableMonth(userA, month);
        TimetableEntry entry = new TimetableEntry(m, today, "Focus", "09:00", "10:00", null, null, true);
        entry.id = UUID.randomUUID();
        m.entries.add(entry);
        stubMonth(userA, month, m);

        Map<String, Object> updates = new LinkedHashMap<>();
        updates.put("startTime", "11:00");
        updates.put("endTime", "12:00");

        assertThrows(IllegalArgumentException.class, () ->
                controller.updateEntry(userA, entry.id, updateEntryRequest(month, updates)));
        assertEquals("09:00", entry.startTime, "entry must be untouched after the rejected update");
    }

    @Test
    void deletingEntryDatedTodayIsRejected() {
        LocalDate today = LocalDate.now(ZONE);
        String month = YearMonth.from(today).toString();
        TimetableMonth m = new TimetableMonth(userA, month);
        TimetableEntry entry = new TimetableEntry(m, today, "Focus", "09:00", "10:00", null, null, true);
        entry.id = UUID.randomUUID();
        m.entries.add(entry);
        stubMonth(userA, month, m);

        // No parameter of any kind exists anymore that could bypass this -
        // the old forceAllowToday argument was removed from the method
        // entirely, not merely defaulted to false.
        assertThrows(IllegalArgumentException.class, () ->
                controller.deleteEntry(userA, entry.id, month));
        assertEquals(1, m.entries.size(), "entry must not be removed while today is locked");
    }

    // ---------- B. Future dates remain fully editable ----------

    @Test
    void addingEntryForAFutureDateIsAllowed() {
        String month = "2030-06";
        TimetableMonth m = new TimetableMonth(userA, month);
        stubMonth(userA, month, m);

        assertDoesNotThrow(() ->
                controller.add(userA, addEntryRequest(month, "2030-06-15", item("Gym", "07:00", "08:00"))));
        assertEquals(1, m.entries.size());
    }

    @Test
    void settingDateOverrideForAFutureDateIsAllowed() {
        String month = "2030-06";
        TimetableMonth m = new TimetableMonth(userA, month);
        stubMonth(userA, month, m);

        assertDoesNotThrow(() ->
                controller.override(userA, overrideRequest(month, "2030-06-15", List.of(item("Gym", "07:00", "08:00")))));
        assertEquals(1, m.entries.size());
    }

    @Test
    void deletingEntryForAFutureDateIsAllowed() {
        String month = "2030-06";
        TimetableMonth m = new TimetableMonth(userA, month);
        TimetableEntry entry = new TimetableEntry(m, LocalDate.parse("2030-06-15"), "Focus", "09:00", "10:00", null, null, true);
        entry.id = UUID.randomUUID();
        m.entries.add(entry);
        stubMonth(userA, month, m);

        assertDoesNotThrow(() -> controller.deleteEntry(userA, entry.id, month));
        assertEquals(0, m.entries.size());
    }

    // ---------- C. Past dates remain editable too (existing, unchanged rule) ----------

    @Test
    void addingEntryForAPastDateIsAllowed() {
        String month = "2020-01";
        TimetableMonth m = new TimetableMonth(userA, month);
        stubMonth(userA, month, m);

        assertDoesNotThrow(() ->
                controller.add(userA, addEntryRequest(month, "2020-01-15", item("Gym", "07:00", "08:00"))));
        assertEquals(1, m.entries.size());
    }

    @Test
    void settingDateOverrideForAPastDateIsAllowed() {
        String month = "2020-01";
        TimetableMonth m = new TimetableMonth(userA, month);
        stubMonth(userA, month, m);

        assertDoesNotThrow(() ->
                controller.override(userA, overrideRequest(month, "2020-01-15", List.of(item("Gym", "07:00", "08:00")))));
        assertEquals(1, m.entries.size());
    }

    // ---------- Weekday patterns were never gated by the today-lock ----------
    // pattern() never called ensureDateIsEditable, so forceAllowToday there
    // was always a no-op too; this documents the existing, unchanged behavior.

    @Test
    void weekdayPatternGenerationIsUnaffectedByTodayLock() {
        LocalDate today = LocalDate.now(ZONE);
        String month = YearMonth.from(today).toString();
        TimetableMonth m = new TimetableMonth(userA, month);
        stubMonth(userA, month, m);

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("month", month);
        r.put("dayOfWeek", TimetableController.dow(today));
        r.put("patternItems", List.of(item("Standup", "09:00", "09:30")));

        assertDoesNotThrow(() -> controller.pattern(userA, r));
    }
}
