import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToString } from 'react-dom/server';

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
  location: { pathname: '/admin' },
  history: { replaceState: () => {}, pushState: () => {} },
};

const { AdminAuthProvider, useAdminAuth } = await import('./AdminAuthContext.js');
const { adminAuthStorage } = await import('./adminApi.js');

function makeTestJwt(payload: Record<string, any>): string {
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const body = Buffer.from(JSON.stringify(payload)).toString('base64url');
  const signature = 'admin-signature';
  return `${header}.${body}.${signature}`;
}

beforeEach(() => {
  store.clear();
});

test('adminAuthStorage: manages token and admin identity independently from user auth', () => {
  assert.equal(adminAuthStorage.getToken(), null);
  assert.equal(adminAuthStorage.getAdmin(), null);

  adminAuthStorage.setToken('admin-jwt-xyz');
  adminAuthStorage.setAdmin({ email: 'admin@timeflow.test' });

  assert.equal(adminAuthStorage.getToken(), 'admin-jwt-xyz');
  assert.deepEqual(adminAuthStorage.getAdmin(), { email: 'admin@timeflow.test' });

  // Normal user token storage must not be affected
  assert.equal(store.has('timeflow_token'), false);

  adminAuthStorage.clear();
  assert.equal(adminAuthStorage.getToken(), null);
  assert.equal(adminAuthStorage.getAdmin(), null);
});

test('AdminAuthContext: when no token exists, loading is false and admin is null (instant login page)', () => {
  let capturedLoading: boolean | undefined;
  let capturedAdmin: any = undefined;

  function Consumer() {
    const auth = useAdminAuth();
    capturedLoading = auth.loading;
    capturedAdmin = auth.admin;
    return React.createElement('div', null, auth.loading ? 'loading' : 'login-ready');
  }

  const output = renderToString(
    React.createElement(AdminAuthProvider, null, React.createElement(Consumer))
  );

  assert.equal(capturedLoading, false);
  assert.equal(capturedAdmin, null);
  assert.match(output, /login-ready/);
});

test('AdminAuthContext: when valid token and cached admin exist, admin is restored immediately with loading false', () => {
  const validToken = makeTestJwt({ sub: 'admin-1', exp: Math.floor(Date.now() / 1000) + 3600 });
  adminAuthStorage.setToken(validToken);
  adminAuthStorage.setAdmin({ email: 'boss@timeflow.test' });

  let capturedLoading: boolean | undefined;
  let capturedAdmin: any = undefined;

  function Consumer() {
    const auth = useAdminAuth();
    capturedLoading = auth.loading;
    capturedAdmin = auth.admin;
    return React.createElement('div', null, auth.loading ? 'verifying' : `signed-in-${auth.admin?.email}`);
  }

  const output = renderToString(
    React.createElement(AdminAuthProvider, null, React.createElement(Consumer))
  );

  assert.equal(capturedLoading, false);
  assert.deepEqual(capturedAdmin, { email: 'boss@timeflow.test' });
  assert.match(output, /signed-in-boss@timeflow\.test/);
});

test('AdminAuthContext: when token is expired, storage is cleared immediately and loading is false', () => {
  const expiredToken = makeTestJwt({ sub: 'admin-1', exp: Math.floor(Date.now() / 1000) - 3600 });
  adminAuthStorage.setToken(expiredToken);
  adminAuthStorage.setAdmin({ email: 'expired-admin@timeflow.test' });

  let capturedLoading: boolean | undefined;
  let capturedAdmin: any = undefined;

  function Consumer() {
    const auth = useAdminAuth();
    capturedLoading = auth.loading;
    capturedAdmin = auth.admin;
    return React.createElement('div', null, auth.loading ? 'loading' : 'login-page');
  }

  const output = renderToString(
    React.createElement(AdminAuthProvider, null, React.createElement(Consumer))
  );

  assert.equal(capturedLoading, false);
  assert.equal(capturedAdmin, null);
  assert.equal(adminAuthStorage.getToken(), null);
  assert.equal(adminAuthStorage.getAdmin(), null);
  assert.match(output, /login-page/);
});
