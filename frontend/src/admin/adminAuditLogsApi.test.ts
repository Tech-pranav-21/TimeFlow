import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

// Same approach as adminUserActivityApi.test.ts: minimal localStorage / window stand-ins installed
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

/**
 * TIMEFLOW-FIX-30 Stage 7: the audit-log API client - which URL it calls, with which token, and how it
 * reports failure. The page never filters or pages records itself, so what matters here is that the filters
 * and the page really are passed to the backend.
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
    return new Response(body === undefined ? null : JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    });
  };
}

const PAGE = {
  items: [
    {
      id: '00000000-0000-0000-0000-000000000001',
      timestamp: '2026-10-02T19:42:11.123456Z',
      action: 'USER_BANNED',
      result: 'SUCCESS',
      admin: 'admin@example.com',
      targetUserId: '123e4567-e89b-12d3-a456-426614174000',
      targetUser: 'user@example.com',
      details: 'Temporary ban: 7 days',
    },
  ],
  page: 0,
  size: 25,
  totalItems: 1,
  totalPages: 1,
};

beforeEach(() => {
  store.clear();
  dispatched.length = 0;
  calls = [];
});

test('getAuditLogs with no query GETs /api/admin/audit-logs and returns the response unchanged', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, PAGE);

  const result = await adminApi.getAuditLogs();

  assert.deepEqual(result, PAGE);
  assert.equal(calls.length, 1);
  assert.ok(calls[0].url.endsWith('/api/admin/audit-logs'), calls[0].url);
  assert.equal(calls[0].method, 'GET');
});

test('the filters and the page are passed to the backend as query parameters', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, PAGE);

  await adminApi.getAuditLogs({ page: 2, size: 25, action: 'USER_DELETED', result: 'FAILURE', target: 'bob@example.com' });

  assert.ok(
    calls[0].url.endsWith('/api/admin/audit-logs?page=2&size=25&action=USER_DELETED&result=FAILURE&target=bob%40example.com'),
    calls[0].url
  );
});

test('a hostile search cannot add a parameter or leave the endpoint', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, PAGE);

  await adminApi.getAuditLogs({ page: 0, target: '../users?x=1&size=100000#' });

  const url = new URL(calls[0].url, 'http://localhost');
  assert.equal(url.pathname, '/api/admin/audit-logs');
  assert.equal(url.searchParams.get('target'), '../users?x=1&size=100000#');
  assert.equal(url.searchParams.get('size'), null);
});

test('one call is exactly one request - it never fetches several pages or the whole log', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, PAGE);

  await adminApi.getAuditLogs({ page: 4, size: 25 });

  assert.equal(calls.length, 1);
});

test('getAuditLogs authenticates with the ADMIN token', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, PAGE);

  await adminApi.getAuditLogs();

  assert.equal(calls[0].headers['Authorization'], 'Bearer admin-token');
});

test('getAuditLogs never sends a normal user token', async () => {
  store.set('timeflow_token', 'normal-user-token');
  respond(200, PAGE);

  await adminApi.getAuditLogs();

  assert.equal(calls[0].headers['Authorization'], undefined);
});

test('an expired or invalid admin session (401) clears the token and signs the admin out', async () => {
  adminAuthStorage.setToken('stale-admin-token');
  respond(401, { error: 'Authentication required' });

  await assert.rejects(adminApi.getAuditLogs(), { message: USER_MESSAGES.sessionExpired });

  assert.equal(adminAuthStorage.getToken(), null);
  assert.deepEqual(dispatched.map(d => d.type), ['timeflow_admin_unauthorized']);
});

test('a server error (500) shows the friendly message, not a technical one', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(500, { error: 'Unexpected server error' });

  await assert.rejects(adminApi.getAuditLogs(), { message: USER_MESSAGES.generic });
  assert.equal(adminAuthStorage.getToken(), 'admin-token');
});

test('a bad-request response (400) shows the backend message', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(400, { error: 'size must be between 1 and 100' });

  await assert.rejects(adminApi.getAuditLogs({ size: 1000 }), { message: 'size must be between 1 and 100' });
});

test('a dropped connection shows the friendly network message', async () => {
  adminAuthStorage.setToken('admin-token');
  (globalThis as any).fetch = async () => {
    throw new TypeError('Failed to fetch');
  };

  await assert.rejects(adminApi.getAuditLogs(), { message: USER_MESSAGES.network });
});
