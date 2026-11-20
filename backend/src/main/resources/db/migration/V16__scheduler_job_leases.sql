-- V16: cross-instance scheduler leases. One row per named recurring job.
CREATE TABLE scheduler_job_leases (
    job_name VARCHAR(128) PRIMARY KEY,
    lease_token UUID NOT NULL,
    locked_until TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
