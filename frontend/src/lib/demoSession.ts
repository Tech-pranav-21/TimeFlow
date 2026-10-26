// TIMEFLOW-FIX-30 Stage 3 (Public Demo Mode): small, dependency-free helpers kept separate from
// AuthContext/Navbar/AuthPage so this logic is unit-testable the same way lib/appDate.ts and
// admin/banDuration.ts already are (node --test, no DOM/React involved).

/**
 * The backend (JwtAuthenticationFilter) answers a lapsed demo session with 401 and an error
 * message distinct from the generic "Authentication required" - this is the one place that
 * decides whether a 401's error text means "this was a demo session that just expired", as
 * opposed to any other authentication failure (missing/invalid/expired token, a blocked
 * account, ...). Matches case-insensitively and on a substring so it keeps working even if the
 * exact wording around it changes slightly.
 */
export function isDemoExpiredMessage(message: string | null | undefined): boolean {
  if (!message) return false;
  const m = message.toLowerCase();
  // Stage 3 wording ("Demo session expired. ...") and Stage 4 wording ("Your demo session has
  // expired. ..."): both mean the same thing, so a frontend and backend deployed a release apart
  // still agree.
  return m.includes('demo session expired') || m.includes('demo session has expired');
}

/**
 * A short "time left" label for the Demo Mode indicator, e.g. "1h 24m left", "42m left", or
 * "less than a minute left". Returns null once expired (or when there's nothing to show), so
 * callers can decide what to render in that case rather than showing a misleading "0m left".
 */
export function formatDemoTimeRemaining(expiresAtIso: string | null | undefined, now: Date = new Date()): string | null {
  if (!expiresAtIso) return null;
  const expires = new Date(expiresAtIso);
  const ms = expires.getTime() - now.getTime();
  if (!Number.isFinite(ms) || ms <= 0) return null;

  const totalMinutes = Math.floor(ms / 60000);
  const hours = Math.floor(totalMinutes / 60);
  const minutes = totalMinutes % 60;

  if (hours <= 0 && minutes <= 0) return 'less than a minute left';
  if (hours <= 0) return `${minutes}m left`;
  return `${hours}h ${minutes}m left`;
}
