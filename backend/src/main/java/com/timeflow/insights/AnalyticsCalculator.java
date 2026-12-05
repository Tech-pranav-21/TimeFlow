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

    /**
     * Schedule adherence percentage for Personal Activities:
     * Done = 100% credit, Delayed = 50% credit, Not Done / Pending = 0% credit.
     */
    public static int scheduleAdherencePercentage(int completed, int delayed, int totalPersonal) {
        if (totalPersonal <= 0) return 0;
        return (int) Math.round(scheduleAdherenceRatio(completed, delayed, totalPersonal) * 100.0);
    }

    public static double scheduleAdherenceRatio(int completed, int delayed, int totalPersonal) {
        if (totalPersonal <= 0) return 0.0;
        double weighted = Math.max(0, completed) + 0.5 * Math.max(0, delayed);
        return Math.min(1.0, weighted / totalPersonal);
    }

    public record DayConsistencyInput(
            LocalDate date,
            int personalTotal,
            int personalCompleted,
            int personalDelayed,
            int tasksTotal,
            int tasksCompleted,
            int actualMinutes
    ) {}

    public record ConsistencyResult(int score, int activeDays, int evaluatedDays) {}

    /**
     * Meaningful consistency across evaluated days (days with scheduled personal
     * activities, tasks, or tracked time). Measures average daily schedule adherence
     * and task completion, rather than penalizing unscheduled rest days or requiring
     * Global Timer when activities were completed without the timer.
     */
    public static ConsistencyResult meaningfulConsistency(List<DayConsistencyInput> days) {
        if (days == null || days.isEmpty()) {
            return new ConsistencyResult(0, 0, 0);
        }
        int evaluatedDays = 0;
        int activeDays = 0;
        double totalScore = 0.0;
        for (DayConsistencyInput d : days) {
            boolean hasSchedule = d.personalTotal() > 0;
            boolean hasTasks = d.tasksTotal() > 0;
            boolean hasActual = d.actualMinutes() > 0;
            if (!hasSchedule && !hasTasks && !hasActual) {
                continue;
            }
            evaluatedDays++;
            Double scheduleScore = hasSchedule
                    ? scheduleAdherenceRatio(d.personalCompleted(), d.personalDelayed(), d.personalTotal())
                    : null;
            Double taskScore = hasTasks
                    ? Math.min(1.0, (double) Math.max(0, d.tasksCompleted()) / d.tasksTotal())
                    : null;
            double dayScore;
            if (scheduleScore != null && taskScore != null) {
                dayScore = (scheduleScore + taskScore) / 2.0;
            } else if (scheduleScore != null) {
                dayScore = scheduleScore;
            } else if (taskScore != null) {
                dayScore = taskScore;
            } else {
                dayScore = 1.0;
            }
            if (dayScore > 0.0) {
                activeDays++;
            }
            totalScore += dayScore;
        }
        int score = evaluatedDays == 0 ? 0 : (int) Math.round((totalScore * 100.0) / evaluatedDays);
        return new ConsistencyResult(score, activeDays, evaluatedDays);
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
