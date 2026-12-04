package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.security.OwnedReferences;
import com.timeflow.timetable.AvailableSlotsService;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/timetable")
@Transactional
public class TimetableController extends ApiSupport {
    final TimetableMonthRepository months;
    final CategoryRepository categories;
    final HolidayScheduleRepository holidays;
    final HolidayOverrideRepository overrides;
    final TaskRepository tasks;
    final LearningAreaRepository areas;
    final RoadmapTopicRepository topics;
    final AvailableSlotsService availableSlotsService;
    final ZoneId zone;

    @Autowired
    public TimetableController(
            TimetableMonthRepository m,
            CategoryRepository c,
            HolidayScheduleRepository h,
            HolidayOverrideRepository o,
            TaskRepository tasks,
            LearningAreaRepository areas,
            RoadmapTopicRepository topics,
            AvailableSlotsService availableSlotsService,
            @Value("${app.timezone}") String timezone) {
        this.months = m;
        this.categories = c;
        this.holidays = h;
        this.overrides = o;
        this.tasks = tasks;
        this.areas = areas;
        this.topics = topics;
        this.availableSlotsService = availableSlotsService;
        this.zone = ZoneId.of(timezone);
    }

    public TimetableController(
            TimetableMonthRepository m,
            CategoryRepository c,
            HolidayScheduleRepository h,
            HolidayOverrideRepository o,
            AvailableSlotsService availableSlotsService,
            String timezone) {
        this(m, c, h, o, null, null, null, availableSlotsService, timezone);
    }

    // Today's timetable is locked: entries cannot be added, edited, or deleted
    // for the current date (viewing is still always allowed). Tomorrow and all
    // future dates remain fully editable. "Today" is computed from the
    // configured app timezone rather than the server's default zone, so the
    // date can't drift a day off from the user's actual date.
    private void ensureDateIsEditable(LocalDate date) {
        if (date.equals(LocalDate.now(zone))) {
            throw new IllegalArgumentException("Today's timetable is locked and cannot be modified. Editing is available from tomorrow onward.");
        }
    }

    @GetMapping
    public Map<String, Object> get(@AuthenticationPrincipal AppUser u, @RequestParam(required = false) String month) {
        return timetable(getMonth(me(u), month == null ? YearMonth.now(zone).toString() : month));
    }

    @GetMapping("/available-slots")
    public Map<String, Object> availableSlots(
            @AuthenticationPrincipal AppUser u,
            @RequestParam(required = false) String date) {
        LocalDate d;
        try {
            d = date == null || date.isBlank() ? LocalDate.now(zone) : LocalDate.parse(date);
        } catch (Exception e) {
            throw new IllegalArgumentException("date must be YYYY-MM-DD");
        }
        return availableSlotsService.availableSlots(me(u), d);
    }

    @PostMapping("/complete-setup")
    public Map<String, Object> complete(@AuthenticationPrincipal AppUser u, @RequestBody(required = false) Map<String, Object> r) {
        TimetableMonth m = getMonth(me(u), Objects.toString(r == null ? null : r.get("month"), YearMonth.now(zone).toString()));
        m.initialSetupCompleted = true;
        m.updatedAt = Instant.now();
        months.saveAndFlush(m);
        return timetable(m);
    }

    @PostMapping("/weekday-pattern")
    public Map<String, Object> pattern(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        String month = req(r, "month");
        int day = number(r.get("dayOfWeek"), -1);
        if (day < 0 || day > 6) {
            throw new IllegalArgumentException("dayOfWeek must be 0 through 6");
        }
        TimetableMonth m = getMonth(user, month);
        List<Map<String, Object>> items = maps(r.get("patternItems"));
        validateItems(items);
        validateNoOverlaps(items);

        // Update or create recurring pattern for this day of week
        WeekdayPattern p = m.patterns.stream()
                .filter(x -> x.dayOfWeek == day)
                .findFirst()
                .orElseGet(() -> {
                    WeekdayPattern x = new WeekdayPattern(m, day);
                    m.patterns.add(x);
                    return x;
                });
        p.items.clear();
        for (Map<String, Object> x : items) {
            p.items.add(new PatternItem(
                    p,
                    req(x, "title"),
                    req(x, "startTime"),
                    req(x, "endTime"),
                    category(uuid(x.get("categoryId")), user, categories),
                    str(x, "description")
            ));
        }

        // Identify dates with date-specific overrides to preserve them
        Set<LocalDate> overriddenDates = m.entries.stream()
                .filter(e -> e.isOverride)
                .map(e -> e.date)
                .collect(Collectors.toSet());

        // Remove old non-override entries for this weekday
        m.entries.removeIf(e -> !e.isOverride && e.dayOfWeek == day);
        months.flush(); // Flush deletes so Hibernate does not insert-before-delete violating unique constraint

        // Generate schedule for all matching weekdays in the month that are not overridden
        YearMonth ym = YearMonth.parse(month);
        for (LocalDate d : matchingDays(ym, day)) {
            if (!overriddenDates.contains(d)) {
                for (Map<String, Object> x : items) {
                    m.entries.add(entry(m, d, x, user, false));
                }
            }
        }

        m.updatedAt = Instant.now();
        months.saveAndFlush(m);
        return timetable(m);
    }

    @PostMapping("/date-override")
    public Map<String, Object> override(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        TimetableMonth m = getMonth(user, req(r, "month"));
        LocalDate date = LocalDate.parse(req(r, "date"));
        if (!date.toString().startsWith(m.month)) {
            throw new IllegalArgumentException("Date must be in selected month");
        }
        ensureDateIsEditable(date);

        List<Map<String, Object>> entries = maps(r.get("entries"));
        validateItems(entries);
        validateNoOverlaps(entries);

        m.entries.removeIf(e -> e.date.equals(date));
        months.flush(); // Flush deletes before inserting overrides

        for (Map<String, Object> x : entries) {
            m.entries.add(entry(m, date, x, user, true));
        }

        m.updatedAt = Instant.now();
        months.saveAndFlush(m);
        return timetable(m);
    }

    @PostMapping("/date-override/reset")
    public Map<String, Object> reset(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        TimetableMonth m = getMonth(user, req(r, "month"));
        LocalDate date = LocalDate.parse(req(r, "date"));
        ensureDateIsEditable(date);

        m.entries.removeIf(e -> e.date.equals(date) && e.isOverride);
        months.flush();

        WeekdayPattern p = m.patterns.stream()
                .filter(x -> x.dayOfWeek == dow(date))
                .findFirst()
                .orElse(null);

        if (p != null && m.entries.stream().noneMatch(e -> e.date.equals(date) && !e.isOverride)) {
            for (PatternItem x : p.items) {
                m.entries.add(new TimetableEntry(m, date, x.title, x.startTime, x.endTime, x.category, x.description, false));
            }
        }

        m.updatedAt = Instant.now();
        months.saveAndFlush(m);
        return timetable(m);
    }

    @PostMapping("/entry")
    public Map<String, Object> add(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        TimetableMonth m = getMonth(user, req(r, "month"));
        @SuppressWarnings("unchecked")
        Map<String, Object> x = (Map<String, Object>) r.get("entry");
        String target = str(r, "targetDateOnly");
        if (target == null) {
            throw new IllegalArgumentException("targetDateOnly is required; use weekday-pattern for recurring entries");
        }
        LocalDate d = LocalDate.parse(target);
        if (!d.toString().startsWith(m.month)) {
            throw new IllegalArgumentException("Date must be in selected month");
        }
        ensureDateIsEditable(d);
        validateItems(List.of(x));
        List<TimetableEntry> sameDate = m.entries.stream().filter(o -> o.date.equals(d)).toList();
        validateNoOverlapWithExisting(str(x, "startTime"), str(x, "endTime"), sameDate, null);
        TimetableEntry e = entry(m, d, x, user, true);
        m.entries.add(e);
        months.saveAndFlush(m);
        return entry(e);
    }

    @PutMapping("/entry/{entryId}")
    public Map<String, Object> updateEntry(@AuthenticationPrincipal AppUser u, @PathVariable UUID entryId, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        TimetableMonth m = getMonth(user, req(r, "month"));
        TimetableEntry e = m.entries.stream().filter(x -> x.id.equals(entryId)).findFirst().orElseThrow();
        ensureDateIsEditable(e.date);
        @SuppressWarnings("unchecked")
        Map<String, Object> x = (Map<String, Object>) r.get("updates");
        String newStart = x.containsKey("startTime") ? req(x, "startTime") : e.startTime;
        String newEnd = x.containsKey("endTime") ? req(x, "endTime") : e.endTime;
        if (newStart.compareTo(newEnd) >= 0) {
            throw new IllegalArgumentException("endTime must be after startTime");
        }
        List<TimetableEntry> sameDate = m.entries.stream().filter(o -> o.date.equals(e.date)).toList();
        validateNoOverlapWithExisting(newStart, newEnd, sameDate, entryId);
        if (x.containsKey("title")) e.title = req(x, "title");
        e.startTime = newStart;
        e.endTime = newEnd;
        if (x.containsKey("description")) e.description = str(x, "description");
        if (x.containsKey("categoryId")) e.category = category(uuid(x.get("categoryId")), user, categories);
        if (x.containsKey("taskId") || x.containsKey("learningAreaId") || x.containsKey("roadmapTopicId")) {
            UUID rawTaskId = x.containsKey("taskId") ? uuid(x.get("taskId")) : e.taskId;
            UUID rawAreaId = x.containsKey("learningAreaId") ? uuid(x.get("learningAreaId")) : e.learningAreaId;
            UUID rawTopicId = x.containsKey("roadmapTopicId") ? uuid(x.get("roadmapTopicId")) : e.roadmapTopicId;
            OwnedReferences.ResolvedRefs refs = OwnedReferences.resolveCrossModuleRefs(
                    user.id, rawTaskId, null, rawAreaId, rawTopicId, tasks, null, areas, topics);
            e.taskId = refs.taskId();
            e.learningAreaId = refs.learningAreaId();
            e.roadmapTopicId = refs.roadmapTopicId();
        }
        months.saveAndFlush(m);
        return entry(e);
    }

    @DeleteMapping("/entry/{entryId}")
    public Map<String, Object> deleteEntry(
            @AuthenticationPrincipal AppUser u,
            @PathVariable UUID entryId,
            @RequestParam String month) {
        TimetableMonth m = getMonth(me(u), month);
        TimetableEntry e = m.entries.stream().filter(x -> x.id.equals(entryId)).findFirst().orElseThrow();
        ensureDateIsEditable(e.date);
        m.entries.remove(e);
        months.saveAndFlush(m);
        return m("success", true);
    }

    @GetMapping("/holiday")
    public Map<String, Object> holiday(@AuthenticationPrincipal AppUser u) {
        return holiday(getHoliday(me(u)));
    }

    @PostMapping("/holiday")
    public Map<String, Object> holidayUpdate(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        List<Map<String, Object>> entries = maps(r.get("entries"));
        validateItems(entries);
        validateNoOverlaps(entries);
        HolidaySchedule h = getHoliday(user);
        h.entries.clear();
        for (Map<String, Object> x : entries) {
            h.entries.add(new HolidayScheduleEntry(
                    h,
                    req(x, "title"),
                    req(x, "startTime"),
                    req(x, "endTime"),
                    category(uuid(x.get("categoryId")), user, categories),
                    str(x, "description")
            ));
        }
        h.updatedAt = Instant.now();
        holidays.saveAndFlush(h);
        return holiday(h);
    }

    @GetMapping("/holiday-overrides")
    public List<?> holidayList(@AuthenticationPrincipal AppUser u, @RequestParam String month) {
        YearMonth ym = YearMonth.parse(month);
        return overrides.findByUserIdAndDateBetween(me(u).id, ym.atDay(1), ym.atEndOfMonth()).stream()
                .map(this::holidayOverride)
                .toList();
    }

    @GetMapping("/holiday-override")
    public Map<String, Object> holidayOne(@AuthenticationPrincipal AppUser u, @RequestParam String date) {
        return overrides.findByUserIdAndDate(me(u).id, LocalDate.parse(date))
                .map(this::holidayOverride)
                .orElse(m("date", date, "useHolidaySchedule", false, "promptAnswered", false));
    }

    @PostMapping("/holiday-override")
    public Map<String, Object> holidaySet(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        LocalDate date = LocalDate.parse(req(r, "date"));
        ensureDateIsEditable(date);
        HolidayOverride h = overrides.findByUserIdAndDate(user.id, date)
                .orElseGet(() -> new HolidayOverride(user, date, bool(r.get("useHolidaySchedule"), false)));
        h.useHolidaySchedule = bool(r.get("useHolidaySchedule"), false);
        h.promptAnswered = true;
        return holidayOverride(overrides.saveAndFlush(h));
    }

    @PostMapping("/rollover")
    public Map<String, Object> rollover(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        String fromMonth = req(r, "fromMonth");
        String toMonth = req(r, "toMonth");
        String action = req(r, "action");
        YearMonth.parse(fromMonth);
        YearMonth toYm = YearMonth.parse(toMonth);
        if (fromMonth.equals(toMonth)) {
            throw new IllegalArgumentException("fromMonth and toMonth must differ");
        }
        if (!action.equals("continued") && !action.equals("new")) {
            throw new IllegalArgumentException("action must be 'continued' or 'new'");
        }

        // Get-or-create the target month. For "new", this alone is the entire effect:
        // an empty timetable exists for the month and nothing is copied into it.
        TimetableMonth to = getMonth(user, toMonth);
        int entriesCreated = 0;

        if (action.equals("continued")) {
            TimetableMonth from = getMonth(user, fromMonth);

            // Preserve any date-specific overrides the target month already has
            Set<LocalDate> overriddenDates = to.entries.stream()
                    .filter(e -> e.isOverride)
                    .map(e -> e.date)
                    .collect(Collectors.toSet());

            // Copy each weekday pattern from the source month into the target month
            Set<Integer> patternDays = new HashSet<>();
            Map<Integer, WeekdayPattern> targetPatternsByDay = new HashMap<>();
            for (WeekdayPattern sourcePattern : from.patterns) {
                if (sourcePattern.items.isEmpty()) continue;
                int day = sourcePattern.dayOfWeek;
                patternDays.add(day);

                WeekdayPattern targetPattern = to.patterns.stream()
                        .filter(x -> x.dayOfWeek == day)
                        .findFirst()
                        .orElseGet(() -> {
                            WeekdayPattern x = new WeekdayPattern(to, day);
                            to.patterns.add(x);
                            return x;
                        });
                targetPattern.items.clear();
                for (PatternItem src : sourcePattern.items) {
                    targetPattern.items.add(new PatternItem(targetPattern, src.title, src.startTime, src.endTime, src.category, src.description));
                }
                targetPatternsByDay.put(day, targetPattern);
            }

            // Remove previously generated (non-override) entries for the weekdays being rolled
            // over so re-running rollover for the same transition never duplicates data.
            to.entries.removeIf(e -> !e.isOverride && patternDays.contains(e.dayOfWeek));
            months.flush(); // Flush deletes so Hibernate does not insert-before-delete violating unique constraint

            // Apply each copied weekday pattern to every matching date in the target month
            for (int day : patternDays) {
                WeekdayPattern targetPattern = targetPatternsByDay.get(day);
                for (LocalDate d : matchingDays(toYm, day)) {
                    if (!overriddenDates.contains(d)) {
                        for (PatternItem src : targetPattern.items) {
                            to.entries.add(new TimetableEntry(to, d, src.title, src.startTime, src.endTime, src.category, src.description, false));
                            entriesCreated++;
                        }
                    }
                }
            }
        }

        to.updatedAt = Instant.now();
        months.saveAndFlush(to);
        return m("success", true, "action", action, "fromMonth", fromMonth, "toMonth", toMonth, "entriesCreated", entriesCreated);
    }

    private TimetableMonth getMonth(AppUser u, String month) {
        YearMonth.parse(month);
        return months.findByUserIdAndMonthAndType(u.id, month, "normal")
                .orElseGet(() -> months.save(new TimetableMonth(u, month)));
    }

    private HolidaySchedule getHoliday(AppUser u) {
        return holidays.findByUserId(u.id).orElseGet(() -> holidays.save(new HolidaySchedule(u)));
    }

    static int dow(LocalDate d) {
        return d.getDayOfWeek().getValue() % 7;
    }

    static List<LocalDate> matchingDays(YearMonth ym, int day) {
        List<LocalDate> x = new ArrayList<>();
        for (LocalDate d = ym.atDay(1); !d.isAfter(ym.atEndOfMonth()); d = d.plusDays(1)) {
            if (dow(d) == day) x.add(d);
        }
        return x;
    }

    private TimetableEntry entry(TimetableMonth m, LocalDate d, Map<String, Object> x, AppUser u, boolean over) {
        TimetableEntry e = new TimetableEntry(
                m,
                d,
                req(x, "title"),
                req(x, "startTime"),
                req(x, "endTime"),
                category(uuid(x.get("categoryId")), u, categories),
                str(x, "description"),
                over
        );
        OwnedReferences.ResolvedRefs refs = OwnedReferences.resolveCrossModuleRefs(
                u.id,
                uuid(x.get("taskId")),
                null,
                uuid(x.get("learningAreaId")),
                uuid(x.get("roadmapTopicId")),
                tasks,
                null,
                areas,
                topics
        );
        e.taskId = refs.taskId();
        e.learningAreaId = refs.learningAreaId();
        e.roadmapTopicId = refs.roadmapTopicId();
        return e;
    }

    private Map<String, Object> timetable(TimetableMonth m) {
        Map<String, List<Map<String, Object>>> p = new LinkedHashMap<>();
        for (WeekdayPattern x : m.patterns) {
            p.put(String.valueOf(x.dayOfWeek), x.items.stream().map(i -> m(
                    "id", id(i.id),
                    "dayOfWeek", x.dayOfWeek,
                    "title", i.title,
                    "startTime", i.startTime,
                    "endTime", i.endTime,
                    "categoryId", i.category == null ? null : id(i.category.id),
                    "category", i.category == null ? null : m(
                            "id", id(i.category.id),
                            "name", i.category.name,
                            "color", i.category.color,
                            "icon", i.category.icon
                    ),
                    "description", i.description
            )).toList());
        }

        Map<UUID, String> areaTitles = new HashMap<>();
        if (areas != null && m.entries.stream().anyMatch(e -> e.learningAreaId != null)) {
            for (LearningArea a : areas.findByUserIdOrderByCreatedAtDesc(m.user.id)) {
                areaTitles.put(a.id, a.title);
            }
        }
        Map<UUID, String> topicTitles = new HashMap<>();
        if (topics != null && m.entries.stream().anyMatch(e -> e.roadmapTopicId != null)) {
            for (TimetableEntry e : m.entries) {
                if (e.roadmapTopicId != null && !topicTitles.containsKey(e.roadmapTopicId)) {
                    topics.findByIdAndRoadmapUserId(e.roadmapTopicId, m.user.id)
                            .ifPresent(t -> topicTitles.put(t.id, t.title));
                }
            }
        }

        return m(
                "id", id(m.id),
                "userId", id(m.user.id),
                "month", m.month,
                "type", m.type,
                "entries", m.entries.stream().sorted(Comparator.comparing(e -> e.date.toString() + e.startTime)).map(e -> entry(e, areaTitles, topicTitles)).toList(),
                "initialSetupCompleted", m.initialSetupCompleted,
                "overriddenDates", m.entries.stream().filter(e -> e.isOverride).map(e -> e.date.toString()).distinct().toList(),
                "weekdayPatterns", p,
                "updatedAt", iso(m.updatedAt)
        );
    }

    private Map<String, Object> entry(TimetableEntry e) {
        return entry(e, null, null);
    }

    private Map<String, Object> entry(TimetableEntry e, Map<UUID, String> areaTitles, Map<UUID, String> topicTitles) {
        UUID userId = e.timetableMonth != null && e.timetableMonth.user != null ? e.timetableMonth.user.id : null;
        String areaTitle = e.learningAreaId == null ? null
                : (areaTitles != null ? areaTitles.get(e.learningAreaId)
                : (areas == null || userId == null ? null : areas.findByIdAndUserId(e.learningAreaId, userId).map(a -> a.title).orElse(null)));
        String topicTitle = e.roadmapTopicId == null ? null
                : (topicTitles != null ? topicTitles.get(e.roadmapTopicId)
                : (topics == null || userId == null ? null : topics.findByIdAndRoadmapUserId(e.roadmapTopicId, userId).map(t -> t.title).orElse(null)));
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
                "taskId", id(e.taskId),
                "learningAreaId", id(e.learningAreaId),
                "learningAreaTitle", areaTitle,
                "roadmapTopicId", id(e.roadmapTopicId),
                "roadmapTopicTitle", topicTitle
        );
    }

    private Map<String, Object> holiday(HolidaySchedule h) {
        return m(
                "id", id(h.id),
                "userId", id(h.user.id),
                "title", h.title,
                "entries", h.entries.stream().map(e -> m(
                        "id", id(e.id),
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
                        "description", e.description
                )).toList(),
                "updatedAt", iso(h.updatedAt)
        );
    }

    private Map<String, Object> holidayOverride(HolidayOverride h) {
        return m(
                "date", h.date.toString(),
                "useHolidaySchedule", h.useHolidaySchedule,
                "promptAnswered", h.promptAnswered
        );
    }

    private static String req(Map<String, Object> r, String k) {
        String x = str(r, k);
        if (x == null || x.isBlank()) throw new IllegalArgumentException(k + " is required");
        return x;
    }

    private static String str(Map<String, Object> r, String k) {
        return r.get(k) == null ? null : r.get(k).toString();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> maps(Object o) {
        if (!(o instanceof List<?> l)) throw new IllegalArgumentException("Expected an array");
        return l.stream().map(x -> (Map<String, Object>) x).toList();
    }

    private static void validateItems(List<Map<String, Object>> xs) {
        for (Map<String, Object> x : xs) {
            req(x, "title");
            if (req(x, "startTime").compareTo(req(x, "endTime")) >= 0) {
                throw new IllegalArgumentException("endTime must be after startTime");
            }
        }
    }

    /**
     * Half-open interval overlap: [aStart,aEnd) vs [bStart,bEnd). Two entries
     * that only touch at a boundary (one's endTime equals the other's
     * startTime) are NOT an overlap. Times are "HH:mm" strings; lexical
     * comparison already matches chronological order elsewhere in this
     * class (see validateItems), so no time parsing is introduced here.
     */
    private static boolean overlaps(String aStart, String aEnd, String bStart, String bEnd) {
        return aStart.compareTo(bEnd) < 0 && bStart.compareTo(aEnd) < 0;
    }

    /**
     * Rejects a batch of entries being written together (a weekday pattern's
     * items for one day, a date-override's entries for one date, or the
     * holiday schedule's entries) if any two of them overlap. Each item is
     * assumed to already have valid, present startTime/endTime (see
     * validateItems), which must run first.
     */
    private static void validateNoOverlaps(List<Map<String, Object>> xs) {
        for (int i = 0; i < xs.size(); i++) {
            for (int j = i + 1; j < xs.size(); j++) {
                String aStart = str(xs.get(i), "startTime");
                String aEnd = str(xs.get(i), "endTime");
                String bStart = str(xs.get(j), "startTime");
                String bEnd = str(xs.get(j), "endTime");
                if (overlaps(aStart, aEnd, bStart, bEnd)) {
                    throw new IllegalArgumentException(
                            "Timetable entries cannot overlap: \"" + str(xs.get(i), "title") + "\" ("
                                    + aStart + "-" + aEnd + ") overlaps \"" + str(xs.get(j), "title") + "\" ("
                                    + bStart + "-" + bEnd + ")");
                }
            }
        }
    }

    /**
     * Rejects a new or edited single entry's time range if it overlaps any
     * other entry already persisted for the same date. Pass the id of the
     * entry being edited as excludeId so an update is never rejected as
     * overlapping with itself; pass null when adding a brand-new entry.
     * `sameDateEntries` must already be scoped to one user's timetable
     * month (see getMonth), so this never compares across users.
     */
    private static void validateNoOverlapWithExisting(String start, String end, List<TimetableEntry> sameDateEntries, UUID excludeId) {
        for (TimetableEntry other : sameDateEntries) {
            if (excludeId != null && excludeId.equals(other.id)) continue;
            if (overlaps(start, end, other.startTime, other.endTime)) {
                throw new IllegalArgumentException(
                        "Timetable entry overlaps with existing entry \"" + other.title + "\" ("
                                + other.startTime + "-" + other.endTime + ")");
            }
        }
    }
}
