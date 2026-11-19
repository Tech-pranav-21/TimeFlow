package com.timeflow.feedback;

public class FeedbackRateLimitException extends RuntimeException {
    public FeedbackRateLimitException(String message) {
        super(message);
    }
}
