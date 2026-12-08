package com.timeflow.timetable;

import com.timeflow.config.SchedulerConfig;
import com.timeflow.entity.AppUser;
import com.timeflow.notification.SchedulerLeaseService;
import com.timeflow.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Periodically reconciles overdue Daily Schedule occurrences in the background
 * so started personal activities finalize as Done and unstarted ones finalize
 * as Not Done even when no client is open.
 */
@Service
public class ScheduleReconciliationScheduler {
    private static final Logger log = LoggerFactory.getLogger(ScheduleReconciliationScheduler.class);
    static final String RECONCILIATION_JOB = "schedule-execution-reconciliation";

    private final UserRepository userRepo;
    private final ScheduleExecutionService scheduleExecutionService;
    private final SchedulerLeaseService leaseService;
    private final TaskScheduler startupCatchupScheduler;
    private final long startupCatchupDelayMs;
    private final AtomicBoolean inProgress = new AtomicBoolean(false);
    private final AtomicBoolean startupCatchupScheduled = new AtomicBoolean(false);

    public record ReconciliationSummary(
            int usersProcessed,
            int usersFailed,
            int entriesUpdated
    ) {}

    public ScheduleReconciliationScheduler(
            UserRepository userRepo,
            ScheduleExecutionService scheduleExecutionService,
            SchedulerLeaseService leaseService) {
        this(userRepo, scheduleExecutionService, leaseService, null, 0L);
    }

    @Autowired
    public ScheduleReconciliationScheduler(
            UserRepository userRepo,
            ScheduleExecutionService scheduleExecutionService,
            SchedulerLeaseService leaseService,
            @Qualifier(SchedulerConfig.STARTUP_CATCHUP_SCHEDULER) TaskScheduler startupCatchupScheduler,
            @Value("${app.scheduler.startup-catchup-delay-ms:5000}") long startupCatchupDelayMs) {
        this.userRepo = userRepo;
        this.scheduleExecutionService = scheduleExecutionService;
        this.leaseService = leaseService;
        this.startupCatchupScheduler = startupCatchupScheduler;
        this.startupCatchupDelayMs = Math.max(0L, startupCatchupDelayMs);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationWakeup() {
        if (!startupCatchupScheduled.compareAndSet(false, true)) {
            log.debug("Startup schedule catch-up reconciliation already scheduled; skipping duplicate event.");
            return;
        }
        if (startupCatchupScheduler != null) {
            Instant runAt = Instant.now().plusMillis(startupCatchupDelayMs);
            log.info("Backend wake-up detected: scheduling background schedule catch-up reconciliation in {} ms.", startupCatchupDelayMs);
            startupCatchupScheduler.schedule(() -> reconcileAllUsers(Instant.now()), runAt);
        } else {
            log.info("Backend wake-up detected: initiating schedule execution catch-up reconciliation.");
            reconcileAllUsers(Instant.now());
        }
    }

    @Scheduled(
            initialDelayString = "${app.schedule.reconcile.initial-delay-ms:60000}",
            fixedDelayString = "${app.schedule.reconcile.rate-ms:60000}"
    )
    public void scheduledReconciliation() {
        reconcileAllUsers(Instant.now());
    }

    /**
     * Reconciles overdue schedule occurrences for all active, unblocked users.
     * Each user runs in its own {@link ScheduleExecutionService#reconcileUserSchedule}
     * transaction so one user's failure never rolls back or blocks others.
     */
    public ReconciliationSummary reconcileAllUsers(Instant now) {
        if (!inProgress.compareAndSet(false, true)) {
            log.debug("Schedule reconciliation already running in this instance; skipping overlapping run.");
            return new ReconciliationSummary(0, 0, 0);
        }

        Optional<SchedulerLeaseService.Lease> lease = Optional.empty();
        int usersProcessed = 0;
        int usersFailed = 0;
        int entriesUpdated = 0;

        try {
            lease = leaseService.claim(RECONCILIATION_JOB);
            if (lease.isEmpty()) {
                log.debug("Schedule reconciliation is leased by another application instance.");
                return new ReconciliationSummary(0, 0, 0);
            }

            List<AppUser> activeUsers = userRepo.findByDisabledFalse();
            for (AppUser user : activeUsers) {
                if (!leaseService.renew(lease.get())) {
                    log.warn("Schedule reconciliation lease was reclaimed; stopping stale worker.");
                    break;
                }
                if (user.isBlocked(now)) {
                    continue;
                }
                try {
                    int updated = scheduleExecutionService.reconcileUserSchedule(user, now);
                    entriesUpdated += updated;
                    usersProcessed++;
                } catch (Exception ex) {
                    usersFailed++;
                    log.warn("Schedule reconciliation failed for userId={}: {}", user.id, ex.getMessage());
                }
            }
        } catch (Exception ex) {
            log.error("Error during background schedule reconciliation: {}", ex.getMessage());
        } finally {
            lease.ifPresent(l -> {
                try {
                    leaseService.complete(l);
                } catch (Exception ex) {
                    log.warn("Failed to release schedule reconciliation lease: {}", ex.getMessage());
                }
            });
            inProgress.set(false);
        }

        return new ReconciliationSummary(usersProcessed, usersFailed, entriesUpdated);
    }
}
