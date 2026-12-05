package com.timeflow.http;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.InsightsController;
import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.security.JwtService;
import java.time.LocalDate;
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
 * HTTP-level tests for the analytics/insights endpoints (Issue 9), through the real
 * security filter chain. AnalyticsCalculator's math already has unit test coverage
 * (AnalyticsCalculatorTest) and InsightsAnalyticsTest already covers controller-level
 * behavior directly; this file focuses on what only an HTTP test can show: auth,
 * user-scoping across the wire, and the response actually reaching the caller unchanged.
 */
@WebMvcTest(controllers = InsightsController.class)
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=http-test-jwt-secret-value-0123456789ABCDEF",
        "app.jwt.expiry-minutes=60",
        "app.timezone=Asia/Kolkata"
})
class AnalyticsHttpTest {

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
    TimetableMonthRepository months;
    @MockBean
    CategoryRepository categories;
    @MockBean
    RoadmapRepository roadmaps;
    @MockBean
    HolidayScheduleRepository holidays;
    @MockBean
    HolidayOverrideRepository holidayOverrides;
    @MockBean
    DesignatedHolidayDateRepository designatedHolidayDates;
    @MockBean
    HolidayEntryStatusRepository holidayEntryStatuses;
    @MockBean
    LearningAreaRepository learningAreas;

    AppUser user;
    UUID otherUserId;
    String token;

    @BeforeEach
    void setup() {
        user = new AppUser("insights@example.com", "insightsuser", "hash");
        user.id = UUID.randomUUID();
        otherUserId = UUID.randomUUID();
        token = jwtService.issue(user.id);
        when(users.findById(user.id)).thenReturn(Optional.of(user));

        when(tasks.findByUserIdAndDateBetween(any(), any(), any())).thenReturn(List.of());
        when(records.findByUserIdAndDateBetween(any(), any(), any())).thenReturn(List.of());
        when(months.findByUserIdAndMonthAndType(any(), any(), any())).thenReturn(Optional.empty());
        when(holidayOverrides.findByUserIdAndDate(any(), any())).thenReturn(Optional.empty());
        when(categories.findByUserIdOrderByName(any())).thenReturn(List.of());
        when(holidays.findByUserId(any())).thenReturn(Optional.empty());
        when(roadmaps.findByUserIdOrderByCreatedAtDesc(any())).thenReturn(List.of());
        when(designatedHolidayDates.existsByUserIdAndDate(any(), any())).thenReturn(false);
    }

    @Test
    void dashboardIsUnreachableWithoutAuthentication() throws Exception {
        // Issue 18: unauthenticated requests now get 401 (see AuthenticationHttpTest),
        // not Spring Security's old default 403 fallback.
        mvc.perform(get("/api/dashboard")).andExpect(status().isUnauthorized());
        verifyNoInteractions(tasks, records);
    }

    @Test
    void dailyAnalyticsWithNoDataReturnsZerosNotFakeValues() throws Exception {
        mvc.perform(get("/api/analytics/daily?date=2026-09-15")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actualMinutes").value(0))
                .andExpect(jsonPath("$.plannedMinutes").value(0))
                .andExpect(jsonPath("$.tasksCompleted").value(0))
                .andExpect(jsonPath("$.totalTasks").value(0))
                // No time tracked -> no fabricated "most productive day" fallback.
                .andExpect(jsonPath("$.mostProductiveDay").doesNotExist());
    }

    @Test
    void weeklyAnalyticsOnlyQueriesTheAuthenticatedUsersData() throws Exception {
        TimeRecord rec = new TimeRecord();
        rec.actualMinutes = 60;
        when(records.findByUserIdAndDateBetween(eq(user.id), any(), any())).thenReturn(List.of(rec));

        mvc.perform(get("/api/analytics/weekly?endDate=2026-09-15")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        verify(records, never()).findByUserIdAndDateBetween(eq(otherUserId), any(), any());
        verify(tasks, never()).findByUserIdAndDateBetween(eq(otherUserId), any(), any());
        verify(records, atLeastOnce()).findByUserIdAndDateBetween(eq(user.id), any(), any());
    }

    @Test
    void monthlyAnalyticsPlannedComesFromTimetablePlannedActualComesFromTimeRecords() throws Exception {
        // Planned time: one 2-hour timetable entry on Sept 1st.
        TimetableMonth tm = new TimetableMonth(user, "2026-09");
        tm.entries.add(new TimetableEntry(tm, LocalDate.of(2026, 9, 1), "Deep work", "09:00", "11:00", null, null, false));
        when(months.findByUserIdAndMonthAndType(user.id, "2026-09", "normal")).thenReturn(Optional.of(tm));

        // Actual time: a smaller, unrelated 45-minute block on the same day - if the
        // endpoint conflated planned and actual, these two numbers would collide.
        TimeRecord rec = new TimeRecord();
        rec.actualMinutes = 45;
        when(records.findByUserIdAndDateBetween(eq(user.id), eq(LocalDate.of(2026, 9, 1)), eq(LocalDate.of(2026, 9, 30))))
                .thenReturn(List.of(rec));

        mvc.perform(get("/api/analytics/monthly?month=2026-09")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plannedMinutes").value(120))
                .andExpect(jsonPath("$.actualMinutes").value(45));
    }

    @Test
    void rangeAnalyticsRequiresAuthRejectsInvalidRangeAndScopesToAuthenticatedUser() throws Exception {
        mvc.perform(get("/api/analytics/range?startDate=2026-09-01&endDate=2026-09-03"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/analytics/range?startDate=2026-09-05&endDate=2026-09-01")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());

        TimeRecord rec = new TimeRecord();
        rec.date = LocalDate.of(2026, 9, 2);
        rec.actualMinutes = 75;
        when(records.findByUserIdAndDateBetween(eq(user.id), eq(LocalDate.of(2026, 9, 1)), eq(LocalDate.of(2026, 9, 3))))
                .thenReturn(List.of(rec));

        mvc.perform(get("/api/analytics/range?startDate=2026-09-01&endDate=2026-09-03")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startDate").value("2026-09-01"))
                .andExpect(jsonPath("$.endDate").value("2026-09-03"))
                .andExpect(jsonPath("$.dayCount").value(3))
                .andExpect(jsonPath("$.actualMinutes").value(75));

        verify(records, never()).findByUserIdAndDateBetween(eq(otherUserId), any(), any());
    }
}
