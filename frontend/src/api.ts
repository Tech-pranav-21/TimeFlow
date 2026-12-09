import type {
  User,
  UserProfile,
  UserSettings,
  Category,
  Timetable,
  TimetableEntry,
  TimetablePatternItem,
  WeekdayPatternItemInput,
  WeekdayPatternBatchRequest,
  ScheduleType,
  PersonalActivityStatus,
  HolidaySchedule,
  HolidayOverride,
  HolidayEntryStatus,
  UpdateHolidayEntryStatusResponse,
  CreateCommitmentGroupRequest,
  UpdateCommitmentGroupRequest,
  CommitmentGroupResponse,
  DeleteCommitmentGroupResponse,
  Task,
  TimeRecord,
  ActiveTimer,
  Roadmap,
  RoadmapTopic,
  LearningArea,
  LearningType,
  DashboardData,
  DailyAnalytics,
  WeeklyAnalytics,
  MonthlyAnalytics,
  RangeAnalytics,
  ProductivityAnalytics,
  LearningItem,
  AvailableTimeSlots,
  FeedbackCategory,
  FeedbackItem,
  AppNotification,
  NotificationPageResponse,
  NotificationPreference,
  CustomReminder,
  NotificationCategory
} from './types.js';
import { USER_MESSAGES, errorForResponse, parseJsonBody, readServerMessage, safeFetch } from './lib/apiErrors.js';
import { isDemoExpiredMessage } from './lib/demoSession.js';

const TOKEN_KEY = 'timeflow_token';
const USER_KEY = 'timeflow_user';

export const AUTH_ME_TIMEOUT_MS = 4000;

export function parseJwtPayload(token: string): Record<string, unknown> | null {
  try {
    const parts = token.split('.');
    if (parts.length !== 3) return null;
    const base64Url = parts[1];
    if (!base64Url) return null;
    const base64 = base64Url.replace(/-/g, '+').replace(/_/g, '/');
    const padded = base64.padEnd(base64.length + (4 - (base64.length % 4)) % 4, '=');
    const binaryStr = typeof atob === 'function'
      ? atob(padded)
      : Buffer.from(padded, 'base64').toString('binary');
    const bytes = new Uint8Array(binaryStr.length);
    for (let i = 0; i < binaryStr.length; i++) {
      bytes[i] = binaryStr.charCodeAt(i);
    }
    const decoded = new TextDecoder().decode(bytes);
    return JSON.parse(decoded);
  } catch {
    return null;
  }
}

export function isJwtExpired(token: string | null | undefined): boolean {
  if (!token) return true;
  const payload = parseJwtPayload(token);
  if (!payload || typeof payload.exp !== 'number') {
    // If not a parseable 3-part JWT with an exp claim (e.g. test tokens like 'stored-valid-token'),
    // we do not treat it as expired client-side so server validation or tests can proceed.
    return false;
  }
  return payload.exp * 1000 <= Date.now();
}

const getStorage = (): Storage | null => {
  try {
    if (typeof localStorage !== 'undefined') return localStorage;
  } catch {
    // restricted iframe
  }
  return null;
};

const inFlightGetRequests = new Map<string, Promise<unknown>>();

export const authStorage = {
  getToken(): string | null {
    return getStorage()?.getItem(TOKEN_KEY) ?? null;
  },
  setToken(token: string) {
    inFlightGetRequests.clear();
    try {
      getStorage()?.setItem(TOKEN_KEY, token);
    } catch {
      // ignore
    }
  },
  clearToken() {
    inFlightGetRequests.clear();
    try {
      getStorage()?.removeItem(TOKEN_KEY);
    } catch {
      // ignore
    }
  },
  getUser(): User | null {
    try {
      const raw = getStorage()?.getItem(USER_KEY);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === 'object' && typeof parsed.id === 'string') {
        return parsed as User;
      }
      return null;
    } catch {
      return null;
    }
  },
  setUser(user: User) {
    try {
      getStorage()?.setItem(USER_KEY, JSON.stringify(user));
    } catch {
      // ignore storage quota / private browsing errors
    }
  },
  clearUser() {
    try {
      getStorage()?.removeItem(USER_KEY);
    } catch {
      // ignore
    }
  },
  clear() {
    this.clearToken();
    this.clearUser();
  }
};

async function executeFetchApi<T>(
  url: string,
  token: string | null,
  options: RequestInit,
  rateLimitMessage?: string
): Promise<T> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...(options.headers as Record<string, string>),
  };

  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }

  // TIMEFLOW-FIX-30 Stage 4: safeFetch/errorForResponse/parseJsonBody (lib/apiErrors.ts) make sure
  // a dropped connection, a rate-limit response, a server fault or a non-JSON proxy error page is
  // always shown as a short human-readable message - never a TypeError/SyntaxError or backend text.
  const res = await safeFetch((input, init) => fetch(input, init), url, {
    ...options,
    headers,
  });

  if (res.status === 401) {
    const serverMessage = await readServerMessage(res);
    const message = isDemoExpiredMessage(serverMessage)
      ? USER_MESSAGES.demoExpired
      : token
        ? USER_MESSAGES.sessionExpired
        : 'Unauthorized';
    // Only clear session & notify if the active token has not already changed (e.g. account switch).
    if (!token || authStorage.getToken() === token) {
      authStorage.clear();
      window.dispatchEvent(new CustomEvent('timeflow_unauthorized', { detail: { message } }));
    }
    throw new Error(message);
  }

  if (!res.ok) {
    throw await errorForResponse(res, rateLimitMessage);
  }

  return parseJsonBody<T>(res);
}

async function fetchApi<T>(endpoint: string, options: RequestInit = {}, rateLimitMessage?: string): Promise<T> {
  const token = authStorage.getToken();
  const url = apiUrl(`/api${endpoint}`);
  const method = (options.method ?? 'GET').toUpperCase();

  // Deduplicate identical concurrent GET requests unless the caller attached an AbortSignal
  // (so one caller's abort/timeout cannot cancel another caller's request).
  if (method === 'GET' && !options.signal) {
    const dedupKey = `${token ?? ''}\0${url}\0${rateLimitMessage ?? ''}`;
    const existing = inFlightGetRequests.get(dedupKey);
    if (existing) {
      return existing as Promise<T>;
    }
    const promise = executeFetchApi<T>(url, token, options, rateLimitMessage).finally(() => {
      if (inFlightGetRequests.get(dedupKey) === promise) {
        inFlightGetRequests.delete(dedupKey);
      }
    });
    inFlightGetRequests.set(dedupKey, promise);
    return promise;
  }

  return executeFetchApi<T>(url, token, options, rateLimitMessage);
}

/** Same-origin `/api` by default (dev proxy or production reverse proxy). Set VITE_API_BASE_URL or VITE_API_URL when the API is on another origin. */
export function apiUrl(path: string): string {
  const raw = (
    import.meta.env?.VITE_API_BASE_URL ??
    import.meta.env?.VITE_API_URL ??
    (typeof process !== 'undefined' ? (process.env?.VITE_API_BASE_URL || process.env?.VITE_API_URL) : '') ??
    ''
  ).trim();
  const base = raw.replace(/\/+$/, '');
  const cleanPath = path.startsWith('/') ? path : `/${path}`;
  if (base.endsWith('/api')) {
    if (cleanPath === '/api') return base;
    if (cleanPath.startsWith('/api/')) return `${base}${cleanPath.slice(4)}`;
  }
  return `${base}${cleanPath}`;
}

function finiteOr(value: unknown, fallback = 0): number {
  return typeof value === 'number' && Number.isFinite(value) ? value : fallback;
}

function nullableFinite(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

function normalizeComparisonMetric(
  metric: Partial<ProductivityAnalytics['periodComparison']>['scheduleAdherence'] | undefined,
  defaultUnit: string
) {
  if (!metric) {
    return {
      current: 0,
      previous: 0,
      absoluteChange: null,
      percentageChange: null,
      direction: 'unavailable' as const,
      available: false,
      hasCurrentData: false,
      hasPreviousData: false,
      unit: defaultUnit,
    };
  }
  const hasCurrentData = Boolean(metric.hasCurrentData);
  const hasPreviousData = Boolean(metric.hasPreviousData);
  const absoluteChange = nullableFinite(metric.absoluteChange);
  const percentageChange = nullableFinite(metric.percentageChange);
  const available = Boolean(metric.available) && absoluteChange !== null;
  return {
    current: finiteOr(metric.current, 0),
    previous: finiteOr(metric.previous, 0),
    absoluteChange,
    percentageChange,
    direction: metric.direction ?? 'unavailable',
    available,
    hasCurrentData,
    hasPreviousData,
    unit: metric.unit ?? defaultUnit,
  };
}

function assembleAnalytics(
  timeframe: 'today' | 'week' | 'month' | 'custom',
  src: {
    completedTasks: number;
    totalTasks: number;
    totalPlannedMinutes: number;
    totalActualMinutes: number;
    mostProductiveDay?: string;
    consistencyScore: number;
    consistency?: ProductivityAnalytics['consistency'];
    schedulePerformance?: ProductivityAnalytics['schedulePerformance'];
    taskPerformance?: ProductivityAnalytics['taskPerformance'];
    scheduleLinkedWork?: ProductivityAnalytics['scheduleLinkedWork'];
    scheduleStreak?: ProductivityAnalytics['scheduleStreak'];
    periodComparison?: ProductivityAnalytics['periodComparison'];
    plannedTimeDiagnostics?: ProductivityAnalytics['plannedTimeDiagnostics'];
    range?: ProductivityAnalytics['range'];
    dailyComparison: ProductivityAnalytics['dailyComparison'];
    categories: { name: string; color: string; minutes: number }[];
    timeBySource?: ProductivityAnalytics['timeBySource'];
  }
): ProductivityAnalytics {
  const completedTasks = finiteOr(src.completedTasks, 0);
  const totalTasks = finiteOr(src.totalTasks, 0);
  const totalPlannedMinutes = finiteOr(src.totalPlannedMinutes, 0);
  const totalActualMinutes = finiteOr(src.totalActualMinutes, 0);
  const consistencyScore = finiteOr(src.consistencyScore, 0);
  const categories = Array.isArray(src.categories) ? src.categories : [];
  const dailyComparison = Array.isArray(src.dailyComparison) ? src.dailyComparison : [];

  const completionRate = totalTasks > 0 ? Math.round((completedTasks / totalTasks) * 100) : 0;
  const ratio = totalPlannedMinutes > 0 ? Math.round((totalActualMinutes / totalPlannedMinutes) * 100) : 0;
  const catTotal = categories.reduce((acc, c) => acc + finiteOr(c.minutes, 0), 0);

  const rawSp = src.schedulePerformance;
  const plannedPersonalMinutes = finiteOr(rawSp?.plannedPersonalMinutes, 0);
  const schedulePerformance: ProductivityAnalytics['schedulePerformance'] = {
    totalPersonalActivities: finiteOr(rawSp?.totalPersonalActivities, 0),
    completedActivities: finiteOr(rawSp?.completedActivities, 0),
    delayedActivities: finiteOr(rawSp?.delayedActivities, 0),
    notDoneActivities: finiteOr(rawSp?.notDoneActivities, 0),
    pendingActivities: finiteOr(rawSp?.pendingActivities, 0),
    onTimeCompletedActivities: finiteOr(rawSp?.onTimeCompletedActivities, 0),
    delayedStartActivities: finiteOr(rawSp?.delayedStartActivities, 0),
    adherencePercentage: finiteOr(rawSp?.adherencePercentage, 0),
    completionPercentage: finiteOr(rawSp?.completionPercentage, 0),
    plannedPersonalMinutes,
    plannedPersonalHours: rawSp && typeof rawSp.plannedPersonalHours === 'number' && Number.isFinite(rawSp.plannedPersonalHours)
      ? rawSp.plannedPersonalHours
      : Number((plannedPersonalMinutes / 60).toFixed(1)),
  };

  const rawTp = src.taskPerformance;
  const taskPerformance: ProductivityAnalytics['taskPerformance'] = rawTp
    ? {
        totalTasks: finiteOr(rawTp.totalTasks, totalTasks),
        completedTasks: finiteOr(rawTp.completedTasks, completedTasks),
        pendingTasks: finiteOr(rawTp.pendingTasks, Math.max(0, totalTasks - completedTasks)),
        inProgressTasks: finiteOr(rawTp.inProgressTasks, 0),
        overdueTasks: finiteOr(rawTp.overdueTasks, 0),
        completionPercentage: finiteOr(rawTp.completionPercentage, completionRate),
      }
    : {
        totalTasks,
        completedTasks,
        pendingTasks: Math.max(0, totalTasks - completedTasks),
        inProgressTasks: 0,
        overdueTasks: 0,
        completionPercentage: completionRate,
      };

  const rawCon = src.consistency;
  const consistency: ProductivityAnalytics['consistency'] = rawCon
    ? {
        score: finiteOr(rawCon.score, consistencyScore),
        activeDays: finiteOr(rawCon.activeDays, 0),
        evaluatedDays: finiteOr(rawCon.evaluatedDays, 0),
        description: rawCon.description ?? 'Average daily schedule adherence and task completion across active days in this period.',
      }
    : {
        score: consistencyScore,
        activeDays: 0,
        evaluatedDays: 0,
        description: 'Average daily schedule adherence and task completion across active days in this period.',
      };

  const rawSlw = src.scheduleLinkedWork;
  const scheduleLinkedWork: ProductivityAnalytics['scheduleLinkedWork'] = rawSlw
    ? {
        totalMinutes: finiteOr(rawSlw.totalMinutes, 0),
        totalHours: finiteOr(rawSlw.totalHours, 0),
        sessionCount: finiteOr(rawSlw.sessionCount, 0),
        byType: {
          task: {
            minutes: finiteOr(rawSlw.byType?.task?.minutes, 0),
            hours: finiteOr(rawSlw.byType?.task?.hours, 0),
            count: finiteOr(rawSlw.byType?.task?.count, 0),
          },
          roadmap: {
            minutes: finiteOr(rawSlw.byType?.roadmap?.minutes, 0),
            hours: finiteOr(rawSlw.byType?.roadmap?.hours, 0),
            count: finiteOr(rawSlw.byType?.roadmap?.count, 0),
          },
          learning: {
            minutes: finiteOr(rawSlw.byType?.learning?.minutes, 0),
            hours: finiteOr(rawSlw.byType?.learning?.hours, 0),
            count: finiteOr(rawSlw.byType?.learning?.count, 0),
          },
        },
        bySchedule: Array.isArray(rawSlw.bySchedule) ? rawSlw.bySchedule : [],
      }
    : {
        totalMinutes: 0,
        totalHours: 0,
        sessionCount: 0,
        byType: {
          task: { minutes: 0, hours: 0, count: 0 },
          roadmap: { minutes: 0, hours: 0, count: 0 },
          learning: { minutes: 0, hours: 0, count: 0 },
        },
        bySchedule: [],
      };

  const rawStreak = src.scheduleStreak;
  const scheduleStreak: ProductivityAnalytics['scheduleStreak'] = rawStreak
    ? {
        currentStreak: finiteOr(rawStreak.currentStreak, 0),
        longestStreak: finiteOr(rawStreak.longestStreak, 0),
        totalSuccessfulDays: finiteOr(rawStreak.totalSuccessfulDays, 0),
        todayCompletionPercentage: finiteOr(rawStreak.todayCompletionPercentage, 0),
        todayTotalPersonal: finiteOr(rawStreak.todayTotalPersonal, 0),
        todayCompletedPersonal: finiteOr(rawStreak.todayCompletedPersonal, 0),
        thresholdPercentage: finiteOr(rawStreak.thresholdPercentage, 80),
        weeklyHistory: Array.isArray(rawStreak.weeklyHistory) ? rawStreak.weeklyHistory : [],
        ...(Array.isArray(rawStreak.thirtyDayHistory) ? { thirtyDayHistory: rawStreak.thirtyDayHistory } : {}),
      }
    : {
        currentStreak: 0,
        longestStreak: 0,
        totalSuccessfulDays: 0,
        todayCompletionPercentage: 0,
        todayTotalPersonal: 0,
        todayCompletedPersonal: 0,
        thresholdPercentage: 80,
        weeklyHistory: [],
      };

  const periodComparison = src.periodComparison
    ? {
        ...src.periodComparison,
        currentPeriod: src.periodComparison.currentPeriod ?? { startDate: '', endDate: '' },
        previousPeriod: src.periodComparison.previousPeriod ?? { startDate: '', endDate: '' },
        scheduleAdherence: normalizeComparisonMetric(src.periodComparison.scheduleAdherence, '%'),
        actualTrackedHours: normalizeComparisonMetric(src.periodComparison.actualTrackedHours, 'h'),
        taskCompletion: normalizeComparisonMetric(src.periodComparison.taskCompletion, '%'),
      }
    : undefined;

  const plannedTimeDiagnostics = src.plannedTimeDiagnostics
    ? {
        totalPersonalActivities: finiteOr(src.plannedTimeDiagnostics.totalPersonalActivities, 0),
        totalPlannedMinutes: finiteOr(src.plannedTimeDiagnostics.totalPlannedMinutes, 0),
        missedActivities: finiteOr(src.plannedTimeDiagnostics.missedActivities, 0),
        missedPlannedMinutes: finiteOr(src.plannedTimeDiagnostics.missedPlannedMinutes, 0),
        delayedStartActivities: finiteOr(src.plannedTimeDiagnostics.delayedStartActivities, 0),
        byCategory: Array.isArray(src.plannedTimeDiagnostics.byCategory) ? src.plannedTimeDiagnostics.byCategory : [],
        byTimeOfDay: Array.isArray(src.plannedTimeDiagnostics.byTimeOfDay) ? src.plannedTimeDiagnostics.byTimeOfDay : [],
      }
    : undefined;

  const insights: string[] = [];
  const empty =
    totalPlannedMinutes === 0 &&
    totalActualMinutes === 0 &&
    totalTasks === 0 &&
    schedulePerformance.totalPersonalActivities === 0;

  if (empty) {
    insights.push('No scheduled activities, tasks, or time records in this period yet.');
  } else {
    if (schedulePerformance.totalPersonalActivities > 0) {
      insights.push(
        `Schedule adherence is ${schedulePerformance.adherencePercentage}% (${schedulePerformance.completedActivities} done, ${schedulePerformance.delayedActivities} delayed, ${schedulePerformance.notDoneActivities} not done out of ${schedulePerformance.totalPersonalActivities} personal activities).`
      );
    }
    if (totalPlannedMinutes > 0 && totalActualMinutes === 0 && schedulePerformance.completedActivities > 0) {
      insights.push(
        `You completed ${schedulePerformance.completedActivities} scheduled ${schedulePerformance.completedActivities === 1 ? 'activity' : 'activities'} (${(totalPlannedMinutes / 60).toFixed(1)}h planned) without starting the Global Timer (0.0h tracked).`
      );
    } else if (totalPlannedMinutes > 0) {
      insights.push(
        `You tracked ${(totalActualMinutes / 60).toFixed(1)}h via Global Timer against ${(totalPlannedMinutes / 60).toFixed(1)}h planned (${ratio}%).`
      );
    }
    if (taskPerformance.totalTasks > 0) {
      insights.push(
        `Task completion is ${taskPerformance.completionPercentage}% (${taskPerformance.completedTasks}/${taskPerformance.totalTasks}) this ${timeframe}.`
      );
    }
    if (taskPerformance.overdueTasks > 0) {
      insights.push(
        `You have ${taskPerformance.overdueTasks} overdue ${taskPerformance.overdueTasks === 1 ? 'task' : 'tasks'} needing attention.`
      );
    }
    if (src.mostProductiveDay) {
      insights.push(`Most tracked day: ${src.mostProductiveDay}.`);
    }
    if (scheduleLinkedWork.sessionCount > 0 && scheduleLinkedWork.bySchedule.length > 0) {
      const topSched = scheduleLinkedWork.bySchedule[0];
      insights.push(
        `You logged ${scheduleLinkedWork.totalMinutes}m across ${scheduleLinkedWork.sessionCount} ${scheduleLinkedWork.sessionCount === 1 ? 'activity' : 'activities'} inside scheduled blocks (e.g., ${topSched.scheduleTitle}).`
      );
    }
    if (scheduleStreak.currentStreak > 0) {
      insights.push(
        `Schedule streak: ${scheduleStreak.currentStreak} ${scheduleStreak.currentStreak === 1 ? 'day' : 'days'} (longest ${scheduleStreak.longestStreak} ${scheduleStreak.longestStreak === 1 ? 'day' : 'days'}).`
      );
    }
    insights.push(`Consistency is ${consistency.score}% (${consistency.description.replace(/\.$/, '')}).`);
  }

  return {
    timeframe,
    summary: {
      taskCompletionRate: completionRate,
      completedTasks,
      totalTasks,
      totalPlannedMinutes,
      totalActualMinutes,
      plannedVsActualRatio: ratio,
      mostProductiveDay: src.mostProductiveDay,
      consistencyScore: consistency.score,
    },
    schedulePerformance,
    taskPerformance,
    consistency,
    scheduleLinkedWork,
    scheduleStreak,
    periodComparison,
    plannedTimeDiagnostics,
    range: src.range,
    dailyComparison,
    categoryDistribution: categories.map(c => {
      const mins = finiteOr(c.minutes, 0);
      return {
        categoryName: c.name,
        minutes: mins,
        percentage: catTotal > 0 ? Math.round((mins / catTotal) * 100) : 0,
        color: c.color,
      };
    }),
    timeBySource: src.timeBySource,
    insights,
  };
}

export const api = {
  // Auth
  async signup(email: string, username: string, password: string): Promise<{ user: User; token: string }> {
    const data = await fetchApi<{ user: User; token: string }>('/auth/signup', {
      method: 'POST',
      body: JSON.stringify({ email, username, password }),
    }, USER_MESSAGES.signupRateLimited);
    authStorage.setToken(data.token);
    authStorage.setUser(data.user);
    return data;
  },

  async login(emailOrUsername: string, password: string): Promise<{ user: User; token: string }> {
    const data = await fetchApi<{ user: User; token: string }>('/auth/login', {
      method: 'POST',
      body: JSON.stringify({ emailOrUsername, password }),
    }, USER_MESSAGES.loginRateLimited);
    authStorage.setToken(data.token);
    authStorage.setUser(data.user);
    return data;
  },

  // TIMEFLOW-FIX-30 Stage 3: the public "Try Demo" entry point - no email, password, or signup.
  // Same shape and same token-storage as signup/login, so everywhere else in the app that
  // already depends on a stored token + User (AuthContext, every other api.* call) keeps
  // working for a demo session with no special-casing.
  async startDemo(): Promise<{ user: User; token: string }> {
    const data = await fetchApi<{ user: User; token: string }>('/demo/start', {
      method: 'POST',
    }, USER_MESSAGES.demoRateLimited);
    authStorage.setToken(data.token);
    authStorage.setUser(data.user);
    return data;
  },

  async logout(): Promise<void> {
    try {
      await fetchApi('/auth/logout', { method: 'POST' });
    } catch {
      // ignore
    } finally {
      authStorage.clear();
    }
  },

  async getMe(options?: RequestInit & { timeoutMs?: number }): Promise<{ user: User }> {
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
    const data = await fetchApi<{ user: User }>('/auth/me', init);
    if (data?.user) {
      authStorage.setUser(data.user);
    }
    return data;
  },

  // Profile & Settings
  async getProfile(): Promise<UserProfile> {
    return fetchApi<UserProfile>('/profile');
  },

  async updateProfile(updates: Partial<UserProfile>): Promise<UserProfile> {
    return fetchApi<UserProfile>('/profile', {
      method: 'PUT',
      body: JSON.stringify(updates),
    });
  },

  async getSettings(): Promise<UserSettings> {
    return fetchApi<UserSettings>('/settings');
  },

  async updateSettings(updates: Partial<UserSettings>): Promise<UserSettings> {
    return fetchApi<UserSettings>('/settings', {
      method: 'PUT',
      body: JSON.stringify(updates),
    });
  },

  // Categories
  async getCategories(): Promise<Category[]> {
    return fetchApi<Category[]>('/categories');
  },

  async createCategory(category: { name: string; color: string; icon?: string }): Promise<Category> {
    return fetchApi<Category>('/categories', {
      method: 'POST',
      body: JSON.stringify(category),
    });
  },

  async updateCategory(id: string, updates: Partial<Category>): Promise<Category> {
    return fetchApi<Category>(`/categories/${id}`, {
      method: 'PUT',
      body: JSON.stringify(updates),
    });
  },

  async deleteCategory(id: string): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>(`/categories/${id}`, {
      method: 'DELETE',
    });
  },

  // Timetable
  async getTimetable(month?: string): Promise<Timetable> {
    const q = month ? `?month=${encodeURIComponent(month)}` : '';
    return fetchApi<Timetable>(`/timetable${q}`);
  },

  async getAvailableSlots(date?: string): Promise<AvailableTimeSlots> {
    const q = date ? `?date=${encodeURIComponent(date)}` : '';
    return fetchApi<AvailableTimeSlots>(`/timetable/available-slots${q}`);
  },

  async completeTimetableSetup(month?: string): Promise<Timetable> {
    return fetchApi<Timetable>('/timetable/complete-setup', {
      method: 'POST',
      body: JSON.stringify({ month }),
    });
  },

  async addTimetableEntry(
    month: string,
    entry: Omit<TimetableEntry, 'id'>,
    targetDateOnly?: string
  ): Promise<TimetableEntry> {
    return fetchApi<TimetableEntry>('/timetable/entry', {
      method: 'POST',
      body: JSON.stringify({ month, entry, targetDateOnly }),
    });
  },

  async updateTimetableEntry(month: string, entryId: string, updates: Partial<TimetableEntry>): Promise<TimetableEntry> {
    return fetchApi<TimetableEntry>(`/timetable/entry/${entryId}`, {
      method: 'PUT',
      body: JSON.stringify({ month, updates }),
    });
  },

  async deleteTimetableEntry(month: string, entryId: string): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>(
      `/timetable/entry/${entryId}?month=${encodeURIComponent(month)}`,
      { method: 'DELETE' }
    );
  },

  async updateTimetableEntryStatus(
    entryId: string,
    status: PersonalActivityStatus
  ): Promise<TimetableEntry> {
    return fetchApi<TimetableEntry>(`/timetable/entry/${encodeURIComponent(entryId)}/status`, {
      method: 'PATCH',
      body: JSON.stringify({ status }),
    });
  },

  async startTimetableEntry(entryId: string): Promise<TimetableEntry> {
    return fetchApi<TimetableEntry>(`/timetable/entry/${encodeURIComponent(entryId)}/start`, {
      method: 'POST',
    });
  },

  async startHolidayEntry(
    entryId: string,
    date: string
  ): Promise<UpdateHolidayEntryStatusResponse> {
    return fetchApi<UpdateHolidayEntryStatusResponse>(
      `/timetable/holiday-entry/${encodeURIComponent(entryId)}/start`,
      {
        method: 'POST',
        body: JSON.stringify({ date }),
      }
    );
  },

  async reconcileSchedule(): Promise<{ updatedCount: number }> {
    return fetchApi<{ updatedCount: number }>('/timetable/reconcile', {
      method: 'POST',
    });
  },

  async createCommitmentGroup(
    request: CreateCommitmentGroupRequest
  ): Promise<CommitmentGroupResponse> {
    return fetchApi<CommitmentGroupResponse>('/timetable/commitment-group', {
      method: 'POST',
      body: JSON.stringify(request),
    });
  },

  async updateCommitmentGroup(
    groupId: string,
    request: UpdateCommitmentGroupRequest
  ): Promise<CommitmentGroupResponse> {
    return fetchApi<CommitmentGroupResponse>(
      `/timetable/commitment-group/${encodeURIComponent(groupId)}`,
      {
        method: 'PUT',
        body: JSON.stringify(request),
      }
    );
  },

  async deleteCommitmentGroup(
    groupId: string,
    month: string,
    date?: string
  ): Promise<DeleteCommitmentGroupResponse> {
    const q = new URLSearchParams({ month });
    if (date) q.set('date', date);
    return fetchApi<DeleteCommitmentGroupResponse>(
      `/timetable/commitment-group/${encodeURIComponent(groupId)}?${q.toString()}`,
      { method: 'DELETE' }
    );
  },

  async updateWeekdayPattern(
    month: string,
    dayOfWeek: number,
    patternItems: WeekdayPatternItemInput[]
  ): Promise<Timetable> {
    return fetchApi<Timetable>('/timetable/weekday-pattern', {
      method: 'POST',
      body: JSON.stringify({ month, dayOfWeek, patternItems }),
    });
  },

  async updateWeekdayPatternsBatch(
    request: WeekdayPatternBatchRequest
  ): Promise<Timetable> {
    return fetchApi<Timetable>('/timetable/weekday-patterns/batch', {
      method: 'POST',
      body: JSON.stringify(request),
    });
  },

  async setDateOverride(
    month: string,
    date: string,
    entries: Array<{
      title: string;
      startTime: string;
      endTime: string;
      categoryId?: string;
      description?: string;
      scheduleType?: ScheduleType;
      status?: PersonalActivityStatus;
      commitmentGroupId?: string;
    }>
  ): Promise<Timetable> {
    return fetchApi<Timetable>('/timetable/date-override', {
      method: 'POST',
      body: JSON.stringify({ month, date, entries }),
    });
  },

  async resetDateOverride(month: string, date: string): Promise<Timetable> {
    return fetchApi<Timetable>('/timetable/date-override/reset', {
      method: 'POST',
      body: JSON.stringify({ month, date }),
    });
  },

  async getHolidayOverridesForMonth(month: string): Promise<HolidayOverride[]> {
    return fetchApi<HolidayOverride[]>(`/timetable/holiday-overrides?month=${encodeURIComponent(month)}`);
  },

  async handleMonthRollover(fromMonth: string, toMonth: string, action: 'continued' | 'new'): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>('/timetable/rollover', {
      method: 'POST',
      body: JSON.stringify({ fromMonth, toMonth, action }),
    });
  },

  async getHolidaySchedule(): Promise<HolidaySchedule> {
    return fetchApi<HolidaySchedule>('/timetable/holiday');
  },

  async updateHolidaySchedule(entries: HolidaySchedule['entries']): Promise<HolidaySchedule> {
    return fetchApi<HolidaySchedule>('/timetable/holiday', {
      method: 'POST',
      body: JSON.stringify({ entries }),
    });
  },

  async getHolidayOverride(date: string): Promise<HolidayOverride> {
    return fetchApi<HolidayOverride>(`/timetable/holiday-override?date=${encodeURIComponent(date)}`);
  },

  async setHolidayOverride(date: string, useHolidaySchedule: boolean): Promise<HolidayOverride> {
    return fetchApi<HolidayOverride>('/timetable/holiday-override', {
      method: 'POST',
      body: JSON.stringify({ date, useHolidaySchedule }),
    });
  },

  async getHolidayStatuses(month: string): Promise<HolidayEntryStatus[]> {
    return fetchApi<HolidayEntryStatus[]>(
      `/timetable/holiday-statuses?month=${encodeURIComponent(month)}`
    );
  },

  async updateHolidayEntryStatus(
    entryId: string,
    date: string,
    status: PersonalActivityStatus
  ): Promise<UpdateHolidayEntryStatusResponse> {
    return fetchApi<UpdateHolidayEntryStatusResponse>(
      `/timetable/holiday-entry/${encodeURIComponent(entryId)}/status`,
      {
        method: 'PATCH',
        body: JSON.stringify({ date, status }),
      }
    );
  },

  // Tasks
  async getTasks(): Promise<Task[]> {
    return fetchApi<Task[]>('/tasks');
  },

  async createTask(task: Omit<Task, 'id' | 'userId' | 'createdAt'>): Promise<Task> {
    return fetchApi<Task>('/tasks', {
      method: 'POST',
      body: JSON.stringify(task),
    });
  },

  async updateTask(id: string, updates: Partial<Task>): Promise<Task> {
    return fetchApi<Task>(`/tasks/${id}`, {
      method: 'PUT',
      body: JSON.stringify(updates),
    });
  },

  async updateTaskStatus(id: string, status: Task['status']): Promise<Task> {
    return fetchApi<Task>(`/tasks/${id}/status`, {
      method: 'PATCH',
      body: JSON.stringify({ status }),
    });
  },

  async deleteTask(id: string): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>(`/tasks/${id}`, {
      method: 'DELETE',
    });
  },

  // Time Tracking & Timer
  async getTimeRecords(): Promise<TimeRecord[]> {
    return fetchApi<TimeRecord[]>('/time-records');
  },

  async addTimeRecord(record: {
    title: string;
    taskId?: string;
    timetableEntryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
    categoryId: string;
    plannedMinutes: number;
    actualMinutes: number;
    startTime?: string;
    endTime?: string;
    date?: string;
    notes?: string;
  }): Promise<TimeRecord> {
    return fetchApi<TimeRecord>('/time-records', {
      method: 'POST',
      body: JSON.stringify(record),
    });
  },

  async createManualTimeRecord(record: {
    title: string;
    date: string;
    actualMinutes: number;
    plannedMinutes: number;
    categoryId: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
    notes?: string;
  }): Promise<TimeRecord> {
    return this.addTimeRecord(record);
  },

  async deleteTimeRecord(id: string): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>(`/time-records/${id}`, {
      method: 'DELETE',
    });
  },

  async getActiveTimer(): Promise<{ active: ActiveTimer | null }> {
    return fetchApi<{ active: ActiveTimer | null }>('/timer/active');
  },

  async startTimer(payload: {
    title: string;
    taskId?: string;
    timetableEntryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
    categoryId?: string;
    plannedMinutes: number;
  }): Promise<ActiveTimer> {
    return fetchApi<ActiveTimer>('/timer/start', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
  },

  async switchTimer(payload: {
    title: string;
    taskId?: string;
    timetableEntryId?: string;
    learningAreaId?: string;
    roadmapTopicId?: string;
    categoryId?: string;
    plannedMinutes: number;
    previousNotes?: string;
  }): Promise<{ active: ActiveTimer; stoppedRecord: TimeRecord | null }> {
    return fetchApi<{ active: ActiveTimer; stoppedRecord: TimeRecord | null }>('/timer/switch', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
  },

  async pauseTimer(): Promise<ActiveTimer> {
    return fetchApi<ActiveTimer>('/timer/pause', {
      method: 'POST',
    });
  },

  async resumeTimer(): Promise<ActiveTimer> {
    return fetchApi<ActiveTimer>('/timer/resume', {
      method: 'POST',
    });
  },

  async stopTimer(notes?: string): Promise<TimeRecord> {
    return fetchApi<TimeRecord>('/timer/stop', {
      method: 'POST',
      body: JSON.stringify({ notes }),
    });
  },

  // Roadmaps
  async getRoadmaps(): Promise<Roadmap[]> {
    return fetchApi<Roadmap[]>('/roadmaps');
  },

  async getMonthlyRoadmapSelections(): Promise<Record<string, string>> {
    return fetchApi<Record<string, string>>('/roadmaps/monthly-selections');
  },

  async setMonthlyRoadmapSelection(month: string, roadmapId: string): Promise<{ success: boolean; month: string; roadmapId: string }> {
    return fetchApi<{ success: boolean; month: string; roadmapId: string }>('/roadmaps/monthly-selections', {
      method: 'POST',
      body: JSON.stringify({ month, roadmapId }),
    });
  },

  async rolloverRoadmapMonth(fromMonth: string, toMonth?: string): Promise<{ success: boolean; movedCount: number; fromMonth: string; toMonth: string }> {
    return fetchApi<{ success: boolean; movedCount: number; fromMonth: string; toMonth: string }>('/roadmaps/rollover-month', {
      method: 'POST',
      body: JSON.stringify({ fromMonth, toMonth }),
    });
  },

  async createRoadmap(title: string, description?: string, learningAreaId?: string, month?: string): Promise<Roadmap> {
    return fetchApi<Roadmap>('/roadmaps', {
      method: 'POST',
      body: JSON.stringify({ title, description, learningAreaId, month }),
    });
  },

  async updateRoadmap(id: string, updates: Partial<Roadmap>): Promise<Roadmap> {
    return fetchApi<Roadmap>(`/roadmaps/${id}`, {
      method: 'PUT',
      body: JSON.stringify(updates),
    });
  },

  async deleteRoadmap(id: string): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>(`/roadmaps/${id}`, {
      method: 'DELETE',
    });
  },

  async addRoadmapTopic(
    roadmapId: string,
    title: string,
    month: string,
    options?: {
      prerequisiteTopicId?: string;
      notes?: string;
      estimatedHours?: number;
      categoryId?: string;
    }
  ): Promise<RoadmapTopic> {
    return fetchApi<RoadmapTopic>(`/roadmaps/${roadmapId}/topics`, {
      method: 'POST',
      body: JSON.stringify({ title, month, ...(options || {}) }),
    });
  },

  async updateRoadmapTopic(topicId: string, updates: Partial<RoadmapTopic>): Promise<RoadmapTopic> {
    return fetchApi<RoadmapTopic>(`/roadmaps/topics/${topicId}`, {
      method: 'PUT',
      body: JSON.stringify(updates),
    });
  },

  async deleteRoadmapTopic(topicId: string): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>(`/roadmaps/topics/${topicId}`, {
      method: 'DELETE',
    });
  },

  async reorderRoadmapTopics(roadmapId: string, topicIds: string[]): Promise<Roadmap> {
    return fetchApi<Roadmap>(`/roadmaps/${roadmapId}/topics/reorder`, {
      method: 'PUT',
      body: JSON.stringify({ topicIds }),
    });
  },

  // Learning Areas
  async getLearningAreas(): Promise<LearningArea[]> {
    return fetchApi<LearningArea[]>('/learning');
  },

  async createLearningArea(area: {
    title: string;
    description?: string;
    categoryId?: string;
    goal?: string;
    type?: LearningType;
    targetCompletionDate?: string;
    totalHoursSpent?: number;
  }): Promise<LearningArea> {
    return fetchApi<LearningArea>('/learning', {
      method: 'POST',
      body: JSON.stringify(area),
    });
  },

  async updateLearningArea(id: string, updates: Partial<LearningArea>): Promise<LearningArea> {
    return fetchApi<LearningArea>(`/learning/${id}`, {
      method: 'PUT',
      body: JSON.stringify(updates),
    });
  },

  async deleteLearningArea(id: string): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>(`/learning/${id}`, {
      method: 'DELETE',
    });
  },

  // Learning Items (curriculum / courses) - a UI-friendly view over Learning
  // Areas. Every field below is now a real, persisted backend value - no
  // fabricated fallbacks, and updates are forwarded rather than dropped.
  async getLearningItems(): Promise<LearningItem[]> {
    const areas = await this.getLearningAreas();
    return areas.map(a => ({
      id: a.id,
      userId: a.userId,
      title: a.title,
      type: a.type,
      categoryId: a.categoryId,
      goal: a.goal,
      status: a.status === 'completed' ? 'completed' : a.status === 'paused' ? 'paused' : 'in_progress',
      targetCompletionDate: a.targetCompletionDate,
      progressPercentage: a.progressPercentage,
      totalHoursSpent: a.totalHoursSpent,
      trackedMinutes: a.trackedMinutes ?? 0,
      notes: a.description,
      createdAt: a.createdAt,
    }));
  },

  async createLearningItem(item: Omit<LearningItem, 'id' | 'userId' | 'createdAt'>): Promise<LearningItem> {
    const created = await this.createLearningArea({
      title: item.title,
      description: item.notes,
      categoryId: item.categoryId,
      goal: item.goal,
      type: item.type,
      targetCompletionDate: item.targetCompletionDate,
      totalHoursSpent: item.totalHoursSpent,
    });
    return {
      id: created.id,
      userId: created.userId,
      title: created.title,
      type: created.type,
      categoryId: created.categoryId,
      goal: created.goal,
      status: created.status === 'completed' ? 'completed' : created.status === 'paused' ? 'paused' : 'in_progress',
      targetCompletionDate: created.targetCompletionDate,
      progressPercentage: created.progressPercentage,
      totalHoursSpent: created.totalHoursSpent,
      trackedMinutes: created.trackedMinutes ?? 0,
      notes: created.description,
      createdAt: created.createdAt,
    };
  },

  async updateLearningItem(id: string, updates: Partial<LearningItem>): Promise<LearningItem> {
    const updated = await this.updateLearningArea(id, {
      title: updates.title,
      description: updates.notes,
      categoryId: updates.categoryId,
      goal: updates.goal,
      status: updates.status === undefined ? undefined : updates.status === 'completed' ? 'completed' : updates.status === 'paused' ? 'paused' : 'active',
      type: updates.type,
      targetCompletionDate: updates.targetCompletionDate,
      progressPercentage: updates.progressPercentage,
      totalHoursSpent: updates.totalHoursSpent,
    });
    return {
      id: updated.id,
      userId: updated.userId,
      title: updated.title,
      type: updated.type,
      categoryId: updated.categoryId,
      goal: updated.goal,
      status: updated.status === 'completed' ? 'completed' : updated.status === 'paused' ? 'paused' : 'in_progress',
      targetCompletionDate: updated.targetCompletionDate,
      progressPercentage: updated.progressPercentage,
      totalHoursSpent: updated.totalHoursSpent,
      trackedMinutes: updated.trackedMinutes ?? 0,
      notes: updated.description,
      createdAt: updated.createdAt,
    };
  },

  async deleteLearningItem(id: string): Promise<{ success: boolean }> {
    return this.deleteLearningArea(id);
  },

  // Dashboard & Analytics
  async getDashboard(date?: string): Promise<DashboardData> {
    const q = date ? `?date=${encodeURIComponent(date)}` : '';
    return fetchApi<DashboardData>(`/dashboard${q}`);
  },

  async getAnalytics(
    timeframe: 'today' | 'week' | 'month' | 'custom',
    referenceDate?: string,
    customRange?: { startDate: string; endDate: string }
  ): Promise<ProductivityAnalytics> {
    if (timeframe === 'custom') {
      if (!customRange?.startDate || !customRange?.endDate) {
        throw new Error('Start date and end date are required for custom range analytics.');
      }
      const rangeRes = await this.getRangeAnalytics(customRange.startDate, customRange.endDate);
      return assembleAnalytics('custom', {
        completedTasks: rangeRes.tasksCompleted,
        totalTasks: rangeRes.totalTasks,
        totalPlannedMinutes: rangeRes.plannedMinutes,
        totalActualMinutes: rangeRes.actualMinutes,
        mostProductiveDay: rangeRes.mostProductiveDay,
        consistencyScore: rangeRes.consistencyScore,
        consistency: rangeRes.consistency,
        schedulePerformance: rangeRes.schedulePerformance,
        taskPerformance: rangeRes.taskPerformance,
        scheduleLinkedWork: rangeRes.scheduleLinkedWork,
        scheduleStreak: rangeRes.scheduleStreak,
        plannedTimeDiagnostics: rangeRes.plannedTimeDiagnostics,
        range: {
          startDate: rangeRes.startDate,
          endDate: rangeRes.endDate,
          dayCount: rangeRes.dayCount,
        },
        dailyComparison: (rangeRes.dailyData ?? []).map(d => ({
          dayName: (d.date ?? '').slice(5),
          date: d.date ?? '',
          plannedMinutes: finiteOr(d.plannedMinutes, 0),
          actualMinutes: finiteOr(d.actualMinutes, 0),
          isProductive: Boolean(d.isProductive),
        })),
        categories: rangeRes.categoryDistribution ?? [],
        timeBySource: rangeRes.timeBySource,
      });
    }

    if (timeframe === 'week') {
      const weekly = await this.getWeeklyAnalytics(referenceDate);
      return assembleAnalytics(timeframe, {
        completedTasks: weekly.tasksCompleted,
        totalTasks: weekly.totalTasks,
        totalPlannedMinutes: weekly.plannedMinutes,
        totalActualMinutes: weekly.actualMinutes,
        mostProductiveDay: weekly.mostProductiveDay,
        consistencyScore: weekly.consistencyScore,
        consistency: weekly.consistency,
        schedulePerformance: weekly.schedulePerformance,
        taskPerformance: weekly.taskPerformance,
        scheduleLinkedWork: weekly.scheduleLinkedWork,
        scheduleStreak: weekly.scheduleStreak,
        periodComparison: weekly.periodComparison,
        plannedTimeDiagnostics: weekly.plannedTimeDiagnostics,
        dailyComparison: (weekly.dailyData ?? []).map(d => ({
          dayName: d.day ?? '',
          date: d.date ?? '',
          plannedMinutes: finiteOr(d.plannedMinutes, 0),
          actualMinutes: finiteOr(d.actualMinutes, 0),
          isProductive: Boolean(d.isProductive),
        })),
        categories: weekly.categoryDistribution ?? [],
        timeBySource: weekly.timeBySource,
      });
    }

    if (timeframe === 'month') {
      const monthStr = referenceDate ? referenceDate.slice(0, 7) : undefined;
      const monthly = await this.getMonthlyAnalytics(monthStr);
      return assembleAnalytics(timeframe, {
        completedTasks: monthly.completedTasks,
        totalTasks: monthly.totalTasks,
        totalPlannedMinutes: monthly.plannedMinutes,
        totalActualMinutes: monthly.actualMinutes,
        mostProductiveDay: monthly.mostProductiveDay,
        consistencyScore: monthly.consistencyScore,
        consistency: monthly.consistency,
        schedulePerformance: monthly.schedulePerformance,
        taskPerformance: monthly.taskPerformance,
        scheduleLinkedWork: monthly.scheduleLinkedWork,
        scheduleStreak: monthly.scheduleStreak,
        periodComparison: monthly.periodComparison,
        plannedTimeDiagnostics: monthly.plannedTimeDiagnostics,
        dailyComparison: (monthly.trendDays ?? []).map(d => ({
          dayName: (d.date ?? '').slice(8),
          date: d.date ?? '',
          plannedMinutes: finiteOr(d.plannedMinutes, 0),
          actualMinutes: finiteOr(d.actualMinutes, 0),
          isProductive: finiteOr(d.actualMinutes, 0) > 0,
        })),
        categories: (monthly.timeByCategory ?? []).map(c => ({
          name: c.name,
          color: c.color,
          minutes: finiteOr(c.minutes, 0),
        })),
        timeBySource: monthly.timeBySource,
      });
    }

    const daily = await this.getDailyAnalytics(referenceDate);
    const weekday = daily.date
      ? new Date(daily.date + 'T12:00:00').toLocaleDateString('en-US', { weekday: 'short' })
      : daily.date;
    return assembleAnalytics(timeframe, {
      completedTasks: daily.tasksCompleted,
      totalTasks: daily.totalTasks,
      totalPlannedMinutes: daily.plannedMinutes,
      totalActualMinutes: daily.actualMinutes,
      mostProductiveDay: daily.mostProductiveDay,
      consistencyScore: daily.consistencyScore,
      consistency: daily.consistency,
      schedulePerformance: daily.schedulePerformance,
      taskPerformance: daily.taskPerformance,
      scheduleLinkedWork: daily.scheduleLinkedWork,
      scheduleStreak: daily.scheduleStreak,
      plannedTimeDiagnostics: daily.plannedTimeDiagnostics,
      dailyComparison: [{
        dayName: weekday ?? '',
        date: daily.date ?? '',
        plannedMinutes: finiteOr(daily.plannedMinutes, 0),
        actualMinutes: finiteOr(daily.actualMinutes, 0),
        isProductive: finiteOr(daily.actualMinutes, 0) > 0,
      }],
      categories: daily.categoryDistribution ?? [],
      timeBySource: daily.timeBySource,
    });
  },

  async getDailyAnalytics(date?: string): Promise<DailyAnalytics> {
    const q = date ? `?date=${encodeURIComponent(date)}` : '';
    return fetchApi<DailyAnalytics>(`/analytics/daily${q}`);
  },

  async getWeeklyAnalytics(endDate?: string): Promise<WeeklyAnalytics> {
    const q = endDate ? `?endDate=${encodeURIComponent(endDate)}` : '';
    return fetchApi<WeeklyAnalytics>(`/analytics/weekly${q}`);
  },

  async getMonthlyAnalytics(month?: string): Promise<MonthlyAnalytics> {
    const q = month ? `?month=${encodeURIComponent(month)}` : '';
    return fetchApi<MonthlyAnalytics>(`/analytics/monthly${q}`);
  },

  async getRangeAnalytics(startDate: string, endDate: string): Promise<RangeAnalytics> {
    const q = `?startDate=${encodeURIComponent(startDate)}&endDate=${encodeURIComponent(endDate)}`;
    return fetchApi<RangeAnalytics>(`/analytics/range${q}`);
  },

  // Data & Danger Zone
  async exportData(): Promise<void> {
    const token = authStorage.getToken();
    const res = await fetch(apiUrl('/api/data/export'), {
      headers: {
        Authorization: `Bearer ${token}`,
      },
    });
    if (!res.ok) throw new Error('Failed to export data');
    const blob = await res.blob();
    const url = window.URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `timeflow_data_export_${new Date().toISOString().split('T')[0]}.json`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    window.URL.revokeObjectURL(url);
  },

  async resetAllData(): Promise<{ success: boolean; message: string }> {
    return fetchApi<{ success: boolean; message: string }>('/data/reset', {
      method: 'POST',
    });
  },

  async deleteAccount(): Promise<{ success: boolean; message: string }> {
    try {
      return await fetchApi<{ success: boolean; message: string }>('/data/account', {
        method: 'DELETE',
      });
    } finally {
      authStorage.clear();
    }
  },

  async submitFeedback(payload: {
    category: FeedbackCategory;
    subject: string;
    description: string;
    attachmentName?: string;
    attachmentType?: string;
    attachmentSize?: number;
    attachmentData?: string;
  }): Promise<{ feedback: FeedbackItem }> {
    return fetchApi<{ feedback: FeedbackItem }>('/feedback', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
  },

  async submitPublicFeedback(payload: {
    email: string;
    name?: string;
    category: FeedbackCategory;
    subject: string;
    description: string;
    attachmentName?: string;
    attachmentType?: string;
    attachmentSize?: number;
    attachmentData?: string;
  }): Promise<{ feedback: FeedbackItem }> {
    return fetchApi<{ feedback: FeedbackItem }>('/feedback/public', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
  },

  async getMyFeedbacks(): Promise<FeedbackItem[]> {
    const res = await fetchApi<{ feedbacks: FeedbackItem[] }>('/feedback/my');
    return res.feedbacks || [];
  },

  async getAuthConfig(): Promise<{ registrationOtpEnabled: boolean }> {
    try {
      return await fetchApi<{ registrationOtpEnabled: boolean }>('/auth/config');
    } catch {
      return { registrationOtpEnabled: false };
    }
  },

  async checkUsername(username: string): Promise<{ available: boolean; message?: string; error?: string }> {
    return fetchApi<{ available: boolean; message?: string; error?: string }>(`/auth/check-username?username=${encodeURIComponent(username)}`);
  },

  async requestRegistrationOtp(email: string, username: string, password: string): Promise<{ message: string; email: string; cooldownSeconds: number }> {
    return fetchApi<{ message: string; email: string; cooldownSeconds: number }>('/auth/register/send-otp', {
      method: 'POST',
      body: JSON.stringify({ email, username, password }),
    }, USER_MESSAGES.signupRateLimited);
  },

  async verifyRegistrationOtp(email: string, otp: string): Promise<{ message: string; user: User; token: string }> {
    const data = await fetchApi<{ message: string; user: User; token: string }>('/auth/register/verify-otp', {
      method: 'POST',
      body: JSON.stringify({ email, otp }),
    });
    authStorage.setToken(data.token);
    authStorage.setUser(data.user);
    return data;
  },

  async resendRegistrationOtp(email: string): Promise<{ message: string; email: string; cooldownSeconds: number }> {
    return fetchApi<{ message: string; email: string; cooldownSeconds: number }>('/auth/register/resend-otp', {
      method: 'POST',
      body: JSON.stringify({ email }),
    });
  },

  async requestPasswordReset(email: string): Promise<{ message: string; cooldownSeconds?: number }> {
    return fetchApi<{ message: string; cooldownSeconds?: number }>('/auth/forgot-password', {
      method: 'POST',
      body: JSON.stringify({ email }),
    });
  },

  async verifyPasswordResetOtp(email: string, otp: string): Promise<{ message: string; resetToken: string }> {
    return fetchApi<{ message: string; resetToken: string }>('/auth/forgot-password/verify-otp', {
      method: 'POST',
      body: JSON.stringify({ email, otp }),
    });
  },

  async resendPasswordResetOtp(email: string): Promise<{ message: string; cooldownSeconds?: number }> {
    return fetchApi<{ message: string; cooldownSeconds?: number }>('/auth/forgot-password/resend-otp', {
      method: 'POST',
      body: JSON.stringify({ email }),
    });
  },

  async resetPassword(token: string, newPassword: string): Promise<{ message: string }> {
    return fetchApi<{ message: string }>('/auth/reset-password', {
      method: 'POST',
      body: JSON.stringify({ token, newPassword }),
    });
  },

  // ---------------- Phase 6: Notifications & Reminders ----------------

  async listNotifications(unreadOnly = false, page = 0, size = 20, category?: NotificationCategory): Promise<NotificationPageResponse> {
    return fetchApi<NotificationPageResponse>(
      `/notifications?unreadOnly=${unreadOnly}&page=${page}&size=${size}${category ? `&category=${encodeURIComponent(category)}` : ''}`
    );
  },

  async getUnreadNotificationCount(): Promise<{ unreadCount: number }> {
    return fetchApi<{ unreadCount: number }>('/notifications/unread-count');
  },

  async markNotificationAsRead(id: string): Promise<{ success: boolean; unreadCount: number }> {
    return fetchApi<{ success: boolean; unreadCount: number }>(`/notifications/${id}/read`, {
      method: 'PATCH',
    });
  },

  async markAllNotificationsAsRead(): Promise<{ success: boolean; updatedCount: number; unreadCount: number }> {
    return fetchApi<{ success: boolean; updatedCount: number; unreadCount: number }>('/notifications/mark-all-read', {
      method: 'POST',
    });
  },

  async deleteNotification(id: string): Promise<{ success: boolean; unreadCount: number }> {
    return fetchApi<{ success: boolean; unreadCount: number }>(`/notifications/${id}`, {
      method: 'DELETE',
    });
  },

  async clearAllNotifications(): Promise<{ success: boolean; deletedCount: number; unreadCount: number }> {
    return fetchApi<{ success: boolean; deletedCount: number; unreadCount: number }>('/notifications', {
      method: 'DELETE',
    });
  },

  async getNotificationPreferences(): Promise<NotificationPreference> {
    return fetchApi<NotificationPreference>('/notifications/preferences');
  },

  async updateNotificationPreferences(updates: Partial<NotificationPreference>): Promise<NotificationPreference> {
    return fetchApi<NotificationPreference>('/notifications/preferences', {
      method: 'PUT',
      body: JSON.stringify(updates),
    });
  },

  async listCustomReminders(): Promise<CustomReminder[]> {
    return fetchApi<CustomReminder[]>('/reminders');
  },

  async createCustomReminder(reminder: {
    title: string;
    description?: string;
    remindAt: string;
    repeatOption?: string;
    deliveryPreference?: string;
  }): Promise<CustomReminder> {
    return fetchApi<CustomReminder>('/reminders', {
      method: 'POST',
      body: JSON.stringify(reminder),
    });
  },

  async updateCustomReminder(id: string, updates: Partial<CustomReminder>): Promise<CustomReminder> {
    return fetchApi<CustomReminder>(`/reminders/${id}`, {
      method: 'PUT',
      body: JSON.stringify(updates),
    });
  },

  async deleteCustomReminder(id: string): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>(`/reminders/${id}`, {
      method: 'DELETE',
    });
  },

  async getPushPublicKey(): Promise<{ publicKey: string; configured: boolean }> {
    return fetchApi<{ publicKey: string; configured: boolean }>('/notifications/push/public-key');
  },

  async subscribePush(endpoint: string, p256dh: string, auth: string): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>('/notifications/push/subscribe', {
      method: 'POST',
      body: JSON.stringify({ endpoint, p256dh, auth }),
    });
  },

  async unsubscribePush(endpoint: string): Promise<{ success: boolean }> {
    return fetchApi<{ success: boolean }>('/notifications/push/unsubscribe', {
      method: 'POST',
      body: JSON.stringify({ endpoint }),
    });
  },
};
