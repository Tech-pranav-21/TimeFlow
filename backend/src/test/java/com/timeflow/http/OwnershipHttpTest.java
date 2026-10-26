package com.timeflow.http;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.RoadmapController;
import com.timeflow.controller.TaskController;
import com.timeflow.controller.TimeTrackingController;
import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.security.JwtService;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * HTTP-level verification of Issue 8's cross-user ownership checks (Steps 4 and 5 of
 * Issue 11): a real HTTP request, authenticated as User B via a real JWT, submitting
 * User A's entity id, must be rejected with 404 {"error":"Not found"} - and the same
 * shape of request using User B's own id must succeed. This exercises the full chain
 * (security filter -&gt; controller -&gt; OwnedReferences -&gt; ApiExceptionHandler), not just
 * the controller method called directly as in OwnershipValidationTest.
 */
@WebMvcTest(controllers = {TaskController.class, TimeTrackingController.class, RoadmapController.class})
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=http-test-jwt-secret-value-0123456789ABCDEF",
        "app.jwt.expiry-minutes=60",
        "app.timezone=Asia/Kolkata"
})
class OwnershipHttpTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JwtService jwtService;

    @MockBean
    UserRepository users;
    @MockBean
    TaskRepository taskRepo;
    @MockBean
    CategoryRepository categories;
    @MockBean
    RoadmapTopicRepository topics;
    @MockBean
    LearningAreaRepository areas;
    @MockBean
    TimeRecordRepository records;
    @MockBean
    ActiveTimerRepository timers;
    @MockBean
    TimetableEntryRepository entries;
    @MockBean
    RoadmapRepository roadmaps;
    @MockBean
    MonthlyRoadmapSelectionRepository selections;

    AppUser userB;
    UUID foreignId;
    UUID ownedId;
    String tokenB;

    @BeforeEach
    void setup() {
        userB = new AppUser("userb@example.com", "userb", "hash");
        userB.id = UUID.randomUUID();
        foreignId = UUID.randomUUID();
        ownedId = UUID.randomUUID();
        tokenB = jwtService.issue(userB.id);
        when(users.findById(userB.id)).thenReturn(Optional.of(userB));
        when(timers.findByUserId(userB.id)).thenReturn(Optional.empty());

        when(taskRepo.save(any())).thenAnswer(inv -> {
            Task t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(records.save(any())).thenAnswer(inv -> {
            TimeRecord t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(timers.save(any())).thenAnswer(inv -> {
            ActiveTimer t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(roadmaps.save(any())).thenAnswer(inv -> {
            Roadmap t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder authed(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b) {
        return b.header("Authorization", "Bearer " + tokenB).contentType(MediaType.APPLICATION_JSON);
    }

    private void expectNotFoundNoLeak(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req) throws Exception {
        mvc.perform(req)
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"error\":\"Not found\"}", true));
    }

    // ---- 1. Task with User A's roadmapTopicId ----

    @Test
    void taskCreateRejectsForeignRoadmapTopicId() throws Exception {
        when(topics.findByIdAndRoadmapUserId(foreignId, userB.id)).thenReturn(Optional.empty());
        expectNotFoundNoLeak(authed(post("/api/tasks")).content(
                "{\"title\":\"t\",\"date\":\"2026-09-20\",\"roadmapTopicId\":\"" + foreignId + "\"}"));
    }

    @Test
    void taskCreateAcceptsOwnRoadmapTopicId() throws Exception {
        when(topics.findByIdAndRoadmapUserId(ownedId, userB.id)).thenReturn(Optional.of(new RoadmapTopic()));
        mvc.perform(authed(post("/api/tasks")).content(
                        "{\"title\":\"t\",\"date\":\"2026-09-20\",\"roadmapTopicId\":\"" + ownedId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roadmapTopicId").value(ownedId.toString()));
    }

    // ---- 2. Task with User A's learningAreaId ----

    @Test
    void taskCreateRejectsForeignLearningAreaId() throws Exception {
        when(areas.findByIdAndUserId(foreignId, userB.id)).thenReturn(Optional.empty());
        expectNotFoundNoLeak(authed(post("/api/tasks")).content(
                "{\"title\":\"t\",\"date\":\"2026-09-20\",\"learningAreaId\":\"" + foreignId + "\"}"));
    }

    @Test
    void taskCreateAcceptsOwnLearningAreaId() throws Exception {
        when(areas.findByIdAndUserId(ownedId, userB.id)).thenReturn(Optional.of(new LearningArea()));
        mvc.perform(authed(post("/api/tasks")).content(
                        "{\"title\":\"t\",\"date\":\"2026-09-20\",\"learningAreaId\":\"" + ownedId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.learningAreaId").value(ownedId.toString()));
    }

    // ---- 3. TimeRecord with User A's taskId ----

    @Test
    void timeRecordCreateRejectsForeignTaskId() throws Exception {
        when(taskRepo.findByIdAndUserId(foreignId, userB.id)).thenReturn(Optional.empty());
        expectNotFoundNoLeak(authed(post("/api/time-records")).content(
                "{\"title\":\"work\",\"actualMinutes\":30,\"taskId\":\"" + foreignId + "\"}"));
    }

    @Test
    void timeRecordCreateAcceptsOwnTaskId() throws Exception {
        when(taskRepo.findByIdAndUserId(ownedId, userB.id)).thenReturn(Optional.of(new Task()));
        mvc.perform(authed(post("/api/time-records")).content(
                        "{\"title\":\"work\",\"actualMinutes\":30,\"taskId\":\"" + ownedId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.taskId").value(ownedId.toString()));
    }

    // ---- 4. TimeRecord with User A's timetableEntryId ----

    @Test
    void timeRecordCreateRejectsForeignTimetableEntryId() throws Exception {
        when(entries.findByIdAndTimetableMonthUserId(foreignId, userB.id)).thenReturn(Optional.empty());
        expectNotFoundNoLeak(authed(post("/api/time-records")).content(
                "{\"title\":\"work\",\"actualMinutes\":30,\"timetableEntryId\":\"" + foreignId + "\"}"));
    }

    @Test
    void timeRecordCreateAcceptsOwnTimetableEntryId() throws Exception {
        TimetableEntry ownEntry = new TimetableEntry(new TimetableMonth(userB, "2026-09"),
                java.time.LocalDate.parse("2026-09-20"), "t", "09:00", "10:00", null, null, false);
        when(entries.findByIdAndTimetableMonthUserId(ownedId, userB.id)).thenReturn(Optional.of(ownEntry));
        mvc.perform(authed(post("/api/time-records")).content(
                        "{\"title\":\"work\",\"actualMinutes\":30,\"timetableEntryId\":\"" + ownedId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.timetableEntryId").value(ownedId.toString()));
    }

    // ---- 5. Active Timer with User A's taskId ----

    @Test
    void timerStartRejectsForeignTaskId() throws Exception {
        when(taskRepo.findByIdAndUserId(foreignId, userB.id)).thenReturn(Optional.empty());
        expectNotFoundNoLeak(authed(post("/api/timer/start")).content(
                "{\"title\":\"work\",\"taskId\":\"" + foreignId + "\"}"));
    }

    @Test
    void timerStartAcceptsOwnTaskId() throws Exception {
        when(taskRepo.findByIdAndUserId(ownedId, userB.id)).thenReturn(Optional.of(new Task()));
        mvc.perform(authed(post("/api/timer/start")).content(
                        "{\"title\":\"work\",\"taskId\":\"" + ownedId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskId").value(ownedId.toString()));
    }

    // ---- 6. Active Timer with User A's timetableEntryId ----

    @Test
    void timerStartRejectsForeignTimetableEntryId() throws Exception {
        when(entries.findByIdAndTimetableMonthUserId(foreignId, userB.id)).thenReturn(Optional.empty());
        expectNotFoundNoLeak(authed(post("/api/timer/start")).content(
                "{\"title\":\"work\",\"timetableEntryId\":\"" + foreignId + "\"}"));
    }

    @Test
    void timerStartAcceptsOwnTimetableEntryId() throws Exception {
        TimetableEntry ownEntry = new TimetableEntry(new TimetableMonth(userB, "2026-09"),
                java.time.LocalDate.parse("2026-09-20"), "t", "09:00", "10:00", null, null, false);
        when(entries.findByIdAndTimetableMonthUserId(ownedId, userB.id)).thenReturn(Optional.of(ownEntry));
        mvc.perform(authed(post("/api/timer/start")).content(
                        "{\"title\":\"work\",\"timetableEntryId\":\"" + ownedId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timetableEntryId").value(ownedId.toString()));
    }

    // ---- 7. Roadmap with User A's learningAreaId ----

    @Test
    void roadmapCreateRejectsForeignLearningAreaId() throws Exception {
        when(areas.findByIdAndUserId(foreignId, userB.id)).thenReturn(Optional.empty());
        expectNotFoundNoLeak(authed(post("/api/roadmaps")).content(
                "{\"title\":\"r\",\"learningAreaId\":\"" + foreignId + "\"}"));
    }

    @Test
    void roadmapCreateAcceptsOwnLearningAreaId() throws Exception {
        when(areas.findByIdAndUserId(ownedId, userB.id)).thenReturn(Optional.of(new LearningArea()));
        mvc.perform(authed(post("/api/roadmaps")).content(
                        "{\"title\":\"r\",\"learningAreaId\":\"" + ownedId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.learningAreaId").value(ownedId.toString()));
    }
}
