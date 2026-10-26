package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.DemoController;
import com.timeflow.demo.DemoDataSeeder;
import com.timeflow.demo.DemoDisabledException;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.JwtService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * TIMEFLOW-FIX-30 Stage 10: what a visitor sees when an administrator has turned the public demo off. Same
 * {@code @WebMvcTest} style as DemoSessionHttpTest (unchanged): the seeder is a mock that throws what the real one
 * throws when the setting is off (the real refusal is DemoDataSeederSettingsTest's), so this file proves only the HTTP
 * contract - an anonymous caller gets a clear 403, no token, no user, and no internal detail.
 */
@WebMvcTest(controllers = {DemoController.class})
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=demo-disabled-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60"
})
class DemoDisabledHttpTest {

    @Autowired
    MockMvc mvc;

    @MockBean
    UserRepository users;

    @MockBean
    DemoDataSeeder seeder;

    private static AppUser seededDemoUser() {
        AppUser u = new AppUser("demo-" + UUID.randomUUID() + "@timeflow.demo", "demo-" + UUID.randomUUID(), "$2a$10$unusable");
        u.id = UUID.randomUUID();
        u.isDemo = true;
        Instant now = Instant.now();
        u.demoExpiresAt = now.plus(2, ChronoUnit.HOURS);
        u.demoLastActivityAt = now;
        return u;
    }

    @Test
    void startIsRefusedWith403AndAClearMessageAndNoTokenWhenTheDemoIsDisabled() throws Exception {
        when(seeder.createDemoSession()).thenThrow(new DemoDisabledException());

        String body = mvc.perform(post("/api/demo/start"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value(DemoDisabledException.MESSAGE))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andExpect(jsonPath("$.user").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        JsonNode json = new ObjectMapper().readTree(body);
        assertEquals(1, json.size(), "the body is exactly {\"error\": ...}");
    }

    @Test
    void theRefusalIsAnAnswerToAnAnonymousCallerNotAnAuthenticationFailure() throws Exception {
        when(seeder.createDemoSession()).thenThrow(new DemoDisabledException());

        // No Authorization header: the endpoint stays public, so the visitor gets the explanation, not a 401.
        mvc.perform(post("/api/demo/start")).andExpect(status().isForbidden());
    }

    @Test
    void theRefusalLeaksNothingAboutTheServerOrTheSetting() throws Exception {
        when(seeder.createDemoSession()).thenThrow(new DemoDisabledException());

        String body = mvc.perform(post("/api/demo/start")).andReturn().getResponse().getContentAsString().toLowerCase();

        for (String word : List.of("exception", "stack", "com.timeflow", "setting", "administrator", "admin", "database", "sql")) {
            assertFalse(body.contains(word), "body mentions '" + word + "': " + body);
        }
    }

    @Test
    void onceTheDemoIsEnabledAgainTheVeryNextStartWorks() throws Exception {
        when(seeder.createDemoSession()).thenThrow(new DemoDisabledException()).thenReturn(seededDemoUser());

        mvc.perform(post("/api/demo/start")).andExpect(status().isForbidden());
        mvc.perform(post("/api/demo/start"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").exists())
                .andExpect(jsonPath("$.user.isDemo").value(true));

        verify(seeder, times(2)).createDemoSession();
    }
}
