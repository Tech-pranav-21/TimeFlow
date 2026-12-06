import React, { useEffect, useRef } from 'react';
import { Clock, Compass, LogOut, X } from 'lucide-react';
import { useTimeFlow, type NavTab } from '../../context/TimeFlowContext.js';
import { useAuth } from '../../context/AuthContext.js';
import { Badge, IconButton, cn, useModalBehavior } from '../ui/index.js';
import { NAV_GROUPS, initialOf } from './navigation.js';
import { useDemoTimeLabel } from './useDemoTimeLabel.js';

const NavList: React.FC<{ activeTab: NavTab; onSelect: (tab: NavTab) => void }> = ({ activeTab, onSelect }) => (
  <nav aria-label="Main navigation" className="flex-1 overflow-y-auto space-y-1 px-3 py-3">
    {NAV_GROUPS.map(group => (
      <div key={group.label} className={group.label === 'Account' ? 'mt-4' : ''}>
        {group.label === 'Account' && (
          <p className="mb-1 px-3 pt-1 text-[10px] font-semibold uppercase tracking-widest text-slate-500">
            {group.label}
          </p>
        )}
        <ul className="space-y-0.5">
          {group.items.map(item => {
            const Icon = item.icon;
            const isActive = activeTab === item.id;
            return (
              <li key={item.id}>
                <button
                  type="button"
                  onClick={() => onSelect(item.id)}
                  aria-current={isActive ? 'page' : undefined}
                  className={cn(
                    'relative flex w-full items-center gap-3 rounded-lg px-3 py-2.5 text-left text-sm transition-all duration-150 pointer-coarse:py-3',
                    isActive
                      ? 'bg-brand-600 text-white font-semibold shadow-md shadow-brand-600/25'
                      : 'text-slate-400 hover:bg-white/5 hover:text-white font-medium'
                  )}
                >
                  <Icon
                    aria-hidden="true"
                    className={cn(
                      'h-4 w-4 shrink-0 transition-colors',
                      isActive ? 'text-white' : 'text-slate-400'
                    )}
                  />
                  <span>{item.label}</span>
                </button>
              </li>
            );
          })}
        </ul>
      </div>
    ))}
  </nav>
);

/** The mobile navigation drawer. */
const MobileDrawer: React.FC<{ activeTab: NavTab; onSelect: (tab: NavTab) => void; onClose: () => void }> = ({ activeTab, onSelect, onClose }) => {
  const { user, logout } = useAuth();
  const { profile } = useTimeFlow();
  const demoTimeLabel = useDemoTimeLabel(user);
  const panelRef = useRef<HTMLDivElement>(null);
  useModalBehavior(true, panelRef, onClose);
  const displayName = profile?.fullName || user?.username || 'Account';

  return (
    <div className="fixed inset-0 z-50 lg:hidden">
      <div aria-hidden="true" onClick={onClose} className="absolute inset-0 animate-fade-in bg-slate-950/70 backdrop-blur-sm" />
      <div
        ref={panelRef}
        id="mobile-navigation"
        role="dialog"
        aria-modal="true"
        aria-label="Navigation menu"
        tabIndex={-1}
        className="absolute inset-y-0 left-0 flex w-72 max-w-[85vw] animate-drawer-in flex-col bg-[#0c1527] pt-[env(safe-area-inset-top)] pb-[env(safe-area-inset-bottom)] text-white shadow-dialog focus:outline-none"
      >
        <div className="flex h-14 shrink-0 items-center justify-between border-b border-slate-800/60 px-4">
          <div className="flex items-center gap-3">
            <span aria-hidden="true" className="flex h-8 w-8 items-center justify-center rounded-xl bg-brand-600 text-white shadow-md shadow-brand-600/30">
              <Clock className="h-4 w-4" />
            </span>
            <span className="text-base font-bold tracking-tight text-white">TimeFlow</span>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close navigation menu"
            className="flex h-10 w-10 items-center justify-center rounded-lg text-slate-400 hover:bg-white/5 hover:text-white pointer-coarse:h-11 pointer-coarse:w-11"
          >
            <X aria-hidden="true" className="h-5 w-5" />
          </button>
        </div>

        <div className="flex flex-1 min-h-0 flex-col overflow-y-auto" data-dialog-body>
          <NavList activeTab={activeTab} onSelect={onSelect} />
        </div>

        <div className="shrink-0 border-t border-slate-800/60 p-3">
          {user?.isDemo && (
            <Badge tone="warning" pill icon={<Compass aria-hidden="true" />} className="mb-3">
              Demo mode{demoTimeLabel ? ` · ${demoTimeLabel}` : ''}
            </Badge>
          )}
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => onSelect('profile')}
              className="flex min-w-0 flex-1 items-center gap-2.5 rounded-xl p-1.5 text-left transition-colors hover:bg-white/5"
            >
              <span
                aria-hidden="true"
                className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-blue-600 text-sm font-bold text-white"
              >
                {initialOf(profile?.fullName || user?.username)}
              </span>
              <span className="min-w-0">
                <span className="block truncate text-sm font-semibold text-white">{displayName}</span>
                <span className="block truncate text-xs text-slate-400">{profile?.position || 'Personal mode'}</span>
              </span>
            </button>
            <button
              type="button"
              onClick={() => {
                onClose();
                logout();
              }}
              aria-label="Sign out"
              className="flex h-10 w-10 items-center justify-center rounded-lg text-slate-400 hover:bg-white/5 hover:text-white pointer-coarse:h-11 pointer-coarse:w-11"
            >
              <LogOut aria-hidden="true" className="h-4 w-4" />
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};

export const Sidebar: React.FC = () => {
  const { activeTab, setActiveTab, isMobileMenuOpen, setIsMobileMenuOpen } = useTimeFlow();
  const { user, logout } = useAuth();
  const { profile } = useTimeFlow();
  const demoTimeLabel = useDemoTimeLabel(user);
  const displayName = profile?.fullName || user?.username || 'Account';

  const handleNavClick = (tabId: NavTab) => {
    setActiveTab(tabId);
    setIsMobileMenuOpen(false);
  };

  useEffect(() => {
    if (!isMobileMenuOpen || typeof window.matchMedia !== 'function') return;
    const mq = window.matchMedia('(min-width: 1024px)');
    const onChange = () => {
      if (mq.matches) setIsMobileMenuOpen(false);
    };
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, [isMobileMenuOpen, setIsMobileMenuOpen]);

  return (
    <>
      {/* Desktop sidebar */}
      <aside className="sticky top-0 hidden h-dvh w-60 shrink-0 flex-col self-start overflow-hidden border-r border-[#1a2540] bg-[#0c1527] text-white z-30 lg:flex">
        {/* Logo brand */}
        <div className="flex h-14 shrink-0 items-center gap-3 border-b border-slate-800/60 px-5">
          <span
            aria-hidden="true"
            className="flex h-8 w-8 shrink-0 items-center justify-center rounded-xl bg-brand-600 text-white shadow-md shadow-brand-600/30"
          >
            <Clock className="h-4 w-4" />
          </span>
          <span className="text-base font-bold tracking-tight text-white">TimeFlow</span>
        </div>

        {/* Nav list — fills available space */}
        <div className="flex flex-1 min-h-0 flex-col overflow-y-auto">
          <NavList activeTab={activeTab} onSelect={handleNavClick} />
        </div>

        {/* Bottom user profile section */}
        <div className="shrink-0 border-t border-slate-800/60 p-3">
          {user?.isDemo && (
            <Badge tone="warning" pill icon={<Compass aria-hidden="true" />} className="mb-3 w-full justify-center">
              Demo{demoTimeLabel ? ` · ${demoTimeLabel}` : ''}
            </Badge>
          )}
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => handleNavClick('profile')}
              className="flex min-w-0 flex-1 items-center gap-2.5 rounded-xl p-1.5 text-left transition-colors hover:bg-white/5"
            >
              <span
                aria-hidden="true"
                className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-blue-600 text-sm font-bold text-white"
              >
                {initialOf(profile?.fullName || user?.username)}
              </span>
              <span className="min-w-0">
                <span className="block truncate text-sm font-semibold text-white">{displayName}</span>
                <span className="block truncate text-xs text-slate-400">{profile?.position || 'Personal mode'}</span>
              </span>
            </button>
            <button
              type="button"
              onClick={() => logout()}
              aria-label="Sign out"
              className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-slate-400 hover:bg-white/5 hover:text-white transition-colors"
            >
              <LogOut aria-hidden="true" className="h-4 w-4" />
            </button>
          </div>
        </div>
      </aside>

      {/* Mobile drawer */}
      {isMobileMenuOpen && (
        <MobileDrawer activeTab={activeTab} onSelect={handleNavClick} onClose={() => setIsMobileMenuOpen(false)} />
      )}
    </>
  );
};
