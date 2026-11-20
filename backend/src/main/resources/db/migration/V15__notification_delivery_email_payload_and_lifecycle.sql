-- V15: Notification Delivery Email Payload and Lifecycle Support

ALTER TABLE notification_deliveries
    ADD COLUMN recipient_email VARCHAR(255),
    ADD COLUMN subject VARCHAR(255),
    ADD COLUMN body_text TEXT,
    ADD COLUMN body_html TEXT,
    ADD COLUMN provider_message_id VARCHAR(128),
    ADD COLUMN claimed_at TIMESTAMPTZ;

CREATE INDEX idx_deliveries_pending ON notification_deliveries(channel, status, next_retry_at);
CREATE INDEX idx_deliveries_claimed ON notification_deliveries(channel, status, claimed_at);
