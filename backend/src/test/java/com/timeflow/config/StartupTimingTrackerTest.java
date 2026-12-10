package com.timeflow.config;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.DefaultBootstrapContext;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationInitializer;
import org.springframework.boot.context.event.ApplicationContextInitializedEvent;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.context.event.ApplicationPreparedEvent;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.boot.context.event.ApplicationStartingEvent;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StartupTimingTrackerTest {

    @Test
    void recordsMonotonicMilestonesAndComputesPhaseDeltas() {
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        StartupTimingTracker tracker = new StartupTimingTracker(clock::get, clock.get(), 420L);

        clock.addAndGet(5_000_000L); // +5 ms dotenv
        tracker.markDotenvCompleted();

        SpringApplication app = new SpringApplication(Object.class);
        String[] args = new String[0];
        DefaultBootstrapContext bootstrap = new DefaultBootstrapContext();

        clock.addAndGet(10_000_000L); // +10 ms
        tracker.onApplicationEvent(new ApplicationStartingEvent(bootstrap, app, args));

        clock.addAndGet(50_000_000L); // +50 ms
        tracker.onApplicationEvent(new ApplicationEnvironmentPreparedEvent(bootstrap, app, args, new StandardEnvironment()));

        GenericApplicationContext ctx = new GenericApplicationContext();
        ctx.refresh();
        clock.addAndGet(20_000_000L); // +20 ms
        tracker.onApplicationEvent(new ApplicationContextInitializedEvent(app, args, ctx));

        clock.addAndGet(30_000_000L); // +30 ms
        tracker.onApplicationEvent(new ApplicationPreparedEvent(app, args, ctx));

        ServletWebServerInitializedEvent webServerEvent = mock(ServletWebServerInitializedEvent.class);
        when(webServerEvent.getApplicationContext()).thenReturn(mock(ServletWebServerApplicationContext.class));
        clock.addAndGet(400_000_000L); // +400 ms
        tracker.onApplicationEvent(webServerEvent);

        clock.addAndGet(15_000_000L); // +15 ms
        tracker.onApplicationEvent(new ApplicationStartedEvent(app, args, ctx, Duration.ofMillis(515)));

        clock.addAndGet(10_000_000L); // +10 ms
        tracker.onApplicationEvent(new ApplicationReadyEvent(app, args, ctx, Duration.ofMillis(525)));

        StartupTimingTracker.Snapshot snap = tracker.snapshot();
        assertEquals(420L, snap.jvmUptimeAtMainMs());
        assertEquals(5L, snap.dotenvMs());
        assertEquals(50L, snap.startingToEnvPreparedMs());
        assertEquals(20L, snap.envPreparedToCtxInitializedMs());
        assertEquals(30L, snap.ctxInitializedToCtxPreparedMs());
        assertEquals(400L, snap.ctxPreparedToWebServerMs());
        assertEquals(15L, snap.webServerToStartedMs());
        assertEquals(10L, snap.startedToReadyMs());
        assertEquals(525L, snap.totalSpringStartupMs());
        assertEquals(540L, snap.totalMainToReadyMs());
    }

    @Test
    void postProcessorRecordsTrackedBeansAndNoOpsWhenTrackerAbsent() {
        AtomicLong clock = new AtomicLong(10_000_000L);
        StartupTimingTracker tracker = new StartupTimingTracker(clock::get, clock.get(), 100L);

        @SuppressWarnings("unchecked")
        ObjectProvider<StartupTimingTracker> presentProvider = mock(ObjectProvider.class);
        when(presentProvider.getIfAvailable()).thenReturn(tracker);

        StartupBeanTimingPostProcessor postProcessor = new StartupBeanTimingPostProcessor(presentProvider, clock::get);

        HikariDataSource ds = mock(HikariDataSource.class);
        postProcessor.postProcessBeforeInitialization(ds, "dataSource");
        clock.addAndGet(12_000_000L);
        postProcessor.postProcessAfterInitialization(ds, "dataSource");

        FlywayMigrationInitializer flyway = mock(FlywayMigrationInitializer.class);
        postProcessor.postProcessBeforeInitialization(flyway, "flywayInitializer");
        clock.addAndGet(8_500_000_000L);
        postProcessor.postProcessAfterInitialization(flyway, "flywayInitializer");

        LocalContainerEntityManagerFactoryBean emf = mock(LocalContainerEntityManagerFactoryBean.class);
        postProcessor.postProcessBeforeInitialization(emf, "entityManagerFactory");
        clock.addAndGet(1_200_000_000L);
        postProcessor.postProcessAfterInitialization(emf, "entityManagerFactory");

        TomcatServletWebServerFactory tomcat = mock(TomcatServletWebServerFactory.class);
        postProcessor.postProcessBeforeInitialization(tomcat, "tomcatServletWebServerFactory");
        clock.addAndGet(45_000_000L);
        postProcessor.postProcessAfterInitialization(tomcat, "tomcatServletWebServerFactory");

        StartupTimingTracker.Snapshot snap = tracker.snapshot();
        assertEquals(12L, snap.hikariBeanInitMs());
        assertEquals(8_500L, snap.flywayMigrateMs());
        assertEquals(1_200L, snap.hibernateEmfInitMs());
        assertEquals(45L, snap.tomcatFactoryInitMs());

        // Safe no-op when tracker is absent (e.g. @WebMvcTest slice)
        @SuppressWarnings("unchecked")
        ObjectProvider<StartupTimingTracker> absentProvider = mock(ObjectProvider.class);
        when(absentProvider.getIfAvailable()).thenReturn(null);
        StartupBeanTimingPostProcessor noop = new StartupBeanTimingPostProcessor(absentProvider, clock::get);
        assertSame(ds, noop.postProcessBeforeInitialization(ds, "dataSource"));
        assertSame(ds, noop.postProcessAfterInitialization(ds, "dataSource"));
    }
}
