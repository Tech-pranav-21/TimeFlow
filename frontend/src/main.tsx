import React, { StrictMode, lazy, Suspense, useState, useEffect, useCallback } from 'react';
import { createRoot } from 'react-dom/client';
import { resolveAppRoute, type AppRoute } from './lib/appRoute.js';
import './index.css';
import { storedTheme, applyTheme } from './lib/userPreferences.js';

// Apply persisted theme immediately before render to avoid flash of wrong theme
const initialTheme = storedTheme(window.localStorage) ?? 'system';
const media = window.matchMedia?.('(prefers-color-scheme: dark)');
applyTheme(initialTheme, media?.matches ?? false);

// Lazy-load route bundles so neither admin nor public app overhead is downloaded unnecessarily
const AdminApp = lazy(() => import('./admin/AdminApp.js'));
const App = lazy(() => import('./App.js'));
const NotFoundPage = lazy(() => import('./components/NotFoundPage.js').then((m) => ({ default: m.NotFoundPage })));

/**
 * Top-level application router for TimeFlow:
 * - Admin paths (/admin, /admin/*) lazy-load and mount AdminApp.
 * - Public root (/ or /index.html) mounts App with normal authentication and user views.
 * - Any unmapped or unknown path mounts the custom NotFoundPage (404).
 */
export const RootRouter: React.FC = () => {
  const [pathname, setPathname] = useState<string>(() => window.location.pathname);

  useEffect(() => {
    const syncFromUrl = () => {
      setPathname(window.location.pathname);
    };
    window.addEventListener('popstate', syncFromUrl);
    return () => window.removeEventListener('popstate', syncFromUrl);
  }, []);

  const navigateToHome = useCallback(() => {
    if (window.location.pathname !== '/') {
      window.history.pushState(null, '', '/');
    }
    setPathname('/');
  }, []);

  const route: AppRoute = resolveAppRoute(pathname);

  if (route === 'admin') {
    return (
      <Suspense
        fallback={
          <div role="status" aria-busy="true" className="admin-theme flex min-h-dvh flex-col items-center justify-center gap-4 bg-slate-950 text-white">
            <p className="text-sm font-medium text-slate-300">Loading…</p>
          </div>
        }
      >
        <AdminApp />
      </Suspense>
    );
  }

  if (route === 'not-found') {
    return (
      <Suspense fallback={<div role="status" aria-busy="true" className="flex min-h-dvh flex-col items-center justify-center bg-canvas text-ink-muted">Loading…</div>}>
        <NotFoundPage onNavigateHome={navigateToHome} />
      </Suspense>
    );
  }

  return (
    <Suspense fallback={<div role="status" aria-busy="true" className="flex min-h-dvh flex-col items-center justify-center bg-canvas text-ink-muted">Loading…</div>}>
      <App />
    </Suspense>
  );
};

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <RootRouter />
  </StrictMode>,
);
