import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

// Same approach as adminDemosApi.test.ts: minimal localStorage / window stand-ins installed BEFORE the dynamic import,
// so the real adminApi client code runs unchanged under plain Node.
const store = new Map<string, string>();
(globalThis as any).localStorage = {
  getItem: (k: string) => (store.has(k) ? store.get(k)! : null),
  setItem: (k: string, v: string) => void store.set(k, v),
  removeItem: (k: string) => void store.delete(k),
};
const dispatched: Array<{ type: string }> = [];
(globalThis as any).window = {
  dispatchEvent: (e: any) => {
    dispatched.push({ type: e.type });
    return true;
  },
};

const { adminApi, adminAuthStorage } = await import('./adminApi.js');
const { USER_MESSAGES } = await import('../lib/apiErrors.js');

/**
 * TIMEFLOW-FIX-30 Stage 9: the System Health API client - which URL and method it uses, with which token, and how it
 * reports each outcome. The admin token (never a normal user's) is what is sent; a 401 signs the administrator out like
 * every other admin call; an UNHEALTHY system is a normal answer, not an error.
 */

interface Captured {
  url: string;
  method: string;
  headers: Record<string, string>;
}
let calls: Captured[] = [];

function respond(status: number, body?: unknown, raw?: string): void {
  calls = [];
  (globalThis as any).fetch = async (url: string, init: RequestInit = {}) => {
    calls.push({ url: String(url), method: init.method ?? 'GET', headers: (init.headers ?? {}) as Record<string, string> });
    return new Response(raw ?? (body === undefined ? null : JSON.stringify(body)), { status, headers: { 'Content-Type': 'application/json' } });
  };
}

function networkDown(): void {
  calls = [];
  (globalThis as any).fetch = async () => {
    throw new TypeError('fetch failed');
  };
}

const HEALTHY = {
  status: 'UP',
  checkedAt: '2026-10-16T10:00:00Z',
  version: '1.0.0',
  uptimeSeconds: 3600,
  backend: { status: 'UP' },
  database: { status: 'UP', responseTimeMs: 4 },
};

beforeEach(() => {
  store.clear();
  dispatched.length = 0;
  calls = [];
});

test('getSystemHealth GETs /api/admin/system-health and returns the body unchanged', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, HEALTHY);

  const result = await adminApi.getSystemHealth();

  assert.deepEqual(result, HEALTHY);
  assert.equal(calls.length, 1, 'exactly one request');
  assert.ok(calls[0].url.endsWith('/api/admin/system-health'), calls[0].url);
  assert.equal(calls[0].method, 'GET');
});

test('it sends the ADMIN token and never the normal user token', async () => {
  adminAuthStorage.setToken('admin-token');
  store.set('timeflow_token', 'a-normal-users-token');
  respond(200, HEALTHY);

  await adminApi.getSystemHealth();

  assert.equal(calls[0].headers['Authorization'], 'Bearer admin-token');
  assert.ok(!JSON.stringify(calls[0].headers).includes('a-normal-users-token'));
});

test('an unhealthy system is returned as data - the request itself succeeded', async () => {
  adminAuthStorage.setToken('admin-token');
  const down = { ...HEALTHY, status: 'DOWN', database: { status: 'DOWN', reason: 'TIMEOUT' } };
  respond(200, down);

  const result = await adminApi.getSystemHealth();

  assert.deepEqual(result, down);
  assert.equal(dispatched.length, 0, 'an unhealthy database must not sign the administrator out');
  assert.equal(adminAuthStorage.getToken(), 'admin-token');
});

test('a 401 clears the admin session, announces it, and reports the expired session', async () => {
  adminAuthStorage.setToken('expired-admin-token');
  respond(401, { error: 'Authentication required' });

  await assert.rejects(adminApi.getSystemHealth(), (e: Error) => e.message === USER_MESSAGES.sessionExpired);

  assert.equal(adminAuthStorage.getToken(), null);
  assert.deepEqual(dispatched, [{ type: 'timeflow_admin_unauthorized' }]);
});

test('a 401 with no stored token is a plain "Unauthorized" and still announces the sign-out', async () => {
  respond(401, { error: 'Authentication required' });

  await assert.rejects(adminApi.getSystemHealth(), (e: Error) => e.message === 'Unauthorized');

  assert.deepEqual(dispatched, [{ type: 'timeflow_admin_unauthorized' }]);
});

test('a server fault is the generic message, never the backend text', async () => {
  adminAuthStorage.setToken('admin-token');
  for (const status of [500, 502, 503]) {
    respond(status, { error: 'org.postgresql.util.PSQLException: connection to db.internal:5432 refused' });
    await assert.rejects(adminApi.getSystemHealth(), (e: Error) => e.message === USER_MESSAGES.generic, String(status));
  }
  assert.equal(adminAuthStorage.getToken(), 'admin-token', 'a server fault does not sign the administrator out');
});

test('a proxy error page that is not JSON is the generic message', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(502, undefined, '<html><body>Bad gateway</body></html>');

  await assert.rejects(adminApi.getSystemHealth(), (e: Error) => e.message === USER_MESSAGES.generic);
});

test('a dropped connection is the friendly network message, not a TypeError', async () => {
  adminAuthStorage.setToken('admin-token');
  networkDown();

  await assert.rejects(adminApi.getSystemHealth(), (e: Error) => e.message === USER_MESSAGES.network);
  assert.equal(dispatched.length, 0);
});

test('a 200 whose body is not JSON is the generic message, not a SyntaxError', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, undefined, '<html>OK</html>');

  await assert.rejects(adminApi.getSystemHealth(), (e: Error) => e.message === USER_MESSAGES.generic);
});

test('each call is its own request - nothing is cached or shared between calls', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, HEALTHY);

  await adminApi.getSystemHealth();
  await adminApi.getSystemHealth();

  assert.equal(calls.length, 2);
});
