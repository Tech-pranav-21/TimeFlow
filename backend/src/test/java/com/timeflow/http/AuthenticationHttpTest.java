package com.timeflow.http;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AuthController;
import com.timeflow.controller.HealthController;
import com.timeflow.controller.TaskController;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.*;
import com.timeflow.security.JwtAuthenticationFilter;
import com.timeflow.security.JwtService;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Real HTTP tests of the authentication pipeline:
 * request -&gt; Spring Security filter chain -&gt; JwtAuthenticationFilter -&gt; controller.
 *
 * Uses a {@code @WebMvcTest} slice with the real {@link SecurityConfig},
 * {@link JwtAuthenticationFilter} and {@link JwtService} beans wired in, and the
 * repositories mocked. No database is involved: this exercises the actual servlet
 * filter chain and MockMvc dispatch, not just the controller method in isolation.
 */
@WebMvcTest(controllers = {TaskController.class, AuthController.class, HealthController.class})
// SecurityConfig must be imported explicitly (plain @Configuration classes are not
// auto-included by @WebMvcTest). JwtService must be imported too (it's a @Service,
// also not auto-included) since JwtAuthenticationFilter depends on it.
// JwtAuthenticationFilter itself does NOT need to be imported: @WebMvcTest's
// WebMvcTypeExcludeFilter auto-includes any jakarta.servlet.Filter bean it finds via
// component scanning, and JwtAuthenticationFilter (a @Component extending
// OncePerRequestFilter) matches that rule already - importing it again here would
// register the same bean twice and fail context startup.
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=http-test-jwt-secret-value-0123456789ABCDEF",
        "app.jwt.expiry-minutes=60"
})
class AuthenticationHttpTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtService jwtService;

    @MockBean
    UserRepository users;

    @MockBean
    TaskRepository tasks;

    @MockBean
    CategoryRepository categories;

    @MockBean
    RoadmapTopicRepository topics;

    @MockBean
    LearningAreaRepository areas;

    @Test
    void healthEndpointRequiresNoAuthentication() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    void loginIsReachableWithoutAToken() throws Exception {
        // permitAll endpoint: a request with no Authorization header must still reach
        // the controller (and fail for business reasons, not be blocked by security).
        when(users.findByEmailIgnoreCaseOrUsernameIgnoreCase(any(), any())).thenReturn(Optional.empty());
        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emailOrUsername\":\"nobody@example.com\",\"password\":\"whatever1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid email or password. Please check your details and try again."));
    }

    @Test
    void signupIsReachableWithoutAToken() throws Exception {
        // Same permitAll guarantee as login (Issue 18, requirement G): a request with
        // no Authorization header still reaches AuthController and fails for a
        // business/validation reason (password too short), not a security block.
        mvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@example.com\",\"username\":\"newuser\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void protectedEndpointRejectsRequestWithNoAuthorizationHeader() throws Exception {
        // Issue 18 fix: SecurityConfig now registers a custom AuthenticationEntryPoint
        // (see SecurityConfig#authenticationEntryPoint), so an unauthenticated request
        // to a protected endpoint gets the standard HTTP 401 - not Spring Security's
        // default Http403ForbiddenEntryPoint fallback - with the app's normal
        // {"error": "..."} JSON body rather than an empty one.
        mvc.perform(get("/api/tasks"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Authentication required"));
        verifyNoInteractions(tasks);
    }

    @Test
    void protectedEndpointRejectsGarbageToken() throws Exception {
        // Malformed token (not valid JWT structure at all) -> JwtService.userId throws,
        // JwtAuthenticationFilter clears the context, AuthorizationFilter denies ->
        // the same 401 path as a missing token.
        mvc.perform(get("/api/tasks").header("Authorization", "Bearer not-a-real-jwt"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(tasks);
    }

    @Test
    void protectedEndpointRejectsTokenWithInvalidSignature() throws Exception {
        // Well-formed, unexpired JWT, but signed with a different key than the app
        // context uses - JJWT's SignatureException, caught by the same generic
        // catch in JwtAuthenticationFilter as any other invalid-token case -> 401.
        UUID userId = UUID.randomUUID();
        JwtService wrongKeyIssuer = new JwtService("a-completely-different-jwt-secret-0123456789AB", 60);
        String wrongSignatureToken = wrongKeyIssuer.issue(userId);

        mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + wrongSignatureToken))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(tasks);
    }

    @Test
    void protectedEndpointRejectsExpiredToken() throws Exception {
        UUID userId = UUID.randomUUID();
        // Same secret as the app context, but issued already-expired.
        JwtService expiredIssuer = new JwtService("http-test-jwt-secret-value-0123456789ABCDEF", -1);
        String expiredToken = expiredIssuer.issue(userId);

        mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Authentication required"));
        verifyNoInteractions(tasks);
    }

    @Test
    void protectedEndpointRejectsTokenForDeletedOrUnknownUser() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtService.issue(userId);
        when(users.findById(userId)).thenReturn(Optional.empty());

        mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(tasks);
    }

    @Test
    void databaseFailureWhileLoadingTheUserIsA500NotA401() throws Exception {
        // Issue 25: the filter used to swallow *every* exception from the user lookup, so an
        // infrastructure failure (database down) was answered 401 - and the frontend's fetchApi
        // clears the stored session on any 401, signing every user out during an outage. A
        // validly signed token whose user cannot be loaded because of a server fault is a 500
        // (generic body, no connection details); the invalid-token cases above stay 401.
        UUID userId = UUID.randomUUID();
        String token = jwtService.issue(userId);
        when(users.findById(userId)).thenThrow(new DataAccessResourceFailureException("Connection to db.internal:5432 refused"));

        mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + token))
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("{\"error\":\"Unexpected server error\"}", true));
        verifyNoInteractions(tasks);
    }

    @Test
    void protectedEndpointAcceptsRequestWithValidToken() throws Exception {
        AppUser user = new AppUser("user@example.com", "someuser", "hash");
        user.id = UUID.randomUUID();
        String token = jwtService.issue(user.id);
        when(users.findById(user.id)).thenReturn(Optional.of(user));
        when(tasks.findByUserIdOrderByDateAscTimeAsc(user.id)).thenReturn(java.util.List.of());

        mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }
}
