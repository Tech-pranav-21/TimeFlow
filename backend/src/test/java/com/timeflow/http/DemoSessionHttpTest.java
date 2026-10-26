package com.timeflow.http;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.DemoController;
import com.timeflow.demo.DemoDataSeeder;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.JwtService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * TIMEFLOW-FIX-30 Stage 3: HTTP-level tests for the public "Try Demo" entry point, {@code POST
 * /api/demo/start}. Same {@code @WebMvcTest} + real {@link SecurityConfig}/{@link JwtService}
 * style as AuthenticationHttpTest - {@link DemoDataSeeder} itself is mocked here (its own
 * seeding behavior is covered separately by DemoDataSeederTest), so this file only verifies the
 * HTTP contract: reachable with no credentials, issues a working token, and never leaks a
 * password hash.
 */
@WebMvcTest(controllers = {DemoController.class})
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=demo-start-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60"
})
class DemoSessionHttpTest {

    @Autowired
    MockMvc mvc;

    @MockBean
    UserRepository users;

    @MockBean
    DemoDataSeeder seeder;

    private AppUser seededDemoUser() {
        AppUser u = new AppUser("demo-" + UUID.randomUUID() + "@timeflow.demo", "demo-" + UUID.randomUUID(), "$2a$10$unusable");
        u.id = UUID.randomUUID();
        u.isDemo = true;
        Instant now = Instant.now();
        u.demoExpiresAt = now.plus(2, ChronoUnit.HOURS);
        u.demoLastActivityAt = now;
        return u;
    }

    @Test
    void startIsReachableWithNoAuthorizationHeaderAndReturnsATokenForANewIsolatedSession() throws Exception {
        when(seeder.createDemoSession()).thenReturn(seededDemoUser());

        mvc.perform(post("/api/demo/start"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").exists())
                .andExpect(jsonPath("$.user.isDemo").value(true))
                .andExpect(jsonPath("$.user.demoExpiresAt").exists())
                .andExpect(jsonPath("$.user.id").exists())
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());
    }

    @Test
    void eachCallCreatesItsOwnFreshlySeededSession() throws Exception {
        when(seeder.createDemoSession()).thenReturn(seededDemoUser(), seededDemoUser());

        mvc.perform(post("/api/demo/start")).andExpect(status().isCreated());
        mvc.perform(post("/api/demo/start")).andExpect(status().isCreated());

        verify(seeder, times(2)).createDemoSession();
    }

    @Test
    void ifSeedingFailsTheResponseIsTheGenericServerErrorNeverAnInternalDetail() throws Exception {
        when(seeder.createDemoSession()).thenThrow(new RuntimeException("boom: connection reset"));

        mvc.perform(post("/api/demo/start"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("{\"error\":\"Unexpected server error\"}", true));
    }
}
