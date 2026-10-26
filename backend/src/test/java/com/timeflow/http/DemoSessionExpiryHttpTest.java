package com.timeflow.http;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.TaskController;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.CategoryRepository;
import com.timeflow.repository.LearningAreaRepository;
import com.timeflow.repository.RoadmapTopicRepository;
import com.timeflow.repository.TaskRepository;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.JwtService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * TIMEFLOW-FIX-30 Stage 3: HTTP-level tests of JwtAuthenticationFilter's demo-session expiry
 * check, exercised the same way as the existing (unmodified) AuthenticationHttpTest and
 * AuthenticationBlockedAccountHttpTest - a real {@code @WebMvcTest} slice with the actual
 * {@link SecurityConfig} and {@link JwtService} beans wired in, {@link UserRepository} mocked,
 * no database involved. A demo session's token is issued the exact same way a normal user's is
 * (see AuthenticationHttpTest's own token-issuing tests) - what's new here is only how the
 * filter treats the loaded {@link AppUser} once {@code isDemo} is true.
 */
@WebMvcTest(controllers = {TaskController.class})
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=demo-session-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60"
})
class DemoSessionExpiryHttpTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtService jwtService;

    @MockBean
    UserRepository users;

    @MockBean
    TaskRepository tasks;

    @MockBean
    CategoryRepository categories;

    @MockBean
    RoadmapTopicRepository topics;

    @MockBean
    LearningAreaRepository areas;

    private AppUser demoUser(UUID id, Instant expiresAt, Instant lastActivity) {
        AppUser u = new AppUser("demo-" + id + "@timeflow.demo", "demo-" + id, "hash");
        u.id = id;
        u.isDemo = true;
        u.demoExpiresAt = expiresAt;
        u.demoLastActivityAt = lastActivity;
        return u;
    }

    @Test
    void demoSessionPastItsTwoHourMaxLifetimeIsRejectedWithASpecificMessage() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtService.issue(userId);
        Instant now = Instant.now();
        AppUser expired = demoUser(userId, now.minus(1, ChronoUnit.MINUTES), now.minus(1, ChronoUnit.MINUTES));
        when(users.findById(userId)).thenReturn(Optional.of(expired));

        mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"error\":\"Your demo session has expired. Please start a new demo.\"}", true));
        verifyNoInteractions(tasks);
        verify(users, never()).save(any());
    }

    @Test
    void demoSessionIdleOverThirtyMinutesIsRejectedEvenWithLifetimeRemaining() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtService.issue(userId);
        Instant now = Instant.now();
        AppUser idle = demoUser(userId, now.plus(1, ChronoUnit.HOURS), now.minus(31, ChronoUnit.MINUTES));
        when(users.findById(userId)).thenReturn(Optional.of(idle));

        mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Your demo session has expired. Please start a new demo."));
        verifyNoInteractions(tasks);
    }

    @Test
    void demoSessionWithinBothLimitsIsAuthenticatedAndBumpsLastActivity() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtService.issue(userId);
        Instant now = Instant.now();
        AppUser active = demoUser(userId, now.plus(1, ChronoUnit.HOURS), now.minus(5, ChronoUnit.MINUTES));
        when(users.findById(userId)).thenReturn(Optional.of(active));
        when(users.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(tasks.findByUserIdOrderByDateAscTimeAsc(userId)).thenReturn(List.of());

        mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        ArgumentCaptor<AppUser> saved = ArgumentCaptor.forClass(AppUser.class);
        verify(users).save(saved.capture());
        Instant bumped = saved.getValue().demoLastActivityAt;
        org.junit.jupiter.api.Assertions.assertTrue(
                !bumped.isBefore(now) && bumped.compareTo(Instant.now()) <= 0,
                "demoLastActivityAt should be bumped to approximately now, was " + bumped);
    }

    @Test
    void normalNonDemoAccountIsUnaffectedByAnyOfThisAndNeverTriggersAnExtraSave() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtService.issue(userId);
        AppUser normal = new AppUser("real@example.com", "real", "hash");
        normal.id = userId;
        // isDemo is false by default and demo fields stay null - exactly like every account
        // that existed before this stage.
        when(users.findById(userId)).thenReturn(Optional.of(normal));
        when(tasks.findByUserIdOrderByDateAscTimeAsc(userId)).thenReturn(List.of());

        mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        verify(users, never()).save(any());
    }
}
