package com.timeflow.demo;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.settings.AdminSettings;
import com.timeflow.settings.AdminSettingsService;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/**
 * TIMEFLOW-FIX-30 Stage 3: creates one isolated demo session - a real {@link AppUser} row
 * flagged {@code isDemo}, never a shared or reused account - and pre-populates it with
 * coherent, realistic sample data across every module (Dashboard, Tasks, Timetable, Learning,
 * Roadmap, Time Tracking, Analytics), so the visitor's first screen is never empty.
 *
 * <p>Deliberately writes directly through the same repositories/entities every other controller
 * uses, exactly as a real signup would end up doing - no parallel "demo" schema or in-memory
 * fixture layer. That is what gives a demo session the exact same per-user data isolation,
 * ownership checks, and Dashboard/Analytics calculations as any other account, for free.
 *
 * <p>TIMEFLOW-FIX-30 Stage 10: this is also where the admin-editable demo settings are <em>enforced</em>, because it
 * is the single place a demo session comes into existence. {@link #createDemoSession()} reads the current {@link
 * AdminSettings} first and, when the demo is turned off, refuses with {@link DemoDisabledException} before anything
 * is written - so the refusal holds for any caller, not just the button the UI hides. The lifetime and inactivity
 * timeout it then stamps on the new session are the ones in force at that moment and stay with that session.
 */
@Service
public class DemoDataSeeder {

    private final UserRepository users;
    private final CategoryRepository categories;
    private final TaskRepository tasks;
    private final TimetableMonthRepository timetableMonths;
    private final LearningAreaRepository learningAreas;
    private final RoadmapRepository roadmaps;
    private final MonthlyRoadmapSelectionRepository monthlySelections;
    private final TimeRecordRepository timeRecords;
    private final PasswordEncoder passwordEncoder;
    private final EntityManager em;
    private final ZoneId zone;
    private final Supplier<AdminSettings> demoSettings;

    /**
     * Keeps the pre-Stage-10 shape: a seeder that applies the built-in defaults (demo on, 2 hours, 30 minutes).
     * The application itself uses the constructor below; this one exists so code that builds a seeder directly
     * (the existing seeding tests) is unchanged.
     */
    public DemoDataSeeder(
            UserRepository users,
            CategoryRepository categories,
            TaskRepository tasks,
            TimetableMonthRepository timetableMonths,
            LearningAreaRepository learningAreas,
            RoadmapRepository roadmaps,
            MonthlyRoadmapSelectionRepository monthlySelections,
            TimeRecordRepository timeRecords,
            PasswordEncoder passwordEncoder,
            EntityManager em,
            String timezone) {
        this(users, categories, tasks, timetableMonths, learningAreas, roadmaps, monthlySelections, timeRecords,
                passwordEncoder, em, timezone, AdminSettings::defaults);
    }

    @Autowired
    public DemoDataSeeder(
            UserRepository users,
            CategoryRepository categories,
            TaskRepository tasks,
            TimetableMonthRepository timetableMonths,
            LearningAreaRepository learningAreas,
            RoadmapRepository roadmaps,
            MonthlyRoadmapSelectionRepository monthlySelections,
            TimeRecordRepository timeRecords,
            PasswordEncoder passwordEncoder,
            EntityManager em,
            @Value("${app.timezone}") String timezone,
            AdminSettingsService adminSettings) {
        this(users, categories, tasks, timetableMonths, learningAreas, roadmaps, monthlySelections, timeRecords,
                passwordEncoder, em, timezone, adminSettings::current);
    }

    private DemoDataSeeder(
            UserRepository users,
            CategoryRepository categories,
            TaskRepository tasks,
            TimetableMonthRepository timetableMonths,
            LearningAreaRepository learningAreas,
            RoadmapRepository roadmaps,
            MonthlyRoadmapSelectionRepository monthlySelections,
            TimeRecordRepository timeRecords,
            PasswordEncoder passwordEncoder,
            EntityManager em,
            String timezone,
            Supplier<AdminSettings> demoSettings) {
        this.users = users;
        this.categories = categories;
        this.tasks = tasks;
        this.timetableMonths = timetableMonths;
        this.learningAreas = learningAreas;
        this.roadmaps = roadmaps;
        this.monthlySelections = monthlySelections;
        this.timeRecords = timeRecords;
        this.passwordEncoder = passwordEncoder;
        this.em = em;
        this.zone = ZoneId.of(timezone);
        this.demoSettings = demoSettings;
    }

    /**
     * Creates and fully seeds one new demo session. Never reuses or mutates another session's row.
     *
     * @throws DemoDisabledException when an administrator has turned the public demo off (nothing is created)
     */
    @Transactional
    public AppUser createDemoSession() {
        AdminSettings config = demoSettings.get();
        if (!config.demoEnabled()) {
            throw new DemoDisabledException();
        }
        AppUser user = createDemoUser(config);
        LocalDate today = LocalDate.now(zone);

        Map<String, Category> cats = seedCategories(user);
        seedProfileAndSettings(user);
        seedTasks(user, cats, today);
        seedTimetable(user, cats, today);
        LearningArea dsaArea = seedLearningAreas(user, cats);
        seedRoadmap(user, cats, dsaArea, today);
        seedTimeRecords(user, cats, today);

        return user;
    }

    private AppUser createDemoUser(AdminSettings config) {
        // Full UUID (not a shortened/guessable form) for both the email local-part and the
        // username, so two demo sessions created at the same instant can never collide with
        // the unique constraints already on users.email/users.username.
        String token = UUID.randomUUID().toString();
        // Never revealed to the visitor and never usable via POST /api/auth/login: this random,
        // never-issued password only exists to satisfy the NOT NULL passwordHash column - the
        // demo token returned by DemoController is the only way into this session.
        String unusablePassword = UUID.randomUUID().toString();
        AppUser user = new AppUser("demo-" + token + "@timeflow.demo", "demo-" + token, passwordEncoder.encode(unusablePassword));
        user.isDemo = true;
        Instant now = Instant.now();
        // Stage 10: both limits are the ones in force right now and are recorded on this session, so a later
        // change to the settings never touches it (see DemoSessionPolicy#inactivityTimeout).
        user.demoExpiresAt = now.plus(config.maxLifetime());
        user.demoInactivityTimeoutMinutes = config.demoInactivityTimeoutMinutes();
        user.demoLastActivityAt = now;
        return users.save(user);
    }

    private void seedProfileAndSettings(AppUser user) {
        Profile profile = new Profile(user);
        profile.fullName = "Demo Explorer";
        profile.position = "Exploring TimeFlow";
        profile.mainGoal = "See what a productive week looks like in TimeFlow";
        profile.dayStart = "08:00";
        profile.dayEnd = "22:00";
        profile.dailyGoalHours = 6;
        profile.weeklyTargetHours = 30;
        profile.workStyle = "Balanced focus blocks with regular breaks";
        em.persist(profile);

        UserSettings settings = new UserSettings(user);
        em.persist(settings);
    }

    private Map<String, Category> seedCategories(AppUser user) {
        Map<String, Category> byKey = new LinkedHashMap<>();
        byKey.put("work", categories.save(new Category(user, "Work", "#6366F1", null)));
        byKey.put("learning", categories.save(new Category(user, "Learning", "#10B981", null)));
        byKey.put("personal", categories.save(new Category(user, "Personal", "#F59E0B", null)));
        byKey.put("fitness", categories.save(new Category(user, "Fitness", "#EC4899", null)));
        return byKey;
    }

    private void seedTasks(AppUser user, Map<String, Category> cats, LocalDate today) {
        addTask(user, cats.get("work"), "Finish onboarding checklist", today, "09:30", "high", 45, "pending");
        addTask(user, cats.get("work"), "Review project plan", today, "11:00", "medium", 30, "in_progress");
        addTask(user, cats.get("learning"), "Read chapter 3 of algorithms book", today, "17:00", "medium", 40, "pending");
        addTask(user, cats.get("fitness"), "Morning run", today, "07:00", "low", 30, "completed");
        addTask(user, cats.get("personal"), "Plan weekend trip", today.plusDays(1), null, "low", 20, "pending");
        addTask(user, cats.get("work"), "Prepare presentation slides", today.minusDays(1), "14:00", "high", 90, "completed");
    }

    private void addTask(AppUser user, Category category, String title, LocalDate date, String time,
                          String priority, int estimatedMinutes, String status) {
        Task t = new Task();
        t.user = user;
        t.title = title;
        t.date = date;
        t.time = time;
        t.priority = priority;
        t.category = category;
        t.estimatedTimeMinutes = estimatedMinutes;
        t.status = status;
        if ("completed".equals(status)) {
            t.completedAt = date.atTime(time == null ? LocalTime.of(18, 0) : LocalTime.parse(time)).atZone(zone).toInstant();
        }
        tasks.save(t);
    }

    private void seedTimetable(AppUser user, Map<String, Category> cats, LocalDate today) {
        YearMonth ym = YearMonth.from(today);
        TimetableMonth month = new TimetableMonth(user, ym.toString());
        // Without this, TimetableView.tsx's isFirstTimeSetup shows the onboarding wizard instead
        // of the schedule this method is about to populate.
        month.initialSetupCompleted = true;

        // A Monday-Friday weekday pattern, applied to every matching date in the current month -
        // exactly what POST /timetable/weekday-pattern would produce, so the seeded month looks
        // like a real, lived-in schedule rather than a handful of one-off entries.
        record Item(String title, String start, String end, Category category, String description) {}
        List<Item> items = List.of(
                new Item("Focused Work Block", "09:00", "11:30", cats.get("work"), "Deep work on top-priority tasks"),
                new Item("Study Session", "16:00", "17:00", cats.get("learning"), "Steady progress on the current learning area")
        );

        for (int day = 1; day <= 5; day++) { // Monday(1) .. Friday(5)
            WeekdayPattern pattern = new WeekdayPattern(month, day);
            month.patterns.add(pattern);
            for (Item item : items) {
                pattern.items.add(new PatternItem(pattern, item.title(), item.start(), item.end(), item.category(), item.description()));
            }
            for (LocalDate d : matchingWeekdaysInMonth(ym, day)) {
                for (Item item : items) {
                    month.entries.add(new TimetableEntry(month, d, item.title(), item.start(), item.end(), item.category(), item.description(), false));
                }
            }
        }

        timetableMonths.save(month);
    }

    /** Every date in {@code ym} whose day-of-week matches {@code targetDow} (0=Sunday..6=Saturday). */
    private static List<LocalDate> matchingWeekdaysInMonth(YearMonth ym, int targetDow) {
        List<LocalDate> matches = new ArrayList<>();
        for (LocalDate d = ym.atDay(1); !d.isAfter(ym.atEndOfMonth()); d = d.plusDays(1)) {
            if (d.getDayOfWeek().getValue() % 7 == targetDow) {
                matches.add(d);
            }
        }
        return matches;
    }

    private LearningArea seedLearningAreas(AppUser user, Map<String, Category> cats) {
        LocalDate today = LocalDate.now(zone);

        LearningArea dsa = new LearningArea();
        dsa.user = user;
        dsa.title = "Data Structures & Algorithms";
        dsa.description = "Core CS fundamentals for technical interviews";
        dsa.category = cats.get("learning");
        dsa.goal = "Get comfortable with the fundamentals";
        dsa.status = "active";
        dsa.type = "course";
        dsa.targetCompletionDate = today.plusDays(60);
        dsa.progressPercentage = 40;
        dsa.totalHoursSpent = 18.5;
        dsa = learningAreas.save(dsa);

        LearningArea cert = new LearningArea();
        cert.user = user;
        cert.title = "Cloud Solutions Architect";
        cert.description = "Certification prep";
        cert.category = cats.get("learning");
        cert.goal = "Pass the certification exam";
        cert.status = "active";
        cert.type = "certification";
        cert.targetCompletionDate = today.plusDays(90);
        cert.progressPercentage = 15;
        cert.totalHoursSpent = 6.0;
        learningAreas.save(cert);

        LearningArea reactCourse = new LearningArea();
        reactCourse.user = user;
        reactCourse.title = "Advanced Frontend Patterns";
        reactCourse.description = "Component design and state management patterns";
        reactCourse.category = cats.get("learning");
        reactCourse.goal = "Level up frontend architecture skills";
        reactCourse.status = "completed";
        reactCourse.type = "course";
        reactCourse.progressPercentage = 100;
        reactCourse.totalHoursSpent = 22.0;
        learningAreas.save(reactCourse);

        return dsa;
    }

    private void seedRoadmap(AppUser user, Map<String, Category> cats, LearningArea learningArea, LocalDate today) {
        String currentMonth = YearMonth.from(today).toString();
        String nextMonth = YearMonth.from(today).plusMonths(1).toString();

        Roadmap roadmap = new Roadmap();
        roadmap.user = user;
        roadmap.title = "Backend Engineering Learning Path";
        roadmap.description = "A guided path through core backend engineering topics";
        roadmap.learningAreaId = learningArea.id;
        roadmap.month = currentMonth;

        roadmap.topics.add(topic(roadmap, "Arrays & Strings", currentMonth, currentMonth, 0, "completed",
                6.0, 7.0, 100, cats.get("learning"), today.minusDays(4)));
        roadmap.topics.add(topic(roadmap, "Linked Lists & Trees", currentMonth, currentMonth, 1, "in_progress",
                8.0, 3.0, 35, cats.get("learning"), null));
        roadmap.topics.add(topic(roadmap, "Dynamic Programming", nextMonth, nextMonth, 2, "pending",
                10.0, null, 0, cats.get("learning"), null));

        roadmap = roadmaps.save(roadmap);

        MonthlyRoadmapSelection selection = new MonthlyRoadmapSelection(user, currentMonth, roadmap);
        monthlySelections.save(selection);
    }

    private RoadmapTopic topic(Roadmap roadmap, String title, String month, String originalMonth, int orderIndex,
                                String status, Double estimatedHours, Double actualHoursSpent, int progressPercentage,
                                Category category, LocalDate completedOn) {
        RoadmapTopic t = new RoadmapTopic();
        t.roadmap = roadmap;
        t.title = title;
        t.month = month;
        t.originalMonth = originalMonth;
        t.orderIndex = orderIndex;
        t.status = status;
        t.estimatedHours = estimatedHours;
        t.actualHoursSpent = actualHoursSpent;
        t.progressPercentage = progressPercentage;
        t.category = category;
        if (completedOn != null) {
            t.completedAt = completedOn.atTime(17, 0).atZone(zone).toInstant();
        }
        return t;
    }

    private void seedTimeRecords(AppUser user, Map<String, Category> cats, LocalDate today) {
        record Entry(int daysAgo, String title, Category category, LocalTime start, int minutes) {}
        List<Entry> entries = List.of(
                new Entry(6, "Focused Work Block", cats.get("work"), LocalTime.of(9, 0), 150),
                new Entry(5, "Study Session", cats.get("learning"), LocalTime.of(16, 0), 60),
                new Entry(4, "Focused Work Block", cats.get("work"), LocalTime.of(9, 0), 130),
                new Entry(3, "Morning run", cats.get("fitness"), LocalTime.of(7, 0), 35),
                new Entry(3, "Study Session", cats.get("learning"), LocalTime.of(16, 0), 75),
                new Entry(2, "Focused Work Block", cats.get("work"), LocalTime.of(9, 0), 140),
                new Entry(1, "Prepare presentation slides", cats.get("work"), LocalTime.of(14, 0), 90),
                new Entry(0, "Morning run", cats.get("fitness"), LocalTime.of(7, 0), 30)
        );

        for (Entry entry : entries) {
            LocalDate date = today.minusDays(entry.daysAgo());
            Instant start = date.atTime(entry.start()).atZone(zone).toInstant();
            Instant end = start.plus(Duration.ofMinutes(entry.minutes()));

            TimeRecord tr = new TimeRecord();
            tr.user = user;
            tr.title = entry.title();
            tr.category = entry.category();
            tr.plannedMinutes = entry.minutes();
            tr.actualMinutes = entry.minutes();
            tr.startTime = start;
            tr.endTime = end;
            tr.date = date;
            timeRecords.save(tr);
        }
    }
}
