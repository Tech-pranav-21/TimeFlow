import React from 'react';
import { cn } from './cn.js';

export interface SegmentOption<T extends string> {
  value: T;
  label: React.ReactNode;
  icon?: React.ReactNode;
  /** Accessible name when the label alone is not enough (for example an icon-only option). */
  ariaLabel?: string;
}

export interface SegmentedControlProps<T extends string> {
  /** Names the group for assistive technology, for example "Task filter". */
  label: string;
  value: T;
  onChange: (value: T) => void;
  options: SegmentOption<T>[];
  size?: 'sm' | 'md';
  className?: string;
}

/**
 * A small set of mutually exclusive views or filters. Each option is a button with aria-pressed, so the current one
 * is announced; the visible selected style is a raised white segment, not colour alone.
 */
export function SegmentedControl<T extends string>({ label, value, onChange, options, size = 'md', className }: SegmentedControlProps<T>) {
  return (
    <div
      role="group"
      aria-label={label}
      className={cn('inline-flex max-w-full gap-0.5 overflow-x-auto rounded-control bg-surface-sunken p-0.5 ring-1 ring-inset ring-line-strong', className)}
    >
      {options.map(o => {
        const selected = o.value === value;
        return (
          <button
            key={o.value}
            type="button"
            aria-pressed={selected}
            aria-label={o.ariaLabel}
            onClick={() => onChange(o.value)}
            className={cn(
              'inline-flex shrink-0 items-center justify-center gap-1.5 whitespace-nowrap rounded-[calc(var(--radius-control)-2px)] font-medium transition-colors',
              size === 'sm' ? 'h-7 px-2.5 text-xs pointer-coarse:h-9' : 'h-9 px-3 text-sm pointer-coarse:h-10',
              selected ? 'bg-surface text-ink shadow-card' : 'text-ink-muted hover:text-ink'
            )}
          >
            {o.icon}
            {o.label}
          </button>
        );
      })}
    </div>
  );
}
