import React, { useId, useRef } from 'react';
import { createPortal } from 'react-dom';
import { X } from 'lucide-react';
import { cn } from './cn.js';
import { IconButton } from './Button.js';
import { useModalBehavior } from './useModal.js';

/* ------------------------------------------------------------------------------------------------
 * Dialog: the one modal. role="dialog" + aria-modal, a name and description, focus moves in when it opens
 * and returns to the trigger when it closes, Tab / Shift+Tab stay inside, Escape closes (the top-most dialog
 * only), the page behind does not scroll, and on a phone it is a bottom sheet.
 * ---------------------------------------------------------------------------------------------- */

const SIZES = {
  sm: 'sm:max-w-sm',
  md: 'sm:max-w-md',
  lg: 'sm:max-w-lg',
  xl: 'sm:max-w-2xl',
  '2xl': 'sm:max-w-4xl',
} as const;

export interface DialogProps {
  open: boolean;
  onClose: () => void;
  title: React.ReactNode;
  description?: React.ReactNode;
  /** A lucide icon element shown beside the title. */
  icon?: React.ReactNode;
  size?: keyof typeof SIZES;
  /** Buttons for the footer row (right-aligned). */
  footer?: React.ReactNode;
  /** "alertdialog" for a question the person must answer (confirmations). */
  role?: 'dialog' | 'alertdialog';
  /** When false the dialog cannot be dismissed with Escape, the close button or the backdrop (while saving, say). */
  dismissible?: boolean;
  /** Clicking the dimmed backdrop closes the dialog. Off for forms so a stray click cannot throw away typed input. */
  closeOnBackdrop?: boolean;
  /** Extra classes for the scrolling body. */
  bodyClassName?: string;
  children?: React.ReactNode;
}

export const Dialog: React.FC<DialogProps> = ({
  open,
  onClose,
  title,
  description,
  icon,
  size = 'lg',
  footer,
  role = 'dialog',
  dismissible = true,
  closeOnBackdrop = false,
  bodyClassName,
  children,
}) => {
  const uid = useId();
  const titleId = `${uid}-title`;
  const descId = `${uid}-desc`;
  const panelRef = useRef<HTMLDivElement>(null);
  useModalBehavior(open, panelRef, onClose, dismissible);

  if (!open) return null;

  const content = (
    <div className="fixed inset-0 z-50 flex items-end justify-center pt-[env(safe-area-inset-top)] sm:items-center sm:p-4">
      <div
        aria-hidden="true"
        className="absolute inset-0 animate-fade-in bg-slate-950/50"
        onMouseDown={e => {
          if (e.target === e.currentTarget && closeOnBackdrop && dismissible) onClose();
        }}
      />
      <div
        ref={panelRef}
        role={role}
        aria-modal="true"
        aria-labelledby={titleId}
        aria-describedby={description ? descId : undefined}
        tabIndex={-1}
        className={cn(
          'relative flex max-h-[92dvh] w-full animate-pop-in flex-col rounded-t-dialog bg-surface pb-[env(safe-area-inset-bottom)] shadow-dialog focus:outline-none sm:max-h-[90dvh] sm:rounded-dialog sm:pb-0',
          SIZES[size]
        )}
      >
        <div className="flex items-start gap-3 px-5 pb-3 pt-5 sm:px-6 sm:pt-6">
          {icon && (
            <span aria-hidden="true" className="flex h-10 w-10 shrink-0 items-center justify-center rounded-card bg-brand-50 text-brand-700 [&>svg]:h-5 [&>svg]:w-5">
              {icon}
            </span>
          )}
          <div className="min-w-0 flex-1">
            <h2 id={titleId} className="text-lg font-semibold leading-7 text-ink">
              {title}
            </h2>
            {description && (
              <p id={descId} className="mt-0.5 text-sm text-ink-muted">
                {description}
              </p>
            )}
          </div>
          {dismissible && <IconButton label="Close dialog" size="sm" icon={<X aria-hidden="true" className="h-4 w-4" />} onClick={onClose} className="-mr-1.5 -mt-1" />}
        </div>
        <div data-dialog-body className={cn('min-h-0 flex-1 overflow-y-auto px-5 pb-5 sm:px-6', bodyClassName)}>
          {children}
        </div>
        {footer && (
          <div className="flex flex-col-reverse gap-2 rounded-b-dialog border-t border-line bg-surface-sunken/60 px-5 py-3.5 sm:flex-row sm:justify-end sm:px-6">{footer}</div>
        )}
      </div>
    </div>
  );

  // Portalled to <body> in the browser so no ancestor can clip or re-stack it; rendered in place on the server (tests).
  return typeof document === 'undefined' ? content : createPortal(content, document.body);
};
