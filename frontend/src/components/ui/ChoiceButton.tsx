import React from 'react';
import { cn } from './cn.js';

export interface ChoiceButtonProps extends Omit<React.ButtonHTMLAttributes<HTMLButtonElement>, 'title'> {
  /** A lucide icon element. */
  icon: React.ReactNode;
  title: React.ReactNode;
  description?: React.ReactNode;
  /** The recommended option gets the brand outline; the others are neutral. */
  emphasis?: boolean;
}

/** A large, full-width option in a dialog that asks "which way do you want this to go?". Each one is a real button. */
export const ChoiceButton: React.FC<ChoiceButtonProps> = ({ icon, title, description, emphasis = false, className, type = 'button', ...rest }) => (
  <button
    type={type}
    className={cn(
      'group flex w-full items-start gap-3 rounded-card border p-4 text-left transition-colors disabled:pointer-events-none disabled:opacity-55',
      emphasis ? 'border-brand-300 bg-brand-50/60 hover:border-brand-500 hover:bg-brand-50' : 'border-line-strong bg-surface hover:border-ink-subtle hover:bg-surface-sunken',
      className
    )}
    {...rest}
  >
    <span aria-hidden="true" className={cn('mt-0.5 shrink-0 rounded-control p-2 [&>svg]:h-4 [&>svg]:w-4', emphasis ? 'bg-brand-600 text-white' : 'bg-surface-sunken text-ink-soft ring-1 ring-line')}>
      {icon}
    </span>
    <span className="min-w-0">
      <span className="block text-sm font-semibold text-ink">{title}</span>
      {description && <span className="mt-0.5 block text-sm text-ink-muted">{description}</span>}
    </span>
  </button>
);
