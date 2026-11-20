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
                schedulerService, false, "super-secret-key-123", 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        ResponseEntity<?> resp = controller.trigger("Bearer super-secret-key-123", request);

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
                schedulerService, false, "super-secret-key-123", 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        ResponseEntity<?> resp = controller.trigger("Bearer wrong-secret-token", request);

        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        verify(schedulerService, never()).evaluateReminders(any());
    }

    @Test
    void trigger_withMissingAuthHeader_rejectedWith401() {
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, "super-secret-key-123", 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        ResponseEntity<?> resp = controller.trigger(null, request);

        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        verify(schedulerService, never()).evaluateReminders(any());
    }

    @Test
    void trigger_withInvalidAuthHeaderFormat_rejectedWith401() {
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, "super-secret-key-123", 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        // Missing "Bearer " prefix
        ResponseEntity<?> resp = controller.trigger("super-secret-key-123", request);

        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        verify(schedulerService, never()).evaluateReminders(any());
    }

    @Test
    void trigger_withEmptyBearerToken_rejectedWith401() {
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, "super-secret-key-123", 10, 60_000L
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
        assertTrue(body.get("error").toString().contains("unconfigured in production"));
        verify(schedulerService, never()).evaluateReminders(any());
    }

    @Test
    void trigger_inDevModeWithMissingSecret_requiresDefaultDevSecret() {
        // isProduction = false, secret = "" -> falls back safely to DEFAULT_DEV_SECRET
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, "", 10, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();

        // 1. Wrong token in dev mode -> 401
        ResponseEntity<?> respFail = controller.trigger("Bearer wrong-dev-token", request);
        assertEquals(HttpStatus.UNAUTHORIZED, respFail.getStatusCode());
        verify(schedulerService, never()).evaluateReminders(any());

        // 2. Correct default dev token -> 200 OK
        ResponseEntity<?> respOk = controller.trigger("Bearer " + InternalSchedulerController.DEFAULT_DEV_SECRET, request);
        assertEquals(HttpStatus.OK, respOk.getStatusCode());
        verify(schedulerService).evaluateReminders(any());
    }

    @Test
    void trigger_excessiveRequests_blockedByRateLimiterWith429() {
        // Configure controller with limit of 3 requests per 60s
        InternalSchedulerController controller = new InternalSchedulerController(
                schedulerService, false, "test-secret", 3, 60_000L
        );
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("192.168.1.100");

        // 1st request -> OK
        assertEquals(HttpStatus.OK, controller.trigger("Bearer test-secret", request).getStatusCode());
        // 2nd request -> OK
        assertEquals(HttpStatus.OK, controller.trigger("Bearer test-secret", request).getStatusCode());
        // 3rd request -> OK
        assertEquals(HttpStatus.OK, controller.trigger("Bearer test-secret", request).getStatusCode());

        // 4th request exceeds limit -> 429 TOO_MANY_REQUESTS
        ResponseEntity<?> throttled = controller.trigger("Bearer test-secret", request);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, throttled.getStatusCode());
        assertEquals("60", throttled.getHeaders().getFirst("Retry-After"));
        Map<?, ?> body = (Map<?, ?>) throttled.getBody();
        assertNotNull(body);
        assertTrue(body.get("error").toString().contains("Rate limit exceeded"));

        // Only the 3 accepted requests reached the scheduler service
        verify(schedulerService, times(3)).evaluateReminders(any());
    }
}
