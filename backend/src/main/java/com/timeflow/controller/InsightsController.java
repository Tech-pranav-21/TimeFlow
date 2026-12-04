package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.insights.AnalyticsCalculator;
import com.timeflow.insights.AnalyticsCalculator.DayActual;
import com.timeflow.repository.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
@Transactional(readOnly = true)
public class InsightsController extends ApiSupport {
    final TaskRepository tasks;
    final TimeRecordRepository records;
    final TimetableMonthRepository months;
    final CategoryRepository categories;
    final RoadmapRepository roadmaps;
    final HolidayScheduleRepository holidays;
    final HolidayOverrideRepository holidayOverrides;
    final DesignatedHolidayDateRepository designatedHolidayDates;
    final ZoneId zone;

    public InsightsController(
            TaskRepository t,
            TimeRecordRepository r,
            TimetableMonthRepository m,
            CategoryRepository c,
            RoadmapRepository rm,
            HolidayScheduleRepository h,
            HolidayOverrideRepository ho,
            DesignatedHolidayDateRepository dhd,
            @Value("${app.timezone}") String timezone) {
        this.tasks = t;
        this.records = r;
        this.months = m;
        this.categories = c;
        this.roadmaps = rm;
        this.holidays = h;
        this.holidayOverrides = ho;
        this.designatedHolidayDates = dhd;
        this.zone = ZoneId.of(timezone);
    }

    @GetMapping("/api/dashboard")
    public Map<String, Object> dashboard(@AuthenticationPrincipal AppUser u, @RequestParam(required = false) String date) {
        AppUser user = me(u);
        LocalDate d = date == null ? LocalDate.now(zone) : LocalDate.parse(date);

        List<Task> today = tasks.findByUserIdAndDateBetween(user.id, d, d);
        List<TimeRecord> rec = records.findByUserIdAndDateBetween(user.id, d, d);

        boolean isHolidayToday = holidayOverrides.findByUserIdAndDate(user.id, d)
                .map(h -> h.useHolidaySchedule)
                .orElse(false);

        List<Map<String, Object>> todaySchedule = getScheduleForDate(user, d);
        int completed = (int) today.stream().filter(t -> "completed".equals(t.status)).count();
        int planned = getEffectivePlannedMinutes(user, d);
        int actual = rec.stream().mapToInt(x -> x.actualMinutes).sum();

        // Calculate active activity based on current time
        LocalTime nowTime = LocalTime.now(zone);
        String nowStr = nowTime.truncatedTo(ChronoUnit.MINUTES).toString();
        Map<String, Object> currentActivity = null;
        for (Map<String, Object> item : todaySchedule) {
            String start = (String) item.get("startTime");
            String end = (String) item.get("endTime");
            if (start != null && end != null && nowStr.compareTo(start) >= 0 && nowStr.compareTo(end) < 0) {
                int rem = (int) Math.max(0, Duration.between(nowTime, LocalTime.parse(end)).toMinutes());
                currentActivity = m(
                        "type", "timetable",
                        "title", item.get("title"),
                        "timeRange", start + " - " + end,
                        "category", item.get("category"),
                        "isHolidaySchedule", isHolidayToday,
                        "remainingMinutes", rem
                );
                break;
            }
        }

        // Monthly statistics for the current month
        YearMonth ym = YearMonth.from(d);
        List<Task> monthTasks = tasks.findByUserIdAndDateBetween(user.id, ym.atDay(1), ym.atEndOfMonth());
        List<TimeRecord> monthRecs = records.findByUserIdAndDateBetween(user.id, ym.atDay(1), ym.atEndOfMonth());
        int mDone = (int) monthTasks.stream().filter(t -> "completed".equals(t.status)).count();
        int mActual = monthRecs.stream().mapToInt(x -> x.actualMinutes).sum();

        // Check if tomorrow needs a holiday prompt - only if tomorrow is one of the
        // user's designated holiday dates (Settings), not merely because it's tomorrow.
        LocalDate tomorrow = d.plusDays(1);
        Map<String, Object> holidayPrompt = null;
        if (designatedHolidayDates.existsByUserIdAndDate(user.id, tomorrow)) {
            Optional<HolidayOverride> tomHo = holidayOverrides.findByUserIdAndDate(user.id, tomorrow);
            if (tomHo.isEmpty() || !tomHo.get().promptAnswered) {
                holidayPrompt = m("date", tomorrow.toString(), "alreadyAnswered", false);
            }
        }

        // Check whether the current month has no timetable yet while the previous
        // month has a real weekly pattern to offer continuing - i.e. a rollover
        // decision is still needed. This only reads existing timetable data; the
        // actual rollover is still performed exclusively by POST /api/timetable/rollover.
        Map<String, Object> monthRolloverPrompt = null;
        boolean currentMonthHasTimetable = months.findByUserIdAndMonthAndType(user.id, ym.toString(), "normal").isPresent();
        if (!currentMonthHasTimetable) {
            YearMonth previousYm = ym.minusMonths(1);
            boolean previousMonthHasPattern = months.findByUserIdAndMonthAndType(user.id, previousYm.toString(), "normal")
                    .map(pm -> pm.patterns.stream().anyMatch(p -> !p.items.isEmpty()))
                    .orElse(false);
            if (previousMonthHasPattern) {
                monthRolloverPrompt = m("currentMonth", previousYm.toString(), "nextMonth", ym.toString());
            }
        }

        List<Map<String, Object>> weeklyProd = weekDays(user, d);
        long prodDaysThisWeek = weeklyProd.stream().filter(x -> Boolean.TRUE.equals(x.get("isProductive"))).count();
        long totalDaysTracked = records.findByUserIdOrderByDateDescStartTimeDesc(user.id).stream()
                .map(r -> r.date)
                .distinct()
                .count();

        return m(
                "currentDate", d.toString(),
                "currentTime", nowStr,
                "currentActivity", currentActivity,
                "todaySchedule", todaySchedule,
                "isHolidayToday", isHolidayToday,
                "holidayPromptNeededForTomorrow", holidayPrompt,
                "monthRolloverPromptNeeded", monthRolloverPrompt,
                "todayTasks", today.stream().map(this::task).toList(),
                "completedTasksCount", completed,
                "totalTasksCount", today.size(),
                "completionPercentage", AnalyticsCalculator.completionPercentage(completed, today.size()),
                "plannedTimeMinutes", planned,
                "actualTimeMinutes", actual,
                "plannedVsActualRatio", AnalyticsCalculator.plannedVsActualRatio(actual, planned),
                "todayRecords", rec.stream().map(this::timeRecordSummary).toList(),
                "timeSpentByCategory", byCategory(user, rec),
                "weeklyProductivity", weeklyProd,
                "monthlyProductivity", m(
                        "month", ym.toString(),
                        "totalHours", AnalyticsCalculator.hours(mActual),
                        "completedTasks", mDone,
                        "completionPercentage", AnalyticsCalculator.completionPercentage(mDone, monthTasks.size())
                ),
                "roadmapProgress", roadmaps.findByUserIdOrderByCreatedAtDesc(user.id).stream().map(r -> m(
                        "roadmapTitle", r.title,
                        "totalTopics", r.topics.size(),
                        "completedTopics", r.topics.stream().filter(t -> "completed".equals(t.status)).count(),
                        "percentage", r.topics.isEmpty() ? 0 : r.topics.stream().filter(t -> "completed".equals(t.status)).count() * 100 / r.topics.size()
                )).toList(),
                "consistency", m(
                        "productiveDaysThisWeek", prodDaysThisWeek,
                        "totalDaysTracked", totalDaysTracked,
                        "currentStreak", calculateStreak(user, d),
                        "days", weeklyProd
                )
        );
    }

    @GetMapping("/api/analytics/daily")
    public Map<String, Object> daily(@AuthenticationPrincipal AppUser u, @RequestParam(required = false) String date) {
        AppUser user = me(u);
        LocalDate d = date == null ? LocalDate.now(zone) : LocalDate.parse(date);
        List<Task> ts = tasks.findByUserIdAndDateBetween(user.id, d, d);
        List<TimeRecord> rs = records.findByUserIdAndDateBetween(user.id, d, d);

        int done = (int) ts.stream().filter(t -> "completed".equals(t.status)).count();
        int actual = rs.stream().mapToInt(x -> x.actualMinutes).sum();
        int planned = getEffectivePlannedMinutes(user, d);

        return m(
                "date", d.toString(),
                "timeSpentMinutes", actual,
                "tasksCompleted", done,
                "totalTasks", ts.size(),
                "completionPercentage", AnalyticsCalculator.completionPercentage(done, ts.size()),
                "plannedMinutes", planned,
                "actualMinutes", actual,
                "mostProductiveDay", actual > 0 ? d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH) : null,
                "consistencyScore", AnalyticsCalculator.consistencyScore(AnalyticsCalculator.isProductive(actual) ? 1 : 0, 1),
                "categoryDistribution", categoryMinutes(user, rs)
        );
    }

    @GetMapping("/api/analytics/weekly")
    public Map<String, Object> weekly(@AuthenticationPrincipal AppUser u, @RequestParam(required = false) String endDate) {
        AppUser user = me(u);
        LocalDate end = endDate == null ? LocalDate.now(zone) : LocalDate.parse(endDate);
        LocalDate start = end.minusDays(6);

        List<Map<String, Object>> days = new ArrayList<>();
        List<DayActual> actualByDay = new ArrayList<>();
        int plan = 0, act = 0, done = 0, totalTasks = 0;

        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            int p = getEffectivePlannedMinutes(user, d);
            List<TimeRecord> dayRecs = records.findByUserIdAndDateBetween(user.id, d, d);
            List<Task> dayTasks = tasks.findByUserIdAndDateBetween(user.id, d, d);
            int a = dayRecs.stream().mapToInt(x -> x.actualMinutes).sum();
            int td = (int) dayTasks.stream().filter(t -> "completed".equals(t.status)).count();

            plan += p;
            act += a;
            done += td;
            totalTasks += dayTasks.size();
            actualByDay.add(new DayActual(d, a));

            days.add(m(
                    "day", d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                    "date", d.toString(),
                    "plannedMinutes", p,
                    "actualMinutes", a,
                    "plannedHours", AnalyticsCalculator.hours(p),
                    "actualHours", AnalyticsCalculator.hours(a),
                    "tasksDone", td,
                    "isProductive", AnalyticsCalculator.isProductive(a)
            ));
        }

        DayActual best = AnalyticsCalculator.mostProductiveDay(actualByDay);
        long productiveDays = days.stream().filter(x -> Boolean.TRUE.equals(x.get("isProductive"))).count();
        List<TimeRecord> weekRecs = records.findByUserIdAndDateBetween(user.id, start, end);

        return m(
                "weekLabel", start + " to " + end,
                "totalHours", AnalyticsCalculator.hours(act),
                "tasksCompleted", done,
                "totalTasks", totalTasks,
                "plannedMinutes", plan,
                "actualMinutes", act,
                "plannedHours", AnalyticsCalculator.hours(plan),
                "actualHours", AnalyticsCalculator.hours(act),
                "scheduleCompletionRate", AnalyticsCalculator.plannedVsActualRatio(act, plan),
                "productiveDaysCount", productiveDays,
                "consistencyScore", AnalyticsCalculator.consistencyScore((int) productiveDays, 7),
                "mostProductiveDay", best == null ? null : best.fullDayName(),
                "categoryDistribution", categoryMinutes(user, weekRecs),
                "dailyData", days
        );
    }

    @GetMapping("/api/analytics/monthly")
    public Map<String, Object> monthly(@AuthenticationPrincipal AppUser u, @RequestParam(required = false) String month) {
        AppUser user = me(u);
        YearMonth ym = YearMonth.parse(month == null ? YearMonth.now(zone).toString() : month);

        List<Task> ts = tasks.findByUserIdAndDateBetween(user.id, ym.atDay(1), ym.atEndOfMonth());
        List<TimeRecord> rs = records.findByUserIdAndDateBetween(user.id, ym.atDay(1), ym.atEndOfMonth());

        int actual = rs.stream().mapToInt(x -> x.actualMinutes).sum();
        int planned = 0;
        int done = (int) ts.stream().filter(t -> "completed".equals(t.status)).count();
        int productiveDays = 0;

        List<Map<String, Object>> trend = new ArrayList<>();
        List<DayActual> actualByDay = new ArrayList<>();
        for (int i = 1; i <= ym.lengthOfMonth(); i++) {
            LocalDate d = ym.atDay(i);
            int a = records.findByUserIdAndDateBetween(user.id, d, d).stream().mapToInt(x -> x.actualMinutes).sum();
            int p = getEffectivePlannedMinutes(user, d);
            planned += p;
            if (AnalyticsCalculator.isProductive(a)) productiveDays++;
            actualByDay.add(new DayActual(d, a));
            trend.add(m(
                    "date", d.toString(),
                    "plannedMinutes", p,
                    "actualMinutes", a,
                    "hours", AnalyticsCalculator.hours(a),
                    "plannedHours", AnalyticsCalculator.hours(p),
                    "tasksDone", tasks.findByUserIdAndDateBetween(user.id, d, d).stream().filter(t -> "completed".equals(t.status)).count()
            ));
        }

        List<DayActual> ranked = actualByDay.stream()
                .filter(x -> x.actualMinutes() > 0)
                .sorted(Comparator.comparingInt(DayActual::actualMinutes).reversed().thenComparing(DayActual::date))
                .limit(3)
                .toList();

        return m(
                "month", ym.toString(),
                "totalProductiveHours", AnalyticsCalculator.hours(actual),
                "completedTasks", done,
                "totalTasks", ts.size(),
                "completionPercentage", AnalyticsCalculator.completionPercentage(done, ts.size()),
                "timeByCategory", categoryHours(user, rs),
                "trendDays", trend,
                "mostProductiveDays", ranked.stream().map(x -> m(
                        "date", x.date().toString(),
                        "dayName", x.fullDayName(),
                        "hours", AnalyticsCalculator.hours(x.actualMinutes()),
                        "actualMinutes", x.actualMinutes()
                )).toList(),
                "mostProductiveDay", ranked.isEmpty() ? null : ranked.get(0).fullDayName(),
                "plannedMinutes", planned,
                "actualMinutes", actual,
                "plannedHours", AnalyticsCalculator.hours(planned),
                "actualHours", AnalyticsCalculator.hours(actual),
                "consistencyScore", AnalyticsCalculator.consistencyScore(productiveDays, ym.lengthOfMonth()),
                "scheduleFollowingPerformance", AnalyticsCalculator.plannedVsActualRatio(actual, planned)
        );
    }

    private List<Map<String, Object>> getScheduleForDate(AppUser u, LocalDate d) {
        Optional<HolidayOverride> ho = holidayOverrides.findByUserIdAndDate(u.id, d);
        if (ho.isPresent() && ho.get().useHolidaySchedule) {
            HolidaySchedule hs = holidays.findByUserId(u.id).orElse(null);
            if (hs != null && !hs.entries.isEmpty()) {
                return hs.entries.stream().map(e -> m(
                        "id", id(e.id),
                        "dayOfWeek", d.getDayOfWeek().getValue() % 7,
                        "date", d.toString(),
                        "title", e.title,
                        "startTime", e.startTime,
                        "endTime", e.endTime,
                        "categoryId", e.category == null ? null : id(e.category.id),
                        "category", e.category == null ? null : m(
                                "id", id(e.category.id),
                                "name", e.category.name,
                                "color", e.category.color,
                                "icon", e.category.icon
                        ),
                        "description", e.description,
                        "isOverride", true
                )).toList();
            }
        }
        return monthEntries(u, d).stream().map(this::entry).toList();
    }

    private int getEffectivePlannedMinutes(AppUser u, LocalDate d) {
        Optional<HolidayOverride> ho = holidayOverrides.findByUserIdAndDate(u.id, d);
        if (ho.isPresent() && ho.get().useHolidaySchedule) {
            HolidaySchedule hs = holidays.findByUserId(u.id).orElse(null);
            if (hs != null && !hs.entries.isEmpty()) {
                return hs.entries.stream()
                        .mapToInt(e -> (int) Duration.between(LocalTime.parse(e.startTime), LocalTime.parse(e.endTime)).toMinutes())
                        .sum();
            }
        }
        return monthEntries(u, d).stream().mapToInt(this::minutes).sum();
    }

    private List<TimetableEntry> monthEntries(AppUser u, LocalDate d) {
        return months.findByUserIdAndMonthAndType(u.id, d.toString().substring(0, 7), "normal")
                .map(x -> x.entries.stream()
                        .filter(e -> e.date.equals(d))
                        .sorted(Comparator.comparing(e -> e.startTime))
                        .toList())
                .orElse(List.of());
    }

    private int minutes(TimetableEntry e) {
        return (int) Duration.between(LocalTime.parse(e.startTime), LocalTime.parse(e.endTime)).toMinutes();
    }

    private Map<String, Object> entry(TimetableEntry e) {
        return m(
                "id", id(e.id),
                "dayOfWeek", e.dayOfWeek,
                "date", e.date.toString(),
                "title", e.title,
                "startTime", e.startTime,
                "endTime", e.endTime,
                "categoryId", e.category == null ? null : id(e.category.id),
                "category", e.category == null ? null : m(
                        "id", id(e.category.id),
                        "name", e.category.name,
                        "color", e.category.color,
                        "icon", e.category.icon
                ),
                "description", e.description,
                "isOverride", e.isOverride
        );
    }

    private Map<String, Object> task(Task t) {
        return m(
                "id", id(t.id),
                "title", t.title,
                "date", t.date.toString(),
                "status", t.status,
                "priority", t.priority,
                "categoryId", t.category == null ? null : id(t.category.id)
        );
    }

    private Map<String, Object> timeRecordSummary(TimeRecord r) {
        return m(
                "id", id(r.id),
                "title", r.title,
                "startTime", iso(r.startTime),
                "endTime", iso(r.endTime),
                "actualMinutes", r.actualMinutes,
                "categoryId", r.category == null ? null : id(r.category.id)
        );
    }

    private List<Map<String, Object>> weekDays(AppUser u, LocalDate end) {
        List<Map<String, Object>> x = new ArrayList<>();
        for (LocalDate d = end.minusDays(6); !d.isAfter(end); d = d.plusDays(1)) {
            int a = records.findByUserIdAndDateBetween(u.id, d, d).stream().mapToInt(r -> r.actualMinutes).sum();
            x.add(m(
                    "dayName", d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                    "date", d.toString(),
                    "productiveHours", AnalyticsCalculator.hours(a),
                    "tasksCompleted", tasks.findByUserIdAndDateBetween(u.id, d, d).stream().filter(t -> "completed".equals(t.status)).count(),
                    "isProductive", AnalyticsCalculator.isProductive(a)
            ));
        }
        return x;
    }

    private int calculateStreak(AppUser user, LocalDate today) {
        int streak = 0;
        LocalDate check = today;
        int todayMins = records.findByUserIdAndDateBetween(user.id, check, check).stream().mapToInt(r -> r.actualMinutes).sum();
        if (todayMins > 0) {
            streak++;
            check = check.minusDays(1);
        } else {
            check = check.minusDays(1);
        }
        while (true) {
            int mins = records.findByUserIdAndDateBetween(user.id, check, check).stream().mapToInt(r -> r.actualMinutes).sum();
            if (mins > 0) {
                streak++;
                check = check.minusDays(1);
            } else {
                break;
            }
        }
        return streak;
    }

    private List<Map<String, Object>> byCategory(AppUser u, List<TimeRecord> rs) {
        return categories.findByUserIdOrderByName(u.id).stream().map(c -> m(
                "category", m(
                        "id", id(c.id),
                        "userId", id(u.id),
                        "name", c.name,
                        "color", c.color,
                        "icon", c.icon,
                        "createdAt", iso(c.createdAt)
                ),
                "minutes", rs.stream().filter(r -> r.category != null && r.category.id.equals(c.id)).mapToInt(r -> r.actualMinutes).sum()
        )).filter(x -> ((Number) x.get("minutes")).intValue() > 0).toList();
    }

    private List<Map<String, Object>> categoryMinutes(AppUser u, List<TimeRecord> rs) {
        return byCategory(u, rs).stream().map(x -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> c = (Map<String, Object>) x.get("category");
            return m(
                    "name", c.get("name"),
                    "color", c.get("color"),
                    "minutes", x.get("minutes")
            );
        }).toList();
    }

    private List<Map<String, Object>> categoryHours(AppUser u, List<TimeRecord> rs) {
        return categoryMinutes(u, rs).stream().map(x -> m(
                "name", x.get("name"),
                "color", x.get("color"),
                "minutes", x.get("minutes"),
                "hours", AnalyticsCalculator.hours(((Number) x.get("minutes")).intValue())
        )).toList();
    }
}
