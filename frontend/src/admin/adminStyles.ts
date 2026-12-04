import { cn } from '../components/ui/cn.js';

/**
 * UI/UX pass: the one place the admin area's look is defined.
 *
 * The admin area is deliberately a dark surface (it is a different place from the user app, and nobody should mistake
 * one for the other), but it is built from the same tokens: the brand accent, the control / card radii and the
 * 12px minimum text size. These are class lists, not components, because several admin tests walk the rendered element
 * tree and expect plain <button>, <a> and <input> host elements; a class list works on any of them.
 *
 * Contrast notes (checked against the slate-950 page and the slate-900 card): body text is slate-100 / white, secondary
 * text is slate-300 / slate-400 (7:1 or better on both), and slate-500 is not used for text any more (about 4:1 on
 * slate-950, less on cards). Borders that identify a control are slate-600 or lighter.
 */

/** A raised panel. */
export const ADMIN_CARD = 'rounded-card border border-slate-800 bg-slate-900';

/** The small caps heading above a group of cards or fields. */
export const ADMIN_SECTION_LABEL = 'text-xs font-semibold uppercase tracking-wider text-slate-400';

/** The label above a form control. */
export const ADMIN_FIELD_LABEL = 'mb-1.5 block text-xs font-semibold uppercase tracking-wider text-slate-300';

/** A text input or select on the dark page. */
export const ADMIN_CONTROL =
  'block h-10 w-full rounded-control border border-slate-600 bg-slate-950 px-3 text-base text-white ' +
  'placeholder:text-slate-400 hover:border-slate-500 focus-visible:border-brand-400 sm:text-sm ' +
  'disabled:cursor-not-allowed disabled:opacity-55';

export type AdminButtonVariant = 'secondary' | 'primary' | 'danger';
export type AdminButtonSize = 'sm' | 'md' | 'lg';

const BUTTON_BASE =
  'inline-flex items-center justify-center gap-1.5 rounded-control border font-semibold whitespace-nowrap transition-colors ' +
  'disabled:cursor-not-allowed disabled:opacity-45 aria-disabled:cursor-not-allowed aria-disabled:opacity-45';

const BUTTON_VARIANTS: Record<AdminButtonVariant, string> = {
  secondary:
    'border-slate-600 text-slate-100 hover:border-slate-500 hover:bg-slate-800 ' +
    'disabled:hover:bg-transparent aria-disabled:hover:bg-transparent',
  primary:
    'border-transparent bg-brand-600 text-white hover:bg-brand-500 ' +
    'disabled:hover:bg-brand-600 aria-disabled:hover:bg-brand-600',
  // Destructive actions are outlined in red and always carry their own word (and usually an icon): never colour alone.
  danger:
    'border-rose-500/50 text-rose-300 hover:bg-rose-500/10 ' +
    'disabled:hover:bg-transparent aria-disabled:hover:bg-transparent',
};

const BUTTON_SIZES: Record<AdminButtonSize, string> = {
  sm: 'h-8 px-2.5 text-xs pointer-coarse:min-h-11',
  md: 'h-10 px-3.5 text-sm pointer-coarse:min-h-11',
  lg: 'h-11 px-5 text-sm',
};

/** Classes for a button (or a link that acts like one) on the dark admin page. */
export function adminButton(variant: AdminButtonVariant = 'secondary', size: AdminButtonSize = 'md', extra?: string): string {
  return cn(BUTTON_BASE, BUTTON_VARIANTS[variant], BUTTON_SIZES[size], extra);
}

export type AdminTone = 'success' | 'warning' | 'danger' | 'neutral' | 'brand';

/** Classes for a pill badge. The words inside the pill carry the meaning; the tint only reinforces it. */
const BADGE_BASE = 'inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-semibold whitespace-nowrap';

const BADGE_TONES: Record<AdminTone, string> = {
  success: 'bg-emerald-500/10 text-emerald-300 border-emerald-500/30',
  warning: 'bg-amber-500/10 text-amber-300 border-amber-500/30',
  danger: 'bg-rose-500/10 text-rose-300 border-rose-500/30',
  neutral: 'bg-slate-800 text-slate-400 border-slate-700',
  brand: 'bg-brand-500/10 text-brand-300 border-brand-500/30',
};

export function adminBadge(tone: AdminTone, extra?: string): string {
  return cn(BADGE_BASE, BADGE_TONES[tone], extra);
}

/** Colours for a notice box (error / success / warning / information). */
export const ADMIN_NOTICE_TONES = {
  danger: 'border-rose-500/30 bg-rose-500/10 text-rose-200',
  success: 'border-emerald-500/30 bg-emerald-500/10 text-emerald-200',
  warning: 'border-amber-500/30 bg-amber-500/10 text-amber-200',
  info: 'border-slate-700 bg-slate-900 text-slate-200',
} as const;

/** Wrapper for a table that may be wider than the screen: it scrolls sideways, inside itself, and can be scrolled by keyboard. */
export const ADMIN_TABLE_SCROLLER = 'relative w-full max-w-full overflow-x-auto rounded-card border border-slate-800';
export const ADMIN_TH = 'px-3 py-3 text-left text-xs font-semibold uppercase tracking-wider text-slate-400';
