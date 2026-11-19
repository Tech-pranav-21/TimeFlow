import React, { createContext, useContext, useState, useEffect } from 'react';
import { adminApi, adminAuthStorage, type AdminIdentity } from './adminApi.js';
import { isJwtExpired } from '../api.js';

// A separate context from AuthContext on purpose: this tree never imports AuthContext, TOKEN_KEY,
// or anything from the normal user auth flow, so logging in as an administrator can never grant
// (or be confused with) a normal user session, and vice versa - the two are entirely disjoint,
// not just gated by a role check.
interface AdminAuthContextType {
  admin: AdminIdentity | null;
  loading: boolean;
  login: (email: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
}

const AdminAuthContext = createContext<AdminAuthContextType | undefined>(undefined);

export function AdminAuthProvider({ children }: { children: React.ReactNode }) {
  const initialToken = adminAuthStorage.getToken();
  const tokenExpiredOnBoot = initialToken ? isJwtExpired(initialToken) : false;
  if (initialToken && tokenExpiredOnBoot) {
    adminAuthStorage.clear();
  }

  const initialAdmin = (!tokenExpiredOnBoot && initialToken) ? adminAuthStorage.getAdmin() : null;
  const hasValidToken = Boolean(initialToken && !tokenExpiredOnBoot);

  const [admin, setAdmin] = useState<AdminIdentity | null>(initialAdmin);
  const [loading, setLoading] = useState(() => Boolean(hasValidToken && !initialAdmin));

  useEffect(() => {
    let isMounted = true;

    async function loadAdmin() {
      const token = adminAuthStorage.getToken();
      if (!token || isJwtExpired(token)) {
        if (token && isJwtExpired(token)) {
          adminAuthStorage.clear();
          if (isMounted) setAdmin(null);
        }
        if (isMounted) setLoading(false);
        return;
      }

      try {
        const identity = await adminApi.getMe();
        if (isMounted) {
          setAdmin(identity);
          adminAuthStorage.setAdmin(identity);
        }
      } catch {
        // If the token is invalid/expired (HTTP 401), fetchAdminApi already cleared the token
        // and dispatched 'timeflow_admin_unauthorized'.
        // For network errors / timeouts / sleeping backend, do NOT delete a potentially valid token!
        if (isMounted) {
          if (!adminAuthStorage.getAdmin()) {
            setAdmin(null);
          }
        }
      } finally {
        if (isMounted) {
          setLoading(false);
        }
      }
    }

    loadAdmin();

    const handleUnauthorized = () => {
      if (!isMounted) return;
      adminAuthStorage.clear();
      setAdmin(null);
    };
    window.addEventListener('timeflow_admin_unauthorized', handleUnauthorized);
    return () => {
      isMounted = false;
      window.removeEventListener('timeflow_admin_unauthorized', handleUnauthorized);
    };
  }, []);

  const login = async (email: string, password: string) => {
    await adminApi.login(email, password);
    const identity = await adminApi.getMe();
    adminAuthStorage.setAdmin(identity);
    setAdmin(identity);
    // Cosmetic only (no routing library/history to keep in sync) - reflects that the admin
    // session now lives at the admin area's URL rather than the login form's.
    if (window.location.pathname !== '/admin') {
      window.history.replaceState(null, '', '/admin');
    }
  };

  const logout = async () => {
    try {
      await adminApi.logout();
    } catch {
      // ignore
    } finally {
      adminAuthStorage.clear();
      setAdmin(null);
      if (window.location.pathname !== '/admin/login') {
        window.history.replaceState(null, '', '/admin/login');
      }
    }
  };

  return (
    <AdminAuthContext.Provider value={{ admin, loading, login, logout }}>
      {children}
    </AdminAuthContext.Provider>
  );
}

export function useAdminAuth(): AdminAuthContextType {
  const context = useContext(AdminAuthContext);
  if (!context) {
    throw new Error('useAdminAuth must be used within an AdminAuthProvider');
  }
  return context;
}
