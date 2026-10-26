import React from 'react';
import { cn } from './cn.js';

export interface PageHeaderProps {
  /** The page title: the single h1 of the page. */
  title: React.ReactNode;
  description?: React.ReactNode;
  /** A short label above the title (for example a period or a state). */
  eyebrow?: React.ReactNode;
  /** Page-level actions, right-aligned from the sm breakpoint up. */
  actions?: React.ReactNode;
  className?: string;
}

export const PageHeader: React.FC<PageHeaderProps> = ({ title, description, eyebrow, actions, className }) => (
  <header className={cn('flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between', className)}>
    <div className="min-w-0">
      {eyebrow && (
        <p className="mb-1.5 text-xs font-semibold uppercase tracking-widest text-brand-600">
          {eyebrow}
        </p>
      )}
      <h1 data-page-title tabIndex={-1} className="text-2xl font-bold tracking-tight text-ink focus:outline-none sm:text-3xl">
        {title}
      </h1>
      {description && (
        <p className="mt-1.5 max-w-2xl text-sm leading-relaxed text-ink-muted">
          {description}
        </p>
      )}
    </div>
    {actions && <div className="flex shrink-0 flex-wrap items-center gap-2">{actions}</div>}
  </header>
);
