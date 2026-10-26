package com.timeflow.insights;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Shared analytics arithmetic. Planned time is timetable duration;
 * actual time is summed time-record minutes. The two are never mixed.
 */
public final class AnalyticsCalculator {
    private AnalyticsCalculator() {}

    public record DayActual(LocalDate date, int actualMinutes) {
        public String fullDayName() {
            return date.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        }
    }

    /** Hours to one decimal, matching the existing API (minutes / 60). */
    public static double hours(int minutes) {
        return Math.round(minutes / 6.0) / 10.0;
    }

    public static int completionPercentage(int completed, int total) {
        return total == 0 ? 0 : completed * 100 / total;
    }

    public static int plannedVsActualRatio(int actualMinutes, int plannedMinutes) {
        return plannedMinutes == 0 ? 0 : actualMinutes * 100 / plannedMinutes;
    }

    public static int consistencyScore(int productiveDays, int windowDays) {
        if (windowDays <= 0) return 0;
        return productiveDays * 100 / windowDays;
    }

    public static boolean isProductive(int actualMinutes) {
        return actualMinutes > 0;
    }

    /** Highest actual minutes; ties go to the earlier date. Null when nothing was tracked. */
    public static DayActual mostProductiveDay(List<DayActual> days) {
        return days.stream()
                .filter(d -> d.actualMinutes() > 0)
                .sorted(Comparator.comparingInt(DayActual::actualMinutes).reversed()
                        .thenComparing(DayActual::date))
                .findFirst()
                .orElse(null);
    }
}
