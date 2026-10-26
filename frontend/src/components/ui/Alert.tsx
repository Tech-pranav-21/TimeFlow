import React from 'react';
import { AlertCircle, AlertTriangle, CheckCircle2, Info, X } from 'lucide-react';
import { cn } from './cn.js';

export type AlertTone = 'info' | 'success' | 'warning' | 'danger';

const TONES: Record<AlertTone, { box: string; icon: string; Icon: React.ComponentType<{ className?: string }> }> = {
  info: { box: 'border-sky-200 bg-sky-50 text-sky-950', icon: 'text-sky-700', Icon: Info },
  success: { box: 'border-emerald-200 bg-emerald-50 text-emerald-950', icon: 'text-emerald-700', Icon: CheckCircle2 },
  warning: { box: 'border-amber-200 bg-amber-50 text-amber-950', icon: 'text-amber-700', Icon: AlertTriangle },
  danger: { box: 'border-rose-200 bg-rose-50 text-rose-950', icon: 'text-rose-700', Icon: AlertCircle },
};

export interface AlertProps {
  tone?: AlertTone;
  title?: React.ReactNode;
  children?: React.ReactNode;
  /** Adds a dismiss button. */
  onDismiss?: () => void;
  /** Overrides the role; by default errors are announced immediately (alert) and everything else politely (status). */
  role?: 'alert' | 'status';
  action?: React.ReactNode;
  className?: string;
}

export const Alert: React.FC<AlertProps> = ({ tone = 'info', title, children, onDismiss, role, action, className }) => {
  const { box, icon, Icon } = TONES[tone];
  return (
    <div role={role ?? (tone === 'danger' ? 'alert' : 'status')} className={cn('flex items-start gap-3 rounded-card border px-3.5 py-3 text-sm', box, className)}>
      <Icon aria-hidden="true" className={cn('mt-0.5 h-4 w-4 shrink-0', icon)} />
      <div className="min-w-0 flex-1">
        {title && <p className="font-semibold">{title}</p>}
        {children && <div className={cn(title && 'mt-0.5', 'break-words')}>{children}</div>}
        {action && <div className="mt-2">{action}</div>}
      </div>
      {onDismiss && (
        <button
          type="button"
          onClick={onDismiss}
          aria-label="Dismiss message"
          className="-m-1 flex h-7 w-7 shrink-0 items-center justify-center rounded-control opacity-70 hover:bg-black/5 hover:opacity-100"
        >
          <X aria-hidden="true" className="h-4 w-4" />
        </button>
      )}
    </div>
  );
};
