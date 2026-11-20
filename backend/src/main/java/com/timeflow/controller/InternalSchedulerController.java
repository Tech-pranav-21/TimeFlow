package com.timeflow.controller;

import com.timeflow.notification.NotificationSchedulerService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

@RestController
@RequestMapping("/api/internal/scheduler")
public class InternalSchedulerController extends ApiSupport {
    private static final Logger log = LoggerFactory.getLogger(InternalSchedulerController.class);

    public static final String DEFAULT_DEV_SECRET = "timeflow-dev-scheduler-secret";
    public static final String BEARER_PREFIX = "Bearer ";

    private final NotificationSchedulerService schedulerService;
    private final String configuredSecret;
    private final boolean isProduction;

    private final int maxRequestsPerWindow;
    private final long windowMillis;
    private final ConcurrentHashMap<String, Deque<Long>> requestTimestamps = new ConcurrentHashMap<>();

    @Autowired
    public InternalSchedulerController(
            NotificationSchedulerService schedulerService,
            Environment environment,
            @Value("${app.scheduler.secret-key:${SCHEDULER_SECRET_KEY:}}") String secretKey) {
        this(schedulerService, environment, secretKey, 5, 60_000L);
    }

    public InternalSchedulerController(
            NotificationSchedulerService schedulerService,
            Environment environment,
            String secretKey,
            int maxRequestsPerWindow,
            long windowMillis) {
        this.schedulerService = schedulerService;
        this.configuredSecret = secretKey != null ? secretKey.trim() : "";
        this.isProduction = detectProduction(environment);
        this.maxRequestsPerWindow = maxRequestsPerWindow;
        this.windowMillis = windowMillis;
    }

    // Convenience constructor for testing with explicit isProduction flag
    public InternalSchedulerController(
            NotificationSchedulerService schedulerService,
            boolean isProduction,
            String secretKey,
            int maxRequestsPerWindow,
            long windowMillis) {
        this.schedulerService = schedulerService;
        this.configuredSecret = secretKey != null ? secretKey.trim() : "";
        this.isProduction = isProduction;
        this.maxRequestsPerWindow = maxRequestsPerWindow;
        this.windowMillis = windowMillis;
    }

    @PostMapping("/trigger")
    public ResponseEntity<?> trigger(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            HttpServletRequest request) {

        // 1. Abuse Protection / Rate Limiting
        String clientKey = extractClientIdentifier(request);
        if (!isAllowedByRateLimit(clientKey)) {
            log.warn("Scheduler trigger rate limit exceeded for client: {}", clientKey);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", "60")
                    .body(m("error", "Rate limit exceeded. Too many scheduler trigger requests."));
        }

        // 2. Authentication Header Format Check (Single documented format: Authorization: Bearer <secret>)
        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            log.warn("Scheduler trigger rejected: Missing or invalid Authorization header format.");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(m("error", "Unauthorized: Authorization Bearer token required"));
        }

        String providedToken = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (providedToken.isEmpty()) {
            log.warn("Scheduler trigger rejected: Empty Bearer token provided.");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(m("error", "Unauthorized: Empty Bearer token"));
        }

        // 3. Resolve Expected Secret & Fail-Closed Logic
        String effectiveSecret = resolveEffectiveSecret();
        if (effectiveSecret == null) {
            // Production environment with missing or unconfigured secret key -> FAIL CLOSED
            log.error("Scheduler trigger rejected: SCHEDULER_SECRET_KEY is unconfigured in production environment (fail-closed).");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(m("error", "Scheduler trigger authentication is unconfigured in production"));
        }

        // 4. Constant-time token verification to prevent timing attacks
        boolean matches = MessageDigest.isEqual(
                providedToken.getBytes(StandardCharsets.UTF_8),
                effectiveSecret.getBytes(StandardCharsets.UTF_8)
        );

        if (!matches) {
            log.warn("Scheduler trigger rejected: Invalid credentials provided.");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(m("error", "Unauthorized scheduler trigger: invalid credentials"));
        }

        // 5. Execute Scheduler Run
        log.info("Authorized external scheduler trigger accepted from client: {}", clientKey);
        NotificationSchedulerService.EvaluationSummary summary = schedulerService.evaluateReminders(Instant.now());

        return ResponseEntity.ok(m(
                "success", true,
                "timestamp", Instant.now().toString(),
                "usersEvaluated", summary.usersEvaluated(),
                "notificationsCreated", summary.notificationsCreated(),
                "emailsDispatched", summary.emailsDispatched(),
                "customRemindersProcessed", summary.customRemindersProcessed()
        ));
    }

    private String resolveEffectiveSecret() {
        if (!configuredSecret.isEmpty()) {
            return configuredSecret;
        }
        if (isProduction) {
            // In production, an empty secret must never grant access
            return null;
        }
        // In local development / test, require the standard dev secret rather than anonymous access
        return DEFAULT_DEV_SECRET;
    }

    private boolean isAllowedByRateLimit(String clientKey) {
        long now = System.currentTimeMillis();
        Deque<Long> timestamps = requestTimestamps.computeIfAbsent(clientKey, k -> new ConcurrentLinkedDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() > windowMillis) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequestsPerWindow) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }
    }

    private String extractClientIdentifier(HttpServletRequest request) {
        if (request == null) {
            return "direct-client";
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        String remoteAddr = request.getRemoteAddr();
        return remoteAddr != null ? remoteAddr : "unknown-client";
    }

    private static boolean detectProduction(Environment env) {
        if (env != null && env.acceptsProfiles(Profiles.of("prod", "production"))) {
            return true;
        }
        String envVar = System.getenv("ENVIRONMENT");
        if (envVar != null && "production".equalsIgnoreCase(envVar.trim())) {
            return true;
        }
        String springProfiles = System.getenv("SPRING_PROFILES_ACTIVE");
        if (springProfiles != null && (springProfiles.contains("prod") || springProfiles.contains("production"))) {
            return true;
        }
        if (System.getenv("RENDER") != null) {
            return true;
        }
        return false;
    }
}
