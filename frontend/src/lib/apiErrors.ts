// TIMEFLOW-FIX-30 Stage 4: one place that decides what a person sees when a request fails.
// Dependency-free (no React, no import.meta, no localStorage) so it is unit-testable the same way
// lib/demoSession.ts and lib/appDate.ts are (node --test, no DOM).
//
// The rule it enforces: technical text never reaches the screen. A failed request is shown as
//   - the backend's own short message, but only where that message is authored for people
//     (HTTP 400-level validation/business errors and the 429 rate-limit messages), or
//   - a fixed message from USER_MESSAGES below for everything else (server faults, dropped
//     connections, proxy error pages that are not JSON, expired sessions).

export const USER_MESSAGES = {
  invalidCredentials: 'Invalid email or password. Please check your details and try again.',
  loginRateLimited: 'Too many login attempts. Please try again later.',
  signupRateLimited: 'Too many signup attempts. Please try again later.',
  demoRateLimited: 'Demo access is temporarily unavailable. Please try again later.',
  // Used when a 429 arrives from something that is not one of the four limited endpoints, or with
  // a body that is not the API's JSON shape (e.g. an error page from a proxy in front of the API).
  tooManyRequests: 'Too many requests. Please try again later.',
  sessionExpired: 'Your session has expired. Please sign in again.',
  demoExpired: 'Your demo session has expired. Please start a new demo.',
  generic: 'Something went wrong. Please try again later.',
  network: 'Unable to connect to TimeFlow. Please check your connection and try again.',
} as const;

/**
 * The API's error body is always {"error": "<message>"}. Returns that message, or undefined when
 * the body is missing, empty, not JSON (an HTML error page from a proxy, say) or not that shape.
 * Never throws.
 */
export async function readServerMessage(res: Response): Promise<string | undefined> {
  try {
    const data: unknown = await res.json();
    if (data && typeof data === 'object' && typeof (data as { error?: unknown }).error === 'string') {
      const message = (data as { error: string }).error.trim();
      return message || undefined;
    }
  } catch {
    // No usable JSON body.
  }
  return undefined;
}

/**
 * Builds the Error to throw for a non-OK response (other than 401, which each API client handles
 * itself because it also has to clear its stored session).
 *
 * @param rateLimitFallback what to show for a 429 when the body carries no usable message - each
 *                          call site passes the message for its own endpoint.
 */
export async function errorForResponse(res: Response, rateLimitFallback: string = USER_MESSAGES.tooManyRequests): Promise<Error> {
  const serverMessage = await readServerMessage(res);
  if (res.status === 429) {
    return new Error(serverMessage ?? rateLimitFallback);
  }
  if (res.status >= 500) {
    return new Error(USER_MESSAGES.generic);
  }
  return new Error(serverMessage ?? USER_MESSAGES.generic);
}

/** fetch() that turns a network-level failure (offline, DNS, CORS block, server down) into the friendly message. */
export async function safeFetch(
  fetchImpl: (input: string, init?: RequestInit) => Promise<Response>,
  url: string,
  init?: RequestInit
): Promise<Response> {
  try {
    return await fetchImpl(url, init);
  } catch {
    throw new Error(USER_MESSAGES.network);
  }
}

/** Parses a successful response's JSON body; an unparseable body is shown as the generic message, never a SyntaxError. */
export async function parseJsonBody<T>(res: Response): Promise<T> {
  try {
    return (await res.json()) as T;
  } catch {
    throw new Error(USER_MESSAGES.generic);
  }
}

export function isSessionExpiredMessage(message: string | null | undefined): boolean {
  return message === USER_MESSAGES.sessionExpired;
}
