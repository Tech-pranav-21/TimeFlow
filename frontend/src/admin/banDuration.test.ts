import { test } from 'node:test';
import assert from 'node:assert/strict';
import { customDurationToMinutes, validateBanMinutes, BAN_DURATION_PRESETS, MAX_BAN_MINUTES } from './banDuration.js';

test('presets match the required duration options', () => {
  assert.deepEqual(
    BAN_DURATION_PRESETS.map(p => p.label),
    ['1 hour', '1 day', '3 days', '7 days', '30 days']
  );
});

test('converts hours and days to minutes', () => {
  assert.equal(customDurationToMinutes(2, 'hours'), 120);
  assert.equal(customDurationToMinutes(3, 'days'), 4320);
});

test('rejects zero or negative duration', () => {
  assert.ok(validateBanMinutes(0));
  assert.ok(validateBanMinutes(-10));
});

test('rejects non-finite input', () => {
  assert.ok(validateBanMinutes(NaN));
  assert.ok(validateBanMinutes(Infinity));
});

test('rejects a non-integer number of minutes', () => {
  assert.ok(validateBanMinutes(1.5));
});

test('rejects an unreasonably large duration', () => {
  assert.ok(validateBanMinutes(MAX_BAN_MINUTES + 1));
});

test('accepts a valid duration', () => {
  assert.equal(validateBanMinutes(60), null);
  assert.equal(validateBanMinutes(MAX_BAN_MINUTES), null);
});
