package com.timeflow.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.timeflow.admin.AdminSystemHealth;
import com.timeflow.admin.SystemHealthService;
import com.timeflow.audit.AuditLogService;
import com.timeflow.audit.AuditLogStore;
import com.timeflow.controller.AdminAuthController;
import com.timeflow.controller.AdminDemoController;
import com.timeflow.controller.AdminSettingsController;
import com.timeflow.controller.AdminSystemHealthController;
import com.timeflow.controller.AdminUserController;
import com.timeflow.controller.AuthController;
import com.timeflow.controller.HealthController;
import com.timeflow.controller.ProfileController;
import com.timeflow.demo.DemoSessionCleanupService;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.Profile;
import com.timeflow.ratelimit.RateLimitBucket;
import com.timeflow.ratelimit.RateLimitPolicy;
import com.timeflow.ratelimit.RateLimitService;
import com.timeflow.repository.DesignatedHolidayDateRepository;
import com.timeflow.repository.UserRepository;
import com.timeflow.repository.WorkingDayRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import com.timeflow.settings.AdminSettings;
import com.timeflow.settings.AdminSettingsService;
import com.timeflow.settings.AdminSettingsSnapshot;
import jakarta.persistence.EntityManager;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.validation.BeanPropertyBindingResult;

/**
 * Verifies P1B transaction boundaries with real Spring AOP proxies and {@link TransactionSynchronizationManager}:
 * <ul>
 *   <li>No blanket {@code @RestController} transaction advisor is active.</li>
 *   <li>{@link HealthController}, {@link AdminSystemHealthController}, {@link AuthController}, and
 *       {@link AdminAuthController} run without a controller-level transaction.</li>
 *   <li>{@link AdminUserController#delete}, {@link AdminDemoController#terminate},
 *       {@link AdminSettingsController#update}, and {@code @Transactional} controllers retain
 *       explicit transactional boundaries and atomic rollback behavior.</li>
 * </ul>
 */
class SystemHealthTransactionIsolationTest {

    @Test
    void healthAndAuthControllersDoNotRunInsideBlanketControllerTransactions() throws Exception {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(TestTxConfig.class)) {
            TrackingTxManager txManager = ctx.getBean(TrackingTxManager.class);
            txManager.reset();

            // 1. HealthController.health() runs without any transaction
            HealthController health = ctx.getBean(HealthController.class);
            Method healthMethod = HealthController.class.getDeclaredMethod("health");
            healthMethod.setAccessible(true);
            Object healthResult = healthMethod.invoke(health);
            assertNotNull(healthResult);
            assertEquals(0, txManager.begins.get());

            // 2. AdminSystemHealthController retains non-transactional behavior
            AdminSystemHealthController adminHealth = ctx.getBean(AdminSystemHealthController.class);
            ResponseEntity<AdminSystemHealth> adminHealthResp = adminHealth.systemHealth();
            assertEquals(200, adminHealthResp.getStatusCode().value());
            assertEquals(0, txManager.begins.get());

            // 3. AuthController.login() runs BCrypt outside any controller-level transaction
            UserRepository users = ctx.getBean(UserRepository.class);
            PasswordEncoder encoder = ctx.getBean(PasswordEncoder.class);
            AppUser user = new AppUser("user@example.com", "user", "$2a$10$hash");
            user.id = UUID.randomUUID();
            when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase("user", "user")).thenReturn(Optional.of(user));
            AtomicBoolean txActiveDuringBcrypt = new AtomicBoolean(true);
            when(encoder.matches("secret", "$2a$10$hash")).thenAnswer(inv -> {
                txActiveDuringBcrypt.set(TransactionSynchronizationManager.isActualTransactionActive());
                return true;
            });

            AuthController auth = ctx.getBean(AuthController.class);
            Method userLogin = AuthController.class.getDeclaredMethod("login", AuthController.Login.class);
            userLogin.setAccessible(true);
            userLogin.invoke(auth, new AuthController.Login("user", "secret"));
            assertFalse(txActiveDuringBcrypt.get(), "BCrypt in AuthController.login must not run inside a controller transaction");
            assertEquals(0, txManager.begins.get());

            // 4. AdminAuthController.login() runs BCrypt outside any controller-level transaction
            txActiveDuringBcrypt.set(true);
            when(encoder.matches("adminpass", "$2a$10$adminhash")).thenAnswer(inv -> {
                txActiveDuringBcrypt.set(TransactionSynchronizationManager.isActualTransactionActive());
                return true;
            });
            AdminAuthController adminAuth = ctx.getBean(AdminAuthController.class);
            Class<?> loginClass = Class.forName("com.timeflow.controller.AdminAuthController$Login");
            var loginCtor = loginClass.getDeclaredConstructors()[0];
            loginCtor.setAccessible(true);
            Object loginReq = loginCtor.newInstance("admin@example.com", "adminpass");
            Method adminLogin = AdminAuthController.class.getDeclaredMethod(
                    "login", loginClass, org.springframework.validation.BindingResult.class);
            adminLogin.setAccessible(true);
            adminLogin.invoke(adminAuth, loginReq, new BeanPropertyBindingResult(loginReq, "login"));
            assertFalse(txActiveDuringBcrypt.get(), "BCrypt in AdminAuthController.login must not run inside a controller transaction");
            assertEquals(1, txManager.begins.get()); // 1 REQUIRES_NEW for AuditLogService.record(ADMIN_LOGIN_SUCCESS)
        }
    }

    @Test
    void adminUserDeletePreservesExplicitTransactionAndAtomicRollback() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(TestTxConfig.class)) {
            TrackingTxManager txManager = ctx.getBean(TrackingTxManager.class);
            UserRepository users = ctx.getBean(UserRepository.class);
            AuditLogStore auditStore = ctx.getBean(AuditLogStore.class);
            AdminUserController controller = ctx.getBean(AdminUserController.class);

            UUID id = UUID.randomUUID();
            AppUser target = new AppUser("target@example.com", "target", "hash");
            target.id = id;
            when(users.findById(id)).thenReturn(Optional.of(target));

            // Success: single outer transaction commits both audit.recordInCurrentTransaction and delete
            txManager.reset();
            Method deleteMethod = AdminUserController.class.getDeclaredMethod("delete", UUID.class);
            deleteMethod.setAccessible(true);
            assertDoesNotThrow(() -> deleteMethod.invoke(controller, id));
            assertEquals(1, txManager.begins.get());
            assertEquals(1, txManager.commits.get());
            assertEquals(0, txManager.rollbacks.get());
            verify(auditStore, atLeastOnce()).insert(any(), any());

            // Failure during delete: outer transaction rolls back (taking recordInCurrentTransaction with it),
            // then audit.record writes FAILURE in REQUIRES_NEW
            txManager.reset();
            doThrow(new RuntimeException("DB constraint failure")).when(users).flush();
            assertThrows(Exception.class, () -> deleteMethod.invoke(controller, id));
            assertEquals(2, txManager.begins.get()); // 1 outer REQUIRED + 1 FAILURE REQUIRES_NEW
            assertEquals(1, txManager.rollbacks.get());
            assertEquals(1, txManager.commits.get());
        } catch (NoSuchMethodException e) {
            fail(e);
        }
    }

    @Test
    void adminDemoTerminateAndSettingsUpdatePreserveExplicitTransactionsAndRollback() throws Exception {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(TestTxConfig.class)) {
            TrackingTxManager txManager = ctx.getBean(TrackingTxManager.class);
            UserRepository users = ctx.getBean(UserRepository.class);
            AuditLogStore auditStore = ctx.getBean(AuditLogStore.class);
            AdminDemoController demoController = ctx.getBean(AdminDemoController.class);
            AdminSettingsController settingsController = ctx.getBean(AdminSettingsController.class);

            // AdminDemoController.terminate
            UUID demoId = UUID.randomUUID();
            AppUser demo = new AppUser("demo@timeflow.demo", "demo", "hash");
            demo.id = demoId;
            demo.isDemo = true;
            when(users.findById(demoId)).thenReturn(Optional.of(demo));
            when(users.deleteDemoSessionById(demoId)).thenReturn(1);

            txManager.reset();
            Method terminateMethod = AdminDemoController.class.getDeclaredMethod("terminate", UUID.class);
            terminateMethod.setAccessible(true);
            terminateMethod.invoke(demoController, demoId);
            assertEquals(1, txManager.begins.get());
            assertEquals(1, txManager.commits.get());
            assertEquals(0, txManager.rollbacks.get());

            // If audit.recordInCurrentTransaction fails, terminate rolls back
            txManager.reset();
            doThrow(new RuntimeException("Audit write failed")).when(auditStore).insert(any(), any());
            assertThrows(Exception.class, () -> terminateMethod.invoke(demoController, demoId));
            assertEquals(1, txManager.rollbacks.get());
            assertEquals(0, txManager.commits.get());

            // AdminSettingsController.update
            reset(auditStore);
            AdminSettingsService settingsService = ctx.getBean(AdminSettingsService.class);
            AdminSettingsSnapshot snapshot = new AdminSettingsSnapshot(AdminSettings.defaults(), Instant.now());
            when(settingsService.update(any())).thenReturn(new AdminSettingsService.UpdateResult(
                    snapshot,
                    List.of(new AdminSettings.Change("demoMaxLifetimeMinutes", "120", "90"))
            ));

            txManager.reset();
            Method updateMethod = AdminSettingsController.class.getDeclaredMethod("update", Map.class);
            updateMethod.setAccessible(true);
            updateMethod.invoke(settingsController, Map.of("demoMaxLifetimeMinutes", 90));
            assertEquals(1, txManager.begins.get());
            assertEquals(1, txManager.commits.get());
            assertEquals(0, txManager.rollbacks.get());

            // If audit.recordInCurrentTransaction fails, settings update rolls back
            txManager.reset();
            doThrow(new RuntimeException("Audit write failed")).doNothing().when(auditStore).insert(any(), any());
            assertThrows(Exception.class, () -> updateMethod.invoke(settingsController, Map.of("demoMaxLifetimeMinutes", 90)));
            assertEquals(1, txManager.rollbacks.get());
        }
    }

    @Test
    void explicitlyTransactionalControllerMethodsStillRunInsideTransactions() throws Exception {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(TestTxConfig.class)) {
            TrackingTxManager txManager = ctx.getBean(TrackingTxManager.class);
            ProfileController profileController = ctx.getBean(ProfileController.class);
            EntityManager em = ctx.getBean(EntityManager.class);

            AppUser user = new AppUser("p@example.com", "prof", "hash");
            user.id = UUID.randomUUID();
            Profile profile = new Profile(user);
            when(em.find(AppUser.class, user.id)).thenReturn(user);
            when(em.find(Profile.class, user.id)).thenReturn(profile);

            txManager.reset();
            Method getProfile = ProfileController.class.getDeclaredMethod("getProfile", AppUser.class);
            getProfile.setAccessible(true);
            getProfile.invoke(profileController, user);

            assertEquals(1, txManager.begins.get());
            assertEquals(1, txManager.commits.get());
            assertEquals(0, txManager.rollbacks.get());
        }
    }

    @Configuration
    @EnableTransactionManagement
    static class TestTxConfig {
        @Bean
        TrackingTxManager transactionManager() {
            return new TrackingTxManager();
        }

        @Bean
        ControllerTransactionsConfig controllerTransactionsConfig() {
            return new ControllerTransactionsConfig();
        }

        @Bean
        UserRepository userRepository() {
            return mock(UserRepository.class);
        }

        @Bean
        PasswordEncoder passwordEncoder() {
            return mock(PasswordEncoder.class);
        }

        @Bean
        JwtService jwtService() {
            JwtService jwt = mock(JwtService.class);
            when(jwt.issue(any())).thenReturn("jwt-token");
            return jwt;
        }

        @Bean
        AdminJwtService adminJwtService() {
            AdminJwtService jwt = mock(AdminJwtService.class);
            when(jwt.issue()).thenReturn("admin-jwt-token");
            return jwt;
        }

        @Bean
        AuditLogStore auditLogStore() {
            return mock(AuditLogStore.class);
        }

        @Bean
        AuditLogService auditLogService(AuditLogStore store, PlatformTransactionManager txManager) {
            return new AuditLogService(store, txManager, "admin@example.com");
        }

        @Bean
        SystemHealthService systemHealthService() {
            SystemHealthService health = mock(SystemHealthService.class);
            when(health.check()).thenReturn(new AdminSystemHealth(
                    AdminSystemHealth.Status.UP, Instant.now().toString(), "1.0.0", 1L,
                    AdminSystemHealth.Component.up(), AdminSystemHealth.Component.up(1L)
            ));
            return health;
        }

        @Bean
        HealthController healthController() {
            return new HealthController();
        }

        @Bean
        AdminSystemHealthController adminSystemHealthController(SystemHealthService health) {
            return new AdminSystemHealthController(health);
        }

        @Bean
        AuthController authController(UserRepository users, PasswordEncoder encoder, JwtService jwt) {
            return new AuthController(users, encoder, jwt, false);
        }

        @Bean
        AdminAuthController adminAuthController(PasswordEncoder encoder, AdminJwtService jwt, AuditLogService audit) {
            return new AdminAuthController("admin@example.com", "$2a$10$adminhash", encoder, jwt, audit);
        }

        @Bean
        AdminUserController adminUserController(UserRepository users, AuditLogService audit) {
            return new AdminUserController(users, "admin@example.com", audit);
        }

        @Bean
        AdminDemoController adminDemoController(UserRepository users, AuditLogService audit) {
            return new AdminDemoController(users, mock(DemoSessionCleanupService.class), audit);
        }

        @Bean
        AdminSettingsService adminSettingsService() {
            return mock(AdminSettingsService.class);
        }

        @Bean
        RateLimitService rateLimitService() {
            RateLimitService rl = mock(RateLimitService.class);
            when(rl.policy(RateLimitBucket.DEMO_START)).thenReturn(new RateLimitPolicy(
                    10, Duration.ofMinutes(60), com.timeflow.ratelimit.RefundMode.ON_FAILURE, "demo"
            ));
            return rl;
        }

        @Bean
        AdminSettingsController adminSettingsController(AdminSettingsService settings, AuditLogService audit, RateLimitService rl) {
            return new AdminSettingsController(settings, audit, rl);
        }

        @Bean
        EntityManager entityManager() {
            return mock(EntityManager.class);
        }

        @Bean
        ProfileController profileController(EntityManager em) {
            return new ProfileController(em, mock(DesignatedHolidayDateRepository.class), mock(WorkingDayRepository.class), "Asia/Kolkata");
        }
    }

    static class TrackingTxManager extends AbstractPlatformTransactionManager {
        private static final class TxObject {
            boolean active;
        }

        private final ThreadLocal<Boolean> activeTx = ThreadLocal.withInitial(() -> false);
        final AtomicInteger begins = new AtomicInteger();
        final AtomicInteger commits = new AtomicInteger();
        final AtomicInteger rollbacks = new AtomicInteger();

        void reset() {
            begins.set(0);
            commits.set(0);
            rollbacks.set(0);
            activeTx.remove();
        }

        @Override
        protected Object doGetTransaction() {
            TxObject tx = new TxObject();
            tx.active = Boolean.TRUE.equals(activeTx.get());
            return tx;
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return ((TxObject) transaction).active;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            ((TxObject) transaction).active = true;
            activeTx.set(true);
            begins.incrementAndGet();
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            activeTx.set(false);
            commits.incrementAndGet();
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            activeTx.set(false);
            rollbacks.incrementAndGet();
        }

        @Override
        protected Object doSuspend(Object transaction) {
            boolean wasActive = Boolean.TRUE.equals(activeTx.get());
            activeTx.set(false);
            return wasActive;
        }

        @Override
        protected void doResume(Object transaction, Object suspendedResources) {
            activeTx.set(Boolean.TRUE.equals(suspendedResources));
        }
    }
}
