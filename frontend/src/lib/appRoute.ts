import { isAdminPath } from '../admin/adminRoute.js';

export type AppRoute = 'home' | 'admin' | 'not-found';

/**
 * Normalizes a URL pathname by:
 * - Trimming leading/trailing whitespace
 * - Collapsing multiple consecutive slashes
 * - Removing trailing slash (unless the pathname is root `/`)
 * - Treating empty string as `/`
 */
export function normalizePathname(pathname: string | null | undefined): string {
  if (!pathname) return '/';
  const trimmed = pathname.trim();
  if (!trimmed || trimmed === '/') return '/';

  // Collapse multiple slashes into a single slash
  const collapsed = trimmed.replace(/\/+/g, '/');

  // Strip trailing slash unless it's root
  const stripped = collapsed.length > 1 && collapsed.endsWith('/')
    ? collapsed.slice(0, -1)
    : collapsed;

  return stripped.startsWith('/') ? stripped : `/${stripped}`;
}

/**
 * Checks whether the given pathname represents the primary public home page.
 * TimeFlow is an SPA whose public entry point is the root `/` (or `/index.html`).
 */
export function isHomeRoute(pathname: string | null | undefined): boolean {
  const norm = normalizePathname(pathname);
  return norm === '/' || norm === '/index.html';
}

/**
 * Resolves any URL pathname into one of three distinct top-level application states:
 * - 'admin': Any `/admin` or `/admin/*` path, routed to AdminApp.
 * - 'home': The root `/` or `/index.html`, routed to the primary user App.
 * - 'not-found': Any unmapped path, routed to the custom NotFoundPage.
 */
export function resolveAppRoute(pathname: string | null | undefined): AppRoute {
  const norm = normalizePathname(pathname);
  if (isAdminPath(norm)) {
    return 'admin';
  }
  if (isHomeRoute(norm)) {
    return 'home';
  }
  return 'not-found';
}
