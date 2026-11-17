import React, { createContext, useContext, useState, useEffect } from 'react';
import type { User } from '../types.js';
import { api, authStorage } from '../api.js';
import { isDemoExpiredMessage } from '../lib/demoSession.js';
import { isSessionExpiredMessage } from '../lib/apiErrors.js';

// Demo login is opt-in only - never available unless explicitly enabled via
// this build-time env var. It is never derived from a browser-only check
// (e.g. hostname), so a production build with this unset has no demo login
// at all. To use it locally, set VITE_ENABLE_DEMO_LOGIN=true (e.g. in a
// .env.local file) before running the dev server.
export const isDemoLoginEnabled = (): boolean => import.meta.env.VITE_ENABLE_DEMO_LOGIN === 'true';

interface AuthContextType {
  user: User | null;
  loading: boolean;
  login: (emailOrUsername: string, password: string) => Promise<void>;
  signup: (email: string, username: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
  quickDemoLogin: () => Promise<void>;
  // TIMEFLOW-FIX-30 Stage 3 (Public Demo Mode) - unrelated to quickDemoLogin above (that's the
  // separate, opt-in-only, shared-credentials mechanism from an earlier stage). startDemo is the
  // public, credential-free "Try Demo" entry point, always available.
  startDemo: () => Promise<void>;
  // Set when a 401 arrives with the backend's demo-expiry message (see api.ts's fetchApi), so
  // AuthPage can show "your demo session expired" instead of a generic signed-out state.
  // Cleared automatically the next time the person starts a new demo or signs in/up.
  demoExpiredMessage: string | null;
  clearDemoExpiredMessage: () => void;
  // TIMEFLOW-FIX-30 Stage 4: same idea for an ordinary session that lapsed ("Your session has expired.
  // Please sign in again."), shown on the auth screen after a 401 on a request that carried a token.
  sessionExpiredMessage: string | null;
  clearSessionExpiredMessage: () => void;
}

const AuthContext = createContext<AuthContextType | undefined>(undefined);

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(() => Boolean(authStorage.getToken()));
  const [demoExpiredMessage, setDemoExpiredMessage] = useState<string | null>(null);
  const [sessionExpiredMessage, setSessionExpiredMessage] = useState<string | null>(null);

  useEffect(() => {
    let isMounted = true;

    async function loadUser() {
      const token = authStorage.getToken();
      if (!token) {
        setLoading(false);
        return;
      }
      try {
        const { user } = await api.getMe();
        if (isMounted) {
          setUser(user);
        }
      } catch {
        // Safe error handling:
        // If the token is invalid/expired (HTTP 401), fetchApi already cleared the token
        // from storage and dispatched 'timeflow_unauthorized'.
        // For network errors, timeouts, or backend unavailability, do NOT delete a potentially
        // valid token just because the backend is sleeping or temporarily unreachable.
        if (isMounted) {
          setUser(null);
        }
      } finally {
        if (isMounted) {
          setLoading(false);
        }
      }
    }

    loadUser();

    const handleUnauthorized = (e: Event) => {
      if (!isMounted) return;
      setUser(null);
      const message = (e as CustomEvent<{ message?: string }>).detail?.message;
      if (isDemoExpiredMessage(message)) {
        setDemoExpiredMessage(message!);
      } else if (isSessionExpiredMessage(message)) {
        setSessionExpiredMessage(message!);
      }
    };
    window.addEventListener('timeflow_unauthorized', handleUnauthorized);
    return () => {
      isMounted = false;
      window.removeEventListener('timeflow_unauthorized', handleUnauthorized);
    };
  }, []);

  const login = async (emailOrUsername: string, password: string) => {
    const res = await api.login(emailOrUsername, password);
    setUser(res.user);
    setDemoExpiredMessage(null);
    setSessionExpiredMessage(null);
  };

  const signup = async (email: string, username: string, password: string) => {
    const res = await api.signup(email, username, password);
    setUser(res.user);
    setDemoExpiredMessage(null);
    setSessionExpiredMessage(null);
  };

  const logout = async () => {
    await api.logout();
    setUser(null);
    // Signing out on purpose is not an expiry, even if the logout call itself got a 401.
    setSessionExpiredMessage(null);
  };

  const quickDemoLogin = async () => {
    if (!isDemoLoginEnabled()) {
      throw new Error('Demo login is not available.');
    }
    try {
      await login('alex@example.com', 'password123');
    } catch {
      // If demo user doesn't exist yet, sign them up
      await signup('alex@example.com', 'Alex Rivers', 'password123');
    }
  };

  const startDemo = async () => {
    const res = await api.startDemo();
    setUser(res.user);
    setDemoExpiredMessage(null);
    setSessionExpiredMessage(null);
  };

  return (
    <AuthContext.Provider
      value={{
        user,
        loading,
        login,
        signup,
        logout,
        quickDemoLogin,
        startDemo,
        demoExpiredMessage,
        clearDemoExpiredMessage: () => setDemoExpiredMessage(null),
        sessionExpiredMessage,
        clearSessionExpiredMessage: () => setSessionExpiredMessage(null),
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextType {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
}
