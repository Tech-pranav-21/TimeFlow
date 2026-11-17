import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

// Mock localStorage and window before importing api.js in Node
const store = new Map<string, string>();
(globalThis as any).localStorage = {
  getItem: (k: string) => (store.has(k) ? store.get(k)! : null),
  setItem: (k: string, v: string) => void store.set(k, v),
  removeItem: (k: string) => void store.delete(k),
};
(globalThis as any).window = {
  dispatchEvent: () => true,
};

const { apiUrl } = await import('../api.js');

beforeEach(() => {
  delete process.env.VITE_API_BASE_URL;
  delete process.env.VITE_API_URL;
});

test('apiUrl returns relative path when base URL is not set (preserves dev proxy)', () => {
  assert.equal(apiUrl('/api/demo/start'), '/api/demo/start');
  assert.equal(apiUrl('/api/auth/login'), '/api/auth/login');
  assert.equal(apiUrl('/api/auth/signup'), '/api/auth/signup');
});

test('apiUrl uses VITE_API_BASE_URL when configured', () => {
  process.env.VITE_API_BASE_URL = 'https://timeflow-t0iw.onrender.com';
  assert.equal(apiUrl('/api/demo/start'), 'https://timeflow-t0iw.onrender.com/api/demo/start');
  assert.equal(apiUrl('/api/auth/login'), 'https://timeflow-t0iw.onrender.com/api/auth/login');
  assert.equal(apiUrl('/api/auth/signup'), 'https://timeflow-t0iw.onrender.com/api/auth/signup');
  assert.equal(apiUrl('/api/admin/auth/login'), 'https://timeflow-t0iw.onrender.com/api/admin/auth/login');
});

test('apiUrl trims trailing slash from VITE_API_BASE_URL', () => {
  process.env.VITE_API_BASE_URL = 'https://timeflow-t0iw.onrender.com/';
  assert.equal(apiUrl('/api/demo/start'), 'https://timeflow-t0iw.onrender.com/api/demo/start');
});

test('apiUrl prevents duplicate /api if VITE_API_BASE_URL already includes /api', () => {
  process.env.VITE_API_BASE_URL = 'https://timeflow-t0iw.onrender.com/api';
  assert.equal(apiUrl('/api/demo/start'), 'https://timeflow-t0iw.onrender.com/api/demo/start');

  process.env.VITE_API_BASE_URL = 'https://timeflow-t0iw.onrender.com/api/';
  assert.equal(apiUrl('/api/demo/start'), 'https://timeflow-t0iw.onrender.com/api/demo/start');
});

test('apiUrl falls back to VITE_API_URL if VITE_API_BASE_URL is not set', () => {
  process.env.VITE_API_URL = 'https://timeflow-t0iw.onrender.com';
  assert.equal(apiUrl('/api/demo/start'), 'https://timeflow-t0iw.onrender.com/api/demo/start');
});

test('apiUrl prioritizes VITE_API_BASE_URL over VITE_API_URL when both are set', () => {
  process.env.VITE_API_BASE_URL = 'https://primary-backend.onrender.com';
  process.env.VITE_API_URL = 'https://secondary-backend.onrender.com';
  assert.equal(apiUrl('/api/demo/start'), 'https://primary-backend.onrender.com/api/demo/start');
});
