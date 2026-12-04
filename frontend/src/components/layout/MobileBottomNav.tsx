import React from 'react';
import { MoreHorizontal } from 'lucide-react';
import { useTimeFlow } from '../../context/TimeFlowContext.js';
import { cn } from '../ui/index.js';
import { getMobilePrimaryNavItems, isMobileSecondaryTab } from './navigation.js';

/**
 * Mobile bottom navigation bar for comfortable one-handed navigation on phones.
 * Preserves the desktop sidebar (hidden at lg+) and reuses the shared navigation
 * definitions and mobile drawer ("More") without duplicating nav items.
 */
export const MobileBottomNav: React.FC = () => {
  const { activeTab, setActiveTab, isMobileMenuOpen, setIsMobileMenuOpen, activeTimer } = useTimeFlow();
  const primaryItems = getMobilePrimaryNavItems();
  const isMoreActive = isMobileMenuOpen || isMobileSecondaryTab(activeTab);

  return (
    <nav
      aria-label="Mobile navigation"
      className="fixed inset-x-0 bottom-0 z-30 border-t border-line bg-surface/95 backdrop-blur-md pb-[env(safe-area-inset-bottom)] lg:hidden"
    >
      <div className="mx-auto flex h-16 max-w-lg items-stretch justify-around px-1">
        {primaryItems.map(item => {
          const Icon = item.icon;
          const isActive = !isMobileMenuOpen && activeTab === item.id;
          const label = item.shortLabel ?? item.label;
          const showTimerDot = item.id === 'tracking' && Boolean(activeTimer);

          return (
            <button
              key={item.id}
              type="button"
              onClick={() => {
                setActiveTab(item.id);
                setIsMobileMenuOpen(false);
              }}
              aria-current={isActive ? 'page' : undefined}
              className={cn(
                'relative flex min-h-11 min-w-0 flex-1 flex-col items-center justify-center gap-1 rounded-xl px-1 py-1.5 text-[11px] font-semibold transition-colors active:scale-[0.97]',
                isActive ? 'text-brand-600 dark:text-brand-400' : 'text-ink-muted hover:text-ink'
              )}
            >
              {isActive && (
                <span
                  aria-hidden="true"
                  className="absolute top-0 left-1/2 h-0.5 w-8 -translate-x-1/2 rounded-full bg-brand-600 dark:bg-brand-400"
                />
              )}
              <span
                className={cn(
                  'relative flex h-7 w-11 items-center justify-center rounded-full transition-colors',
                  isActive && 'bg-brand-50 dark:bg-brand-950/60'
                )}
              >
                <Icon aria-hidden="true" className="h-5 w-5" />
                {showTimerDot && (
                  <span
                    aria-hidden="true"
                    className="absolute right-2 top-1 h-2 w-2 rounded-full bg-rose-500 ring-2 ring-surface"
                  />
                )}
              </span>
              <span className="truncate leading-none">{label}</span>
            </button>
          );
        })}

        <button
          type="button"
          onClick={() => setIsMobileMenuOpen(!isMobileMenuOpen)}
          aria-expanded={isMobileMenuOpen}
          aria-controls="mobile-navigation"
          aria-label="More navigation options"
          className={cn(
            'relative flex min-h-11 min-w-0 flex-1 flex-col items-center justify-center gap-1 rounded-xl px-1 py-1.5 text-[11px] font-semibold transition-colors active:scale-[0.97]',
            isMoreActive ? 'text-brand-600 dark:text-brand-400' : 'text-ink-muted hover:text-ink'
          )}
        >
          {isMoreActive && (
            <span
              aria-hidden="true"
              className="absolute top-0 left-1/2 h-0.5 w-8 -translate-x-1/2 rounded-full bg-brand-600 dark:bg-brand-400"
            />
          )}
          <span
            className={cn(
              'flex h-7 w-11 items-center justify-center rounded-full transition-colors',
              isMoreActive && 'bg-brand-50 dark:bg-brand-950/60'
            )}
          >
            <MoreHorizontal aria-hidden="true" className="h-5 w-5" />
          </span>
          <span className="truncate leading-none">More</span>
        </button>
      </div>
    </nav>
  );
};
