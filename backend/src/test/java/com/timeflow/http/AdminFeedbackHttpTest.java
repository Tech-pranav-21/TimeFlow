package com.timeflow.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminFeedbackController;
import com.timeflow.feedback.*;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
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
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AdminFeedbackController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-feedback-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class AdminFeedbackHttpTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminJwtService adminJwtService;

    @Autowired
    JwtService jwtService;

    @Autowired
    ObjectMapper mapper;

    @MockBean
    UserRepository users;

    @MockBean
    FeedbackService feedbackService;

    private String adminToken() {
        return "Bearer " + adminJwtService.issue();
    }

    private String normalUserToken() {
        return "Bearer " + jwtService.issue(UUID.randomUUID());
    }

    @Test
    void unauthenticatedRequest_isRejectedWith401() throws Exception {
        mvc.perform(get("/api/admin/feedback"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void normalUserToken_isRejectedWith401() throws Exception {
        mvc.perform(get("/api/admin/feedback")
                        .header("Authorization", normalUserToken()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminToken_canListFeedbackAndStats() throws Exception {
        FeedbackResponse item = new FeedbackResponse(
                UUID.randomUUID().toString(),
                FeedbackCategory.BUG_REPORT,
                "Bug subject",
                "Bug description",
                FeedbackStatus.NEW,
                "user@example.com",
                "user",
                null, null, null,
                "Internal note",
                Instant.now(), Instant.now()
        );

        when(feedbackService.getAllFeedbacks(null, null)).thenReturn(List.of(item));
        when(feedbackService.getFeedbackStats()).thenReturn(Map.of("total", 1, "new", 1));

        mvc.perform(get("/api/admin/feedback")
                        .header("Authorization", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feedbacks[0].subject").value("Bug subject"))
                .andExpect(jsonPath("$.feedbacks[0].adminNotes").value("Internal note"))
                .andExpect(jsonPath("$.stats.total").value(1));
    }

    @Test
    void adminToken_canUpdateFeedbackStatusAndNotes() throws Exception {
        UUID feedbackId = UUID.randomUUID();
        UpdateFeedbackRequest req = new UpdateFeedbackRequest(
                FeedbackStatus.RESOLVED,
                "Fixed in version 1.2"
        );

        FeedbackResponse updated = new FeedbackResponse(
                feedbackId.toString(),
                FeedbackCategory.BUG_REPORT,
                "Bug subject",
                "Bug description",
                FeedbackStatus.RESOLVED,
                "user@example.com",
                "user",
                null, null, null,
                "Fixed in version 1.2",
                Instant.now(), Instant.now()
        );

        when(feedbackService.updateFeedbackStatusAndNotes(eq(feedbackId), any())).thenReturn(updated);

        mvc.perform(patch("/api/admin/feedback/" + feedbackId)
                        .header("Authorization", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feedback.status").value("RESOLVED"))
                .andExpect(jsonPath("$.feedback.adminNotes").value("Fixed in version 1.2"));
    }
}
