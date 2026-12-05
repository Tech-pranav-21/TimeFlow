// Shared helpers for computing "today" (and dates derived from it) in the
// application's configured timezone (`app.timezone` on the backend), rather
// than the browser's own local timezone.
//
// Why this exists (Issue 24): the backend treats `app.timezone` as
// authoritative for "today" (see TimetableController, TimeTrackingController,
// InsightsController - all use `LocalDate.now(zone)`). Several frontend views
// previously computed "today" from the browser's own clock via `new Date()`,
// which can disagree with the backend for users whose browser timezone
// differs from `app.timezone` - e.g. the timetable's today-lock rule could be
// shown as locked/unlocked on the wrong day, or a task/time-record could
// default to the wrong date.
//
// These functions never introduce a UTC conversion for calendar-only dates
// (that bug was already fixed - see Fix 01): everything here stays in the
// "local calendar date" (YYYY-MM-DD) representation throughout.
//
// Scope: covers calendar date concerns (which day is "today", which week/month
// it falls in) as well as the application live wall-clock display (e.g. on
// the Dashboard) so that the displayed date and time stay aligned with the
// configured application timezone.
import type { TimeFormat } from './userPreferences.js';

/** "YYYY-MM-DD" for a Date, using that Date's own local getters (no UTC shift). */
function localDateStr(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

/**
 * Today's date as "YYYY-MM-DD", computed in `timezone` (an IANA zone id such
 * as "Asia/Kolkata", as returned by GET /api/settings' `appTimezone`).
 *
 * Uses the native `Intl.DateTimeFormat` with the 'en-CA' locale, which
 * formats as YYYY-MM-DD - exactly the calendar-date convention already used
 * throughout this app - so no date library is needed.
 *
 * If `timezone` isn't known yet (e.g. settings are still loading right after
 * login) or is invalid, falls back to the browser's own local date. This
 * fallback is intentionally the same computation used everywhere before this
 * fix, so behavior only ever improves once the timezone loads and never
 * regresses below the previous behavior during that brief window.
 */
export function appTodayStr(timezone: string | null | undefined): string {
  const now = new Date();
  if (!timezone) return localDateStr(now);
  try {
    return new Intl.DateTimeFormat('en-CA', {
      timeZone: timezone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
    }).format(now);
  } catch {
    return localDateStr(now);
  }
}

/** "YYYY-MM" for a "YYYY-MM-DD" calendar-date string. */
export function monthStrOf(dateStr: string): string {
  return dateStr.slice(0, 7);
}

/**
 * Day-of-week for a "YYYY-MM-DD" calendar-date string, using the same
 * convention as `Date#getDay()` (0 = Sunday .. 6 = Saturday).
 *
 * Parses at noon local (browser) time rather than midnight, so the result
 * can never shift to the adjacent calendar date regardless of which
 * timezone the browser itself happens to be in - the same safe-anchor
 * convention already used elsewhere in this app (see api.ts).
 */
export function dayOfWeekOf(dateStr: string): number {
  return new Date(`${dateStr}T12:00:00`).getDay();
}

/**
 * Adds (or, with a negative count, subtracts) whole days to a "YYYY-MM-DD"
 * string, returning a "YYYY-MM-DD" string. Pure calendar-date arithmetic:
 * once `dateStr` itself is correct, no further timezone conversion is
 * involved, so this is safe to use regardless of the app's or browser's
 * timezone. Noon-anchored for the same reason as `dayOfWeekOf`.
 */
export function addDaysToDateStr(dateStr: string, days: number): string {
  const d = new Date(`${dateStr}T12:00:00`);
  d.setDate(d.getDate() + days);
  return localDateStr(d);
}

/**
 * Current live clock time formatted as HH:mm:ss in `timezone` (an IANA zone id
 * such as "Asia/Kolkata", as returned by GET /api/settings' `appTimezone`).
 *
 * If `timezone` isn't known yet (e.g. settings are still loading right after
 * login) or is invalid, safely falls back to the browser's own local time.
 */
export function appLiveTimeStr(
  timezone?: string | null,
  date: Date = new Date(),
  locales: string | string[] = [],
  timeFormat: TimeFormat = '24h'
): string {
  const options: Intl.DateTimeFormatOptions = {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: timeFormat === '12h',
  };
  if (!timezone) {
    return date.toLocaleTimeString(locales, options);
  }
  try {
    return date.toLocaleTimeString(locales, { ...options, timeZone: timezone });
  } catch {
    return date.toLocaleTimeString(locales, options);
  }
}

/** Current "HH:mm" (24-hour) string in `timezone`. */
export function appCurrentHhMm(
  timezone?: string | null,
  date: Date = new Date()
): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  const fallback = `${pad(date.getHours())}:${pad(date.getMinutes())}`;
  if (!timezone) return fallback;
  try {
    const parts = new Intl.DateTimeFormat('en-GB', {
      timeZone: timezone,
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
    }).formatToParts(date);
    const h = parts.find(p => p.type === 'hour')?.value;
    const m = parts.find(p => p.type === 'minute')?.value;
    if (h && m) return `${h === '24' ? '00' : h}:${m}`;
    return fallback;
  } catch {
    return fallback;
  }
}

