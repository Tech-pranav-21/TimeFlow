package com.timeflow.feedback;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateFeedbackRequest(
        @NotNull(message = "Category is required")
        FeedbackCategory category,

        @NotBlank(message = "Subject is required")
        @Size(min = 3, max = 150, message = "Subject must be between 3 and 150 characters")
        String subject,

        @NotBlank(message = "Description is required")
        @Size(min = 10, max = 4000, message = "Description must be between 10 and 4000 characters")
        String description,

        @Size(max = 255)
        String attachmentName,

        @Size(max = 100)
        String attachmentType,

        Long attachmentSize,

        String attachmentData
) {}
