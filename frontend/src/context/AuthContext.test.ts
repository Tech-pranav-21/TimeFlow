import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToString } from 'react-dom/server';

// Setup minimal DOM globals for node environment
const store = new Map<string, string>();
(globalThis as any).localStorage = {
  getItem: (k: string) => (store.has(k) ? store.get(k)! : null),
  setItem: (k: string, v: string) => void store.set(k, v),
  removeItem: (k: string) => void store.delete(k),
};
(globalThis as any).window = {
  addEventListener: () => {},
  removeEventListener: () => {},
  dispatchEvent: () => true,
};

const { AuthProvider, useAuth } = await import('./AuthContext.js');
const { authStorage, isJwtExpired, parseJwtPayload } = await import('../api.js');

function makeTestJwt(payload: Record<string, any>): string {
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const body = Buffer.from(JSON.stringify(payload)).toString('base64url');
  const signature = 'test-signature';
  return `${header}.${body}.${signature}`;
}

beforeEach(() => {
  store.clear();
});

test('AuthContext: when no token exists, loading starts as false and user is null (immediate login page)', () => {
  let capturedLoading: boolean | undefined;
  let capturedUser: any = undefined;

  function Consumer() {
    const auth = useAuth();
    capturedLoading = auth.loading;
    capturedUser = auth.user;
    return React.createElement('div', null, auth.loading ? 'loading' : 'ready');
  }

  const output = renderToString(
    React.createElement(AuthProvider, null, React.createElement(Consumer))
  );

  assert.equal(capturedLoading, false);
  assert.equal(capturedUser, null);
  assert.match(output, /ready/);
});

test('AuthContext: when a token exists, loading starts as true for session verification', () => {
  authStorage.setToken('saved-session-token');
  let capturedLoading: boolean | undefined;

  function Consumer() {
    const auth = useAuth();
    capturedLoading = auth.loading;
    return React.createElement('div', null, auth.loading ? 'verifying' : 'ready');
  }

  const output = renderToString(
    React.createElement(AuthProvider, null, React.createElement(Consumer))
  );

  assert.equal(capturedLoading, true);
  assert.match(output, /verifying/);
});

test('AuthContext: when a valid token and cached user exist, user is restored immediately with loading false', () => {
  const validToken = makeTestJwt({ sub: 'u1', exp: Math.floor(Date.now() / 1000) + 3600 });
  const cachedUser = { id: 'u1', email: 'test@example.com', username: 'tester', createdAt: '2026-01-01T00:00:00Z', isDemo: false };
  authStorage.setToken(validToken);
  authStorage.setUser(cachedUser);

  let capturedLoading: boolean | undefined;
  let capturedUser: any = undefined;

  function Consumer() {
    const auth = useAuth();
    capturedLoading = auth.loading;
    capturedUser = auth.user;
    return React.createElement('div', null, auth.loading ? 'verifying' : `welcome-${auth.user?.username}`);
  }

  const output = renderToString(
    React.createElement(AuthProvider, null, React.createElement(Consumer))
  );

  assert.equal(capturedLoading, false);
  assert.deepEqual(capturedUser, cachedUser);
  assert.match(output, /welcome-tester/);
});

test('AuthContext: when token is expired, it is cleared immediately and sessionExpiredMessage is set', () => {
  const expiredToken = makeTestJwt({ sub: 'u1', exp: Math.floor(Date.now() / 1000) - 3600 });
  authStorage.setToken(expiredToken);
  authStorage.setUser({ id: 'u1', email: 'old@example.com', username: 'old', createdAt: '2026-01-01T00:00:00Z' });

  let capturedLoading: boolean | undefined;
  let capturedUser: any = undefined;
  let capturedMessage: string | null = null;

  function Consumer() {
    const auth = useAuth();
    capturedLoading = auth.loading;
    capturedUser = auth.user;
    capturedMessage = auth.sessionExpiredMessage;
    return React.createElement('div', null, auth.loading ? 'verifying' : 'ready');
  }

  const output = renderToString(
    React.createElement(AuthProvider, null, React.createElement(Consumer))
  );

  assert.equal(capturedLoading, false);
  assert.equal(capturedUser, null);
  assert.equal(capturedMessage, 'Your session has expired. Please sign in again.');
  assert.equal(authStorage.getToken(), null);
  assert.equal(authStorage.getUser(), null);
  assert.match(output, /ready/);
});

test('AuthContext: when demo session is expired, it is cleared immediately and demoExpiredMessage is set', () => {
  const validToken = makeTestJwt({ sub: 'demo1', exp: Math.floor(Date.now() / 1000) + 3600 });
  const expiredDemoUser = {
    id: 'demo1',
    email: 'demo@timeflow.demo',
    username: 'Demo User',
    createdAt: '2026-01-01T00:00:00Z',
    isDemo: true,
    demoExpiresAt: new Date(Date.now() - 60000).toISOString(),
  };
  authStorage.setToken(validToken);
  authStorage.setUser(expiredDemoUser);

  let capturedLoading: boolean | undefined;
  let capturedUser: any = undefined;
  let capturedMessage: string | null = null;

  function Consumer() {
    const auth = useAuth();
    capturedLoading = auth.loading;
    capturedUser = auth.user;
    capturedMessage = auth.demoExpiredMessage;
    return React.createElement('div', null, auth.loading ? 'verifying' : 'ready');
  }

  const output = renderToString(
    React.createElement(AuthProvider, null, React.createElement(Consumer))
  );

  assert.equal(capturedLoading, false);
  assert.equal(capturedUser, null);
  assert.equal(capturedMessage, 'Your demo session has expired. Please start a new demo.');
  assert.equal(authStorage.getToken(), null);
  assert.equal(authStorage.getUser(), null);
  assert.match(output, /ready/);
});

test('JWT helpers: parseJwtPayload and isJwtExpired correctly identify valid and expired tokens', () => {
  const futureSec = Math.floor(Date.now() / 1000) + 7200;
  const pastSec = Math.floor(Date.now() / 1000) - 7200;

  const validJwt = makeTestJwt({ sub: 'user-abc', exp: futureSec });
  const expiredJwt = makeTestJwt({ sub: 'user-xyz', exp: pastSec });

  assert.equal(isJwtExpired(validJwt), false);
  assert.equal(isJwtExpired(expiredJwt), true);
  assert.equal(isJwtExpired(null), true);
  assert.equal(isJwtExpired(''), true);
  // Opaque / non-JWT tokens (like tests use) return false so client doesn't prematurely drop them
  assert.equal(isJwtExpired('mock-token'), false);

  const payload = parseJwtPayload(validJwt);
  assert.equal(payload?.sub, 'user-abc');
  assert.equal(payload?.exp, futureSec);
});
