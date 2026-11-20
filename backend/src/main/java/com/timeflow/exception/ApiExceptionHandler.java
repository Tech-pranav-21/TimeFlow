package com.timeflow.exception;

import com.timeflow.demo.DemoDisabledException;
import com.timeflow.settings.SettingsValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

/**
 * Maps exceptions to the API's single error shape, {"error": "<message>"}.
 *
 * <p>Client vs. server separation (Issue 25):
 * <ul>
 *   <li>The client only ever receives a fixed or developer-authored message - never an
 *       exception class name, package, stack trace, SQL, or a framework/Jackson message.</li>
 *   <li>The server log keeps the diagnostics operators need: the full exception with stack
 *       trace at ERROR for real server faults (500), and a single WARN line for client
 *       errors (4xx). Client-error stack traces are only emitted at DEBUG, and only for
 *       exception types whose message is already safe to show the client.</li>
 *   <li>Logging goes through SLF4J (so levels/format/routing are configurable) rather than
 *       {@code printStackTrace()}.</li>
 * </ul>
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(NoSuchElementException.class)
    ResponseEntity<?> notFound(NoSuchElementException e) {
        log.debug("Not-found detail", e);
        return clientError(HttpStatus.NOT_FOUND, "Not found", e);
    }

    // IllegalArgumentException already covers both hand-authored validation
    // messages (e.g. "title is required") and the JDK's own UUID.fromString()
    // failures for manually-parsed UUID values - ApiSupport.uuid() (used for
    // every optional UUID field inside a JSON request body, e.g. categoryId,
    // taskId, timetableEntryId, roadmapTopicId, learningAreaId) and
    // RoadmapController's roadmapId both already surface as 400 today, so
    // malformed UUIDs *inside a request body* were never the problem.
    //
    // MethodArgumentTypeMismatchException is added here for Issue 19. It's
    // what Spring throws when it cannot convert a @PathVariable or
    // @RequestParam value to the type the controller method declares - in
    // this app, that only ever means UUID.fromString() failed while binding
    // the URL segment of a "/{id}"-style endpoint (e.g. PUT
    // /api/tasks/not-a-uuid). Before this handler existed, that exception had
    // no specific handler here, so it fell through to the catch-all "other"
    // handler below and produced a 500 for what is actually a client syntax
    // error, not a real server fault. This handler is scoped exactly to that
    // one Spring exception type, so it does not change how any other
    // exception - including a genuine unexpected failure - is handled.
    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentNotValidException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<?> bad(Exception e) {
        String message;
        String logDetail = null;
        if (e instanceof IllegalArgumentException) {
            // Every IllegalArgumentException thrown by this codebase carries a
            // hand-written validation message, and the JDK ones it can surface
            // (UUID.fromString, Integer.parseInt, Double.valueOf) only echo the
            // caller's own input - so passing the message through is the API contract.
            message = e.getMessage() == null ? "Invalid request" : e.getMessage();
            log.debug("Validation failure detail", e);
        } else if (e instanceof MethodArgumentTypeMismatchException mismatch) {
            String type = mismatch.getRequiredType() == null ? "value" : mismatch.getRequiredType().getSimpleName();
            message = "Invalid " + type + " value for parameter '" + mismatch.getName() + "'";
        } else {
            message = "Invalid request";
            if (e instanceof MethodArgumentNotValidException invalid) {
                // Log the failing field NAMES only. MethodArgumentNotValidException.getMessage()
                // (and therefore printStackTrace()/logging the exception) embeds every rejected
                // VALUE - for POST /api/auth/signup that is the caller's attempted password
                // and email - so neither the exception nor its message may reach the log.
                logDetail = "invalid field(s): " + invalid.getBindingResult().getFieldErrors().stream()
                        .map(fe -> fe.getField())
                        .distinct()
                        .collect(Collectors.joining(", "));
            }
        }
        return clientError(HttpStatus.BAD_REQUEST, message, logDetail, e);
    }

    // Issue 25: LocalDate/YearMonth/Instant/LocalTime.parse() failures on request input.
    // DateTimeParseException is a plain RuntimeException (NOT an IllegalArgumentException,
    // unlike NumberFormatException/UUID failures), so it used to fall through to the 500
    // catch-all. The fixed message is deliberate: the exception's own message contains JDK
    // internals (e.g. "Unable to obtain YearMonth from TemporalAccessor ... java.time.format.Parsed").
    @ExceptionHandler(DateTimeParseException.class)
    ResponseEntity<?> badDateTime(DateTimeParseException e) {
        log.debug("Date/time parse failure detail", e);
        return clientError(HttpStatus.BAD_REQUEST, "Invalid date or time format", e);
    }

    // Issue 25: malformed JSON, wrong JSON type for the body, or a missing body. Previously
    // a 500 via the catch-all. Jackson's message (class names, "[Source: ...]" locations,
    // and fragments of the caller's payload) is never returned or logged.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> unreadable(HttpMessageNotReadableException e) {
        return clientError(HttpStatus.BAD_REQUEST, "Malformed request body", e);
    }

    // Issue 25: Spring MVC's own client-side failures. The catch-all below shadows Spring's
    // DefaultHandlerExceptionResolver, so without this they were all reported as 500: wrong
    // HTTP method (405), unsupported Content-Type (415), a missing required @RequestParam (400),
    // and any path with no handler - including anonymously reachable ones such as
    // /actuator/health, which SecurityConfig permits (404). Each of these exceptions
    // implements ErrorResponse, so the status (and headers such as Allow) is Spring's own;
    // only the body is replaced with the app's {"error": ...} shape and a fixed message.
    @ExceptionHandler({
            HttpRequestMethodNotSupportedException.class,
            HttpMediaTypeNotSupportedException.class,
            MissingServletRequestParameterException.class,
            NoResourceFoundException.class,
            NoHandlerFoundException.class
    })
    ResponseEntity<?> framework(Exception e) {
        if (!(e instanceof ErrorResponse er)) {
            return clientError(HttpStatus.BAD_REQUEST, "Invalid request", e);
        }
        HttpStatusCode status = er.getStatusCode();
        String message = switch (status.value()) {
            case 404 -> "Not found";
            case 405 -> "Method not allowed";
            case 415 -> "Unsupported media type";
            default -> "Invalid request";
        };
        log.warn("{} -> HTTP {}: {}", e.getClass().getSimpleName(), status.value(), message);
        return ResponseEntity.status(status).headers(er.getHeaders()).body(Map.of("error", message));
    }

    // TIMEFLOW-FIX-30 Stage 10: an administrator turned the public demo off and a visitor tried to start one. A
    // normal, expected outcome, not a fault - answered 403 (the message of a 4xx reaches the visitor as written; a
    // 5xx would be replaced by the generic one) and logged as a single quiet line without a stack trace.
    @ExceptionHandler(DemoDisabledException.class)
    ResponseEntity<?> demoDisabled(DemoDisabledException e) {
        return clientError(HttpStatus.FORBIDDEN, DemoDisabledException.MESSAGE, e);
    }

    // TIMEFLOW-FIX-30 Stage 10: a refused Admin Settings update. Same {"error": message} shape as every other 400, plus
    // a "fields" map (setting name -> message) so the admin UI can show each problem next to its own control. Both are
    // developer-authored text built from the fixed setting names and limits; no submitted value is ever echoed. Its
    // message would also be handled by the IllegalArgumentException handler above - this one only adds "fields".
    @ExceptionHandler(SettingsValidationException.class)
    ResponseEntity<?> invalidSettings(SettingsValidationException e) {
        log.warn("{} -> HTTP 400: settings update refused ({} field(s): {})", e.getClass().getSimpleName(),
                e.fieldErrors().size(), String.join(",", e.fieldErrors().keySet()).replaceAll("\\p{Cntrl}", " "));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", e.getMessage());
        body.put("fields", e.fieldErrors());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    @ExceptionHandler({
            com.timeflow.feedback.FeedbackRateLimitException.class,
            com.timeflow.security.PasswordResetRateLimitException.class
    })
    ResponseEntity<?> rateLimit(RuntimeException e) {
        return clientError(HttpStatus.TOO_MANY_REQUESTS, e.getMessage(), e);
    }

    @ExceptionHandler(com.timeflow.email.EmailDeliveryException.class)
    ResponseEntity<?> emailDeliveryFailed(com.timeflow.email.EmailDeliveryException e) {
        log.warn("Email delivery rejected by provider (status {}): {}", e.getStatusCode(), e.getMessage());
        HttpStatus status = e.getStatusCode() == 403 ? HttpStatus.FORBIDDEN : HttpStatus.BAD_REQUEST;
        return clientError(status, e.getUserMessage(), e);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<?> denied(AccessDeniedException e) {
        log.debug("Access denied detail", e);
        return clientError(HttpStatus.FORBIDDEN, "Access denied", e);
    }

    // Catch-all for genuine server faults (bugs, database/infrastructure failures, constraint
    // violations, ...). The client gets a fixed generic message. The full exception - including
    // its stack trace - is logged at ERROR, server-side only, so operators can diagnose it.
    @ExceptionHandler(Exception.class)
    ResponseEntity<?> other(Exception e) {
        log.error("Unhandled exception; responding with HTTP 500", e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected server error");
    }

    private ResponseEntity<Map<String, String>> clientError(HttpStatusCode status, String message, Exception e) {
        return clientError(status, message, null, e);
    }

    /**
     * Logs one WARN line (exception type, status, and what the client was told - control
     * characters stripped so caller-supplied text cannot forge log lines) and builds the
     * response. The exception itself is deliberately not attached to the WARN event.
     */
    private ResponseEntity<Map<String, String>> clientError(HttpStatusCode status, String message, String logDetail, Exception e) {
        String detail = logDetail == null ? message : logDetail;
        log.warn("{} -> HTTP {}: {}", e.getClass().getSimpleName(), status.value(), detail.replaceAll("\\p{Cntrl}", " "));
        return error(status, message);
    }

    private ResponseEntity<Map<String, String>> error(HttpStatusCode s, String message) {
        return ResponseEntity.status(s).body(Map.of("error", message));
    }
}
