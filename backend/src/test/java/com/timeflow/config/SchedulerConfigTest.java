package com.timeflow.config;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SchedulerConfigTest {

    @Test
    void separatesCatchupAndPeriodicSchedulersAndPreventsStarvation() throws Exception {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(SchedulerConfig.class, TestScheduledJobsConfig.class);
            ctx.refresh();

            ThreadPoolTaskScheduler catchup = ctx.getBean(SchedulerConfig.STARTUP_CATCHUP_SCHEDULER, ThreadPoolTaskScheduler.class);
            ThreadPoolTaskScheduler periodic = ctx.getBean(SchedulerConfig.PERIODIC_TASK_SCHEDULER, ThreadPoolTaskScheduler.class);
            assertNotSame(catchup, periodic);
            assertEquals(2, catchup.getScheduledThreadPoolExecutor().getCorePoolSize());
            assertEquals(2, periodic.getScheduledThreadPoolExecutor().getCorePoolSize());

            // Saturate all 2 threads of startupCatchupScheduler with blocked catch-up tasks
            CountDownLatch catchupBlocked = new CountDownLatch(2);
            CountDownLatch releaseCatchup = new CountDownLatch(1);
            AtomicReference<String> catchupThread = new AtomicReference<>();

            for (int i = 0; i < 2; i++) {
                catchup.schedule(() -> {
                    catchupThread.compareAndSet(null, Thread.currentThread().getName());
                    catchupBlocked.countDown();
                    try {
                        releaseCatchup.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }, Instant.now());
            }

            assertTrue(catchupBlocked.await(5, TimeUnit.SECONDS));
            assertNotNull(catchupThread.get());
            assertTrue(catchupThread.get().startsWith("timeflow-catchup-"));

            // Even with catch-up pool 100% saturated, @Scheduled job runs on its own pool without starvation
            TestScheduledJobsConfig jobs = ctx.getBean(TestScheduledJobsConfig.class);
            assertTrue(jobs.periodicRan.await(5, TimeUnit.SECONDS));
            assertNotNull(jobs.periodicThread.get());
            assertTrue(jobs.periodicThread.get().startsWith("timeflow-scheduled-"));

            releaseCatchup.countDown();
        }
    }

    @Test
    void gracefulShutdownTerminatesBothSchedulers() {
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        ctx.register(SchedulerConfig.class);
        ctx.refresh();

        ThreadPoolTaskScheduler catchup = ctx.getBean(SchedulerConfig.STARTUP_CATCHUP_SCHEDULER, ThreadPoolTaskScheduler.class);
        ThreadPoolTaskScheduler periodic = ctx.getBean(SchedulerConfig.PERIODIC_TASK_SCHEDULER, ThreadPoolTaskScheduler.class);

        assertFalse(catchup.getScheduledThreadPoolExecutor().isShutdown());
        assertFalse(periodic.getScheduledThreadPoolExecutor().isShutdown());

        ctx.close();

        assertTrue(catchup.getScheduledThreadPoolExecutor().isShutdown());
        assertTrue(periodic.getScheduledThreadPoolExecutor().isShutdown());
    }

    @Configuration
    @EnableScheduling
    static class TestScheduledJobsConfig {
        final CountDownLatch periodicRan = new CountDownLatch(1);
        final AtomicReference<String> periodicThread = new AtomicReference<>();

        @Scheduled(fixedDelay = 50)
        void tick() {
            periodicThread.compareAndSet(null, Thread.currentThread().getName());
            periodicRan.countDown();
        }
    }
}
