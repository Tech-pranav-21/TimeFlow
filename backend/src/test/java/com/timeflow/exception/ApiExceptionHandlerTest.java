package com.timeflow.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;

/**
 * Issue 18, requirement E: once a caller is authenticated, a forbidden operation
 * must still resolve to 403 - not 401 - and use the app's normal {"error": "..."}
 * shape rather than the exception's own (potentially internal) message.
 *
 * SecurityConfig's new AuthenticationEntryPoint (see AuthenticationHttpTest) only
 * changes the "not authenticated at all" path; it does not touch this handler, which
 * is what the app actually uses whenever authenticated-but-forbidden access is
 * rejected via AccessDeniedException (see ApiSupport.me()). Exercised here at the
 * unit level, directly against the handler, since no currently-reachable HTTP
 * endpoint triggers it under this app's authorization rules - cross-user ownership
 * checks (see OwnershipHttpTest) deliberately respond 404, not 403, so as not to
 * confirm to a caller that a resource they don't own exists.
 */
class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void accessDeniedExceptionMapsTo403WithGenericMessage() {
        ResponseEntity<?> response = handler.denied(new AccessDeniedException("some internal detail"));

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals(Map.of("error", "Access denied"), response.getBody());
    }

    // ---- Issue 25 ----

    @Test
    void unexpectedExceptionMapsTo500WithGenericMessage() {
        ResponseEntity<?> response = handler.other(
                new IllegalStateException("jdbc:postgresql://db.internal:5432/timeflow password=hunter2"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(Map.of("error", "Unexpected server error"), response.getBody());
    }

    @Test
    void illegalArgumentExceptionWithoutMessageStillMapsTo400() {
        // Map.of() rejects null values, so a message-less exception must not blow up the handler.
        ResponseEntity<?> response = handler.bad(new IllegalArgumentException());

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(Map.of("error", "Invalid request"), response.getBody());
    }

    @Test
    void dateTimeParseExceptionMapsTo400WithFixedMessageNotTheJdkMessage() {
        // The JDK message for this input mentions java.time.format.Parsed / TemporalAccessor.
        DateTimeParseException ex = assertThrows(DateTimeParseException.class, () -> YearMonth.parse("2026-13"));

        ResponseEntity<?> response = handler.badDateTime(ex);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(Map.of("error", "Invalid date or time format"), response.getBody());
    }
}
