package com.timeflow.insights;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class AnalyticsCalculatorTest {
    @Test
    void emptyDataIsZeroAndNoWeekday() {
        assertEquals(0, AnalyticsCalculator.hours(0));
        assertEquals(0, AnalyticsCalculator.completionPercentage(0, 0));
        assertEquals(0, AnalyticsCalculator.plannedVsActualRatio(0, 0));
        assertEquals(0, AnalyticsCalculator.consistencyScore(0, 7));
        assertFalse(AnalyticsCalculator.isProductive(0));
        assertNull(AnalyticsCalculator.mostProductiveDay(List.of()));
        assertNull(AnalyticsCalculator.mostProductiveDay(List.of(
                new AnalyticsCalculator.DayActual(LocalDate.of(2026, 9, 14), 0),
                new AnalyticsCalculator.DayActual(LocalDate.of(2026, 9, 15), 0)
        )));
    }

    @Test
    void oneCompletedTaskDoesNotCountAsActualTime() {
        assertEquals(0, AnalyticsCalculator.hours(0));
        assertEquals(100, AnalyticsCalculator.completionPercentage(1, 1));
        assertFalse(AnalyticsCalculator.isProductive(0));
    }

    @Test
    void multipleCompletedTasksUseRealCounts() {
        assertEquals(50, AnalyticsCalculator.completionPercentage(1, 2));
        assertEquals(100, AnalyticsCalculator.completionPercentage(3, 3));
    }

    @Test
    void actualMinutesConvertToHoursWithoutInventingPlanned() {
        assertEquals(1.5, AnalyticsCalculator.hours(90));
        assertEquals(1.0, AnalyticsCalculator.hours(60));
        assertEquals(50, AnalyticsCalculator.plannedVsActualRatio(30, 60));
        assertEquals(0, AnalyticsCalculator.plannedVsActualRatio(90, 0));
    }

    @Test
    void scheduledTimetableMinutesStaySeparateFromActual() {
        int planned = 120;
        int actual = 45;
        assertEquals(2.0, AnalyticsCalculator.hours(planned));
        assertEquals(0.8, AnalyticsCalculator.hours(actual));
        assertEquals(37, AnalyticsCalculator.plannedVsActualRatio(actual, planned));
    }

    @Test
    void mostProductiveDayUsesHighestActualMinutes() {
        var mon = new AnalyticsCalculator.DayActual(LocalDate.of(2026, 9, 14), 30);
        var tue = new AnalyticsCalculator.DayActual(LocalDate.of(2026, 9, 15), 90);
        var wed = new AnalyticsCalculator.DayActual(LocalDate.of(2026, 9, 16), 60);
        var best = AnalyticsCalculator.mostProductiveDay(List.of(mon, tue, wed));
        assertEquals(LocalDate.of(2026, 9, 15), best.date());
        assertEquals("Tuesday", best.fullDayName());
        assertEquals(90, best.actualMinutes());
    }

    @Test
    void tiedProductiveDaysPickEarlierDate() {
        var mon = new AnalyticsCalculator.DayActual(LocalDate.of(2026, 9, 14), 60);
        var wed = new AnalyticsCalculator.DayActual(LocalDate.of(2026, 9, 16), 60);
        var best = AnalyticsCalculator.mostProductiveDay(List.of(wed, mon));
        assertEquals(LocalDate.of(2026, 9, 14), best.date());
        assertEquals("Monday", best.fullDayName());
    }

    @Test
    void missingOptionalActualIsNotProductive() {
        assertFalse(AnalyticsCalculator.isProductive(0));
        assertEquals(0, AnalyticsCalculator.consistencyScore(0, 1));
    }

    @Test
    void consistencyIsShareOfDaysWithLoggedTime() {
        assertEquals(0, AnalyticsCalculator.consistencyScore(0, 7));
        assertEquals(14, AnalyticsCalculator.consistencyScore(1, 7));
        assertEquals(100, AnalyticsCalculator.consistencyScore(7, 7));
        assertEquals(0, AnalyticsCalculator.consistencyScore(3, 0));
    }

    @Test
    void noFakeTuesdayWhenThereIsNoData() {
        assertNull(AnalyticsCalculator.mostProductiveDay(List.of()));
    }

    @Test
    void scheduleAdherenceWeightsDoneAndDelayedAndHandlesZeroTotal() {
        assertEquals(0, AnalyticsCalculator.scheduleAdherencePercentage(0, 0, 0));
        // 5 personal activities: 3 done, 1 delayed, 1 not done -> (3 + 0.5) / 5 = 70%
        assertEquals(70, AnalyticsCalculator.scheduleAdherencePercentage(3, 1, 5));
        assertEquals(100, AnalyticsCalculator.scheduleAdherencePercentage(3, 0, 3));
    }

    @Test
    void meaningfulConsistencyReflectsScheduleAndTaskAdherenceWithoutRequiringTimer() {
        // Critical example: 3h planned, all completed, 0 tracked time -> 100% consistency
        var crit = AnalyticsCalculator.meaningfulConsistency(List.of(
                new AnalyticsCalculator.DayConsistencyInput(LocalDate.of(2026, 9, 15), 2, 2, 0, 0, 0, 0)
        ));
        assertEquals(100, crit.score());
        assertEquals(1, crit.activeDays());
        assertEquals(1, crit.evaluatedDays());

        // 1 active day + 6 unscheduled days -> 100% on active days (not 14%)
        var oneOfSevenUnscheduled = AnalyticsCalculator.meaningfulConsistency(List.of(
                new AnalyticsCalculator.DayConsistencyInput(LocalDate.of(2026, 9, 15), 1, 1, 0, 1, 1, 0)
        ));
        assertEquals(100, oneOfSevenUnscheduled.score());

        // 7 scheduled days, only 1 completed -> 14%
        var sevenScheduled = AnalyticsCalculator.meaningfulConsistency(List.of(
                new AnalyticsCalculator.DayConsistencyInput(LocalDate.of(2026, 9, 9), 1, 1, 0, 0, 0, 0),
                new AnalyticsCalculator.DayConsistencyInput(LocalDate.of(2026, 9, 10), 1, 0, 0, 0, 0, 0),
                new AnalyticsCalculator.DayConsistencyInput(LocalDate.of(2026, 9, 11), 1, 0, 0, 0, 0, 0),
                new AnalyticsCalculator.DayConsistencyInput(LocalDate.of(2026, 9, 12), 1, 0, 0, 0, 0, 0),
                new AnalyticsCalculator.DayConsistencyInput(LocalDate.of(2026, 9, 13), 1, 0, 0, 0, 0, 0),
                new AnalyticsCalculator.DayConsistencyInput(LocalDate.of(2026, 9, 14), 1, 0, 0, 0, 0, 0),
                new AnalyticsCalculator.DayConsistencyInput(LocalDate.of(2026, 9, 15), 1, 0, 0, 0, 0, 0)
        ));
        assertEquals(14, sevenScheduled.score());
        assertEquals(1, sevenScheduled.activeDays());
        assertEquals(7, sevenScheduled.evaluatedDays());
    }

    @Test
    void scheduleStreakFollows80PercentRuleZeroDaySkipFutureIgnoreAndTodayInProgress() {
        LocalDate today = LocalDate.of(2026, 9, 15);
        var res = AnalyticsCalculator.computeScheduleStreak(List.of(
                // 2 days ago: 5/5 = 100% -> streak 1
                new AnalyticsCalculator.DayScheduleStreakInput(today.minusDays(4), 5, 5, false),
                // 3 days ago: 3/4 = 75% (< 80%) -> resets streak to 0
                new AnalyticsCalculator.DayScheduleStreakInput(today.minusDays(3), 4, 3, false),
                // 2 days ago: 4/5 = 80% (exact 80%) -> streak 1
                new AnalyticsCalculator.DayScheduleStreakInput(today.minusDays(2), 5, 4, false),
                // yesterday: 0 eligible personal activities -> does not break streak
                new AnalyticsCalculator.DayScheduleStreakInput(today.minusDays(1), 0, 0, false),
                // today: still in progress (1/3 so far, pending remaining) -> does not prematurely break streak
                new AnalyticsCalculator.DayScheduleStreakInput(today, 3, 1, true),
                // future date: must be ignored
                new AnalyticsCalculator.DayScheduleStreakInput(today.plusDays(1), 1, 0, false)
        ), today);

        assertEquals(1, res.currentStreak());
        assertEquals(1, res.longestStreak());
        assertEquals(2, res.totalSuccessfulDays());
        assertEquals(33, res.todayCompletionPercentage());
    }

    @Test
    void compareMetricHandlesPositiveNegativeNeutralZeroAndUnavailableCases() {
        var up = AnalyticsCalculator.compareMetric(80, 50, true, true, "%");
        assertTrue(up.available());
        assertEquals(30.0, up.absoluteChange());
        assertEquals(60.0, up.percentageChange());
        assertEquals("up", up.direction());

        var down = AnalyticsCalculator.compareMetric(40, 80, true, true, "%");
        assertTrue(down.available());
        assertEquals(-40.0, down.absoluteChange());
        assertEquals(-50.0, down.percentageChange());
        assertEquals("down", down.direction());

        var flat = AnalyticsCalculator.compareMetric(75, 75, true, true, "%");
        assertTrue(flat.available());
        assertEquals(0.0, flat.absoluteChange());
        assertEquals(0.0, flat.percentageChange());
        assertEquals("neutral", flat.direction());

        var prevZero = AnalyticsCalculator.compareMetric(5.0, 0.0, true, true, "h");
        assertTrue(prevZero.available());
        assertEquals(5.0, prevZero.absoluteChange());
        assertNull(prevZero.percentageChange());
        assertEquals("up", prevZero.direction());

        var noPrev = AnalyticsCalculator.compareMetric(80, 0, true, false, "%");
        assertFalse(noPrev.available());
        assertNull(noPrev.absoluteChange());
        assertNull(noPrev.percentageChange());
        assertEquals("unavailable", noPrev.direction());

        var noCurr = AnalyticsCalculator.compareMetric(0, 80, false, true, "%");
        assertFalse(noCurr.available());
        assertEquals("unavailable", noCurr.direction());
    }

    @Test
    void timeOfDayWindowClassifiesConsistentStartTimeBoundaries() {
        assertEquals("morning", AnalyticsCalculator.timeOfDayWindow("05:00").key());
        assertEquals("morning", AnalyticsCalculator.timeOfDayWindow("11:59").key());
        assertEquals("afternoon", AnalyticsCalculator.timeOfDayWindow("12:00").key());
        assertEquals("afternoon", AnalyticsCalculator.timeOfDayWindow("16:59").key());
        assertEquals("evening", AnalyticsCalculator.timeOfDayWindow("17:00").key());
        assertEquals("evening", AnalyticsCalculator.timeOfDayWindow("20:59").key());
        assertEquals("night", AnalyticsCalculator.timeOfDayWindow("21:00").key());
        assertEquals("night", AnalyticsCalculator.timeOfDayWindow("04:59").key());
    }
}
