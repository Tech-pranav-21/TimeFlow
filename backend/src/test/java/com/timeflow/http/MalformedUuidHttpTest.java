package com.timeflow.http;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.*;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.*;
import com.timeflow.security.JwtService;
import com.timeflow.timetable.AvailableSlotsService;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Issue 19: a malformed (syntactically invalid) client-supplied UUID must resolve to
 * 400 Bad Request, never 500. Before this fix, a "/{id}"-style path segment that
 * failed UUID conversion (e.g. PUT /api/tasks/not-a-uuid) threw
 * MethodArgumentTypeMismatchException, which ApiExceptionHandler had no specific
 * handler for, so it fell through to the generic catch-all and returned 500.
 *
 * A malformed UUID inside a JSON request body (e.g. {"taskId": "not-a-uuid"}) was
 * never affected by that bug - every such field is parsed manually via
 * ApiSupport.uuid(), which calls UUID.fromString() and lets its IllegalArgumentException
 * propagate to ApiExceptionHandler's existing 400 handler. Cases E and F below confirm
 * that pre-existing correct behavior is unchanged by this fix.
 *
 * These are real HTTP tests (request -&gt; Spring Security filter chain -&gt; DispatcherServlet
 * argument resolution -&gt; controller -&gt; ApiExceptionHandler), not direct calls to a
 * controller method with an already-typed java.util.UUID, since that would bypass the
 * exact conversion step this issue is about.
 *
 * Letters A-J below correspond to the Issue 19 task's minimum test checklist. G, H and I
 * are also covered elsewhere (ErrorResponseHttpTest, OwnershipHttpTest,
 * AuthenticationHttpTest respectively); they are included here too, briefly, so this one
 * file demonstrates the complete checklist for this issue. J (authorization/403) is not
 * re-tested here: as documented on ApiExceptionHandlerTest, no HTTP-reachable endpoint in
 * this app currently produces 403 (cross-user ownership deliberately answers 404, not 403,
 * so as not to confirm existence of another user's resource) - AccessDeniedException
 * handling itself is untouched by this fix and is already covered there at the unit level.
 */
@WebMvcTest(controllers = {
        CategoryController.class,
        LearningController.class,
        RoadmapController.class,
        TaskController.class,
        TimeTrackingController.class,
        TimetableController.class
})
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=http-test-jwt-secret-value-0123456789ABCDEF",
        "app.jwt.expiry-minutes=60",
        "app.timezone=Asia/Kolkata"
})
class MalformedUuidHttpTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JwtService jwtService;

    @MockBean
    UserRepository users;
    @MockBean
    CategoryRepository categories;
    @MockBean
    LearningAreaRepository areas;
    @MockBean
    RoadmapRepository roadmaps;
    @MockBean
    RoadmapTopicRepository topics;
    @MockBean
    MonthlyRoadmapSelectionRepository selections;
    @MockBean
    TaskRepository tasks;
    @MockBean
    TimeRecordRepository records;
    @MockBean
    ActiveTimerRepository timers;
    @MockBean
    TimetableEntryRepository entries;
    @MockBean
    TimetableMonthRepository months;
    @MockBean
    HolidayScheduleRepository holidaySchedules;
    @MockBean
    HolidayOverrideRepository holidayOverrides;
    @MockBean
    HolidayScheduleEntryRepository holidayScheduleEntries;
    @MockBean
    HolidayEntryStatusRepository holidayEntryStatuses;
    @MockBean
    AvailableSlotsService availableSlotsService;

    AppUser user;
    String token;

    @BeforeEach
    void setup() {
        user = new AppUser("uuid-issue19@example.com", "uuidissue19", "hash");
        user.id = UUID.randomUUID();
        token = jwtService.issue(user.id);
        when(users.findById(user.id)).thenReturn(Optional.of(user));
    }

    private MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder b) {
        return b.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON);
    }

    private void expectMalformedUuid(MockHttpServletRequestBuilder req, String paramName) throws Exception {
        mvc.perform(req)
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"Invalid UUID value for parameter '" + paramName + "'\"}", true));
    }

    // ---- A. Malformed task path UUID ----

    @Test
    void taskUpdatePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(put("/api/tasks/not-a-uuid")).content("{\"title\":\"x\"}"), "id");
        verifyNoInteractions(tasks);
    }

    @Test
    void taskStatusPathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(patch("/api/tasks/not-a-uuid/status")).content("{\"status\":\"completed\"}"), "id");
        verifyNoInteractions(tasks);
    }

    @Test
    void taskDeletePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(delete("/api/tasks/not-a-uuid")), "id");
        verifyNoInteractions(tasks);
    }

    // ---- B. Malformed roadmap path UUID ----

    @Test
    void roadmapUpdatePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(put("/api/roadmaps/not-a-uuid")).content("{\"title\":\"r\"}"), "id");
        verifyNoInteractions(roadmaps);
    }

    @Test
    void roadmapDeletePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(delete("/api/roadmaps/not-a-uuid")), "id");
        verifyNoInteractions(roadmaps);
    }

    @Test
    void roadmapTopicPathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(put("/api/roadmaps/topics/not-a-uuid")).content("{\"title\":\"t\"}"), "id");
        verifyNoInteractions(topics);
    }

    // ---- C. Malformed learning-area path UUID ----

    @Test
    void learningAreaUpdatePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(put("/api/learning/not-a-uuid")).content("{\"title\":\"t\"}"), "id");
        verifyNoInteractions(areas);
    }

    @Test
    void learningAreaDeletePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(delete("/api/learning/not-a-uuid")), "id");
        verifyNoInteractions(areas);
    }

    // ---- D. Malformed timetable entry path UUID ----

    @Test
    void timetableEntryUpdatePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(put("/api/timetable/entry/not-a-uuid"))
                .content("{\"month\":\"2026-09\",\"updates\":{}}"), "entryId");
        verifyNoInteractions(months);
    }

    @Test
    void timetableEntryDeletePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(delete("/api/timetable/entry/not-a-uuid?month=2026-09")), "entryId");
        verifyNoInteractions(months);
    }

    // ---- Bonus: same bug, same fix, additional controllers found during full inspection ----

    @Test
    void categoryUpdatePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(put("/api/categories/not-a-uuid")).content("{\"name\":\"x\"}"), "id");
        verifyNoInteractions(categories);
    }

    @Test
    void categoryDeletePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(delete("/api/categories/not-a-uuid")), "id");
        verifyNoInteractions(categories);
    }

    @Test
    void timeRecordDeletePathMalformedUuidReturns400() throws Exception {
        expectMalformedUuid(authed(delete("/api/time-records/not-a-uuid")), "id");
        verifyNoInteractions(records);
    }

    // ---- E. Malformed taskId in request body (already correct before this fix - confirms no regression) ----

    @Test
    void timeRecordCreateMalformedTaskIdInBodyReturns400() throws Exception {
        mvc.perform(authed(post("/api/time-records"))
                        .content("{\"title\":\"work\",\"actualMinutes\":30,\"taskId\":\"not-a-uuid\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"Invalid UUID string: not-a-uuid\"}", true));
        verifyNoInteractions(tasks);
    }

    // ---- F. Malformed timetableEntryId in request body (already correct before this fix) ----

    @Test
    void timeRecordCreateMalformedTimetableEntryIdInBodyReturns400() throws Exception {
        mvc.perform(authed(post("/api/time-records"))
                        .content("{\"title\":\"work\",\"actualMinutes\":30,\"timetableEntryId\":\"not-a-uuid\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"Invalid UUID string: not-a-uuid\"}", true));
        verifyNoInteractions(entries);
    }

    // ---- G. Well-formed but nonexistent UUID still produces the existing 404 behavior ----

    @Test
    void taskDeleteWellFormedNonexistentPathUuidStillReturns404() throws Exception {
        UUID missingId = UUID.randomUUID();
        when(tasks.findByIdAndUserId(missingId, user.id)).thenReturn(Optional.empty());
        mvc.perform(authed(delete("/api/tasks/" + missingId)))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"error\":\"Not found\"}", true));
    }

    // ---- H. Cross-user valid UUID still preserves ownership protection ----

    @Test
    void taskDeleteWellFormedForeignPathUuidStillReturns404() throws Exception {
        // Same well-formed-but-unowned UUID scenario as OwnershipHttpTest, using the
        // task's own path id (not a body reference) - findByIdAndUserId is already
        // scoped to this user, so another user's real id is indistinguishable from a
        // nonexistent one, by design (see NoSuchElementException -> "Not found").
        UUID foreignId = UUID.randomUUID();
        when(tasks.findByIdAndUserId(foreignId, user.id)).thenReturn(Optional.empty());
        mvc.perform(authed(delete("/api/tasks/" + foreignId)))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"error\":\"Not found\"}", true));
    }

    // ---- I. Authentication failure remains 401 - including with a malformed path UUID ----

    @Test
    void malformedPathUuidWithoutAuthenticationStillReturns401() throws Exception {
        // The security filter chain runs before DispatcherServlet's argument
        // resolution, so an unauthenticated request is rejected with 401 before
        // Spring ever attempts to convert the malformed path segment to a UUID.
        // Confirms this fix does not open a path to controller/argument-binding
        // logic without a valid token.
        mvc.perform(put("/api/tasks/not-a-uuid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\"}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(tasks);
    }
}
