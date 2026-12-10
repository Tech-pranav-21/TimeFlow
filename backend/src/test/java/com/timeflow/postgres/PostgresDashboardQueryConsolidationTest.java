package com.timeflow.postgres;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.security.JwtService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P3.2 regression and Hibernate SQL query-count verification for GET /api/dashboard
 * against a real PostgreSQL database.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-integration-test-secret-0123456789-abcdefghijklmnop",
        "app.jwt.expiry-minutes=60",
        "app.timezone=Asia/Kolkata",
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
@AutoConfigureMockMvc
class PostgresDashboardQueryConsolidationTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JwtService jwtService;
    @Autowired private EntityManagerFactory entityManagerFactory;

    @Autowired private UserRepository userRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private TaskRepository taskRepository;
    @Autowired private TimeRecordRepository timeRecordRepository;
    @Autowired private TimetableMonthRepository monthRepository;
    @Autowired private HolidayScheduleRepository holidayScheduleRepository;
    @Autowired private HolidayOverrideRepository holidayOverrideRepository;
    @Autowired private HolidayEntryStatusRepository holidayEntryStatusRepository;
    @Autowired private DesignatedHolidayDateRepository designatedHolidayDateRepository;
    @Autowired private RoadmapRepository roadmapRepository;
    @Autowired private LearningAreaRepository learningAreaRepository;

    private AppUser user;
    private String token;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::url);
        registry.add("spring.datasource.username", PostgresTestDatabase::username);
        registry.add("spring.datasource.password", PostgresTestDatabase::password);
    }

    @BeforeAll
    static void startFromEmptyDb() throws SQLException {
        PostgresTestDatabase.wipe();
    }

    @BeforeEach
    void setup() throws SQLException {
        PostgresTestDatabase.exec("TRUNCATE TABLE users CASCADE");
        user = userRepository.saveAndFlush(new AppUser("dash-p32@example.com", "dashp32", "hash"));
        token = jwtService.issue(user.id);
    }

    @Test
    void dashboardExecutesBoundedQueriesWithRichHistoryAndPreservesAllMetrics() throws Exception {
        LocalDate today = LocalDate.of(2026, 9, 15);
        LocalDate tomorrow = today.plusDays(1);

        // Categories
        Category catDeep = categoryRepository.save(new Category(user, "Deep Work", "#3b82f6", "code"));
        Category catStudy = categoryRepository.save(new Category(user, "Study", "#10b981", "book"));
        Category catHealth = categoryRepository.save(new Category(user, "Health", "#ef4444", "heart"));

        // Previous month with pattern items (for rollover test on a month without timetable)
        TimetableMonth aug = new TimetableMonth(user, "2026-08");
        WeekdayPattern augMon = new WeekdayPattern(aug, 1);
        PatternItem augItem = new PatternItem(augMon, "Morning Routine", "08:00", "09:00", catDeep, null);
        augItem.scheduleType = "personal";
        augMon.items.add(augItem);
        aug.patterns.add(augMon);
        for (int i = 1; i <= 10; i++) {
            TimetableEntry e = new TimetableEntry(aug, LocalDate.of(2026, 8, i), "Aug Block " + i, "09:00", "10:00", catDeep, null, false);
            e.scheduleType = "personal";
            e.status = "done";
            aug.entries.add(e);
        }
        monthRepository.save(aug);

        // Current month entries across multiple days (streak + today schedule)
        TimetableMonth sep = new TimetableMonth(user, "2026-09");
        for (int i = 10; i <= 14; i++) {
            TimetableEntry e = new TimetableEntry(sep, LocalDate.of(2026, 9, i), "Sep Block " + i, "09:00", "11:00", catStudy, null, false);
            e.scheduleType = "personal";
            e.status = "done";
            sep.entries.add(e);
        }
        TimetableEntry todayEntry1 = new TimetableEntry(sep, today, "Architecture", "09:00", "11:00", catDeep, null, false);
        todayEntry1.scheduleType = "personal";
        todayEntry1.status = "done";
        TimetableEntry todayEntry2 = new TimetableEntry(sep, today, "Lunch Break", "12:00", "13:00", catHealth, null, false);
        todayEntry2.scheduleType = "break";
        sep.entries.addAll(List.of(todayEntry1, todayEntry2));
        monthRepository.save(sep);

        // Tasks: today pending, overdue pending, overdue completed today, earlier in month completed
        Task tToday = new Task();
        tToday.user = user;
        tToday.title = "Today task";
        tToday.date = today;
        tToday.status = "pending";
        tToday.category = catDeep;

        Task tOverdueOpen = new Task();
        tOverdueOpen.user = user;
        tOverdueOpen.title = "Overdue open";
        tOverdueOpen.date = today.minusDays(2);
        tOverdueOpen.status = "pending";

        Task tOverdueDoneToday = new Task();
        tOverdueDoneToday.user = user;
        tOverdueDoneToday.title = "Overdue completed today";
        tOverdueDoneToday.date = today.minusDays(3);
        tOverdueDoneToday.status = "completed";
        tOverdueDoneToday.completedAt = Instant.parse("2026-09-15T06:00:00Z");

        Task tEarlierMonthDone = new Task();
        tEarlierMonthDone.user = user;
        tEarlierMonthDone.title = "Earlier month done";
        tEarlierMonthDone.date = LocalDate.of(2026, 9, 12);
        tEarlierMonthDone.status = "completed";
        tEarlierMonthDone.completedAt = Instant.parse("2026-09-12T10:00:00Z");

        taskRepository.saveAll(List.of(tToday, tOverdueOpen, tOverdueDoneToday, tEarlierMonthDone));

        // TimeRecords across 10 days + today with different categories
        for (int i = 1; i <= 10; i++) {
            TimeRecord r = new TimeRecord();
            r.user = user;
            r.title = "Past Session " + i;
            r.date = today.minusDays(i);
            r.plannedMinutes = 60;
            r.actualMinutes = 45;
            r.startTime = Instant.parse("2026-09-01T09:00:00Z");
            r.endTime = Instant.parse("2026-09-01T09:45:00Z");
            r.category = i % 2 == 0 ? catDeep : catStudy;
            timeRecordRepository.save(r);
        }
        TimeRecord rToday1 = new TimeRecord();
        rToday1.user = user;
        rToday1.title = "Today coding";
        rToday1.date = today;
        rToday1.plannedMinutes = 120;
        rToday1.actualMinutes = 90;
        rToday1.startTime = Instant.parse("2026-09-15T04:00:00Z");
        rToday1.endTime = Instant.parse("2026-09-15T05:30:00Z");
        rToday1.category = catDeep;

        TimeRecord rToday2 = new TimeRecord();
        rToday2.user = user;
        rToday2.title = "Today reading";
        rToday2.date = today;
        rToday2.plannedMinutes = 30;
        rToday2.actualMinutes = 30;
        rToday2.startTime = Instant.parse("2026-09-15T06:00:00Z");
        rToday2.endTime = Instant.parse("2026-09-15T06:30:00Z");
        rToday2.category = catStudy;
        timeRecordRepository.saveAll(List.of(rToday1, rToday2));

        // Roadmaps
        Roadmap rm = new Roadmap();
        rm.user = user;
        rm.title = "Backend Mastery";
        rm.month = "2026-09";
        RoadmapTopic topic1 = new RoadmapTopic();
        topic1.roadmap = rm;
        topic1.title = "JPA";
        topic1.month = "2026-09";
        topic1.originalMonth = "2026-09";
        topic1.status = "completed";
        topic1.orderIndex = 0;
        RoadmapTopic topic2 = new RoadmapTopic();
        topic2.roadmap = rm;
        topic2.title = "Postgres";
        topic2.month = "2026-09";
        topic2.originalMonth = "2026-09";
        topic2.status = "pending";
        topic2.orderIndex = 1;
        rm.topics.addAll(List.of(topic1, topic2));
        roadmapRepository.save(rm);

        // Tomorrow designated holiday date
        designatedHolidayDateRepository.save(new DesignatedHolidayDate(user, tomorrow));

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        MvcResult result = mvc.perform(get("/api/dashboard?date=2026-09-15")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        long queryCount = stats.getPrepareStatementCount();
        assertTrue(queryCount <= 22,
                "Expected bounded consolidated SQL queries (<= 22), but executed " + queryCount);

        JsonNode body = mapper.readTree(result.getResponse().getContentAsString());
        assertEquals("2026-09-15", body.path("currentDate").asText());
        assertEquals(120, body.path("plannedTimeMinutes").asInt());
        assertEquals(120, body.path("actualTimeMinutes").asInt());
        assertEquals(1, body.path("completedTasksCount").asInt());
        assertEquals(2, body.path("totalTasksCount").asInt());
        assertEquals(1, body.path("tasksDueTodayCount").asInt());
        assertEquals(1, body.path("overdueTasksCount").asInt());
        assertEquals(50, body.path("completionPercentage").asInt());
        assertEquals(2, body.path("todaySchedule").size());
        assertEquals(2, body.path("todayRecords").size());
        assertEquals(2, body.path("timeSpentByCategory").size());
        assertEquals(11, body.path("consistency").path("totalDaysTracked").asInt());
        assertEquals(11, body.path("consistency").path("currentStreak").asInt());
        assertEquals(16, body.path("scheduleStreak").path("currentStreak").asInt());
        assertEquals(16, body.path("scheduleStreak").path("totalSuccessfulDays").asInt());
        assertEquals(tomorrow.toString(), body.path("holidayPromptNeededForTomorrow").path("date").asText());
        assertTrue(body.path("monthRolloverPromptNeeded").isMissingNode() || body.path("monthRolloverPromptNeeded").isNull());

        // Also verify month rollover prompt on a fresh month (2026-09 has pattern? Let's test 2026-09 -> 2026-10? No, 2026-08 has pattern -> 2026-09 had entries, let's test holiday day)
        HolidaySchedule hs = new HolidaySchedule(user);
        HolidayScheduleEntry he = new HolidayScheduleEntry(hs, "Holiday Study", "10:00", "12:00", catStudy, null);
        he.scheduleType = "personal";
        hs.entries.add(he);
        hs = holidayScheduleRepository.save(hs);

        holidayOverrideRepository.save(new HolidayOverride(user, today, true));
        HolidayEntryStatus hes = new HolidayEntryStatus(user, hs.entries.get(0), today, "done");
        holidayEntryStatusRepository.save(hes);

        stats.clear();
        MvcResult holidayResult = mvc.perform(get("/api/dashboard?date=2026-09-15")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        long holidayQueryCount = stats.getPrepareStatementCount();
        assertTrue(holidayQueryCount <= 22,
                "Expected bounded consolidated SQL queries on holiday (<= 22), but executed " + holidayQueryCount);

        JsonNode holidayBody = mapper.readTree(holidayResult.getResponse().getContentAsString());
        assertTrue(holidayBody.path("isHolidayToday").asBoolean());
        assertEquals(1, holidayBody.path("todaySchedule").size());
        assertEquals("Holiday Study", holidayBody.path("todaySchedule").get(0).path("title").asText());
        assertEquals("done", holidayBody.path("todaySchedule").get(0).path("status").asText());
        assertEquals(16, holidayBody.path("scheduleStreak").path("currentStreak").asInt());
    }

    @Test
    void rolloverPromptAndAllByCategoryFallbacksResolveWithBoundedQueriesInPostgres() throws Exception {
        LocalDate today = LocalDate.of(2026, 9, 15);

        Category catTask = categoryRepository.save(new Category(user, "TaskCat", "#111111", "check"));
        Category catEntry = categoryRepository.save(new Category(user, "EntryCat", "#222222", "clock"));
        Category catArea = categoryRepository.save(new Category(user, "AreaCat", "#333333", "book"));
        Category catTopic = categoryRepository.save(new Category(user, "TopicCat", "#444444", "map"));

        // Previous month (2026-08) has a weekday pattern item; current month (2026-09) has NO timetable -> rollover prompt needed
        TimetableMonth aug = new TimetableMonth(user, "2026-08");
        WeekdayPattern augMon = new WeekdayPattern(aug, 1);
        PatternItem augItem = new PatternItem(augMon, "Morning Focus", "08:00", "09:00", catEntry, null);
        augItem.scheduleType = "personal";
        augMon.items.add(augItem);
        aug.patterns.add(augMon);
        TimetableEntry augEntry = new TimetableEntry(aug, LocalDate.of(2026, 8, 10), "Past Entry", "09:00", "10:00", catEntry, null, false);
        aug.entries.add(augEntry);
        aug = monthRepository.save(aug);
        TimetableEntry savedAugEntry = aug.entries.get(0);

        // Task on an earlier date (not in today's tasks) with catTask
        Task pastTask = new Task();
        pastTask.user = user;
        pastTask.title = "Past Task";
        pastTask.date = today.minusDays(4);
        pastTask.status = "pending";
        pastTask.category = catTask;
        pastTask = taskRepository.save(pastTask);

        // Learning areas for direct learningAreaId fallback and roadmapTopicId -> roadmap.learningAreaId fallback
        LearningArea directArea = new LearningArea();
        directArea.user = user;
        directArea.title = "Direct Area";
        directArea.category = catArea;
        directArea = learningAreaRepository.save(directArea);

        LearningArea topicArea = new LearningArea();
        topicArea.user = user;
        topicArea.title = "Topic Area";
        topicArea.category = catTopic;
        topicArea = learningAreaRepository.save(topicArea);

        Roadmap rm = new Roadmap();
        rm.user = user;
        rm.title = "Topic Roadmap";
        rm.month = "2026-09";
        rm.learningAreaId = topicArea.id;
        RoadmapTopic topic = new RoadmapTopic();
        topic.roadmap = rm;
        topic.title = "Linked Topic";
        topic.month = "2026-09";
        topic.originalMonth = "2026-09";
        topic.status = "pending";
        topic.orderIndex = 0;
        rm.topics.add(topic);
        rm = roadmapRepository.save(rm);
        RoadmapTopic savedTopic = rm.topics.get(0);

        // Four today TimeRecords with category == null exercising each fallback path
        TimeRecord rByTask = new TimeRecord();
        rByTask.user = user;
        rByTask.title = "Via Task";
        rByTask.date = today;
        rByTask.plannedMinutes = 20;
        rByTask.actualMinutes = 20;
        rByTask.startTime = Instant.parse("2026-09-15T03:00:00Z");
        rByTask.endTime = Instant.parse("2026-09-15T03:20:00Z");
        rByTask.taskId = pastTask.id;

        TimeRecord rByEntry = new TimeRecord();
        rByEntry.user = user;
        rByEntry.title = "Via Entry";
        rByEntry.date = today;
        rByEntry.plannedMinutes = 30;
        rByEntry.actualMinutes = 30;
        rByEntry.startTime = Instant.parse("2026-09-15T04:00:00Z");
        rByEntry.endTime = Instant.parse("2026-09-15T04:30:00Z");
        rByEntry.timetableEntryId = savedAugEntry.id;

        TimeRecord rByArea = new TimeRecord();
        rByArea.user = user;
        rByArea.title = "Via Learning Area";
        rByArea.date = today;
        rByArea.plannedMinutes = 40;
        rByArea.actualMinutes = 40;
        rByArea.startTime = Instant.parse("2026-09-15T05:00:00Z");
        rByArea.endTime = Instant.parse("2026-09-15T05:40:00Z");
        rByArea.learningAreaId = directArea.id;

        TimeRecord rByTopic = new TimeRecord();
        rByTopic.user = user;
        rByTopic.title = "Via Roadmap Topic";
        rByTopic.date = today;
        rByTopic.plannedMinutes = 50;
        rByTopic.actualMinutes = 50;
        rByTopic.startTime = Instant.parse("2026-09-15T06:00:00Z");
        rByTopic.endTime = Instant.parse("2026-09-15T06:50:00Z");
        rByTopic.roadmapTopicId = savedTopic.id;

        timeRecordRepository.saveAll(List.of(rByTask, rByEntry, rByArea, rByTopic));

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        MvcResult result = mvc.perform(get("/api/dashboard?date=2026-09-15")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        long queryCount = stats.getPrepareStatementCount();
        assertTrue(queryCount <= 22,
                "Expected bounded consolidated SQL queries with rollover + category fallbacks (<= 22), but executed " + queryCount);

        JsonNode body = mapper.readTree(result.getResponse().getContentAsString());
        assertEquals("2026-08", body.path("monthRolloverPromptNeeded").path("currentMonth").asText());
        assertEquals("2026-09", body.path("monthRolloverPromptNeeded").path("nextMonth").asText());

        JsonNode byCat = body.path("timeSpentByCategory");
        assertEquals(4, byCat.size());
        java.util.Map<String, Integer> minsByName = new java.util.HashMap<>();
        for (JsonNode item : byCat) {
            minsByName.put(item.path("category").path("name").asText(), item.path("minutes").asInt());
        }
        assertEquals(20, minsByName.get("TaskCat"));
        assertEquals(30, minsByName.get("EntryCat"));
        assertEquals(40, minsByName.get("AreaCat"));
        assertEquals(50, minsByName.get("TopicCat"));
    }
}
