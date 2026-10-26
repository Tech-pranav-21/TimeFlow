import React from 'react';
import { cn } from './cn.js';

const FILL = { brand: 'bg-brand-600', success: 'bg-emerald-600', warning: 'bg-amber-500', danger: 'bg-rose-600', neutral: 'bg-slate-500' } as const;

export interface ProgressBarProps {
  /** 0-100; values outside are clamped. */
  value: number;
  /** Names what is measured. Required: a bar with no name is just decoration. */
  label: string;
  tone?: keyof typeof FILL;
  size?: 'sm' | 'md';
  /** Overrides the fill colour (for user-chosen category colours). */
  color?: string;
  className?: string;
}

export const ProgressBar: React.FC<ProgressBarProps> = ({ value, label, tone = 'brand', size = 'md', color, className }) => {
  const pct = Math.max(0, Math.min(100, Number.isFinite(value) ? value : 0));
  return (
    <div
      role="progressbar"
      aria-label={label}
      aria-valuemin={0}
      aria-valuemax={100}
      aria-valuenow={Math.round(pct)}
      className={cn('w-full overflow-hidden rounded-full bg-line', size === 'sm' ? 'h-1.5' : 'h-2', className)}
    >
      <div
        className={cn('h-full rounded-full transition-[width] duration-500', !color && FILL[tone])}
        style={{ width: `${pct}%`, ...(color ? { backgroundColor: color } : {}) }}
      />
    </div>
  );
};
