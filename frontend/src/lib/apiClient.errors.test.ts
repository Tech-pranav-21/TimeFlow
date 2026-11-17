import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

// api.ts / adminApi.ts read localStorage and dispatch window events. Provide minimal stand-ins
// BEFORE importing them (dynamic import below) so the real client code runs under plain Node.
const store = new Map<string, string>();
(globalThis as any).localStorage = {
  getItem: (k: string) => (store.has(k) ? store.get(k)! : null),
  setItem: (k: string, v: string) => void store.set(k, v),
  removeItem: (k: string) => void store.delete(k),
};
const dispatched: Array<{ type: string; detail?: any }> = [];
(globalThis as any).window = {
  dispatchEvent: (e: any) => {
    dispatched.push({ type: e.type, detail: e.detail });
    return true;
  },
};

const { api, authStorage } = await import('../api.js');
const { adminApi, adminAuthStorage } = await import('../admin/adminApi.js');
const { USER_MESSAGES } = await import('./apiErrors.js');

function respond(status: number, body?: unknown, contentType = 'application/json'): void {
  (globalThis as any).fetch = async () =>
    new Response(body === undefined ? null : typeof body === 'string' ? body : JSON.stringify(body), {
      status,
      headers: { 'Content-Type': contentType },
    });
}

beforeEach(() => {
  store.clear();
  dispatched.length = 0;
});

// ---- Normal login -------------------------------------------------------------------------------

test('normal login: HTTP 429 shows the rate-limit message', async () => {
  respond(429, { error: 'Too many login attempts. Please try again later.' });
  await assert.rejects(api.login('a@b.c', 'pw'), { message: 'Too many login attempts. Please try again later.' });
});

test('normal login: HTTP 429 with a non-JSON body (proxy page) still shows the login rate-limit message', async () => {
  respond(429, '<html>Too Many Requests</html>', 'text/html');
  await assert.rejects(api.login('a@b.c', 'pw'), { message: USER_MESSAGES.loginRateLimited });
});

test('normal login: a rate-limit response is not treated as an expired session', async () => {
  authStorage.setToken('existing-token');
  respond(429, { error: 'Too many login attempts. Please try again later.' });
  await assert.rejects(api.login('a@b.c', 'pw'));
  assert.equal(authStorage.getToken(), 'existing-token');
  assert.equal(dispatched.length, 0);
});

test('normal login: wrong credentials show the generic message from the backend', async () => {
  respond(400, { error: 'Invalid email or password. Please check your details and try again.' });
  await assert.rejects(api.login('a@b.c', 'bad'), { message: USER_MESSAGES.invalidCredentials });
});

test('normal login: success stores the token (existing behaviour preserved)', async () => {
  respond(200, { user: { id: '1', email: 'a@b.c', username: 'a', createdAt: 'x', isDemo: false }, token: 'jwt-123' });
  const res = await api.login('a@b.c', 'pw');
  assert.equal(res.token, 'jwt-123');
  assert.equal(authStorage.getToken(), 'jwt-123');
});

test('normal login: a dropped connection shows the connection message', async () => {
  (globalThis as any).fetch = async () => { throw new TypeError('Failed to fetch'); };
  await assert.rejects(api.login('a@b.c', 'pw'), { message: USER_MESSAGES.network });
});

test('normal login: a server fault shows the generic message and no backend text', async () => {
  respond(500, { error: 'org.postgresql.util.PSQLException: connection refused' });
  await assert.rejects(api.login('a@b.c', 'pw'), (e: Error) => e.message === USER_MESSAGES.generic);
});

// ---- Signup ---------------------------------------------------------------------------------------

test('signup: HTTP 429 shows the signup rate-limit message', async () => {
  respond(429, { error: 'Too many signup attempts. Please try again later.' });
  await assert.rejects(api.signup('a@b.c', 'alex', 'password1'), { message: 'Too many signup attempts. Please try again later.' });
});

test('signup: HTTP 429 without a usable body falls back to the signup message', async () => {
  respond(429, '', 'text/plain');
  await assert.rejects(api.signup('a@b.c', 'alex', 'password1'), { message: USER_MESSAGES.signupRateLimited });
});

// ---- Demo -----------------------------------------------------------------------------------------

test('demo start: HTTP 429 shows the demo-unavailable message', async () => {
  respond(429, { error: 'Demo access is temporarily unavailable. Please try again later.' });
  await assert.rejects(api.startDemo(), { message: 'Demo access is temporarily unavailable. Please try again later.' });
});

test('demo start: HTTP 429 without a usable body falls back to the demo message', async () => {
  respond(429, '<html></html>', 'text/html');
  await assert.rejects(api.startDemo(), { message: USER_MESSAGES.demoRateLimited });
});

test('demo start: success stores the demo token (existing behaviour preserved)', async () => {
  respond(201, { user: { id: 'd', email: 'd@timeflow.demo', username: 'd', createdAt: 'x', isDemo: true }, token: 'demo-jwt' });
  const res = await api.startDemo();
  assert.equal(res.user.isDemo, true);
  assert.equal(authStorage.getToken(), 'demo-jwt');
});

// ---- Expired sessions -------------------------------------------------------------------------------

test('a 401 on a request that carried a token reports an expired session', async () => {
  authStorage.setToken('stale');
  respond(401, { error: 'Authentication required' });
  await assert.rejects(api.getMe(), { message: USER_MESSAGES.sessionExpired });
  assert.equal(authStorage.getToken(), null);
  assert.equal(dispatched.length, 1);
  assert.equal(dispatched[0].type, 'timeflow_unauthorized');
  assert.equal(dispatched[0].detail.message, USER_MESSAGES.sessionExpired);
});

test('a 401 with the demo-expiry body reports an expired demo session (both backend wordings)', async () => {
  for (const backendText of [
    'Your demo session has expired. Please start a new demo.',
    'Demo session expired. Start a new demo to continue exploring.',
  ]) {
    dispatched.length = 0;
    authStorage.setToken('demo-stale');
    respond(401, { error: backendText });
    await assert.rejects(api.getMe(), { message: USER_MESSAGES.demoExpired });
    assert.equal(dispatched[0].detail.message, USER_MESSAGES.demoExpired);
  }
});

test('session verification: a network failure does not clear a stored token', async () => {
  authStorage.setToken('stored-valid-token');
  (globalThis as any).fetch = async () => {
    throw new TypeError('Failed to fetch');
  };
  await assert.rejects(api.getMe(), { message: USER_MESSAGES.network });
  assert.equal(authStorage.getToken(), 'stored-valid-token');
  assert.equal(dispatched.length, 0);
});

test('session verification: a request timeout aborts safely and preserves the stored token', async () => {
  authStorage.setToken('stored-valid-token');
  (globalThis as any).fetch = async (_url: string, init?: RequestInit) => {
    return new Promise((_, reject) => {
      init?.signal?.addEventListener('abort', () => {
        reject(new DOMException('The operation was aborted', 'AbortError'));
      });
    });
  };
  await assert.rejects(api.getMe({ timeoutMs: 30 }), { message: USER_MESSAGES.network });
  assert.equal(authStorage.getToken(), 'stored-valid-token');
  assert.equal(dispatched.length, 0);
});

// ---- Admin login ------------------------------------------------------------------------------------

test('admin login: HTTP 429 shows the rate-limit message', async () => {
  respond(429, { error: 'Too many login attempts. Please try again later.' });
  await assert.rejects(adminApi.login('admin@x.y', 'pw'), { message: 'Too many login attempts. Please try again later.' });
});

test('admin login: HTTP 429 without a usable body falls back to the login rate-limit message', async () => {
  respond(429, '<html></html>', 'text/html');
  await assert.rejects(adminApi.login('admin@x.y', 'pw'), { message: USER_MESSAGES.loginRateLimited });
});

test('admin login: wrong credentials show the same generic message as normal login', async () => {
  respond(400, { error: 'Invalid email or password. Please check your details and try again.' });
  await assert.rejects(adminApi.login('admin@x.y', 'bad'), { message: USER_MESSAGES.invalidCredentials });
});

test('admin login: a dropped connection shows the connection message', async () => {
  (globalThis as any).fetch = async () => { throw new TypeError('NetworkError when attempting to fetch resource.'); };
  await assert.rejects(adminApi.login('admin@x.y', 'pw'), { message: USER_MESSAGES.network });
});

test('admin login: a rate-limit response does not clear an existing admin session or fire the admin-unauthorized event', async () => {
  adminAuthStorage.setToken('admin-existing');
  respond(429, { error: 'Too many login attempts. Please try again later.' });
  await assert.rejects(adminApi.login('admin@x.y', 'pw'));
  assert.equal(adminAuthStorage.getToken(), 'admin-existing');
  assert.equal(dispatched.length, 0);
});

test('admin login: success stores the admin token (existing behaviour preserved)', async () => {
  respond(200, { token: 'admin-jwt' });
  await adminApi.login('admin@x.y', 'pw');
  assert.equal(adminAuthStorage.getToken(), 'admin-jwt');
});
