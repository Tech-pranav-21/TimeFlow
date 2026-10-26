import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

// Same approach as adminDashboardApi.test.ts: minimal localStorage / window stand-ins installed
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

const { adminApi, adminAuthStorage, AdminUserNotFoundError } = await import('./adminApi.js');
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

const USER_ID = '123e4567-e89b-12d3-a456-426614174000';
const ACTIVITY = {
  user: {
    id: USER_ID,
    username: 'alice',
    email: 'alice@example.com',
    createdAt: '2026-01-15T08:00:00Z',
    lastLoginAt: '2026-10-01T18:45:00Z',
    status: 'ACTIVE',
    demoSession: false,
  },
  usage: { totalTasks: 10, completedTasks: 4, pendingTasks: 6, learningAreas: 3, roadmapTopics: 7, timeRecords: 12, totalTrackedMinutes: 2535 },
};

beforeEach(() => {
  store.clear();
  dispatched.length = 0;
  calls = [];
});

test('getUserActivity GETs /api/admin/users/{id}/activity and returns the response unchanged', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, ACTIVITY);

  const result = await adminApi.getUserActivity(USER_ID);

  assert.deepEqual(result, ACTIVITY);
  assert.equal(calls.length, 1);
  assert.ok(calls[0].url.endsWith(`/api/admin/users/${USER_ID}/activity`), calls[0].url);
  assert.equal(calls[0].method, 'GET');
});

test('getUserActivity makes exactly one request - it never lists all users', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, ACTIVITY);

  await adminApi.getUserActivity(USER_ID);

  assert.equal(calls.length, 1);
  assert.ok(!calls[0].url.endsWith('/api/admin/users'), 'must not call the user list');
  assert.ok(!calls[0].url.includes('?q='), 'must not search users');
});

test('getUserActivity authenticates with the ADMIN token', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, ACTIVITY);

  await adminApi.getUserActivity(USER_ID);

  assert.equal(calls[0].headers['Authorization'], 'Bearer admin-token');
});

test('getUserActivity never sends a normal user token', async () => {
  store.set('timeflow_token', 'normal-user-token');
  respond(200, ACTIVITY);

  await adminApi.getUserActivity(USER_ID);

  assert.equal(calls[0].headers['Authorization'], undefined);
});

test('getUserActivity path-encodes the id, so it cannot reach another endpoint', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, ACTIVITY);

  await adminApi.getUserActivity('../ban?x=1');

  assert.ok(calls[0].url.endsWith('/api/admin/users/..%2Fban%3Fx%3D1/activity'), calls[0].url);
});

test('a 404 is reported as AdminUserNotFoundError (the user-not-found state), not as a generic failure', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(404, { error: 'Not found' });

  await assert.rejects(adminApi.getUserActivity(USER_ID), (e: unknown) => e instanceof AdminUserNotFoundError);
  assert.equal(adminAuthStorage.getToken(), 'admin-token'); // a missing user is not a signed-out session
});

test('an expired or invalid admin session (401) clears the token and signs the admin out', async () => {
  adminAuthStorage.setToken('stale-admin-token');
  respond(401, { error: 'Authentication required' });

  await assert.rejects(adminApi.getUserActivity(USER_ID), { message: USER_MESSAGES.sessionExpired });

  assert.equal(adminAuthStorage.getToken(), null);
  assert.deepEqual(dispatched.map(d => d.type), ['timeflow_admin_unauthorized']);
});

test('a server error (500) shows the friendly message, not a technical one', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(500, { error: 'Unexpected server error' });

  await assert.rejects(adminApi.getUserActivity(USER_ID), (e: unknown) => {
    assert.ok(e instanceof Error);
    assert.equal(e.message, USER_MESSAGES.generic);
    assert.ok(!(e instanceof AdminUserNotFoundError));
    return true;
  });
  assert.equal(adminAuthStorage.getToken(), 'admin-token');
});

test('a bad-request response (400) shows the backend message and is not "not found"', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(400, { error: "Invalid UUID value for parameter 'id'" });

  await assert.rejects(adminApi.getUserActivity('nope'), (e: unknown) => {
    assert.ok(e instanceof Error);
    assert.ok(!(e instanceof AdminUserNotFoundError));
    return true;
  });
});

test('a dropped connection shows the friendly network message', async () => {
  adminAuthStorage.setToken('admin-token');
  (globalThis as any).fetch = async () => {
    throw new TypeError('Failed to fetch');
  };

  await assert.rejects(adminApi.getUserActivity(USER_ID), { message: USER_MESSAGES.network });
});

// ---- A 404 elsewhere is unchanged by the new option (regression guard) ---------------------------

test('other admin calls still report a 404 the way they always did (the backend message)', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(404, { error: 'Not found' });

  await assert.rejects(adminApi.unbanUser('u1'), (e: unknown) => {
    assert.ok(e instanceof Error);
    assert.equal(e.message, 'Not found');
    assert.ok(!(e instanceof AdminUserNotFoundError));
    return true;
  });
});
