import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

// Same approach as adminSystemHealthApi.test.ts: minimal localStorage / window stand-ins installed BEFORE the dynamic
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

const { adminApi, adminAuthStorage } = await import('./adminApi.js');
const { AdminSettingsValidationError } = await import('./adminSettings.js');
const { USER_MESSAGES } = await import('../lib/apiErrors.js');

/**
 * TIMEFLOW-FIX-30 Stage 10: the Admin Settings API client - which URL and method it uses, with which token and body, and how
 * it reports each outcome. The admin token (never a normal user's) is what is sent; a 401 signs the administrator out like
 * every other admin call; a 400 keeps the backend's per-setting messages; a server fault is never shown as the backend's text.
 */

interface Captured {
  url: string;
  method: string;
  headers: Record<string, string>;
  body: string | undefined;
}
let calls: Captured[] = [];

function respond(status: number, body?: unknown, raw?: string): void {
  calls = [];
  (globalThis as any).fetch = async (url: string, init: RequestInit = {}) => {
    calls.push({
      url: String(url),
      method: init.method ?? 'GET',
      headers: (init.headers ?? {}) as Record<string, string>,
      body: typeof init.body === 'string' ? init.body : undefined,
    });
    return new Response(raw ?? (body === undefined ? null : JSON.stringify(body)), { status, headers: { 'Content-Type': 'application/json' } });
  };
}

function networkDown(): void {
  calls = [];
  (globalThis as any).fetch = async () => {
    throw new TypeError('fetch failed');
  };
}

const SETTINGS = {
  settings: { demoEnabled: true, demoMaxLifetimeMinutes: 120, demoInactivityTimeoutMinutes: 30 },
  limits: {
    demoMaxLifetimeMinutes: { min: 15, max: 480, defaultValue: 120 },
    demoInactivityTimeoutMinutes: { min: 5, max: 120, defaultValue: 30 },
    demoEnabledDefault: true,
  },
  updatedAt: null,
  readOnly: { demoCleanupIntervalMinutes: 5, demoExpiringSoonThresholdMinutes: 10, demoStartMaxPerWindow: 10, demoStartWindowMinutes: 60 },
};

beforeEach(() => {
  store.clear();
  dispatched.length = 0;
  calls = [];
});

// ---- GET ---------------------------------------------------------------------------------------

test('getSettings GETs /api/admin/settings and returns the body unchanged', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, SETTINGS);

  const result = await adminApi.getSettings();

  assert.deepEqual(result, SETTINGS);
  assert.equal(calls.length, 1, 'exactly one request');
  assert.ok(calls[0].url.endsWith('/api/admin/settings'), calls[0].url);
  assert.equal(calls[0].method, 'GET');
  assert.equal(calls[0].body, undefined);
});

test('getSettings sends the ADMIN token and never the normal user token', async () => {
  adminAuthStorage.setToken('admin-token');
  store.set('timeflow_token', 'a-normal-users-token');
  respond(200, SETTINGS);

  await adminApi.getSettings();

  assert.equal(calls[0].headers['Authorization'], 'Bearer admin-token');
  assert.ok(!JSON.stringify(calls[0].headers).includes('a-normal-users-token'));
});

test('getSettings: a 401 clears the admin session, announces it, and reports the expired session', async () => {
  adminAuthStorage.setToken('expired-admin-token');
  respond(401, { error: 'Authentication required' });

  await assert.rejects(adminApi.getSettings(), (e: Error) => e.message === USER_MESSAGES.sessionExpired);

  assert.equal(adminAuthStorage.getToken(), null);
  assert.deepEqual(dispatched, [{ type: 'timeflow_admin_unauthorized' }]);
});

test('getSettings: a 401 with no stored token is a plain "Unauthorized" and still announces the sign-out', async () => {
  respond(401, { error: 'Authentication required' });

  await assert.rejects(adminApi.getSettings(), (e: Error) => e.message === 'Unauthorized');

  assert.deepEqual(dispatched, [{ type: 'timeflow_admin_unauthorized' }]);
});

test('getSettings: a server fault is the generic message, never the backend text, and does not sign out', async () => {
  adminAuthStorage.setToken('admin-token');
  for (const status of [500, 502, 503]) {
    respond(status, { error: 'org.postgresql.util.PSQLException: relation "admin_settings" does not exist' });
    await assert.rejects(adminApi.getSettings(), (e: Error) => e.message === USER_MESSAGES.generic, String(status));
  }
  assert.equal(adminAuthStorage.getToken(), 'admin-token');
  assert.equal(dispatched.length, 0);
});

test('getSettings: a dropped connection is the friendly network message, not a TypeError', async () => {
  adminAuthStorage.setToken('admin-token');
  networkDown();

  await assert.rejects(adminApi.getSettings(), (e: Error) => e.message === USER_MESSAGES.network);
  assert.equal(dispatched.length, 0);
});

test('getSettings: a 200 whose body is not JSON is the generic message, not a SyntaxError', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, undefined, '<html>OK</html>');

  await assert.rejects(adminApi.getSettings(), (e: Error) => e.message === USER_MESSAGES.generic);
});

// ---- PATCH --------------------------------------------------------------------------------------

test('updateSettings PATCHes /api/admin/settings with exactly the partial update as JSON, and returns the saved settings', async () => {
  adminAuthStorage.setToken('admin-token');
  const saved = { ...SETTINGS, settings: { ...SETTINGS.settings, demoMaxLifetimeMinutes: 90 }, updatedAt: '2026-10-16T11:00:00Z' };
  respond(200, saved);

  const result = await adminApi.updateSettings({ demoMaxLifetimeMinutes: 90 });

  assert.deepEqual(result, saved);
  assert.equal(calls.length, 1);
  assert.ok(calls[0].url.endsWith('/api/admin/settings'), calls[0].url);
  assert.equal(calls[0].method, 'PATCH');
  assert.equal(calls[0].headers['Content-Type'], 'application/json');
  assert.deepEqual(JSON.parse(calls[0].body ?? 'null'), { demoMaxLifetimeMinutes: 90 });
});

test('updateSettings keeps value types: a boolean stays a boolean and minutes stay numbers', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, SETTINGS);

  await adminApi.updateSettings({ demoEnabled: false, demoMaxLifetimeMinutes: 60, demoInactivityTimeoutMinutes: 15 });

  const sent = JSON.parse(calls[0].body ?? 'null');
  assert.strictEqual(sent.demoEnabled, false);
  assert.strictEqual(sent.demoMaxLifetimeMinutes, 60);
  assert.strictEqual(sent.demoInactivityTimeoutMinutes, 15);
});

test('updateSettings sends the ADMIN token and never the normal user token', async () => {
  adminAuthStorage.setToken('admin-token');
  store.set('timeflow_token', 'a-normal-users-token');
  respond(200, SETTINGS);

  await adminApi.updateSettings({ demoEnabled: false });

  assert.equal(calls[0].headers['Authorization'], 'Bearer admin-token');
  assert.ok(!JSON.stringify(calls[0].headers).includes('a-normal-users-token'));
});

test('updateSettings: a 400 rejects with the validation error carrying the backend\'s message and per-setting messages', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(400, {
    error: 'Some settings are not valid',
    fields: { demoMaxLifetimeMinutes: 'Maximum session lifetime must be a whole number of minutes between 15 and 480' },
  });

  await assert.rejects(adminApi.updateSettings({ demoMaxLifetimeMinutes: 9999 }), (e: any) => {
    assert.ok(e instanceof AdminSettingsValidationError);
    assert.equal(e.message, 'Some settings are not valid');
    assert.deepEqual(e.fieldErrors, { demoMaxLifetimeMinutes: 'Maximum session lifetime must be a whole number of minutes between 15 and 480' });
    return true;
  });
  assert.equal(adminAuthStorage.getToken(), 'admin-token', 'a refused value does not sign the administrator out');
  assert.equal(dispatched.length, 0);
});

test('updateSettings: a 400 with an unreadable body is still a usable validation error', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(400, undefined, '<html>Bad request</html>');

  await assert.rejects(adminApi.updateSettings({ demoEnabled: false }), (e: any) => e instanceof AdminSettingsValidationError && e.message.length > 0);
});

test('updateSettings: a 401 clears the admin session, announces it, and reports the expired session', async () => {
  adminAuthStorage.setToken('expired-admin-token');
  respond(401, { error: 'Authentication required' });

  await assert.rejects(adminApi.updateSettings({ demoEnabled: false }), (e: Error) => e.message === USER_MESSAGES.sessionExpired);

  assert.equal(adminAuthStorage.getToken(), null);
  assert.deepEqual(dispatched, [{ type: 'timeflow_admin_unauthorized' }]);
});

test('updateSettings: a server fault is the generic message, never the backend text', async () => {
  adminAuthStorage.setToken('admin-token');
  for (const status of [500, 503]) {
    respond(status, { error: 'could not execute statement; SQL [n/a]; constraint [chk_admin_settings_max_lifetime]' });
    await assert.rejects(adminApi.updateSettings({ demoEnabled: false }), (e: Error) => e.message === USER_MESSAGES.generic, String(status));
  }
  assert.equal(adminAuthStorage.getToken(), 'admin-token');
});

test('updateSettings: a dropped connection is the friendly network message', async () => {
  adminAuthStorage.setToken('admin-token');
  networkDown();

  await assert.rejects(adminApi.updateSettings({ demoEnabled: false }), (e: Error) => e.message === USER_MESSAGES.network);
});

test('updateSettings does not touch other endpoints and the 400 hook does not leak into other calls', async () => {
  adminAuthStorage.setToken('admin-token');
  // A 400 from another admin endpoint is still the ordinary error (not a settings validation error).
  respond(400, { error: 'Minutes must be positive' });
  await assert.rejects(adminApi.banUser('u1', -1), (e: any) => !(e instanceof AdminSettingsValidationError));
});

test('each call is its own request - nothing is cached or shared between calls', async () => {
  adminAuthStorage.setToken('admin-token');
  respond(200, SETTINGS);

  await adminApi.getSettings();
  await adminApi.getSettings();

  assert.equal(calls.length, 2);
});
