package com.timeflow.security;

import com.timeflow.email.EmailDeliveryException;
import com.timeflow.email.EmailService;
import com.timeflow.entity.OtpVerification;
import com.timeflow.repository.OtpVerificationRepository;
import com.timeflow.repository.PasswordResetTokenRepository;
import com.timeflow.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class OtpServiceTransactionTest {

    private UserRepository userRepository;
    private OtpVerificationRepository otpRepository;
    private PasswordResetTokenRepository tokenRepository;
    private PasswordEncoder passwordEncoder;
    private EmailService emailService;
    private TrackingTxManager txManager;
    private OtpService otpService;

    @BeforeEach
    void setup() {
        userRepository = mock(UserRepository.class);
        otpRepository = mock(OtpVerificationRepository.class);
        tokenRepository = mock(PasswordResetTokenRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        emailService = mock(EmailService.class);
        txManager = new TrackingTxManager();
        otpService = new OtpService(
                userRepository,
                otpRepository,
                tokenRepository,
                passwordEncoder,
                emailService,
                "test-otp-secret-key-at-least-32-bytes",
                null,
                txManager
        );
    }

    @Test
    void requestRegistrationOtp_commitsTransactionBeforeEmailAndHasNoActiveTxDuringEmail() {
        when(otpRepository.findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(any(), any()))
                .thenReturn(Optional.empty());
        when(otpRepository.save(any(OtpVerification.class))).thenAnswer(inv -> {
            OtpVerification v = inv.getArgument(0);
            v.id = UUID.randomUUID();
            return v;
        });

        AtomicBoolean txActiveDuringEmail = new AtomicBoolean(true);
        AtomicInteger commitsBeforeEmail = new AtomicInteger(-1);
        when(emailService.sendRegistrationOtpEmail(anyString(), anyString(), anyString())).thenAnswer(inv -> {
            txActiveDuringEmail.set(TransactionSynchronizationManager.isActualTransactionActive());
            commitsBeforeEmail.set(txManager.commits.get());
            return EmailService.EmailSendResult.success("msg-1");
        });

        otpService.requestRegistrationOtp("user@example.com", "user", "hash", "10.0.0.1");

        assertFalse(txActiveDuringEmail.get(), "No DB transaction may be active during email HTTP call");
        assertEquals(1, commitsBeforeEmail.get(), "OTP persistence transaction must commit before sending email");
        assertEquals(1, txManager.commits.get());
        assertEquals(0, txManager.rollbacks.get());
    }

    @Test
    void requestRegistrationOtp_emailFailureCleansUpOtpInCompensatingTransaction() {
        when(otpRepository.findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(any(), any()))
                .thenReturn(Optional.empty());
        AtomicReference<OtpVerification> stored = new AtomicReference<>();
        when(otpRepository.save(any(OtpVerification.class))).thenAnswer(inv -> {
            OtpVerification v = inv.getArgument(0);
            v.id = UUID.randomUUID();
            stored.set(v);
            return v;
        });
        when(otpRepository.findById(any())).thenAnswer(inv -> Optional.ofNullable(stored.get()));
        when(emailService.sendRegistrationOtpEmail(anyString(), anyString(), anyString()))
                .thenReturn(EmailService.EmailSendResult.failure("Resend 502", 502));

        EmailDeliveryException ex = assertThrows(EmailDeliveryException.class, () ->
                otpService.requestRegistrationOtp("fail@example.com", "user", "hash", "10.0.0.2")
        );

        assertEquals(502, ex.getStatusCode());
        assertEquals(2, txManager.commits.get()); // TX 1 (save) + TX 2 (compensating delete)
        verify(otpRepository).delete(stored.get());
    }

    @Test
    void resendRegistrationOtp_commitsBeforeEmailAndRestoresPreviousStateOnFailure() {
        Instant initialExpires = Instant.now().plusSeconds(300);
        Instant initialCooldown = Instant.now().minusSeconds(10);
        OtpVerification existing = new OtpVerification(
                "resend@example.com",
                OtpVerification.Purpose.REGISTRATION,
                "previous-hash",
                "{\"username\":\"pranav\",\"passwordHash\":\"h\"}",
                initialExpires,
                initialCooldown,
                5
        );
        existing.id = UUID.randomUUID();
        existing.attempts = 2;

        when(otpRepository.findTopForUpdate("resend@example.com", OtpVerification.Purpose.REGISTRATION))
                .thenReturn(List.of(existing));
        when(otpRepository.save(any(OtpVerification.class))).thenAnswer(inv -> inv.getArgument(0));

        AtomicBoolean txActiveDuringEmail = new AtomicBoolean(true);
        AtomicInteger commitsBeforeEmail = new AtomicInteger(-1);
        when(emailService.sendRegistrationOtpEmail(anyString(), anyString(), anyString())).thenAnswer(inv -> {
            txActiveDuringEmail.set(TransactionSynchronizationManager.isActualTransactionActive());
            commitsBeforeEmail.set(txManager.commits.get());
            return EmailService.EmailSendResult.failure("Provider timeout", 504);
        });

        assertThrows(EmailDeliveryException.class, () ->
                otpService.resendRegistrationOtp("resend@example.com", "10.0.0.3")
        );

        assertFalse(txActiveDuringEmail.get(), "No DB transaction/row-lock may be active during resend email HTTP call");
        assertEquals(1, commitsBeforeEmail.get(), "Row-lock update transaction must commit before sending email");
        assertEquals(2, txManager.commits.get()); // TX 1 (update) + TX 2 (compensating restore)

        // Previous state and expired cooldown are restored so the user is not locked out
        assertEquals("previous-hash", existing.otpHash);
        assertEquals(initialExpires, existing.expiresAt);
        assertEquals(initialCooldown, existing.resendAvailableAt);
        assertEquals(2, existing.attempts);
    }

    @Test
    void resendRegistrationOtp_concurrentRequestsCannotBypassCooldown() throws Exception {
        Instant now = Instant.now();
        OtpVerification row = new OtpVerification(
                "race@example.com",
                OtpVerification.Purpose.REGISTRATION,
                "initial-hash",
                "{\"username\":\"raceuser\",\"passwordHash\":\"h\"}",
                now.plusSeconds(600),
                now.minusSeconds(5),
                5
        );
        row.id = UUID.randomUUID();

        // Simulate PostgreSQL FOR UPDATE lock held only for the duration of TX 1
        ReentrantLock rowLock = new ReentrantLock();
        LockingTxManager lockingTxManager = new LockingTxManager(rowLock);
        OtpService concurrentService = new OtpService(
                userRepository,
                otpRepository,
                tokenRepository,
                passwordEncoder,
                emailService,
                "test-otp-secret-key-at-least-32-bytes",
                null,
                lockingTxManager
        );

        when(otpRepository.findTopForUpdate("race@example.com", OtpVerification.Purpose.REGISTRATION))
                .thenAnswer(inv -> {
                    rowLock.lock();
                    return List.of(row);
                });
        when(otpRepository.save(any(OtpVerification.class))).thenAnswer(inv -> inv.getArgument(0));
        when(emailService.sendRegistrationOtpEmail(anyString(), anyString(), anyString()))
                .thenReturn(EmailService.EmailSendResult.success("ok"));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Throwable> f1 = pool.submit(() -> runResend(concurrentService, "race@example.com", "10.0.0.10", ready, start));
            Future<Throwable> f2 = pool.submit(() -> runResend(concurrentService, "race@example.com", "10.0.0.11", ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            Throwable t1 = f1.get(5, TimeUnit.SECONDS);
            Throwable t2 = f2.get(5, TimeUnit.SECONDS);

            int successes = (t1 == null ? 1 : 0) + (t2 == null ? 1 : 0);
            int rejections = (t1 instanceof IllegalArgumentException ? 1 : 0) + (t2 instanceof IllegalArgumentException ? 1 : 0);
            assertEquals(1, successes, "Exactly one concurrent resend must succeed");
            assertEquals(1, rejections, "Second concurrent resend must be rejected by cooldown");
            verify(emailService, times(1)).sendRegistrationOtpEmail(anyString(), anyString(), anyString());
        }
    }

    private Throwable runResend(OtpService svc, String email, String ip, CountDownLatch ready, CountDownLatch start) {
        ready.countDown();
        try {
            start.await(5, TimeUnit.SECONDS);
            svc.resendRegistrationOtp(email, ip);
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    static class TrackingTxManager extends AbstractPlatformTransactionManager {
        final AtomicInteger begins = new AtomicInteger();
        final AtomicInteger commits = new AtomicInteger();
        final AtomicInteger rollbacks = new AtomicInteger();

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            begins.incrementAndGet();
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits.incrementAndGet();
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rollbacks.incrementAndGet();
        }
    }

    static class LockingTxManager extends TrackingTxManager {
        private final ReentrantLock rowLock;

        LockingTxManager(ReentrantLock rowLock) {
            this.rowLock = rowLock;
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            super.doCommit(status);
            if (rowLock.isHeldByCurrentThread()) {
                rowLock.unlock();
            }
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            super.doRollback(status);
            if (rowLock.isHeldByCurrentThread()) {
                rowLock.unlock();
            }
        }
    }
}
