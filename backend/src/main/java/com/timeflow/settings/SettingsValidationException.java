package com.timeflow.settings;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * TIMEFLOW-FIX-30 Stage 10: an update that the server refused. Carries a readable message per offending setting so
 * the admin UI can show each next to its own field. Extends {@link IllegalArgumentException} so that, like every
 * other validation failure in this codebase, it is answered with HTTP 400 and {"error": message} even by a handler
 * that knows nothing about it; {@code ApiExceptionHandler} adds the per-field map.
 *
 * <p>Every message is developer-authored: it names a fixed setting and its limits, and never echoes the caller's
 * value or anything else from the request.
 */
public class SettingsValidationException extends IllegalArgumentException {

    private final Map<String, String> fieldErrors;

    public SettingsValidationException(String message, Map<String, String> fieldErrors) {
        super(message);
        // Insertion order is kept (Map.copyOf would not): the messages are shown in the order the settings appear.
        this.fieldErrors = Collections.unmodifiableMap(new LinkedHashMap<>(fieldErrors));
    }

    /** Setting name -&gt; message. Possibly empty (e.g. "no settings were provided"). */
    public Map<String, String> fieldErrors() {
        return fieldErrors;
    }
}
