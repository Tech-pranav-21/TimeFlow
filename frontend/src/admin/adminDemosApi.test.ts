import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

// Same approach as adminAuditLogsApi.test.ts: minimal localStorage / window stand-ins installed BEFORE the dynamic
// import, so the real adminApi client code runs unchanged under plain Node.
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

const { adminApi, adminAuthStorage, AdminDemoNotFoundError } = await import('./adminApi.js');
const { USER_MESSAGES } = await import('../lib/apiErrors.js');

/**
 * TIMEFLOW-FIX-30 Stage 8: the demo-management API client - which URL and method it uses, with which token, and how
 * it reports each failure. A normal user's token must never be sent, and a 401 must sign the administrator out.
 */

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
    return new Response(body === undefined ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
  };
}

const ID = '123e4567-e89b-12d3-a456-426614174000';
const LIST = {
  summary: { total: 1, active: 1, expiringSoon: 0, expired: 0 },
  sessions: [{ id: ID, createdAt: '2026-10-06T12:00:00Z', lastActivityAt: '2026-10-06T12:01:00Z', maxLifetimeExpiresAt: '2026-10-06T14:00:00Z', expiresAt: '2026-10-06T12:31:00Z', remainingSeconds: 1500, status: 'ACTIVE' }],
  truncated: false,
};

beforeEach(() => {
  store.clear();
  dispatched.length = 0;
  calls = [];
});

// ---- list ---------------------------------------------------------------------------------------

test('getDemoSessions GETs /api/admin/demos and returns the response unchanged', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, LIST);

  const result = await adminApi.getDemoSessions();

  assert.deepEqual(result, LIST);
  assert.equal(calls.length, 1);
  assert.ok(calls[0].url.endsWith('/api/admin/demos'), calls[0].url);
  assert.equal(calls[0].method, 'GET');
});

// ---- terminate ----------------------------------------------------------------------------------

test('terminateDemoSession POSTs to /api/admin/demos/{id}/terminate', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, { id: ID, terminated: true });

  const result = await adminApi.terminateDemoSession(ID);

  assert.deepEqual(result, { id: ID, terminated: true });
  assert.ok(calls[0].url.endsWith(`/api/admin/demos/${ID}/terminate`), calls[0].url);
  assert.equal(calls[0].method, 'POST');
});

test('the session id is URL-encoded so it cannot change the path', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, { id: 'x', terminated: true });

  await adminApi.terminateDemoSession('../users/abc?x=1#');

  const url = new URL(calls[0].url, 'http://localhost');
  assert.equal(url.pathname, '/api/admin/demos/..%2Fusers%2Fabc%3Fx%3D1%23/terminate');
  assert.equal(url.search, '');
});

test('a 404 from terminate becomes AdminDemoNotFoundError, which does not sign the admin out', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(404, { error: 'Not found' });

  await assert.rejects(adminApi.terminateDemoSession(ID), (e: Error) => {
    assert.ok(e instanceof AdminDemoNotFoundError);
    assert.equal(e.name, 'AdminDemoNotFoundError');
    assert.match(e.message, /no longer exists/);
    return true;
  });
  assert.equal(adminAuthStorage.getToken(), 'admin-token');
  assert.deepEqual(dispatched, []);
});

// ---- cleanup ------------------------------------------------------------------------------------

test('cleanupDemoSessions POSTs to /api/admin/demos/cleanup and returns how many were removed', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, { removed: 3 });

  const result = await adminApi.cleanupDemoSessions();

  assert.deepEqual(result, { removed: 3 });
  assert.ok(calls[0].url.endsWith('/api/admin/demos/cleanup'), calls[0].url);
  assert.equal(calls[0].method, 'POST');
});

// ---- authentication -----------------------------------------------------------------------------

test('every demo call authenticates with the ADMIN token', async () => {
  adminAuthStorage.setToken('admin-token');
  const sent: Array<string | undefined> = [];
  respond(200, LIST);
  await adminApi.getDemoSessions();
  sent.push(calls[0].headers['Authorization']);
  respond(200, { id: ID, terminated: true });
  await adminApi.terminateDemoSession(ID);
  sent.push(calls[0].headers['Authorization']);
  respond(200, { removed: 0 });
  await adminApi.cleanupDemoSessions();
  sent.push(calls[0].headers['Authorization']);
  assert.deepEqual(sent, ['Bearer admin-token', 'Bearer admin-token', 'Bearer admin-token']);
});

test('a normal user token is never sent', async () => {
  store.set('timeflow_token', 'normal-user-token');
  respond(200, LIST);

  await adminApi.getDemoSessions();

  assert.equal(calls[0].headers['Authorization'], undefined);
});

for (const [name, run] of [
  ['list', () => adminApi.getDemoSessions()],
  ['terminate', () => adminApi.terminateDemoSession(ID)],
  ['cleanup', () => adminApi.cleanupDemoSessions()],
] as const) {
  test(`an expired or invalid admin session (401) on ${name} clears the token and signs the admin out`, async () => {
    adminAuthStorage.setToken('stale-admin-token');
    respond(401, { error: 'Authentication required' });

    await assert.rejects(run(), { message: USER_MESSAGES.sessionExpired });

    assert.equal(adminAuthStorage.getToken(), null);
    assert.deepEqual(dispatched.map(d => d.type), ['timeflow_admin_unauthorized']);
  });
}

// ---- failures -----------------------------------------------------------------------------------

test('a server error (500) shows the friendly message, not a technical one', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(500, { error: 'Unexpected server error' });

  await assert.rejects(adminApi.cleanupDemoSessions(), { message: USER_MESSAGES.generic });
  assert.equal(adminAuthStorage.getToken(), 'admin-token');
});

test('a dropped connection shows the friendly network message', async () => {
  adminAuthStorage.setToken('admin-token');
  (globalThis as any).fetch = async () => {
    throw new TypeError('Failed to fetch');
  };

  await assert.rejects(adminApi.terminateDemoSession(ID), { message: USER_MESSAGES.network });
});
