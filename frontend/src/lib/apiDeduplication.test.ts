import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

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
const { USER_MESSAGES } = await import('./apiErrors.js');

beforeEach(() => {
  store.clear();
  dispatched.length = 0;
  authStorage.setToken('token-user-a');
});

test('deduplicates identical concurrent GET requests and clears after settling', async () => {
  let fetchCount = 0;
  let resolveFetch!: (value: Response) => void;

  (globalThis as any).fetch = () => {
    fetchCount += 1;
    return new Promise<Response>((resolve) => {
      resolveFetch = resolve;
    });
  };

  const p1 = api.getProfile();
  const p2 = api.getProfile();
  assert.equal(fetchCount, 1);

  resolveFetch(
    new Response(JSON.stringify({ id: 'p1', name: 'Alice' }), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    })
  );

  const [r1, r2] = await Promise.all([p1, p2]);
  assert.deepEqual(r1, { id: 'p1', name: 'Alice' });
  assert.deepEqual(r2, { id: 'p1', name: 'Alice' });

  // Subsequent GET after settlement issues a fresh request
  (globalThis as any).fetch = async () => {
    fetchCount += 1;
    return new Response(JSON.stringify({ id: 'p1', name: 'Alice 2' }), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    });
  };
  const r3 = await api.getProfile();
  assert.equal(fetchCount, 2);
  assert.deepEqual(r3, { id: 'p1', name: 'Alice 2' });
});

test('does not deduplicate GET requests with different query parameters or URLs', async () => {
  const urls: string[] = [];
  (globalThis as any).fetch = async (input: RequestInfo | URL) => {
    urls.push(String(input));
    return new Response(JSON.stringify({ currentDate: String(input) }), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    });
  };

  await Promise.all([
    api.getDashboard('2026-12-09'),
    api.getDashboard('2026-12-10'),
    api.getCategories(),
  ]);

  assert.equal(urls.length, 3);
  assert.ok(urls.some((u) => u.endsWith('/api/dashboard?date=2026-12-09')));
  assert.ok(urls.some((u) => u.endsWith('/api/dashboard?date=2026-12-10')));
  assert.ok(urls.some((u) => u.endsWith('/api/categories')));
});

test('never deduplicates POST, PUT, PATCH, or DELETE requests', async () => {
  let fetchCount = 0;
  (globalThis as any).fetch = async () => {
    fetchCount += 1;
    return new Response(JSON.stringify({ updatedCount: 0 }), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    });
  };

  await Promise.all([
    api.reconcileSchedule(),
    api.reconcileSchedule(),
    api.updateTaskStatus('t1', 'completed'),
    api.updateTaskStatus('t1', 'completed'),
    api.deleteTask('t1'),
    api.deleteTask('t1'),
  ]);

  assert.equal(fetchCount, 6);
});

test('isolates in-flight GET requests across account switches and ignores stale 401s', async () => {
  let fetchCount = 0;
  let resolveUserA!: (value: Response) => void;

  (globalThis as any).fetch = () => {
    fetchCount += 1;
    if (fetchCount === 1) {
      return new Promise<Response>((resolve) => {
        resolveUserA = resolve;
      });
    }
    return Promise.resolve(
      new Response(JSON.stringify({ id: 'profile-b' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    );
  };

  const reqA = api.getProfile();
  assert.equal(fetchCount, 1);

  // Switch account while User A's request is still in flight
  authStorage.setToken('token-user-b');
  const resB = await api.getProfile();
  assert.equal(fetchCount, 2);
  assert.deepEqual(resB, { id: 'profile-b' });

  // User A's stale request returns 401; must NOT clear User B's token or dispatch logout
  resolveUserA(
    new Response(JSON.stringify({ error: 'Unauthorized' }), {
      status: 401,
      headers: { 'Content-Type': 'application/json' },
    })
  );

  await assert.rejects(reqA, { message: USER_MESSAGES.sessionExpired });
  assert.equal(authStorage.getToken(), 'token-user-b');
  assert.equal(dispatched.length, 0);
});

test('propagates 401 error to all concurrent deduplicated callers and fires unauthorized once', async () => {
  let fetchCount = 0;
  let resolveFetch!: (value: Response) => void;

  (globalThis as any).fetch = () => {
    fetchCount += 1;
    return new Promise<Response>((resolve) => {
      resolveFetch = resolve;
    });
  };

  const p1 = api.getCategories();
  const p2 = api.getCategories();
  assert.equal(fetchCount, 1);

  resolveFetch(
    new Response(JSON.stringify({ error: 'Expired' }), {
      status: 401,
      headers: { 'Content-Type': 'application/json' },
    })
  );

  await assert.rejects(p1, { message: USER_MESSAGES.sessionExpired });
  await assert.rejects(p2, { message: USER_MESSAGES.sessionExpired });
  assert.equal(authStorage.getToken(), null);
  assert.equal(dispatched.length, 1);
  assert.equal(dispatched[0].type, 'timeflow_unauthorized');
});
