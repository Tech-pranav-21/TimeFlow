import React from 'react';
import { AlertCircle, AlertTriangle, CheckCircle2, Info, X } from 'lucide-react';
import { cn } from './cn.js';

export type ToastType = 'success' | 'info' | 'warning' | 'error';

const META: Record<ToastType, { Icon: React.ComponentType<{ className?: string }>; icon: string; word: string }> = {
  success: { Icon: CheckCircle2, icon: 'text-emerald-400', word: 'Success' },
  info: { Icon: Info, icon: 'text-sky-300', word: 'Notice' },
  warning: { Icon: AlertTriangle, icon: 'text-amber-300', word: 'Warning' },
  error: { Icon: AlertCircle, icon: 'text-rose-300', word: 'Error' },
};

export interface ToastRegionProps {
  toast: { id?: number; text: string; type: ToastType } | null;
  onDismiss: () => void;
}

/**
 * Brief confirmations and errors. The two live regions are always in the page (a region must exist before its content
 * changes for screen readers to announce it): errors go to an assertive one, everything else to a polite one.
 */
export const ToastRegion: React.FC<ToastRegionProps> = ({ toast, onDismiss }) => {
  const card = (t: { id?: number; text: string; type: ToastType }) => {
    const { Icon, icon, word } = META[t.type];
    return (
      <div key={t.id} className="pointer-events-auto flex w-full max-w-sm animate-slide-up items-start gap-3 rounded-card bg-slate-900 px-4 py-3 text-sm text-white shadow-pop sm:w-auto">
        <Icon aria-hidden="true" className={cn('mt-0.5 h-4 w-4 shrink-0', icon)} />
        <p className="min-w-0 flex-1 break-words">
          <span className="sr-only">{`${word}: `}</span>
          {t.text}
        </p>
        <button
          type="button"
          onClick={onDismiss}
          aria-label="Dismiss notification"
          className="-m-1 flex h-7 w-7 shrink-0 items-center justify-center rounded-control text-slate-300 hover:bg-white/10 hover:text-white"
        >
          <X aria-hidden="true" className="h-4 w-4" />
        </button>
      </div>
    );
  };

  return (
    <div className="pointer-events-none fixed inset-x-0 bottom-[calc(4.5rem+env(safe-area-inset-bottom))] z-[60] flex flex-col items-center gap-2 p-4 sm:items-end sm:p-6 lg:bottom-[env(safe-area-inset-bottom)]">
      <div role="status" aria-live="polite" aria-atomic="true" className="contents">
        {toast && toast.type !== 'error' ? card(toast) : null}
      </div>
      <div role="alert" aria-atomic="true" className="contents">
        {toast && toast.type === 'error' ? card(toast) : null}
      </div>
    </div>
  );
};
