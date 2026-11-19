package com.timeflow.security;

public class PasswordResetRateLimitException extends RuntimeException {
    public PasswordResetRateLimitException(String message) {
        super(message);
    }
}
