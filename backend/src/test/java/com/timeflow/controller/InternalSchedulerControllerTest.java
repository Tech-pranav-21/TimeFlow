package com.timeflow.controller;

import com.timeflow.notification.NotificationSchedulerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class InternalSchedulerControllerTest {

    private static final String SCHEDULER_SECRET = "0123456789abcdef0123456789abcdef";

    private NotificationSchedulerService schedulerService;

    @BeforeEach
    void setUp() {
        schedulerService = mock(NotificationSchedulerService.class);
        when(schedulerService.evaluateReminders(any(Instant.class)))
                .thenReturn(new NotificationSchedulerService.EvaluationSummary(2, 5, 1, 3));
    }

    @Test
    void trigger_withCorrectSecret_succeeds() {
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, SCHEDULER_SECRET, 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        ResponseEntity<?> resp = controller.trigger("Bearer " + SCHEDULER_SECRET, request);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        Map<?, ?> body = (Map<?, ?>) resp.getBody();
        assertNotNull(body);
        assertTrue((Boolean) body.get("success"));
        assertEquals(2, body.get("usersEvaluated"));
        assertEquals(5, body.get("notificationsCreated"));
        assertEquals(1, body.get("emailsDispatched"));
        assertEquals(3, body.get("customRemindersProcessed"));

        verify(schedulerService).evaluateReminders(any());
    }

    @Test
    void trigger_withIncorrectSecret_rejectedWith401() {
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, SCHEDULER_SECRET, 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        ResponseEntity<?> resp = controller.trigger("Bearer wrong-secret-token", request);

        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        verify(schedulerService, never()).evaluateReminders(any());
    }

    @Test
    void trigger_withMissingAuthHeader_rejectedWith401() {
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, SCHEDULER_SECRET, 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        ResponseEntity<?> resp = controller.trigger(null, request);

        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        verify(schedulerService, never()).evaluateReminders(any());
    }

    @Test
    void trigger_withInvalidAuthHeaderFormat_rejectedWith401() {
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, SCHEDULER_SECRET, 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        // Missing "Bearer " prefix
        ResponseEntity<?> resp = controller.trigger(SCHEDULER_SECRET, request);

        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        verify(schedulerService, never()).evaluateReminders(any());
    }

    @Test
    void trigger_withEmptyBearerToken_rejectedWith401() {
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, SCHEDULER_SECRET, 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        ResponseEntity<?> resp = controller.trigger("Bearer   ", request);

        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        verify(schedulerService, never()).evaluateReminders(any());
    }

    @Test
    void trigger_inProductionWithMissingSecret_failsClosedWith401() {
        // isProduction = true, secret = ""
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, true, "", 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        // Even if caller provides anything or nothing, it fails closed
        ResponseEntity<?> resp = controller.trigger("Bearer any-attempt", request);

        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        Map<?, ?> body = (Map<?, ?>) resp.getBody();
        assertNotNull(body);
        assertTrue(body.get("error").toString().contains("unconfigured"));
        verify(schedulerService, never()).evaluateReminders(any());
    }

    @Test
    void trigger_withMissingSecret_failsClosedOutsideProductionToo() {
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, "", 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        ResponseEntity<?> response = controller.trigger("Bearer any-attempt", request);
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        verify(schedulerService, never()).evaluateReminders(any());
    }

    @Test
    void trigger_ignoresSpoofedForwardingHeadersWhenNoProxyIsTrusted() {
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, SCHEDULER_SECRET, 1, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("192.0.2.25");
        request.addHeader("X-Forwarded-For", "198.51.100.9");

        assertEquals(HttpStatus.OK, controller.trigger("Bearer " + SCHEDULER_SECRET, request).getStatusCode());
        MockHttpServletRequest spoofedRequest = new MockHttpServletRequest();
        spoofedRequest.setRemoteAddr("192.0.2.25");
        spoofedRequest.addHeader("X-Forwarded-For", "203.0.113.99");
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, controller.trigger("Bearer " + SCHEDULER_SECRET, spoofedRequest).getStatusCode());
    }

    @Test
    void trigger_excessiveRequests_blockedByRateLimiterWith429() {
        // Configure controller with limit of 3 requests per 60s
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, SCHEDULER_SECRET, 3, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("192.168.1.100");

        // 1st request -> OK
        assertEquals(HttpStatus.OK, controller.trigger("Bearer " + SCHEDULER_SECRET, request).getStatusCode());
        // 2nd request -> OK
        assertEquals(HttpStatus.OK, controller.trigger("Bearer " + SCHEDULER_SECRET, request).getStatusCode());
        // 3rd request -> OK
        assertEquals(HttpStatus.OK, controller.trigger("Bearer " + SCHEDULER_SECRET, request).getStatusCode());

        // 4th request exceeds limit -> 429 TOO_MANY_REQUESTS
        ResponseEntity<?> throttled = controller.trigger("Bearer " + SCHEDULER_SECRET, request);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, throttled.getStatusCode());
        assertEquals("60", throttled.getHeaders().getFirst("Retry-After"));
        Map<?, ?> body = (Map<?, ?>) throttled.getBody();
        assertNotNull(body);
        assertTrue(body.get("error").toString().contains("Rate limit exceeded"));

        // Only the 3 accepted requests reached the scheduler service
        verify(schedulerService, times(3)).evaluateReminders(any());
    }
}
