import { useEffect, useRef } from 'react';
import type { RefObject } from 'react';

/* ------------------------------------------------------------------------------------------------
 * The behaviour every modal surface shares (centred dialogs and the mobile navigation drawer):
 * focus moves in when it opens and returns to whatever opened it, Tab / Shift+Tab stay inside, Escape closes it
 * (only the top-most one when several are open), and the page behind stops scrolling.
 * ---------------------------------------------------------------------------------------------- */

const FOCUSABLE =
  'a[href],button:not([disabled]),input:not([disabled]):not([type="hidden"]),select:not([disabled]),textarea:not([disabled]),[tabindex]:not([tabindex="-1"])';

const openDialogs: symbol[] = [];
let scrollLocks = 0;
let savedOverflow = '';

function lockScroll() {
  if (scrollLocks++ === 0) {
    savedOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
  }
}

function unlockScroll() {
  if (--scrollLocks === 0) {
    document.body.style.overflow = savedOverflow;
  }
}

// Where focus was just before a dialog opened. A control inside the dialog may grab focus itself while it mounts (an input
// with the autoFocus attribute does), which happens before the effect below runs; by then document.activeElement is the
// dialog's own field, not the button that opened it. Remembering the last focused element outside any dialog covers that.
let lastFocusOutsideDialogs: HTMLElement | null = null;
if (typeof document !== 'undefined') {
  document.addEventListener(
    'focusin',
    e => {
      const t = e.target;
      if (t instanceof HTMLElement && !t.closest('[role="dialog"],[role="alertdialog"]')) lastFocusOutsideDialogs = t;
    },
    true
  );
}

function focusables(root: HTMLElement): HTMLElement[] {
  return Array.from(root.querySelectorAll<HTMLElement>(FOCUSABLE)).filter(el => !el.hasAttribute('hidden') && el.getClientRects().length > 0);
}

export function useModalBehavior(open: boolean, panelRef: RefObject<HTMLElement | null>, onClose: () => void, dismissible = true): void {
  const onCloseRef = useRef(onClose);
  const dismissibleRef = useRef(dismissible);
  onCloseRef.current = onClose;
  dismissibleRef.current = dismissible;

  useEffect(() => {
    if (!open) return;
    const panel = panelRef.current;
    if (!panel) return;

    const token = Symbol('modal');
    openDialogs.push(token);
    const active = document.activeElement;
    const returnTo = active instanceof HTMLElement && !panel.contains(active) ? active : lastFocusOutsideDialogs;
    lockScroll();

    // First field in the body, else whatever is marked data-autofocus, else the first control, else the panel.
    const marked = panel.querySelector<HTMLElement>('[data-autofocus]');
    const body = panel.querySelector<HTMLElement>('[data-dialog-body]');
    const target = marked ?? (body ? focusables(body)[0] : undefined) ?? focusables(panel)[0] ?? panel;
    target.focus({ preventScroll: true });

    const onKeyDown = (e: KeyboardEvent) => {
      if (openDialogs[openDialogs.length - 1] !== token) return;
      if (e.key === 'Escape') {
        if (dismissibleRef.current) {
          e.preventDefault();
          e.stopPropagation();
          onCloseRef.current();
        }
        return;
      }
      if (e.key !== 'Tab') return;
      const items = focusables(panel);
      if (items.length === 0) {
        e.preventDefault();
        panel.focus();
        return;
      }
      const first = items[0];
      const last = items[items.length - 1];
      const active = document.activeElement;
      if (!panel.contains(active)) {
        e.preventDefault();
        first.focus();
      } else if (e.shiftKey && (active === first || active === panel)) {
        e.preventDefault();
        last.focus();
      } else if (!e.shiftKey && active === last) {
        e.preventDefault();
        first.focus();
      }
    };
    document.addEventListener('keydown', onKeyDown);

    return () => {
      document.removeEventListener('keydown', onKeyDown);
      const i = openDialogs.indexOf(token);
      if (i >= 0) openDialogs.splice(i, 1);
      unlockScroll();
      if (returnTo && document.contains(returnTo)) returnTo.focus({ preventScroll: true });
    };
  }, [open, panelRef]);
}
