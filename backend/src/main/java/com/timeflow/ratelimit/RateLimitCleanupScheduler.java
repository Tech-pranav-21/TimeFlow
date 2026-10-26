package com.timeflow.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * TIMEFLOW-FIX-30 Stage 4: keeps {@code rate_limit_counters} small by deleting counters whose
 * window has ended. Purely housekeeping - an expired row is already ignored (and reset in place)
 * by {@link JdbcRateLimitStore#acquire}, so a missed or delayed sweep never changes a limit's
 * behaviour. Uses the {@code @EnableScheduling} that Stage 3 already enabled. Safe with several
 * backend instances: every instance may run it, and the DELETE is idempotent.
 */
@Component
public class RateLimitCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(RateLimitCleanupScheduler.class);

    private final RateLimitStore store;

    public RateLimitCleanupScheduler(RateLimitStore store) {
        this.store = store;
    }

    @Scheduled(fixedDelay = 10 * 60 * 1000, initialDelay = 60 * 1000)
    public void sweep() {
        try {
            int removed = store.purgeExpired();
            if (removed > 0) {
                log.debug("Removed {} expired rate-limit counter(s)", removed);
            }
        } catch (RuntimeException e) {
            log.warn("Rate-limit counter cleanup failed; will retry on the next run", e);
        }
    }
}
