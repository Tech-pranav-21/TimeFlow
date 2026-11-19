package com.timeflow.feedback;

import com.timeflow.email.EmailService;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.Feedback;
import com.timeflow.repository.FeedbackRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class FeedbackServiceTest {

    private FeedbackRepository repository;
    private EmailService emailService;
    private FeedbackService service;

    @BeforeEach
    void setup() {
        repository = mock(FeedbackRepository.class);
        emailService = mock(EmailService.class);
        service = new FeedbackService(repository, emailService);
    }

    @Test
    void submitUserFeedback_savesAndSendsConfirmation() {
        AppUser user = new AppUser("user@example.com", "testuser", "hash");
        user.id = UUID.randomUUID();

        CreateFeedbackRequest request = new CreateFeedbackRequest(
                FeedbackCategory.BUG_REPORT,
                "Timer not updating",
                "The live timer stops counting when tab is switched",
                "screenshot.png",
                "image/png",
                1024L,
                "data:image/png;base64,abc"
        );

        when(repository.save(any(Feedback.class))).thenAnswer(invocation -> {
            Feedback f = invocation.getArgument(0);
            f.id = UUID.randomUUID();
            return f;
        });

        FeedbackResponse response = service.submitUserFeedback(user, request, "127.0.0.1");

        assertNotNull(response);
        assertEquals("Timer not updating", response.subject());
        assertEquals(FeedbackCategory.BUG_REPORT, response.category());
        assertEquals(FeedbackStatus.NEW, response.status());
        assertNull(response.adminNotes(), "User response must never expose admin notes");

        verify(repository).save(any(Feedback.class));
        verify(emailService).sendFeedbackConfirmationEmail(eq("user@example.com"), eq("testuser"), anyString(), eq("BUG_REPORT"), eq("Timer not updating"));
    }

    @Test
    void submitPublicFeedback_savesWithNullUserId() {
        PublicContactRequest request = new PublicContactRequest(
                "visitor@example.com",
                "Visitor Jane",
                FeedbackCategory.GENERAL_FEEDBACK,
                "Love the app design!",
                "Just wanted to say the UI looks incredible.",
                null,
                null,
                null,
                null
        );

        when(repository.save(any(Feedback.class))).thenAnswer(invocation -> {
            Feedback f = invocation.getArgument(0);
            f.id = UUID.randomUUID();
            return f;
        });

        FeedbackResponse response = service.submitPublicFeedback(request, "203.0.113.50");

        assertNotNull(response);
        assertEquals(FeedbackCategory.GENERAL_FEEDBACK, response.category());
        assertEquals("Love the app design!", response.subject());

        ArgumentCaptor<Feedback> captor = ArgumentCaptor.forClass(Feedback.class);
        verify(repository).save(captor.capture());
        Feedback saved = captor.getValue();
        assertNull(saved.userId, "Public feedback must have null user_id");
        assertEquals("visitor@example.com", saved.userEmail);
        assertEquals("Visitor Jane", saved.userName);

        verify(emailService).sendFeedbackConfirmationEmail(eq("visitor@example.com"), eq("Visitor Jane"), anyString(), eq("GENERAL_FEEDBACK"), eq("Love the app design!"));
    }

    @Test
    void submitFeedback_rejectsExcessiveAttachmentSize() {
        AppUser user = new AppUser("user@example.com", "testuser", "hash");
        user.id = UUID.randomUUID();

        CreateFeedbackRequest request = new CreateFeedbackRequest(
                FeedbackCategory.FEATURE_REQUEST,
                "Export feature",
                "Would love to export data to CSV format directly",
                "large.pdf",
                "application/pdf",
                3 * 1024 * 1024L, // 3MB > 2MB limit
                "..."
        );

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                service.submitUserFeedback(user, request, "127.0.0.1")
        );
        assertTrue(ex.getMessage().contains("2MB limit"));
    }

    @Test
    void submitFeedback_rejectsUnsafeAttachmentType() {
        AppUser user = new AppUser("user@example.com", "testuser", "hash");
        user.id = UUID.randomUUID();

        CreateFeedbackRequest request = new CreateFeedbackRequest(
                FeedbackCategory.FEATURE_REQUEST,
                "Export feature",
                "Would love to export data to CSV format directly",
                "script.exe",
                "application/x-msdownload",
                100L,
                "..."
        );

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                service.submitUserFeedback(user, request, "127.0.0.1")
        );
        assertTrue(ex.getMessage().contains("Unsupported attachment type"));
    }

    @Test
    void submitFeedback_rateLimitsBurstSubmissions() {
        AppUser user = new AppUser("spam@example.com", "spammer", "hash");
        user.id = UUID.randomUUID();

        CreateFeedbackRequest req = new CreateFeedbackRequest(
                FeedbackCategory.OTHER,
                "Quick subject",
                "Quick description with enough characters",
                null, null, null, null
        );

        when(repository.save(any(Feedback.class))).thenAnswer(invocation -> {
            Feedback f = invocation.getArgument(0);
            f.id = UUID.randomUUID();
            return f;
        });

        // 5 submissions allowed within 15 mins
        for (int i = 0; i < 5; i++) {
            service.submitUserFeedback(user, req, "10.0.0.1");
        }

        // 6th submission triggers RateLimitException
        assertThrows(FeedbackRateLimitException.class, () ->
                service.submitUserFeedback(user, req, "10.0.0.1")
        );
    }

    @Test
    void updateFeedbackStatusAndNotes_adminCanUpdate() {
        UUID feedbackId = UUID.randomUUID();
        Feedback feedback = new Feedback(
                UUID.randomUUID(),
                "user@example.com",
                "user",
                FeedbackCategory.BUG_REPORT,
                "Bug subject",
                "Bug description"
        );
        feedback.id = feedbackId;

        when(repository.findById(feedbackId)).thenReturn(Optional.of(feedback));
        when(repository.save(any(Feedback.class))).thenAnswer(inv -> inv.getArgument(0));

        UpdateFeedbackRequest updateRequest = new UpdateFeedbackRequest(
                FeedbackStatus.IN_PROGRESS,
                "Investigating with engineering team"
        );

        FeedbackResponse updated = service.updateFeedbackStatusAndNotes(feedbackId, updateRequest);

        assertEquals(FeedbackStatus.IN_PROGRESS, updated.status());
        assertEquals("Investigating with engineering team", updated.adminNotes());
        verify(repository).save(feedback);
    }
}
