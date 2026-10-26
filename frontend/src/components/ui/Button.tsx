import React from 'react';
import { cn } from './cn.js';
import { Spinner } from './Spinner.js';

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'subtle' | 'danger' | 'danger-subtle' | 'ghost-danger' | 'warning';
export type ButtonSize = 'sm' | 'md' | 'lg';

const BASE =
  'inline-flex items-center justify-center gap-2 rounded-control font-semibold whitespace-nowrap transition-all duration-150 select-none disabled:pointer-events-none disabled:opacity-50 focus-visible:outline-2 focus-visible:outline-offset-2';

const VARIANTS: Record<ButtonVariant, string> = {
  primary:
    'bg-brand-600 text-white shadow-sm hover:bg-brand-700 hover:shadow-md active:bg-brand-800 active:shadow-sm',
  secondary:
    'border border-line-strong bg-surface text-ink-soft shadow-sm hover:bg-surface-sunken hover:text-ink hover:border-line-strong active:bg-line',
  ghost:
    'text-ink-muted hover:bg-surface-sunken hover:text-ink active:bg-line',
  subtle:
    'bg-brand-50 text-brand-700 hover:bg-brand-100 active:bg-brand-200',
  danger:
    'bg-rose-600 text-white shadow-sm hover:bg-rose-700 hover:shadow-md active:bg-rose-800',
  /** A consequential but reversible action: amber, not the red of deleting. */
  warning:
    'bg-amber-600 text-white shadow-sm hover:bg-amber-700 hover:shadow-md active:bg-amber-800',
  'danger-subtle':
    'text-rose-700 hover:bg-rose-50 active:bg-rose-100',
  /** A quiet icon button that turns red on hover: for delete icons in lists. */
  'ghost-danger':
    'text-ink-muted hover:bg-rose-50 hover:text-rose-700 active:bg-rose-100',
};

const SIZES: Record<ButtonSize, string> = {
  sm: 'h-8 px-3 text-xs gap-1.5 pointer-coarse:min-h-10',
  md: 'h-10 px-4 text-sm pointer-coarse:min-h-11',
  lg: 'h-11 px-5 text-sm',
};

/** The class list a Button uses, for the rare case the control has to be an anchor. */
export function buttonClasses(variant: ButtonVariant = 'primary', size: ButtonSize = 'md', fullWidth = false): string {
  return cn(BASE, VARIANTS[variant], SIZES[size], fullWidth && 'w-full');
}

export interface ButtonProps extends React.ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  /** Shows a spinner, sets aria-busy and blocks further clicks while keeping the label readable. */
  loading?: boolean;
  fullWidth?: boolean;
  leadingIcon?: React.ReactNode;
  trailingIcon?: React.ReactNode;
}

export const Button = React.forwardRef<HTMLButtonElement, ButtonProps>(function Button(
  { variant = 'primary' as ButtonVariant, size = 'md' as ButtonSize, loading = false, fullWidth = false, leadingIcon, trailingIcon, className, children, disabled, type = 'button', ...rest },
  ref
) {
  return (
    <button
      ref={ref}
      type={type}
      disabled={disabled || loading}
      aria-busy={loading || undefined}
      className={cn(buttonClasses(variant, size, fullWidth), className)}
      {...rest}
    >
      {loading ? <Spinner size="sm" /> : leadingIcon}
      {children}
      {!loading && trailingIcon}
    </button>
  );
});

const ICON_SIZES: Record<'sm' | 'md', string> = {
  sm: 'h-8 w-8 pointer-coarse:h-10 pointer-coarse:w-10',
  md: 'h-10 w-10 pointer-coarse:h-11 pointer-coarse:w-11',
};

export interface IconButtonProps extends Omit<React.ButtonHTMLAttributes<HTMLButtonElement>, 'children' | 'aria-label'> {
  /** Required: the accessible name (also shown as a tooltip). An icon alone is not a name. */
  label: string;
  icon: React.ReactNode;
  variant?: Exclude<ButtonVariant, 'primary'> | 'primary';
  size?: 'sm' | 'md';
}

export const IconButton = React.forwardRef<HTMLButtonElement, IconButtonProps>(function IconButton(
  { label, icon, variant = 'ghost' as ButtonVariant, size = 'md' as 'sm' | 'md', className, type = 'button', title, ...rest },
  ref
) {
  return (
    <button
      ref={ref}
      type={type}
      aria-label={label}
      title={title ?? label}
      className={cn(BASE, 'shrink-0', VARIANTS[variant], ICON_SIZES[size], className)}
      {...rest}
    >
      {icon}
    </button>
  );
});
