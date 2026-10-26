package com.timeflow.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.timeflow.controller.AdminDashboardController;
import com.timeflow.controller.AdminSystemHealthController;
import com.timeflow.controller.HealthController;
import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.aop.Pointcut;
import org.springframework.aop.PointcutAdvisor;
import org.springframework.aop.support.AopUtils;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * TIMEFLOW-FIX-30 Stage 9: the System Health endpoint must run WITHOUT a database transaction.
 *
 * <p>{@link ControllerTransactionsConfig} wraps every {@code @RestController} method in a transaction. A transaction
 * needs a pooled database connection before the handler body runs, so a health endpoint wrapped like that would wait
 * out the pool's connection timeout and answer 500 exactly when the database is down - the one moment it must work.
 * {@link AdminSystemHealthController} is therefore a plain {@code @Controller} with {@code @ResponseBody}, which this
 * advisor's pointcut does not match.
 *
 * <p>This test uses the real advisor and Spring AOP's own matching - no Spring context - and fails if anyone turns
 * the controller back into a {@code @RestController} (or widens the pointcut). The first two assertions keep the test
 * honest: they show the pointcut <em>does</em> wrap ordinary REST controllers, so "not matched" is meaningful.
 */
class SystemHealthTransactionIsolationTest {

    private static Pointcut controllerTransactionPointcut() {
        // A manager that fails on any use: building the advisor must not need one, and nothing here may call it.
        PlatformTransactionManager unusable = (PlatformTransactionManager) Proxy.newProxyInstance(
                SystemHealthTransactionIsolationTest.class.getClassLoader(),
                new Class<?>[] {PlatformTransactionManager.class},
                (proxy, method, args) -> {
                    throw new AssertionError("the transaction manager must not be used: " + method.getName());
                });
        Advisor advisor = new ControllerTransactionsConfig().controllerTransactions(unusable);
        PointcutAdvisor pointcutAdvisor = assertInstanceOf(PointcutAdvisor.class, advisor);
        return pointcutAdvisor.getPointcut();
    }

    @Test
    void theAdvisorWrapsOrdinaryRestControllers() {
        Pointcut pointcut = controllerTransactionPointcut();

        assertTrue(AopUtils.canApply(pointcut, AdminDashboardController.class), "sanity: admin REST controllers are wrapped");
        assertTrue(AopUtils.canApply(pointcut, HealthController.class), "sanity: this is what would happen to a RestController health endpoint");
    }

    @Test
    void theSystemHealthControllerIsNotWrappedInATransaction() {
        Pointcut pointcut = controllerTransactionPointcut();

        assertFalse(AopUtils.canApply(pointcut, AdminSystemHealthController.class),
                "AdminSystemHealthController must stay a @Controller + @ResponseBody: a transaction would need the database before the health check could report it is down");
    }
}
