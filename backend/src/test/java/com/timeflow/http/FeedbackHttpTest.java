package com.timeflow.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.FeedbackController;
import com.timeflow.entity.AppUser;
import com.timeflow.feedback.*;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {FeedbackController.class})
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=http-test-jwt-secret-value-0123456789ABCDEF",
        "app.jwt.expiry-minutes=60"
})
class FeedbackHttpTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtService jwtService;

    @Autowired
    ObjectMapper mapper;

    @MockBean
    FeedbackService feedbackService;

    @MockBean
    UserRepository users;

    private AppUser user;
    private String userToken;

    @BeforeEach
    void setup() {
        user = new AppUser("user@example.com", "testuser", "hash");
        user.id = UUID.randomUUID();
        userToken = jwtService.issue(user.id);

        when(users.findById(user.id)).thenReturn(Optional.of(user));
    }

    @Test
    void publicFeedback_permitsUnauthenticatedSubmission() throws Exception {
        PublicContactRequest req = new PublicContactRequest(
                "visitor@example.com",
                "Visitor",
                FeedbackCategory.GENERAL_FEEDBACK,
                "Great platform",
                "Really enjoying the daily timetable features.",
                null, null, null, null
        );

        FeedbackResponse resp = new FeedbackResponse(
                UUID.randomUUID().toString(),
                FeedbackCategory.GENERAL_FEEDBACK,
                "Great platform",
                "Really enjoying the daily timetable features.",
                FeedbackStatus.NEW,
                "v***r@example.com",
                "Visitor",
                null, null, null, null,
                Instant.now(), Instant.now()
        );

        when(feedbackService.submitPublicFeedback(any(), any())).thenReturn(resp);

        mvc.perform(post("/api/feedback/public")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.feedback.subject").value("Great platform"))
                .andExpect(jsonPath("$.feedback.category").value("GENERAL_FEEDBACK"));
    }

    @Test
    void protectedFeedback_requiresAuthentication() throws Exception {
        CreateFeedbackRequest req = new CreateFeedbackRequest(
                FeedbackCategory.BUG_REPORT,
                "Bug subject",
                "Bug description text here",
                null, null, null, null
        );

        // No token -> 401
        mvc.perform(post("/api/feedback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(req)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedFeedback_submitsWithAuthenticatedUser() throws Exception {
        CreateFeedbackRequest req = new CreateFeedbackRequest(
                FeedbackCategory.BUG_REPORT,
                "Bug subject",
                "Detailed bug description with more than 10 characters",
                null, null, null, null
        );

        FeedbackResponse resp = new FeedbackResponse(
                UUID.randomUUID().toString(),
                FeedbackCategory.BUG_REPORT,
                "Bug subject",
                "Detailed bug description with more than 10 characters",
                FeedbackStatus.NEW,
                "u***r@example.com",
                "testuser",
                null, null, null, null,
                Instant.now(), Instant.now()
        );

        when(feedbackService.submitUserFeedback(any(), any(), any())).thenReturn(resp);

        mvc.perform(post("/api/feedback")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.feedback.subject").value("Bug subject"));
    }

    @Test
    void getMyFeedbacks_returnsUserFeedbacks() throws Exception {
        FeedbackResponse item = new FeedbackResponse(
                UUID.randomUUID().toString(),
                FeedbackCategory.FEATURE_REQUEST,
                "Dark mode auto switch",
                "Feature description here for testing",
                FeedbackStatus.UNDER_REVIEW,
                "u***r@example.com",
                "testuser",
                null, null, null, null,
                Instant.now(), Instant.now()
        );

        when(feedbackService.getUserFeedbacks(any())).thenReturn(List.of(item));

        mvc.perform(get("/api/feedback/my")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feedbacks[0].subject").value("Dark mode auto switch"))
                .andExpect(jsonPath("$.feedbacks[0].status").value("UNDER_REVIEW"));
    }
}
