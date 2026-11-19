package com.timeflow.feedback;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record PublicContactRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Please provide a valid email address")
        @Size(max = 254)
        String email,

        @Size(max = 64)
        String name,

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
