package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.timeflow.audit.AuditLogService;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminAuthController;
import com.timeflow.controller.AuthController;
import com.timeflow.controller.DemoController;
import com.timeflow.demo.DemoDataSeeder;
import com.timeflow.entity.AppUser;
import com.timeflow.ratelimit.InMemoryRateLimitStore;
import com.timeflow.ratelimit.RateLimitBucket;
import com.timeflow.ratelimit.RateLimitConfig;
import com.timeflow.ratelimit.RateLimitService;
import com.timeflow.ratelimit.RefundMode;
import com.timeflow.ratelimit.TestClock;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * TIMEFLOW-FIX-30 Stage 4: HTTP-level tests of rate limiting on login, admin login, signup and demo
 * start. Real Spring Security chains (user + admin), the real controllers, the real
 * {@link RateLimitConfig} (interceptor, IP resolver, policies with their default values from
 * application.yml) - only the counter storage is swapped for an in-memory one driven by a manual clock,
 * so window expiry is tested without sleeping. The SQL store is covered by PostgresRateLimitStoreTest.
 */
@WebMvcTest(controllers = {AuthController.class, AdminAuthController.class, DemoController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class, RateLimitConfig.class})
@TestPropertySource(properties = {
        "app.jwt.secret=rate-limit-http-test-jwt-secret-0123456789AB",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class RateLimitHttpTest {

    static final String PASSWORD = "correct-horse-battery-staple";
    static final String ADMIN_PASSWORD = "admin-correct-horse-battery";
    static final String LOGIN_LIMITED = "Too many login attempts. Please try again later.";
    static final String SIGNUP_LIMITED = "Too many signup attempts. Please try again later.";
    static final String DEMO_LIMITED = "Demo access is temporarily unavailable. Please try again later.";
    static final String BAD_CREDENTIALS = "Invalid email or password. Please check your details and try again.";

    @DynamicPropertySource
    static void adminCredentials(DynamicPropertyRegistry registry) {
        registry.add("app.admin.password-hash", () -> new BCryptPasswordEncoder().encode(ADMIN_PASSWORD));
    }

    /** Swaps only the storage: everything else is the production wiring. */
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
    TestClock clock;

    @Autowired
    InMemoryRateLimitStore store;

    @Autowired
    RateLimitService rateLimits;

    @Autowired
    JwtService jwtService;

    @Autowired
    AdminJwtService adminJwtService;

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
    }

    // ------------------------------------------------------------------ helpers

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private ResultActions login(String ip, String emailOrUsername, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(from(ip)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"emailOrUsername\":\"" + emailOrUsername + "\",\"password\":\"" + password + "\"}"));
    }

    private ResultActions adminLogin(String ip, String email, String password) throws Exception {
        return mvc.perform(post("/api/admin/auth/login").with(from(ip)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"));
    }

    private ResultActions signup(String ip, String email, String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/signup").with(from(ip)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }

    private ResultActions startDemo(String ip) throws Exception {
        return mvc.perform(post("/api/demo/start").with(from(ip)));
    }

    private AppUser knownUser() {
        AppUser u = new AppUser("known@example.com", "knownuser", new BCryptPasswordEncoder().encode(PASSWORD));
        u.id = UUID.randomUUID();
        return u;
    }

    private AppUser demoUser() {
        AppUser u = new AppUser("demo-" + UUID.randomUUID() + "@timeflow.demo", "demo-" + UUID.randomUUID(), "$2a$10$unusable");
        u.id = UUID.randomUUID();
        u.isDemo = true;
        Instant now = Instant.now();
        u.demoExpiresAt = now.plus(2, ChronoUnit.HOURS);
        u.demoLastActivityAt = now;
        return u;
    }

    // ------------------------------------------------------------------ configuration

    @Test
    void theRequiredDefaultLimitsAndWindowsAreConfigured() {
        assertEquals(5, rateLimits.policy(RateLimitBucket.LOGIN).limit());
        assertEquals(Duration.ofMinutes(15), rateLimits.policy(RateLimitBucket.LOGIN).window());
        assertEquals(5, rateLimits.policy(RateLimitBucket.ADMIN_LOGIN).limit());
        assertEquals(Duration.ofHours(24), rateLimits.policy(RateLimitBucket.ADMIN_LOGIN).window());
        assertEquals(5, rateLimits.policy(RateLimitBucket.SIGNUP).limit());
        assertEquals(Duration.ofHours(1), rateLimits.policy(RateLimitBucket.SIGNUP).window());
        assertEquals(10, rateLimits.policy(RateLimitBucket.DEMO_START).limit());
        assertEquals(Duration.ofHours(1), rateLimits.policy(RateLimitBucket.DEMO_START).window());
        assertEquals(RefundMode.ON_SUCCESS, rateLimits.policy(RateLimitBucket.LOGIN).refund());
        assertEquals(RefundMode.NEVER, rateLimits.policy(RateLimitBucket.SIGNUP).refund());
        assertEquals(RefundMode.ON_FAILURE, rateLimits.policy(RateLimitBucket.DEMO_START).refund());
    }

    // ------------------------------------------------------------------ normal login

    @Test
    void loginBelowTheLimitReachesAuthenticationNormally() throws Exception {
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.empty());
        login("203.0.113.1", "nobody@example.com", "whatever1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(BAD_CREDENTIALS));
    }

    @Test
    void fiveFailedLoginsAreAllowedAndTheSixthIsRateLimitedWithoutReachingAuthentication() throws Exception {
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.empty());
        for (int i = 1; i <= 5; i++) {
            login("203.0.113.2", "nobody@example.com", "whatever" + i)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value(BAD_CREDENTIALS));
        }
        login("203.0.113.2", "nobody@example.com", "whatever6")
                .andExpect(status().isTooManyRequests())
                .andExpect(content().json("{\"error\":\"" + LOGIN_LIMITED + "\"}", true));
        // The 6th request never reached the controller: no user lookup, no password check.
        verify(users, times(5)).findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any());
    }

    @Test
    void theRateLimitResponseCarriesRetryAfterAndNoTechnicalDetail() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("203.0.113.3", "nobody@example.com", "whatever1");
        }
        var result = login("203.0.113.3", "nobody@example.com", "whatever1")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                // exactly one field, exactly the required text - no exception, class, limiter or window detail
                .andExpect(content().json("{\"error\":\"" + LOGIN_LIMITED + "\"}", true))
                .andReturn();
        long retryAfter = Long.parseLong(result.getResponse().getHeader("Retry-After"));
        assertTrue(retryAfter >= 1 && retryAfter <= 15 * 60, "Retry-After was " + retryAfter);
    }

    @Test
    void theLoginLimitLiftsOnlyAfterTheFifteenMinuteWindow() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("203.0.113.4", "nobody@example.com", "whatever1").andExpect(status().isBadRequest());
        }
        login("203.0.113.4", "nobody@example.com", "whatever1").andExpect(status().isTooManyRequests());

        clock.advance(Duration.ofMinutes(15).minusSeconds(1));
        login("203.0.113.4", "nobody@example.com", "whatever1").andExpect(status().isTooManyRequests());

        clock.advance(Duration.ofSeconds(1));
        login("203.0.113.4", "nobody@example.com", "whatever1").andExpect(status().isBadRequest());
    }

    @Test
    void changingTheEmailOrUsernameDoesNotBypassTheIpLimit() throws Exception {
        for (int i = 1; i <= 5; i++) {
            login("203.0.113.5", "user" + i + "@example.com", "whatever1").andExpect(status().isBadRequest());
        }
        login("203.0.113.5", "a-brand-new-name@example.com", "whatever1").andExpect(status().isTooManyRequests());
        login("203.0.113.5", "someone_else", "another-password").andExpect(status().isTooManyRequests());
    }

    @Test
    void theLimitIsPerAddress() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("203.0.113.6", "nobody@example.com", "whatever1");
        }
        login("203.0.113.6", "nobody@example.com", "whatever1").andExpect(status().isTooManyRequests());
        login("203.0.113.7", "nobody@example.com", "whatever1").andExpect(status().isBadRequest());
    }

    @Test
    void successfulLoginsDoNotUseUpTheAllowance() throws Exception {
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.of(knownUser()));
        for (int i = 0; i < 12; i++) {
            login("203.0.113.8", "known@example.com", PASSWORD)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").exists());
        }
        assertEquals(0, store.count(RateLimitBucket.LOGIN, "203.0.113.8"));
        // ... and all five failures are still available afterwards.
        for (int i = 0; i < 5; i++) {
            login("203.0.113.8", "known@example.com", "wrong-password").andExpect(status().isBadRequest());
        }
        login("203.0.113.8", "known@example.com", "wrong-password").andExpect(status().isTooManyRequests());
    }

    @Test
    void aSuccessfulLoginDoesNotResetOrRefundEarlierFailures() throws Exception {
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.of(knownUser()));
        for (int i = 0; i < 4; i++) {
            login("203.0.113.9", "known@example.com", "wrong-password").andExpect(status().isBadRequest());
        }
        // An attacker who owns one valid account must not be able to "reset" the counter with it.
        login("203.0.113.9", "known@example.com", PASSWORD).andExpect(status().isOk());
        login("203.0.113.9", "known@example.com", "wrong-password").andExpect(status().isBadRequest()); // 5th failure
        login("203.0.113.9", "known@example.com", "wrong-password").andExpect(status().isTooManyRequests());
        // Once limited, even the correct password from that address is refused until the window ends.
        login("203.0.113.9", "known@example.com", PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void aRateLimitedLoginDoesNotAuthenticateAndReturnsNoToken() throws Exception {
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.of(knownUser()));
        for (int i = 0; i < 5; i++) {
            login("203.0.113.10", "known@example.com", "wrong-password");
        }
        login("203.0.113.10", "known@example.com", PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andExpect(jsonPath("$.user").doesNotExist());
    }

    @Test
    void forwardingHeadersAreIgnoredByDefaultSoTheyCannotBeUsedToEvadeTheLimit() throws Exception {
        for (int i = 1; i <= 5; i++) {
            mvc.perform(post("/api/auth/login").with(from("203.0.113.11")).header("X-Forwarded-For", "9.9.9." + i)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"emailOrUsername\":\"nobody@example.com\",\"password\":\"whatever1\"}"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/auth/login").with(from("203.0.113.11")).header("X-Forwarded-For", "8.8.8.8")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emailOrUsername\":\"nobody@example.com\",\"password\":\"whatever1\"}"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void theRateLimitResponseStillCarriesCorsHeadersSoTheBrowserCanReadTheMessage() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("203.0.113.12", "nobody@example.com", "whatever1");
        }
        mvc.perform(post("/api/auth/login").with(from("203.0.113.12")).header("Origin", "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emailOrUsername\":\"nobody@example.com\",\"password\":\"whatever1\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }

    @Test
    void otherMethodsAndPreflightRequestsOnTheSamePathAreNotCounted() throws Exception {
        for (int i = 0; i < 10; i++) {
            mvc.perform(get("/api/auth/login").with(from("203.0.113.13"))).andExpect(status().is4xxClientError());
            mvc.perform(options("/api/auth/login").with(from("203.0.113.13"))
                    .header("Origin", "http://localhost:5173")
                    .header("Access-Control-Request-Method", "POST")).andExpect(status().isOk());
        }
        assertEquals(0, store.count(RateLimitBucket.LOGIN, "203.0.113.13"));
        for (int i = 0; i < 5; i++) {
            login("203.0.113.13", "nobody@example.com", "whatever1").andExpect(status().isBadRequest());
        }
    }

    // ------------------------------------------------------------------ admin login

    @Test
    void adminLoginWorksNormallyWhenNotRateLimited() throws Exception {
        adminLogin("203.0.113.20", "admin@example.com", ADMIN_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").exists());
    }

    @Test
    void fiveFailedAdminLoginsAreAllowedAndTheSixthIsRateLimited() throws Exception {
        for (int i = 1; i <= 5; i++) {
            adminLogin("203.0.113.21", "admin@example.com", "wrong-" + i)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value(BAD_CREDENTIALS));
        }
        adminLogin("203.0.113.21", "admin@example.com", "wrong-6")
                .andExpect(status().isTooManyRequests())
                .andExpect(content().json("{\"error\":\"" + LOGIN_LIMITED + "\"}", true));
    }

    @Test
    void theAdminLimitIsTwentyFourHoursAndTheCorrectPasswordDoesNotBypassIt() throws Exception {
        for (int i = 0; i < 5; i++) {
            adminLogin("203.0.113.22", "admin@example.com", "wrong-password").andExpect(status().isBadRequest());
        }
        adminLogin("203.0.113.22", "admin@example.com", ADMIN_PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.token").doesNotExist());

        clock.advance(Duration.ofHours(23).plusMinutes(59));
        adminLogin("203.0.113.22", "admin@example.com", ADMIN_PASSWORD).andExpect(status().isTooManyRequests());

        clock.advance(Duration.ofMinutes(1));
        adminLogin("203.0.113.22", "admin@example.com", ADMIN_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void theAdminRateLimitMessageNeverRevealsWhetherTheAdminEmailExists() throws Exception {
        for (int i = 0; i < 5; i++) {
            adminLogin("203.0.113.23", "admin@example.com", "wrong-password");
        }
        String forRealEmail = adminLogin("203.0.113.23", "admin@example.com", "x").andExpect(status().isTooManyRequests())
                .andReturn().getResponse().getContentAsString();
        String forOtherEmail = adminLogin("203.0.113.23", "not-the-admin@example.com", "x").andExpect(status().isTooManyRequests())
                .andReturn().getResponse().getContentAsString();
        assertEquals(forRealEmail, forOtherEmail);
        assertFalse(forRealEmail.toLowerCase().contains("admin"));
    }

    @Test
    void successfulAdminLoginsDoNotUseUpTheAdminAllowance() throws Exception {
        for (int i = 0; i < 8; i++) {
            adminLogin("203.0.113.24", "admin@example.com", ADMIN_PASSWORD).andExpect(status().isOk());
        }
        assertEquals(0, store.count(RateLimitBucket.ADMIN_LOGIN, "203.0.113.24"));
    }

    @Test
    void adminAndNormalLoginLimitsAreIndependent() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("203.0.113.25", "nobody@example.com", "whatever1");
        }
        login("203.0.113.25", "nobody@example.com", "whatever1").andExpect(status().isTooManyRequests());
        adminLogin("203.0.113.25", "admin@example.com", ADMIN_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void anAlreadyIssuedAdminTokenKeepsWorkingWhileLoginIsRateLimited() throws Exception {
        String token = adminJwtService.issue();
        for (int i = 0; i < 6; i++) {
            adminLogin("203.0.113.26", "admin@example.com", "wrong-password");
        }
        mvc.perform(get("/api/admin/auth/me").with(from("203.0.113.26")).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("admin@example.com"));
    }

    // ------------------------------------------------------------------ signup

    @Test
    void fiveSignupsAreAllowedAndTheSixthIsRateLimited() throws Exception {
        when(users.save(any(AppUser.class))).thenAnswer(inv -> {
            AppUser a = inv.getArgument(0);
            a.id = UUID.randomUUID();
            return a;
        });
        for (int i = 1; i <= 5; i++) {
            signup("203.0.113.30", "new" + i + "@example.com", "newuser" + i, PASSWORD)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").exists());
        }
        signup("203.0.113.30", "new6@example.com", "newuser6", PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().json("{\"error\":\"" + SIGNUP_LIMITED + "\"}", true));
        verify(users, times(5)).save(any(AppUser.class));
    }

    @Test
    void signupAttemptsCountWhateverTheirOutcome() throws Exception {
        for (int i = 1; i <= 5; i++) {
            signup("203.0.113.31", "bad" + i + "@example.com", "baduser" + i, "short").andExpect(status().isBadRequest());
        }
        signup("203.0.113.31", "valid@example.com", "validuser", PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void theSignupLimitLiftsAfterOneHour() throws Exception {
        for (int i = 0; i < 5; i++) {
            signup("203.0.113.32", "x" + i + "@example.com", "x" + i, "short");
        }
        signup("203.0.113.32", "x9@example.com", "x9", "short").andExpect(status().isTooManyRequests());
        clock.advance(Duration.ofHours(1));
        signup("203.0.113.32", "x9@example.com", "x9", "short").andExpect(status().isBadRequest());
    }

    @Test
    void signupAndLoginAllowancesAreIndependent() throws Exception {
        for (int i = 0; i < 5; i++) {
            signup("203.0.113.33", "y" + i + "@example.com", "y" + i, "short");
        }
        signup("203.0.113.33", "y9@example.com", "y9", "short").andExpect(status().isTooManyRequests());
        login("203.0.113.33", "nobody@example.com", "whatever1").andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ demo start

    @Test
    void tenDemoStartsAreAllowedAndTheEleventhIsRateLimited() throws Exception {
        when(seeder.createDemoSession()).thenAnswer(inv -> demoUser());
        for (int i = 1; i <= 10; i++) {
            startDemo("203.0.113.40")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.token").exists())
                    .andExpect(jsonPath("$.user.isDemo").value(true));
        }
        startDemo("203.0.113.40")
                .andExpect(status().isTooManyRequests())
                .andExpect(content().json("{\"error\":\"" + DEMO_LIMITED + "\"}", true));
        verify(seeder, times(10)).createDemoSession();
    }

    @Test
    void theDemoLimitLiftsAfterOneHour() throws Exception {
        when(seeder.createDemoSession()).thenAnswer(inv -> demoUser());
        for (int i = 0; i < 10; i++) {
            startDemo("203.0.113.41").andExpect(status().isCreated());
        }
        startDemo("203.0.113.41").andExpect(status().isTooManyRequests());
        clock.advance(Duration.ofHours(1));
        startDemo("203.0.113.41").andExpect(status().isCreated());
    }

    @Test
    void demoStartsThatFailDoNotUseUpTheAllowance() throws Exception {
        when(seeder.createDemoSession()).thenThrow(new RuntimeException("boom: connection reset"));
        for (int i = 0; i < 15; i++) {
            startDemo("203.0.113.42")
                    .andExpect(status().isInternalServerError())
                    .andExpect(content().json("{\"error\":\"Unexpected server error\"}", true));
        }
        assertEquals(0, store.count(RateLimitBucket.DEMO_START, "203.0.113.42"));

        doAnswer(inv -> demoUser()).when(seeder).createDemoSession();
        for (int i = 0; i < 10; i++) {
            startDemo("203.0.113.42").andExpect(status().isCreated());
        }
        startDemo("203.0.113.42").andExpect(status().isTooManyRequests());
    }

    // ------------------------------------------------------------------ authentication / authorization untouched

    @Test
    void rateLimitingDoesNotBypassAuthenticationOnProtectedEndpoints() throws Exception {
        mvc.perform(get("/api/auth/me").with(from("203.0.113.50")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Authentication required"));
        mvc.perform(get("/api/auth/me").with(from("203.0.113.50")).header("Authorization", "Bearer not-a-real-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aNormalUserTokenStillWorksForNormalEndpointsAndIsStillRejectedByAdminEndpoints() throws Exception {
        AppUser user = knownUser();
        when(users.findById(user.id)).thenReturn(Optional.of(user));
        String token = jwtService.issue(user.id);

        mvc.perform(get("/api/auth/me").with(from("203.0.113.51")).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/admin/auth/me").with(from("203.0.113.51")).header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aDemoSessionTokenCannotReachAdminApisEvenThoughDemoStartIsRateLimitedAndPublic() throws Exception {
        AppUser demo = demoUser();
        when(seeder.createDemoSession()).thenReturn(demo);
        when(users.findById(demo.id)).thenReturn(Optional.of(demo));

        String token = startDemo("203.0.113.52").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");

        mvc.perform(get("/api/admin/auth/me").with(from("203.0.113.52")).header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").with(from("203.0.113.52")).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.isDemo").value(true));
    }
}
