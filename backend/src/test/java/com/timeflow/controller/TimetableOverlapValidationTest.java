package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.timetable.AvailableSlotsService;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Issue 14: a user's timetable must never contain two entries in the same
 * effective schedule that overlap in time. Entries that only touch at a
 * boundary (one ends exactly when the other starts) are explicitly allowed.
 *
 * Covers weekday patterns (POST /weekday-pattern), date overrides
 * (POST /date-override), the holiday schedule template (POST /holiday), and
 * single-entry add/update (POST /entry, PUT /entry/{id}) - every place the
 * controller can persist a startTime/endTime pair. Called directly against
 * TimetableController with mocked repositories, the same style already used
 * by OwnershipValidationTest, so no Spring context is needed.
 */
class TimetableOverlapValidationTest {

    TimetableMonthRepository months;
    CategoryRepository categories;
    HolidayScheduleRepository holidays;
    HolidayOverrideRepository overrides;
    AvailableSlotsService availableSlotsService;
    TimetableController controller;

    AppUser userA;
    AppUser userB;

    @BeforeEach
    void setup() {
        months = mock(TimetableMonthRepository.class);
        categories = mock(CategoryRepository.class);
        holidays = mock(HolidayScheduleRepository.class);
        overrides = mock(HolidayOverrideRepository.class);
        availableSlotsService = mock(AvailableSlotsService.class);
        controller = new TimetableController(months, categories, holidays, overrides, availableSlotsService, "Asia/Kolkata");

        userA = user("usera@example.com", "usera");
        userB = user("userb@example.com", "userb");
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

    Map<String, Object> patternRequest(String month, int dayOfWeek, List<Map<String, Object>> items) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("month", month);
        r.put("dayOfWeek", dayOfWeek);
        r.put("patternItems", items);
        return r;
    }

    Map<String, Object> overrideRequest(String month, String date, List<Map<String, Object>> entries) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("month", month);
        r.put("date", date);
        r.put("entries", entries);
        return r;
    }

    Map<String, Object> holidayRequest(List<Map<String, Object>> entries) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("entries", entries);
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

    // ---------- 1. Non-overlapping entries are accepted ----------

    @Test
    void nonOverlappingDateOverrideEntriesAreAccepted() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        stubMonth(userA, "2026-11", m);

        Map<String, Object> result = controller.override(userA, overrideRequest(
                "2026-11", "2026-11-10",
                List.of(item("Gym", "07:00", "08:00"), item("Work", "09:00", "17:00"))));

        assertNotNull(result);
        assertEquals(2, m.entries.size());
    }

    // ---------- 2. Exact boundary entries are accepted ----------

    @Test
    void touchingBoundaryEntriesAreAccepted() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        stubMonth(userA, "2026-11", m);

        // 09:00-10:00 and 10:00-11:00 touch at the boundary; must NOT be rejected.
        controller.override(userA, overrideRequest(
                "2026-11", "2026-11-10",
                List.of(item("Focus block", "09:00", "10:00"), item("Standup", "10:00", "11:00"))));

        assertEquals(2, m.entries.size());
    }

    // ---------- 3. Partial overlap is rejected ----------

    @Test
    void partialOverlapInDateOverrideIsRejected() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        stubMonth(userA, "2026-11", m);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                controller.override(userA, overrideRequest(
                        "2026-11", "2026-11-10",
                        List.of(item("A", "09:00", "11:00"), item("B", "10:00", "12:00")))));

        assertTrue(ex.getMessage().toLowerCase().contains("overlap"));
        assertEquals(0, m.entries.size(), "rejected entries must not be persisted");
    }

    @Test
    void oneMinutePartialOverlapIsRejected() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        stubMonth(userA, "2026-11", m);

        assertThrows(IllegalArgumentException.class, () ->
                controller.override(userA, overrideRequest(
                        "2026-11", "2026-11-10",
                        List.of(item("A", "09:00", "10:00"), item("B", "09:59", "11:00")))));
    }

    // ---------- 4. Full containment overlap is rejected ----------

    @Test
    void fullContainmentOverlapIsRejected() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        stubMonth(userA, "2026-11", m);

        assertThrows(IllegalArgumentException.class, () ->
                controller.override(userA, overrideRequest(
                        "2026-11", "2026-11-10",
                        List.of(item("Outer", "09:00", "12:00"), item("Inner", "10:00", "11:00")))));
    }

    // ---------- 5. Updating an existing entry with itself is allowed ----------

    @Test
    void updatingEntryWithUnchangedTimesDoesNotRejectAsSelfOverlap() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        LocalDate date = LocalDate.parse("2026-11-10");
        TimetableEntry entry = new TimetableEntry(m, date, "Focus", "09:00", "10:00", null, null, true);
        entry.id = UUID.randomUUID();
        m.entries.add(entry);
        stubMonth(userA, "2026-11", m);

        // Re-submitting the exact same range would trivially "overlap itself"
        // if the entry being edited were not excluded from the check.
        Map<String, Object> updates = new LinkedHashMap<>();
        updates.put("startTime", "09:00");
        updates.put("endTime", "10:00");
        Map<String, Object> result = assertDoesNotThrow(() ->
                controller.updateEntry(userA, entry.id, updateEntryRequest("2026-11", updates)));

        assertEquals("09:00", result.get("startTime"));
        assertEquals("10:00", result.get("endTime"));
    }

    @Test
    void updatingEntryToNewNonConflictingTimesIsAllowed() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        LocalDate date = LocalDate.parse("2026-11-10");
        TimetableEntry entry = new TimetableEntry(m, date, "Focus", "09:00", "10:00", null, null, true);
        entry.id = UUID.randomUUID();
        TimetableEntry sibling = new TimetableEntry(m, date, "Lunch", "12:00", "13:00", null, null, true);
        sibling.id = UUID.randomUUID();
        m.entries.add(entry);
        m.entries.add(sibling);
        stubMonth(userA, "2026-11", m);

        Map<String, Object> updates = new LinkedHashMap<>();
        updates.put("startTime", "10:00"); // now touches sibling's neighbor range only at boundaries
        updates.put("endTime", "11:30");
        Map<String, Object> result = assertDoesNotThrow(() ->
                controller.updateEntry(userA, entry.id, updateEntryRequest("2026-11", updates)));

        assertEquals("11:30", result.get("endTime"));
    }

    // ---------- 6. Updating an entry to overlap another entry is rejected ----------

    @Test
    void updatingEntryToOverlapAnotherEntryIsRejected() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        LocalDate date = LocalDate.parse("2026-11-10");
        TimetableEntry entry = new TimetableEntry(m, date, "Focus", "09:00", "10:00", null, null, true);
        entry.id = UUID.randomUUID();
        TimetableEntry sibling = new TimetableEntry(m, date, "Lunch", "12:00", "13:00", null, null, true);
        sibling.id = UUID.randomUUID();
        m.entries.add(entry);
        m.entries.add(sibling);
        stubMonth(userA, "2026-11", m);

        Map<String, Object> updates = new LinkedHashMap<>();
        updates.put("startTime", "11:30");
        updates.put("endTime", "12:30"); // now overlaps Lunch (12:00-13:00)

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                controller.updateEntry(userA, entry.id, updateEntryRequest("2026-11", updates)));
        assertTrue(ex.getMessage().toLowerCase().contains("overlap"));

        // Original entry must be untouched after the rejected update.
        assertEquals("09:00", entry.startTime);
        assertEquals("10:00", entry.endTime);
    }

    // ---------- 7. Weekday-pattern overlap is rejected ----------

    @Test
    void weekdayPatternOverlapIsRejected() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        stubMonth(userA, "2026-11", m);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                controller.pattern(userA, patternRequest(
                        "2026-11", 2,
                        List.of(item("Standup", "09:00", "11:00"), item("Sync", "10:00", "10:30")))));

        assertTrue(ex.getMessage().toLowerCase().contains("overlap"));
        assertTrue(m.patterns.isEmpty(), "no pattern should be persisted when rejected");
    }

    @Test
    void weekdayPatternWithoutOverlapIsAccepted() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        stubMonth(userA, "2026-11", m);

        Map<String, Object> result = controller.pattern(userA, patternRequest(
                "2026-11", 2,
                List.of(item("Standup", "09:00", "09:30"), item("Deep work", "09:30", "12:00"))));

        assertNotNull(result);
        assertEquals(1, m.patterns.size());
        assertEquals(2, m.patterns.get(0).items.size());
    }

    // ---------- 8. Date-override overlap is rejected ----------
    // (see partialOverlapInDateOverrideIsRejected / fullContainmentOverlapIsRejected above,
    // which exercise this endpoint directly)

    // ---------- 9. Holiday-schedule overlap is rejected ----------

    @Test
    void holidayScheduleOverlapIsRejected() {
        when(holidays.findByUserId(userA.id)).thenReturn(Optional.of(new HolidaySchedule(userA)));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                controller.holidayUpdate(userA, holidayRequest(
                        List.of(item("Relax", "10:00", "12:00"), item("Walk", "11:00", "13:00")))));

        assertTrue(ex.getMessage().toLowerCase().contains("overlap"));
        verify(holidays, never()).saveAndFlush(any());
    }

    @Test
    void holidayScheduleStartEndValidationStillEnforced() {
        // The holiday endpoint previously had no startTime/endTime check at all;
        // confirm it now rejects an invalid range the same way the other
        // timetable-entry collections already do.
        when(holidays.findByUserId(userA.id)).thenReturn(Optional.of(new HolidaySchedule(userA)));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                controller.holidayUpdate(userA, holidayRequest(
                        List.of(item("Bad range", "10:00", "10:00")))));

        assertEquals("endTime must be after startTime", ex.getMessage());
    }

    @Test
    void holidayScheduleWithoutOverlapIsAccepted() {
        HolidaySchedule hs = new HolidaySchedule(userA);
        when(holidays.findByUserId(userA.id)).thenReturn(Optional.of(hs));
        when(holidays.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> result = controller.holidayUpdate(userA, holidayRequest(
                List.of(item("Relax", "10:00", "12:00"), item("Walk", "12:00", "13:00"))));

        assertNotNull(result);
        assertEquals(2, hs.entries.size());
    }

    // ---------- 10. Cross-user timetable entries do not interfere ----------

    @Test
    void crossUserEntriesDoNotInterfereWithOverlapCheck() {
        TimetableMonth monthA = new TimetableMonth(userA, "2026-11");
        TimetableMonth monthB = new TimetableMonth(userB, "2026-11");
        stubMonth(userA, "2026-11", monthA);
        stubMonth(userB, "2026-11", monthB);

        // User A books 09:00-10:00 on the date.
        controller.override(userA, overrideRequest(
                "2026-11", "2026-11-10", List.of(item("A's meeting", "09:00", "10:00"))));

        // User B books the exact same time slot on the exact same date. This must
        // succeed - User A's entries must never be consulted for User B's overlap check.
        Map<String, Object> result = assertDoesNotThrow(() -> controller.override(userB, overrideRequest(
                "2026-11", "2026-11-10", List.of(item("B's meeting", "09:00", "10:00")))));

        assertNotNull(result);
        assertEquals(1, monthA.entries.size());
        assertEquals(1, monthB.entries.size());
        assertEquals("A's meeting", monthA.entries.get(0).title);
        assertEquals("B's meeting", monthB.entries.get(0).title);
    }

    @Test
    void crossUserEntriesDoNotInterfereWithSingleEntryAdd() {
        TimetableMonth monthA = new TimetableMonth(userA, "2026-11");
        TimetableMonth monthB = new TimetableMonth(userB, "2026-11");
        TimetableEntry existingA = new TimetableEntry(monthA, LocalDate.parse("2026-11-12"), "A's block", "14:00", "15:00", null, null, true);
        existingA.id = UUID.randomUUID();
        monthA.entries.add(existingA);
        stubMonth(userA, "2026-11", monthA);
        stubMonth(userB, "2026-11", monthB);

        // User B adds an entry at the exact same time User A already has one -
        // must succeed since it is checked only against User B's own month.
        Map<String, Object> result = assertDoesNotThrow(() -> controller.add(userB,
                addEntryRequest("2026-11", "2026-11-12", item("B's block", "14:00", "15:00"))));

        assertNotNull(result);
        assertEquals(1, monthB.entries.size());
    }

    // ---------- 11. Existing start/end validation still works ----------

    @Test
    void startEqualsEndStillRejectedOnDateOverride() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        stubMonth(userA, "2026-11", m);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                controller.override(userA, overrideRequest(
                        "2026-11", "2026-11-10", List.of(item("Bad", "10:00", "10:00")))));
        assertEquals("endTime must be after startTime", ex.getMessage());
    }

    @Test
    void startAfterEndStillRejectedOnSingleEntryAdd() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        stubMonth(userA, "2026-11", m);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                controller.add(userA, addEntryRequest("2026-11", "2026-11-10", item("Bad", "10:00", "09:00"))));
        assertEquals("endTime must be after startTime", ex.getMessage());
    }

    @Test
    void startEqualsEndStillRejectedOnUpdate() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        LocalDate date = LocalDate.parse("2026-11-10");
        TimetableEntry entry = new TimetableEntry(m, date, "Focus", "09:00", "10:00", null, null, true);
        entry.id = UUID.randomUUID();
        m.entries.add(entry);
        stubMonth(userA, "2026-11", m);

        Map<String, Object> updates = new LinkedHashMap<>();
        updates.put("startTime", "10:00");
        updates.put("endTime", "10:00");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                controller.updateEntry(userA, entry.id, updateEntryRequest("2026-11", updates)));
        assertEquals("endTime must be after startTime", ex.getMessage());
    }

    // ---------- extra coverage: single-entry add (POST /entry) against existing entries ----------

    @Test
    void addingOneOffEntryThatOverlapsExistingEntryIsRejected() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        LocalDate date = LocalDate.parse("2026-11-10");
        TimetableEntry existing = new TimetableEntry(m, date, "Standup", "09:00", "09:30", null, null, false);
        existing.id = UUID.randomUUID();
        m.entries.add(existing);
        stubMonth(userA, "2026-11", m);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                controller.add(userA, addEntryRequest("2026-11", "2026-11-10", item("Overlaps standup", "09:15", "09:45"))));

        assertTrue(ex.getMessage().toLowerCase().contains("overlap"));
        assertEquals(1, m.entries.size(), "the rejected entry must not be added");
    }

    @Test
    void addingOneOffEntryThatDoesNotOverlapIsAccepted() {
        TimetableMonth m = new TimetableMonth(userA, "2026-11");
        LocalDate date = LocalDate.parse("2026-11-10");
        TimetableEntry existing = new TimetableEntry(m, date, "Standup", "09:00", "09:30", null, null, false);
        existing.id = UUID.randomUUID();
        m.entries.add(existing);
        stubMonth(userA, "2026-11", m);

        Map<String, Object> result = controller.add(userA,
                addEntryRequest("2026-11", "2026-11-10", item("After standup", "09:30", "10:00")));

        assertNotNull(result);
        assertEquals(2, m.entries.size());
    }
}
