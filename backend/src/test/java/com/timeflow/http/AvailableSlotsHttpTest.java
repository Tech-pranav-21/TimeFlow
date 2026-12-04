package com.timeflow.http;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.TimetableController;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.*;
import com.timeflow.security.JwtService;
import com.timeflow.timetable.AvailableSlotsService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * HTTP-level tests for GET /api/timetable/available-slots (Issue 7), verified through
 * the real security filter chain. AvailableSlotsCalculator/AvailableSlotsService
 * themselves are not re-tested here (they already have unit test coverage); this
 * focuses on the HTTP contract: auth, params, response shape, and user-scoping.
 */
@WebMvcTest(controllers = TimetableController.class)
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=http-test-jwt-secret-value-0123456789ABCDEF",
        "app.jwt.expiry-minutes=60",
        "app.timezone=Asia/Kolkata"
})
class AvailableSlotsHttpTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JwtService jwtService;

    @MockBean
    UserRepository users;
    @MockBean
    TimetableMonthRepository months;
    @MockBean
    CategoryRepository categories;
    @MockBean
    HolidayScheduleRepository holidays;
    @MockBean
    HolidayOverrideRepository overrides;
    @MockBean
    TaskRepository tasks;
    @MockBean
    LearningAreaRepository areas;
    @MockBean
    RoadmapTopicRepository topics;
    @MockBean
    TimetableEntryRepository entries;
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
        user = new AppUser("slots@example.com", "slotsuser", "hash");
        user.id = UUID.randomUUID();
        token = jwtService.issue(user.id);
        when(users.findById(user.id)).thenReturn(Optional.of(user));
    }

    @Test
    void unauthenticatedRequestIsRejected() throws Exception {
        // Issue 18: unauthenticated requests now get 401 (see AuthenticationHttpTest),
        // not Spring Security's old default 403 fallback.
        mvc.perform(get("/api/timetable/available-slots"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(availableSlotsService);
    }

    @Test
    void authenticatedRequestWithNoDateDefaultsToTodayInAppTimezone() throws Exception {
        LocalDate expectedToday = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        Map<String, Object> serviceResult = Map.of(
                "date", expectedToday.toString(),
                "occupiedSlots", java.util.List.of(),
                "freeSlots", java.util.List.of(),
                "totalOccupiedMinutes", 0,
                "totalFreeMinutes", 840
        );
        when(availableSlotsService.availableSlots(any(), eq(expectedToday))).thenReturn(serviceResult);

        mvc.perform(get("/api/timetable/available-slots").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value(expectedToday.toString()))
                .andExpect(jsonPath("$.totalFreeMinutes").value(840));
    }

    @Test
    void dateParameterIsPassedThrough() throws Exception {
        LocalDate requested = LocalDate.of(2026, 12, 25);
        when(availableSlotsService.availableSlots(any(), eq(requested))).thenReturn(Map.of(
                "date", requested.toString(), "occupiedSlots", java.util.List.of(),
                "freeSlots", java.util.List.of(), "totalOccupiedMinutes", 0, "totalFreeMinutes", 840));

        mvc.perform(get("/api/timetable/available-slots?date=2026-12-25")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-12-25"));
    }

    @Test
    void malformedDateParameterIsRejected() throws Exception {
        mvc.perform(get("/api/timetable/available-slots?date=not-a-date")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("date must be YYYY-MM-DD"));
        verifyNoInteractions(availableSlotsService);
    }

    @Test
    void serviceIsInvokedWithTheAuthenticatedUserOnly() throws Exception {
        ArgumentCaptor<AppUser> userCaptor = ArgumentCaptor.forClass(AppUser.class);
        when(availableSlotsService.availableSlots(any(), any())).thenReturn(Map.of(
                "date", "2026-09-20", "occupiedSlots", java.util.List.of(),
                "freeSlots", java.util.List.of(), "totalOccupiedMinutes", 0, "totalFreeMinutes", 840));

        mvc.perform(get("/api/timetable/available-slots?date=2026-09-20")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        verify(availableSlotsService).availableSlots(userCaptor.capture(), eq(LocalDate.of(2026, 9, 20)));
        org.junit.jupiter.api.Assertions.assertEquals(user.id, userCaptor.getValue().id);
    }
}
