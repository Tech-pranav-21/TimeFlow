/**
 * UI/UX pass: remembering that the administrator just moved to another admin page, so the new page can take keyboard
 * focus to its title (a screen-reader user is told where they landed) - but only after an in-app move. A first load,
 * a reload or a sign-in does not steal focus.
 */
let pendingNavigation = false;

/** Called when the shell changes page in place (a nav click, "View Activity", "Back", the browser's back button). */
export function markAdminNavigation(): void {
  pendingNavigation = true;
}

/** True once per in-app move; the page that mounts next uses it to focus its title. */
export function consumeAdminNavigation(): boolean {
  const was = pendingNavigation;
  pendingNavigation = false;
  return was;
}
