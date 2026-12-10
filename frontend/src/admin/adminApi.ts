import { apiUrl, AUTH_ME_TIMEOUT_MS } from '../api.js';
import type { FeedbackItem, FeedbackStats } from '../types.js';
import { USER_MESSAGES, errorForResponse, parseJsonBody, safeFetch } from '../lib/apiErrors.js';
import { auditLogQueryString } from './adminAuditLogs.js';
import { settingsValidationErrorFrom } from './adminSettings.js';

// Deliberately a different localStorage key from the normal user token ('timeflow_token' in
// api.ts): a normal user session and an admin session must never read, overwrite, or clear each
// other, and signing in on one must never grant a session on the other.
const ADMIN_TOKEN_KEY = 'timeflow_admin_token';
const ADMIN_USER_KEY = 'timeflow_admin_identity';

const getStorage = (): Storage | null => {
  try {
    if (typeof localStorage !== 'undefined') return localStorage;
  } catch {
    // restricted iframe
  }
  return null;
};

export const adminAuthStorage = {
  getToken(): string | null {
    return getStorage()?.getItem(ADMIN_TOKEN_KEY) ?? null;
  },
  setToken(token: string) {
    try {
      getStorage()?.setItem(ADMIN_TOKEN_KEY, token);
    } catch {
      // ignore
    }
  },
  clearToken() {
    try {
      getStorage()?.removeItem(ADMIN_TOKEN_KEY);
    } catch {
      // ignore
    }
  },
  getAdmin(): AdminIdentity | null {
    try {
      const raw = getStorage()?.getItem(ADMIN_USER_KEY);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === 'object' && typeof parsed.email === 'string') {
        return parsed as AdminIdentity;
      }
      return null;
    } catch {
      return null;
    }
  },
  setAdmin(admin: AdminIdentity) {
    try {
      getStorage()?.setItem(ADMIN_USER_KEY, JSON.stringify(admin));
    } catch {
      // ignore
    }
  },
  clearAdmin() {
    try {
      getStorage()?.removeItem(ADMIN_USER_KEY);
    } catch {
      // ignore
    }
  },
  clear() {
    this.clearToken();
    this.clearAdmin();
  }
};

export interface AdminIdentity {
  email: string;
}

// TIMEFLOW-FIX-30 Stage 2: Admin User Management types. status is always one of these three -
// computed by the backend from disabled/bannedUntil, never stored as its own value (see
// AppUser#effectiveStatus) - so the frontend never has to reconcile a stale stored status
// against a ban that has quietly expired.
export type AdminAccountStatus = 'ACTIVE' | 'TEMPORARILY_BANNED' | 'DISABLED';

export interface AdminUserSummary {
  id: string;
  email: string;
  username: string;
  createdAt: string;
  lastLoginAt?: string;
  status: AdminAccountStatus;
  bannedUntil?: string;
  emailVerified?: boolean;
}

export interface AdminUserListQuery {
  q?: string;
  status?: string;
  startDate?: string;
  endDate?: string;
  sortBy?: string;
  sortDir?: 'asc' | 'desc';
  page?: number;
  size?: number;
}

export interface AdminUserListResponse {
  users: AdminUserSummary[];
  page: number;
  size: number;
  totalUsers: number;
  totalPages: number;
}

export interface DailyTrend {
  date: string;
  label: string;
  count: number;
  cumulative: number;
}

export interface MonthlyTrend {
  month: string;
  label: string;
  count: number;
}

export interface StatusDistribution {
  active: number;
  temporarilyBanned: number;
  disabled: number;
  total: number;
}

export interface VerificationStats {
  verified: number;
  unverified: number;
  total: number;
  rate: number;
}

export interface UserActivityOverviewStats {
  totalUsers: number;
  activeUsers: number;
  inactiveUsers: number;
  blockedUsers: number;
  totalTasks: number;
  completedTasks: number;
  totalTrackedMinutes: number;
  totalRoadmapTopics: number;
}

export interface DemoAnalyticsStats {
  activeSessions: number;
  sessionsToday: number;
  sessionsThisWeek: number;
  totalSessions: number;
}

export interface AdminAnalyticsData {
  range: string;
  registrationTrends: DailyTrend[];
  monthlyRegistrations: MonthlyTrend[];
  statusDistribution: StatusDistribution;
  verificationStats: VerificationStats;
  userActivityOverview: UserActivityOverviewStats;
  demoStats: DemoAnalyticsStats;
}

export interface AdminOverviewExtra {
  inactiveUsers: number;
  blockedUsers: number;
  verifiedUsers: number;
  totalUsers: number;
}

export interface PlatformActivityItem {
  id: string;
  type: string;
  category: string;
  timestamp: string;
  userEmail: string;
  username?: string;
  userId?: string;
  result: string;
  details: string;
}

export interface PlatformActivityResponse {
  items: PlatformActivityItem[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface AdminSystemHealthMetrics {
  failedLogins: number;
  failedActions: number;
  recentErrors: { timestamp: string; action: string; details: string }[];
}

export interface AdminPoolTimingSummary {
  count: number;
  avgMs: number;
  maxMs: number;
  totalMs: number;
}

export interface AdminPoolMetrics {
  available: boolean;
  activeConnections?: number;
  idleConnections?: number;
  pendingThreads?: number;
  totalConnections?: number;
  maximumPoolSize?: number;
  minimumIdle?: number;
  utilizationPercent?: number;
  connectionTimeoutCount?: number;
  slowAcquisitionCount?: number;
  slowAcquisitionThresholdMs?: number;
  acquisitionTimeMs?: AdminPoolTimingSummary;
  usageTimeMs?: AdminPoolTimingSummary;
  creationTimeMs?: AdminPoolTimingSummary;
  config?: {
    keepaliveTimeMs?: number;
    maxLifetimeMs?: number;
    connectionTimeoutMs?: number;
    leakDetectionThresholdMs?: number;
  };
}

// TIMEFLOW-FIX-30 Stage 5: Admin Dashboard statistics - exactly the ten counts the backend's
// GET /api/admin/dashboard/stats returns (AdminDashboardStatsCalculator.AdminDashboardStats), nothing
// more. Every figure is computed by the backend from the real database on each request.
export interface AdminDashboardStats {
  totalUsers: number;
  activeUsers: number;
  temporarilyBannedUsers: number;
  disabledUsers: number;
  newUsersToday: number;
  newUsersLast7Days: number;
  newUsersLast30Days: number;
  activeDemoSessions: number;
  demoSessionsToday: number;
  demoSessionsThisWeek: number;
}

// TIMEFLOW-FIX-30 Stage 6: Admin User Activity & Usage - exactly the JSON of
// GET /api/admin/users/{id}/activity (AdminUserActivity on the backend), nothing more. There is
// deliberately no password / token field and no "last activity": the backend does not have a
// reliable value for it, so it neither sends nor invents one. lastLoginAt is absent for an account
// that has never signed in; bannedUntil is present only while a ban is in force.
export interface AdminUserInfo {
  id: string;
  username: string;
  email: string;
  createdAt: string;
  lastLoginAt?: string;
  status: AdminAccountStatus;
  bannedUntil?: string;
  /** True for a public demo session (Stage 3) rather than a registered account. */
  demoSession: boolean;
}

export interface AdminUserUsage {
  totalTasks: number;
  completedTasks: number;
  /** Every task that is not completed (pending + in progress). */
  pendingTasks: number;
  learningAreas: number;
  roadmapTopics: number;
  timeRecords: number;
  /** Sum of the user's time records' actual minutes; format with formatTrackedMinutes. */
  totalTrackedMinutes: number;
}

export interface AdminUserActivity {
  user: AdminUserInfo;
  usage: AdminUserUsage;
}

// TIMEFLOW-FIX-30 Stage 7: Admin Audit Logs - the JSON of GET /api/admin/audit-logs (AuditLogPage /
// AuditLogEntry on the backend), nothing more. An entry has no password / hash / token field: the
// audit table has no such column. targetUserId and targetUser are the user's id and email as they
// were when the action happened - historical data, present even after the user has been deleted;
// both are absent for the admin-login events. action and result are the stored text, typed loosely
// because a newer backend may add actions.
export type AuditAction =
  | 'ADMIN_LOGIN_SUCCESS'
  | 'ADMIN_LOGIN_FAILURE'
  | 'USER_BANNED'
  | 'USER_UNBANNED'
  | 'USER_DISABLED'
  | 'USER_ENABLED'
  | 'USER_DELETED'
  | 'USER_ACTIVITY_VIEWED'
  | 'DEMO_SESSION_TERMINATED'
  | 'DEMO_SESSIONS_CLEANED'
  | 'ADMIN_SETTINGS_UPDATED';

export type AuditResult = 'SUCCESS' | 'FAILURE';

export interface AuditLogEntry {
  id: string;
  /** ISO-8601 UTC, set by the backend/database when the record was written. */
  timestamp: string;
  action: AuditAction | string;
  result: AuditResult | string;
  /** The administrator the action is attributed to (the configured admin email). */
  admin: string;
  targetUserId?: string;
  targetUser?: string;
  details?: string;
}

/** One server-side page, newest first. {@code page} is zero-based. */
export interface AuditLogPage {
  items: AuditLogEntry[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

/** What the viewer asks the backend for; filtering and paging are done by the backend. */
export interface AuditLogQuery {
  action?: AuditAction;
  result?: AuditResult;
  /** Text contained in the target user's email, or a complete user id. */
  target?: string;
  page?: number;
  size?: number;
}

// TIMEFLOW-FIX-30 Stage 8: Admin Demo Management - the JSON of GET /api/admin/demos (AdminDemoSession on the
// backend). A demo session is a demo user row, so `id` is the session id; nothing else identifies it, and nothing
// secret is in here (no email, username, token or hash). Times are ISO-8601 UTC. `remainingSeconds` is measured
// when the response was made, so it is only as fresh as the last refresh.
export type AdminDemoStatus = 'ACTIVE' | 'EXPIRING_SOON' | 'EXPIRED';

export interface AdminDemoSession {
  id: string;
  createdAt?: string;
  lastActivityAt?: string;
  /** The fixed 2-hour maximum lifetime - the latest the session can ever end. */
  maxLifetimeExpiresAt?: string;
  /** When it will actually end: the earlier of the maximum lifetime and last activity + 30 minutes. */
  expiresAt?: string;
  remainingSeconds?: number;
  status: AdminDemoStatus;
}

export interface AdminDemoSummary {
  total: number;
  /** Not expired; includes the expiring-soon ones. Equals the Dashboard's "Active Demo Sessions". */
  active: number;
  /** The still-valid sessions within five minutes of their end (a subset of active). */
  expiringSoon: number;
  /** Past a limit but not yet swept - what "Clean up expired" removes. */
  expired: number;
}

export interface AdminDemoSessions {
  summary: AdminDemoSummary;
  /** Newest first, at most 200. */
  sessions: AdminDemoSession[];
  /** True when more sessions exist than are listed (the summary still counts them all). */
  truncated: boolean;
}

// TIMEFLOW-FIX-30 Stage 9: Admin System Health - the JSON of GET /api/admin/system-health (AdminSystemHealth on the
// backend), nothing more. There is no free text from the server: a component that is not healthy carries a fixed
// `reason` code which the page words itself, and nothing here can hold a host, URL, user, token or stack trace.
// `status` is UP (healthy), DEGRADED (working, but slower than expected) or DOWN (unhealthy). Typed loosely
// (`| string`) because the page must treat a status or reason it does not recognise as "unknown", never as healthy.
export type HealthStatus = 'UP' | 'DEGRADED' | 'DOWN';
export type HealthReason = 'TIMEOUT' | 'CHECK_FAILED' | 'SLOW_RESPONSE';

export interface AdminHealthComponent {
  status: HealthStatus | string;
  /** Present only when the component is not UP. */
  reason?: HealthReason | string;
  /** Milliseconds the completed check took; absent when the check did not complete. */
  responseTimeMs?: number;
}

export interface AdminSystemHealth {
  /** The worst of the components, as decided by the backend. */
  status: HealthStatus | string;
  /** When the backend finished the check (ISO-8601 UTC). */
  checkedAt?: string;
  /** The running application version; absent when the build did not record one. */
  version?: string;
  /** Seconds the server process has been running. */
  uptimeSeconds?: number;
  backend?: AdminHealthComponent;
  database?: AdminHealthComponent;
}

// TIMEFLOW-FIX-30 Stage 10: Admin Settings - the JSON of GET and PATCH /api/admin/settings (AdminSettingsResponse on the
// backend), nothing more. `settings` are the three values the backend enforces right now; `limits` are the bounds and
// defaults the backend validates against (the page shows the server's rules, not its own copy); `updatedAt` is null when
// nothing has ever been saved and the built-in defaults are in force; `readOnly` are facts that are displayed but cannot
// be changed here. There is no secret, credential or configuration value anywhere in it.
export interface AdminSettingsValues {
  /** false = the backend refuses to create a new demo session. */
  demoEnabled: boolean;
  /** Lifetime given to demo sessions created from now on. */
  demoMaxLifetimeMinutes: number;
  /** Inactivity timeout given to demo sessions created from now on. */
  demoInactivityTimeoutMinutes: number;
}

export type AdminSettingKey = keyof AdminSettingsValues;

export interface AdminSettingRange {
  min: number;
  max: number;
  defaultValue: number;
}

export interface AdminSettingsLimits {
  demoMaxLifetimeMinutes: AdminSettingRange;
  demoInactivityTimeoutMinutes: AdminSettingRange;
  demoEnabledDefault: boolean;
}

export interface AdminSettingsReadOnly {
  /** How often the background sweep removes expired demo sessions. */
  demoCleanupIntervalMinutes?: number;
  /** How close to its end a session is flagged "expiring soon" in Demo Management. */
  demoExpiringSoonThresholdMinutes?: number;
  /** The demo-start rate limit per visitor address (Stage 4) - not editable. */
  demoStartMaxPerWindow?: number;
  demoStartWindowMinutes?: number;
}

export interface AdminSettings {
  settings: AdminSettingsValues;
  limits: AdminSettingsLimits;
  /** ISO-8601 UTC time of the last save, or null when nothing has ever been saved. */
  updatedAt: string | null;
  readOnly?: AdminSettingsReadOnly;
}

/** A partial update: a key that is present replaces that setting, an absent key leaves it alone. */
export type AdminSettingsPatch = Partial<AdminSettingsValues>;

/** The terminate endpoint answered 404: no demo session has that id (never existed, already ended, or swept). */
export class AdminDemoNotFoundError extends Error {
  constructor() {
    super('That demo session no longer exists - it may have just ended or expired.');
    this.name = 'AdminDemoNotFoundError';
  }
}

/** The activity endpoint answered 404: no user has that id (never existed, or has been deleted). */
export class AdminUserNotFoundError extends Error {
  constructor() {
    super('User not found');
    this.name = 'AdminUserNotFoundError';
  }
}

/**
 * Same shape as api.ts's fetchApi, pointed at /api/admin and the admin token/event instead.
 * notFoundError (Stage 6): lets one call turn a 404 into its own error type; every other call
 * leaves it out and is unchanged.
 * badRequestError (Stage 10): lets one call turn a 400 into its own error type built from the response body (the
 * settings update uses it to keep the per-setting messages); every other call leaves it out and is unchanged.
 */
async function fetchAdminApi<T>(
  endpoint: string,
  options: RequestInit = {},
  rateLimitMessage?: string,
  notFoundError?: () => Error,
  badRequestError?: (res: Response) => Promise<Error>
): Promise<T> {
  const token = adminAuthStorage.getToken();
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...(options.headers as Record<string, string>),
  };

  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }

  // TIMEFLOW-FIX-30 Stage 4: same friendly-message handling as the normal API client (lib/apiErrors.ts).
  const res = await safeFetch((input, init) => fetch(input, init), apiUrl(`/api/admin${endpoint}`), {
    ...options,
    headers,
  });

  if (res.status === 401) {
    adminAuthStorage.clear();
    window.dispatchEvent(new Event('timeflow_admin_unauthorized'));
    throw new Error(token ? USER_MESSAGES.sessionExpired : 'Unauthorized');
  }

  if (res.status === 204) {
    return undefined as T;
  }

  if (res.status === 404 && notFoundError) {
    throw notFoundError();
  }

  if (res.status === 400 && badRequestError) {
    throw await badRequestError(res);
  }

  if (!res.ok) {
    throw await errorForResponse(res, rateLimitMessage);
  }

  return parseJsonBody<T>(res);
}

export const ADMIN_HEALTH_TIMEOUT_MS = 15000;

async function fetchAdminWithTimeout<T>(
  endpoint: string,
  options: { signal?: AbortSignal; timeoutMs?: number } = {}
): Promise<T> {
  if (options.signal) {
    return fetchAdminApi<T>(endpoint, { signal: options.signal });
  }
  const timeoutMs = options.timeoutMs ?? ADMIN_HEALTH_TIMEOUT_MS;
  const controller = new AbortController();
  const timer = globalThis.setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetchAdminApi<T>(endpoint, { signal: controller.signal });
  } finally {
    globalThis.clearTimeout(timer);
  }
}

export const adminApi = {
  async login(email: string, password: string): Promise<{ token: string }> {
    const data = await fetchAdminApi<{ token: string }>('/auth/login', {
      method: 'POST',
      body: JSON.stringify({ email, password }),
    }, USER_MESSAGES.loginRateLimited);
    adminAuthStorage.setToken(data.token);
    return data;
  },

  async logout(): Promise<void> {
    try {
      await fetchAdminApi('/auth/logout', { method: 'POST' });
    } catch {
      // ignore - the token is cleared client-side regardless, same as the normal user logout.
    } finally {
      adminAuthStorage.clear();
    }
  },

  async getMe(options?: RequestInit & { timeoutMs?: number }): Promise<AdminIdentity> {
    const timeoutMs = options?.timeoutMs ?? AUTH_ME_TIMEOUT_MS;
    const { timeoutMs: _, ...init } = options ?? {};
    if (timeoutMs && !init.signal) {
      if (typeof AbortSignal !== 'undefined' && 'timeout' in AbortSignal) {
        init.signal = AbortSignal.timeout(timeoutMs);
      } else {
        const controller = new AbortController();
        setTimeout(() => controller.abort(), timeoutMs);
        init.signal = controller.signal;
      }
    }
    const identity = await fetchAdminApi<AdminIdentity>('/auth/me', init);
    if (identity?.email) {
      adminAuthStorage.setAdmin(identity);
    }
    return identity;
  },

  // ---- Stage 2: Admin User Management ----

  async listUsers(param?: string | AdminUserListQuery): Promise<AdminUserSummary[]> {
    if (typeof param === 'string') {
      const trimmed = param.trim();
      const query = trimmed ? `?q=${encodeURIComponent(trimmed)}` : '';
      return fetchAdminApi<AdminUserSummary[]>(`/users${query}`);
    }
    if (!param) {
      return fetchAdminApi<AdminUserSummary[]>('/users');
    }
    const params = new URLSearchParams();
    if (param.q) params.set('q', param.q.trim());
    if (param.status) params.set('status', param.status);
    if (param.startDate) params.set('startDate', param.startDate);
    if (param.endDate) params.set('endDate', param.endDate);
    if (param.sortBy) params.set('sortBy', param.sortBy);
    if (param.sortDir) params.set('sortDir', param.sortDir);
    const qs = params.toString() ? `?${params.toString()}` : '';
    const res = await fetchAdminApi<any>(`/users${qs}`);
    return Array.isArray(res) ? res : res.users || [];
  },

  async getPagedUsers(query: AdminUserListQuery = {}): Promise<AdminUserListResponse> {
    const params = new URLSearchParams();
    if (query.q) params.set('q', query.q.trim());
    if (query.status) params.set('status', query.status);
    if (query.startDate) params.set('startDate', query.startDate);
    if (query.endDate) params.set('endDate', query.endDate);
    if (query.sortBy) params.set('sortBy', query.sortBy);
    if (query.sortDir) params.set('sortDir', query.sortDir);
    if (query.page !== undefined) params.set('page', String(query.page));
    if (query.size !== undefined) params.set('size', String(query.size));
    const qs = params.toString() ? `?${params.toString()}` : '';
    const res = await fetchAdminApi<any>(`/users${qs}`);
    if (Array.isArray(res)) {
      return {
        users: res,
        page: 0,
        size: res.length,
        totalUsers: res.length,
        totalPages: 1
      };
    }
    return res;
  },

  async getUser(id: string): Promise<AdminUserSummary> {
    return fetchAdminApi<AdminUserSummary>(`/users/${encodeURIComponent(id)}`);
  },

  async banUser(id: string, minutes: number): Promise<AdminUserSummary> {
    return fetchAdminApi<AdminUserSummary>(`/users/${id}/ban`, {
      method: 'POST',
      body: JSON.stringify({ minutes }),
    });
  },

  async unbanUser(id: string): Promise<AdminUserSummary> {
    return fetchAdminApi<AdminUserSummary>(`/users/${id}/unban`, { method: 'POST' });
  },

  async disableUser(id: string): Promise<AdminUserSummary> {
    return fetchAdminApi<AdminUserSummary>(`/users/${id}/disable`, { method: 'POST' });
  },

  async enableUser(id: string): Promise<AdminUserSummary> {
    return fetchAdminApi<AdminUserSummary>(`/users/${id}/enable`, { method: 'POST' });
  },

  async deleteUser(id: string): Promise<void> {
    return fetchAdminApi<void>(`/users/${id}`, { method: 'DELETE' });
  },

  // ---- Stage 5: Admin Dashboard ----

  async getDashboardStats(): Promise<AdminDashboardStats> {
    return fetchAdminApi<AdminDashboardStats>('/dashboard/stats');
  },

  async getAnalytics(range: string = '30d'): Promise<AdminAnalyticsData> {
    return fetchAdminApi<AdminAnalyticsData>(`/dashboard/analytics?range=${encodeURIComponent(range)}`);
  },

  async getOverviewExtra(): Promise<AdminOverviewExtra> {
    return fetchAdminApi<AdminOverviewExtra>('/dashboard/overview-extra');
  },

  // ---- Phase 5: Activity Feed ----

  async getActivityFeed(query: { type?: string; search?: string; page?: number; size?: number } = {}): Promise<PlatformActivityResponse> {
    const params = new URLSearchParams();
    if (query.type) params.set('type', query.type);
    if (query.search) params.set('search', query.search);
    if (query.page !== undefined) params.set('page', String(query.page));
    if (query.size !== undefined) params.set('size', String(query.size));
    const qs = params.toString() ? `?${params.toString()}` : '';
    return fetchAdminApi<PlatformActivityResponse>(`/activity${qs}`);
  },

  async getSystemHealthMetrics(): Promise<AdminSystemHealthMetrics> {
    return fetchAdminApi<AdminSystemHealthMetrics>('/system-health/metrics');
  },

  // ---- Stage 6: Admin User Activity & Usage ----

  /** One user's account information and usage. A single request - never the whole user list. */
  async getUserActivity(id: string): Promise<AdminUserActivity> {
    return fetchAdminApi<AdminUserActivity>(
      `/users/${encodeURIComponent(id)}/activity`,
      {},
      undefined,
      () => new AdminUserNotFoundError()
    );
  },

  // ---- Stage 8: Admin Demo Management ----

  /** Every demo session still stored (newest first, capped by the backend) with counts over all of them. */
  async getDemoSessions(): Promise<AdminDemoSessions> {
    return fetchAdminApi<AdminDemoSessions>('/demos');
  },

  /** Ends one demo session now. Rejects with AdminDemoNotFoundError when it no longer exists. */
  async terminateDemoSession(id: string): Promise<{ id: string; terminated: boolean }> {
    return fetchAdminApi<{ id: string; terminated: boolean }>(
      `/demos/${encodeURIComponent(id)}/terminate`,
      { method: 'POST' },
      undefined,
      () => new AdminDemoNotFoundError()
    );
  },

  /** Removes the demo sessions the existing rules already call expired. Resolves with how many were removed. */
  async cleanupDemoSessions(): Promise<{ removed: number }> {
    return fetchAdminApi<{ removed: number }>('/demos/cleanup', { method: 'POST' });
  },

  // ---- Stage 9: Admin System Health ----

  /**
   * A fresh health check, run by the backend on every call (it is never cached - the response is `no-store`). A 200
   * means the check ran, whatever it found: an unhealthy database is a normal answer, not an error. A 401 (expired or
   * missing admin session) clears the token and signs the admin out, like every other admin call.
   */
  async getSystemHealth(options?: { signal?: AbortSignal; timeoutMs?: number }): Promise<AdminSystemHealth> {
    return fetchAdminWithTimeout<AdminSystemHealth>('/system-health', options);
  },

  /**
   * Read-only HikariCP connection pool metrics (admin-only, never cached).
   */
  async getPoolMetrics(options?: { signal?: AbortSignal; timeoutMs?: number }): Promise<AdminPoolMetrics> {
    return fetchAdminWithTimeout<AdminPoolMetrics>('/system-health/pool', options);
  },

  // ---- Stage 10: Admin Settings ----

  /** The settings the backend is enforcing now, their limits and the read-only facts. Never cached (`no-store`). */
  async getSettings(): Promise<AdminSettings> {
    return fetchAdminApi<AdminSettings>('/settings');
  },

  /**
   * Saves a partial update and resolves with the settings as the backend now holds them. A refused update (400) rejects
   * with an AdminSettingsValidationError carrying the backend's message for each offending setting; a 401 (expired admin
   * session) clears the token and signs the admin out, like every other admin call. Nothing has been saved unless this
   * resolves.
   */
  async updateSettings(patch: AdminSettingsPatch): Promise<AdminSettings> {
    return fetchAdminApi<AdminSettings>(
      '/settings',
      { method: 'PATCH', body: JSON.stringify(patch) },
      undefined,
      undefined,
      settingsValidationErrorFrom
    );
  },

  // ---- Stage 7: Admin Audit Logs ----

  /** One page of audit records, newest first, filtered and paged by the backend - never the whole table. */
  async getAuditLogs(query: AuditLogQuery = {}): Promise<AuditLogPage> {
    return fetchAdminApi<AuditLogPage>(`/audit-logs${auditLogQueryString(query)}`);
  },

  // ---- Phase 3: Admin Feedback Management ----

  async getFeedbackList(category?: string, status?: string): Promise<{ feedbacks: FeedbackItem[]; stats: FeedbackStats }> {
    const params = new URLSearchParams();
    if (category) params.set('category', category);
    if (status) params.set('status', status);
    const qs = params.toString() ? `?${params.toString()}` : '';
    return fetchAdminApi<{ feedbacks: FeedbackItem[]; stats: FeedbackStats }>(`/feedback${qs}`);
  },

  async getFeedback(id: string): Promise<{ feedback: FeedbackItem }> {
    return fetchAdminApi<{ feedback: FeedbackItem }>(`/feedback/${id}`);
  },

  async updateFeedback(id: string, status: string, adminNotes?: string): Promise<{ feedback: FeedbackItem }> {
    return fetchAdminApi<{ feedback: FeedbackItem }>(`/feedback/${id}`, {
      method: 'PATCH',
      body: JSON.stringify({ status, adminNotes }),
    });
  },

  async getFeedbackStats(): Promise<{ stats: FeedbackStats }> {
    return fetchAdminApi<{ stats: FeedbackStats }>('/feedback/stats');
  },
};
