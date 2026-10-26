package com.timeflow.http;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AuthController;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.JwtService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * TIMEFLOW-FIX-30 Stage 2: the normal-user login pipeline must reject a temporarily banned or
 * disabled account, let a ban that has already expired through automatically, and record
 * lastLoginAt on a successful login. Same @WebMvcTest + mocked-repository style as the existing,
 * unmodified AuthenticationHttpTest (Fix-29) - kept in its own file so that file needs no edits
 * at all for this stage.
 */
@WebMvcTest(controllers = {AuthController.class})
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=blocked-account-http-test-jwt-secret-01234",
        "app.jwt.expiry-minutes=60"
})
class AuthenticationBlockedAccountHttpTest {

    @Autowired
    MockMvc mvc;

    @MockBean
    UserRepository users;

    private AppUser userWithPassword(String rawPassword) {
        AppUser u = new AppUser("user@example.com", "someuser", new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(rawPassword));
        u.id = UUID.randomUUID();
        return u;
    }

    private String loginBody(String password) {
        return "{\"emailOrUsername\":\"user@example.com\",\"password\":\"" + password + "\"}";
    }

    @Test
    void temporarilyBannedUserCannotLogInWhileBanIsActive() throws Exception {
        AppUser u = userWithPassword("correct-password1");
        Instant bannedUntil = Instant.now().plus(1, ChronoUnit.HOURS);
        u.bannedUntil = bannedUntil;
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.of(u));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("correct-password1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("This account is temporarily banned until " + bannedUntil + "."));
        verify(users, never()).save(any());
    }

    @Test
    void disabledUserCannotLogIn() throws Exception {
        AppUser u = userWithPassword("correct-password1");
        u.disabled = true;
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.of(u));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("correct-password1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("This account has been disabled. Contact support if you believe this is a mistake."));
        verify(users, never()).save(any());
    }

    @Test
    void wrongPasswordOnABannedAccountStillJustSaysInvalidCredentials() throws Exception {
        // Security: never reveal ban/disable status to someone who doesn't even have the
        // correct password.
        AppUser u = userWithPassword("correct-password1");
        u.bannedUntil = Instant.now().plus(1, ChronoUnit.HOURS);
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.of(u));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("totally-wrong-password")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid email or password. Please check your details and try again."));
    }

    @Test
    void expiredBanNoLongerBlocksLoginAndUpdatesLastLogin() throws Exception {
        AppUser u = userWithPassword("correct-password1");
        u.bannedUntil = Instant.now().minus(1, ChronoUnit.HOURS); // already expired
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.of(u));
        when(users.save(any())).thenAnswer(inv -> inv.getArgument(0));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("correct-password1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").exists());

        ArgumentCaptor<AppUser> saved = ArgumentCaptor.forClass(AppUser.class);
        verify(users).save(saved.capture());
        assertNotNullLastLoginCloseToNow(saved.getValue());
    }

    @Test
    void activeUserSuccessfulLoginRecordsLastLoginTimestamp() throws Exception {
        AppUser u = userWithPassword("correct-password1");
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.of(u));
        when(users.save(any())).thenAnswer(inv -> inv.getArgument(0));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("correct-password1")))
                .andExpect(status().isOk());

        ArgumentCaptor<AppUser> saved = ArgumentCaptor.forClass(AppUser.class);
        verify(users).save(saved.capture());
        assertNotNullLastLoginCloseToNow(saved.getValue());
    }

    private void assertNotNullLastLoginCloseToNow(AppUser saved) {
        org.junit.jupiter.api.Assertions.assertNotNull(saved.lastLoginAt);
        long secondsAgo = java.time.Duration.between(saved.lastLoginAt, Instant.now()).getSeconds();
        org.junit.jupiter.api.Assertions.assertTrue(secondsAgo < 10, "lastLoginAt should be set to approximately now");
    }
}
