package com.timeflow.controller;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the weekday-matching logic that month rollover relies on: a
 * weekday's pattern must be applied to every matching date in the target
 * month (e.g. a Tuesday pattern must land on every Tuesday), no more and no
 * fewer, with no duplicates.
 */
class TimetableControllerRolloverDatesTest {

    @Test
    void dowMatchesFrontendConvention() {
        // Sunday=0 ... Saturday=6, matching DAY_LABELS in TimetableView.tsx
        assertEquals(0, TimetableController.dow(LocalDate.of(2026, 3, 1))); // Sunday
        assertEquals(1, TimetableController.dow(LocalDate.of(2026, 3, 2))); // Monday
        assertEquals(2, TimetableController.dow(LocalDate.of(2026, 3, 3))); // Tuesday
        assertEquals(6, TimetableController.dow(LocalDate.of(2026, 3, 7))); // Saturday
    }

    @Test
    void everyWeekdayOfTheMonthIsMatchedExactlyOnce() {
        YearMonth[] months = {
                YearMonth.of(2026, 1),  // 31-day month
                YearMonth.of(2026, 2),  // 28-day, non-leap
                YearMonth.of(2028, 2),  // 29-day, leap
                YearMonth.of(2026, 4),  // 30-day month
                YearMonth.of(2026, 6),  // month used by the rollover scenario below
        };

        for (YearMonth ym : months) {
            for (int day = 0; day <= 6; day++) {
                List<LocalDate> matches = TimetableController.matchingDays(ym, day);

                // Independently walk the whole month and collect the same weekday
                List<LocalDate> expected = new ArrayList<>();
                for (LocalDate d = ym.atDay(1); !d.isAfter(ym.atEndOfMonth()); d = d.plusDays(1)) {
                    if (TimetableController.dow(d) == day) expected.add(d);
                }

                assertEquals(expected, matches, "mismatch for " + ym + " day " + day);
                for (LocalDate d : matches) {
                    assertEquals(day, TimetableController.dow(d), "returned date not on requested weekday");
                    assertEquals(ym, YearMonth.from(d), "returned date outside target month");
                }
                assertEquals(matches.size(), matches.stream().distinct().count(), "duplicate dates returned");
            }
        }
    }

    @Test
    void tuesdayPatternHitsEveryTuesdayOfNextMonth() {
        // June 2026 is a month whose Tuesdays fall on 2, 9, 16, 23, 30 -
        // the exact example given for the rollover requirement.
        YearMonth nextMonth = YearMonth.of(2026, 6);
        List<LocalDate> tuesdays = TimetableController.matchingDays(nextMonth, 2);

        assertEquals(
                List.of(
                        LocalDate.of(2026, 6, 2),
                        LocalDate.of(2026, 6, 9),
                        LocalDate.of(2026, 6, 16),
                        LocalDate.of(2026, 6, 23),
                        LocalDate.of(2026, 6, 30)
                ),
                tuesdays
        );
    }
}
