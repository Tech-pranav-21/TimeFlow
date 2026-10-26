package com.timeflow.ratelimit;

import java.time.Duration;
import java.time.Instant;

/** A manually advanced clock so window-expiry behaviour can be tested without sleeping. */
public class TestClock {

    private volatile Instant now = Instant.parse("2026-01-01T00:00:00Z");

    public Instant now() {
        return now;
    }

    public void advance(Duration d) {
        now = now.plus(d);
    }
}
