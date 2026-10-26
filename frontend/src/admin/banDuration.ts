/**
 * TIMEFLOW-FIX-30 Stage 2: temporary-ban duration presets and validation.
 *
 * The backend (AdminUserController) independently validates the duration too - this is a
 * frontend convenience so an admin gets immediate feedback, never the actual authority.
 */
export const BAN_DURATION_PRESETS: { label: string; minutes: number }[] = [
  { label: '1 hour', minutes: 60 },
  { label: '1 day', minutes: 60 * 24 },
  { label: '3 days', minutes: 60 * 24 * 3 },
  { label: '7 days', minutes: 60 * 24 * 7 },
  { label: '30 days', minutes: 60 * 24 * 30 },
];

// Mirrors AdminUserController.MAX_BAN_MINUTES (5 years) - kept in sync by comment, not by
// import, since the frontend and backend are built and deployed separately.
export const MAX_BAN_MINUTES = 60 * 24 * 365 * 5;

export function customDurationToMinutes(amount: number, unit: 'hours' | 'days'): number {
  const perUnit = unit === 'hours' ? 60 : 60 * 24;
  return Math.round(amount * perUnit);
}

/**
 * Returns an error message if the duration is invalid, or null if it's fine to submit. A
 * duration in minutes is always a future point in time by construction once added to "now", so
 * there's no separate "past expiration" case to check here - only non-positive, non-finite, and
 * unreasonably large values.
 */
export function validateBanMinutes(minutes: number): string | null {
  if (!Number.isFinite(minutes)) return 'Enter a duration.';
  if (minutes < 1) return 'Duration must be at least 1 minute.';
  if (!Number.isInteger(minutes)) return 'Duration must be a whole number of minutes.';
  if (minutes > MAX_BAN_MINUTES) return 'That duration is too long.';
  return null;
}
