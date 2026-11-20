package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Issue 26: boots the whole application (real Flyway migrations on an empty database, Hibernate
 * {@code ddl-auto: validate}, real security filter chain, real controllers and repositories) against a real
 * PostgreSQL database and drives the database-dependent flows over HTTP. Nothing is mocked.
 *
 * <p>Opt-in: skipped unless {@code TIMEFLOW_TEST_DATABASE_URL} is set (see {@link PostgresTestDatabase} for the
 * variables and the disposable-database guard). If the context fails to start, the schema produced by Flyway
 * and the JPA mappings disagree, which is exactly what this class exists to detect. Each test signs up its
 * own users and uses far-future dates so it never collides with another test or with the "today" edit lock.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-integration-test-secret-0123456789-abcdefghijklmnop",
        "app.jwt.expiry-minutes=60",
        "app.otp.test-code=123456"
})
@AutoConfigureMockMvc
class PostgresApplicationFlowTest {

    private static final String PASSWORD = "correct-horse-battery-staple";
    /** Accept any 2xx status (used where the exact success code is not what the test is about). */
    private static final int ANY_2XX = 0;
    private static final java.util.concurrent.atomic.AtomicInteger SIGNUP_SEQUENCE = new java.util.concurrent.atomic.AtomicInteger();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    /** Runs before the Spring context is created, so Flyway migrates a truly empty database at startup. */
    @BeforeAll
    static void startFromAnEmptyDatabase() throws SQLException {
        PostgresTestDatabase.wipe();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::url);
        registry.add("spring.datasource.username", PostgresTestDatabase::username);
        registry.add("spring.datasource.password", PostgresTestDatabase::password);
    }

    // ---------------------------------------------------------------- users, profile, settings

    @Test
    void signupLoginProfileAndSettingsPersistInPostgres() throws Exception {
        Account account = signup("auth");

        JsonNode login = postJson("/api/auth/login", null,
                body("emailOrUsername", account.email, "password", PASSWORD), 200);
        assertEquals(account.id, login.path("user").path("id").asText());
        postJson("/api/auth/login", null, body("emailOrUsername", account.username, "password", PASSWORD), 200);
        assertEquals(account.email, getJson("/api/auth/me", account.token).path("user").path("email").asText());

        // profile and settings rows are created lazily on first read and updated in place afterwards
        getJson("/api/profile", account.token);
        putJson("/api/profile", account.token, body("fullName", "Postgres Tester", "mainGoal", "Ship it"), ANY_2XX);
        JsonNode profile = getJson("/api/profile", account.token);
        assertEquals("Postgres Tester", profile.path("fullName").asText());
        assertEquals("Ship it", profile.path("mainGoal").asText());

        putJson("/api/settings", account.token, body("theme", "dark", "workingDays", List.of(1, 2, 3, 4, 5),
                "holidayDates", List.of("2099-01-01", "2099-01-02")), ANY_2XX);
        // the second update deletes and re-inserts rows with the same (user, day) / (user, date) unique keys
        putJson("/api/settings", account.token, body("workingDays", List.of(1, 2),
                "holidayDates", List.of("2099-01-02", "2099-01-03")), ANY_2XX);
        JsonNode settings = getJson("/api/settings", account.token);
        assertEquals("dark", settings.path("theme").asText());
        assertEquals(List.of(1, 2), intValues(settings.path("workingDays")));
        assertEquals(List.of("2099-01-02", "2099-01-03"), textValues(settings.path("holidayDates")));
    }

    @Test
    void updatingExistingSettingsPersistsInPlaceWithoutDuplicatingTheSettingsRow() throws Exception {
        Account account = signup("settings");

        getJson("/api/settings", account.token); // create the lazy one-to-one row
        putJson("/api/settings", account.token, body("theme", "dark", "workingDays", List.of(1, 2)), ANY_2XX);
        putJson("/api/settings", account.token, body("theme", "light", "workingDays", List.of(3)), ANY_2XX);

        JsonNode settings = getJson("/api/settings", account.token);
        assertEquals("light", settings.path("theme").asText());
        assertEquals(List.of(3), intValues(settings.path("workingDays")));
        assertEquals(1, PostgresTestDatabase.count(
                "SELECT count(*) FROM user_settings WHERE user_id = '" + account.id + "'"));
    }

    // ---------------------------------------------------------------- category / task / time record / timer

    @Test
    void taskTimeRecordAndTimerLifecycleClearsReferencesWhenTheTaskIsDeleted() throws Exception {
        Account account = signup("tasks");
        String categoryId = createJson("/api/categories", account.token, body("name", "Deep work", "color", "#123456"));
        String taskId = createJson("/api/tasks", account.token, body("title", "Write report", "date", "2099-02-01",
                "categoryId", categoryId, "estimatedTimeMinutes", 45));
        putJson("/api/tasks/" + taskId, account.token, body("title", "Write final report", "priority", "high"), ANY_2XX);
        assertEquals("Write final report",
                findById(getJson("/api/tasks", account.token), taskId).path("title").asText());

        String recordId = createJson("/api/time-records", account.token, body("title", "Focus session",
                "taskId", taskId, "categoryId", categoryId, "actualMinutes", 25, "date", "2099-02-01"));
        postJson("/api/timer/start", account.token, body("title", "Live timer", "taskId", taskId, "plannedMinutes", 30), ANY_2XX);
        assertEquals(taskId, getJson("/api/timer/active", account.token).path("active").path("taskId").asText());
        assertEquals(taskId, findById(getJson("/api/time-records", account.token), recordId).path("taskId").asText());

        // PostgreSQL applies ON DELETE SET NULL: the record and the timer survive with the link cleared
        call(delete("/api/tasks/" + taskId), account.token, ANY_2XX);
        JsonNode record = findById(getJson("/api/time-records", account.token), recordId);
        assertNotNull(record, "the time record must survive deleting its task");
        assertTrue(absent(record.path("taskId")), "time_records.task_id must be NULL");
        assertEquals(25, record.path("actualMinutes").asInt());
        JsonNode timer = getJson("/api/timer/active", account.token).path("active");
        assertEquals("Live timer", timer.path("title").asText(), "the active timer must survive");
        assertTrue(absent(timer.path("taskId")), "active_timers.task_id must be NULL");

        // stopping the timer (delete timer + insert record) and deleting a record also work
        postJson("/api/timer/stop", account.token, body(), ANY_2XX);
        assertTrue(absent(getJson("/api/timer/active", account.token).path("active")));
        assertEquals(2, getJson("/api/time-records", account.token).size());
        call(delete("/api/time-records/" + recordId), account.token, ANY_2XX);
        assertEquals(1, getJson("/api/time-records", account.token).size());
    }

    // ---------------------------------------------------------------- timetable, roadmap, learning links

    @Test
    void timetableRoadmapAndLearningReferencesAreClearedWhenTheirTargetsAreDeleted() throws Exception {
        Account account = signup("links");
        String month = "2099-03";

        // timetable persistence: a weekday pattern generates one entry per matching day and pattern item
        postJson("/api/timetable/weekday-pattern", account.token, body("month", month,
                "dayOfWeek", 1, "patternItems", List.of(
                        body("title", "Standup", "startTime", "09:00", "endTime", "09:30"),
                        body("title", "Study", "startTime", "10:00", "endTime", "11:00"))), ANY_2XX);
        JsonNode timetable = getJson("/api/timetable?month=" + month, account.token);
        int expectedEntries = countDays(YearMonth.parse(month), DayOfWeek.MONDAY) * 2;
        assertEquals(expectedEntries, timetable.path("entries").size());
        String entryId = timetable.path("entries").get(0).path("id").asText();
        String entryDate = timetable.path("entries").get(0).path("date").asText();

        String recordId = createJson("/api/time-records", account.token, body("title", "Standup",
                "timetableEntryId", entryId, "actualMinutes", 20, "date", entryDate));
        postJson("/api/timer/start", account.token, body("title", "Timer on entry", "timetableEntryId", entryId), ANY_2XX);
        assertEquals(entryId, findById(getJson("/api/time-records", account.token), recordId)
                .path("timetableEntryId").asText());

        call(delete("/api/timetable/entry/" + entryId + "?month=" + month), account.token, ANY_2XX);
        JsonNode record = findById(getJson("/api/time-records", account.token), recordId);
        assertNotNull(record, "the time record must survive deleting its timetable entry");
        assertTrue(absent(record.path("timetableEntryId")), "time_records.timetable_entry_id must be NULL");
        assertTrue(absent(getJson("/api/timer/active", account.token).path("active").path("timetableEntryId")),
                "active_timers.timetable_entry_id must be NULL");
        assertEquals(expectedEntries - 1, getJson("/api/timetable?month=" + month, account.token).path("entries").size());

        // roadmap topic / learning area links held by tasks and roadmaps
        String areaId = createJson("/api/learning", account.token, body("title", "Java", "goal", "Learn streams"));
        String roadmapId = createJson("/api/roadmaps", account.token,
                body("title", "Java path", "learningAreaId", areaId, "month", month));
        String topicId = createJson("/api/roadmaps/" + roadmapId + "/topics", account.token,
                body("title", "Streams", "month", month));
        String taskId = createJson("/api/tasks", account.token, body("title", "Read chapter", "date", "2099-03-05",
                "roadmapTopicId", topicId, "learningAreaId", areaId));
        JsonNode linked = findById(getJson("/api/tasks", account.token), taskId);
        assertEquals(topicId, linked.path("roadmapTopicId").asText());
        assertEquals(areaId, linked.path("learningAreaId").asText());
        assertEquals(areaId, findById(getJson("/api/roadmaps", account.token), roadmapId).path("learningAreaId").asText());

        call(delete("/api/roadmaps/topics/" + topicId), account.token, ANY_2XX);
        linked = findById(getJson("/api/tasks", account.token), taskId);
        assertNotNull(linked, "the task must survive deleting its roadmap topic");
        assertTrue(absent(linked.path("roadmapTopicId")), "tasks.roadmap_topic_id must be NULL");
        assertEquals(areaId, linked.path("learningAreaId").asText());

        call(delete("/api/learning/" + areaId), account.token, ANY_2XX);
        linked = findById(getJson("/api/tasks", account.token), taskId);
        assertNotNull(linked, "the task must survive deleting its learning area");
        assertTrue(absent(linked.path("learningAreaId")), "tasks.learning_area_id must be NULL");
        JsonNode roadmap = findById(getJson("/api/roadmaps", account.token), roadmapId);
        assertNotNull(roadmap, "the roadmap must survive deleting its learning area");
        assertTrue(absent(roadmap.path("learningAreaId")), "roadmaps.learning_area_id must be NULL");
    }

    // ---------------------------------------------------------------- export, reset, account deletion

    @Test
    void exportWorksAgainstPostgresWithPopulatedData() throws Exception {
        Account account = signup("export");
        populate(account);

        JsonNode export = getJson("/api/data/export", account.token);
        assertTrue(export.isObject() && export.size() > 0, "export must return a populated JSON object");

        // Verify user and config fields match export contract
        assertEquals(account.id, export.path("user").path("id").asText());
        assertEquals(account.email, export.path("user").path("email").asText());
        assertTrue(absent(export.path("user").path("password")), "password must not be exported");
        assertEquals("Populated User", export.path("profile").path("fullName").asText());
        assertEquals("dark", export.path("settings").path("theme").asText());
        assertEquals(1, export.path("categories").size());
        assertEquals(1, export.path("tasks").size());
        assertEquals(1, export.path("timeRecords").size());
        assertEquals(1, export.path("roadmaps").size());
        assertEquals(1, export.path("roadmaps").get(0).path("topics").size());
        assertEquals(1, export.path("monthlyRoadmapSelections").size());
        assertEquals(1, export.path("learningAreas").size());
        assertNotNull(export.path("holidaySchedule"));
        assertEquals(1, export.path("holidaySchedule").path("entries").size());
        assertEquals(1, export.path("holidayOverrides").size());

        // Verify timetable month, weekday pattern, pattern items, and date entries
        JsonNode months = export.path("timetableMonths");
        assertTrue(months.isArray() && months.size() > 0, "timetableMonths must be exported");
        JsonNode month = months.get(0);
        assertEquals("2099-04", month.path("month").asText());

        JsonNode patterns = month.path("weekdayPatterns");
        assertTrue(patterns.isArray() && patterns.size() > 0, "weekdayPatterns must be exported");
        JsonNode pattern = patterns.get(0);
        assertEquals(2, pattern.path("dayOfWeek").asInt());

        JsonNode items = pattern.path("items");
        assertTrue(items.isArray() && items.size() > 0, "pattern items must be exported");
        assertEquals("Pattern", items.get(0).path("title").asText());
        assertEquals("09:00", items.get(0).path("startTime").asText());
        assertEquals("10:00", items.get(0).path("endTime").asText());

        JsonNode entries = month.path("entries");
        assertTrue(entries.isArray() && entries.size() > 0, "timetable entries must be exported");
        JsonNode entry = entries.get(0);
        assertEquals("Pattern", entry.path("title").asText());
        assertEquals("09:00", entry.path("startTime").asText());
        assertEquals("10:00", entry.path("endTime").asText());
        assertEquals(2, entry.path("dayOfWeek").asInt());
    }

    @Test
    void resetRemovesProductivityDataButKeepsConfiguration() throws Exception {
        Account account = signup("reset");
        populate(account);
        assertEquals(1, getJson("/api/tasks", account.token).size());

        call(post("/api/data/reset"), account.token, ANY_2XX);

        assertEquals(0, getJson("/api/tasks", account.token).size());
        assertEquals(0, getJson("/api/time-records", account.token).size());
        assertTrue(absent(getJson("/api/timer/active", account.token).path("active")));
        assertEquals(0, getJson("/api/roadmaps", account.token).size());
        assertEquals(0, getJson("/api/learning", account.token).size());
        assertEquals(0, rows("monthly_roadmap_selections", account.id));

        // configuration is preserved
        assertEquals(1, getJson("/api/categories", account.token).size());
        assertEquals("Populated User", getJson("/api/profile", account.token).path("fullName").asText());
        JsonNode settings = getJson("/api/settings", account.token);
        assertEquals("dark", settings.path("theme").asText());
        assertEquals(List.of(1, 2, 3), intValues(settings.path("workingDays")));
        assertEquals(List.of("2099-04-11"), textValues(settings.path("holidayDates")));
        assertEquals(1, rows("holiday_overrides", account.id));
        assertEquals(1, rows("holiday_schedules", account.id));
        assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM holiday_schedule_entries WHERE schedule_id IN "
                + "(SELECT id FROM holiday_schedules WHERE user_id = '" + account.id + "')"));
        assertTrue(PostgresTestDatabase.count("SELECT count(*) FROM timetable_entries WHERE timetable_month_id IN "
                + "(SELECT id FROM timetable_months WHERE user_id = '" + account.id + "')") > 0);
        assertEquals(0, PostgresTestDatabase.orphanRowCount());
    }

    @Test
    void accountDeletionRemovesEveryOwnedRowAndLeavesOtherUsersUntouched() throws Exception {
        Account doomed = signup("doomed");
        Account bystander = signup("bystander");
        populate(doomed);
        populate(bystander);

        call(delete("/api/data/account"), doomed.token, ANY_2XX);

        // the token of a deleted user no longer authenticates
        mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + doomed.token))
                .andExpect(status().is4xxClientError());
        assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM users WHERE id = '" + doomed.id + "'"));
        for (String table : new String[] {"profiles", "user_settings", "categories", "tasks", "time_records",
                "active_timers", "timetable_months", "holiday_schedules", "holiday_overrides", "designated_holiday_dates",
                "working_days", "roadmaps", "monthly_roadmap_selections", "learning_areas"}) {
            assertEquals(0, rows(table, doomed.id), table + " rows of the deleted user");
        }
        assertEquals(0, PostgresTestDatabase.orphanRowCount(), "no orphan rows after account deletion");

        // the other user is completely intact
        assertEquals(1, getJson("/api/tasks", bystander.token).size());
        assertEquals(1, getJson("/api/time-records", bystander.token).size());
        assertEquals(1, getJson("/api/roadmaps", bystander.token).size());
        assertEquals(1, getJson("/api/learning", bystander.token).size());
        assertEquals(1, getJson("/api/categories", bystander.token).size());
    }

    // ---------------------------------------------------------------- ownership isolation

    @Test
    void usersCannotSeeChangeOrReferenceEachOthersRows() throws Exception {
        Account owner = signup("owner");
        Account other = signup("other");
        String categoryId = createJson("/api/categories", owner.token, body("name", "Private", "color", "#abcdef"));
        String taskId = createJson("/api/tasks", owner.token, body("title", "Owner task", "date", "2099-05-01"));

        assertEquals(0, getJson("/api/tasks", other.token).size());
        assertEquals(0, getJson("/api/categories", other.token).size());
        putJson("/api/tasks/" + taskId, other.token, body("title", "hijacked"), 404);
        call(delete("/api/tasks/" + taskId), other.token, 404);
        postJson("/api/time-records", other.token,
                body("title", "x", "taskId", taskId, "actualMinutes", 5, "date", "2099-05-01"), 404);
        postJson("/api/tasks", other.token,
                body("title", "x", "date", "2099-05-01", "categoryId", categoryId), 404);

        JsonNode task = findById(getJson("/api/tasks", owner.token), taskId);
        assertNotNull(task, "the owner's task must be untouched");
        assertEquals("Owner task", task.path("title").asText());
        assertEquals(0, rows("time_records", other.id));
    }

    // ---------------------------------------------------------------- data builders and helpers

    /** Gives the account one row in every feature area (one task, record, roadmap, learning area, ...). */
    private void populate(Account account) throws Exception {
        String month = "2099-04";
        String categoryId = createJson("/api/categories", account.token, body("name", "Cat", "color", "#123456"));
        String areaId = createJson("/api/learning", account.token, body("title", "Area", "categoryId", categoryId));
        String roadmapId = createJson("/api/roadmaps", account.token,
                body("title", "Roadmap", "learningAreaId", areaId, "month", month));
        String topicId = createJson("/api/roadmaps/" + roadmapId + "/topics", account.token,
                body("title", "Topic", "month", month));
        postJson("/api/roadmaps/monthly-selections", account.token, body("month", month, "roadmapId", roadmapId), ANY_2XX);
        String taskId = createJson("/api/tasks", account.token, body("title", "Task", "date", "2099-04-06",
                "categoryId", categoryId, "roadmapTopicId", topicId, "learningAreaId", areaId));
        createJson("/api/time-records", account.token,
                body("title", "Record", "taskId", taskId, "actualMinutes", 30, "date", "2099-04-06"));
        postJson("/api/timer/start", account.token, body("title", "Timer", "taskId", taskId), ANY_2XX);
        postJson("/api/timetable/weekday-pattern", account.token, body("month", month, "dayOfWeek", 2,
                "patternItems", List.of(body("title", "Pattern", "startTime", "09:00", "endTime", "10:00"))), ANY_2XX);
        postJson("/api/timetable/holiday", account.token, body("entries",
                List.of(body("title", "Holiday block", "startTime", "09:00", "endTime", "10:00"))), ANY_2XX);
        postJson("/api/timetable/holiday-override", account.token,
                body("date", "2099-04-10", "useHolidaySchedule", true), ANY_2XX);
        putJson("/api/settings", account.token, body("theme", "dark", "workingDays", List.of(1, 2, 3),
                "holidayDates", List.of("2099-04-11")), ANY_2XX);
        putJson("/api/profile", account.token, body("fullName", "Populated User"), ANY_2XX);
    }

    // ---------------------------------------------------------------- Stage 4: rate limiting on real PostgreSQL
    // Each test uses its own client address (RFC 5737 documentation range) so they never share a counter
    // with each other or with the signups made by the data-flow tests above.

    @Test
    void rateLimitFailedLoginsAreLimitedPerAddressAndStoredInPostgres() throws Exception {
        for (int i = 1; i <= 5; i++) {
            fromAddress("198.51.100.10", post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(body("emailOrUsername", "nobody" + i + "@example.test", "password", "wrong-password-1"))), 400);
        }
        JsonNode limited = fromAddress("198.51.100.10", post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body("emailOrUsername", "someone-else@example.test", "password", "wrong-password-1"))), 429);
        assertEquals("Too many login attempts. Please try again later.", limited.path("error").asText());

        // A different address has its own counter.
        fromAddress("198.51.100.11", post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body("emailOrUsername", "nobody@example.test", "password", "wrong-password-1"))), 400);

        assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM rate_limit_counters "
                + "WHERE bucket = 'LOGIN' AND client_key = '198.51.100.10' AND attempt_count = 5"));
    }

    @Test
    void rateLimitSuccessfulLoginsDoNotUseUpTheAllowance() throws Exception {
        Account account = signup("ratelimit_ok");
        for (int i = 0; i < 7; i++) {
            fromAddress("198.51.100.40", post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(body("emailOrUsername", account.username, "password", PASSWORD))), 200);
        }
        assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM rate_limit_counters "
                + "WHERE bucket = 'LOGIN' AND client_key = '198.51.100.40' AND attempt_count = 0"));
    }

    @Test
    void rateLimitSignupIsLimitedAfterFiveAttemptsFromOneAddress() throws Exception {
        for (int i = 1; i <= 5; i++) {
            String username = "rl_signup_" + i + "_" + UUID.randomUUID().toString().substring(0, 6);
            fromAddress("198.51.100.20", post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(body("email", username + "@example.test", "username", username, "password", PASSWORD))), 200);
        }
        JsonNode limited = fromAddress("198.51.100.20", post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body("email", "sixth@example.test", "username", "sixth_user", "password", PASSWORD))), 429);
        assertEquals("Too many signup attempts. Please try again later.", limited.path("error").asText());
        assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM users WHERE email = 'sixth@example.test'"),
                "a rate-limited signup must not create an account");
    }

    @Test
    void rateLimitDemoStartIsLimitedAfterTenSessionsFromOneAddress() throws Exception {
        for (int i = 1; i <= 10; i++) {
            fromAddress("198.51.100.30", post("/api/demo/start"), 201);
        }
        JsonNode limited = fromAddress("198.51.100.30", post("/api/demo/start"), 429);
        assertEquals("Demo access is temporarily unavailable. Please try again later.", limited.path("error").asText());
    }

    @Test
    void rateLimitDoesNotTouchOrdinaryApplicationRequests() throws Exception {
        Account account = signup("ratelimit_plain");
        for (int i = 0; i < 30; i++) {
            fromAddress("198.51.100.50", get("/api/tasks").header("Authorization", "Bearer " + account.token), 200);
        }
    }

    private JsonNode fromAddress(String address, MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
        return call(request.with(r -> {
            r.setRemoteAddr(address);
            return r;
        }), null, expectedStatus);
    }

    private Account signup(String label) throws Exception {
        String username = label + "_" + UUID.randomUUID().toString().substring(0, 8);
        String email = username + "@example.test";
        // TIMEFLOW-FIX-30 Stage 4: signup is rate limited per client IP (5 per hour). These data-flow
        // tests create many accounts, so each signup comes from its own (documentation-range) address;
        // the limit itself is exercised by the rateLimit* tests below, on dedicated addresses.
        int n = SIGNUP_SEQUENCE.incrementAndGet();
        call(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body("email", email, "username", username, "password", PASSWORD)))
                        .with(request -> {
                            request.setRemoteAddr("192.0.2." + (n % 250 + 1));
                            return request;
                        }), null, 200);
        call(post("/api/auth/register/verify-otp").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body("email", email, "otp", "123456"))), null, 200);
        JsonNode login = call(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body("emailOrUsername", email, "password", PASSWORD))), null, 200);
        return new Account(login.path("token").asText(), login.path("user").path("id").asText(), email, username);
    }

    /** Sends the request (with the bearer token when given), checks the status and returns the parsed JSON body. */
    private JsonNode call(MockHttpServletRequestBuilder request, String token, int expectedStatus) throws Exception {
        MockHttpServletRequestBuilder authenticated = token == null ? request : request.header("Authorization", "Bearer " + token);
        ResultActions actions = mvc.perform(authenticated);
        actions.andExpect(expectedStatus == ANY_2XX ? status().is2xxSuccessful() : status().is(expectedStatus));
        MvcResult result = actions.andReturn();
        String content = result.getResponse().getContentAsString();
        return content == null || content.isBlank() ? MissingNode.getInstance() : mapper.readTree(content);
    }

    private JsonNode getJson(String path, String token) throws Exception {
        return call(get(path), token, 200);
    }

    private JsonNode postJson(String path, String token, Object body, int expectedStatus) throws Exception {
        return call(post(path).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)),
                token, expectedStatus);
    }

    private JsonNode putJson(String path, String token, Object body, int expectedStatus) throws Exception {
        return call(put(path).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)),
                token, expectedStatus);
    }

    /** POST that must succeed with any 2xx status; returns the id of the created resource. */
    private String createJson(String path, String token, Object body) throws Exception {
        String id = postJson(path, token, body, ANY_2XX).path("id").asText();
        assertTrue(!id.isEmpty(), "created resource at " + path + " must return an id");
        return id;
    }

    private static Map<String, Object> body(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static JsonNode findById(JsonNode array, String id) {
        for (JsonNode item : array) {
            if (id.equals(item.path("id").asText())) {
                return item;
            }
        }
        return null;
    }

    /** The API omits null values, so a cleared reference is a missing (or null) node. */
    private static boolean absent(JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    private static List<Integer> intValues(JsonNode array) {
        List<Integer> values = new ArrayList<>();
        for (JsonNode item : array) {
            values.add(item.asInt());
        }
        Collections.sort(values);
        return values;
    }

    private static List<String> textValues(JsonNode array) {
        List<String> values = new ArrayList<>();
        for (JsonNode item : array) {
            values.add(item.asText());
        }
        Collections.sort(values);
        return values;
    }

    private static int countDays(YearMonth month, DayOfWeek day) {
        int count = 0;
        for (LocalDate date = month.atDay(1); !date.isAfter(month.atEndOfMonth()); date = date.plusDays(1)) {
            if (date.getDayOfWeek() == day) {
                count++;
            }
        }
        return count;
    }

    private static long rows(String table, String userId) throws SQLException {
        return PostgresTestDatabase.count("SELECT count(*) FROM " + table + " WHERE user_id = '" + userId + "'");
    }

    private static final class Account {
        private final String token;
        private final String id;
        private final String email;
        private final String username;

        private Account(String token, String id, String email, String username) {
            this.token = token;
            this.id = id;
            this.email = email;
            this.username = username;
        }
    }
}
