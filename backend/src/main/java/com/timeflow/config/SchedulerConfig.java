package com.timeflow.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Configures two isolated, bounded schedulers:
 * <ul>
 *   <li>{@link #STARTUP_CATCHUP_SCHEDULER} for deferred {@code ApplicationReadyEvent} catch-up
 *       scans so startup readiness and initial HTTP requests are not blocked.</li>
 *   <li>{@link #PERIODIC_TASK_SCHEDULER} (wired via {@link SchedulingConfigurer}) for periodic
 *       {@code @Scheduled} jobs so they cannot be starved by long-running catch-up work.</li>
 * </ul>
 */
@Configuration
public class SchedulerConfig implements SchedulingConfigurer {

    public static final String STARTUP_CATCHUP_SCHEDULER = "startupCatchupScheduler";
    public static final String PERIODIC_TASK_SCHEDULER = "taskScheduler";

    private final int periodicPoolSize;

    public SchedulerConfig(@Value("${spring.task.scheduling.pool.size:2}") int periodicPoolSize) {
        this.periodicPoolSize = Math.max(1, periodicPoolSize);
    }

    @Bean(name = STARTUP_CATCHUP_SCHEDULER)
    public TaskScheduler startupCatchupScheduler() {
        return createBoundedScheduler(2, "timeflow-catchup-");
    }

    @Bean(name = PERIODIC_TASK_SCHEDULER)
    public ThreadPoolTaskScheduler periodicTaskScheduler() {
        return createBoundedScheduler(periodicPoolSize, "timeflow-scheduled-");
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        taskRegistrar.setTaskScheduler(periodicTaskScheduler());
    }

    private ThreadPoolTaskScheduler createBoundedScheduler(int poolSize, String threadNamePrefix) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(poolSize);
        scheduler.setThreadNamePrefix(threadNamePrefix);
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(10);
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.initialize();
        return scheduler;
    }
}
