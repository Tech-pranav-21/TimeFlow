import React from 'react';
import { AdminHeader } from './AdminHeader.js';
import type { AdminSection } from './adminRoute.js';

/**
 * UI/UX pass: the frame every signed-in admin page sat in, written once. A "skip to main content" link first (a keyboard
 * user does not have to tab through the six navigation links on every page), the shared header, then the one <main>
 * landmark. The pages used to repeat this wrapper by hand.
 */
export interface AdminPageProps {
  title: string;
  section: AdminSection;
  onNavigate: (section: AdminSection) => void;
  children: React.ReactNode;
}

export const AdminPage: React.FC<AdminPageProps> = ({ title, section, onNavigate, children }) => (
  <div className="admin-theme min-h-dvh bg-slate-950 text-white">
    <a
      href="#admin-main"
      className="sr-only focus:not-sr-only focus:fixed focus:left-3 focus:top-3 focus:z-50 focus:rounded-control focus:bg-white focus:px-4 focus:py-2.5 focus:text-sm focus:font-semibold focus:text-slate-900"
    >
      Skip to main content
    </a>
    <AdminHeader title={title} section={section} onNavigate={onNavigate} />
    <main id="admin-main" className="mx-auto w-full max-w-7xl px-4 py-6 pb-[calc(1.5rem+env(safe-area-inset-bottom))] sm:px-6 sm:py-8">
      {children}
    </main>
  </div>
);
