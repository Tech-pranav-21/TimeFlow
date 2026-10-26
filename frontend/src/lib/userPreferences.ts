import type { UserSettings } from '../types.js';

export type TimeFormat = UserSettings['timeFormat'];
export type ThemePreference = UserSettings['theme'];
export const THEME_STORAGE_KEY = 'timeflow-theme';

export function storedTheme(storage: Pick<Storage, 'getItem'> | null | undefined): ThemePreference | null {
  const value = storage?.getItem(THEME_STORAGE_KEY);
  return value === 'light' || value === 'dark' || value === 'system' ? value : null;
}

export function formatTimeOfDay(value: string, timeFormat: TimeFormat = '24h'): string {
  const match = /^(\d{1,2}):(\d{2})(?::(\d{2}))?$/.exec(value);
  if (!match) return value;
  const hours = Number(match[1]);
  const minutes = match[2];
  const seconds = match[3] ? `:${match[3]}` : '';
  if (hours > 23 || Number(minutes) > 59 || (match[3] && Number(match[3]) > 59)) return value;
  if (timeFormat === '24h') return `${String(hours).padStart(2, '0')}:${minutes}${seconds}`;
  return `${hours % 12 || 12}:${minutes}${seconds} ${hours < 12 ? 'AM' : 'PM'}`;
}

export function formatTimeRange(value: string, timeFormat: TimeFormat = '24h'): string {
  return value.replace(/\b\d{1,2}:\d{2}(?::\d{2})?\b/g, time => formatTimeOfDay(time, timeFormat));
}

export function resolveTheme(theme: ThemePreference, systemIsDark: boolean): 'light' | 'dark' {
  return theme === 'system' ? (systemIsDark ? 'dark' : 'light') : theme;
}

export function applyTheme(theme: ThemePreference, systemIsDark = false): 'light' | 'dark' {
  const resolved = resolveTheme(theme, systemIsDark);
  document.documentElement.dataset.theme = resolved;
  document.documentElement.style.colorScheme = resolved;
  return resolved;
}
