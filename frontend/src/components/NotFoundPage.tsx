import React, { useEffect } from 'react';
import { Clock, Home, ArrowLeft, ShieldCheck, Compass } from 'lucide-react';
import { Button } from './ui/Button.js';
import { isPlainLeftClick } from '../admin/adminRoute.js';

export interface NotFoundPageProps {
  onNavigateHome?: () => void;
}

export const NotFoundPage: React.FC<NotFoundPageProps> = ({ onNavigateHome }) => {
  useEffect(() => {
    const originalTitle = document.title;
    document.title = '404 - Page Not Found · TimeFlow';

    // Prevent search engines from indexing soft-404 routes in SPA environment
    let robotsMeta = document.querySelector('meta[name="robots"]') as HTMLMetaElement | null;
    let createdRobots = false;
    let originalRobotsContent = 'index, follow';

    if (robotsMeta) {
      originalRobotsContent = robotsMeta.content;
      robotsMeta.content = 'noindex, nofollow';
    } else {
      robotsMeta = document.createElement('meta');
      robotsMeta.name = 'robots';
      robotsMeta.content = 'noindex, nofollow';
      document.head.appendChild(robotsMeta);
      createdRobots = true;
    }

    // Remove root canonical link while displaying 404 to avoid misidentifying unknown route as homepage
    const canonicalLink = document.querySelector('link[rel="canonical"]') as HTMLLinkElement | null;
    let originalCanonicalHref = '';
    if (canonicalLink) {
      originalCanonicalHref = canonicalLink.href;
      canonicalLink.remove();
    }

    return () => {
      document.title = originalTitle;
      if (createdRobots && robotsMeta && robotsMeta.parentNode) {
        robotsMeta.parentNode.removeChild(robotsMeta);
      } else if (robotsMeta) {
        robotsMeta.content = originalRobotsContent;
      }
      if (originalCanonicalHref && !document.querySelector('link[rel="canonical"]')) {
        const restoredCanonical = document.createElement('link');
        restoredCanonical.rel = 'canonical';
        restoredCanonical.href = originalCanonicalHref;
        document.head.appendChild(restoredCanonical);
      }
    };
  }, []);

  const handleGoHome = (e: React.MouseEvent<HTMLAnchorElement | HTMLButtonElement>) => {
    if (isPlainLeftClick(e.nativeEvent)) {
      e.preventDefault();
      if (window.location.pathname !== '/') {
        window.history.pushState(null, '', '/');
      }
      if (onNavigateHome) {
        onNavigateHome();
      } else {
        window.dispatchEvent(new PopStateEvent('popstate'));
      }
    }
  };

  return (
    <div className="flex min-h-dvh flex-col bg-canvas text-ink">
      {/* Top Brand Bar */}
      <header className="border-b border-line bg-surface/80 px-4 py-3 backdrop-blur-md sm:px-6 lg:px-8">
        <div className="mx-auto flex max-w-7xl items-center justify-between">
          <a
            href="/"
            onClick={handleGoHome}
            className="flex items-center gap-3 transition-opacity hover:opacity-90 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand-600 rounded-control"
            aria-label="TimeFlow Home"
          >
            <span aria-hidden="true" className="flex h-9 w-9 items-center justify-center rounded-card bg-brand-600 text-white shadow-pop">
              <Clock className="h-5 w-5" />
            </span>
            <span className="text-lg font-bold tracking-tight text-ink">TimeFlow</span>
          </a>

          <a
            href="/admin/login"
            className="inline-flex items-center gap-1.5 rounded-control px-3 py-1.5 text-xs font-semibold text-ink-muted hover:bg-surface-sunken hover:text-ink transition-colors"
          >
            <ShieldCheck aria-hidden="true" className="h-3.5 w-3.5" />
            Admin Portal
          </a>
        </div>
      </header>

      {/* Main 404 Content */}
      <main className="flex flex-1 items-center justify-center px-4 py-12 sm:px-6 lg:px-8">
        <div className="w-full max-w-xl text-center">
          {/* Visual Illustration */}
          <div className="relative mx-auto mb-8 flex h-48 w-48 sm:h-56 sm:w-56 items-center justify-center">
            {/* Ambient Background Glow */}
            <div
              aria-hidden="true"
              className="pointer-events-none absolute inset-0 -z-10 rounded-full bg-brand-500/10 blur-3xl dark:bg-brand-500/20"
            />

            {/* SVG Visual Illustration */}
            <svg
              className="h-full w-full"
              viewBox="0 0 240 240"
              fill="none"
              xmlns="http://www.w3.org/2000/svg"
              role="img"
              aria-label="Lost clock navigation illustration"
            >
              {/* Outer Dashed Orbit Circle */}
              <circle
                cx="120"
                cy="120"
                r="96"
                stroke="currentColor"
                strokeWidth="2"
                strokeDasharray="6 8"
                className="text-line-strong opacity-60"
              />

              {/* Secondary Concentric Ring */}
              <circle
                cx="120"
                cy="120"
                r="72"
                stroke="currentColor"
                strokeWidth="1.5"
                className="text-brand-500/30 dark:text-brand-400/20"
              />

              {/* Center Clock Dial Face */}
              <circle
                cx="120"
                cy="120"
                r="52"
                className="fill-surface stroke-line-strong dark:stroke-line shadow-card"
                strokeWidth="2"
              />

              {/* Clock Tick Marks */}
              <line x1="120" y1="74" x2="120" y2="80" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" className="text-ink-subtle" />
              <line x1="120" y1="160" x2="120" y2="166" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" className="text-ink-subtle" />
              <line x1="74" y1="120" x2="80" y2="120" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" className="text-ink-subtle" />
              <line x1="160" y1="120" x2="166" y2="120" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" className="text-ink-subtle" />

              {/* Broken / Questioning Clock Hands */}
              <path
                d="M120 120L120 92"
                stroke="#1677f2"
                strokeWidth="3.5"
                strokeLinecap="round"
              />
              <path
                d="M120 120L144 134"
                stroke="#60a5fa"
                strokeWidth="3"
                strokeLinecap="round"
              />
              <circle cx="120" cy="120" r="4.5" fill="#1677f2" />

              {/* Floating "404" Badges */}
              <g transform="translate(150, 48)">
                <rect width="48" height="24" rx="12" className="fill-brand-600 shadow-pop" />
                <text x="24" y="16" fill="#ffffff" fontSize="11" fontWeight="bold" textAnchor="middle" fontFamily="system-ui, sans-serif">
                  404
                </text>
              </g>

              {/* Small floating decorative compass dot */}
              <circle cx="56" cy="160" r="6" className="fill-brand-400/60" />
              <circle cx="184" cy="176" r="4" className="fill-brand-300/60" />
            </svg>
          </div>

          {/* Heading and Copy */}
          <div className="inline-flex items-center gap-2 rounded-full bg-brand-50 px-3 py-1 text-xs font-semibold text-brand-700 dark:bg-brand-500/15 dark:text-brand-300 mb-4">
            <Compass className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Error 404 · Unrecognized Route</span>
          </div>

          <h1 className="text-3xl font-extrabold tracking-tight text-ink sm:text-4xl">
            Page Not Found
          </h1>

          <p className="mx-auto mt-3 max-w-md text-base leading-relaxed text-ink-muted">
            The page you are looking for doesn&apos;t exist, was removed, or the link may have been mistyped.
          </p>

          <p className="mx-auto mt-2 max-w-md text-xs text-ink-subtle">
            TimeFlow is a single-page productivity system. All schedule, timetable, task, roadmap, and analytics tools are accessible from your main dashboard.
          </p>

          {/* Action Buttons */}
          <div className="mt-8 flex flex-col items-center justify-center gap-3 sm:flex-row">
            <a
              href="/"
              onClick={handleGoHome}
              className="w-full sm:w-auto"
            >
              <Button
                variant="primary"
                size="lg"
                fullWidth
                leadingIcon={<Home className="h-4 w-4" aria-hidden="true" />}
              >
                Return to Home
              </Button>
            </a>

            <a
              href="/admin/login"
              className="w-full sm:w-auto"
            >
              <Button
                variant="secondary"
                size="lg"
                fullWidth
                leadingIcon={<ShieldCheck className="h-4 w-4 text-brand-600" aria-hidden="true" />}
              >
                Admin Sign In
              </Button>
            </a>
          </div>

          {/* Context Hint */}
          <div className="mt-10 rounded-card border border-line bg-surface p-4 text-left shadow-card">
            <p className="text-xs font-semibold uppercase tracking-wider text-ink-subtle">
              Looking for something specific?
            </p>
            <ul className="mt-2 space-y-1.5 text-xs text-ink-muted">
              <li className="flex items-center gap-2">
                <span className="h-1.5 w-1.5 rounded-full bg-brand-500" aria-hidden="true" />
                <span>To plan tasks or log active timers, return to the Home page and sign in.</span>
              </li>
              <li className="flex items-center gap-2">
                <span className="h-1.5 w-1.5 rounded-full bg-brand-500" aria-hidden="true" />
                <span>To try TimeFlow without an account, click &ldquo;Try Demo&rdquo; on the sign-in screen.</span>
              </li>
              <li className="flex items-center gap-2">
                <span className="h-1.5 w-1.5 rounded-full bg-brand-500" aria-hidden="true" />
                <span>System administrators can access the admin dashboard at <code className="rounded bg-surface-sunken px-1 py-0.5 font-mono text-[11px] text-ink">/admin</code>.</span>
              </li>
            </ul>
          </div>
        </div>
      </main>

      {/* Footer */}
      <footer className="border-t border-line bg-surface/50 py-4 text-center text-xs text-ink-subtle">
        TimeFlow &mdash; Personal Productivity &amp; Time-Management System
      </footer>
    </div>
  );
};

export default NotFoundPage;
