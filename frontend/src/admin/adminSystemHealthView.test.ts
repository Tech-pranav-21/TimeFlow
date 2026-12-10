import { test } from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToString } from 'react-dom/server';
import { adminApi, type AdminPoolMetrics, type AdminSystemHealth } from './adminApi.js';
import { AdminAuthProvider } from './AdminAuthContext.js';
import { AdminHeader } from './AdminHeader.js';
import { AdminSystemHealthPage, AdminSystemHealthView, type AdminSystemHealthViewProps } from './AdminSystemHealthPage.js';
import type { SystemHealthView } from './adminSystemHealth.js';

/**
 * TIMEFLOW-FIX-30 Stage 9: render tests for the System Health view and its navigation. Same approach as
 * adminDemosView.test.ts: the real components are rendered to HTML with react-dom/server and the assertions are on what
 * an administrator would read; handler wiring is checked on the element tree of the (hook-free) view. Effects and real
 * events cannot run here - the request behaviour (one at a time, no polling, late responses ignored) is the controller's,
 * tested without a DOM in adminSystemHealth.test.ts.
 *
 * Assertions are on words and attributes, not on icons or exact class strings, so they hold whichever icon set renders.
 */

const T = Date.UTC(2026, 9, 16, 10, 0, 0);

const healthy = (over: Partial<AdminSystemHealth> = {}): AdminSystemHealth => ({
  status: 'UP',
  checkedAt: '2026-10-16T10:00:00Z',
  version: '1.0.0',
  uptimeSeconds: 3600,
  backend: { status: 'UP' },
  database: { status: 'UP', responseTimeMs: 4 },
  ...over,
});

const noop = () => {};
const props = (view: SystemHealthView, over: Partial<AdminSystemHealthViewProps> = {}): AdminSystemHealthViewProps => ({ view, onRefresh: noop, ...over });
const ready = (data: AdminSystemHealth): SystemHealthView => ({ status: 'ready', data, loadedAt: T });
// react-dom/server separates adjacent text nodes with a comment ("Overall: <!-- -->Healthy"); the browser shows one string,
// so the comments are removed before asserting - otherwise a regex for the sentence a reader sees would never match.
const plain = (html: string) => html.replace(/<!-- -->/g, '');
const render = (view: SystemHealthView, over: Partial<AdminSystemHealthViewProps> = {}) =>
  plain(renderToString(React.createElement(AdminSystemHealthView, props(view, over))));

const LOADING: SystemHealthView = { status: 'loading', previousSuccessAt: null };

function button(html: string, label: string): string | undefined {
  return new RegExp(`<button[^>]*>(?:(?!</button>).)*${label}(?:(?!</button>).)*</button>`, 's').exec(html)?.[0];
}
const ariaDisabled = (buttonHtml: string | undefined) => /aria-disabled="true"/.test(buttonHtml ?? '');
const count = (html: string, re: RegExp) => (html.match(re) ?? []).length;

// ---- healthy ------------------------------------------------------------------------------------

test('healthy: the overall status, both components, response time, version and uptime are all shown in words', () => {
  const html = render(ready(healthy()));

  assert.match(html, /Overall: Healthy/);
  assert.match(html, /The backend and the database are both working normally\./);
  assert.match(html, />Backend</);
  assert.match(html, />Database connectivity</);
  assert.equal(count(html, />Healthy</g), 3, 'a word for the overall status and for each component');
  assert.match(html, /The backend answered this request\./);
  assert.match(html, /The connection check passed in 4 ms\./);
  assert.match(html, /Response time<\/dt><dd[^>]*>4 ms</);
  assert.match(html, /Version<\/dt><dd[^>]*>1\.0\.0</);
  assert.match(html, /Uptime<\/dt><dd[^>]*>1 h 00 min</);
  assert.match(html, /Checked by the server at<\/dt><dd[^>]*>[^<]*2026/);
  assert.doesNotMatch(html, /role="alert"/);
  assert.doesNotMatch(html, /Checking/);
});

test('the time of the last successful refresh is shown', () => {
  assert.match(render(ready(healthy())), /Last successful refresh: [^<]*\d{2}[:.]\d{2}[:.]\d{2}/);
});

// ---- degraded and unhealthy ---------------------------------------------------------------------

test('degraded: says Degraded, explains the slow database and still reports the backend as healthy', () => {
  const html = render(ready(healthy({ status: 'DEGRADED', database: { status: 'DEGRADED', reason: 'SLOW_RESPONSE', responseTimeMs: 1800 } })));

  assert.match(html, /Overall: Degraded/);
  assert.match(html, />Degraded</);
  assert.match(html, /reachable, but the connection check took 1800 ms/);
  assert.match(html, /slower than expected/);
  assert.match(html, />Healthy</, 'the backend component is still healthy');
  assert.doesNotMatch(html, /Overall: Healthy/);
});

test('unhealthy (timeout): says Unhealthy and that the database did not respond - and shows no response time', () => {
  const html = render(ready(healthy({ status: 'DOWN', database: { status: 'DOWN', reason: 'TIMEOUT' } })));

  assert.match(html, /Overall: Unhealthy/);
  assert.match(html, />Unhealthy</);
  assert.match(html, /The database did not respond in time\./);
  assert.doesNotMatch(html, /Response time/);
  assert.doesNotMatch(html, /Overall: Healthy/);
});

test('unhealthy (check failed): the database connection check failed', () => {
  const html = render(ready(healthy({ status: 'DOWN', database: { status: 'DOWN', reason: 'CHECK_FAILED' } })));
  assert.match(html, /The database connection check failed\./);
});

test('the three states are told apart by their words and by their styling', () => {
  const ok = render(ready(healthy()));
  const slow = render(ready(healthy({ status: 'DEGRADED', database: { status: 'DEGRADED', reason: 'SLOW_RESPONSE', responseTimeMs: 1500 } })));
  const down = render(ready(healthy({ status: 'DOWN', database: { status: 'DOWN', reason: 'TIMEOUT' } })));

  assert.match(ok, /emerald/);
  assert.match(slow, /amber/);
  assert.match(down, /rose/);
  // The words are what carry the meaning: each state has its own, and the others' words are absent.
  assert.doesNotMatch(ok, />Degraded<|>Unhealthy</);
  assert.doesNotMatch(slow, />Unhealthy</);
  assert.doesNotMatch(down, />Degraded<|Overall: Healthy/);
});

test('an unrecognised status is shown as Unknown - never as Healthy', () => {
  const html = render(ready(healthy({ database: { status: 'MAINTENANCE' } })));

  assert.match(html, /Overall: Unknown/);
  assert.match(html, />Unknown</);
  assert.match(html, /The database status could not be determined\./);
  assert.doesNotMatch(html, /Overall: Healthy/);
});

test('when the server summary and its components disagree, the page shows the worse', () => {
  const html = render(ready(healthy({ status: 'UP', database: { status: 'DOWN', reason: 'TIMEOUT' } })));
  assert.match(html, /Overall: Unhealthy/);
});

test('a missing component is not assumed healthy', () => {
  const html = render(ready({ status: 'UP', backend: { status: 'UP' } }));
  assert.match(html, /Overall: Unknown/);
  assert.match(html, /The database status could not be determined\./);
});

test('missing figures read "Not available" instead of an invented value', () => {
  const html = render(ready(healthy({ version: undefined, uptimeSeconds: undefined, checkedAt: undefined })));

  assert.match(html, /Version<\/dt><dd[^>]*>Not available</);
  assert.match(html, /Uptime<\/dt><dd[^>]*>Not available</);
  assert.match(html, /Checked by the server at<\/dt><dd[^>]*>Not available</);
});

test('server-supplied text is escaped, never interpreted as HTML', () => {
  const html = render(ready(healthy({ version: '<img src=x onerror=alert(1)>' })));
  assert.doesNotMatch(html, /<img src=x/);
  assert.match(html, /&lt;img src=x/);
});

test('a reason code the page does not know is not echoed to the screen', () => {
  const html = render(ready(healthy({ status: 'DOWN', database: { status: 'DOWN', reason: 'jdbc:postgresql://db.internal:5432/prod' } })));
  assert.doesNotMatch(html, /jdbc|postgresql|db\.internal|5432/);
  assert.match(html, /The database connection check did not succeed\./);
});

// ---- loading ------------------------------------------------------------------------------------

test('loading: a polite status message, busy region, and both components read "Checking" - no status yet', () => {
  const html = render(LOADING);

  assert.match(html, /role="status"[^>]*>(?:(?!<\/div>).)*Checking system health\.\.\./s);
  assert.match(html, /aria-busy="true"/);
  assert.equal(count(html, /Checking\.\.\./g), 2);
  assert.match(html, />Backend</);
  assert.match(html, />Database connectivity</);
  assert.doesNotMatch(html, />Healthy<|>Degraded<|>Unhealthy<|>Unknown</);
  assert.match(html, /No successful refresh yet/);
});

test('refreshing: the previous result is NOT shown as if current, but the time of the last success is', () => {
  const html = render({ status: 'loading', previousSuccessAt: T });

  assert.doesNotMatch(html, />Healthy<|Overall:/);
  assert.match(html, /Last successful refresh: /);
  assert.match(html, /Refreshing\.\.\./);
});

// ---- error --------------------------------------------------------------------------------------

test('request error: an alert with the message and Try again; no component status of any kind is shown', () => {
  const html = render({ status: 'error', message: 'Unable to connect to TimeFlow. Please check your connection and try again.', lastSuccessAt: null });

  assert.match(html, /role="alert"/);
  assert.match(html, /Could not check system health/);
  assert.match(html, /Unable to connect to TimeFlow\./);
  assert.match(html, /The current status is unknown\./);
  assert.ok(button(html, 'Try again'));
  assert.doesNotMatch(html, />Healthy<|>Degraded<|>Unhealthy<|>Unknown<|Overall:/);
  assert.doesNotMatch(html, /Component status/);
  assert.match(html, /No successful refresh yet/);
});

test('request error after a success: the time of the last successful refresh is still shown', () => {
  const html = render({ status: 'error', message: 'Something went wrong. Please try again later.', lastSuccessAt: T });
  assert.match(html, /Last successful refresh: /);
  assert.doesNotMatch(html, />Healthy</);
});

test('a request error is visibly different from an unhealthy system', () => {
  const error = render({ status: 'error', message: 'x', lastSuccessAt: null });
  const down = render(ready(healthy({ status: 'DOWN', database: { status: 'DOWN', reason: 'TIMEOUT' } })));

  assert.match(error, /Could not check system health/);
  assert.doesNotMatch(down, /Could not check system health/);
  assert.match(down, /Overall: Unhealthy/);
  assert.doesNotMatch(error, /Overall: Unhealthy/);
});

// ---- refresh control ----------------------------------------------------------------------------

test('Refresh is available when idle and signals "disabled" (without losing focus) while a check runs', () => {
  assert.ok(!ariaDisabled(button(render(ready(healthy())), 'Refresh')));
  assert.ok(!ariaDisabled(button(render({ status: 'error', message: 'x', lastSuccessAt: null }), 'Refresh')));
  assert.ok(ariaDisabled(button(render(LOADING), 'Refreshing')));
  // aria-disabled, not the disabled attribute: a disabled button drops keyboard focus mid-check.
  assert.doesNotMatch(button(render(LOADING), 'Refreshing') ?? '', /\sdisabled=""/);
});

type Node = any;
function expand(node: Node): Node {
  return node && typeof node === 'object' && typeof node.type === 'function' ? expand(node.type(node.props)) : node;
}
function findAll(node: Node, test: (n: Node) => boolean, out: Node[] = []): Node[] {
  const n = expand(node);
  if (Array.isArray(n)) n.forEach(c => findAll(c, test, out));
  else if (n && typeof n === 'object') {
    if (test(n)) out.push(n);
    findAll(n.props?.children, test, out);
  }
  return out;
}
const textOf = (n: Node): string => (typeof n === 'string' ? n : Array.isArray(n) ? n.map(textOf).join('') : n?.props ? textOf(expand(n).props?.children) : '');
const tree = (view: SystemHealthView, over: Partial<AdminSystemHealthViewProps> = {}) => AdminSystemHealthView(props(view, over));
const buttonLabelled = (root: Node, label: string) => findAll(root, n => n.type === 'button' && textOf(n.props.children).includes(label))[0];

test('pressing Refresh calls onRefresh once when idle', () => {
  let calls = 0;
  buttonLabelled(tree(ready(healthy()), { onRefresh: () => void calls++ }), 'Refresh').props.onClick();
  assert.equal(calls, 1);
});

test('pressing Refresh while a check is running does nothing - not even a call', () => {
  let calls = 0;
  const root = tree(LOADING, { onRefresh: () => void calls++ });
  const refresh = buttonLabelled(root, 'Refreshing');
  refresh.props.onClick();
  refresh.props.onClick();
  assert.equal(calls, 0);
});

test('Try again calls onRefresh', () => {
  let calls = 0;
  buttonLabelled(tree({ status: 'error', message: 'x', lastSuccessAt: null }, { onRefresh: () => void calls++ }), 'Try again').props.onClick();
  assert.equal(calls, 1);
});

// ---- accessibility and safety -------------------------------------------------------------------

test('landmarks and live regions: labelled sections, a polite refresh time, status and alert roles where they belong', () => {
  const html = render(ready(healthy()));

  assert.match(html, /aria-live="polite"/);
  assert.match(html, /<section[^>]*aria-labelledby="health-overall-heading"/);
  assert.match(html, /<h2[^>]*id="health-overall-heading"/);
  assert.match(html, /<section[^>]*aria-labelledby="health-backend-heading"/);
  assert.match(html, /<h3[^>]*id="health-database-heading"/);
  assert.match(html, /aria-label="Component status"/);
  assert.match(html, /<dl/);
  assert.match(html, /role="status"/);
});

test('decorative icons are hidden from assistive technology', () => {
  const html = render(ready(healthy()));
  const svgs = html.match(/<svg[^>]*>/g) ?? [];
  assert.ok(svgs.length > 0);
  for (const svg of svgs) assert.match(svg, /aria-hidden="true"/, svg);
});

test('the layout is responsive: single column on a phone, two on wider screens, wrapping controls', () => {
  const html = render(ready(healthy()));
  assert.match(html, /grid-cols-1 sm:grid-cols-2/);
  assert.match(html, /flex-wrap/);
});

test('nothing secret or internal can appear: the rendered page mentions none of it', () => {
  const html = render(ready(healthy())).toLowerCase() + render(LOADING).toLowerCase() + render({ status: 'error', message: 'x', lastSuccessAt: null }).toLowerCase();
  for (const word of ['password', 'secret', 'jwt', 'bearer', 'authorization', 'jdbc', 'stack trace', 'exception', 'localhost', 'cookie']) {
    assert.ok(!html.includes(word), `page mentions ${word}`);
  }
});

// ---- navigation and the page shell --------------------------------------------------------------

const inProvider = (child: React.ReactElement) => plain(renderToString(React.createElement(AdminAuthProvider, null, child)));
const header = (section: any) => inProvider(React.createElement(AdminHeader, { title: 'X', section, onNavigate: noop }));

test('"System Health" is in the admin navigation, after Audit Logs, and every existing item is still there', () => {
  const html = header('dashboard');

  assert.match(html, /<a href="\/admin\/system-health"[^>]*>(?:(?!<\/a>).)*System Health<\/a>/s);
  for (const href of ['/admin', '/admin/users', '/admin/demos', '/admin/audit-logs']) {
    assert.ok(html.includes(`href="${href}"`), `${href} is still in the navigation`);
  }
  assert.ok(html.indexOf('/admin/audit-logs') < html.indexOf('/admin/system-health'));
  // Stage 10 added "Settings" after System Health, so the row now has six links (the five above plus /admin/settings).
  assert.ok(html.indexOf('/admin/system-health') < html.indexOf('/admin/settings'));
  assert.equal(count(html, /<a href="\/admin[^"]*"/g), 6, 'exactly six section links');
});

test('on the System Health section its item is the current page and the others are not', () => {
  const html = header('system-health');

  assert.match(html, /href="\/admin\/system-health"[^>]*aria-current="page"/);
  assert.equal(count(html, /aria-current="page"/g), 1);
  assert.doesNotMatch(html, /href="\/admin"[^>]*aria-current/);
});

test('the navigation row can scroll sideways on a narrow screen and its links do not shrink', () => {
  const html = header('dashboard');
  assert.match(html, /<nav[^>]*aria-label="Admin sections"[^>]*overflow-x-auto/);
  assert.match(html, /shrink-0 whitespace-nowrap/);
});

test('the page renders inside the admin shell: titled header, System Health current, checking first', () => {
  const html = inProvider(React.createElement(AdminSystemHealthPage, { onNavigate: noop }));

  assert.match(html, /<h1[^>]*>System Health<\/h1>/);
  assert.match(html, /href="\/admin\/system-health"[^>]*aria-current="page"/);
  assert.match(html, /Checking system health\.\.\./);
  assert.match(html, /Sign out/, 'the shared header (sign out) is there');
});

// ---- connection pool card & targeted timeouts ---------------------------------------------------

test('connection pool card renders all pool metrics and utilization when available', () => {
  const pool: AdminPoolMetrics = {
    available: true,
    activeConnections: 2,
    idleConnections: 3,
    pendingThreads: 1,
    totalConnections: 5,
    maximumPoolSize: 6,
    minimumIdle: 2,
    utilizationPercent: 33.33,
    connectionTimeoutCount: 0,
    acquisitionTimeMs: { count: 10, avgMs: 1.5, maxMs: 4.2, totalMs: 15 },
    usageTimeMs: { count: 10, avgMs: 6.25, maxMs: 18.0, totalMs: 62.5 },
  };

  const html = render(ready(healthy()), { pool });

  assert.match(html, /Connection Pool/);
  assert.match(html, /Utilization: 33\.33%/);
  assert.match(html, /Active connections.*2/);
  assert.match(html, /Idle connections.*3/);
  assert.match(html, /Total connections.*5/);
  assert.match(html, /Maximum pool size.*6/);
  assert.match(html, /Pending threads.*1/);
  assert.match(html, /Connection timeouts.*0/);
  assert.match(html, /1\.5 ms avg \/ 4\.2 ms max/);
  assert.match(html, /6\.25 ms avg \/ 18 ms max/);
});

test('connection pool card handles unavailable metrics and error states gracefully', () => {
  const unavailableHtml = render(ready(healthy()), { pool: { available: false } });
  assert.match(unavailableHtml, /Connection pool metrics are currently unavailable\./);

  const errorHtml = render(ready(healthy()), { poolError: 'Request timed out' });
  assert.match(errorHtml, /Connection pool metrics unavailable: Request timed out/);
});

test('adminApi.getPoolMetrics applies targeted timeout and preserves caller AbortSignal', async () => {
  const originalFetch = globalThis.fetch;
  try {
    let seenSignal: AbortSignal | undefined;
    globalThis.fetch = (async (_input: unknown, init?: RequestInit) => {
      seenSignal = init?.signal ?? undefined;
      return new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => {
          reject(new DOMException('Aborted', 'AbortError'));
        });
      });
    }) as typeof fetch;

    await assert.rejects(() => adminApi.getPoolMetrics({ timeoutMs: 25 }));
    assert.ok(seenSignal?.aborted, 'Default AbortController should abort on timeout');

    const callerController = new AbortController();
    let passedSignal: AbortSignal | undefined;
    globalThis.fetch = (async (_input: unknown, init?: RequestInit) => {
      passedSignal = init?.signal ?? undefined;
      return new Response(JSON.stringify({ available: true }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }) as typeof fetch;

    const result = await adminApi.getPoolMetrics({ signal: callerController.signal });
    assert.equal(result.available, true);
    assert.equal(passedSignal, callerController.signal);
  } finally {
    globalThis.fetch = originalFetch;
  }
});
