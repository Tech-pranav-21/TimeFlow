import React from 'react';
import { AlertCircle, AlertTriangle, CheckCircle2, Info, X } from 'lucide-react';
import { cn } from '../components/ui/cn.js';
import { ADMIN_CARD, ADMIN_NOTICE_TONES } from './adminStyles.js';

/**
 * UI/UX pass: the small pieces every admin page repeated (a notice box, an empty state, loading placeholders).
 * All of them are hook-free function components on purpose: several admin tests expand components into the host elements
 * they render, which only works when a component does not use hooks.
 */

const NOTICE_ICONS: Record<keyof typeof ADMIN_NOTICE_TONES, React.ComponentType<{ className?: string }>> = {
  danger: AlertCircle,
  success: CheckCircle2,
  warning: AlertTriangle,
  info: Info,
};

export interface AdminNoticeProps {
  tone?: keyof typeof ADMIN_NOTICE_TONES;
  title?: React.ReactNode;
  children?: React.ReactNode;
  /** Overrides the role. By default an error is an alert (announced at once) and everything else a status (announced politely). */
  role?: 'alert' | 'status';
  /** Adds a dismiss button labelled "Dismiss message". */
  onDismiss?: () => void;
  className?: string;
}

/** A message box: an icon and words (never colour alone), on the tone's tint. */
export const AdminNotice: React.FC<AdminNoticeProps> = ({ tone = 'info', title, children, role, onDismiss, className }) => {
  const Icon = NOTICE_ICONS[tone];
  return (
    <div className={cn('flex items-start gap-3 rounded-card border p-3.5 text-sm', ADMIN_NOTICE_TONES[tone], className)}>
      <Icon aria-hidden="true" className="mt-0.5 h-4 w-4 shrink-0" />
      {/* The live region wraps just the message, so a screen reader announces the words and not the icon or the dismiss button. */}
      <div role={role ?? (tone === 'danger' ? 'alert' : 'status')} className="min-w-0 flex-1 break-words">
        {title && <p className="font-semibold">{title}</p>}
        {title && children ? <div className="mt-0.5">{children}</div> : children}
      </div>
      {onDismiss && (
        <button
          type="button"
          onClick={onDismiss}
          aria-label="Dismiss message"
          className="-m-1 flex h-8 w-8 shrink-0 items-center justify-center rounded-control opacity-80 hover:bg-white/10 hover:opacity-100 pointer-coarse:h-10 pointer-coarse:w-10"
        >
          <X aria-hidden="true" className="h-4 w-4" />
        </button>
      )}
    </div>
  );
};

export interface AdminEmptyProps {
  title: string;
  hint?: string;
  role?: 'status' | 'alert';
  className?: string;
}

/** "Nothing here" (or "not found"): a title and one line saying what to do about it. */
export const AdminEmpty: React.FC<AdminEmptyProps> = ({ title, hint, role = 'status', className }) => (
  <div role={role} className={cn(ADMIN_CARD, 'px-6 py-10 text-center', className)}>
    <p className="text-sm font-semibold text-white">{title}</p>
    {hint && <p className="mx-auto mt-1 max-w-md text-sm text-slate-400">{hint}</p>}
  </div>
);

/** Grey placeholder rows for a table that is loading. The words "Loading ..." are shown next to it by the caller. */
export const AdminSkeletonRows: React.FC<{ rows?: number }> = ({ rows = 5 }) => (
  <div className={cn(ADMIN_CARD, 'divide-y divide-slate-800')}>
    {Array.from({ length: rows }, (_, i) => (
      <div key={i} className="flex gap-4 px-4 py-4" aria-hidden="true">
        <div className="h-3 w-24 animate-pulse rounded bg-slate-800" />
        <div className="h-3 w-32 animate-pulse rounded bg-slate-800" />
        <div className="h-3 flex-1 animate-pulse rounded bg-slate-800" />
      </div>
    ))}
  </div>
);
