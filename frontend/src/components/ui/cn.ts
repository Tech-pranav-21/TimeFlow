/** Joins class names, skipping anything falsy. Deliberately tiny: no dependency, no Tailwind merging. */
export type ClassValue = string | false | null | undefined;

export function cn(...parts: ClassValue[]): string {
  return parts.filter(Boolean).join(' ');
}
