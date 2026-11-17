import { StrictMode, lazy, Suspense } from 'react';
import { createRoot } from 'react-dom/client';
import App from './App.tsx';
import { isAdminPath } from './admin/adminRoute.js';
import './index.css';
import { storedTheme, applyTheme } from './lib/userPreferences.js';

// Apply persisted theme immediately before render to avoid flash of wrong theme
const initialTheme = storedTheme(window.localStorage) ?? 'system';
const media = window.matchMedia?.('(prefers-color-scheme: dark)');
applyTheme(initialTheme, media?.matches ?? false);

// Lazy-load the admin application so its dependencies are not included in the initial public application bundle
const AdminApp = lazy(() => import('./admin/AdminApp.js'));

// TIMEFLOW-FIX-30 Stage 1: the only routing this project has - see admin/adminRoute.ts. Decided
// once at load time so the normal app (App, AuthProvider, TimeFlowProvider, ...) never mounts at
// all on an /admin path, and vice versa: the two trees, and their separate stored tokens, never
// coexist in the same render.
const onAdmin = isAdminPath(window.location.pathname);

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    {onAdmin ? (
      <Suspense
        fallback={
          <div role="status" aria-busy="true" className="admin-theme flex min-h-dvh flex-col items-center justify-center gap-4 bg-slate-950 text-white">
            <p className="text-sm font-medium text-slate-300">Loading…</p>
          </div>
        }
      >
        <AdminApp />
      </Suspense>
    ) : (
      <App />
    )}
  </StrictMode>,
);
