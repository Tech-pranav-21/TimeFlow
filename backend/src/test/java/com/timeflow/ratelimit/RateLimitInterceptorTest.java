package com.timeflow.ratelimit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimitInterceptorTest {

    @Test
    void limitsPasswordResetVerificationAttempts() throws Exception {
        RateLimitInterceptor interceptor = interceptor();
        for (int i = 0; i < 5; i++) {
            assertTrue(interceptor.preHandle(request("POST", "/api/auth/forgot-password/verify-otp"), new MockHttpServletResponse(), new Object()));
        }
        MockHttpServletResponse denied = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request("POST", "/api/auth/forgot-password/verify-otp"), denied, new Object()));
        assertEquals(429, denied.getStatus());
        assertTrue(denied.getContentAsString().contains("reset"));
    }

    @Test
    void limitsUsernameChecksIncludingGetRequests() throws Exception {
        RateLimitInterceptor interceptor = interceptor();
        for (int i = 0; i < 30; i++) {
            assertTrue(interceptor.preHandle(request("GET", "/api/auth/check-username"), new MockHttpServletResponse(), new Object()));
        }
        MockHttpServletResponse denied = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request("GET", "/api/auth/check-username"), denied, new Object()));
        assertEquals(429, denied.getStatus());
        assertTrue(denied.getContentAsString().contains("username"));
    }

    private static MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr("198.51.100.10");
        return request;
    }

    private static RateLimitInterceptor interceptor() {
        Map<RateLimitBucket, RateLimitPolicy> policies = new EnumMap<>(RateLimitBucket.class);
        for (RateLimitBucket bucket : RateLimitBucket.values()) {
            int limit = bucket == RateLimitBucket.USERNAME_CHECK ? 30 : 5;
            String message = bucket == RateLimitBucket.PASSWORD_RESET_VERIFY ? "reset" : "username";
            policies.put(bucket, new RateLimitPolicy(limit, Duration.ofMinutes(15), RefundMode.NEVER, message));
        }
        return new RateLimitInterceptor(new RateLimitService(new InMemoryRateLimitStore(new TestClock()), policies),
                new ClientIpResolver(0), new ObjectMapper());
    }
}
