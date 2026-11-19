package com.timeflow.feedback;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateFeedbackRequest(
        @NotNull(message = "Status is required")
        FeedbackStatus status,

        @Size(max = 2000, message = "Admin notes must not exceed 2000 characters")
        String adminNotes
) {}
