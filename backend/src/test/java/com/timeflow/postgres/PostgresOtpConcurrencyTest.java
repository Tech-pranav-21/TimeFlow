package com.timeflow.postgres;

import com.timeflow.email.EmailDeliveryException;
import com.timeflow.email.EmailService;
import com.timeflow.entity.OtpVerification;
import com.timeflow.repository.OtpVerificationRepository;
import com.timeflow.security.OtpService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-otp-concurrency-secret-0123456789-abcdefgh",
        "app.jwt.expiry-minutes=60"
})
class PostgresOtpConcurrencyTest {

    @Autowired
    private OtpService otpService;

    @Autowired
    private OtpVerificationRepository otpRepository;

    @MockBean
    private EmailService emailService;

    @BeforeAll
    static void wipeDatabase() throws Exception {
        PostgresTestDatabase.wipe();
    }

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::url);
        registry.add("spring.datasource.username", PostgresTestDatabase::username);
        registry.add("spring.datasource.password", PostgresTestDatabase::password);
    }

    @BeforeEach
    void cleanOtpTable() throws Exception {
        PostgresTestDatabase.exec("DELETE FROM otp_verifications");
        reset(emailService);
    }

    @Test
    void concurrentInitialRegistrationOtpRequests_createSingleActiveOtpAndSendOneEmailOutsideTx() throws Exception {
        String email = "concurrent-init@example.com";
        AtomicBoolean txActiveDuringEmail = new AtomicBoolean(true);
        when(emailService.sendRegistrationOtpEmail(anyString(), anyString(), anyString())).thenAnswer(inv -> {
            txActiveDuringEmail.set(TransactionSynchronizationManager.isActualTransactionActive());
            return EmailService.EmailSendResult.success("msg-1");
        });

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Throwable> f1 = pool.submit(() -> runInitialRequest(email, "10.0.1.1", ready, start));
            Future<Throwable> f2 = pool.submit(() -> runInitialRequest(email, "10.0.1.2", ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            Throwable t1 = f1.get(10, TimeUnit.SECONDS);
            Throwable t2 = f2.get(10, TimeUnit.SECONDS);

            int successes = (t1 == null ? 1 : 0) + (t2 == null ? 1 : 0);
            int cooldownRejections = (isCooldownError(t1) ? 1 : 0) + (isCooldownError(t2) ? 1 : 0);
            assertEquals(1, successes, "Exactly one initial registration OTP request must succeed");
            assertEquals(1, cooldownRejections, "Second concurrent request must be rejected by cooldown");
        }

        assertFalse(txActiveDuringEmail.get(), "Resend HTTP call must execute outside any DB transaction");
        verify(emailService, times(1)).sendRegistrationOtpEmail(eq(email), eq("alice"), anyString());
        List<OtpVerification> rows = otpRepository.findAllByEmailIgnoreCaseAndPurpose(email, OtpVerification.Purpose.REGISTRATION);
        assertEquals(1, rows.size(), "Exactly one active OTP row must exist in PostgreSQL");
    }

    @Test
    void concurrentResendOtpRequests_preserveCooldownAcrossRealPostgresTransactions() throws Exception {
        String email = "concurrent-resend@example.com";
        when(emailService.sendRegistrationOtpEmail(anyString(), anyString(), anyString()))
                .thenReturn(EmailService.EmailSendResult.success("msg-ok"));

        otpService.requestRegistrationOtp(email, "bob", "hash", "10.0.2.1");
        // Expire the cooldown directly in PostgreSQL so resend is eligible
        PostgresTestDatabase.exec("UPDATE otp_verifications SET resend_available_at = now() - interval '5 seconds' WHERE email = '" + email + "'");
        clearInvocations(emailService);

        AtomicBoolean txActiveDuringEmail = new AtomicBoolean(true);
        when(emailService.sendRegistrationOtpEmail(anyString(), anyString(), anyString())).thenAnswer(inv -> {
            txActiveDuringEmail.set(TransactionSynchronizationManager.isActualTransactionActive());
            return EmailService.EmailSendResult.success("msg-2");
        });

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Throwable> f1 = pool.submit(() -> runResendRequest(email, "10.0.2.2", ready, start));
            Future<Throwable> f2 = pool.submit(() -> runResendRequest(email, "10.0.2.3", ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            Throwable t1 = f1.get(10, TimeUnit.SECONDS);
            Throwable t2 = f2.get(10, TimeUnit.SECONDS);

            int successes = (t1 == null ? 1 : 0) + (t2 == null ? 1 : 0);
            int cooldownRejections = (isCooldownError(t1) ? 1 : 0) + (isCooldownError(t2) ? 1 : 0);
            assertEquals(1, successes, "Exactly one concurrent resend must succeed");
            assertEquals(1, cooldownRejections, "Second concurrent resend must be rejected by cooldown");
        }

        assertFalse(txActiveDuringEmail.get());
        verify(emailService, times(1)).sendRegistrationOtpEmail(eq(email), eq("bob"), anyString());
    }

    @Test
    void registrationEmailFailure_cleansUpOtpRowInPostgres() throws Exception {
        String email = "cleanup-fail@example.com";
        when(emailService.sendRegistrationOtpEmail(anyString(), anyString(), anyString()))
                .thenReturn(EmailService.EmailSendResult.failure("Resend error", 502));

        assertThrows(EmailDeliveryException.class, () ->
                otpService.requestRegistrationOtp(email, "charlie", "hash", "10.0.3.1")
        );

        assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM otp_verifications WHERE email = '" + email + "'"));
    }

    @Test
    void failedCleanupForRequestA_doesNotDeleteNewerOtpBFromResend() throws Exception {
        String email = "supersede@example.com";
        CountDownLatch requestAEmailStarted = new CountDownLatch(1);
        CountDownLatch allowRequestAFail = new CountDownLatch(1);
        AtomicReference<String> otpBCode = new AtomicReference<>();

        when(emailService.sendRegistrationOtpEmail(eq(email), eq("alice"), anyString()))
                .thenAnswer(inv -> {
                    // Request A's email call is now in-flight outside any transaction
                    requestAEmailStarted.countDown();
                    assertTrue(allowRequestAFail.await(10, TimeUnit.SECONDS));
                    return EmailService.EmailSendResult.failure("Request A timed out", 504);
                })
                .thenAnswer(inv -> {
                    // Newer resend delivers OTP B
                    otpBCode.set(inv.getArgument(2));
                    return EmailService.EmailSendResult.success("msg-B");
                });

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> requestAFuture = pool.submit(() -> {
                assertThrows(EmailDeliveryException.class, () ->
                        otpService.requestRegistrationOtp(email, "alice", "hash", "10.0.4.1"));
            });

            assertTrue(requestAEmailStarted.await(10, TimeUnit.SECONDS));

            // Cooldown elapses and a newer resend replaces OTP A with OTP B on the same row
            PostgresTestDatabase.exec("UPDATE otp_verifications SET resend_available_at = now() - interval '5 seconds' WHERE email = '" + email + "'");
            otpService.resendRegistrationOtp(email, "10.0.4.2");

            // Now Request A's email fails and its cleanup runs
            allowRequestAFail.countDown();
            requestAFuture.get(10, TimeUnit.SECONDS);

            // OTP B must still exist and verify successfully
            assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM otp_verifications WHERE email = '" + email + "'"));
            assertNotNull(otpBCode.get());
            OtpService.PendingRegistration pending = otpService.verifyAndConsumeRegistrationOtp(email, otpBCode.get());
            assertEquals("alice", pending.username());
        }
    }

    private Throwable runInitialRequest(String email, String ip, CountDownLatch ready, CountDownLatch start) {
        ready.countDown();
        try {
            start.await(5, TimeUnit.SECONDS);
            otpService.requestRegistrationOtp(email, "alice", "hash", ip);
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    private Throwable runResendRequest(String email, String ip, CountDownLatch ready, CountDownLatch start) {
        ready.countDown();
        try {
            start.await(5, TimeUnit.SECONDS);
            otpService.resendRegistrationOtp(email, ip);
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    private static boolean isCooldownError(Throwable t) {
        return t instanceof IllegalArgumentException && t.getMessage() != null && t.getMessage().contains("Please wait");
    }
}
