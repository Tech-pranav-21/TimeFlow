import React from 'react';
import { cn } from './cn.js';

export type CardPadding = 'none' | 'sm' | 'md' | 'lg';

const PADDING: Record<CardPadding, string> = {
  none: '',
  sm:   'p-4',
  md:   'p-4 sm:p-5',
  lg:   'p-5 sm:p-6',
};

export interface CardProps extends React.HTMLAttributes<HTMLElement> {
  as?: 'div' | 'section' | 'article' | 'li';
  padding?: CardPadding;
  /** Tints the border and background to signal a state. */
  tone?: 'default' | 'sunken' | 'raised' | 'success' | 'warning' | 'danger' | 'brand';
}

const TONES: Record<NonNullable<CardProps['tone']>, string> = {
  default: 'border-line   bg-surface',
  sunken:  'border-line   bg-surface-sunken',
  raised:  'border-line   bg-surface-raised shadow-lift',
  success: 'border-emerald-200 bg-emerald-50/70',
  warning: 'border-amber-200   bg-amber-50/70',
  danger:  'border-rose-200    bg-rose-50/70',
  brand:   'border-brand-200   bg-brand-50/70',
};

/** The one container surface: surface fill, hairline border, soft shadow, one radius. */
export const Card: React.FC<CardProps> = ({ as: Tag = 'div', padding = 'md', tone = 'default', className, children, ...rest }) => (
  <Tag className={cn('rounded-card border shadow-card', TONES[tone], PADDING[padding], className)} {...rest}>
    {children}
  </Tag>
);

export interface SectionHeadingProps {
  title: React.ReactNode;
  description?: React.ReactNode;
  /** A lucide icon element, shown in a small tinted tile. */
  icon?: React.ReactNode;
  actions?: React.ReactNode;
  /** Heading level; pick the one that keeps the outline in order (the page title is the h1). */
  level?: 2 | 3;
  id?: string;
  className?: string;
}

/** The heading row at the top of a card or a page section. */
export const SectionHeading: React.FC<SectionHeadingProps> = ({ title, description, icon, actions, level = 2, id, className }) => {
  const Heading = level === 2 ? 'h2' : 'h3';
  return (
    <div className={cn('flex flex-wrap items-start justify-between gap-x-3 gap-y-2', className)}>
      <div className="flex min-w-0 items-start gap-3">
        {icon && (
          <span
            aria-hidden="true"
            className="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-control bg-brand-50 text-brand-600 ring-1 ring-inset ring-brand-100 [&>svg]:h-4 [&>svg]:w-4"
          >
            {icon}
          </span>
        )}
        <div className="min-w-0">
          <Heading id={id} className="text-base font-semibold leading-6 text-ink">
            {title}
          </Heading>
          {description && <p className="mt-0.5 text-sm text-ink-muted">{description}</p>}
        </div>
      </div>
      {actions && <div className="flex shrink-0 flex-wrap items-center gap-2">{actions}</div>}
    </div>
  );
};
