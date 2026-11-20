package com.timeflow.email;

/**
 * Thrown when an email service provider rejects transactional email delivery.
 */
public class EmailDeliveryException extends RuntimeException {

    private final int statusCode;
    private final String providerMessage;

    public EmailDeliveryException(int statusCode, String providerMessage) {
        super(formatUserMessage(statusCode, providerMessage));
        this.statusCode = statusCode;
        this.providerMessage = providerMessage;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getProviderMessage() {
        return providerMessage;
    }

    public String getUserMessage() {
        return getMessage();
    }

    private static String formatUserMessage(int statusCode, String providerMessage) {
        if (statusCode == 403) {
            return "Email delivery restricted: Email provider is in testing mode and only permits sending to verified addresses.";
        }
        return "Failed to send verification email. Please check your email address and try again.";
    }
}
