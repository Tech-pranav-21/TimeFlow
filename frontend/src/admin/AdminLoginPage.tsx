import React, { useEffect, useState } from 'react';
import { ArrowRight, ShieldCheck } from 'lucide-react';
import { useAdminAuth } from './AdminAuthContext.js';
import { USER_MESSAGES } from '../lib/apiErrors.js';
import { Spinner } from '../components/ui/Spinner.js';
import { AdminNotice } from './adminComponents.js';
import { ADMIN_CARD, ADMIN_CONTROL, adminButton } from './adminStyles.js';

/**
 * TIMEFLOW-FIX-30 Stage 1: the dedicated administrator sign-in page at /admin/login. Deliberately
 * separate from AuthPage: no tabs, no "Create Account" option (there is no admin registration
 * endpoint), and its own error copy that never reveals whether a given admin email exists - it
 * shows the exact same message for a wrong password, a wrong email, or no admin account being
 * configured in this environment at all, matching what the backend itself returns.
 *
 * UI/UX pass: same form, same behaviour, same error copy. The labels are now tied to their fields, a failed sign-in is
 * announced to screen readers, and the page is a real <main> landmark with a name in the browser tab.
 */
export const AdminLoginPage: React.FC = () => {
  const { login } = useAdminAuth();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    document.title = 'Administrator sign-in - TimeFlow Admin';
  }, []);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    setLoading(true);
    try {
      await login(email, password);
    } catch (err) {
      // TIMEFLOW-FIX-30 Stage 4: the message is now decided by the API client (lib/apiErrors.ts): the
      // backend's generic "Invalid email or password..." for a failed sign-in (identical whether the
      // email, the password or the whole admin account is wrong), the rate-limit message for HTTP 429,
      // or a plain connection/server message - never a technical detail.
      setError(err instanceof Error && err.message ? err.message : USER_MESSAGES.generic);
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="admin-theme flex min-h-dvh flex-col bg-slate-950 text-white">
      <main className="mx-auto flex w-full max-w-sm flex-1 flex-col justify-center px-4 py-10">
        <div className="text-center">
          <span aria-hidden="true" className="mx-auto flex h-14 w-14 items-center justify-center rounded-card border border-slate-700 bg-slate-900 text-brand-300">
            <ShieldCheck className="h-7 w-7" />
          </span>
          <h1 className="mt-5 text-xl font-semibold tracking-wide">TIMEFLOW ADMIN</h1>
          <p className="mt-1.5 text-sm text-slate-300">Administrator sign-in</p>
        </div>

        <div className={`${ADMIN_CARD} mt-8 p-6 sm:p-8`}>
          {error && (
            <AdminNotice tone="danger" className="mb-5">
              {error}
            </AdminNotice>
          )}

          <form className="space-y-5" onSubmit={handleSubmit}>
            <div>
              <label htmlFor="admin-email" className="mb-1.5 block text-sm font-medium text-slate-100">
                Admin email
              </label>
              <input
                id="admin-email"
                type="email"
                required
                autoComplete="username"
                autoCapitalize="none"
                spellCheck={false}
                value={email}
                onChange={e => setEmail(e.target.value)}
                placeholder="admin@example.com"
                className={ADMIN_CONTROL}
              />
            </div>

            <div>
              <label htmlFor="admin-password" className="mb-1.5 block text-sm font-medium text-slate-100">
                Password
              </label>
              <input
                id="admin-password"
                type="password"
                required
                autoComplete="current-password"
                value={password}
                onChange={e => setPassword(e.target.value)}
                placeholder="••••••••"
                className={ADMIN_CONTROL}
              />
            </div>

            <button type="submit" disabled={loading} aria-busy={loading || undefined} className={adminButton('primary', 'lg', 'w-full')}>
              {loading ? (
                <>
                  <Spinner size="sm" />
                  <span>Signing in...</span>
                </>
              ) : (
                <>
                  <span>Sign In</span>
                  <ArrowRight aria-hidden="true" className="h-4 w-4" />
                </>
              )}
            </button>
          </form>
        </div>

        <p className="mt-6 text-center text-sm">
          <a href="/" className="font-medium text-slate-300 underline-offset-4 hover:text-white hover:underline">
            Back to TimeFlow
          </a>
        </p>
      </main>
    </div>
  );
};
