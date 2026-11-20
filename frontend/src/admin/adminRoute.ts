/**
 * TIMEFLOW-FIX-30 Stage 1: the smallest possible client-side "router". This project has no
 * routing library (no react-router or similar) - main.tsx uses this one pure function to decide,
 * once at load time, whether to mount the normal user app or the separate admin app, based on
 * the URL path only. Kept as a standalone, dependency-free module so it is trivially unit
 * testable (see adminRoute.test.ts) without any DOM or React rendering.
 */
export function isAdminPath(pathname: string): boolean {
  return pathname === '/admin' || pathname.startsWith('/admin/');
}

/**
 * TIMEFLOW-FIX-30 Stage 5: the admin area now has two sections. Same approach as isAdminPath
 * above - no routing library, just pure functions over the URL path, so the section logic is
 * unit testable without a DOM. {@code /admin/users} is User Management; every other admin path
 * (the bare {@code /admin} an administrator lands on after signing in, or anything unrecognised)
 * is the Dashboard, which is the default section.
 */
export type AdminSection = 'dashboard' | 'users' | 'analytics' | 'activity' | 'demos' | 'audit-logs' | 'system-health' | 'settings' | 'feedback';

/**
 * TIMEFLOW-FIX-30 Stage 7 adds a third section, Audit Logs, at /admin/audit-logs - the same
 * mechanism, one more path. Anything not recognised is still the Dashboard.
 */
export function adminSectionForPath(pathname: string): AdminSection {
  if (pathname === '/admin/users' || pathname.startsWith('/admin/users/')) return 'users';
  if (pathname === '/admin/analytics' || pathname.startsWith('/admin/analytics/')) return 'analytics';
  if (pathname === '/admin/activity' || pathname.startsWith('/admin/activity/')) return 'activity';
  if (pathname === '/admin/audit-logs' || pathname.startsWith('/admin/audit-logs/')) return 'audit-logs';
  // TIMEFLOW-FIX-30 Stage 8: Demo Management at /admin/demos - the same mechanism, one more path.
  if (pathname === '/admin/demos' || pathname.startsWith('/admin/demos/')) return 'demos';
  // TIMEFLOW-FIX-30 Stage 9: System Health at /admin/system-health - the same mechanism, one more path.
  if (pathname === '/admin/system-health' || pathname.startsWith('/admin/system-health/')) return 'system-health';
  // TIMEFLOW-FIX-30 Stage 10: Settings at /admin/settings - the same mechanism, one more path.
  if (pathname === '/admin/settings' || pathname.startsWith('/admin/settings/')) return 'settings';
  // Phase 3: Feedback Management at /admin/feedback
  if (pathname === '/admin/feedback' || pathname.startsWith('/admin/feedback/')) return 'feedback';
  return 'dashboard';
}

export function adminPathForSection(section: AdminSection): string {
  if (section === 'users') return '/admin/users';
  if (section === 'analytics') return '/admin/analytics';
  if (section === 'activity') return '/admin/activity';
  if (section === 'audit-logs') return '/admin/audit-logs';
  if (section === 'demos') return '/admin/demos';
  if (section === 'system-health') return '/admin/system-health';
  if (section === 'settings') return '/admin/settings';
  if (section === 'feedback') return '/admin/feedback';
  return '/admin';
}

/**
 * True for an ordinary left click - the only kind the admin navigation intercepts to switch
 * section in place. A modified or non-primary click (Ctrl/Cmd/Shift/Alt, middle button) is left
 * to the browser so "open in new tab / window" keeps working on the navigation links.
 */
export function isPlainLeftClick(e: { button: number; metaKey: boolean; ctrlKey: boolean; shiftKey: boolean; altKey: boolean }): boolean {
  return e.button === 0 && !e.metaKey && !e.ctrlKey && !e.shiftKey && !e.altKey;
}

/**
 * TIMEFLOW-FIX-30 Stage 6: the Admin User Activity page lives at /admin/users/{userId}/activity.
 * Same approach as above - pure functions over the URL path, no routing library - so reload,
 * back/forward and a pasted link all land on the right user. Only a well-formed UUID matches:
 * anything else under /admin/users/ is still just User Management (adminSectionForPath above),
 * so a garbled link never makes a request for a user that cannot exist.
 */
const ACTIVITY_PATH = /^\/admin\/users\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\/activity\/?$/i;

export function adminUserActivityPath(userId: string): string {
  return `/admin/users/${userId}/activity`;
}

/** The user id named by an activity URL, or null when the path is not an activity URL. */
export function adminUserIdForActivityPath(pathname: string): string | null {
  const match = ACTIVITY_PATH.exec(pathname);
  return match ? match[1].toLowerCase() : null;
}
