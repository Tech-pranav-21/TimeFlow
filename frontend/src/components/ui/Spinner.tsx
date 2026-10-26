import React from 'react';
import { cn } from './cn.js';

const SIZES = { sm: 'h-4 w-4', md: 'h-5 w-5', lg: 'h-8 w-8' } as const;

/** A decorative spinning ring. It is always paired with a text label (see LoadingState / Button), never used alone. */
export const Spinner: React.FC<{ size?: keyof typeof SIZES; className?: string }> = ({ size = 'md', className }) => (
  <svg
    aria-hidden="true"
    viewBox="0 0 24 24"
    fill="none"
    className={cn('animate-spin', SIZES[size], className)}
  >
    <circle cx="12" cy="12" r="9" stroke="currentColor" strokeWidth="3" className="opacity-20" />
    <path d="M21 12a9 9 0 0 0-9-9" stroke="currentColor" strokeWidth="3" strokeLinecap="round" />
  </svg>
);
