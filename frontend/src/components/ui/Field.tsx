import React, { useId, useState } from 'react';
import { ChevronDown, Eye, EyeOff, Search } from 'lucide-react';
import { cn } from './cn.js';

/* ------------------------------------------------------------------------------------------------
 * Form controls. The look lives here once; every page uses these instead of repeating long class
 * lists. A control is always labelled through Field (a real <label for>), and a validation message is
 * tied to its control with aria-describedby / aria-invalid, so assistive technology reads both.
 * ---------------------------------------------------------------------------------------------- */

export type ControlSize = 'sm' | 'md';

const CONTROL =
  'block w-full rounded-control border border-field bg-surface text-ink shadow-xs transition-colors placeholder:text-ink-subtle hover:border-ink-subtle focus-visible:border-brand-600 focus-visible:outline-2 focus-visible:outline-offset-0 focus-visible:outline-brand-500 disabled:bg-surface-sunken disabled:text-ink-subtle disabled:hover:border-field aria-[invalid=true]:border-rose-600 aria-[invalid=true]:focus-visible:outline-rose-600';

/** The same field on a dark panel (the running-timer card): translucent fill, light border. */
const CONTROL_INVERSE =
  'block w-full rounded-control border border-white/40 bg-white/10 text-white transition-colors placeholder:text-brand-200 hover:border-white/70 focus-visible:border-white focus-visible:outline-2 focus-visible:outline-offset-0 focus-visible:outline-white disabled:opacity-60';

// 16px on a phone stops iOS from zooming the page when a field gets focus; 14px from the sm breakpoint up.
const CONTROL_SIZES: Record<ControlSize, string> = {
  sm: 'h-9 px-3 text-base sm:text-sm',
  md: 'h-10 px-3 text-base sm:text-sm',
};

export interface InputProps extends Omit<React.InputHTMLAttributes<HTMLInputElement>, 'size'> {
  size?: ControlSize;
  /** Style for a dark panel (light text, translucent fill). */
  inverse?: boolean;
}

export const Input = React.forwardRef<HTMLInputElement, InputProps>(function Input(
  { size = 'md', inverse = false, className, ...rest },
  ref
) {
  return <input ref={ref} className={cn(inverse ? CONTROL_INVERSE : CONTROL, CONTROL_SIZES[size], className)} {...rest} />;
});

export interface SelectProps extends Omit<React.SelectHTMLAttributes<HTMLSelectElement>, 'size'> {
  size?: ControlSize;
  /** Classes for the wrapper (width etc.); `className` goes to the <select> itself. */
  wrapperClassName?: string;
}

export const Select = React.forwardRef<HTMLSelectElement, SelectProps>(function Select(
  { size = 'md', className, wrapperClassName, children, ...rest },
  ref
) {
  return (
    <div className={cn('relative', wrapperClassName)}>
      <select ref={ref} className={cn(CONTROL, CONTROL_SIZES[size], 'appearance-none pr-9', className)} {...rest}>
        {children}
      </select>
      <ChevronDown aria-hidden="true" className="pointer-events-none absolute right-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-muted" />
    </div>
  );
});

export type TextareaProps = React.TextareaHTMLAttributes<HTMLTextAreaElement>;

export const Textarea = React.forwardRef<HTMLTextAreaElement, TextareaProps>(function Textarea(
  { className, rows = 3, ...rest },
  ref
) {
  return (
    <textarea ref={ref} rows={rows} className={cn(CONTROL, 'min-h-20 px-3 py-2 text-base sm:text-sm', className)} {...rest} />
  );
});

/** A search box: a leading magnifier and type="search". Give it an accessible name with aria-label or a Field. */
export const SearchInput = React.forwardRef<HTMLInputElement, InputProps & { wrapperClassName?: string }>(function SearchInput(
  { className, wrapperClassName, size = 'md', ...rest },
  ref
) {
  return (
    <div className={cn('relative', wrapperClassName)}>
      <Search aria-hidden="true" className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-muted" />
      <Input ref={ref} type="search" size={size} className={cn('pl-9', className)} {...rest} />
    </div>
  );
});

/** A password box with a show/hide control. The toggle is a real button with a name and pressed state. */
export const PasswordInput = React.forwardRef<HTMLInputElement, InputProps>(function PasswordInput(
  { className, ...rest },
  ref
) {
  const [visible, setVisible] = useState(false);
  return (
    <div className="relative">
      <Input ref={ref} {...rest} type={visible ? 'text' : 'password'} className={cn('pr-11', className)} />
      <button
        type="button"
        onClick={() => setVisible(v => !v)}
        aria-label={visible ? 'Hide password' : 'Show password'}
        aria-pressed={visible}
        className="absolute right-1 top-1/2 flex h-8 w-8 -translate-y-1/2 items-center justify-center rounded-control text-ink-muted hover:bg-surface-sunken hover:text-ink"
      >
        {visible ? <EyeOff aria-hidden="true" className="h-4 w-4" /> : <Eye aria-hidden="true" className="h-4 w-4" />}
      </button>
    </div>
  );
});

/* ------------------------------------------------------------------------------------------------
 * Field: label + control + hint + error, wired together.
 * ---------------------------------------------------------------------------------------------- */

export interface FieldControlProps {
  id: string;
  'aria-describedby'?: string;
  'aria-invalid'?: true;
  required?: boolean;
}

export interface FieldProps {
  label: React.ReactNode;
  /** One control element (it receives id / aria-describedby / aria-invalid), or a render function. */
  children: React.ReactElement | ((control: FieldControlProps) => React.ReactNode);
  hint?: React.ReactNode;
  error?: React.ReactNode;
  required?: boolean;
  optional?: boolean;
  /** Visually hide the label (it stays for assistive technology). */
  hideLabel?: boolean;
  className?: string;
}

export const Field: React.FC<FieldProps> = ({ label, children, hint, error, required, optional, hideLabel, className }) => {
  const autoId = useId();
  const childId = React.isValidElement(children) ? (children.props as { id?: string }).id : undefined;
  const id = childId ?? autoId;
  const hintId = `${id}-hint`;
  const errorId = `${id}-error`;
  const describedBy = [hint ? hintId : '', error ? errorId : ''].filter(Boolean).join(' ') || undefined;

  const control: FieldControlProps = {
    id,
    'aria-describedby': describedBy,
    'aria-invalid': error ? true : undefined,
    required: required || undefined,
  };

  const rendered =
    typeof children === 'function'
      ? children(control)
      : React.cloneElement(children as React.ReactElement<Record<string, unknown>>, {
          id,
          'aria-describedby': describedBy,
          'aria-invalid': error ? true : undefined,
          ...(required ? { required: true } : {}),
        });

  return (
    <div className={cn('min-w-0', className)}>
      <label htmlFor={id} className={cn('mb-1.5 block text-sm font-medium text-ink-soft', hideLabel && 'sr-only')}>
        {label}
        {required && (
          <span aria-hidden="true" className="ml-0.5 text-rose-700">
            *
          </span>
        )}
        {optional && <span className="ml-1 font-normal text-ink-subtle">(optional)</span>}
      </label>
      {rendered}
      {hint && (
        <p id={hintId} className="mt-1.5 text-xs text-ink-subtle">
          {hint}
        </p>
      )}
      {error && (
        <p id={errorId} role="alert" className="mt-1.5 text-xs font-medium text-rose-700">
          {error}
        </p>
      )}
    </div>
  );
};
