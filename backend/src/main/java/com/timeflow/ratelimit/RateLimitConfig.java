package com.timeflow.ratelimit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

/**
 * TIMEFLOW-FIX-30 Stage 4: wires the rate limiter. Limits and windows come from configuration
 * (application.yml / environment variables, defaults = the required values) - see
 * backend/RATE_LIMITING.md. A non-positive value fails startup instead of silently disabling a
 * limit.
 *
 * <p>The {@link RateLimitStore} is deliberately not defined here: production gets
 * {@link JdbcRateLimitStore} through component scanning, tests provide an in-memory one.
 */
@Configuration
public class RateLimitConfig {

    static final String LOGIN_MESSAGE = "Too many login attempts. Please try again later.";
    static final String SIGNUP_MESSAGE = "Too many signup attempts. Please try again later.";
    static final String DEMO_MESSAGE = "Demo access is temporarily unavailable. Please try again later.";
    static final String PASSWORD_RESET_VERIFY_MESSAGE = "Too many verification attempts. Please request a new code or try again later.";
    static final String USERNAME_CHECK_MESSAGE = "Too many username checks. Please try again later.";

    @Bean
    RateLimitService rateLimitService(
            RateLimitStore store,
            @Value("${app.rate-limit.login.max-attempts:5}") int loginMax,
            @Value("${app.rate-limit.login.window-minutes:15}") long loginWindowMinutes,
            @Value("${app.rate-limit.admin-login.max-attempts:5}") int adminMax,
            @Value("${app.rate-limit.admin-login.window-minutes:1440}") long adminWindowMinutes,
            @Value("${app.rate-limit.signup.max-attempts:5}") int signupMax,
            @Value("${app.rate-limit.signup.window-minutes:60}") long signupWindowMinutes,
            @Value("${app.rate-limit.demo-start.max-starts:10}") int demoMax,
            @Value("${app.rate-limit.demo-start.window-minutes:60}") long demoWindowMinutes,
            @Value("${app.rate-limit.password-reset-verify.max-attempts:5}") int passwordResetVerifyMax,
            @Value("${app.rate-limit.password-reset-verify.window-minutes:15}") long passwordResetVerifyWindowMinutes,
            @Value("${app.rate-limit.username-check.max-attempts:30}") int usernameCheckMax,
            @Value("${app.rate-limit.username-check.window-minutes:1}") long usernameCheckWindowMinutes) {
        Map<RateLimitBucket, RateLimitPolicy> policies = new EnumMap<>(RateLimitBucket.class);
        policies.put(RateLimitBucket.LOGIN,
                new RateLimitPolicy(loginMax, Duration.ofMinutes(loginWindowMinutes), RefundMode.ON_SUCCESS, LOGIN_MESSAGE));
        policies.put(RateLimitBucket.ADMIN_LOGIN,
                new RateLimitPolicy(adminMax, Duration.ofMinutes(adminWindowMinutes), RefundMode.ON_SUCCESS, LOGIN_MESSAGE));
        policies.put(RateLimitBucket.SIGNUP,
                new RateLimitPolicy(signupMax, Duration.ofMinutes(signupWindowMinutes), RefundMode.NEVER, SIGNUP_MESSAGE));
        policies.put(RateLimitBucket.DEMO_START,
                new RateLimitPolicy(demoMax, Duration.ofMinutes(demoWindowMinutes), RefundMode.ON_FAILURE, DEMO_MESSAGE));
        policies.put(RateLimitBucket.PASSWORD_RESET_VERIFY,
                new RateLimitPolicy(passwordResetVerifyMax, Duration.ofMinutes(passwordResetVerifyWindowMinutes), RefundMode.NEVER, PASSWORD_RESET_VERIFY_MESSAGE));
        policies.put(RateLimitBucket.USERNAME_CHECK,
                new RateLimitPolicy(usernameCheckMax, Duration.ofMinutes(usernameCheckWindowMinutes), RefundMode.NEVER, USERNAME_CHECK_MESSAGE));
        return new RateLimitService(store, policies);
    }

    @Bean
    ClientIpResolver clientIpResolver(@Value("${app.rate-limit.trusted-proxy-hops:0}") int trustedProxyHops) {
        return new ClientIpResolver(trustedProxyHops);
    }

    @Bean
    RateLimitInterceptor rateLimitInterceptor(RateLimitService service, ClientIpResolver resolver, ObjectMapper mapper) {
        return new RateLimitInterceptor(service, resolver, mapper);
    }

    @Bean
    WebMvcConfigurer rateLimitWebMvcConfigurer(RateLimitInterceptor interceptor) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(interceptor).addPathPatterns(RateLimitInterceptor.PROTECTED_PATHS);
            }
        };
    }
}
