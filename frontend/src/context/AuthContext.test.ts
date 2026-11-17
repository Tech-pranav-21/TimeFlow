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
const { authStorage } = await import('../api.js');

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
