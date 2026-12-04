package com.timeflow.http;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.DataController;
import com.timeflow.controller.ProfileController;
import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.security.JwtService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * HTTP-level coverage for Issue 12, through the real security filter chain (as
 * OwnershipHttpTest/AnalyticsHttpTest already do for other controllers): the
 * /api/data/reset endpoint must require authentication like every other
 * /api/** route, and must only ever act on the JWT-authenticated caller's own
 * active timer - never on an id supplied by the client, and never on another
 * user's data.
 */
@WebMvcTest(controllers = DataController.class)
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=http-test-jwt-secret-value-0123456789ABCDEF",
        "app.jwt.expiry-minutes=60",
        "app.timezone=Asia/Kolkata"
})
class DataResetHttpTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JwtService jwtService;

    @MockBean
    UserRepository users;
    @MockBean
    TaskRepository tasks;
    @MockBean
    TimeRecordRepository records;
    @MockBean
    RoadmapRepository roadmaps;
    @MockBean
    LearningAreaRepository learning;
    @MockBean
    CategoryRepository categories;
    @MockBean
    TimetableMonthRepository timetableMonths;
    @MockBean
    HolidayScheduleRepository holidaySchedules;
    @MockBean
    HolidayOverrideRepository holidayOverrides;
    @MockBean
    HolidayEntryStatusRepository holidayEntryStatuses;
    @MockBean
    MonthlyRoadmapSelectionRepository monthlyRoadmapSelections;
    @MockBean
    ActiveTimerRepository timers;
    @MockBean
    ProfileController profileController;

    AppUser userB;
    String tokenB;

    @BeforeEach
    void setup() {
        userB = new AppUser("userb@example.com", "userb", "hash");
        userB.id = UUID.randomUUID();
        tokenB = jwtService.issue(userB.id);
        when(users.findById(userB.id)).thenReturn(Optional.of(userB));

        when(tasks.findByUserIdOrderByDateAscTimeAsc(any())).thenReturn(List.of());
        when(records.findByUserIdOrderByDateDescStartTimeDesc(any())).thenReturn(List.of());
        when(roadmaps.findByUserIdOrderByCreatedAtDesc(any())).thenReturn(List.of());
        when(learning.findByUserIdOrderByCreatedAtDesc(any())).thenReturn(List.of());
    }

    @Test
    void resetRequiresAuthentication() throws Exception {
        // Issue 18 fix: SecurityConfig now registers a custom AuthenticationEntryPoint
        // (as AuthenticationHttpTest.protectedEndpointRejectsRequestWithNoAuthorizationHeader
        // already established for other endpoints), so an unauthenticated request to a
        // protected endpoint gets the standard 401, not Spring Security's old default
        // 403 fallback.
        mvc.perform(post("/api/data/reset")).andExpect(status().isUnauthorized());
        verifyNoInteractions(timers);
    }

    @Test
    void resetOnlyTouchesTheAuthenticatedCallersOwnActiveTimer() throws Exception {
        ActiveTimer timerB = new ActiveTimer();
        timerB.id = UUID.randomUUID();
        timerB.user = userB;
        timerB.title = "B's session";
        timerB.startTime = Instant.now();
        when(timers.findByUserId(userB.id)).thenReturn(Optional.of(timerB));

        mvc.perform(post("/api/data/reset").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(timers).findByUserId(userB.id);
        verify(timers).delete(timerB);
        // Never looks up or deletes by any id other than the authenticated caller's
        // own - reset takes no client-supplied id, only the JWT-derived user.
        verify(timers, never()).findByUserId(argThat(id -> !id.equals(userB.id)));
        verify(timers, never()).deleteAll();
    }

    @Test
    void resetSucceedsWhenCallerHasNoActiveTimer() throws Exception {
        when(timers.findByUserId(userB.id)).thenReturn(Optional.empty());

        mvc.perform(post("/api/data/reset").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(timers, never()).delete(any());
    }
}
