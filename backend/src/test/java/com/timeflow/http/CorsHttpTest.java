package com.timeflow.http;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.HealthController;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * HTTP-level tests of the Issue 10 CORS behavior, exercised through the real
 * Spring Security CORS integration (SecurityConfig#cors + SecurityConfig#filterChain)
 * rather than by calling SecurityConfig.parseOrigins directly, as
 * SecurityConfigCorsTest already does at the unit level.
 */
@WebMvcTest(controllers = HealthController.class)
// JwtService/UserRepository are needed here even though this test is about CORS, not
// auth: @WebMvcTest's component scan auto-includes JwtAuthenticationFilter (it's a
// Filter bean) regardless of which controller the test targets, and that filter's
// constructor requires both.
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.cors.allowed-origins=https://allowed.example.com",
        "app.jwt.secret=http-test-jwt-secret-value-0123456789ABCDEF"
})
class CorsHttpTest {

    @Autowired
    MockMvc mvc;

    @MockBean
    UserRepository users;

    @Test
    void preflightFromConfiguredOriginIsAllowed() throws Exception {
        mvc.perform(options("/api/health")
                        .header(HttpHeaders.ORIGIN, "https://allowed.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://allowed.example.com"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
    }

    @Test
    void preflightFromUnconfiguredOriginIsRejected() throws Exception {
        mvc.perform(options("/api/health")
                        .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void simpleRequestFromUnconfiguredOriginIsRejectedBeforeReachingTheController() throws Exception {
        // Spring's DefaultCorsProcessor rejects a mismatched Origin for ordinary
        // (non-preflight) requests too, not only for preflight - verified against
        // spring-framework's DefaultCorsProcessor source.
        mvc.perform(get("/api/health").header(HttpHeaders.ORIGIN, "https://evil.example.com"))
                .andExpect(status().isForbidden());
    }

    @Test
    void simpleRequestFromConfiguredOriginSucceedsWithCorsHeaders() throws Exception {
        mvc.perform(get("/api/health").header(HttpHeaders.ORIGIN, "https://allowed.example.com"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://allowed.example.com"))
                .andExpect(jsonPath("$.status").value("ok"));
    }

    // Wildcard ("*") and blank app.cors.allowed-origins values are already verified
    // to be rejected (SecurityConfig.parseOrigins throws IllegalArgumentException) by
    // SecurityConfigCorsTest.wildcardAndBlankAreRejected(), which is what actually
    // runs during SecurityConfig#cors bean creation. Re-proving that a bad value
    // stops the whole application context from starting would need a heavier
    // WebApplicationContextRunner wired up with Spring Security's own
    // auto-configuration (HttpSecurity isn't a bean outside of that machinery); given
    // the validation logic itself is already deterministically covered, that extra
    // weight wasn't worth adding here.
}
