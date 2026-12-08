package com.timeflow.admin;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import com.zaxxer.hikari.metrics.IMetricsTracker;
import com.zaxxer.hikari.metrics.MetricsTrackerFactory;
import com.zaxxer.hikari.metrics.PoolStats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;

/**
 * Lightweight, zero-dependency HikariCP metrics collector using Hikari's native
 * {@link MetricsTrackerFactory} and {@link HikariPoolMXBean}.
 *
 * <p>Attaches to Spring Boot's auto-configured {@link HikariDataSource} via {@link BeanPostProcessor}
 * without replacing {@code DataSourceAutoConfiguration}, executes zero database queries, and never
 * exposes connection strings, credentials, or environment variables.
 */
@Service
public class HikariPoolMetricsService implements MetricsTrackerFactory, BeanPostProcessor {

    private static final Logger log = LoggerFactory.getLogger(HikariPoolMetricsService.class);

    private final AtomicReference<HikariDataSource> dataSourceRef = new AtomicReference<>();
    private final AtomicReference<PoolStats> poolStatsRef = new AtomicReference<>();

    private final TimingAccumulator acquisitionNanos = new TimingAccumulator();
    private final TimingAccumulator usageMillis = new TimingAccumulator();
    private final TimingAccumulator creationMillis = new TimingAccumulator();
    private final LongAdder timeoutCount = new LongAdder();

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) throws BeansException {
        if (bean instanceof HikariDataSource ds) {
            dataSourceRef.compareAndSet(null, ds);
            if (!ds.isRunning() && ds.getMetricsTrackerFactory() == null) {
                ds.setMetricsTrackerFactory(this);
            }
        }
        return bean;
    }

    @Override
    public IMetricsTracker create(String poolName, PoolStats poolStats) {
        poolStatsRef.set(poolStats);
        return new IMetricsTracker() {
            @Override
            public void recordConnectionCreatedMillis(long connectionCreatedMillis) {
                creationMillis.record(connectionCreatedMillis);
            }

            @Override
            public void recordConnectionAcquiredNanos(long elapsedAcquiredNanos) {
                acquisitionNanos.record(elapsedAcquiredNanos);
            }

            @Override
            public void recordConnectionUsageMillis(long elapsedBorrowedMillis) {
                usageMillis.record(elapsedBorrowedMillis);
            }

            @Override
            public void recordConnectionTimeout() {
                timeoutCount.increment();
                log.warn("HikariCP connection acquisition timeout recorded (totalTimeouts={})", timeoutCount.sum());
            }
        };
    }

    /** Returns an in-memory snapshot of live pool counts and timing statistics (no DB queries). */
    public Map<String, Object> snapshot() {
        HikariDataSource ds = dataSourceRef.get();
        HikariPoolMXBean mxBean = ds != null ? ds.getHikariPoolMXBean() : null;
        PoolStats stats = poolStatsRef.get();

        int active = mxBean != null ? mxBean.getActiveConnections()
                : (stats != null ? stats.getActiveConnections() : 0);
        int idle = mxBean != null ? mxBean.getIdleConnections()
                : (stats != null ? stats.getIdleConnections() : 0);
        int pending = mxBean != null ? mxBean.getThreadsAwaitingConnection()
                : (stats != null ? stats.getPendingThreads() : 0);
        int total = mxBean != null ? mxBean.getTotalConnections()
                : (stats != null ? stats.getTotalConnections() : 0);
        int maxPoolSize = ds != null ? ds.getMaximumPoolSize()
                : (stats != null ? stats.getMaxConnections() : 0);
        int minIdle = ds != null ? ds.getMinimumIdle()
                : (stats != null ? stats.getMinConnections() : 0);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", ds != null || stats != null);
        out.put("activeConnections", active);
        out.put("idleConnections", idle);
        out.put("pendingThreads", pending);
        out.put("totalConnections", total);
        out.put("maximumPoolSize", maxPoolSize);
        out.put("minimumIdle", minIdle);
        out.put("connectionTimeoutCount", timeoutCount.sum());
        out.put("acquisitionTimeMs", acquisitionNanos.toMillisSummary(1_000_000.0));
        out.put("usageTimeMs", usageMillis.toMillisSummary(1.0));
        out.put("creationTimeMs", creationMillis.toMillisSummary(1.0));
        return out;
    }

    private static final class TimingAccumulator {
        private final LongAdder count = new LongAdder();
        private final LongAdder total = new LongAdder();
        private final AtomicLong max = new AtomicLong(0);

        void record(long value) {
            long clamped = Math.max(0L, value);
            count.increment();
            total.add(clamped);
            max.accumulateAndGet(clamped, Math::max);
        }

        Map<String, Object> toMillisSummary(double divisorToMillis) {
            long c = count.sum();
            long t = total.sum();
            long m = max.get();
            double avgMs = c == 0 ? 0.0 : round2((t / divisorToMillis) / c);
            double maxMs = round2(m / divisorToMillis);
            double totalMs = round2(t / divisorToMillis);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("count", c);
            summary.put("avgMs", avgMs);
            summary.put("maxMs", maxMs);
            summary.put("totalMs", totalMs);
            return summary;
        }

        private static double round2(double value) {
            return Math.round(value * 100.0) / 100.0;
        }
    }
}
