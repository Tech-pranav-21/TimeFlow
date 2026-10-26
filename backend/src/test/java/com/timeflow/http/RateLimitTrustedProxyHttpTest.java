package com.timeflow.http;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.timeflow.audit.AuditLogService;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminAuthController;
import com.timeflow.controller.AuthController;
import com.timeflow.controller.DemoController;
import com.timeflow.demo.DemoDataSeeder;
import com.timeflow.ratelimit.InMemoryRateLimitStore;
import com.timeflow.ratelimit.RateLimitConfig;
import com.timeflow.ratelimit.TestClock;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * TIMEFLOW-FIX-30 Stage 4: client-IP detection behind a trusted reverse proxy
 * ({@code app.rate-limit.trusted-proxy-hops=1}, i.e. exactly one proxy in front of the app, which appends
 * the address it received the request from). Proves that a client cannot evade - or frame someone else
 * into - a limit by sending its own X-Forwarded-For.
 */
@WebMvcTest(controllers = {AuthController.class, AdminAuthController.class, DemoController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class, RateLimitConfig.class})
@TestPropertySource(properties = {
        "app.jwt.secret=rate-limit-proxy-test-jwt-secret-0123456789AB",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.rate-limit.trusted-proxy-hops=1"
})
class RateLimitTrustedProxyHttpTest {

    @TestConfiguration
    static class StoreConfig {
        @Bean
        TestClock testClock() {
            return new TestClock();
        }

        @Bean
        InMemoryRateLimitStore rateLimitStore(TestClock clock) {
            return new InMemoryRateLimitStore(clock);
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    InMemoryRateLimitStore store;

    // TIMEFLOW-FIX-30 Stage 7: the controller under test now records audit events. This slice has no
    // database, so the audit service is a mock here; what it records is covered by
    // AdminAuditControllersTest and AdminAuditTrailHttpTest, and the SQL by PostgresAuditLogTest.
    @MockBean
    AuditLogService audit;

    @MockBean
    UserRepository users;

    @MockBean
    DemoDataSeeder seeder;

    @BeforeEach
    void freshCounters() {
        store.reset();
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.empty());
    }

    /** The proxy (10.0.0.1) appends the address it saw as the last X-Forwarded-For entry. */
    private ResultActions loginVia(String forwardedFor) throws Exception {
        var request = post("/api/auth/login").with(r -> {
            r.setRemoteAddr("10.0.0.1");
            return r;
        }).contentType(MediaType.APPLICATION_JSON)
                .content("{\"emailOrUsername\":\"nobody@example.com\",\"password\":\"whatever1\"}");
        if (forwardedFor != null) {
            request = request.header("X-Forwarded-For", forwardedFor);
        }
        return mvc.perform(request);
    }

    @Test
    void clientsBehindTheProxyAreLimitedIndividuallyByTheAddressTheProxyAppended() throws Exception {
        for (int i = 0; i < 5; i++) {
            loginVia("198.51.100.7").andExpect(status().isBadRequest());
        }
        loginVia("198.51.100.7").andExpect(status().isTooManyRequests());
        // A different real client behind the same proxy is unaffected (the proxy's own address is not the key).
        loginVia("198.51.100.8").andExpect(status().isBadRequest());
    }

    @Test
    void forgedLeadingEntriesCannotEvadeTheLimit() throws Exception {
        for (int i = 1; i <= 5; i++) {
            loginVia("1.1.1." + i + ", 198.51.100.7").andExpect(status().isBadRequest());
        }
        loginVia("9.9.9.9, 198.51.100.7").andExpect(status().isTooManyRequests());
    }

    @Test
    void forgedEntriesCannotFrameAnotherClient() throws Exception {
        for (int i = 0; i < 5; i++) {
            loginVia("198.51.100.7").andExpect(status().isBadRequest());
        }
        // The attacker (real address 198.51.100.99) claims to be 198.51.100.7: the proxy's appended entry wins.
        loginVia("198.51.100.7, 198.51.100.99").andExpect(status().isBadRequest());
    }

    @Test
    void aRequestWithoutTheExpectedProxyHeaderFallsBackToTheConnectionAddress() throws Exception {
        for (int i = 0; i < 5; i++) {
            loginVia(null).andExpect(status().isBadRequest());
        }
        loginVia(null).andExpect(status().isTooManyRequests());
    }
}
