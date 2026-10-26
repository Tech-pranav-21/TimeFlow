import {StrictMode} from 'react';
import {createRoot} from 'react-dom/client';
import App from './App.tsx';
import { AdminApp } from './admin/AdminApp.js';
import { isAdminPath } from './admin/adminRoute.js';
import './index.css';
import { storedTheme, applyTheme } from './lib/userPreferences.js';

// Apply persisted theme immediately before render to avoid flash of wrong theme
const initialTheme = storedTheme(window.localStorage) ?? 'system';
const media = window.matchMedia?.('(prefers-color-scheme: dark)');
applyTheme(initialTheme, media?.matches ?? false);

// TIMEFLOW-FIX-30 Stage 1: the only routing this project has - see admin/adminRoute.ts. Decided
// once at load time so the normal app (App, AuthProvider, TimeFlowProvider, ...) never mounts at
// all on an /admin path, and vice versa: the two trees, and their separate stored tokens, never
// coexist in the same render.
const RootApp = isAdminPath(window.location.pathname) ? AdminApp : App;

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <RootApp />
  </StrictMode>,
);
