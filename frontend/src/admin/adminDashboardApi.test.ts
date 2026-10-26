import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

// Same approach as lib/apiClient.errors.test.ts: minimal localStorage / window stand-ins installed
// BEFORE the dynamic import, so the real adminApi client code runs unchanged under plain Node.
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

interface Captured {
  url: string;
  method: string;
  headers: Record<string, string>;
}
let calls: Captured[] = [];

function respond(status: number, body?: unknown): void {
  calls = [];
  (globalThis as any).fetch = async (url: string, init: RequestInit = {}) => {
    calls.push({ url: String(url), method: init.method ?? 'GET', headers: (init.headers ?? {}) as Record<string, string> });
    return new Response(body === undefined ? null : JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    });
  };
}

const STATS = {
  totalUsers: 5,
  activeUsers: 3,
  temporarilyBannedUsers: 1,
  disabledUsers: 1,
  newUsersToday: 1,
  newUsersLast7Days: 2,
  newUsersLast30Days: 4,
  activeDemoSessions: 1,
  demoSessionsToday: 2,
  demoSessionsThisWeek: 3,
};

beforeEach(() => {
  store.clear();
  dispatched.length = 0;
  calls = [];
});

// ---- Dashboard statistics ----------------------------------------------------------------------

test('getDashboardStats GETs the admin dashboard endpoint and returns the ten statistics', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, STATS);

  const result = await adminApi.getDashboardStats();

  assert.deepEqual(result, STATS);
  assert.equal(calls.length, 1);
  assert.ok(calls[0].url.endsWith('/api/admin/dashboard/stats'), calls[0].url);
  assert.equal(calls[0].method, 'GET');
});

test('getDashboardStats authenticates with the ADMIN token', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, STATS);

  await adminApi.getDashboardStats();

  assert.equal(calls[0].headers['Authorization'], 'Bearer admin-token');
});

test('getDashboardStats never sends a normal user token', async () => {
  store.set('timeflow_token', 'normal-user-token');
  respond(200, STATS);

  await adminApi.getDashboardStats();

  assert.equal(calls[0].headers['Authorization'], undefined);
});

test('getDashboardStats: an expired or invalid admin session (401) clears the token and signs the admin out', async () => {
  adminAuthStorage.setToken('stale-admin-token');
  respond(401, { error: 'Authentication required' });

  await assert.rejects(adminApi.getDashboardStats(), { message: USER_MESSAGES.sessionExpired });

  assert.equal(adminAuthStorage.getToken(), null);
  assert.deepEqual(dispatched.map(d => d.type), ['timeflow_admin_unauthorized']);
});

test('getDashboardStats: a server error (500) shows the friendly message, not a technical one', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(500, { error: 'Unexpected server error' });

  await assert.rejects(adminApi.getDashboardStats(), { message: USER_MESSAGES.generic });
  assert.equal(adminAuthStorage.getToken(), 'admin-token'); // a server fault is not a signed-out session
});

test('getDashboardStats: a dropped connection shows the friendly network message', async () => {
  adminAuthStorage.setToken('admin-token');
  (globalThis as any).fetch = async () => {
    throw new TypeError('Failed to fetch');
  };

  await assert.rejects(adminApi.getDashboardStats(), { message: USER_MESSAGES.network });
});

// ---- Existing admin API: unchanged by Stage 5 (regression guard) --------------------------------

test('admin login still posts to /api/admin/auth/login and stores the returned admin token', async () => {
  respond(200, { token: 'new-admin-token' });

  await adminApi.login('admin@example.com', 'pw');

  assert.ok(calls[0].url.endsWith('/api/admin/auth/login'), calls[0].url);
  assert.equal(calls[0].method, 'POST');
  assert.equal(adminAuthStorage.getToken(), 'new-admin-token');
});

test('admin login failure still shows the generic invalid-credentials message', async () => {
  respond(400, { error: 'Invalid email or password. Please check your details and try again.' });

  await assert.rejects(adminApi.login('admin@example.com', 'bad'), { message: USER_MESSAGES.invalidCredentials });
  assert.equal(adminAuthStorage.getToken(), null);
});

test('User Management still lists users from /api/admin/users, with the optional search query', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, []);

  await adminApi.listUsers();
  assert.ok(calls[0].url.endsWith('/api/admin/users'), calls[0].url);

  await adminApi.listUsers(' shu ');
  assert.ok(calls[1].url.endsWith('/api/admin/users?q=shu'), calls[1].url);
  assert.equal(calls[1].headers['Authorization'], 'Bearer admin-token');
});

test('User Management actions still call their own endpoints', async () => {
  adminAuthStorage.setToken('admin-token');

  respond(200, { id: 'u1' });
  await adminApi.banUser('u1', 60);
  assert.ok(calls[0].url.endsWith('/api/admin/users/u1/ban'));
  assert.equal(calls[0].method, 'POST');

  respond(200, { id: 'u1' });
  await adminApi.disableUser('u1');
  assert.ok(calls[0].url.endsWith('/api/admin/users/u1/disable'));

  respond(204);
  await adminApi.deleteUser('u1');
  assert.ok(calls[0].url.endsWith('/api/admin/users/u1'));
  assert.equal(calls[0].method, 'DELETE');
});
