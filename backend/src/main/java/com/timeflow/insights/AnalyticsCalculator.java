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

    public record DayScheduleStreakInput(
            LocalDate date,
            int totalPersonal,
            int completedPersonal,
            boolean hasRemainingInProgressOrPending
    ) {
        public boolean hasEligibleActivities() {
            return totalPersonal > 0;
        }

        public int completionPercentage() {
            return totalPersonal <= 0 ? 0 : (int) Math.round((completedPersonal * 100.0) / totalPersonal);
        }

        public boolean isSuccessful() {
            return totalPersonal > 0 && (completedPersonal * 100 >= totalPersonal * 80);
        }
    }

    public record ScheduleStreakResult(
            int currentStreak,
            int longestStreak,
            int totalSuccessfulDays,
            int todayCompletionPercentage,
            int todayTotalPersonal,
            int todayCompletedPersonal
    ) {}

    /**
     * Computes Schedule Streak from chronological per-day Personal Activity counts.
     * - Successful day: completedPersonal / totalPersonal >= 80%.
     * - Days with 0 eligible Personal Activities do not break the streak.
     * - Future dates (> today) are ignored.
     * - Today in progress (not yet finalized) does not prematurely break the streak.
     */
    public static ScheduleStreakResult computeScheduleStreak(
            List<DayScheduleStreakInput> daysAscending,
            LocalDate today) {
        if (daysAscending == null || daysAscending.isEmpty()) {
            return new ScheduleStreakResult(0, 0, 0, 0, 0, 0);
        }
        int longest = 0;
        int running = 0;
        int totalSuccessful = 0;
        int todayPct = 0;
        int todayTotal = 0;
        int todayCompleted = 0;

        List<DayScheduleStreakInput> eligiblePastAndToday = daysAscending.stream()
                .filter(d -> d.date() != null && !d.date().isAfter(today))
                .sorted(Comparator.comparing(DayScheduleStreakInput::date))
                .toList();

        for (DayScheduleStreakInput d : eligiblePastAndToday) {
            if (d.date().equals(today)) {
                todayTotal = d.totalPersonal();
                todayCompleted = d.completedPersonal();
                todayPct = d.completionPercentage();
            }
            if (!d.hasEligibleActivities()) {
                continue;
            }
            if (d.isSuccessful()) {
                totalSuccessful++;
                running++;
                if (running > longest) {
                    longest = running;
                }
            } else if (d.date().equals(today) && d.hasRemainingInProgressOrPending()) {
                // Today is still in progress: do not prematurely break the streak
                continue;
            } else {
                running = 0;
            }
        }

        return new ScheduleStreakResult(
                running,
                longest,
                totalSuccessful,
                todayPct,
                todayTotal,
                todayCompleted
        );
    }

    public record PeriodMetricComparison(
            double current,
            double previous,
            Double absoluteChange,
            Double percentageChange,
            String direction,
            boolean available,
            boolean hasCurrentData,
            boolean hasPreviousData,
            String unit
    ) {}

    public static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    /**
     * Compares a metric across two equivalent periods without dividing by zero or inventing
     * misleading changes when either period has no eligible data.
     */
    public static PeriodMetricComparison compareMetric(
            double current,
            double previous,
            boolean hasCurrentData,
            boolean hasPreviousData,
            String unit) {
        double curr = round1(current);
        double prev = round1(previous);
        boolean available = hasCurrentData && hasPreviousData;
        if (!available) {
            return new PeriodMetricComparison(curr, prev, null, null, "unavailable", false, hasCurrentData, hasPreviousData, unit);
        }
        double abs = round1(curr - prev);
        Double pct = prev > 0.0 ? round1(((curr - prev) / prev) * 100.0) : null;
        String dir = abs > 0.0 ? "up" : (abs < 0.0 ? "down" : "neutral");
        return new PeriodMetricComparison(curr, prev, abs, pct, dir, true, true, true, unit);
    }

    public record TimeOfDayWindow(String key, String label, int order) {}

    private static final TimeOfDayWindow MORNING = new TimeOfDayWindow("morning", "Morning (5am–12pm)", 0);
    private static final TimeOfDayWindow AFTERNOON = new TimeOfDayWindow("afternoon", "Afternoon (12pm–5pm)", 1);
    private static final TimeOfDayWindow EVENING = new TimeOfDayWindow("evening", "Evening (5pm–9pm)", 2);
    private static final TimeOfDayWindow NIGHT = new TimeOfDayWindow("night", "Night (9pm–5am)", 3);

    /**
     * Classifies a scheduled HH:mm start time into consistent time-of-day windows.
     */
    public static TimeOfDayWindow timeOfDayWindow(String startTime) {
        if (startTime == null || startTime.length() < 2) return MORNING;
        try {
            int hour = Integer.parseInt(startTime.substring(0, 2));
            if (hour >= 5 && hour < 12) return MORNING;
            if (hour >= 12 && hour < 17) return AFTERNOON;
            if (hour >= 17 && hour < 21) return EVENING;
            return NIGHT;
        } catch (NumberFormatException ignored) {
            return MORNING;
        }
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
