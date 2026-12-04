package com.timeflow.ratelimit;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * TIMEFLOW-FIX-30 Stage 4: the single enforcement point for the four public/authentication
 * limits. Registered (see {@link RateLimitConfig}) for exactly these authentication endpoints and nothing
 * else, so ordinary application traffic (dashboard, tasks, timetable, ...) is never counted.
 *
 * <p>Why a Spring MVC interceptor rather than a servlet filter: it runs <em>after</em> Spring
 * Security's chain - including its CORS filter - so the 429 it writes already carries the
 * {@code Access-Control-Allow-Origin} headers. TimeFlow's frontend (Vercel) and API (Render) are
 * different origins; without those headers the browser would hide the 429 body and the user would
 * see a generic "network error" instead of the rate-limit message. It also sees the final HTTP
 * status in {@link #afterCompletion}, which is what decides whether a reserved slot is refunded.
 *
 * <p>Flow: {@code preHandle} reserves a slot (429 if none is left, and the controller is never
 * invoked - no password check, no BCrypt work, no database write happens for a limited request);
 * {@code afterCompletion} hands the slot back if the policy says this outcome should not count.
 * Existing authentication/authorization is untouched: a granted request proceeds into exactly the
 * same code as before, and this class never authenticates or authorises anything itself.
 */
public class RateLimitInterceptor implements HandlerInterceptor {

    static final String[] PROTECTED_PATHS = {
            "/api/auth/login", "/api/auth/signup", "/api/admin/auth/login", "/api/demo/start",
            "/api/auth/register/send-otp", "/api/auth/forgot-password/verify-otp",
            "/api/auth/check-username", "/api/auth/register/check-username"
    };

    private static final Logger log = LoggerFactory.getLogger(RateLimitInterceptor.class);
    private static final String DECISION_ATTR = RateLimitInterceptor.class.getName() + ".DECISION";
    private static final String XFF = "X-Forwarded-For";

    private final RateLimitService service;
    private final ClientIpResolver ipResolver;
    private final ObjectMapper mapper;
    private final AtomicBoolean warnedAboutIgnoredForwardedHeader = new AtomicBoolean(false);

    public RateLimitInterceptor(RateLimitService service, ClientIpResolver ipResolver, ObjectMapper mapper) {
        this.service = service;
        this.ipResolver = ipResolver;
        this.mapper = mapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        if (request.getAttribute(DECISION_ATTR) != null) {
            return true;
        }
        RateLimitBucket bucket = bucketFor(request);
        if (bucket == null) {
            return true;
        }

        List<String> forwardedFor = Collections.list(request.getHeaders(XFF));
        String clientKey = ipResolver.resolve(request.getRemoteAddr(), forwardedFor);
        if (log.isDebugEnabled()) {
            log.debug("Rate-limit client key resolved for {} (trusted proxy hops: {}, X-Forwarded-For entries: {})",
                    bucket, ipResolver.trustedProxyHops(), ClientIpResolver.forwardedEntryCount(forwardedFor));
        }
        if (ipResolver.trustedProxyHops() == 0 && !forwardedFor.isEmpty()
                && warnedAboutIgnoredForwardedHeader.compareAndSet(false, true)) {
            log.warn("Requests carry X-Forwarded-For but TIMEFLOW_TRUSTED_PROXY_HOPS is 0, so rate limits use the direct "
                    + "connection address. Behind a reverse proxy (e.g. Render) every client then shares one limit. "
                    + "Set TIMEFLOW_TRUSTED_PROXY_HOPS to the number of trusted proxies in front of the app.");
        }

        RateLimitService.Decision decision = service.acquire(bucket, clientKey);
        if (decision.allowed()) {
            request.setAttribute(DECISION_ATTR, decision);
            return true;
        }

        log.info("Rate limit reached for {} (client {}); responding with HTTP 429", bucket, clientKey);
        response.setStatus(429);
        response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(mapper.writeValueAsString(Map.of("error", service.policy(bucket).message())));
        return false;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        Object attr = request.getAttribute(DECISION_ATTR);
        if (!(attr instanceof RateLimitService.Decision decision)) {
            return;
        }
        // An exception that escaped to here is a failure even though the status may not be set yet.
        int status = response.getStatus();
        boolean success = ex == null && status >= 200 && status < 300;
        RefundMode mode = service.policy(decision.bucket()).refund();
        boolean refund = (mode == RefundMode.ON_SUCCESS && success) || (mode == RefundMode.ON_FAILURE && !success);
        if (!refund) {
            return;
        }
        try {
            service.release(decision);
        } catch (RuntimeException e) {
            // The response is already decided; a failed refund only means this request keeps
            // counting, which is the conservative direction.
            log.warn("Could not hand back a rate-limit slot for {}", decision.bucket(), e);
        }
    }

    private static RateLimitBucket bucketFor(HttpServletRequest request) {
        String path = request.getRequestURI();
        String ctx = request.getContextPath();
        if (path == null) {
            return null;
        }
        if (ctx != null && !ctx.isEmpty() && path.startsWith(ctx)) {
            path = path.substring(ctx.length());
        }
        return switch (path) {
            case "/api/auth/login" -> RateLimitBucket.LOGIN;
            case "/api/admin/auth/login" -> RateLimitBucket.ADMIN_LOGIN;
            case "/api/auth/signup", "/api/auth/register/send-otp" -> RateLimitBucket.SIGNUP;
            case "/api/demo/start" -> RateLimitBucket.DEMO_START;
            case "/api/auth/forgot-password/verify-otp" -> RateLimitBucket.PASSWORD_RESET_VERIFY;
            case "/api/auth/check-username", "/api/auth/register/check-username" -> RateLimitBucket.USERNAME_CHECK;
            default -> null;
        };
    }
}
