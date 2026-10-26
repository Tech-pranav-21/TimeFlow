package com.timeflow.http;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.audit.AuditLogService;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminAuthController;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Real HTTP tests of the administrator authentication pipeline (TIMEFLOW-FIX-30 Stage 1):
 * request -&gt; Spring Security's admin filter chain (AdminSecurityConfig) -&gt;
 * AdminJwtAuthenticationFilter -&gt; AdminAuthController. Mirrors AuthenticationHttpTest's
 * approach for the normal-user pipeline: a real {@code @WebMvcTest} slice with the real
 * security beans wired in, no database involved.
 *
 * <p>{@code AuthenticationHttpTest} (unmodified by this change) already covers the normal-user
 * login/JWT pipeline continuing to work; this file covers the new admin pipeline only.
 */
@WebMvcTest(controllers = {AdminAuthController.class})
// SecurityConfig must be imported (adds @Order(2) to its chain, and supplies the
// PasswordEncoder, AuthenticationEntryPoint and CorsConfigurationSource beans that
// AdminSecurityConfig and AdminAuthController both depend on) alongside AdminSecurityConfig
// itself. JwtService and AdminJwtService are @Service beans, so - like in
// AuthenticationHttpTest - they are not auto-included by @WebMvcTest and must be imported too.
// AdminJwtAuthenticationFilter does NOT need to be imported: it is registered as a plain @Bean
// inside AdminSecurityConfig (deliberately not a @Component), so it only exists here because
// AdminSecurityConfig defines it - it is never auto-detected by @WebMvcTest's component scan.
// The normal-user JwtAuthenticationFilter, by contrast, IS a @Component, so @WebMvcTest pulls it
// into this slice's context regardless of the controllers={} list above - and its constructor
// needs a UserRepository, hence the @MockBean below (unused otherwise: this controller has no
// repository dependency of its own, and no test here exercises that filter's behavior - it only
// needs to exist so the context can be built at all).
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-http-test-jwt-secret-value-0123456789AB",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class AdminAuthenticationHttpTest {

    static final String KNOWN_PASSWORD = "correct-horse-battery-staple";

    // app.admin.password-hash must be a real BCrypt hash (AdminAuthController only ever verifies
    // via PasswordEncoder#matches - it never compares a plaintext password). BCryptPasswordEncoder
    // salts every call, and @TestPropertySource values must be compile-time constants, so the
    // hash is computed once at context-start with the same encoder bean the app itself uses,
    // via @DynamicPropertySource, rather than a pasted-in literal.
    @DynamicPropertySource
    static void adminCredentials(DynamicPropertyRegistry registry) {
        registry.add("app.admin.password-hash", () -> new BCryptPasswordEncoder().encode(KNOWN_PASSWORD));
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminJwtService adminJwtService;

    // TIMEFLOW-FIX-30 Stage 7: the controller under test now records audit events. This slice has no
    // database, so the audit service is a mock here; what it records is covered by
    // AdminAuditControllersTest and AdminAuditTrailHttpTest, and the SQL by PostgresAuditLogTest.
    @MockBean
    AuditLogService audit;

    @MockBean
    UserRepository users;

    @Test
    void loginEndpointIsPubliclyReachable() throws Exception {
        // No Authorization header at all - if /login required one, this would come back 401.
        // It comes back 400 instead (bad credentials), proving the endpoint itself is
        // permitAll, exactly as an admin login page needs it to be.
        mvc.perform(post("/api/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@example.com\",\"password\":\"whatever1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid email or password. Please check your details and try again."));
    }

    @Test
    void validAdminCredentialsAuthenticate() throws Exception {
        mvc.perform(post("/api/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"admin@example.com\",\"password\":\"" + KNOWN_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").exists())
                // The response carries a token only - never the configured email, the password
                // hash, or anything else that would expose the admin's backend configuration.
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void wrongPasswordIsRejectedWithGenericMessage() throws Exception {
        mvc.perform(post("/api/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"admin@example.com\",\"password\":\"totally-wrong\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid email or password. Please check your details and try again."));
    }

    @Test
    void wrongEmailIsRejectedWithTheSameGenericMessage() throws Exception {
        // Same error, same status as a wrong password above - a caller cannot tell from the
        // response which part was wrong, or whether an admin account exists at all.
        mvc.perform(post("/api/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"someone-else@example.com\",\"password\":\"" + KNOWN_PASSWORD + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid email or password. Please check your details and try again."));
    }

    @Test
    void adminProtectedEndpointRejectsRequestWithNoAuthorizationHeader() throws Exception {
        mvc.perform(get("/api/admin/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Authentication required"));
    }

    @Test
    void adminProtectedEndpointRejectsGarbageToken() throws Exception {
        mvc.perform(get("/api/admin/auth/me").header("Authorization", "Bearer not-a-real-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminProtectedEndpointRejectsANormalUserToken() throws Exception {
        // A normal user's own, validly-signed JWT (JwtService#issue - what AuthController hands
        // out on login) must not work here: an authenticated normal user cannot reach an
        // admin-only endpoint simply by calling it with their own token.
        JwtService userJwt = new JwtService("admin-http-test-jwt-secret-value-0123456789AB", 60);
        String normalUserToken = userJwt.issue(UUID.randomUUID());

        mvc.perform(get("/api/admin/auth/me").header("Authorization", "Bearer " + normalUserToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminProtectedEndpointRejectsExpiredAdminToken() throws Exception {
        AdminJwtService expiredIssuer = new AdminJwtService(
                new JwtService("admin-http-test-jwt-secret-value-0123456789AB", 60), -1);
        String expiredToken = expiredIssuer.issue();

        mvc.perform(get("/api/admin/auth/me").header("Authorization", "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatedAdministratorCanAccessAdminProtectedEndpoint() throws Exception {
        String token = adminJwtService.issue();

        mvc.perform(get("/api/admin/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("admin@example.com"))
                // The password hash is never returned, even to an authenticated admin.
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void logoutRequiresAnAdminTokenLikeEveryOtherAdminEndpoint() throws Exception {
        mvc.perform(post("/api/admin/auth/logout"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatedAdministratorCanLogOut() throws Exception {
        String token = adminJwtService.issue();

        mvc.perform(post("/api/admin/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
    }
}
