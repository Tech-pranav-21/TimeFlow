package com.timeflow.config;

import com.timeflow.admin.HikariPoolMetricsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationContextInitializedEvent;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.context.event.ApplicationPreparedEvent;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.boot.context.event.ApplicationStartingEvent;
import org.springframework.boot.web.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Lightweight, monotonic ({@link System#nanoTime()}) startup milestone tracker for diagnosing
 * production cold-start and Spring Boot initialization bottlenecks without logging secrets,
 * credentials, connection strings, or personal data.
 */
public class StartupTimingTracker implements ApplicationListener<ApplicationEvent> {

    private static final Logger log = LoggerFactory.getLogger(StartupTimingTracker.class);

    private final LongSupplier nanoClock;
    private final long mainStartNanos;
    private final long jvmUptimeAtMainMs;
    private final AtomicLong dotenvCompletedNanos = new AtomicLong(-1L);

    private final AtomicLong startingNanos = new AtomicLong(-1L);
    private final AtomicLong environmentPreparedNanos = new AtomicLong(-1L);
    private final AtomicLong contextInitializedNanos = new AtomicLong(-1L);
    private final AtomicLong contextPreparedNanos = new AtomicLong(-1L);
    private final AtomicLong webServerInitializedNanos = new AtomicLong(-1L);
    private final AtomicLong startedNanos = new AtomicLong(-1L);
    private final AtomicLong readyNanos = new AtomicLong(-1L);

    private final AtomicLong hikariBeanInitNanos = new AtomicLong(-1L);
    private final AtomicLong flywayMigrateNanos = new AtomicLong(-1L);
    private final AtomicLong hibernateEmfInitNanos = new AtomicLong(-1L);
    private final AtomicLong tomcatFactoryInitNanos = new AtomicLong(-1L);

    private final AtomicBoolean summaryLogged = new AtomicBoolean(false);

    public StartupTimingTracker(long mainStartNanos, long jvmUptimeAtMainMs) {
        this(System::nanoTime, mainStartNanos, jvmUptimeAtMainMs);
    }

    StartupTimingTracker(LongSupplier nanoClock, long mainStartNanos, long jvmUptimeAtMainMs) {
        this.nanoClock = nanoClock;
        this.mainStartNanos = mainStartNanos;
        this.jvmUptimeAtMainMs = Math.max(0L, jvmUptimeAtMainMs);
    }

    public void markDotenvCompleted() {
        dotenvCompletedNanos.compareAndSet(-1L, nanoClock.getAsLong());
    }

    public void recordHikariBeanInit(long durationNanos) {
        hikariBeanInitNanos.compareAndSet(-1L, Math.max(0L, durationNanos));
    }

    public void recordFlywayMigrate(long durationNanos) {
        flywayMigrateNanos.compareAndSet(-1L, Math.max(0L, durationNanos));
    }

    public void recordHibernateEmfInit(long durationNanos) {
        hibernateEmfInitNanos.compareAndSet(-1L, Math.max(0L, durationNanos));
    }

    public void recordTomcatFactoryInit(long durationNanos) {
        tomcatFactoryInitNanos.compareAndSet(-1L, Math.max(0L, durationNanos));
    }

    @Override
    public void onApplicationEvent(ApplicationEvent event) {
        long now = nanoClock.getAsLong();
        if (event instanceof ApplicationStartingEvent) {
            startingNanos.compareAndSet(-1L, now);
        } else if (event instanceof ApplicationEnvironmentPreparedEvent) {
            environmentPreparedNanos.compareAndSet(-1L, now);
        } else if (event instanceof ApplicationContextInitializedEvent) {
            contextInitializedNanos.compareAndSet(-1L, now);
        } else if (event instanceof ApplicationPreparedEvent) {
            contextPreparedNanos.compareAndSet(-1L, now);
        } else if (event instanceof ServletWebServerInitializedEvent) {
            webServerInitializedNanos.compareAndSet(-1L, now);
        } else if (event instanceof ApplicationStartedEvent) {
            startedNanos.compareAndSet(-1L, now);
        } else if (event instanceof ApplicationReadyEvent readyEvent) {
            readyNanos.compareAndSet(-1L, now);
            logSummaryOnce(readyEvent.getApplicationContext());
        }
    }

    public record Snapshot(
            long jvmUptimeAtMainMs,
            long dotenvMs,
            long startingToEnvPreparedMs,
            long envPreparedToCtxInitializedMs,
            long ctxInitializedToCtxPreparedMs,
            long ctxPreparedToWebServerMs,
            long webServerToStartedMs,
            long startedToReadyMs,
            long totalSpringStartupMs,
            long totalMainToReadyMs,
            long hikariBeanInitMs,
            long flywayMigrateMs,
            long hibernateEmfInitMs,
            long tomcatFactoryInitMs
    ) {}

    public Snapshot snapshot() {
        return new Snapshot(
                jvmUptimeAtMainMs,
                deltaMs(mainStartNanos, dotenvCompletedNanos.get()),
                deltaMs(startingNanos.get(), environmentPreparedNanos.get()),
                deltaMs(environmentPreparedNanos.get(), contextInitializedNanos.get()),
                deltaMs(contextInitializedNanos.get(), contextPreparedNanos.get()),
                deltaMs(contextPreparedNanos.get(), webServerInitializedNanos.get()),
                deltaMs(webServerInitializedNanos.get(), startedNanos.get()),
                deltaMs(startedNanos.get(), readyNanos.get()),
                deltaMs(startingNanos.get(), readyNanos.get()),
                deltaMs(mainStartNanos, readyNanos.get()),
                nanosToMs(hikariBeanInitNanos.get()),
                nanosToMs(flywayMigrateNanos.get()),
                nanosToMs(hibernateEmfInitNanos.get()),
                nanosToMs(tomcatFactoryInitNanos.get())
        );
    }

    private void logSummaryOnce(ApplicationContext context) {
        if (!summaryLogged.compareAndSet(false, true)) {
            return;
        }
        Snapshot s = snapshot();
        String hikariConnSummary = formatHikariConnectionSummary(context);

        log.info(
                "Startup timing summary (ms): jvmPreMain={} dotenv={} "
                        + "phases=[starting->env={}, env->ctxInit={}, ctxInit->ctxPrep={}, ctxPrep->tomcat={}, tomcat->started={}, started->ready={}] "
                        + "totals=[springStartup={}, mainToReady={}] "
                        + "components(overlapping_within_ctxPrep->tomcat)=[tomcatFactoryInit={}, hikariBeanInit={}, hikariConnections={}, flywayMigrate_inclLazyPoolInit={}, hibernateEmfInit_inclValidation={}]",
                s.jvmUptimeAtMainMs(),
                formatMs(s.dotenvMs()),
                formatMs(s.startingToEnvPreparedMs()),
                formatMs(s.envPreparedToCtxInitializedMs()),
                formatMs(s.ctxInitializedToCtxPreparedMs()),
                formatMs(s.ctxPreparedToWebServerMs()),
                formatMs(s.webServerToStartedMs()),
                formatMs(s.startedToReadyMs()),
                formatMs(s.totalSpringStartupMs()),
                formatMs(s.totalMainToReadyMs()),
                formatMs(s.tomcatFactoryInitMs()),
                formatMs(s.hikariBeanInitMs()),
                hikariConnSummary,
                formatMs(s.flywayMigrateMs()),
                formatMs(s.hibernateEmfInitMs())
        );
    }

    private static String formatHikariConnectionSummary(ApplicationContext context) {
        if (context == null || (context instanceof ConfigurableApplicationContext cac && !cac.isActive())) {
            return "n/a";
        }
        HikariPoolMetricsService metrics = context.getBeanProvider(HikariPoolMetricsService.class).getIfAvailable();
        if (metrics == null) {
            return "n/a";
        }
        Object creationObj = metrics.snapshot().get("creationTimeMs");
        if (!(creationObj instanceof Map<?, ?> creationMap)) {
            return "n/a";
        }
        return "count=" + creationMap.get("count")
                + ",maxMs=" + creationMap.get("maxMs")
                + ",totalMs=" + creationMap.get("totalMs");
    }

    private static long deltaMs(long startNanos, long endNanos) {
        if (startNanos < 0 || endNanos < 0) {
            return -1L;
        }
        return Math.max(0L, (endNanos - startNanos) / 1_000_000L);
    }

    private static long nanosToMs(long durationNanos) {
        if (durationNanos < 0) {
            return -1L;
        }
        return durationNanos / 1_000_000L;
    }

    private static String formatMs(long ms) {
        return ms < 0 ? "n/a" : Long.toString(ms);
    }
}
