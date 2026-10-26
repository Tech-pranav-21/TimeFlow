/**
 * TIMEFLOW-FIX-30 Stage 2: human-readable account age for Admin User Management.
 *
 * The source of truth is always the account's createdAt timestamp (from the backend) - this
 * function derives a display string from it on every render; nothing about "age" is ever stored.
 */
export function formatAccountAge(createdAtIso: string, now: Date = new Date()): string {
  const created = new Date(createdAtIso);
  const ms = now.getTime() - created.getTime();
  const days = Math.max(0, Math.floor(ms / (1000 * 60 * 60 * 24)));

  if (days < 1) return 'Today';
  if (days === 1) return '1 day';
  if (days < 30) return `${days} days`;

  const months = Math.floor(days / 30);
  if (months === 1) return '1 month';
  if (months < 12) return `${months} months`;

  const years = Math.floor(months / 12);
  if (years === 1) return '1 year';
  return `${years} years`;
}

/** Short absolute date for display alongside the relative age, e.g. "20 Sep 2026". */
export function formatDate(iso: string): string {
  return new Date(iso).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' });
}

/** Short absolute date+time for display, e.g. for last login / ban expiry. */
export function formatDateTime(iso: string): string {
  return new Date(iso).toLocaleString(undefined, {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}
