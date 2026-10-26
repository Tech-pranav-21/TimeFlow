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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * TIMEFLOW-FIX-30 Stage 1: with ADMIN_EMAIL / ADMIN_PASSWORD_HASH left unset (the out-of-the-box
 * default - see application.yml), admin login must fail safely rather than the app failing to
 * start or behaving inconsistently. This is what lets an existing Fix-29 deployment upgrade to
 * this stage with zero new required configuration.
 */
@WebMvcTest(controllers = {AdminAuthController.class})
// @WebMvcTest also auto-includes the normal-user JwtAuthenticationFilter here (it's a
// @Component, so @WebMvcTest's component scan pulls it in regardless of the controllers={}
// list above), and its constructor needs a UserRepository - hence the @MockBean below. It is
// otherwise unused: this controller has no repository dependency, and no test here exercises
// that filter's behavior.
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=unconfigured-admin-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60"
        // app.admin.email / app.admin.password-hash deliberately left at their application.yml
        // defaults (blank), rather than set here, to exercise exactly that default.
})
class AdminAuthUnconfiguredHttpTest {

    @Autowired
    MockMvc mvc;

    // TIMEFLOW-FIX-30 Stage 7: the controller under test now records audit events. This slice has no
    // database, so the audit service is a mock here; what it records is covered by
    // AdminAuditControllersTest and AdminAuditTrailHttpTest, and the SQL by PostgresAuditLogTest.
    @MockBean
    AuditLogService audit;

    @MockBean
    UserRepository users;

    @Test
    void loginAlwaysFailsWithTheSameGenericMessageWhenNoAdminIsConfigured() throws Exception {
        mvc.perform(post("/api/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"anyone@example.com\",\"password\":\"anything123\"}"))
                .andExpect(status().isBadRequest())
                // Identical response to a real admin account rejecting a wrong password -
                // callers cannot distinguish "wrong password" from "no admin configured here".
                .andExpect(jsonPath("$.error").value("Invalid email or password. Please check your details and try again."));
    }

    @Test
    void adminProtectedEndpointStaysUnreachableWhenNoAdminIsConfigured() throws Exception {
        mvc.perform(get("/api/admin/auth/me"))
                .andExpect(status().isUnauthorized());
    }
}
