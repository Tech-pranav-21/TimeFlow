import React, { useEffect, useRef } from 'react';
import { Activity, BarChart3, FlaskConical, History, LayoutDashboard, LogOut, MessageSquare, ScrollText, Settings, ShieldCheck, Users } from 'lucide-react';
import { useAdminAuth } from './AdminAuthContext.js';
import { consumeAdminNavigation } from './adminFocus.js';
import { adminPathForSection, isPlainLeftClick, type AdminSection } from './adminRoute.js';
import { adminButton } from './adminStyles.js';

/**
 * TIMEFLOW-FIX-30 Stage 5: the one header every signed-in admin page shares - the page title and
 * "Signed in as" line and Sign out button that User Management already had (moved here
 * unchanged), plus the section navigation (Dashboard / Users) that Stage 5 needs and the admin
 * area did not previously have. Stage 7 adds "Audit Logs" to it; Stage 9 adds "System Health" (and lets the row scroll
 * sideways on a narrow screen, now that it has five links); Stage 10 adds "Settings" (six links). Navigation links are real anchors (so middle-click / "open in new
 * tab" still work) that switch section in place for an ordinary click.
 *
 * UI/UX pass: same content, same links and behaviour. The page title is still the one <h1>; it now also names the browser
 * tab, and takes keyboard focus after an in-app move so a screen reader announces where the administrator landed. The current
 * section is scrolled into view in the (sideways-scrolling) navigation on a phone.
 */

const NAV_ITEMS: { section: AdminSection; label: string; icon: React.ComponentType<{ className?: string }> }[] = [
  { section: 'dashboard', label: 'Dashboard', icon: LayoutDashboard },
  { section: 'users', label: 'Users', icon: Users },
  { section: 'demos', label: 'Demos', icon: FlaskConical },
  { section: 'audit-logs', label: 'Audit Logs', icon: ScrollText },
  { section: 'system-health', label: 'System Health', icon: Activity },
  { section: 'settings', label: 'Settings', icon: Settings },
];

export interface AdminHeaderProps {
  title: string;
  section: AdminSection;
  onNavigate: (section: AdminSection) => void;
}

export const AdminHeader: React.FC<AdminHeaderProps> = ({ title, section, onNavigate }) => {
  const { admin, logout } = useAdminAuth();
  const titleRef = useRef<HTMLHeadingElement>(null);
  const navRef = useRef<HTMLElement>(null);

  // The browser tab names the page ("Audit Logs - TimeFlow Admin"), so tabs, history and screen readers all say where this is.
  useEffect(() => {
    document.title = `${title} - TimeFlow Admin`;
  }, [title]);

  // After an in-app move (not a first load) put focus on the new page's title.
  useEffect(() => {
    if (consumeAdminNavigation()) titleRef.current?.focus({ preventScroll: true });
  }, []);

  // On a phone the six links scroll sideways: bring the current one into view without moving the page itself.
  useEffect(() => {
    const nav = navRef.current;
    const current = nav?.querySelector<HTMLElement>('[aria-current="page"]');
    if (nav && current && nav.scrollWidth > nav.clientWidth) {
      nav.scrollLeft = current.offsetLeft - (nav.clientWidth - current.offsetWidth) / 2;
    }
  }, [section]);

  return (
    <header className="sticky top-0 z-20 border-b border-slate-800 bg-slate-950 pt-[env(safe-area-inset-top)]">
      <div className="mx-auto flex max-w-7xl flex-wrap items-center justify-between gap-2.5 px-4 py-3 sm:px-6">
        <div className="flex min-w-0 flex-1 items-center gap-3">
          <span aria-hidden="true" className="flex h-9 w-9 shrink-0 items-center justify-center rounded-control bg-brand-500/15 text-brand-300">
            <ShieldCheck className="h-5 w-5" />
          </span>
          <div className="min-w-0">
            <h1 ref={titleRef} tabIndex={-1} className="truncate text-lg font-semibold leading-6 focus:outline-none">
              {title}
            </h1>
            {admin && <p className="truncate text-xs text-slate-400">Signed in as {admin.email}</p>}
          </div>
        </div>
        <div className="flex flex-wrap items-center gap-1.5 sm:gap-2">
          <button
            type="button"
            onClick={() => onNavigate('analytics')}
            className={adminButton(section === 'analytics' ? 'primary' : 'secondary', 'sm', 'shrink-0 sm:h-10 sm:px-3.5 sm:text-sm')}
            aria-label="Analytics"
          >
            <BarChart3 aria-hidden="true" className="h-4 w-4" /> <span className="hidden min-[380px]:inline">Analytics</span>
          </button>
          <button
            type="button"
            onClick={() => onNavigate('activity')}
            className={adminButton(section === 'activity' ? 'primary' : 'secondary', 'sm', 'shrink-0 sm:h-10 sm:px-3.5 sm:text-sm')}
            aria-label="User and platform activity"
          >
            <History aria-hidden="true" className="h-4 w-4" /> <span className="hidden min-[380px]:inline">Activity</span>
          </button>
          <button
            type="button"
            onClick={() => onNavigate('feedback')}
            className={adminButton(section === 'feedback' ? 'primary' : 'secondary', 'sm', 'shrink-0 sm:h-10 sm:px-3.5 sm:text-sm')}
            aria-label="Feedback and inquiries"
          >
            <MessageSquare aria-hidden="true" className="h-4 w-4" /> <span className="hidden min-[380px]:inline">Feedback</span>
          </button>
          <button type="button" onClick={() => logout()} className={adminButton('secondary', 'sm', 'shrink-0 sm:h-10 sm:px-3.5 sm:text-sm')}>
            <LogOut aria-hidden="true" className="h-4 w-4" /> <span>Sign out</span>
          </button>
        </div>
      </div>

      <nav
        ref={navRef}
        aria-label="Admin sections"
        className="mx-auto flex max-w-7xl gap-1 overflow-x-auto px-4 sm:px-6"
      >
        {NAV_ITEMS.map(({ section: target, label, icon: Icon }) => {
          const active = target === section;
          return (
            <a
              key={target}
              href={adminPathForSection(target)}
              aria-current={active ? 'page' : undefined}
              onClick={e => {
                // Leave modified / non-primary clicks to the browser (new tab, new window, ...).
                if (!isPlainLeftClick(e)) return;
                e.preventDefault();
                onNavigate(target);
              }}
              className={`-mb-px flex items-center gap-1.5 shrink-0 whitespace-nowrap border-b-2 px-3 py-3 text-sm font-semibold transition-colors pointer-coarse:py-3.5 ${
                active ? 'border-brand-400 text-white' : 'border-transparent text-slate-300 hover:border-slate-600 hover:text-white'
              }`}
            >
              <Icon aria-hidden="true" className="h-4 w-4" />
              {label}
            </a>
          );
        })}
      </nav>
    </header>
  );
};
