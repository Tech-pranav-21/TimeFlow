package com.timeflow.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationInitializer;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Measures initialization duration of key infrastructure beans (Tomcat factory, HikariDataSource,
 * Flyway migration initializer, and Hibernate EntityManagerFactory) and reports them to
 * {@link StartupTimingTracker} when present. Safe no-op in sliced tests where the tracker is absent.
 */
@Component
public class StartupBeanTimingPostProcessor implements BeanPostProcessor {

    private final ObjectProvider<StartupTimingTracker> trackerProvider;
    private final LongSupplier nanoClock;
    private final Map<String, Long> startTimes = new ConcurrentHashMap<>();

    @Autowired
    public StartupBeanTimingPostProcessor(ObjectProvider<StartupTimingTracker> trackerProvider) {
        this(trackerProvider, System::nanoTime);
    }

    StartupBeanTimingPostProcessor(ObjectProvider<StartupTimingTracker> trackerProvider, LongSupplier nanoClock) {
        this.trackerProvider = trackerProvider;
        this.nanoClock = nanoClock;
    }

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) throws BeansException {
        if (trackerProvider.getIfAvailable() != null && isTrackedBean(bean)) {
            startTimes.put(key(beanName, bean), nanoClock.getAsLong());
        }
        return bean;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        StartupTimingTracker tracker = trackerProvider.getIfAvailable();
        if (tracker == null || !isTrackedBean(bean)) {
            return bean;
        }
        Long startedAt = startTimes.remove(key(beanName, bean));
        if (startedAt == null) {
            return bean;
        }
        long elapsed = Math.max(0L, nanoClock.getAsLong() - startedAt);
        if (bean instanceof HikariDataSource) {
            tracker.recordHikariBeanInit(elapsed);
        } else if (bean instanceof FlywayMigrationInitializer) {
            tracker.recordFlywayMigrate(elapsed);
        } else if (bean instanceof LocalContainerEntityManagerFactoryBean) {
            tracker.recordHibernateEmfInit(elapsed);
        } else if (bean instanceof TomcatServletWebServerFactory) {
            tracker.recordTomcatFactoryInit(elapsed);
        }
        return bean;
    }

    private static boolean isTrackedBean(Object bean) {
        return bean instanceof HikariDataSource
                || bean instanceof FlywayMigrationInitializer
                || bean instanceof LocalContainerEntityManagerFactoryBean
                || bean instanceof TomcatServletWebServerFactory;
    }

    private static String key(String beanName, Object bean) {
        return beanName + "#" + System.identityHashCode(bean);
    }
}
