import { clsx, type ClassValue } from 'clsx';
import { twMerge } from 'tailwind-merge';

/**
 * Class name helper for shadcn/ui components.
 * Existing TimeFlow primitives in src/components/ui/ continue using ./cn.js untouched.
 */
export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}
