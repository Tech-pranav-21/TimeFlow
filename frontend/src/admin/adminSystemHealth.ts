import type { AdminHealthComponent, AdminSystemHealth } from './adminApi.js';
import { formatAuditTimestamp } from './adminAuditLogs.js';

/**
 * TIMEFLOW-FIX-30 Stage 9: the pure, React-free logic behind the Admin System Health page - how a backend response is
 * turned into what the administrator reads, the view-state shape, and the small controller that owns "one request at
 * a time". Kept out of the component (the same split as adminDemos.ts / adminDashboard.ts) so every rule is unit tested
 * without a DOM - including refresh behaviour, which needs no browser here.
 *
 * <h3>The page never says more than it knows</h3>
 * <ul>
 *   <li>Nothing is "healthy" unless the backend said UP for the overall result <em>and</em> for each component. A
 *       status or reason this code does not recognise reads "Unknown", never "Healthy". The overall status shown is the
 *       worst of what the backend said overall and what each component says, so the page can never look better than
 *       its parts, even if the server's summary and its components disagree.</li>
 *   <li>A failed request shows no component statuses at all (they would be stale claims); it shows the error and when the
 *       last <em>successful</em> refresh was.</li>
 *   <li>A missing figure (version, uptime, response time) is shown as "Not available" or left out - never a made-up value.</li>
 * </ul>
 */

export type DisplayStatus = 'healthy' | 'degraded' | 'unhealthy' | 'unknown';

export const STATUS_LABEL: Record<DisplayStatus, string> = {
  healthy: 'Healthy',
  degraded: 'Degraded',
  unhealthy: 'Unhealthy',
  unknown: 'Unknown',
};

/** Maps the backend's vocabulary (UP / DEGRADED / DOWN) to the page's; anything else - including a missing value - is unknown. */
export function displayStatus(status: unknown): DisplayStatus {
  if (status === 'UP') return 'healthy';
  if (status === 'DEGRADED') return 'degraded';
  if (status === 'DOWN') return 'unhealthy';
  return 'unknown';
}

// healthy < degraded < unknown < unhealthy. "Unknown" outranks "degraded": a part we cannot read is no better than
// a part we know is slow, and it must never let the page read as healthy.
const SEVERITY: Record<DisplayStatus, number> = { healthy: 0, degraded: 1, unknown: 2, unhealthy: 3 };

export function worstStatus(...statuses: DisplayStatus[]): DisplayStatus {
  let worst: DisplayStatus = 'healthy';
  for (const status of statuses) {
    if (SEVERITY[status] > SEVERITY[worst]) worst = status;
  }
  return worst;
}

export const HEADLINE: Record<DisplayStatus, string> = {
  healthy: 'The backend and the database are both working normally.',
  degraded: 'TimeFlow is working, but at least one part is slower than expected.',
  unhealthy: 'At least one part of TimeFlow is not working.',
  unknown: 'The health of at least one part could not be determined.',
};

export interface ComponentSummary {
  key: 'backend' | 'database';
  title: string;
  status: DisplayStatus;
  label: string;
  /** One sentence saying what the status means. */
  detail: string;
  /** "Response time" figure, only when the backend measured one. */
  responseTime: string | null;
}

export interface SystemHealthSummary {
  overall: DisplayStatus;
  label: string;
  headline: string;
  components: ComponentSummary[];
  /** The running version, or null when the backend did not report one. */
  version: string | null;
  /** Process uptime in words, or null when not reported. */
  uptime: string | null;
  /** The backend's own check time, formatted, or null when not reported. */
  checkedAt: string | null;
}

function asComponent(value: unknown): AdminHealthComponent | null {
  return value !== null && typeof value === 'object' ? (value as AdminHealthComponent) : null;
}

/** A finite, non-negative number of milliseconds, formatted; null for anything else. */
export function formatResponseTime(ms: unknown): string | null {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms < 0) return null;
  return `${Math.round(ms)} ms`;
}

/** "3 d 4 h", "2 h 05 min", "12 min 30 s", "45 s"; null when the backend sent no usable figure. */
export function formatUptime(seconds: unknown): string | null {
  if (typeof seconds !== 'number' || !Number.isFinite(seconds) || seconds < 0) return null;
  const total = Math.floor(seconds);
  const days = Math.floor(total / 86400);
  const hours = Math.floor((total % 86400) / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const secs = total % 60;
  if (days > 0) return `${days} d ${hours} h`;
  if (hours > 0) return `${hours} h ${String(minutes).padStart(2, '0')} min`;
  if (minutes > 0) return `${minutes} min ${String(secs).padStart(2, '0')} s`;
  return `${secs} s`;
}

function backendDetail(status: DisplayStatus): string {
  switch (status) {
    case 'healthy':
      return 'The backend answered this request.';
    case 'degraded':
      return 'The backend answered, but reported that it is running slower than expected.';
    case 'unhealthy':
      return 'The backend reported that it is not working correctly.';
    default:
      return 'The backend status could not be determined.';
  }
}

function databaseDetail(status: DisplayStatus, reason: unknown, responseTime: string | null): string {
  switch (status) {
    case 'healthy':
      return responseTime ? `The connection check passed in ${responseTime}.` : 'The connection check passed.';
    case 'degraded':
      return reason === 'SLOW_RESPONSE' && responseTime
        ? `The database is reachable, but the connection check took ${responseTime}, which is slower than expected.`
        : 'The database is reachable, but it is responding more slowly than expected.';
    case 'unhealthy':
      if (reason === 'TIMEOUT') return 'The database did not respond in time.';
      if (reason === 'CHECK_FAILED') return 'The database connection check failed.';
      return 'The database connection check did not succeed.';
    default:
      return 'The database status could not be determined.';
  }
}

/**
 * Turns the backend's response into what the page shows. Total: any input - a partial object, the wrong shape, null -
 * yields a summary, and anything not positively reported as UP is not shown as healthy.
 */
export function summarizeSystemHealth(raw: AdminSystemHealth | null | undefined): SystemHealthSummary {
  const data: Partial<AdminSystemHealth> = raw !== null && typeof raw === 'object' ? raw : {};
  const backend = asComponent(data.backend);
  const database = asComponent(data.database);

  const backendStatus = displayStatus(backend?.status);
  const databaseStatus = displayStatus(database?.status);
  const overall = worstStatus(displayStatus(data.status), backendStatus, databaseStatus);

  const databaseTime = formatResponseTime(database?.responseTimeMs);
  const backendTime = formatResponseTime(backend?.responseTimeMs);

  return {
    overall,
    label: STATUS_LABEL[overall],
    headline: HEADLINE[overall],
    components: [
      {
        key: 'backend',
        title: 'Backend',
        status: backendStatus,
        label: STATUS_LABEL[backendStatus],
        detail: backendDetail(backendStatus),
        responseTime: backendTime,
      },
      {
        key: 'database',
        title: 'Database connectivity',
        status: databaseStatus,
        label: STATUS_LABEL[databaseStatus],
        detail: databaseDetail(databaseStatus, database?.reason, databaseTime),
        responseTime: databaseTime,
      },
    ],
    version: typeof data.version === 'string' && data.version.trim() !== '' ? data.version.trim() : null,
    uptime: formatUptime(data.uptimeSeconds),
    checkedAt: typeof data.checkedAt === 'string' && data.checkedAt !== '' ? formatAuditTimestamp(data.checkedAt) : null,
  };
}

/** True for a body that is at least an object with a string status - anything else is not a health response at all. */
export function isHealthResponse(value: unknown): value is AdminSystemHealth {
  return value !== null && typeof value === 'object' && typeof (value as { status?: unknown }).status === 'string';
}

// ---- view state ---------------------------------------------------------------------------------

/**
 * What the page is showing. `lastSuccessAt` / `previousSuccessAt` are the epoch milliseconds of the most recent
 * request that SUCCEEDED, kept across loading and error states so the page can always say when it last had a real answer.
 * 'loading' deliberately keeps no previous data: while a new check runs the statuses read "Checking", not a stale value.
 */
export type SystemHealthView =
  | { status: 'loading'; previousSuccessAt: number | null }
  | { status: 'ready'; data: AdminSystemHealth; loadedAt: number }
  | { status: 'error'; message: string; lastSuccessAt: number | null };

export const INITIAL_SYSTEM_HEALTH_VIEW: SystemHealthView = { status: 'loading', previousSuccessAt: null };

/** When the page last got a successful answer, whatever it is showing now. */
export function lastSuccessfulRefresh(view: SystemHealthView): number | null {
  if (view.status === 'ready') return view.loadedAt;
  if (view.status === 'loading') return view.previousSuccessAt;
  return view.lastSuccessAt;
}

/** "Last successful refresh: 14:03:22" / "No successful refresh yet". */
export function lastRefreshText(view: SystemHealthView): string {
  const at = lastSuccessfulRefresh(view);
  return at === null ? 'No successful refresh yet' : `Last successful refresh: ${formatRefreshTime(at)}`;
}

/** Date and time to the second, in the viewer's locale. */
export function formatRefreshTime(epochMs: number): string {
  return new Date(epochMs).toLocaleString(undefined, {
    day: 'numeric',
    month: 'short',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

export const LOAD_ERROR_FALLBACK = 'Failed to load system health';
export const UNEXPECTED_RESPONSE = 'The server sent a response this page could not understand.';

// ---- the request controller ---------------------------------------------------------------------

export interface SystemHealthControllerDeps {
  /** Performs one health request. */
  load: () => Promise<AdminSystemHealth>;
  now: () => number;
  /** Called with every new view. */
  onChange: (view: SystemHealthView) => void;
}

export interface SystemHealthController {
  /**
   * Starts a health check. Returns false - and sends nothing - when one is already running or the controller is disposed:
   * a second click, or a second trigger in the same tick, can never produce a second request.
   */
  refresh(): boolean;
  /** After this no request is started and no late response changes anything (the page was left). */
  dispose(): void;
  view(): SystemHealthView;
}

/**
 * Owns the page's one rule about requests: at most one is in flight, and a response that arrives after the page was
 * left is ignored. There is no timer in here (and none anywhere in the page): the status changes only when the
 * administrator presses Refresh or opens the page, so it is never refreshed behind their back.
 */
export function createSystemHealthController(deps: SystemHealthControllerDeps): SystemHealthController {
  let current: SystemHealthView = INITIAL_SYSTEM_HEALTH_VIEW;
  let inFlight = false;
  let disposed = false;

  const set = (next: SystemHealthView) => {
    current = next;
    deps.onChange(next);
  };

  return {
    refresh() {
      if (disposed || inFlight) return false;
      inFlight = true;
      set({ status: 'loading', previousSuccessAt: lastSuccessfulRefresh(current) });
      let request: Promise<AdminSystemHealth>;
      try {
        request = deps.load();
      } catch (e) {
        request = Promise.reject(e);
      }
      request.then(
        data => {
          inFlight = false;
          if (disposed) return;
          if (!isHealthResponse(data)) {
            set({ status: 'error', message: UNEXPECTED_RESPONSE, lastSuccessAt: lastSuccessfulRefresh(current) });
            return;
          }
          set({ status: 'ready', data, loadedAt: deps.now() });
        },
        (e: unknown) => {
          inFlight = false;
          if (disposed) return;
          const message = e instanceof Error && e.message ? e.message : LOAD_ERROR_FALLBACK;
          set({ status: 'error', message, lastSuccessAt: lastSuccessfulRefresh(current) });
        }
      );
      return true;
    },
    dispose() {
      disposed = true;
    },
    view() {
      return current;
    },
  };
}
