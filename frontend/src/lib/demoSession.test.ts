import { test } from 'node:test';
import assert from 'node:assert/strict';
import { isDemoExpiredMessage, formatDemoTimeRemaining } from './demoSession.js';

test('isDemoExpiredMessage recognizes the backend demo-expiry message', () => {
  assert.equal(isDemoExpiredMessage('Demo session expired. Start a new demo to continue exploring.'), true);
});

test('isDemoExpiredMessage recognizes the Stage 4 demo-expiry wording too', () => {
  assert.equal(isDemoExpiredMessage('Your demo session has expired. Please start a new demo.'), true);
});

test('isDemoExpiredMessage matches case-insensitively', () => {
  assert.equal(isDemoExpiredMessage('DEMO SESSION EXPIRED. start a new one.'), true);
});

test('isDemoExpiredMessage does not match an unrelated 401 message', () => {
  assert.equal(isDemoExpiredMessage('Authentication required'), false);
});

test('isDemoExpiredMessage does not match a blocked-account message', () => {
  assert.equal(isDemoExpiredMessage('This account has been disabled. Contact support if you believe this is a mistake.'), false);
});

test('isDemoExpiredMessage handles null/undefined/empty safely', () => {
  assert.equal(isDemoExpiredMessage(null), false);
  assert.equal(isDemoExpiredMessage(undefined), false);
  assert.equal(isDemoExpiredMessage(''), false);
});

test('formatDemoTimeRemaining returns null with no expiry given', () => {
  assert.equal(formatDemoTimeRemaining(null), null);
  assert.equal(formatDemoTimeRemaining(undefined), null);
});

test('formatDemoTimeRemaining returns null once expired', () => {
  const now = new Date('2026-09-29T12:00:00.000Z');
  assert.equal(formatDemoTimeRemaining('2026-09-29T11:59:00.000Z', now), null);
  assert.equal(formatDemoTimeRemaining('2026-09-29T12:00:00.000Z', now), null); // exactly now
});

test('formatDemoTimeRemaining formats hours and minutes', () => {
  const now = new Date('2026-09-29T12:00:00.000Z');
  assert.equal(formatDemoTimeRemaining('2026-09-29T13:24:00.000Z', now), '1h 24m left');
});

test('formatDemoTimeRemaining formats minutes only under an hour', () => {
  const now = new Date('2026-09-29T12:00:00.000Z');
  assert.equal(formatDemoTimeRemaining('2026-09-29T12:42:00.000Z', now), '42m left');
});

test('formatDemoTimeRemaining formats the final minute', () => {
  const now = new Date('2026-09-29T12:00:00.000Z');
  assert.equal(formatDemoTimeRemaining('2026-09-29T12:00:30.000Z', now), 'less than a minute left');
});
