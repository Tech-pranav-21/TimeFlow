import React from 'react';
import { cn } from './cn.js';

export type BadgeTone = 'neutral' | 'brand' | 'success' | 'warning' | 'danger' | 'info';

const TONES: Record<BadgeTone, string> = {
  neutral: 'bg-surface-sunken text-ink-soft ring-line-strong',
  brand: 'bg-brand-50 text-brand-700 ring-brand-200',
  success: 'bg-emerald-50 text-emerald-800 ring-emerald-200',
  warning: 'bg-amber-50 text-amber-800 ring-amber-200',
  danger: 'bg-rose-50 text-rose-700 ring-rose-200',
  info: 'bg-sky-50 text-sky-800 ring-sky-200',
};

export interface BadgeProps extends React.HTMLAttributes<HTMLSpanElement> {
  tone?: BadgeTone;
  /** A small lucide icon element shown before the text. */
  icon?: React.ReactNode;
  pill?: boolean;
}

export const Badge: React.FC<BadgeProps> = ({ tone = 'neutral', icon, pill = false, className, children, ...rest }) => (
  <span
    className={cn(
      'inline-flex items-center gap-1 px-2 py-0.5 text-xs font-medium ring-1 ring-inset [&>svg]:h-3 [&>svg]:w-3 [&>svg]:shrink-0',
      pill ? 'rounded-full' : 'rounded-md',
      TONES[tone],
      className
    )}
    {...rest}
  >
    {icon}
    {children}
  </span>
);

/**
 * A category label: coloured dot + name on a neutral chip. The category colour is user-data,
 * so it is never used as a text or fill colour (white on an arbitrary colour cannot be guaranteed readable).
 */
export const CategoryChip: React.FC<{ name: string; color?: string; className?: string }> = ({ name, color, className }) => (
  <span className={cn('inline-flex max-w-full items-center gap-1.5 rounded-md bg-surface px-2 py-0.5 text-xs font-medium text-ink-soft ring-1 ring-inset ring-line-strong', className)}>
    <span aria-hidden="true" className="h-1.5 w-1.5 shrink-0 rounded-full" style={{ backgroundColor: color || '#94a3b8' }} />
    <span className="truncate">{name}</span>
  </span>
);

const PRIORITY_TONE: Record<string, BadgeTone> = { urgent: 'danger', high: 'warning', medium: 'info', low: 'neutral' };

/** Task priority as a labelled badge (the word is the signal; the tone only reinforces it). */
export const PriorityBadge: React.FC<{ priority: string; className?: string }> = ({ priority, className }) => (
  <Badge tone={PRIORITY_TONE[priority] ?? 'neutral'} className={cn('capitalize', className)}>
    {priority}
  </Badge>
);
