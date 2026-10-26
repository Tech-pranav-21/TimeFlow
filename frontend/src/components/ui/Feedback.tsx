import React from 'react';
import { AlertCircle, RefreshCw, SearchX, ServerCrash } from 'lucide-react';
import { cn } from './cn.js';
import { Button } from './Button.js';
import { Spinner } from './Spinner.js';

/** A grey placeholder block shown while content loads. */
export const Skeleton: React.FC<{ className?: string }> = ({ className }) => (
  <div aria-hidden="true" className={cn('animate-pulse rounded-card bg-line/70', className)} />
);

/**
 * Loading indicator. With `skeleton` it renders placeholder shapes under a hidden label;
 * without it, a spinner + visible text.
 */
export const LoadingState: React.FC<{ label?: string; className?: string; skeleton?: boolean }> = ({
  label = 'Loading…',
  className,
  skeleton = false,
}) =>
  skeleton ? (
    <div role="status" aria-busy="true" className={cn('space-y-4', className)}>
      <span className="sr-only">{label}</span>
      <Skeleton className="h-8 w-52" />
      <div className="grid gap-4 sm:grid-cols-3">
        <Skeleton className="h-28" />
        <Skeleton className="h-28" />
        <Skeleton className="h-28" />
      </div>
      <Skeleton className="h-64" />
    </div>
  ) : (
    <div role="status" aria-busy="true" className={cn('flex min-h-48 flex-col items-center justify-center gap-3 text-sm text-ink-muted', className)}>
      <Spinner size="md" className="text-brand-600" />
      <span className="font-medium">{label}</span>
    </div>
  );

export interface EmptyStateProps {
  /** A lucide icon element. */
  icon?: React.ReactNode;
  title: React.ReactNode;
  description?: React.ReactNode;
  action?: React.ReactNode;
  className?: string;
}

/** "Nothing here yet": one short title, one helpful sentence, at most one action. */
export const EmptyState: React.FC<EmptyStateProps> = ({ icon, title, description, action, className }) => (
  <div className={cn('flex flex-col items-center rounded-card border border-dashed border-line-strong bg-surface-sunken/40 px-6 py-10 text-center', className)}>
    {icon && (
      <span
        aria-hidden="true"
        className="mb-4 flex h-12 w-12 items-center justify-center rounded-card border border-line bg-surface text-ink-muted shadow-card [&>svg]:h-6 [&>svg]:w-6"
      >
        {icon}
      </span>
    )}
    <p className="text-sm font-semibold text-ink">{title}</p>
    {description && <p className="mt-1.5 max-w-xs text-sm text-ink-muted">{description}</p>}
    {action && <div className="mt-5">{action}</div>}
  </div>
);

export interface ErrorStateProps {
  title?: React.ReactNode;
  description?: React.ReactNode;
  onRetry?: () => void;
  retryLabel?: string;
  className?: string;
}

/** A failed load, announced immediately, with a retry when there is one. */
export const ErrorState: React.FC<ErrorStateProps> = ({
  title = 'Something went wrong',
  description,
  onRetry,
  retryLabel = 'Try again',
  className,
}) => (
  <div role="alert" className={cn('flex flex-col items-center rounded-card border border-rose-200 bg-rose-50/60 px-6 py-10 text-center', className)}>
    <span className="mb-3 flex h-12 w-12 items-center justify-center rounded-card border border-rose-200 bg-white shadow-card">
      <ServerCrash aria-hidden="true" className="h-6 w-6 text-rose-600" />
    </span>
    <p className="text-sm font-semibold text-rose-950">{title}</p>
    {description && <p className="mt-1.5 max-w-xs text-sm text-rose-900/80">{description}</p>}
    {onRetry && (
      <Button
        variant="secondary"
        size="sm"
        className="mt-5"
        leadingIcon={<RefreshCw aria-hidden="true" className="h-3.5 w-3.5" />}
        onClick={onRetry}
      >
        {retryLabel}
      </Button>
    )}
  </div>
);
