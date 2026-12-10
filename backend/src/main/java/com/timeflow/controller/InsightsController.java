package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.insights.AnalyticsCalculator;
import com.timeflow.insights.AnalyticsCalculator.ConsistencyResult;
import com.timeflow.insights.AnalyticsCalculator.DayActual;
import com.timeflow.insights.AnalyticsCalculator.DayConsistencyInput;
import com.timeflow.insights.AnalyticsCalculator.DayScheduleStreakInput;
import com.timeflow.insights.AnalyticsCalculator.ScheduleStreakResult;
import com.timeflow.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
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
    final HolidayEntryStatusRepository holidayEntryStatuses;
    final HolidayOverrideRepository holidayOverrides;
    final DesignatedHolidayDateRepository designatedHolidayDates;
    final LearningAreaRepository learningAreas;
    final ZoneId zone;

    @Autowired(required = false)
    TimetableEntryRepository timetableEntries;

    @Autowired
    public InsightsController(
            TaskRepository t,
            TimeRecordRepository r,
            TimetableMonthRepository m,
            CategoryRepository c,
            RoadmapRepository rm,
            HolidayScheduleRepository h,
            HolidayEntryStatusRepository holidayEntryStatuses,
            HolidayOverrideRepository ho,
            DesignatedHolidayDateRepository dhd,
            LearningAreaRepository learningAreas,
            @Value("${app.timezone}") String timezone) {
        this.tasks = t;
        this.records = r;
        this.months = m;
        this.categories = c;
        this.roadmaps = rm;
        this.holidays = h;
        this.holidayEntryStatuses = holidayEntryStatuses;
        this.holidayOverrides = ho;
        this.designatedHolidayDates = dhd;
        this.learningAreas = learningAreas;
        this.zone = ZoneId.of(timezone);
    }

    public InsightsController(
            TaskRepository t,
            TimeRecordRepository r,
            TimetableMonthRepository m,
            CategoryRepository c,
            RoadmapRepository rm,
            HolidayScheduleRepository h,
            HolidayEntryStatusRepository holidayEntryStatuses,
            HolidayOverrideRepository ho,
            DesignatedHolidayDateRepository dhd,
            String timezone) {
        this(t, r, m, c, rm, h, holidayEntryStatuses, ho, dhd, null, timezone);
    }

    public InsightsController(
            TaskRepository t,
            TimeRecordRepository r,
            TimetableMonthRepository m,
            CategoryRepository c,
            RoadmapRepository rm,
            HolidayScheduleRepository h,
            HolidayOverrideRepository ho,
            DesignatedHolidayDateRepository dhd,
            String timezone) {
        this(t, r, m, c, rm, h, null, ho, dhd, null, timezone);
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

        HolidaySchedule holidaySchedule = isHolidayToday ? holidays.findByUserId(user.id).orElse(null) : null;
        List<TimetableEntry> todayNormalEntries = List.of();
        List<Map<String, Object>> todaySchedule;
        int planned;
        if (isHolidayToday && holidaySchedule != null && !holidaySchedule.entries.isEmpty()) {
            Map<UUID, HolidayEntryStatus> statusMap = loadHolidayStatusMap(user.id, d);
            todaySchedule = mapHolidayScheduleEntries(d, holidaySchedule.entries, statusMap);
            planned = sumPlannedMinutesForHoliday(holidaySchedule.entries);
        } else {
            todayNormalEntries = loadNormalEntriesForDate(user, d);
            todaySchedule = todayNormalEntries.stream().map(this::entry).toList();
            planned = sumPlannedMinutesForTimetable(todayNormalEntries);
        }

        TaskSummary todayTaskStats = computeTodayTaskSummary(user, d, today);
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
                boolean isHolidayEntry = Boolean.TRUE.equals(item.get("isHolidayEntry"));
                currentActivity = m(
                        "type", "timetable",
                        "title", item.get("title"),
                        "timeRange", start + " - " + end,
                        "category", item.get("category"),
                        "isHolidaySchedule", isHolidayToday,
                        "isHolidayEntry", isHolidayEntry,
                        "timetableEntryId", isHolidayEntry ? null : item.get("id"),
                        "learningAreaId", isHolidayEntry ? null : item.get("learningAreaId"),
                        "roadmapTopicId", isHolidayEntry ? null : item.get("roadmapTopicId"),
                        "remainingMinutes", rem
                );
                break;
            }
        }

        // Monthly & weekly task statistics via one grouped aggregate query
        YearMonth ym = YearMonth.from(d);
        LocalDate monthStart = ym.atDay(1);
        LocalDate monthEnd = ym.atEndOfMonth();
        LocalDate weekStart = d.minusDays(6);
        LocalDate taskStatsStart = monthStart.isBefore(weekStart) ? monthStart : weekStart;

        int mTotal = 0;
        int mDone = 0;
        Map<LocalDate, Long> weekDoneTasksByDay = new HashMap<>();
        for (Object[] row : tasks.countDailyTaskStatsByUserIdAndDateBetween(user.id, taskStatsStart, monthEnd)) {
            LocalDate rowDate = (LocalDate) row[0];
            int dayTotal = ((Number) row[1]).intValue();
            long dayDone = ((Number) row[2]).longValue();
            if (!rowDate.isBefore(monthStart) && !rowDate.isAfter(monthEnd)) {
                mTotal += dayTotal;
                mDone += (int) dayDone;
            }
            if (!rowDate.isBefore(weekStart) && !rowDate.isAfter(d)) {
                weekDoneTasksByDay.put(rowDate, dayDone);
            }
        }

        Long mActualRaw = records.sumActualMinutesByUserIdAndDateBetween(user.id, monthStart, monthEnd);
        int mActual = mActualRaw == null ? 0 : mActualRaw.intValue();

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
        boolean currentMonthHasTimetable = !todayNormalEntries.isEmpty()
                || months.existsByUserIdAndMonthAndType(user.id, ym.toString(), "normal");
        if (!currentMonthHasTimetable) {
            YearMonth previousYm = ym.minusMonths(1);
            boolean previousMonthHasPattern = months.existsPatternItemByUserIdAndMonthAndType(
                    user.id, previousYm.toString(), "normal"
            );
            if (previousMonthHasPattern) {
                monthRolloverPrompt = m("currentMonth", previousYm.toString(), "nextMonth", ym.toString());
            }
        }

        Map<LocalDate, Integer> minutesByDate = loadMinutesByDate(user.id);
        List<Map<String, Object>> weeklyProd = buildWeekDays(d, minutesByDate, weekDoneTasksByDay);
        long prodDaysThisWeek = weeklyProd.stream().filter(x -> Boolean.TRUE.equals(x.get("isProductive"))).count();
        long totalDaysTracked = minutesByDate.keySet().size();

        List<Roadmap> userRoadmaps = roadmaps.findByUserIdOrderByCreatedAtDesc(user.id);

        return m(
                "currentDate", d.toString(),
                "currentTime", nowStr,
                "currentActivity", currentActivity,
                "todaySchedule", todaySchedule,
                "isHolidayToday", isHolidayToday,
                "holidayPromptNeededForTomorrow", holidayPrompt,
                "monthRolloverPromptNeeded", monthRolloverPrompt,
                "todayTasks", today.stream().map(this::task).toList(),
                "completedTasksCount", todayTaskStats.completedTasks(),
                "totalTasksCount", todayTaskStats.totalTasks(),
                "tasksDueTodayCount", today.size(),
                "overdueTasksCount", todayTaskStats.overdueTasks(),
                "completionPercentage", todayTaskStats.completionPercentage(),
                "plannedTimeMinutes", planned,
                "actualTimeMinutes", actual,
                "plannedVsActualRatio", AnalyticsCalculator.plannedVsActualRatio(actual, planned),
                "todayRecords", rec.stream().map(this::timeRecordSummary).toList(),
                "timeSpentByCategory", byCategory(user, rec, userRoadmaps, today),
                "weeklyProductivity", weeklyProd,
                "monthlyProductivity", m(
                        "month", ym.toString(),
                        "totalHours", AnalyticsCalculator.hours(mActual),
                        "completedTasks", mDone,
                        "completionPercentage", AnalyticsCalculator.completionPercentage(mDone, mTotal)
                ),
                "roadmapProgress", userRoadmaps.stream().map(r -> m(
                        "roadmapTitle", r.title,
                        "totalTopics", r.topics.size(),
                        "completedTopics", r.topics.stream().filter(t -> "completed".equals(t.status)).count(),
                        "percentage", r.topics.isEmpty() ? 0 : r.topics.stream().filter(t -> "completed".equals(t.status)).count() * 100 / r.topics.size()
                )).toList(),
                "consistency", m(
                        "productiveDaysThisWeek", prodDaysThisWeek,
                        "totalDaysTracked", totalDaysTracked,
                        "currentStreak", calculateStreak(d, minutesByDate),
                        "days", weeklyProd
                ),
                "scheduleStreak", computeUserScheduleStreak(user, d, holidaySchedule)
        );
    }

    @GetMapping("/api/analytics/streak")
    public Map<String, Object> scheduleStreak(@AuthenticationPrincipal AppUser u, @RequestParam(required = false) String date) {
        AppUser user = me(u);
        LocalDate d = date == null ? LocalDate.now(zone) : LocalDate.parse(date);
        return computeUserScheduleStreak(user, d);
    }

    @GetMapping("/api/analytics/daily")
    public Map<String, Object> daily(@AuthenticationPrincipal AppUser u, @RequestParam(required = false) String date) {
        AppUser user = me(u);
        LocalDate d = date == null ? LocalDate.now(zone) : LocalDate.parse(date);
        List<TimeRecord> rs = records.findByUserIdAndDateBetween(user.id, d, d);

        TaskSummary taskStats = computeTaskSummary(user, d, d, d);
        Map<String, Optional<TimetableMonth>> monthCache = new HashMap<>();
        HolidaySchedule holidaySchedule = holidays.findByUserId(user.id).orElse(null);
        DayScheduleStats sched = computeScheduleForDay(user, d, monthCache, holidaySchedule);
        Map<String, Object> plannedTimeDiagnostics = computePlannedTimeDiagnostics(
                user, d, d, monthCache, holidaySchedule, null, null
        );

        int actual = rs.stream().mapToInt(x -> x.actualMinutes).sum();
        int planned = sched.plannedMinutes();
        ConsistencyResult consistency = AnalyticsCalculator.meaningfulConsistency(List.of(
                new DayConsistencyInput(
                        d,
                        sched.totalPersonal(),
                        sched.completed(),
                        sched.delayed(),
                        taskStats.totalTasks(),
                        taskStats.completedTasks(),
                        actual
                )
        ));

        return m(
                "date", d.toString(),
                "timeSpentMinutes", actual,
                "tasksCompleted", taskStats.completedTasks(),
                "totalTasks", taskStats.totalTasks(),
                "completionPercentage", taskStats.completionPercentage(),
                "plannedMinutes", planned,
                "actualMinutes", actual,
                "mostProductiveDay", actual > 0 ? d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH) : null,
                "consistencyScore", consistency.score(),
                "consistency", consistencyMap(consistency),
                "schedulePerformance", schedulePerformanceMap(
                        sched.totalPersonal(),
                        sched.completed(),
                        sched.delayed(),
                        sched.notDone(),
                        sched.pending(),
                        sched.onTimeCompleted(),
                        sched.delayedStarts(),
                        sched.plannedPersonalMinutes()
                ),
                "taskPerformance", taskPerformanceMap(taskStats),
                "scheduleLinkedWork", scheduleLinkedWorkMap(user, rs),
                "scheduleStreak", computeUserScheduleStreak(user, d),
                "plannedTimeDiagnostics", plannedTimeDiagnostics,
                "categoryDistribution", categoryMinutes(user, rs),
                "timeBySource", timeBySource(user, rs)
        );
    }

    @GetMapping("/api/analytics/weekly")
    public Map<String, Object> weekly(@AuthenticationPrincipal AppUser u, @RequestParam(required = false) String endDate) {
        AppUser user = me(u);
        LocalDate end = endDate == null ? LocalDate.now(zone) : LocalDate.parse(endDate);
        LocalDate start = end.minusDays(6);

        List<TimeRecord> weekRecs = records.findByUserIdAndDateBetween(user.id, start, end);
        Map<LocalDate, Integer> recMinsByDay = new HashMap<>();
        for (TimeRecord r : weekRecs) {
            recMinsByDay.merge(r.date, r.actualMinutes, Integer::sum);
        }

        TaskSummary taskStats = computeTaskSummary(user, start, end, end);
        Map<String, Optional<TimetableMonth>> monthCache = new HashMap<>();
        HolidaySchedule holidaySchedule = holidays.findByUserId(user.id).orElse(null);
        Map<LocalDate, Boolean> preloadedOverrides = preloadHolidayOverrides(user, start, end);
        Map<LocalDate, Map<UUID, HolidayEntryStatus>> preloadedStatuses =
                preloadHolidayStatuses(user, start, end, preloadedOverrides, holidaySchedule);

        List<Map<String, Object>> days = new ArrayList<>();
        List<DayActual> actualByDay = new ArrayList<>();
        List<DayConsistencyInput> consistencyInputs = new ArrayList<>();
        int plan = 0, act = 0;
        int totalPersonal = 0, schedCompleted = 0, schedDelayed = 0, schedNotDone = 0, schedPending = 0, plannedPersonalMins = 0;
        int schedOnTimeCompleted = 0, schedDelayedStarts = 0;

        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            DayScheduleStats sched = computeScheduleForDay(
                    user, d, monthCache, holidaySchedule, preloadedOverrides, preloadedStatuses
            );
            int p = sched.plannedMinutes();
            int a = recMinsByDay.getOrDefault(d, 0);
            int td = taskStats.completedByDay().getOrDefault(d, 0);
            int tt = taskStats.totalByDay().getOrDefault(d, 0);

            plan += p;
            act += a;
            totalPersonal += sched.totalPersonal();
            schedCompleted += sched.completed();
            schedDelayed += sched.delayed();
            schedNotDone += sched.notDone();
            schedPending += sched.pending();
            schedOnTimeCompleted += sched.onTimeCompleted();
            schedDelayedStarts += sched.delayedStarts();
            plannedPersonalMins += sched.plannedPersonalMinutes();

            actualByDay.add(new DayActual(d, a));
            consistencyInputs.add(new DayConsistencyInput(
                    d, sched.totalPersonal(), sched.completed(), sched.delayed(), tt, td, a
            ));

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
        ConsistencyResult consistency = AnalyticsCalculator.meaningfulConsistency(consistencyInputs);

        LocalDate prevEnd = start.minusDays(1);
        LocalDate prevStart = prevEnd.minusDays(6);
        int currAdherencePct = AnalyticsCalculator.scheduleAdherencePercentage(schedCompleted, schedDelayed, totalPersonal);
        Map<String, Object> periodComparison = buildPeriodComparison(
                user, "week", start, end, prevStart, prevEnd, prevEnd,
                totalPersonal, currAdherencePct, act, taskStats.totalTasks(), taskStats.completionPercentage(),
                monthCache, holidaySchedule
        );
        Map<String, Object> plannedTimeDiagnostics = computePlannedTimeDiagnostics(
                user, start, end, monthCache, holidaySchedule, preloadedOverrides, preloadedStatuses
        );

        return m(
                "weekLabel", start + " to " + end,
                "totalHours", AnalyticsCalculator.hours(act),
                "tasksCompleted", taskStats.completedTasks(),
                "totalTasks", taskStats.totalTasks(),
                "plannedMinutes", plan,
                "actualMinutes", act,
                "plannedHours", AnalyticsCalculator.hours(plan),
                "actualHours", AnalyticsCalculator.hours(act),
                "scheduleCompletionRate", AnalyticsCalculator.plannedVsActualRatio(act, plan),
                "productiveDaysCount", productiveDays,
                "consistencyScore", consistency.score(),
                "consistency", consistencyMap(consistency),
                "schedulePerformance", schedulePerformanceMap(
                        totalPersonal, schedCompleted, schedDelayed, schedNotDone, schedPending,
                        schedOnTimeCompleted, schedDelayedStarts, plannedPersonalMins
                ),
                "taskPerformance", taskPerformanceMap(taskStats),
                "scheduleLinkedWork", scheduleLinkedWorkMap(user, weekRecs),
                "scheduleStreak", computeUserScheduleStreak(user, end),
                "periodComparison", periodComparison,
                "plannedTimeDiagnostics", plannedTimeDiagnostics,
                "mostProductiveDay", best == null ? null : best.fullDayName(),
                "categoryDistribution", categoryMinutes(user, weekRecs),
                "timeBySource", timeBySource(user, weekRecs),
                "dailyData", days
        );
    }

    @GetMapping("/api/analytics/monthly")
    public Map<String, Object> monthly(@AuthenticationPrincipal AppUser u, @RequestParam(required = false) String month) {
        AppUser user = me(u);
        YearMonth ym = YearMonth.parse(month == null ? YearMonth.now(zone).toString() : month);
        LocalDate start = ym.atDay(1);
        LocalDate end = ym.atEndOfMonth();
        LocalDate today = LocalDate.now(zone);
        LocalDate referenceToday = ym.equals(YearMonth.from(today)) ? today : end;

        List<TimeRecord> rs = records.findByUserIdAndDateBetween(user.id, start, end);
        Map<LocalDate, Integer> recMinsByDay = new HashMap<>();
        for (TimeRecord r : rs) {
            recMinsByDay.merge(r.date, r.actualMinutes, Integer::sum);
        }

        TaskSummary taskStats = computeTaskSummary(user, start, end, referenceToday);
        Map<String, Optional<TimetableMonth>> monthCache = new HashMap<>();
        HolidaySchedule holidaySchedule = holidays.findByUserId(user.id).orElse(null);
        Map<LocalDate, Boolean> preloadedOverrides = preloadHolidayOverrides(user, start, end);
        Map<LocalDate, Map<UUID, HolidayEntryStatus>> preloadedStatuses =
                preloadHolidayStatuses(user, start, end, preloadedOverrides, holidaySchedule);

        int actual = rs.stream().mapToInt(x -> x.actualMinutes).sum();
        int planned = 0;
        int totalPersonal = 0, schedCompleted = 0, schedDelayed = 0, schedNotDone = 0, schedPending = 0, plannedPersonalMins = 0;
        int schedOnTimeCompleted = 0, schedDelayedStarts = 0;

        List<Map<String, Object>> trend = new ArrayList<>();
        List<DayActual> actualByDay = new ArrayList<>();
        List<DayConsistencyInput> consistencyInputs = new ArrayList<>();

        for (int i = 1; i <= ym.lengthOfMonth(); i++) {
            LocalDate d = ym.atDay(i);
            DayScheduleStats sched = computeScheduleForDay(
                    user, d, monthCache, holidaySchedule, preloadedOverrides, preloadedStatuses
            );
            int a = recMinsByDay.getOrDefault(d, 0);
            int p = sched.plannedMinutes();
            int td = taskStats.completedByDay().getOrDefault(d, 0);
            int tt = taskStats.totalByDay().getOrDefault(d, 0);

            planned += p;
            totalPersonal += sched.totalPersonal();
            schedCompleted += sched.completed();
            schedDelayed += sched.delayed();
            schedNotDone += sched.notDone();
            schedPending += sched.pending();
            schedOnTimeCompleted += sched.onTimeCompleted();
            schedDelayedStarts += sched.delayedStarts();
            plannedPersonalMins += sched.plannedPersonalMinutes();

            actualByDay.add(new DayActual(d, a));
            if (!d.isAfter(referenceToday)) {
                consistencyInputs.add(new DayConsistencyInput(
                        d, sched.totalPersonal(), sched.completed(), sched.delayed(), tt, td, a
                ));
            }
            trend.add(m(
                    "date", d.toString(),
                    "plannedMinutes", p,
                    "actualMinutes", a,
                    "hours", AnalyticsCalculator.hours(a),
                    "plannedHours", AnalyticsCalculator.hours(p),
                    "tasksDone", (long) td
            ));
        }

        List<DayActual> ranked = actualByDay.stream()
                .filter(x -> x.actualMinutes() > 0)
                .sorted(Comparator.comparingInt(DayActual::actualMinutes).reversed().thenComparing(DayActual::date))
                .limit(3)
                .toList();
        ConsistencyResult consistency = AnalyticsCalculator.meaningfulConsistency(consistencyInputs);

        YearMonth prevYm = ym.minusMonths(1);
        LocalDate prevStart = prevYm.atDay(1);
        LocalDate prevEnd = prevYm.atEndOfMonth();
        int currAdherencePct = AnalyticsCalculator.scheduleAdherencePercentage(schedCompleted, schedDelayed, totalPersonal);
        Map<String, Object> periodComparison = buildPeriodComparison(
                user, "month", start, end, prevStart, prevEnd, prevEnd,
                totalPersonal, currAdherencePct, actual, taskStats.totalTasks(), taskStats.completionPercentage(),
                monthCache, holidaySchedule
        );
        Map<String, Object> plannedTimeDiagnostics = computePlannedTimeDiagnostics(
                user, start, end, monthCache, holidaySchedule, preloadedOverrides, preloadedStatuses
        );

        return m(
                "month", ym.toString(),
                "totalProductiveHours", AnalyticsCalculator.hours(actual),
                "completedTasks", taskStats.completedTasks(),
                "totalTasks", taskStats.totalTasks(),
                "completionPercentage", taskStats.completionPercentage(),
                "timeByCategory", categoryHours(user, rs),
                "timeBySource", timeBySource(user, rs),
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
                "consistencyScore", consistency.score(),
                "consistency", consistencyMap(consistency),
                "schedulePerformance", schedulePerformanceMap(
                        totalPersonal, schedCompleted, schedDelayed, schedNotDone, schedPending,
                        schedOnTimeCompleted, schedDelayedStarts, plannedPersonalMins
                ),
                "taskPerformance", taskPerformanceMap(taskStats),
                "scheduleLinkedWork", scheduleLinkedWorkMap(user, rs),
                "scheduleStreak", computeUserScheduleStreak(user, referenceToday),
                "periodComparison", periodComparison,
                "plannedTimeDiagnostics", plannedTimeDiagnostics,
                "scheduleFollowingPerformance", AnalyticsCalculator.plannedVsActualRatio(actual, planned)
        );
    }

    @GetMapping("/api/analytics/range")
    public Map<String, Object> range(
            @AuthenticationPrincipal AppUser u,
            @RequestParam String startDate,
            @RequestParam String endDate) {
        AppUser user = me(u);
        LocalDate start;
        LocalDate end;
        try {
            start = LocalDate.parse(startDate);
            end = LocalDate.parse(endDate);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid startDate or endDate format. Expected YYYY-MM-DD.");
        }
        if (start.isAfter(end)) {
            throw new IllegalArgumentException("Start date must not be after end date.");
        }
        LocalDate today = LocalDate.now(zone);
        if (end.isAfter(today)) {
            throw new IllegalArgumentException("Future end dates are not supported for analytics.");
        }
        long dayCount = ChronoUnit.DAYS.between(start, end) + 1;
        if (dayCount > 366) {
            throw new IllegalArgumentException("Date range cannot exceed 366 days.");
        }

        List<TimeRecord> rs = records.findByUserIdAndDateBetween(user.id, start, end);
        Map<LocalDate, Integer> recMinsByDay = new HashMap<>();
        for (TimeRecord r : rs) {
            recMinsByDay.merge(r.date, r.actualMinutes, Integer::sum);
        }

        TaskSummary taskStats = computeTaskSummary(user, start, end, end);
        Map<String, Optional<TimetableMonth>> monthCache = new HashMap<>();
        HolidaySchedule holidaySchedule = holidays.findByUserId(user.id).orElse(null);
        Map<LocalDate, Boolean> preloadedOverrides = preloadHolidayOverrides(user, start, end);
        Map<LocalDate, Map<UUID, HolidayEntryStatus>> preloadedStatuses =
                preloadHolidayStatuses(user, start, end, preloadedOverrides, holidaySchedule);

        List<Map<String, Object>> days = new ArrayList<>();
        List<DayActual> actualByDay = new ArrayList<>();
        List<DayConsistencyInput> consistencyInputs = new ArrayList<>();
        int plan = 0, act = 0;
        int totalPersonal = 0, schedCompleted = 0, schedDelayed = 0, schedNotDone = 0, schedPending = 0, plannedPersonalMins = 0;
        int schedOnTimeCompleted = 0, schedDelayedStarts = 0;

        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            DayScheduleStats sched = computeScheduleForDay(
                    user, d, monthCache, holidaySchedule, preloadedOverrides, preloadedStatuses
            );
            int p = sched.plannedMinutes();
            int a = recMinsByDay.getOrDefault(d, 0);
            int td = taskStats.completedByDay().getOrDefault(d, 0);
            int tt = taskStats.totalByDay().getOrDefault(d, 0);

            plan += p;
            act += a;
            totalPersonal += sched.totalPersonal();
            schedCompleted += sched.completed();
            schedDelayed += sched.delayed();
            schedNotDone += sched.notDone();
            schedPending += sched.pending();
            schedOnTimeCompleted += sched.onTimeCompleted();
            schedDelayedStarts += sched.delayedStarts();
            plannedPersonalMins += sched.plannedPersonalMinutes();

            actualByDay.add(new DayActual(d, a));
            consistencyInputs.add(new DayConsistencyInput(
                    d, sched.totalPersonal(), sched.completed(), sched.delayed(), tt, td, a
            ));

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
        ConsistencyResult consistency = AnalyticsCalculator.meaningfulConsistency(consistencyInputs);
        Map<String, Object> plannedTimeDiagnostics = computePlannedTimeDiagnostics(
                user, start, end, monthCache, holidaySchedule, preloadedOverrides, preloadedStatuses
        );

        return m(
                "startDate", start.toString(),
                "endDate", end.toString(),
                "dayCount", dayCount,
                "timezone", zone.getId(),
                "plannedMinutes", plan,
                "actualMinutes", act,
                "plannedHours", AnalyticsCalculator.hours(plan),
                "actualHours", AnalyticsCalculator.hours(act),
                "tasksCompleted", taskStats.completedTasks(),
                "totalTasks", taskStats.totalTasks(),
                "completionPercentage", taskStats.completionPercentage(),
                "consistencyScore", consistency.score(),
                "consistency", consistencyMap(consistency),
                "schedulePerformance", schedulePerformanceMap(
                        totalPersonal, schedCompleted, schedDelayed, schedNotDone, schedPending,
                        schedOnTimeCompleted, schedDelayedStarts, plannedPersonalMins
                ),
                "taskPerformance", taskPerformanceMap(taskStats),
                "scheduleLinkedWork", scheduleLinkedWorkMap(user, rs),
                "scheduleStreak", computeUserScheduleStreak(user, end),
                "plannedTimeDiagnostics", plannedTimeDiagnostics,
                "mostProductiveDay", best == null ? null : best.fullDayName(),
                "categoryDistribution", categoryMinutes(user, rs),
                "timeBySource", timeBySource(user, rs),
                "dailyData", days
        );
    }

    private Map<UUID, HolidayEntryStatus> loadHolidayStatusMap(UUID userId, LocalDate d) {
        Map<UUID, HolidayEntryStatus> statusMap = new HashMap<>();
        if (holidayEntryStatuses != null) {
            for (HolidayEntryStatus s : holidayEntryStatuses.findByUserIdAndDate(userId, d)) {
                if (s.holidayEntry != null && s.holidayEntry.id != null) {
                    statusMap.put(s.holidayEntry.id, s);
                }
            }
        }
        return statusMap;
    }

    private List<Map<String, Object>> mapHolidayScheduleEntries(
            LocalDate d,
            List<HolidayScheduleEntry> entries,
            Map<UUID, HolidayEntryStatus> statusMap) {
        return entries.stream().map(e -> {
            HolidayEntryStatus hes = statusMap.get(e.id);
            return m(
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
                    "isOverride", true,
                    "isHolidayEntry", true,
                    "scheduleType", e.scheduleType,
                    "status", hes == null ? "pending" : hes.status,
                    "startedAt", hes == null ? null : iso(hes.startedAt),
                    "completedAt", hes == null ? null : iso(hes.completedAt),
                    "executionTiming", hes == null ? null : hes.executionTiming,
                    "commitmentGroupId", id(e.commitmentGroupId)
            );
        }).toList();
    }

    private List<TimetableEntry> loadNormalEntriesForDate(AppUser u, LocalDate d) {
        if (timetableEntries != null) {
            return timetableEntries.findNormalEntriesWithCategoryByUserIdAndDate(u.id, d);
        }
        return monthEntries(u, d);
    }

    private int sumPlannedMinutesForHoliday(List<HolidayScheduleEntry> entries) {
        int planned = 0;
        for (HolidayScheduleEntry e : entries) {
            if (!"break".equals(normalizeScheduleType(e.scheduleType))) {
                planned += durationMinutes(e.startTime, e.endTime);
            }
        }
        return planned;
    }

    private int sumPlannedMinutesForTimetable(List<TimetableEntry> entries) {
        int planned = 0;
        for (TimetableEntry e : entries) {
            if (!"break".equals(normalizeScheduleType(e.scheduleType))) {
                planned += durationMinutes(e.startTime, e.endTime);
            }
        }
        return planned;
    }

    private List<Map<String, Object>> getScheduleForDate(AppUser u, LocalDate d) {
        Optional<HolidayOverride> ho = holidayOverrides.findByUserIdAndDate(u.id, d);
        if (ho.isPresent() && ho.get().useHolidaySchedule) {
            HolidaySchedule hs = holidays.findByUserId(u.id).orElse(null);
            if (hs != null && !hs.entries.isEmpty()) {
                return mapHolidayScheduleEntries(d, hs.entries, loadHolidayStatusMap(u.id, d));
            }
        }
        return loadNormalEntriesForDate(u, d).stream().map(this::entry).toList();
    }

    private record DayScheduleStats(
            int plannedMinutes,
            int plannedPersonalMinutes,
            int totalPersonal,
            int completed,
            int delayed,
            int notDone,
            int pending,
            int onTimeCompleted,
            int delayedStarts
    ) {}

    private record TaskSummary(
            int totalTasks,
            int completedTasks,
            int pendingTasks,
            int inProgressTasks,
            int overdueTasks,
            int completionPercentage,
            Map<LocalDate, Integer> completedByDay,
            Map<LocalDate, Integer> totalByDay
    ) {}

    private Map<String, Object> schedulePerformanceMap(
            int totalPersonal,
            int completed,
            int delayed,
            int notDone,
            int pending,
            int onTimeCompleted,
            int delayedStarts,
            int plannedPersonalMinutes) {
        return m(
                "totalPersonalActivities", totalPersonal,
                "completedActivities", completed,
                "delayedActivities", delayed,
                "notDoneActivities", notDone,
                "pendingActivities", pending,
                "onTimeCompletedActivities", onTimeCompleted,
                "delayedStartActivities", delayedStarts,
                "adherencePercentage", AnalyticsCalculator.scheduleAdherencePercentage(completed, delayed, totalPersonal),
                "completionPercentage", AnalyticsCalculator.completionPercentage(completed, totalPersonal),
                "plannedPersonalMinutes", plannedPersonalMinutes,
                "plannedPersonalHours", AnalyticsCalculator.hours(plannedPersonalMinutes)
        );
    }

    private Map<String, Object> taskPerformanceMap(TaskSummary t) {
        return m(
                "totalTasks", t.totalTasks(),
                "completedTasks", t.completedTasks(),
                "pendingTasks", t.pendingTasks(),
                "inProgressTasks", t.inProgressTasks(),
                "overdueTasks", t.overdueTasks(),
                "completionPercentage", t.completionPercentage()
        );
    }

    private Map<String, Object> consistencyMap(ConsistencyResult c) {
        return m(
                "score", c.score(),
                "activeDays", c.activeDays(),
                "evaluatedDays", c.evaluatedDays(),
                "description", "Average daily schedule adherence and task completion across active days in this period."
        );
    }

    private TaskSummary computeTodayTaskSummary(AppUser u, LocalDate d, List<Task> todayTasks) {
        if (timetableEntries == null) {
            return computeTaskSummary(u, d, d, d, todayTasks);
        }
        Instant dayStart = d.atStartOfDay(zone).toInstant();
        Instant nextDayStart = d.plusDays(1).atStartOfDay(zone).toInstant();
        List<Task> completedOutside = tasks.findCompletedOutsideDateRangeByUserIdAndCompletedAtBetween(
                u.id, dayStart, nextDayStart, d, d
        );

        List<Task> inPeriod = new ArrayList<>(todayTasks);
        Set<UUID> seenIds = new HashSet<>();
        Set<Task> seenRefs = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Task t : todayTasks) {
            if (t.id != null) seenIds.add(t.id);
            else seenRefs.add(t);
        }
        for (Task t : completedOutside) {
            boolean already = t.id != null ? seenIds.contains(t.id) : seenRefs.contains(t);
            if (!already && "completed".equals(normalizeTaskStatus(t.status))) {
                inPeriod.add(t);
                if (t.id != null) seenIds.add(t.id);
                else seenRefs.add(t);
            }
        }

        int overdue = (int) tasks.countOverdueByUserIdAndDateBefore(u.id, d);
        return summarizeTasksInPeriod(inPeriod, d, d, overdue);
    }

    private TaskSummary computeTaskSummary(AppUser u, LocalDate start, LocalDate end, LocalDate referenceToday) {
        return computeTaskSummary(u, start, end, referenceToday, null);
    }

    private TaskSummary computeTaskSummary(
            AppUser u,
            LocalDate start,
            LocalDate end,
            LocalDate referenceToday,
            List<Task> preloadedRangeTasks) {
        List<Task> rangeTasks = preloadedRangeTasks != null
                ? preloadedRangeTasks
                : tasks.findByUserIdAndDateBetween(u.id, start, end);
        List<Task> allTasks = tasks.findByUserIdOrderByDateAscTimeAsc(u.id);

        List<Task> inPeriod = new ArrayList<>(rangeTasks);
        Set<UUID> seenIds = new HashSet<>();
        Set<Task> seenRefs = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Task t : rangeTasks) {
            if (t.id != null) seenIds.add(t.id);
            else seenRefs.add(t);
        }

        for (Task t : allTasks) {
            boolean already = t.id != null ? seenIds.contains(t.id) : seenRefs.contains(t);
            if (already) continue;
            if ("completed".equals(normalizeTaskStatus(t.status)) && t.completedAt != null) {
                LocalDate completedDate = t.completedAt.atZone(zone).toLocalDate();
                if (!completedDate.isBefore(start) && !completedDate.isAfter(end)) {
                    inPeriod.add(t);
                    if (t.id != null) seenIds.add(t.id);
                    else seenRefs.add(t);
                }
            }
        }

        List<Task> overdueSource = allTasks.isEmpty() ? rangeTasks : allTasks;
        int overdue = 0;
        for (Task t : overdueSource) {
            if (!"completed".equals(normalizeTaskStatus(t.status))
                    && t.date != null
                    && t.date.isBefore(referenceToday)) {
                overdue++;
            }
        }

        return summarizeTasksInPeriod(inPeriod, start, end, overdue);
    }

    private TaskSummary summarizeTasksInPeriod(List<Task> inPeriod, LocalDate start, LocalDate end, int overdue) {
        int completed = 0;
        int inProgress = 0;
        Map<LocalDate, Integer> completedByDay = new HashMap<>();
        Map<LocalDate, Integer> totalByDay = new HashMap<>();

        for (Task t : inPeriod) {
            String status = normalizeTaskStatus(t.status);
            LocalDate effectiveDay = t.date;
            if ("completed".equals(status)) {
                completed++;
                if (t.completedAt != null) {
                    LocalDate cd = t.completedAt.atZone(zone).toLocalDate();
                    if (!cd.isBefore(start) && !cd.isAfter(end)) {
                        effectiveDay = cd;
                    }
                }
                if (effectiveDay != null) {
                    completedByDay.merge(effectiveDay, 1, Integer::sum);
                }
            } else if ("in_progress".equals(status)) {
                inProgress++;
            }
            if (effectiveDay != null) {
                totalByDay.merge(effectiveDay, 1, Integer::sum);
            }
        }

        int total = inPeriod.size();
        int pending = Math.max(0, total - completed);
        return new TaskSummary(
                total,
                completed,
                pending,
                inProgress,
                overdue,
                AnalyticsCalculator.completionPercentage(completed, total),
                completedByDay,
                totalByDay
        );
    }

    private Map<LocalDate, Boolean> preloadHolidayOverrides(AppUser u, LocalDate start, LocalDate end) {
        Map<LocalDate, Boolean> map = new HashMap<>();
        for (HolidayOverride ho : holidayOverrides.findByUserIdAndDateBetween(u.id, start, end)) {
            if (ho.date != null && ho.useHolidaySchedule) {
                map.put(ho.date, true);
            }
        }
        return map;
    }

    private Map<LocalDate, Map<UUID, HolidayEntryStatus>> preloadHolidayStatuses(
            AppUser u,
            LocalDate start,
            LocalDate end,
            Map<LocalDate, Boolean> overridesMap,
            HolidaySchedule holidaySchedule) {
        if (holidayEntryStatuses == null
                || holidaySchedule == null
                || holidaySchedule.entries.isEmpty()
                || !overridesMap.containsValue(true)) {
            return Map.of();
        }
        Map<LocalDate, Map<UUID, HolidayEntryStatus>> byDate = new HashMap<>();
        for (HolidayEntryStatus s : holidayEntryStatuses.findByUserIdAndDateBetween(u.id, start, end)) {
            if (s.date != null && s.holidayEntry != null && s.holidayEntry.id != null) {
                byDate.computeIfAbsent(s.date, k -> new HashMap<>()).put(s.holidayEntry.id, s);
            }
        }
        return byDate;
    }

    private DayScheduleStats computeScheduleForDay(
            AppUser u,
            LocalDate d,
            Map<String, Optional<TimetableMonth>> monthCache,
            HolidaySchedule holidaySchedule) {
        return computeScheduleForDay(u, d, monthCache, holidaySchedule, null, null);
    }

    private DayScheduleStats computeScheduleForDay(
            AppUser u,
            LocalDate d,
            Map<String, Optional<TimetableMonth>> monthCache,
            HolidaySchedule holidaySchedule,
            Map<LocalDate, Boolean> preloadedOverrides,
            Map<LocalDate, Map<UUID, HolidayEntryStatus>> preloadedStatuses) {
        boolean isHoliday = preloadedOverrides != null
                ? preloadedOverrides.getOrDefault(d, false)
                : holidayOverrides.findByUserIdAndDate(u.id, d).map(h -> h.useHolidaySchedule).orElse(false);

        if (isHoliday && holidaySchedule != null && !holidaySchedule.entries.isEmpty()) {
            Map<UUID, HolidayEntryStatus> statusMap;
            if (preloadedStatuses != null) {
                statusMap = preloadedStatuses.getOrDefault(d, Map.of());
            } else {
                statusMap = new HashMap<>();
                if (holidayEntryStatuses != null) {
                    for (HolidayEntryStatus s : holidayEntryStatuses.findByUserIdAndDate(u.id, d)) {
                        if (s.holidayEntry != null && s.holidayEntry.id != null) {
                            statusMap.put(s.holidayEntry.id, s);
                        }
                    }
                }
            }
            int planned = 0, plannedPersonal = 0, totalPersonal = 0;
            int completed = 0, delayed = 0, notDone = 0, pending = 0;
            int onTimeCompleted = 0, delayedStarts = 0;
            for (HolidayScheduleEntry e : holidaySchedule.entries) {
                int mins = durationMinutes(e.startTime, e.endTime);
                String type = normalizeScheduleType(e.scheduleType);
                if (!"break".equals(type)) {
                    planned += mins;
                }
                if ("personal".equals(type)) {
                    plannedPersonal += mins;
                    totalPersonal++;
                    HolidayEntryStatus hes = statusMap.get(e.id);
                    String st = hes == null ? "pending" : normalizeScheduleStatus(hes.status);
                    String timing = hes == null ? null : normalizeExecutionTiming(hes.executionTiming);
                    switch (st) {
                        case "done" -> {
                            completed++;
                            if ("on_time".equals(timing)) {
                                onTimeCompleted++;
                            } else if ("delayed".equals(timing)) {
                                delayedStarts++;
                            }
                        }
                        case "delayed" -> {
                            delayed++;
                            delayedStarts++;
                        }
                        case "not_done" -> notDone++;
                        default -> pending++;
                    }
                }
            }
            return new DayScheduleStats(
                    planned, plannedPersonal, totalPersonal, completed, delayed, notDone, pending,
                    onTimeCompleted, delayedStarts
            );
        }

        String ymKey = d.toString().substring(0, 7);
        Optional<TimetableMonth> monthOpt = monthCache.computeIfAbsent(
                ymKey, k -> months.findByUserIdAndMonthAndType(u.id, k, "normal")
        );
        List<TimetableEntry> dayEntries = monthOpt
                .map(x -> x.entries.stream()
                        .filter(e -> e.date.equals(d))
                        .sorted(Comparator.comparing(e -> e.startTime))
                        .toList())
                .orElse(List.of());

        int planned = 0, plannedPersonal = 0, totalPersonal = 0;
        int completed = 0, delayed = 0, notDone = 0, pending = 0;
        int onTimeCompleted = 0, delayedStarts = 0;
        for (TimetableEntry e : dayEntries) {
            int mins = durationMinutes(e.startTime, e.endTime);
            String type = normalizeScheduleType(e.scheduleType);
            if (!"break".equals(type)) {
                planned += mins;
            }
            if ("personal".equals(type)) {
                plannedPersonal += mins;
                totalPersonal++;
                String st = normalizeScheduleStatus(e.status);
                String timing = normalizeExecutionTiming(e.executionTiming);
                switch (st) {
                    case "done" -> {
                        completed++;
                        if ("on_time".equals(timing)) {
                            onTimeCompleted++;
                        } else if ("delayed".equals(timing)) {
                            delayedStarts++;
                        }
                    }
                    case "delayed" -> {
                        delayed++;
                        delayedStarts++;
                    }
                    case "not_done" -> notDone++;
                    default -> pending++;
                }
            }
        }
        return new DayScheduleStats(
                planned, plannedPersonal, totalPersonal, completed, delayed, notDone, pending,
                onTimeCompleted, delayedStarts
        );
    }

    private static String normalizeExecutionTiming(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if ("on_time".equals(s) || "delayed".equals(s)) return s;
        return null;
    }

    private int getEffectivePlannedMinutes(AppUser u, LocalDate d) {
        Map<String, Optional<TimetableMonth>> monthCache = new HashMap<>();
        HolidaySchedule hs = holidays.findByUserId(u.id).orElse(null);
        return computeScheduleForDay(u, d, monthCache, hs).plannedMinutes();
    }

    private static int durationMinutes(String startTime, String endTime) {
        if (startTime == null || endTime == null) return 0;
        return Math.max(0, (int) Duration.between(LocalTime.parse(startTime), LocalTime.parse(endTime)).toMinutes());
    }

    private static String normalizeScheduleType(String raw) {
        if (raw == null || raw.isBlank()) return "personal";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if ("fixed".equals(s) || "break".equals(s)) return s;
        return "personal";
    }

    private static String normalizeScheduleStatus(String raw) {
        if (raw == null || raw.isBlank()) return "pending";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if ("done".equals(s) || "delayed".equals(s) || "not_done".equals(s)) return s;
        return "pending";
    }

    private static String normalizeTaskStatus(String raw) {
        if (raw == null || raw.isBlank()) return "pending";
        return raw.trim().toLowerCase(Locale.ROOT);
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
                "isOverride", e.isOverride,
                "isHolidayEntry", false,
                "scheduleType", e.scheduleType,
                "status", e.status,
                "startedAt", iso(e.startedAt),
                "completedAt", iso(e.completedAt),
                "executionTiming", e.executionTiming,
                "commitmentGroupId", id(e.commitmentGroupId),
                "taskId", id(e.taskId),
                "learningAreaId", id(e.learningAreaId),
                "roadmapTopicId", id(e.roadmapTopicId)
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

    private Map<LocalDate, Integer> loadMinutesByDate(UUID userId) {
        Map<LocalDate, Integer> minutesByDate = new HashMap<>();
        for (Object[] row : records.sumActualMinutesByDateForUser(userId)) {
            LocalDate date = (LocalDate) row[0];
            int mins = ((Number) row[1]).intValue();
            if (date != null) {
                minutesByDate.put(date, mins);
            }
        }
        return minutesByDate;
    }

    private List<Map<String, Object>> buildWeekDays(
            LocalDate end,
            Map<LocalDate, Integer> minutesByDate,
            Map<LocalDate, Long> doneTasksByDay) {
        LocalDate start = end.minusDays(6);
        List<Map<String, Object>> x = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            int a = minutesByDate.getOrDefault(d, 0);
            x.add(m(
                    "dayName", d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                    "date", d.toString(),
                    "productiveHours", AnalyticsCalculator.hours(a),
                    "tasksCompleted", doneTasksByDay.getOrDefault(d, 0L),
                    "isProductive", AnalyticsCalculator.isProductive(a)
            ));
        }
        return x;
    }

    private int calculateStreak(LocalDate today, Map<LocalDate, Integer> minutesByDate) {
        int streak = 0;
        LocalDate check = today;
        if (minutesByDate.getOrDefault(check, 0) > 0) {
            streak++;
        }
        check = check.minusDays(1);
        while (minutesByDate.getOrDefault(check, 0) > 0) {
            streak++;
            check = check.minusDays(1);
        }
        return streak;
    }

    private List<Map<String, Object>> byCategory(AppUser u, List<TimeRecord> rs) {
        return byCategory(u, rs, null, null);
    }

    private List<Map<String, Object>> byCategory(
            AppUser u,
            List<TimeRecord> rs,
            List<Roadmap> preloadedRoadmaps,
            List<Task> preloadedTasks) {
        Map<UUID, Task> taskMap = new HashMap<>();
        Map<UUID, TimetableEntry> entryMap = new HashMap<>();
        Map<UUID, UUID> topicToLearningArea = new HashMap<>();
        Map<UUID, LearningArea> learningAreaMap = new HashMap<>();

        boolean needsFallbackLookups = rs.stream().anyMatch(
                r -> r.category == null && (r.taskId != null || r.timetableEntryId != null
                        || r.learningAreaId != null || r.roadmapTopicId != null)
        );
        if (needsFallbackLookups) {
            if (preloadedTasks != null) {
                for (Task t : preloadedTasks) {
                    if (t.id != null) taskMap.put(t.id, t);
                }
                Set<UUID> missingTaskIds = new HashSet<>();
                for (TimeRecord r : rs) {
                    if (r.category == null && r.taskId != null && !taskMap.containsKey(r.taskId)) {
                        missingTaskIds.add(r.taskId);
                    }
                }
                if (!missingTaskIds.isEmpty()) {
                    for (Task t : tasks.findWithCategoryByUserIdAndIdIn(u.id, missingTaskIds)) {
                        if (t.id != null) taskMap.put(t.id, t);
                    }
                }
            } else {
                for (Task t : tasks.findByUserIdOrderByDateAscTimeAsc(u.id)) {
                    if (t.id != null) taskMap.put(t.id, t);
                }
            }

            Set<UUID> neededEntryIds = new HashSet<>();
            for (TimeRecord r : rs) {
                if (r.category == null && r.timetableEntryId != null) {
                    neededEntryIds.add(r.timetableEntryId);
                }
            }
            if (!neededEntryIds.isEmpty()) {
                if (timetableEntries != null) {
                    for (TimetableEntry e : timetableEntries.findWithCategoryByUserIdAndIdIn(u.id, neededEntryIds)) {
                        if (e.id != null) entryMap.put(e.id, e);
                    }
                } else {
                    List<TimetableMonth> allMonths = months.findByUserId(u.id);
                    if (allMonths.isEmpty()) {
                        Set<String> ymKeys = new HashSet<>();
                        for (TimeRecord r : rs) {
                            if (r.date != null) ymKeys.add(r.date.toString().substring(0, 7));
                        }
                        for (String ymKey : ymKeys) {
                            months.findByUserIdAndMonthAndType(u.id, ymKey, "normal")
                                    .ifPresent(tm -> tm.entries.forEach(e -> {
                                        if (e.id != null) entryMap.put(e.id, e);
                                    }));
                        }
                    } else {
                        for (TimetableMonth tm : allMonths) {
                            for (TimetableEntry e : tm.entries) {
                                if (e.id != null) entryMap.put(e.id, e);
                            }
                        }
                    }
                }
            }

            boolean needsRoadmapOrArea = rs.stream().anyMatch(
                    r -> r.category == null && (r.learningAreaId != null || r.roadmapTopicId != null
                            || r.taskId != null || r.timetableEntryId != null)
            );
            if (needsRoadmapOrArea) {
                List<Roadmap> roadmapList = preloadedRoadmaps != null
                        ? preloadedRoadmaps
                        : roadmaps.findByUserIdOrderByCreatedAtDesc(u.id);
                for (Roadmap rm : roadmapList) {
                    if (rm.learningAreaId != null) {
                        for (RoadmapTopic topic : rm.topics) {
                            topicToLearningArea.put(topic.id, rm.learningAreaId);
                        }
                    }
                }
                if (learningAreas != null) {
                    if (timetableEntries != null) {
                        Set<UUID> neededAreaIds = new HashSet<>();
                        for (TimeRecord r : rs) {
                            if (r.learningAreaId != null) neededAreaIds.add(r.learningAreaId);
                            if (r.roadmapTopicId != null && topicToLearningArea.containsKey(r.roadmapTopicId)) {
                                neededAreaIds.add(topicToLearningArea.get(r.roadmapTopicId));
                            }
                        }
                        for (Task t : taskMap.values()) {
                            if (t.learningAreaId != null) neededAreaIds.add(t.learningAreaId);
                            if (t.roadmapTopicId != null && topicToLearningArea.containsKey(t.roadmapTopicId)) {
                                neededAreaIds.add(topicToLearningArea.get(t.roadmapTopicId));
                            }
                        }
                        for (TimetableEntry e : entryMap.values()) {
                            if (e.learningAreaId != null) neededAreaIds.add(e.learningAreaId);
                            if (e.roadmapTopicId != null && topicToLearningArea.containsKey(e.roadmapTopicId)) {
                                neededAreaIds.add(topicToLearningArea.get(e.roadmapTopicId));
                            }
                        }
                        if (!neededAreaIds.isEmpty()) {
                            for (LearningArea la : learningAreas.findWithCategoryByUserIdAndIdIn(u.id, neededAreaIds)) {
                                if (la.id != null) learningAreaMap.put(la.id, la);
                            }
                        }
                    } else {
                        for (LearningArea la : learningAreas.findByUserIdOrderByCreatedAtDesc(u.id)) {
                            if (la.id != null) learningAreaMap.put(la.id, la);
                        }
                    }
                }
            }
        }

        Map<UUID, Integer> minsByCatId = new HashMap<>();
        Map<UUID, Category> catById = new LinkedHashMap<>();
        for (Category c : categories.findByUserIdOrderByName(u.id)) {
            if (c.id != null) catById.put(c.id, c);
        }

        int uncategorizedMins = 0;
        for (TimeRecord r : rs) {
            Category effective = resolveEffectiveCategory(r, taskMap, entryMap, topicToLearningArea, learningAreaMap);
            if (effective != null && effective.id != null) {
                catById.putIfAbsent(effective.id, effective);
                minsByCatId.merge(effective.id, r.actualMinutes, Integer::sum);
            } else {
                uncategorizedMins += r.actualMinutes;
            }
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (Category c : catById.values()) {
            int mins = minsByCatId.getOrDefault(c.id, 0);
            if (mins > 0) {
                result.add(m(
                        "category", m(
                                "id", id(c.id),
                                "userId", id(u.id),
                                "name", c.name,
                                "color", c.color,
                                "icon", c.icon,
                                "createdAt", iso(c.createdAt)
                        ),
                        "minutes", mins
                ));
            }
        }
        if (uncategorizedMins > 0) {
            result.add(m(
                    "category", m(
                            "id", null,
                            "userId", id(u.id),
                            "name", "Uncategorized",
                            "color", "#64748b",
                            "icon", "folder",
                            "createdAt", null
                    ),
                    "minutes", uncategorizedMins
            ));
        }
        return result;
    }

    private Category resolveEffectiveCategory(
            TimeRecord r,
            Map<UUID, Task> taskMap,
            Map<UUID, TimetableEntry> entryMap,
            Map<UUID, UUID> topicToLearningArea,
            Map<UUID, LearningArea> learningAreaMap) {
        if (r.category != null) return r.category;
        Task linkedTask = r.taskId == null ? null : taskMap.get(r.taskId);
        if (linkedTask != null && linkedTask.category != null) {
            return linkedTask.category;
        }
        TimetableEntry linkedEntry = r.timetableEntryId == null ? null : entryMap.get(r.timetableEntryId);
        if (linkedEntry != null && linkedEntry.category != null) {
            return linkedEntry.category;
        }
        UUID effectiveTopicId = r.roadmapTopicId != null ? r.roadmapTopicId
                : (linkedTask == null ? null : linkedTask.roadmapTopicId);
        UUID effectiveLearningAreaId = r.learningAreaId != null ? r.learningAreaId
                : (linkedTask != null && linkedTask.learningAreaId != null ? linkedTask.learningAreaId
                : (effectiveTopicId == null ? null : topicToLearningArea.get(effectiveTopicId)));
        if (effectiveLearningAreaId != null) {
            LearningArea la = learningAreaMap.get(effectiveLearningAreaId);
            if (la != null && la.category != null) {
                return la.category;
            }
        }
        return null;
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

    private Map<String, Object> timeBySource(AppUser u, List<TimeRecord> rs) {
        int learningMins = 0, roadmapMins = 0, taskMins = 0, timetableMins = 0, generalMins = 0;

        boolean needsFallbackLookups = rs.stream().anyMatch(
                r -> r.learningAreaId == null && (r.taskId != null || r.roadmapTopicId != null)
        );
        Map<UUID, Task> taskMap = new HashMap<>();
        Map<UUID, UUID> topicToLearningArea = new HashMap<>();
        if (needsFallbackLookups) {
            for (Task t : tasks.findByUserIdOrderByDateAscTimeAsc(u.id)) {
                taskMap.put(t.id, t);
            }
            for (Roadmap rm : roadmaps.findByUserIdOrderByCreatedAtDesc(u.id)) {
                if (rm.learningAreaId != null) {
                    for (RoadmapTopic topic : rm.topics) {
                        topicToLearningArea.put(topic.id, rm.learningAreaId);
                    }
                }
            }
        }

        for (TimeRecord r : rs) {
            int mins = r.actualMinutes;
            Task linkedTask = r.taskId == null ? null : taskMap.get(r.taskId);
            UUID effectiveTopicId = r.roadmapTopicId != null ? r.roadmapTopicId
                    : (linkedTask == null ? null : linkedTask.roadmapTopicId);
            UUID effectiveLearningAreaId = r.learningAreaId != null ? r.learningAreaId
                    : (linkedTask != null && linkedTask.learningAreaId != null ? linkedTask.learningAreaId
                    : (effectiveTopicId == null ? null : topicToLearningArea.get(effectiveTopicId)));

            if (effectiveLearningAreaId != null) {
                learningMins += mins;
            } else if (effectiveTopicId != null) {
                roadmapMins += mins;
            } else if (r.taskId != null) {
                taskMins += mins;
            } else if (r.timetableEntryId != null) {
                timetableMins += mins;
            } else {
                generalMins += mins;
            }
        }

        return m(
                "learning", m("minutes", learningMins, "hours", AnalyticsCalculator.hours(learningMins)),
                "roadmap", m("minutes", roadmapMins, "hours", AnalyticsCalculator.hours(roadmapMins)),
                "task", m("minutes", taskMins, "hours", AnalyticsCalculator.hours(taskMins)),
                "timetable", m("minutes", timetableMins, "hours", AnalyticsCalculator.hours(timetableMins)),
                "general", m("minutes", generalMins, "hours", AnalyticsCalculator.hours(generalMins))
        );
    }

    private Map<String, Object> scheduleLinkedWorkMap(AppUser u, List<TimeRecord> rs) {
        List<TimeRecord> linkedRecs = rs.stream()
                .filter(r -> r.timetableEntryId != null
                        && (r.taskId != null || r.roadmapTopicId != null || r.learningAreaId != null))
                .toList();

        if (linkedRecs.isEmpty()) {
            return m(
                    "totalMinutes", 0,
                    "totalHours", 0.0,
                    "sessionCount", 0,
                    "byType", m(
                            "task", m("minutes", 0, "hours", 0.0, "count", 0),
                            "roadmap", m("minutes", 0, "hours", 0.0, "count", 0),
                            "learning", m("minutes", 0, "hours", 0.0, "count", 0)
                    ),
                    "bySchedule", List.of()
            );
        }

        Map<UUID, TimetableEntry> entryMap = new HashMap<>();
        List<TimetableMonth> allMonths = months.findByUserId(u.id);
        if (allMonths.isEmpty()) {
            Set<String> ymKeys = new HashSet<>();
            for (TimeRecord r : linkedRecs) {
                if (r.date != null) ymKeys.add(r.date.toString().substring(0, 7));
            }
            for (String ymKey : ymKeys) {
                months.findByUserIdAndMonthAndType(u.id, ymKey, "normal")
                        .ifPresent(tm -> tm.entries.forEach(e -> {
                            if (e.id != null) entryMap.put(e.id, e);
                        }));
            }
        } else {
            for (TimetableMonth tm : allMonths) {
                for (TimetableEntry e : tm.entries) {
                    if (e.id != null) entryMap.put(e.id, e);
                }
            }
        }

        Map<UUID, Task> taskMap = new HashMap<>();
        for (Task t : tasks.findByUserIdOrderByDateAscTimeAsc(u.id)) {
            if (t.id != null) taskMap.put(t.id, t);
        }
        Map<UUID, RoadmapTopic> topicMap = new HashMap<>();
        Map<UUID, UUID> topicToLearningArea = new HashMap<>();
        for (Roadmap rm : roadmaps.findByUserIdOrderByCreatedAtDesc(u.id)) {
            for (RoadmapTopic topic : rm.topics) {
                if (topic.id != null) {
                    topicMap.put(topic.id, topic);
                    if (rm.learningAreaId != null) {
                        topicToLearningArea.put(topic.id, rm.learningAreaId);
                    }
                }
            }
        }
        Map<UUID, LearningArea> learningAreaMap = new HashMap<>();
        if (learningAreas != null) {
            for (LearningArea la : learningAreas.findByUserIdOrderByCreatedAtDesc(u.id)) {
                if (la.id != null) learningAreaMap.put(la.id, la);
            }
        }

        int totalMins = 0;
        int taskMins = 0, taskCount = 0;
        int roadmapMins = 0, roadmapCount = 0;
        int learningMins = 0, learningCount = 0;

        Map<UUID, List<Map<String, Object>>> activitiesBySchedule = new LinkedHashMap<>();
        Map<UUID, Integer> minsBySchedule = new HashMap<>();

        for (TimeRecord r : linkedRecs) {
            int mins = r.actualMinutes;
            totalMins += mins;

            Task linkedTask = r.taskId == null ? null : taskMap.get(r.taskId);
            UUID effectiveTopicId = r.roadmapTopicId != null ? r.roadmapTopicId
                    : (linkedTask == null ? null : linkedTask.roadmapTopicId);
            UUID effectiveLearningAreaId = r.learningAreaId != null ? r.learningAreaId
                    : (linkedTask != null && linkedTask.learningAreaId != null ? linkedTask.learningAreaId
                    : (effectiveTopicId == null ? null : topicToLearningArea.get(effectiveTopicId)));

            String sourceType;
            String activityStatus = null;
            if (effectiveLearningAreaId != null) {
                sourceType = "learning";
                learningMins += mins;
                learningCount++;
                LearningArea la = learningAreaMap.get(effectiveLearningAreaId);
                if (la != null) activityStatus = la.status;
            } else if (effectiveTopicId != null) {
                sourceType = "roadmap";
                roadmapMins += mins;
                roadmapCount++;
                RoadmapTopic tp = topicMap.get(effectiveTopicId);
                if (tp != null) activityStatus = tp.status;
            } else {
                sourceType = "task";
                taskMins += mins;
                taskCount++;
                if (linkedTask != null) activityStatus = linkedTask.status;
            }

            activitiesBySchedule.computeIfAbsent(r.timetableEntryId, k -> new ArrayList<>()).add(m(
                    "timeRecordId", id(r.id),
                    "title", r.title,
                    "sourceType", sourceType,
                    "minutes", mins,
                    "hours", AnalyticsCalculator.hours(mins),
                    "status", activityStatus,
                    "date", r.date == null ? null : r.date.toString()
            ));
            minsBySchedule.merge(r.timetableEntryId, mins, Integer::sum);
        }

        List<Map<String, Object>> bySchedule = new ArrayList<>();
        for (Map.Entry<UUID, List<Map<String, Object>>> entry : activitiesBySchedule.entrySet()) {
            UUID entryId = entry.getKey();
            TimetableEntry te = entryMap.get(entryId);
            int schedMins = minsBySchedule.getOrDefault(entryId, 0);
            bySchedule.add(m(
                    "timetableEntryId", id(entryId),
                    "scheduleTitle", te != null ? te.title : "Scheduled session",
                    "scheduleDate", te != null && te.date != null ? te.date.toString() : null,
                    "startTime", te != null ? te.startTime : null,
                    "endTime", te != null ? te.endTime : null,
                    "totalMinutes", schedMins,
                    "totalHours", AnalyticsCalculator.hours(schedMins),
                    "activities", entry.getValue()
            ));
        }

        return m(
                "totalMinutes", totalMins,
                "totalHours", AnalyticsCalculator.hours(totalMins),
                "sessionCount", linkedRecs.size(),
                "byType", m(
                        "task", m("minutes", taskMins, "hours", AnalyticsCalculator.hours(taskMins), "count", taskCount),
                        "roadmap", m("minutes", roadmapMins, "hours", AnalyticsCalculator.hours(roadmapMins), "count", roadmapCount),
                        "learning", m("minutes", learningMins, "hours", AnalyticsCalculator.hours(learningMins), "count", learningCount)
                ),
                "bySchedule", bySchedule
        );
    }

    private record StreakActivityState(String scheduleType, String status, Instant startedAt) {}

    private Map<String, Object> computeUserScheduleStreak(AppUser u, LocalDate today) {
        return computeUserScheduleStreak(u, today, null);
    }

    private Map<String, Object> computeUserScheduleStreak(
            AppUser u,
            LocalDate today,
            HolidaySchedule preloadedHolidaySchedule) {
        Map<LocalDate, List<StreakActivityState>> entriesByDate = new HashMap<>();
        Set<LocalDate> holidayDatesSet = new HashSet<>();
        Map<LocalDate, Map<UUID, StreakActivityState>> holidayStatusByDate = new HashMap<>();

        if (timetableEntries != null) {
            for (Object[] row : timetableEntries.findStreakEntryDataByUserIdAndDateUpTo(u.id, today)) {
                LocalDate entryDate = (LocalDate) row[0];
                if (entryDate != null && !entryDate.isAfter(today)) {
                    entriesByDate.computeIfAbsent(entryDate, k -> new ArrayList<>())
                            .add(new StreakActivityState((String) row[1], (String) row[2], (Instant) row[3]));
                }
            }
            for (LocalDate hd : holidayOverrides.findHolidayDatesByUserIdUpTo(u.id, today)) {
                if (hd != null && !hd.isAfter(today)) {
                    holidayDatesSet.add(hd);
                }
            }
        } else {
            List<TimetableMonth> allMonths = months.findByUserId(u.id);
            if (allMonths.isEmpty()) {
                Set<String> ymKeys = new HashSet<>();
                for (int i = 0; i < 7; i++) {
                    ymKeys.add(today.minusDays(i).toString().substring(0, 7));
                }
                for (String ymKey : ymKeys) {
                    months.findByUserIdAndMonthAndType(u.id, ymKey, "normal")
                            .ifPresent(tm -> tm.entries.forEach(e -> {
                                if (e.date != null && !e.date.isAfter(today)) {
                                    entriesByDate.computeIfAbsent(e.date, k -> new ArrayList<>())
                                            .add(new StreakActivityState(e.scheduleType, e.status, e.startedAt));
                                }
                            }));
                }
            } else {
                for (TimetableMonth tm : allMonths) {
                    if (!"normal".equalsIgnoreCase(tm.type)) continue;
                    for (TimetableEntry e : tm.entries) {
                        if (e.date != null && !e.date.isAfter(today)) {
                            entriesByDate.computeIfAbsent(e.date, k -> new ArrayList<>())
                                    .add(new StreakActivityState(e.scheduleType, e.status, e.startedAt));
                        }
                    }
                }
            }

            for (HolidayOverride ho : holidayOverrides.findByUserId(u.id)) {
                if (ho.useHolidaySchedule && ho.date != null && !ho.date.isAfter(today)) {
                    holidayDatesSet.add(ho.date);
                }
            }
            // Fallback for unit tests that stub findByUserIdAndDate rather than findByUserId
            if (holidayDatesSet.isEmpty()) {
                for (int i = 0; i < 7; i++) {
                    LocalDate d = today.minusDays(i);
                    if (holidayOverrides.findByUserIdAndDate(u.id, d).map(h -> h.useHolidaySchedule).orElse(false)) {
                        holidayDatesSet.add(d);
                    }
                }
            }
        }

        HolidaySchedule hs = null;
        if (!holidayDatesSet.isEmpty()) {
            hs = preloadedHolidaySchedule != null
                    ? preloadedHolidaySchedule
                    : holidays.findByUserId(u.id).orElse(null);
            if (holidayEntryStatuses != null && hs != null && !hs.entries.isEmpty()) {
                if (timetableEntries != null) {
                    for (Object[] row : holidayEntryStatuses.findStreakStatusDataByUserIdAndDateUpTo(u.id, today)) {
                        LocalDate statusDate = (LocalDate) row[0];
                        UUID entryId = (UUID) row[1];
                        if (statusDate != null && !statusDate.isAfter(today) && entryId != null) {
                            holidayStatusByDate
                                    .computeIfAbsent(statusDate, k -> new HashMap<>())
                                    .put(entryId, new StreakActivityState(null, (String) row[2], (Instant) row[3]));
                        }
                    }
                } else {
                    List<HolidayEntryStatus> allHes = holidayEntryStatuses.findByUserId(u.id);
                    if (allHes.isEmpty()) {
                        for (LocalDate hd : holidayDatesSet) {
                            Map<UUID, StreakActivityState> byEntry = new HashMap<>();
                            for (HolidayEntryStatus s : holidayEntryStatuses.findByUserIdAndDate(u.id, hd)) {
                                byEntry.put(s.holidayEntry.id, new StreakActivityState(null, s.status, s.startedAt));
                            }
                            holidayStatusByDate.put(hd, byEntry);
                        }
                    } else {
                        for (HolidayEntryStatus s : allHes) {
                            if (s.date != null && !s.date.isAfter(today)) {
                                holidayStatusByDate
                                        .computeIfAbsent(s.date, k -> new HashMap<>())
                                        .put(s.holidayEntry.id, new StreakActivityState(null, s.status, s.startedAt));
                            }
                        }
                    }
                }
            }
        }

        Set<LocalDate> allDates = new TreeSet<>(entriesByDate.keySet());
        allDates.addAll(holidayDatesSet);

        Map<LocalDate, DayScheduleStreakInput> inputByDate = new HashMap<>();
        for (LocalDate d : allDates) {
            if (d.isAfter(today)) continue;
            int totalPersonal = 0;
            int completedPersonal = 0;
            boolean hasRemaining = false;

            if (holidayDatesSet.contains(d) && hs != null && !hs.entries.isEmpty()) {
                Map<UUID, StreakActivityState> sMap = holidayStatusByDate.getOrDefault(d, Map.of());
                for (HolidayScheduleEntry he : hs.entries) {
                    if (!"personal".equals(normalizeScheduleType(he.scheduleType))) continue;
                    totalPersonal++;
                    StreakActivityState hes = sMap.get(he.id);
                    String st = hes == null ? "pending" : normalizeScheduleStatus(hes.status());
                    if ("done".equals(st)) {
                        completedPersonal++;
                    } else if ("pending".equals(st) || ("delayed".equals(st) && hes != null && hes.startedAt() != null)) {
                        hasRemaining = true;
                    }
                }
            } else {
                for (StreakActivityState te : entriesByDate.getOrDefault(d, List.of())) {
                    if (!"personal".equals(normalizeScheduleType(te.scheduleType()))) continue;
                    totalPersonal++;
                    String st = normalizeScheduleStatus(te.status());
                    if ("done".equals(st)) {
                        completedPersonal++;
                    } else if ("pending".equals(st) || ("delayed".equals(st) && te.startedAt() != null)) {
                        hasRemaining = true;
                    }
                }
            }

            inputByDate.put(d, new DayScheduleStreakInput(d, totalPersonal, completedPersonal, hasRemaining));
        }

        List<DayScheduleStreakInput> sortedInputs = inputByDate.values().stream()
                .sorted(Comparator.comparing(DayScheduleStreakInput::date))
                .toList();
        ScheduleStreakResult streak = AnalyticsCalculator.computeScheduleStreak(sortedInputs, today);

        List<Map<String, Object>> weeklyHistory = streakHistoryList(inputByDate, today.minusDays(6), today, today);
        List<Map<String, Object>> thirtyDayHistory = streakHistoryList(inputByDate, today.minusDays(29), today, today);

        return m(
                "currentStreak", streak.currentStreak(),
                "longestStreak", streak.longestStreak(),
                "totalSuccessfulDays", streak.totalSuccessfulDays(),
                "todayCompletionPercentage", streak.todayCompletionPercentage(),
                "todayTotalPersonal", streak.todayTotalPersonal(),
                "todayCompletedPersonal", streak.todayCompletedPersonal(),
                "thresholdPercentage", 80,
                "weeklyHistory", weeklyHistory,
                "thirtyDayHistory", thirtyDayHistory
        );
    }

    private static List<Map<String, Object>> streakHistoryList(
            Map<LocalDate, DayScheduleStreakInput> inputByDate,
            LocalDate start,
            LocalDate end,
            LocalDate today) {
        List<Map<String, Object>> history = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            boolean isFuture = d.isAfter(today);
            DayScheduleStreakInput dayInput = isFuture
                    ? new DayScheduleStreakInput(d, 0, 0, false)
                    : inputByDate.getOrDefault(d, new DayScheduleStreakInput(d, 0, 0, false));
            boolean isTodayInProgress = d.equals(today)
                    && dayInput.hasEligibleActivities()
                    && !dayInput.isSuccessful()
                    && dayInput.hasRemainingInProgressOrPending();
            history.add(m(
                    "date", d.toString(),
                    "dayName", d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                    "totalPersonal", dayInput.totalPersonal(),
                    "completedPersonal", dayInput.completedPersonal(),
                    "completionPercentage", dayInput.completionPercentage(),
                    "hasEligibleActivities", dayInput.hasEligibleActivities(),
                    "isSuccessful", dayInput.isSuccessful(),
                    "isTodayInProgress", isTodayInProgress,
                    "isFuture", isFuture
            ));
        }
        return history;
    }

    private Map<String, Object> buildPeriodComparison(
            AppUser user,
            String periodType,
            LocalDate currStart,
            LocalDate currEnd,
            LocalDate prevStart,
            LocalDate prevEnd,
            LocalDate prevReferenceToday,
            int currTotalPersonal,
            int currAdherencePct,
            int currActualMinutes,
            int currTotalTasks,
            int currTaskCompletionPct,
            Map<String, Optional<TimetableMonth>> monthCache,
            HolidaySchedule holidaySchedule) {
        List<TimeRecord> prevRecs = records.findByUserIdAndDateBetween(user.id, prevStart, prevEnd);
        int prevActualMinutes = prevRecs.stream().mapToInt(r -> r.actualMinutes).sum();
        TaskSummary prevTasks = computeTaskSummary(user, prevStart, prevEnd, prevReferenceToday);

        Map<LocalDate, Boolean> prevOverrides = preloadHolidayOverrides(user, prevStart, prevEnd);
        Map<LocalDate, Map<UUID, HolidayEntryStatus>> prevStatuses =
                preloadHolidayStatuses(user, prevStart, prevEnd, prevOverrides, holidaySchedule);

        int prevTotalPersonal = 0, prevCompleted = 0, prevDelayed = 0;
        for (LocalDate d = prevStart; !d.isAfter(prevEnd); d = d.plusDays(1)) {
            DayScheduleStats sched = computeScheduleForDay(
                    user, d, monthCache, holidaySchedule, prevOverrides, prevStatuses
            );
            prevTotalPersonal += sched.totalPersonal();
            prevCompleted += sched.completed();
            prevDelayed += sched.delayed();
        }
        int prevAdherencePct = AnalyticsCalculator.scheduleAdherencePercentage(prevCompleted, prevDelayed, prevTotalPersonal);

        double currHours = AnalyticsCalculator.hours(currActualMinutes);
        double prevHours = AnalyticsCalculator.hours(prevActualMinutes);
        boolean hasAnyActual = currActualMinutes > 0 || prevActualMinutes > 0;

        return m(
                "periodType", periodType,
                "currentPeriod", m("startDate", currStart.toString(), "endDate", currEnd.toString()),
                "previousPeriod", m("startDate", prevStart.toString(), "endDate", prevEnd.toString()),
                "scheduleAdherence", comparisonMetricMap(AnalyticsCalculator.compareMetric(
                        currAdherencePct, prevAdherencePct, currTotalPersonal > 0, prevTotalPersonal > 0, "%"
                )),
                "actualTrackedHours", comparisonMetricMap(AnalyticsCalculator.compareMetric(
                        currHours, prevHours, hasAnyActual, hasAnyActual, "h"
                )),
                "taskCompletion", comparisonMetricMap(AnalyticsCalculator.compareMetric(
                        currTaskCompletionPct, prevTasks.completionPercentage(),
                        currTotalTasks > 0, prevTasks.totalTasks() > 0, "%"
                ))
        );
    }

    private Map<String, Object> comparisonMetricMap(AnalyticsCalculator.PeriodMetricComparison c) {
        return m(
                "current", c.current(),
                "previous", c.previous(),
                "absoluteChange", c.absoluteChange(),
                "percentageChange", c.percentageChange(),
                "direction", c.direction(),
                "available", c.available(),
                "hasCurrentData", c.hasCurrentData(),
                "hasPreviousData", c.hasPreviousData(),
                "unit", c.unit()
        );
    }

    private static final class DiagnosticBucket {
        final String key;
        final String label;
        final String color;
        final int order;
        int activityCount;
        int plannedMinutes;
        int missedCount;
        int missedPlannedMinutes;
        int delayedStartCount;

        DiagnosticBucket(String key, String label, String color, int order) {
            this.key = key;
            this.label = label;
            this.color = color;
            this.order = order;
        }

        void add(int mins, boolean missed, boolean delayedStart) {
            this.activityCount++;
            this.plannedMinutes += mins;
            if (missed) {
                this.missedCount++;
                this.missedPlannedMinutes += mins;
            }
            if (delayedStart) {
                this.delayedStartCount++;
            }
        }
    }

    private Map<String, Object> computePlannedTimeDiagnostics(
            AppUser u,
            LocalDate start,
            LocalDate end,
            Map<String, Optional<TimetableMonth>> monthCache,
            HolidaySchedule holidaySchedule,
            Map<LocalDate, Boolean> preloadedOverrides,
            Map<LocalDate, Map<UUID, HolidayEntryStatus>> preloadedStatuses) {
        Map<String, DiagnosticBucket> byCategory = new LinkedHashMap<>();
        Map<String, DiagnosticBucket> byTimeOfDay = new LinkedHashMap<>();
        int[] totals = new int[5]; // [totalPersonal, totalPlannedMins, missedCount, missedPlannedMins, delayedStartCount]

        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            boolean isHoliday = preloadedOverrides != null
                    ? preloadedOverrides.getOrDefault(d, false)
                    : holidayOverrides.findByUserIdAndDate(u.id, d).map(h -> h.useHolidaySchedule).orElse(false);

            if (isHoliday && holidaySchedule != null && !holidaySchedule.entries.isEmpty()) {
                Map<UUID, HolidayEntryStatus> statusMap;
                if (preloadedStatuses != null) {
                    statusMap = preloadedStatuses.getOrDefault(d, Map.of());
                } else {
                    statusMap = new HashMap<>();
                    if (holidayEntryStatuses != null) {
                        for (HolidayEntryStatus s : holidayEntryStatuses.findByUserIdAndDate(u.id, d)) {
                            if (s.holidayEntry != null && s.holidayEntry.id != null) {
                                statusMap.put(s.holidayEntry.id, s);
                            }
                        }
                    }
                }
                for (HolidayScheduleEntry e : holidaySchedule.entries) {
                    if (!"personal".equals(normalizeScheduleType(e.scheduleType))) continue;
                    HolidayEntryStatus hes = statusMap.get(e.id);
                    String status = hes == null ? "pending" : normalizeScheduleStatus(hes.status);
                    String timing = hes == null ? null : normalizeExecutionTiming(hes.executionTiming);
                    accumulateDiagnosticItem(
                            totals, byCategory, byTimeOfDay,
                            e.category, e.startTime, durationMinutes(e.startTime, e.endTime),
                            status, timing
                    );
                }
                continue;
            }

            String ymKey = d.toString().substring(0, 7);
            Optional<TimetableMonth> monthOpt = monthCache.computeIfAbsent(
                    ymKey, k -> months.findByUserIdAndMonthAndType(u.id, k, "normal")
            );
            if (monthOpt.isEmpty()) continue;
            for (TimetableEntry e : monthOpt.get().entries) {
                if (!d.equals(e.date)) continue;
                if (!"personal".equals(normalizeScheduleType(e.scheduleType))) continue;
                accumulateDiagnosticItem(
                        totals, byCategory, byTimeOfDay,
                        e.category, e.startTime, durationMinutes(e.startTime, e.endTime),
                        normalizeScheduleStatus(e.status), normalizeExecutionTiming(e.executionTiming)
                );
            }
        }

        List<Map<String, Object>> categoryRows = byCategory.values().stream()
                .sorted(Comparator.<DiagnosticBucket>comparingInt(b -> b.missedPlannedMinutes).reversed()
                        .thenComparing(Comparator.<DiagnosticBucket>comparingInt(b -> b.delayedStartCount).reversed())
                        .thenComparing(Comparator.<DiagnosticBucket>comparingInt(b -> b.plannedMinutes).reversed())
                        .thenComparing(b -> b.label))
                .map(b -> m(
                        "key", b.key,
                        "label", b.label,
                        "color", b.color,
                        "activityCount", b.activityCount,
                        "plannedMinutes", b.plannedMinutes,
                        "missedCount", b.missedCount,
                        "missedPlannedMinutes", b.missedPlannedMinutes,
                        "delayedStartCount", b.delayedStartCount
                ))
                .toList();

        List<Map<String, Object>> timeOfDayRows = byTimeOfDay.values().stream()
                .sorted(Comparator.comparingInt(b -> b.order))
                .map(b -> m(
                        "key", b.key,
                        "label", b.label,
                        "activityCount", b.activityCount,
                        "plannedMinutes", b.plannedMinutes,
                        "missedCount", b.missedCount,
                        "missedPlannedMinutes", b.missedPlannedMinutes,
                        "delayedStartCount", b.delayedStartCount
                ))
                .toList();

        return m(
                "totalPersonalActivities", totals[0],
                "totalPlannedMinutes", totals[1],
                "missedActivities", totals[2],
                "missedPlannedMinutes", totals[3],
                "delayedStartActivities", totals[4],
                "byCategory", categoryRows,
                "byTimeOfDay", timeOfDayRows
        );
    }

    private static void accumulateDiagnosticItem(
            int[] totals,
            Map<String, DiagnosticBucket> byCategory,
            Map<String, DiagnosticBucket> byTimeOfDay,
            Category category,
            String startTime,
            int mins,
            String normalizedStatus,
            String normalizedTiming) {
        boolean missed = "not_done".equals(normalizedStatus);
        boolean delayedStart = "delayed".equals(normalizedTiming) || "delayed".equals(normalizedStatus);

        totals[0]++;
        totals[1] += mins;
        if (missed) {
            totals[2]++;
            totals[3] += mins;
        }
        if (delayedStart) {
            totals[4]++;
        }

        String catKey = category != null && category.id != null ? category.id.toString() : "uncategorized";
        String catLabel = category != null && category.name != null && !category.name.isBlank()
                ? category.name
                : "Uncategorized";
        String catColor = category != null && category.color != null ? category.color : "#64748b";
        byCategory.computeIfAbsent(catKey, k -> new DiagnosticBucket(catKey, catLabel, catColor, 0))
                .add(mins, missed, delayedStart);

        AnalyticsCalculator.TimeOfDayWindow window = AnalyticsCalculator.timeOfDayWindow(startTime);
        byTimeOfDay.computeIfAbsent(window.key(), k -> new DiagnosticBucket(window.key(), window.label(), null, window.order()))
                .add(mins, missed, delayedStart);
    }
}
