import { test } from 'node:test';
import assert from 'node:assert/strict';
import type { AdminSystemHealth } from './adminApi.js';
import {
  HEADLINE,
  INITIAL_SYSTEM_HEALTH_VIEW,
  LOAD_ERROR_FALLBACK,
  STATUS_LABEL,
  UNEXPECTED_RESPONSE,
  createSystemHealthController,
  displayStatus,
  formatResponseTime,
  formatUptime,
  isHealthResponse,
  lastRefreshText,
  lastSuccessfulRefresh,
  summarizeSystemHealth,
  worstStatus,
  type SystemHealthView,
} from './adminSystemHealth.js';

/**
 * TIMEFLOW-FIX-30 Stage 9: the System Health page's logic - how a backend response becomes what the administrator reads,
 * and the controller that guarantees one request at a time. The overriding rule under test: nothing is shown as healthy
 * unless the backend positively said so.
 */

const healthy = (over: Partial<AdminSystemHealth> = {}): AdminSystemHealth => ({
  status: 'UP',
  checkedAt: '2026-10-16T10:00:00Z',
  version: '1.0.0',
  uptimeSeconds: 3600,
  backend: { status: 'UP' },
  database: { status: 'UP', responseTimeMs: 4 },
  ...over,
});

// ---- statuses -----------------------------------------------------------------------------------

test('the backend vocabulary maps to the page vocabulary, and anything else is unknown', () => {
  assert.equal(displayStatus('UP'), 'healthy');
  assert.equal(displayStatus('DEGRADED'), 'degraded');
  assert.equal(displayStatus('DOWN'), 'unhealthy');
  for (const odd of ['up', 'OK', 'HEALTHY', '', 'MAINTENANCE', null, undefined, 1, true, {}, []]) {
    assert.equal(displayStatus(odd), 'unknown', `${String(odd)} must not read as healthy`);
  }
});

test('every status has its own word - status never relies on colour alone', () => {
  assert.deepEqual(STATUS_LABEL, { healthy: 'Healthy', degraded: 'Degraded', unhealthy: 'Unhealthy', unknown: 'Unknown' });
  assert.equal(new Set(Object.values(STATUS_LABEL)).size, 4);
});

test('the worst status wins: unhealthy, then unknown, then degraded, then healthy', () => {
  assert.equal(worstStatus('healthy', 'healthy'), 'healthy');
  assert.equal(worstStatus('healthy', 'degraded'), 'degraded');
  assert.equal(worstStatus('degraded', 'unknown'), 'unknown');
  assert.equal(worstStatus('unknown', 'unhealthy'), 'unhealthy');
  assert.equal(worstStatus('unhealthy', 'healthy', 'degraded'), 'unhealthy');
  assert.equal(worstStatus(), 'healthy', 'vacuous: callers always pass the parts');
});

// ---- the summary --------------------------------------------------------------------------------

test('a fully healthy response reads healthy, with both components, the response time, version and uptime', () => {
  const s = summarizeSystemHealth(healthy());

  assert.equal(s.overall, 'healthy');
  assert.equal(s.label, 'Healthy');
  assert.equal(s.headline, HEADLINE.healthy);
  assert.deepEqual(s.components.map(c => [c.key, c.title, c.status, c.label]), [
    ['backend', 'Backend', 'healthy', 'Healthy'],
    ['database', 'Database connectivity', 'healthy', 'Healthy'],
  ]);
  assert.equal(s.components[1].responseTime, '4 ms');
  assert.match(s.components[1].detail, /passed in 4 ms/);
  assert.equal(s.version, '1.0.0');
  assert.equal(s.uptime, '1 h 00 min');
  assert.match(s.checkedAt ?? '', /2026/);
});

test('a slow database reads degraded and says it is reachable but slow', () => {
  const s = summarizeSystemHealth(healthy({ status: 'DEGRADED', database: { status: 'DEGRADED', reason: 'SLOW_RESPONSE', responseTimeMs: 1800 } }));

  assert.equal(s.overall, 'degraded');
  assert.equal(s.components[1].status, 'degraded');
  assert.match(s.components[1].detail, /reachable, but the connection check took 1800 ms/);
  assert.equal(s.components[0].status, 'healthy');
});

test('a database that timed out reads unhealthy, with its own sentence and no response time', () => {
  const s = summarizeSystemHealth(healthy({ status: 'DOWN', database: { status: 'DOWN', reason: 'TIMEOUT' } }));

  assert.equal(s.overall, 'unhealthy');
  assert.equal(s.components[1].status, 'unhealthy');
  assert.equal(s.components[1].detail, 'The database did not respond in time.');
  assert.equal(s.components[1].responseTime, null);
  assert.equal(s.components[0].status, 'healthy', 'the backend did answer');
});

test('a failed connection check reads unhealthy with its own sentence; an unrecognised reason still reads unhealthy', () => {
  assert.equal(
    summarizeSystemHealth(healthy({ status: 'DOWN', database: { status: 'DOWN', reason: 'CHECK_FAILED' } })).components[1].detail,
    'The database connection check failed.'
  );
  const odd = summarizeSystemHealth(healthy({ status: 'DOWN', database: { status: 'DOWN', reason: 'SOMETHING_NEW' } }));
  assert.equal(odd.components[1].status, 'unhealthy');
  assert.equal(odd.components[1].detail, 'The database connection check did not succeed.');
  assert.ok(!odd.components[1].detail.includes('SOMETHING_NEW'), 'a server-supplied code is never echoed');
});

test('the overall status is never better than the backend says OR than any component says', () => {
  // Server summary says UP but the database says DOWN: the page believes the worse.
  assert.equal(summarizeSystemHealth(healthy({ status: 'UP', database: { status: 'DOWN', reason: 'TIMEOUT' } })).overall, 'unhealthy');
  // Server summary says DOWN though both components say UP: still not healthy.
  assert.equal(summarizeSystemHealth(healthy({ status: 'DOWN' })).overall, 'unhealthy');
  // A degraded component under an UP summary.
  assert.equal(summarizeSystemHealth(healthy({ status: 'UP', backend: { status: 'DEGRADED' } })).overall, 'degraded');
});

test('a status the page does not recognise is unknown - never healthy', () => {
  const s = summarizeSystemHealth(healthy({ status: 'UP', database: { status: 'MAINTENANCE' } }));
  assert.equal(s.overall, 'unknown');
  assert.equal(s.components[1].status, 'unknown');
  assert.equal(s.components[1].label, 'Unknown');
  assert.equal(s.components[1].detail, 'The database status could not be determined.');
  assert.equal(s.headline, HEADLINE.unknown);
});

test('a missing component is unknown, not healthy - the page does not assume', () => {
  const noDatabase = summarizeSystemHealth({ status: 'UP', backend: { status: 'UP' } });
  assert.equal(noDatabase.overall, 'unknown');
  assert.equal(noDatabase.components[1].status, 'unknown');

  const none = summarizeSystemHealth({ status: 'UP' });
  assert.equal(none.overall, 'unknown');
  assert.deepEqual(none.components.map(c => c.status), ['unknown', 'unknown']);
});

test('the summary is total: nonsense input yields unknown, never a throw or a healthy claim', () => {
  for (const nonsense of [null, undefined, {}, [], 'UP', 42, { status: 7, backend: 'UP', database: 5 }] as any[]) {
    const s = summarizeSystemHealth(nonsense);
    assert.equal(s.overall, 'unknown', JSON.stringify(nonsense));
    assert.equal(s.version, null);
    assert.equal(s.uptime, null);
    assert.equal(s.checkedAt, null);
  }
});

test('missing version, uptime and check time are null (shown as "Not available"), never invented', () => {
  const s = summarizeSystemHealth(healthy({ version: undefined, uptimeSeconds: undefined, checkedAt: undefined }));
  assert.equal(s.version, null);
  assert.equal(s.uptime, null);
  assert.equal(s.checkedAt, null);
  assert.equal(summarizeSystemHealth(healthy({ version: '   ' })).version, null);
  assert.equal(summarizeSystemHealth(healthy({ version: ' 2.0.1 ' })).version, '2.0.1');
});

// ---- figures ------------------------------------------------------------------------------------

test('uptime is written in the two largest sensible units', () => {
  assert.equal(formatUptime(0), '0 s');
  assert.equal(formatUptime(45), '45 s');
  assert.equal(formatUptime(750), '12 min 30 s');
  assert.equal(formatUptime(7500), '2 h 05 min');
  assert.equal(formatUptime(3 * 86400 + 4 * 3600 + 59), '3 d 4 h');
  assert.equal(formatUptime(59.9), '59 s');
});

test('an unusable uptime or response time is null, not NaN or a negative', () => {
  for (const bad of [undefined, null, NaN, Infinity, -1, '12', {}]) {
    assert.equal(formatUptime(bad), null, String(bad));
    assert.equal(formatResponseTime(bad), null, String(bad));
  }
  assert.equal(formatResponseTime(0), '0 ms');
  assert.equal(formatResponseTime(12.6), '13 ms');
});

test('isHealthResponse accepts an object with a string status and nothing else', () => {
  assert.ok(isHealthResponse({ status: 'UP' }));
  for (const bad of [null, undefined, {}, [], 'UP', 1, { status: 1 }, { state: 'UP' }]) assert.ok(!isHealthResponse(bad), JSON.stringify(bad));
});

// ---- last successful refresh --------------------------------------------------------------------

const T1 = Date.UTC(2026, 9, 16, 10, 0, 0);

test('the last successful refresh is remembered through loading and error states', () => {
  assert.equal(lastSuccessfulRefresh({ status: 'ready', data: healthy(), loadedAt: T1 }), T1);
  assert.equal(lastSuccessfulRefresh({ status: 'loading', previousSuccessAt: T1 }), T1);
  assert.equal(lastSuccessfulRefresh({ status: 'error', message: 'x', lastSuccessAt: T1 }), T1);
  assert.equal(lastSuccessfulRefresh(INITIAL_SYSTEM_HEALTH_VIEW), null);
});

test('the refresh line says "No successful refresh yet" until one has succeeded, and never invents a time', () => {
  assert.equal(lastRefreshText(INITIAL_SYSTEM_HEALTH_VIEW), 'No successful refresh yet');
  assert.equal(lastRefreshText({ status: 'error', message: 'x', lastSuccessAt: null }), 'No successful refresh yet');
  assert.match(lastRefreshText({ status: 'ready', data: healthy(), loadedAt: T1 }), /^Last successful refresh: .*\d{2}[:.]\d{2}[:.]\d{2}/);
  assert.match(lastRefreshText({ status: 'error', message: 'x', lastSuccessAt: T1 }), /^Last successful refresh: /);
});

// ---- the controller: one request at a time ------------------------------------------------------

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}
const tick = () => new Promise<void>(resolve => setImmediate(resolve));

function harness(loader?: () => Promise<AdminSystemHealth>) {
  const requests: Array<ReturnType<typeof deferred<AdminSystemHealth>>> = [];
  const views: SystemHealthView[] = [];
  let clock = 1_000;
  const controller = createSystemHealthController({
    load: loader ?? (() => {
      const d = deferred<AdminSystemHealth>();
      requests.push(d);
      return d.promise;
    }),
    now: () => clock,
    onChange: v => void views.push(v),
  });
  return { controller, requests, views, setClock: (t: number) => void (clock = t) };
}

test('refresh starts exactly one request and shows loading, then the result stamped with the time it arrived', async () => {
  const h = harness();
  assert.equal(h.controller.refresh(), true);
  assert.equal(h.requests.length, 1);
  assert.deepEqual(h.views, [{ status: 'loading', previousSuccessAt: null }]);

  h.setClock(5_000);
  h.requests[0].resolve(healthy());
  await tick();

  assert.equal(h.views.length, 2);
  assert.deepEqual(h.views[1], { status: 'ready', data: healthy(), loadedAt: 5_000 });
  assert.deepEqual(h.controller.view(), h.views[1]);
});

test('a refresh while a check is running is ignored - no second request, no change', async () => {
  const h = harness();
  assert.equal(h.controller.refresh(), true);
  for (let i = 0; i < 10; i++) assert.equal(h.controller.refresh(), false);

  assert.equal(h.requests.length, 1, 'ten extra clicks produced no extra requests');
  assert.equal(h.views.length, 1, 'and no extra renders');

  h.requests[0].resolve(healthy());
  await tick();
  assert.equal(h.controller.refresh(), true, 'once the check has finished, refresh works again');
  assert.equal(h.requests.length, 2);
});

test('while a new check runs, the previous result is not shown but its time is kept', async () => {
  const h = harness();
  h.controller.refresh();
  h.setClock(7_000);
  h.requests[0].resolve(healthy());
  await tick();

  h.controller.refresh();

  assert.deepEqual(h.controller.view(), { status: 'loading', previousSuccessAt: 7_000 });
});

test('a failed request becomes an error carrying the message, with no previous success to claim', async () => {
  const h = harness();
  h.controller.refresh();
  h.requests[0].reject(new Error('Unable to connect to TimeFlow. Please check your connection and try again.'));
  await tick();

  assert.deepEqual(h.controller.view(), {
    status: 'error',
    message: 'Unable to connect to TimeFlow. Please check your connection and try again.',
    lastSuccessAt: null,
  });
});

test('an error after a success keeps the time of that success, and a later success replaces the error', async () => {
  const h = harness();
  h.controller.refresh();
  h.setClock(2_000);
  h.requests[0].resolve(healthy());
  await tick();

  h.controller.refresh();
  h.requests[1].reject(new Error('Something went wrong. Please try again later.'));
  await tick();
  assert.deepEqual(h.controller.view(), { status: 'error', message: 'Something went wrong. Please try again later.', lastSuccessAt: 2_000 });

  h.controller.refresh();
  assert.deepEqual(h.controller.view(), { status: 'loading', previousSuccessAt: 2_000 });
  h.setClock(9_000);
  h.requests[2].resolve(healthy({ status: 'DOWN', database: { status: 'DOWN', reason: 'TIMEOUT' } }));
  await tick();
  assert.equal(h.controller.view().status, 'ready');
  assert.equal(lastSuccessfulRefresh(h.controller.view()), 9_000);
});

test('an unhealthy answer is a successful refresh, not an error - the check ran and found something', async () => {
  const h = harness();
  h.controller.refresh();
  h.setClock(3_000);
  h.requests[0].resolve(healthy({ status: 'DOWN', database: { status: 'DOWN', reason: 'CHECK_FAILED' } }));
  await tick();

  const view = h.controller.view();
  assert.equal(view.status, 'ready');
  assert.equal(lastSuccessfulRefresh(view), 3_000);
  assert.equal(summarizeSystemHealth((view as any).data).overall, 'unhealthy');
});

test('a rejection that is not an Error, or has no message, gets the fallback text - never "[object Object]"', async () => {
  for (const reason of ['boom', { code: 500 }, undefined, new Error('')]) {
    const h = harness();
    h.controller.refresh();
    h.requests[0].reject(reason);
    await tick();
    assert.equal((h.controller.view() as any).message, LOAD_ERROR_FALLBACK);
  }
});

test('a 200 whose body is not a health response is an error, not a healthy page', async () => {
  for (const body of [null, undefined, 'OK', 42, {}, { status: 5 }]) {
    const h = harness();
    h.controller.refresh();
    h.requests[0].resolve(body as any);
    await tick();
    assert.deepEqual(h.controller.view(), { status: 'error', message: UNEXPECTED_RESPONSE, lastSuccessAt: null }, JSON.stringify(body));
  }
});

test('a loader that throws immediately becomes an error and the controller stays usable', async () => {
  let calls = 0;
  const h = harness(() => {
    calls++;
    if (calls === 1) throw new Error('sync failure');
    return Promise.resolve(healthy());
  });

  assert.equal(h.controller.refresh(), true);
  await tick();
  assert.equal(h.controller.view().status, 'error');
  assert.equal(h.controller.refresh(), true, 'not stuck "in flight"');
  await tick();
  assert.equal(h.controller.view().status, 'ready');
});

test('after dispose a late response changes nothing and no new request starts', async () => {
  const h = harness();
  h.controller.refresh();
  const seen = h.views.length;

  h.controller.dispose();
  h.requests[0].resolve(healthy());
  await tick();

  assert.equal(h.views.length, seen, 'the page was left: no state update');
  assert.equal(h.controller.refresh(), false);
  assert.equal(h.requests.length, 1);
});

test('after dispose a late failure is ignored too', async () => {
  const h = harness();
  h.controller.refresh();
  const seen = h.views.length;
  h.controller.dispose();
  h.requests[0].reject(new Error('late'));
  await tick();
  assert.equal(h.views.length, seen);
});

test('the controller never schedules a timer: the status changes only when the administrator asks', async () => {
  const scheduled: string[] = [];
  const realTimeout = globalThis.setTimeout;
  const realInterval = globalThis.setInterval;
  (globalThis as any).setTimeout = (...args: any[]) => (scheduled.push('setTimeout'), (realTimeout as any)(...args));
  (globalThis as any).setInterval = (...args: any[]) => (scheduled.push('setInterval'), (realInterval as any)(...args));
  try {
    const h = harness();
    h.controller.refresh();
    h.requests[0].resolve(healthy());
    await new Promise<void>(resolve => (realTimeout as any)(resolve, 20));
    h.controller.refresh();
    h.requests[1].reject(new Error('x'));
    await new Promise<void>(resolve => (realTimeout as any)(resolve, 20));
    h.controller.dispose();
  } finally {
    globalThis.setTimeout = realTimeout;
    globalThis.setInterval = realInterval;
  }
  // (The test's own waits call the real setTimeout directly, so they are not counted here.)
  assert.equal(scheduled.filter(s => s === 'setInterval').length, 0, 'no polling');
  assert.equal(scheduled.filter(s => s === 'setTimeout').length, 0, 'no delayed refresh');
});
