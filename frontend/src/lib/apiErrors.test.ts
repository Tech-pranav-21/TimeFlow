import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  USER_MESSAGES,
  errorForResponse,
  isSessionExpiredMessage,
  parseJsonBody,
  readServerMessage,
  safeFetch,
} from './apiErrors.js';

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}
function html(status: number): Response {
  return new Response('<html><body>Bad Gateway</body></html>', { status, headers: { 'Content-Type': 'text/html' } });
}

test('the user-facing messages are exactly the specified wording', () => {
  assert.equal(USER_MESSAGES.invalidCredentials, 'Invalid email or password. Please check your details and try again.');
  assert.equal(USER_MESSAGES.loginRateLimited, 'Too many login attempts. Please try again later.');
  assert.equal(USER_MESSAGES.signupRateLimited, 'Too many signup attempts. Please try again later.');
  assert.equal(USER_MESSAGES.demoRateLimited, 'Demo access is temporarily unavailable. Please try again later.');
  assert.equal(USER_MESSAGES.sessionExpired, 'Your session has expired. Please sign in again.');
  assert.equal(USER_MESSAGES.demoExpired, 'Your demo session has expired. Please start a new demo.');
  assert.equal(USER_MESSAGES.generic, 'Something went wrong. Please try again later.');
  assert.equal(USER_MESSAGES.network, 'Unable to connect to TimeFlow. Please check your connection and try again.');
});

test('HTTP 429 shows the backend rate-limit message', async () => {
  const err = await errorForResponse(json(429, { error: 'Too many login attempts. Please try again later.' }), USER_MESSAGES.loginRateLimited);
  assert.equal(err.message, 'Too many login attempts. Please try again later.');
});

test('HTTP 429 without a usable JSON body falls back to the endpoint-specific message', async () => {
  assert.equal((await errorForResponse(html(429), USER_MESSAGES.signupRateLimited)).message, USER_MESSAGES.signupRateLimited);
  assert.equal((await errorForResponse(new Response('', { status: 429 }), USER_MESSAGES.demoRateLimited)).message, USER_MESSAGES.demoRateLimited);
  assert.equal((await errorForResponse(json(429, { unexpected: true }), USER_MESSAGES.loginRateLimited)).message, USER_MESSAGES.loginRateLimited);
});

test('HTTP 429 with no endpoint-specific fallback still shows a plain message', async () => {
  assert.equal((await errorForResponse(html(429))).message, USER_MESSAGES.tooManyRequests);
});

test('server faults never show backend text, only the generic message', async () => {
  assert.equal((await errorForResponse(json(500, { error: 'Unexpected server error' }))).message, USER_MESSAGES.generic);
  assert.equal((await errorForResponse(json(500, { error: 'java.lang.NullPointerException at com.timeflow.X' }))).message, USER_MESSAGES.generic);
  assert.equal((await errorForResponse(html(502))).message, USER_MESSAGES.generic);
  assert.equal((await errorForResponse(html(503))).message, USER_MESSAGES.generic);
});

test('ordinary 4xx responses keep the backend message written for people', async () => {
  assert.equal(
    (await errorForResponse(json(400, { error: 'Invalid email or password. Please check your details and try again.' }))).message,
    USER_MESSAGES.invalidCredentials
  );
  assert.equal((await errorForResponse(json(400, { error: 'Email or username is already in use' }))).message, 'Email or username is already in use');
});

test('a 4xx with no readable body shows the generic message, never a status line or parser error', async () => {
  const err = await errorForResponse(html(400));
  assert.equal(err.message, USER_MESSAGES.generic);
});

test('readServerMessage tolerates every malformed body and never throws', async () => {
  assert.equal(await readServerMessage(new Response('not json')), undefined);
  assert.equal(await readServerMessage(new Response('')), undefined);
  assert.equal(await readServerMessage(json(400, { error: 42 })), undefined);
  assert.equal(await readServerMessage(json(400, { error: '   ' })), undefined);
  assert.equal(await readServerMessage(json(400, null)), undefined);
  assert.equal(await readServerMessage(json(400, { error: ' hi ' })), 'hi');
});

test('a network-level failure becomes the connection message without leaking the browser error', async () => {
  await assert.rejects(
    safeFetch(async () => { throw new TypeError('Failed to fetch'); }, '/api/x'),
    (e: Error) => e.message === USER_MESSAGES.network && !e.message.includes('Failed to fetch')
  );
});

test('safeFetch passes a successful response straight through', async () => {
  const res = json(200, { ok: true });
  assert.equal(await safeFetch(async () => res, '/api/x'), res);
});

test('an unparseable success body becomes the generic message, not a SyntaxError', async () => {
  await assert.rejects(parseJsonBody(new Response('<html>')), (e: Error) => e.message === USER_MESSAGES.generic);
  assert.deepEqual(await parseJsonBody(json(200, { a: 1 })), { a: 1 });
});

test('no user-facing message contains technical vocabulary', () => {
  for (const message of Object.values(USER_MESSAGES)) {
    assert.doesNotMatch(message, /exception|stack|jwt|token|sql|java|spring|bucket|limiter|429|syntax|undefined|null/i);
  }
});

test('isSessionExpiredMessage matches only the session-expired wording', () => {
  assert.equal(isSessionExpiredMessage(USER_MESSAGES.sessionExpired), true);
  assert.equal(isSessionExpiredMessage(USER_MESSAGES.demoExpired), false);
  assert.equal(isSessionExpiredMessage('Unauthorized'), false);
  assert.equal(isSessionExpiredMessage(null), false);
});
