import { test } from 'node:test';
import assert from 'node:assert/strict';
import type { AdminDemoSessions, AdminDemoSummary } from './adminApi.js';
import {
  INITIAL_DEMOS_VIEW,
  canCleanUp,
  cleanupSuccess,
  confirmCopy,
  demoActionError,
  demoListNote,
  demoStatusLabel,
  demoStatusTone,
  demoSummaryCards,
  emptyDemosMessage,
  formatDemoTime,
  formatRemaining,
  loadingDemosView,
  shortDemoId,
  shownDemos,
  terminateSuccess,
} from './adminDemos.js';

/**
 * TIMEFLOW-FIX-30 Stage 8: the pure logic behind the Demo Management page - status wording, time formatting, the
 * summary cards, confirmation / feedback text and the view-state shape - tested without a DOM, like
 * adminAuditLogs.test.ts. None of it decides expiry: the backend does and reports a status.
 */

const ID = '123e4567-e89b-12d3-a456-426614174000';
const summary = (over: Partial<AdminDemoSummary> = {}): AdminDemoSummary => ({ total: 0, active: 0, expiringSoon: 0, expired: 0, ...over });
const data = (over: Partial<AdminDemoSessions> = {}): AdminDemoSessions => ({ summary: summary(), sessions: [], truncated: false, ...over });

// ---- status -------------------------------------------------------------------------------------

test('statuses have plain labels and tones', () => {
  assert.equal(demoStatusLabel('ACTIVE'), 'Active');
  assert.equal(demoStatusLabel('EXPIRING_SOON'), 'Expiring soon');
  assert.equal(demoStatusLabel('EXPIRED'), 'Expired');
  assert.equal(demoStatusTone('ACTIVE'), 'ok');
  assert.equal(demoStatusTone('EXPIRING_SOON'), 'warning');
  assert.equal(demoStatusTone('EXPIRED'), 'expired');
});

test('a status this version does not know is shown as the raw text, not hidden', () => {
  assert.equal(demoStatusLabel('SOMETHING_NEW'), 'SOMETHING_NEW');
});

// ---- identifiers and times ----------------------------------------------------------------------

test('a session id is shown as its first eight characters', () => {
  assert.equal(shortDemoId(ID), '123e4567');
  assert.equal(shortDemoId('abc'), 'abc');
});

test('remaining time reads as hours and minutes, minutes and seconds, or seconds', () => {
  assert.equal(formatRemaining(7200), '2 h 00 min');
  assert.equal(formatRemaining(3900), '1 h 05 min');
  assert.equal(formatRemaining(1800), '30 min 00 s');
  assert.equal(formatRemaining(750), '12 min 30 s');
  assert.equal(formatRemaining(61), '1 min 01 s');
  assert.equal(formatRemaining(59), '59 s');
  assert.equal(formatRemaining(1), '1 s');
  assert.equal(formatRemaining(0), '0 s');
});

test('remaining time is never negative and never shows a fraction', () => {
  assert.equal(formatRemaining(-5), '0 s');
  assert.equal(formatRemaining(90.9), '1 min 30 s');
});

test('no remaining figure is a dash, not "NaN"', () => {
  assert.equal(formatRemaining(undefined), '—');
  assert.equal(formatRemaining(Number.NaN), '—');
});

test('a time is shown to the second, and an absent time as a dash', () => {
  const text = formatDemoTime('2026-10-06T12:34:56.000Z');
  assert.match(text, /2026/);
  assert.match(text, /\d{1,2}[:.]\d{2}[:.]\d{2}/);
  assert.equal(formatDemoTime(undefined), '—');
  assert.equal(formatDemoTime('not a date'), 'not a date');
});

// ---- summary ------------------------------------------------------------------------------------

test('the summary shows Active, Expiring soon and Awaiting cleanup, in that order', () => {
  const cards = demoSummaryCards(summary({ total: 6, active: 4, expiringSoon: 1, expired: 2 }));
  assert.deepEqual(cards.map(c => [c.key, c.label, c.value]), [
    ['active', 'Active', 4],
    ['expiringSoon', 'Expiring soon', 1],
    ['expired', 'Awaiting cleanup', 2],
  ]);
});

test('cleanup is only offered when something is expired', () => {
  assert.equal(canCleanUp(summary({ total: 3, active: 3 })), false);
  assert.equal(canCleanUp(summary({ total: 3, active: 2, expired: 1 })), true);
  assert.equal(canCleanUp(summary()), false);
});

test('a capped list says so and points out the counts still include everything', () => {
  const note = demoListNote(data({ truncated: true, summary: summary({ total: 205 }), sessions: new Array(200).fill(null).map((_, i) => ({ id: String(i), status: 'ACTIVE' as const })) }));
  assert.match(note ?? '', /newest 200 of 205/);
  assert.match(note ?? '', /include all/);
  assert.equal(demoListNote(data()), null);
});

test('the empty state explains what will appear', () => {
  const empty = emptyDemosMessage();
  assert.equal(empty.title, 'No demo sessions');
  assert.match(empty.hint, /Try Demo/);
});

// ---- view state ---------------------------------------------------------------------------------

test('the page starts loading with nothing to show', () => {
  assert.deepEqual(INITIAL_DEMOS_VIEW, { status: 'loading', previous: null });
  assert.equal(shownDemos(INITIAL_DEMOS_VIEW), null);
});

test('a refresh keeps the previous data on screen', () => {
  const ready = { status: 'ready' as const, data: data({ summary: summary({ total: 2 }) }), loadedAt: 111 };
  const loading = loadingDemosView(ready);
  assert.deepEqual(loading, { status: 'loading', previous: { data: ready.data, loadedAt: 111 } });
  assert.deepEqual(shownDemos(loading), { data: ready.data, loadedAt: 111 });
  assert.deepEqual(shownDemos(ready), { data: ready.data, loadedAt: 111 });
});

test('loading again while loading changes nothing, and after an error nothing stale is kept', () => {
  const loading = { status: 'loading' as const, previous: null };
  assert.equal(loadingDemosView(loading), loading);
  assert.deepEqual(loadingDemosView({ status: 'error', message: 'x' }), { status: 'loading', previous: null });
  assert.equal(shownDemos({ status: 'error', message: 'x' }), null);
});

// ---- confirmation and feedback ------------------------------------------------------------------

test('ending a session asks for confirmation naming the session and what happens', () => {
  const copy = confirmCopy({ kind: 'terminate', id: ID });
  assert.equal(copy.title, 'End this demo session?');
  assert.match(copy.description, /123e4567/);
  assert.match(copy.description, /signed out/);
  assert.match(copy.description, /cannot be undone/);
  assert.match(copy.description, /not affected/);
  assert.equal(copy.confirmLabel, 'End session');
});

test('cleanup asks for confirmation with the count, singular or plural, and says valid sessions are safe', () => {
  const one = confirmCopy({ kind: 'cleanup', expired: 1 });
  const many = confirmCopy({ kind: 'cleanup', expired: 3 });
  assert.match(one.description, /1 expired demo session now/);
  assert.match(many.description, /3 expired demo sessions now/);
  assert.match(many.description, /still valid are not affected/);
  assert.equal(many.confirmLabel, 'Clean up');
});

test('success feedback for ending a session and for cleanup', () => {
  assert.deepEqual(terminateSuccess(ID), { kind: 'success', message: 'Demo session 123e4567 ended.' });
  assert.deepEqual(cleanupSuccess(0), { kind: 'success', message: 'No expired demo sessions to remove.' });
  assert.deepEqual(cleanupSuccess(1), { kind: 'success', message: 'Removed 1 expired demo session.' });
  assert.deepEqual(cleanupSuccess(4), { kind: 'success', message: 'Removed 4 expired demo sessions.' });
});

test('an error shows its message; "no longer exists" also marks the list stale', () => {
  assert.deepEqual(demoActionError(new Error('Network trouble')), { kind: 'error', message: 'Network trouble', staleList: false });
  const gone = new Error('That demo session no longer exists - it may have just ended or expired.');
  gone.name = 'AdminDemoNotFoundError';
  assert.deepEqual(demoActionError(gone), { kind: 'error', message: gone.message, staleList: true });
});

test('an error that is not an Error, or has no message, gets a friendly fallback', () => {
  assert.equal(demoActionError('boom').message, 'Something went wrong. Please try again.');
  assert.equal(demoActionError(new Error('')).message, 'Something went wrong. Please try again.');
});
