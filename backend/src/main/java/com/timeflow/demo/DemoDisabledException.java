package com.timeflow.demo;

/**
 * TIMEFLOW-FIX-30 Stage 10: thrown by {@link DemoDataSeeder#createDemoSession()} when an administrator has turned the
 * public demo off, <em>before</em> anything is written. {@code ApiExceptionHandler} answers it with HTTP 403 and the
 * message below (a 4xx message reaches the visitor as written, whereas a 5xx would be replaced by a generic one -
 * and nothing here is a server fault).
 *
 * <p>The refusal lives in the seeder, not in the controller or the UI, so it is enforced for every caller of
 * session creation and cannot be bypassed by calling the endpoint directly.
 */
public class DemoDisabledException extends RuntimeException {

    public static final String MESSAGE = "The public demo is currently unavailable. Please try again later.";

    public DemoDisabledException() {
        super(MESSAGE);
    }
}
