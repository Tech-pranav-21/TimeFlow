package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AuthController;
import com.timeflow.controller.TaskController;
import com.timeflow.entity.AppUser;
import com.timeflow.exception.ApiExceptionHandler;
import com.timeflow.repository.*;
import com.timeflow.security.JwtService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * HTTP-level tests that error responses use ApiExceptionHandler's plain
 * {"error": "..."} shape and never leak stack traces, exception class names, or
 * other internals - through the real dispatch/exception-resolution pipeline, not by
 * inspecting ApiExceptionHandler in isolation.
 *
 * Issue 25 extends this class to the rest of the error-handling audit: unexpected
 * exceptions (500), database/constraint failures, client input errors that used to be
 * reported as 500 (bad date, malformed JSON, wrong method / media type, unknown route),
 * the authenticated-but-forbidden 403 path, and what ApiExceptionHandler writes to the
 * server log (stack traces kept for real faults; rejected values never logged).
 * The existing 401/403/404/400 semantics from Issues 8, 18 and 19 are asserted unchanged.
 */
@WebMvcTest(controllers = {TaskController.class, AuthController.class})
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=http-test-jwt-secret-value-0123456789ABCDEF",
        "app.jwt.expiry-minutes=60"
})
class ErrorResponseHttpTest {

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

    AppUser user;
    String token;

    // Captures everything logged (INFO and above) while a test runs, from any logger.
    private ch.qos.logback.classic.Logger rootLogger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setup() {
        user = new AppUser("errors@example.com", "erroruser", "hash");
        user.id = UUID.randomUUID();
        token = jwtService.issue(user.id);
        when(users.findById(user.id)).thenReturn(Optional.of(user));

        rootLogger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        logs = new ListAppender<>();
        logs.start();
        rootLogger.addAppender(logs);
    }

    @AfterEach
    void detachLogCapture() {
        rootLogger.detachAppender(logs);
        logs.stop();
    }

    /** Everything logged so far: formatted messages plus any attached exception with its stack trace. */
    private String loggedText() {
        StringBuilder sb = new StringBuilder();
        for (ILoggingEvent event : logs.list) {
            sb.append(event.getFormattedMessage()).append('\n');
            if (event.getThrowableProxy() != null) {
                sb.append(ThrowableProxyUtil.asString(event.getThrowableProxy())).append('\n');
            }
        }
        return sb.toString();
    }

    private static void assertNoInternalsIn(String body) {
        for (String forbidden : List.of("Exception", "java.", "javax.", "jakarta.", "com.timeflow", "org.springframework",
                "com.fasterxml", "org.hibernate", "org.postgresql", "\tat ", "stackTrace", "SQL", "jdbc")) {
            assertFalse(body.contains(forbidden), "response body must not contain '" + forbidden + "': " + body);
        }
    }

    @Test
    void missingEntityReturnsGenericNotFoundOnly() throws Exception {
        UUID missingId = UUID.randomUUID();
        when(tasks.findByIdAndUserId(missingId, user.id)).thenReturn(Optional.empty());

        mvc.perform(delete("/api/tasks/" + missingId).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                // Strict match: nothing beyond the single generic "error" key is present.
                .andExpect(content().json("{\"error\":\"Not found\"}", true));
    }

    @Test
    void malformedPathVariableDoesNotLeakInternals() throws Exception {
        // Issue 19 fix: "not-a-uuid" fails @PathVariable UUID conversion with
        // MethodArgumentTypeMismatchException. ApiExceptionHandler now has a specific
        // handler for it (folded into "bad", alongside IllegalArgumentException),
        // so this resolves to 400 - a client syntax error - instead of falling
        // through to the generic 500 handler as it did before this fix. The
        // controller is never reached (bad request never gets that far), so the
        // repository is untouched, same as before.
        mvc.perform(put("/api/tasks/not-a-uuid")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"Invalid UUID value for parameter 'id'\"}", true));
        verifyNoInteractions(tasks);
    }

    @Test
    void validationErrorMessageIsTheDeveloperAuthoredMessageNotAStackTrace() throws Exception {
        // title is required by TaskController.req(): confirms IllegalArgumentException
        // messages surfaced to the client are hand-written validation text, not
        // exception internals - through a real request, not a direct method call.
        mvc.perform(post("/api/tasks")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-09-20\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"title is required\"}", true));
    }

    @Test
    void unauthenticatedRequestBodyContainsNoApplicationErrorDetails() throws Exception {
        // Rejected below the controller/ApiExceptionHandler layer entirely (see
        // AuthenticationHttpTest) - handled instead by SecurityConfig's
        // AuthenticationEntryPoint, which writes the same plain {"error": "..."}
        // shape as ApiExceptionHandler, with a fixed generic message and no request-
        // or exception-derived detail that could leak data.
        mvc.perform(get("/api/tasks"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"error\":\"Authentication required\"}", true));
        verifyNoInteractions(tasks);
    }

    // ---------------------------------------------------------------------------------
    // Issue 25
    // ---------------------------------------------------------------------------------

    @Test
    void authenticatedButForbiddenRequestReturns403InTheAppErrorShape() throws Exception {
        // 403 over real HTTP (previously only unit-tested). An authenticated caller whose
        // principal is not an AppUser reaches TaskController, ApiSupport.me() throws
        // AccessDeniedException, and ApiExceptionHandler answers 403 with a fixed message -
        // not 401 (Issue 18) and not the exception's own text.
        mvc.perform(get("/api/tasks").with(SecurityMockMvcRequestPostProcessors.user("not-an-app-user")))
                .andExpect(status().isForbidden())
                .andExpect(content().json("{\"error\":\"Access denied\"}", true));
        verifyNoInteractions(tasks);
    }

    @Test
    void unexpectedExceptionReturnsGeneric500WithNoInternalsAndIsLoggedWithStackTrace() throws Exception {
        // A genuine, unexpected fault deep in the request. Its message is deliberately full of
        // the kind of detail that must never reach a client.
        when(tasks.findByUserIdOrderByDateAscTimeAsc(user.id)).thenThrow(new IllegalStateException(
                "kaboom in com.timeflow.internal.SecretService (jdbc:postgresql://db.internal:5432/timeflow, password=hunter2)"));

        String body = mvc.perform(get("/api/tasks").header("Authorization", "Bearer " + token))
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("{\"error\":\"Unexpected server error\"}", true))
                .andReturn().getResponse().getContentAsString();

        assertNoInternalsIn(body);
        assertFalse(body.contains("kaboom"));
        assertFalse(body.contains("hunter2"));
        assertFalse(body.contains("db.internal"));

        // ...but the operator still gets the full diagnostic: ERROR level, exception attached
        // with its stack trace.
        ILoggingEvent event = logs.list.stream()
                .filter(e -> e.getLevel() == Level.ERROR && ApiExceptionHandler.class.getName().equals(e.getLoggerName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("expected an ERROR log event from ApiExceptionHandler"));
        assertNotNull(event.getThrowableProxy());
        assertEquals(IllegalStateException.class.getName(), event.getThrowableProxy().getClassName());
        assertTrue(ThrowableProxyUtil.asString(event.getThrowableProxy()).contains("kaboom"));
    }

    @Test
    void databaseConstraintFailureReturnsGeneric500WithoutSqlOrSchemaDetails() throws Exception {
        // What Spring Data / Hibernate raise for a unique-constraint failure: the message carries
        // the SQL text, constraint name and the conflicting key. Uses the same exception type the
        // real repository would throw at this boundary; the assertion is about what the client
        // is (not) told.
        when(tasks.save(any())).thenThrow(new DataIntegrityViolationException(
                "could not execute statement [ERROR: duplicate key value violates unique constraint \"tasks_pkey\"\n"
                        + "  Detail: Key (id)=(7f6c1e2a-0000-0000-0000-000000000000) already exists.] "
                        + "[insert into tasks (title,user_id,id) values (?,?,?)]"));

        String body = mvc.perform(post("/api/tasks")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\",\"date\":\"2026-09-20\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("{\"error\":\"Unexpected server error\"}", true))
                .andReturn().getResponse().getContentAsString();

        assertNoInternalsIn(body);
        for (String forbidden : List.of("constraint", "tasks_pkey", "insert", "Key (", "duplicate", "user_id")) {
            assertFalse(body.contains(forbidden), "response body must not contain '" + forbidden + "': " + body);
        }
    }

    @Test
    void invalidDateInBodyReturns400NotAn500() throws Exception {
        // LocalDate.parse throws DateTimeParseException, which is NOT an IllegalArgumentException,
        // so this used to fall through to the 500 catch-all.
        String body = mvc.perform(post("/api/tasks")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\",\"date\":\"not-a-date\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"Invalid date or time format\"}", true))
                .andReturn().getResponse().getContentAsString();

        assertNoInternalsIn(body);
        assertFalse(body.contains("not-a-date"));
        assertFalse(body.contains("could not be parsed"));
        verifyNoInteractions(tasks);
    }

    @Test
    void malformedJsonBodyReturns400WithoutJacksonDetails() throws Exception {
        String body = mvc.perform(post("/api/tasks")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": "))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"Malformed request body\"}", true))
                .andReturn().getResponse().getContentAsString();

        assertNoInternalsIn(body);
        assertFalse(body.contains("Source"));
        verifyNoInteractions(tasks);
    }

    @Test
    void wrongHttpMethodReturns405InTheAppErrorShape() throws Exception {
        // /api/tasks only maps GET and POST.
        mvc.perform(delete("/api/tasks").header("Authorization", "Bearer " + token))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().json("{\"error\":\"Method not allowed\"}", true));
        verifyNoInteractions(tasks);
    }

    @Test
    void anonymousWrongMethodOnPermitAllEndpointReturns405NotAn500() throws Exception {
        // /api/auth/login is permitAll, so an anonymous caller reaches Spring MVC's method
        // matching. This used to be an anonymously triggerable 500 (plus an ERROR stack trace).
        mvc.perform(get("/api/auth/login"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().json("{\"error\":\"Method not allowed\"}", true));
    }

    @Test
    void unsupportedContentTypeReturns415InTheAppErrorShape() throws Exception {
        mvc.perform(post("/api/tasks")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("title=x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().json("{\"error\":\"Unsupported media type\"}", true));
        verifyNoInteractions(tasks);
    }

    @Test
    void unknownRouteReturns404InTheAppErrorShape() throws Exception {
        mvc.perform(get("/api/does-not-exist").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"error\":\"Not found\"}", true));
    }

    @Test
    void anonymousRequestToPermittedButUnmappedPathReturns404NotAn500() throws Exception {
        // SecurityConfig permits /actuator/health, but this app has no actuator, so nothing is
        // mapped there. Common probe URL; it must not be a 500 (or leak an ERROR stack trace).
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"error\":\"Not found\"}", true));
    }

    @Test
    void validationFailureLogsFieldNamesButNeverTheRejectedValues() throws Exception {
        // MethodArgumentNotValidException's message embeds every rejected VALUE. Both of these
        // (an attempted password and an email address) used to be written to stderr in full by
        // e.printStackTrace(). The response contract is unchanged.
        mvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"username\":\"leaky\",\"password\":\"s3cr3t\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"error\":\"Invalid request\"}", true));

        String logged = loggedText();
        assertFalse(logged.contains("s3cr3t"), "attempted password must not be logged");
        assertFalse(logged.contains("not-an-email"), "rejected email must not be logged");
        assertTrue(logged.contains("password"), "the failing field name is still logged for diagnosis");
        verify(users, never()).save(any());
    }

    @Test
    void clientErrorsAreLoggedAsSingleWarnLinesWithoutStackTraces() throws Exception {
        UUID missingId = UUID.randomUUID();
        when(tasks.findByIdAndUserId(missingId, user.id)).thenReturn(Optional.empty());

        mvc.perform(delete("/api/tasks/" + missingId).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());

        ILoggingEvent event = logs.list.stream()
                .filter(e -> e.getLevel() == Level.WARN && ApiExceptionHandler.class.getName().equals(e.getLoggerName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("expected a WARN log event from ApiExceptionHandler"));
        assertTrue(event.getFormattedMessage().contains("404"));
        assertNull(event.getThrowableProxy(), "an expected 4xx must not dump a stack trace at WARN");
    }
}
