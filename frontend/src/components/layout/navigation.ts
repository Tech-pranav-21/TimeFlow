import type React from 'react';
import { BarChart3, CalendarDays, CheckSquare, Clock, GraduationCap, LayoutDashboard, Milestone, Settings, User } from 'lucide-react';
import type { NavTab } from '../../context/TimeFlowContext.js';

export interface NavItem {
  id: NavTab;
  label: string;
  shortLabel?: string;
  icon: React.ComponentType<{ className?: string }>;
}

export interface NavGroup {
  label: string;
  items: NavItem[];
}

/** The application's navigation: same nine destinations as before, grouped so the sidebar has some hierarchy. */
export const NAV_GROUPS: NavGroup[] = [
  {
    label: 'Workspace',
    items: [
      { id: 'dashboard', label: 'Dashboard', icon: LayoutDashboard },
      { id: 'timetable', label: 'Timetable', icon: CalendarDays },
      { id: 'tasks', label: 'Tasks', icon: CheckSquare },
      { id: 'tracking', label: 'Actual Time', shortLabel: 'Tracking', icon: Clock },
      { id: 'roadmap', label: 'Roadmap', icon: Milestone },
      { id: 'learning', label: 'Learning', icon: GraduationCap },
      { id: 'analytics', label: 'Analytics', icon: BarChart3 },
    ],
  },
  {
    label: 'Account',
    items: [
      { id: 'profile', label: 'Profile', icon: User },
      { id: 'settings', label: 'Settings', icon: Settings },
    ],
  },
];

export const NAV_ITEMS: NavItem[] = NAV_GROUPS.flatMap(g => g.items);

export const MOBILE_PRIMARY_TABS: NavTab[] = ['dashboard', 'tasks', 'timetable', 'tracking'];

export function getMobilePrimaryNavItems(): NavItem[] {
  return MOBILE_PRIMARY_TABS
    .map(id => NAV_ITEMS.find(item => item.id === id))
    .filter((item): item is NavItem => Boolean(item));
}

export function isMobileSecondaryTab(tab: NavTab): boolean {
  return !MOBILE_PRIMARY_TABS.includes(tab);
}

export function navLabel(tab: NavTab): string {
  return NAV_ITEMS.find(i => i.id === tab)?.label ?? 'Dashboard';
}

/** First letter of the person's name for the avatar circle. */
export function initialOf(name: string | undefined | null): string {
  return (name ?? '').trim().charAt(0).toUpperCase() || '?';
}
