package com.timeflow.demo;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * TIMEFLOW-FIX-30 Stage 3: periodic sweep so an expired demo session's data is removed even if
 * that visitor never makes another request after it lapses (see {@link
 * DemoSessionCleanupService} for why this cannot rely on the next request alone). Requires
 * {@code @EnableScheduling} on {@code TimeFlowApplication} - no new dependency, {@code
 * spring-boot-starter-web} already brings in {@code spring-context}'s scheduling support.
 */
@Component
public class DemoSessionCleanupScheduler {

    /** Every 5 minutes. Public (Stage 10) only so Admin Settings can show it, read-only, without a second copy of the number. */
    public static final long FIXED_RATE_MILLIS = 5 * 60 * 1000;

    private final DemoSessionCleanupService cleanup;

    public DemoSessionCleanupScheduler(DemoSessionCleanupService cleanup) {
        this.cleanup = cleanup;
    }

    @Scheduled(
            initialDelayString = "${app.demo.cleanup.initial-delay-ms:60000}",
            fixedRate = FIXED_RATE_MILLIS
    )
    public void sweep() {
        cleanup.cleanupExpiredDemoSessions(Instant.now());
    }
}
