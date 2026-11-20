import React, { useCallback, useEffect, useState } from 'react';
import { ShieldCheck } from 'lucide-react';
import { Spinner } from '../components/ui/Spinner.js';
import { markAdminNavigation } from './adminFocus.js';
import { AdminAuthProvider, useAdminAuth } from './AdminAuthContext.js';
import { AdminToastProvider } from './AdminToastContext.js';
import { AdminAuditLogsPage } from './AdminAuditLogsPage.js';
import { AdminDashboardPage } from './AdminDashboardPage.js';
import { AdminDemosPage } from './AdminDemosPage.js';
import { AdminFeedbackPage } from './AdminFeedbackPage.js';
import { AdminLoginPage } from './AdminLoginPage.js';
import { AdminSettingsPage } from './AdminSettingsPage.js';
import { AdminSystemHealthPage } from './AdminSystemHealthPage.js';
import { AdminUserActivityPage } from './AdminUserActivityPage.js';
import { AdminUsersPage } from './AdminUsersPage.js';
import { AdminAnalyticsPage } from './AdminAnalyticsPage.js';
import { AdminActivityPage } from './AdminActivityPage.js';
import {
  adminPathForSection,
  adminSectionForPath,
  adminUserActivityPath,
  adminUserIdForActivityPath,
  type AdminSection,
} from './adminRoute.js';

/**
 * TIMEFLOW-FIX-30 Stage 2 replaces Stage 1's "you're in, but there's nothing here yet"
 * placeholder with the real Admin User Management page, now that it exists. Everything about
 * how an administrator gets here - AdminAuthProvider, the /admin/login gate below - is
 * unchanged from Stage 1.
 *
 * TIMEFLOW-FIX-30 Stage 5 adds the Admin Dashboard as the area's default page and a shared
 * Dashboard / Users navigation (AdminHeader). The section is kept in step with the URL
 * (/admin = Dashboard, /admin/users = User Management) so reload, back/forward and deep links
 * all land where expected - see adminRoute.ts.
 *
 * TIMEFLOW-FIX-30 Stage 6 adds one more page under the Users section, the read-only User Activity
 * view at /admin/users/{userId}/activity. The shell now keeps the current URL path (rather than only
 * the section) and derives both the section and, for that page, the user id from it - the same
 * "state follows the URL" behaviour as before, just able to name a user.
 *
 * TIMEFLOW-FIX-30 Stage 7 adds the Audit Logs section at /admin/audit-logs, in the same shell and
 * navigation (not a separate application). Hiding or showing its menu item is only convenience:
 * the backend rejects every audit-log request that does not carry a valid admin token.
 *
 * TIMEFLOW-FIX-30 Stage 9 adds the System Health section at /admin/system-health, the same way.
 *
 * TIMEFLOW-FIX-30 Stage 10 adds the Settings section at /admin/settings, the same way.
 */
const AdminShell: React.FC = () => {
  const { admin, loading } = useAdminAuth();
  const [pathname, setPathname] = useState<string>(() => window.location.pathname);
  const section: AdminSection = adminSectionForPath(pathname);
  const activityUserId = adminUserIdForActivityPath(pathname);

  useEffect(() => {
    const syncFromUrl = () => {
      markAdminNavigation();
      setPathname(window.location.pathname);
    };
    window.addEventListener('popstate', syncFromUrl);
    return () => window.removeEventListener('popstate', syncFromUrl);
  }, []);

  // Signing in moves the URL to /admin (AdminAuthContext) - land on the section that URL names,
  // which is the Dashboard. A reload with a stored session re-reads the URL the same way.
  useEffect(() => {
    if (admin) {
      setPathname(window.location.pathname);
    }
  }, [admin]);

  const goTo = useCallback((path: string) => {
    if (window.location.pathname !== path) {
      window.history.pushState(null, '', path);
    }
    // UI/UX pass: a move between admin pages starts at the top of the new page, and the new page takes focus to its title.
    markAdminNavigation();
    window.scrollTo(0, 0);
    setPathname(path);
  }, []);

  const navigate = useCallback((next: AdminSection) => goTo(adminPathForSection(next)), [goTo]);
  const openUserActivity = useCallback((userId: string) => goTo(adminUserActivityPath(userId)), [goTo]);

  if (loading) {
    return (
      <div className="admin-theme flex min-h-dvh flex-col items-center justify-center gap-4 bg-slate-950 text-white">
        <span aria-hidden="true" className="flex h-12 w-12 items-center justify-center rounded-card bg-brand-500/15 text-brand-300">
          <ShieldCheck className="h-6 w-6" />
        </span>
        <p role="status" className="flex items-center gap-2 text-sm font-medium text-slate-300">
          <Spinner size="sm" />
          Loading...
        </p>
      </div>
    );
  }

  if (!admin) {
    return <AdminLoginPage />;
  }

  if (activityUserId) {
    // key: opening a different user remounts the page, so it can never show the previous user's numbers.
    return <AdminUserActivityPage key={activityUserId} userId={activityUserId} onNavigate={navigate} />;
  }

  if (section === 'analytics') {
    return <AdminAnalyticsPage onNavigate={navigate} />;
  }

  if (section === 'activity') {
    return <AdminActivityPage onNavigate={navigate} />;
  }

  if (section === 'audit-logs') {
    return <AdminAuditLogsPage onNavigate={navigate} />;
  }

  // Phase 3: Feedback & Support Management, in the same shell and navigation.
  if (section === 'feedback') {
    return <AdminFeedbackPage onNavigate={navigate} />;
  }

  // TIMEFLOW-FIX-30 Stage 8: Demo Management, in the same shell and navigation.
  if (section === 'demos') {
    return <AdminDemosPage onNavigate={navigate} />;
  }

  // TIMEFLOW-FIX-30 Stage 9: System Health, in the same shell and navigation.
  if (section === 'system-health') {
    return <AdminSystemHealthPage onNavigate={navigate} />;
  }

  // TIMEFLOW-FIX-30 Stage 10: Settings, in the same shell and navigation.
  if (section === 'settings') {
    return <AdminSettingsPage onNavigate={navigate} />;
  }

  return section === 'users' ? (
    <AdminUsersPage onNavigate={navigate} onViewActivity={openUserActivity} />
  ) : (
    <AdminDashboardPage onNavigate={navigate} />
  );
};

export const AdminApp: React.FC = () => (
  <AdminAuthProvider>
    <AdminToastProvider>
      <AdminShell />
    </AdminToastProvider>
  </AdminAuthProvider>
);

export default AdminApp;
