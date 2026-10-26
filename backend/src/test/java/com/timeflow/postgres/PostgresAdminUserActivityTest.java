package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.LearningArea;
import com.timeflow.entity.Roadmap;
import com.timeflow.entity.RoadmapTopic;
import com.timeflow.entity.Task;
import com.timeflow.entity.TimeRecord;
import com.timeflow.repository.LearningAreaRepository;
import com.timeflow.repository.RoadmapRepository;
import com.timeflow.repository.TaskRepository;
import com.timeflow.repository.TimeRecordRepository;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * TIMEFLOW-FIX-30 Stage 6: runs {@code GET /api/admin/users/{id}/activity} against a real PostgreSQL
 * database - the full application (real Flyway schema, Hibernate {@code ddl-auto: validate}, real
 * security chains, real repositories). Nothing is mocked.
 *
 * <p>This is the test that proves the new repository queries - the COUNT methods, the roadmap-topic
 * count that reaches a user through {@code roadmap.user_id}, and the {@code SUM(actual_minutes)} -
 * return the right figures for the right user. The mocked AdminUserActivityHttpTest cannot.
 *
 * <p>Opt-in like the other PostgreSQL tests: skipped unless {@code TIMEFLOW_TEST_DATABASE_URL} is set
 * (see {@link PostgresTestDatabase}). Unlike them it does not wipe the schema, so it can share a database
 * with them whatever the class order; it creates uniquely named users and deletes them afterwards
 * ({@code users} rows cascade to every table they own, exactly as the admin Delete action relies on).
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-admin-activity-secret-0123456789-abcdefghijklmnop",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=activity-it-admin@example.com"
})
@AutoConfigureMockMvc
class PostgresAdminUserActivityTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    UserRepository users;

    @Autowired
    TaskRepository tasks;

    @Autowired
    LearningAreaRepository learningAreas;

    @Autowired
    RoadmapRepository roadmaps;

    @Autowired
    TimeRecordRepository timeRecords;

    @Autowired
    AdminJwtService adminJwt;

    @Autowired
    JwtService jwt;

    private final List<AppUser> created = new ArrayList<>();

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::url);
        registry.add("spring.datasource.username", PostgresTestDatabase::username);
        registry.add("spring.datasource.password", PostgresTestDatabase::password);
    }

    @AfterEach
    void removeTestUsers() {
        users.deleteAll(created);
        created.clear();
    }

    // ---- fixtures --------------------------------------------------------------------------------

    private AppUser newUser(String label) {
        String unique = label + "-" + UUID.randomUUID().toString().substring(0, 8);
        AppUser u = users.save(new AppUser(unique + "@example.com", unique, "not-a-real-hash"));
        created.add(u);
        return u;
    }

    private void addTask(AppUser u, String status) {
        Task t = new Task();
        t.user = u;
        t.title = "task " + UUID.randomUUID();
        t.date = LocalDate.of(2099, 1, 1);
        t.status = status;
        tasks.save(t);
    }

    private void addLearningArea(AppUser u) {
        LearningArea a = new LearningArea();
        a.user = u;
        a.title = "area " + UUID.randomUUID();
        learningAreas.save(a);
    }

    /** One roadmap with {@code topicCount} topics (topics are owned by the user only through their roadmap). */
    private void addRoadmap(AppUser u, int topicCount) {
        Roadmap r = new Roadmap();
        r.user = u;
        r.title = "roadmap " + UUID.randomUUID();
        for (int i = 0; i < topicCount; i++) {
            RoadmapTopic t = new RoadmapTopic();
            t.roadmap = r;
            t.title = "topic " + i;
            t.month = "2099-01";
            t.originalMonth = "2099-01";
            t.orderIndex = i;
            r.topics.add(t);
        }
        roadmaps.save(r);
    }

    private void addTimeRecord(AppUser u, int actualMinutes) {
        TimeRecord x = new TimeRecord();
        x.user = u;
        x.title = "record " + UUID.randomUUID();
        x.plannedMinutes = actualMinutes;
        x.actualMinutes = actualMinutes;
        x.date = LocalDate.of(2099, 1, 1);
        x.startTime = Instant.parse("2099-01-01T00:00:00Z");
        x.endTime = x.startTime.plus(Duration.ofMinutes(actualMinutes));
        timeRecords.save(x);
    }

    private JsonNode activityOf(AppUser u) throws Exception {
        String body = mvc.perform(get("/api/admin/users/" + u.id + "/activity")
                        .header("Authorization", "Bearer " + adminJwt.issue()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }

    // ---- tests -----------------------------------------------------------------------------------

    @Test
    void everyFigureIsCountedFromTheRealTablesForTheRequestedUserOnly() throws Exception {
        AppUser a = newUser("alpha");
        AppUser b = newUser("bravo");

        // A: 3 tasks (1 completed, 1 in progress, 1 pending), 2 areas, 4 topics over two roadmaps,
        //    3 time records = 1500 + 900 + 135 = 2535 minutes (42h 15m)
        addTask(a, "completed");
        addTask(a, "in_progress");
        addTask(a, "pending");
        addLearningArea(a);
        addLearningArea(a);
        addRoadmap(a, 3);
        addRoadmap(a, 1);
        addTimeRecord(a, 1500);
        addTimeRecord(a, 900);
        addTimeRecord(a, 135);

        // B: deliberately much larger, so any leakage between the two would be obvious
        for (int i = 0; i < 7; i++) {
            addTask(b, "completed");
        }
        for (int i = 0; i < 5; i++) {
            addLearningArea(b);
        }
        addRoadmap(b, 6);
        for (int i = 0; i < 4; i++) {
            addTimeRecord(b, 600);
        }

        JsonNode forA = activityOf(a);
        assertEquals(a.id.toString(), forA.at("/user/id").asText());
        assertEquals(3, forA.at("/usage/totalTasks").asLong());
        assertEquals(1, forA.at("/usage/completedTasks").asLong());
        assertEquals(2, forA.at("/usage/pendingTasks").asLong());
        assertEquals(2, forA.at("/usage/learningAreas").asLong());
        assertEquals(4, forA.at("/usage/roadmapTopics").asLong());
        assertEquals(3, forA.at("/usage/timeRecords").asLong());
        assertEquals(2535, forA.at("/usage/totalTrackedMinutes").asLong());

        JsonNode forB = activityOf(b);
        assertEquals(7, forB.at("/usage/totalTasks").asLong());
        assertEquals(7, forB.at("/usage/completedTasks").asLong());
        assertEquals(0, forB.at("/usage/pendingTasks").asLong());
        assertEquals(5, forB.at("/usage/learningAreas").asLong());
        assertEquals(6, forB.at("/usage/roadmapTopics").asLong());
        assertEquals(4, forB.at("/usage/timeRecords").asLong());
        assertEquals(2400, forB.at("/usage/totalTrackedMinutes").asLong());
    }

    @Test
    void aUserWithNoDataGetsZerosIncludingAnEmptySum() throws Exception {
        AppUser empty = newUser("empty");

        JsonNode json = activityOf(empty);
        assertEquals(0, json.at("/usage/totalTasks").asLong());
        assertEquals(0, json.at("/usage/completedTasks").asLong());
        assertEquals(0, json.at("/usage/pendingTasks").asLong());
        assertEquals(0, json.at("/usage/learningAreas").asLong());
        assertEquals(0, json.at("/usage/roadmapTopics").asLong());
        assertEquals(0, json.at("/usage/timeRecords").asLong());
        assertEquals(0, json.at("/usage/totalTrackedMinutes").asLong());
    }

    @Test
    void totalTrackedTimeBeyondTheIntRangeDoesNotOverflow() throws Exception {
        AppUser u = newUser("marathon");
        addTimeRecord(u, 2_000_000_000);
        addTimeRecord(u, 2_000_000_000);

        assertEquals(4_000_000_000L, activityOf(u).at("/usage/totalTrackedMinutes").asLong());
    }

    @Test
    void accountInformationAndStatusComeFromTheRealRowAndMatchUserManagement() throws Exception {
        AppUser banned = newUser("banned");
        banned.bannedUntil = Instant.now().plus(Duration.ofDays(2));
        banned.lastLoginAt = Instant.now().minus(Duration.ofHours(3));
        users.save(banned);

        JsonNode activity = activityOf(banned);
        assertEquals(banned.username, activity.at("/user/username").asText());
        assertEquals(banned.email, activity.at("/user/email").asText());
        assertEquals("TEMPORARILY_BANNED", activity.at("/user/status").asText());
        assertFalse(activity.at("/user/lastLoginAt").isMissingNode());
        assertFalse(activity.at("/user/bannedUntil").isMissingNode());

        // The same account, as the Admin User Management list reports it.
        String listBody = mvc.perform(get("/api/admin/users").param("q", banned.username)
                        .header("Authorization", "Bearer " + adminJwt.issue()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode listed = mapper.readTree(listBody).get(0);
        assertEquals(listed.get("status").asText(), activity.at("/user/status").asText());
        assertEquals(listed.get("username").asText(), activity.at("/user/username").asText());
        assertEquals(listed.get("email").asText(), activity.at("/user/email").asText());
        assertEquals(listed.get("createdAt").asText(), activity.at("/user/createdAt").asText());
    }

    @Test
    void anAccountWhoseBanHasExpiredReadsActive() throws Exception {
        AppUser u = newUser("ban-over");
        u.bannedUntil = Instant.now().minus(Duration.ofMinutes(5));
        users.save(u);

        JsonNode json = activityOf(u);
        assertEquals("ACTIVE", json.at("/user/status").asText());
        assertTrue(json.at("/user/bannedUntil").isMissingNode());
    }

    @Test
    void viewingAUserDoesNotChangeTheAccount() throws Exception {
        AppUser u = newUser("untouched");
        u.lastLoginAt = Instant.parse("2026-10-01T18:45:00Z");
        users.save(u);

        activityOf(u);

        AppUser after = users.findById(u.id).orElseThrow();
        assertEquals(Instant.parse("2026-10-01T18:45:00Z"), after.lastLoginAt);
        assertEquals("ACTIVE", after.effectiveStatus(Instant.now()));
    }

    @Test
    void aDeletedUserIsNotFound() throws Exception {
        AppUser gone = newUser("gone");
        users.delete(gone);
        created.remove(gone);

        mvc.perform(get("/api/admin/users/" + gone.id + "/activity")
                        .header("Authorization", "Bearer " + adminJwt.issue()))
                .andExpect(status().isNotFound());
    }

    @Test
    void anUnknownIdIsNotFoundAndAMalformedIdIsABadRequest() throws Exception {
        mvc.perform(get("/api/admin/users/" + UUID.randomUUID() + "/activity")
                        .header("Authorization", "Bearer " + adminJwt.issue()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/users/not-a-uuid/activity")
                        .header("Authorization", "Bearer " + adminJwt.issue()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyAnAdminTokenIsAccepted() throws Exception {
        AppUser target = newUser("target");
        AppUser other = newUser("other");

        mvc.perform(get("/api/admin/users/" + target.id + "/activity"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/users/" + target.id + "/activity")
                        .header("Authorization", "Bearer " + jwt.issue(other.id)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/users/" + target.id + "/activity")
                        .header("Authorization", "Bearer " + jwt.issue(target.id)))
                .andExpect(status().isUnauthorized());
    }
}
