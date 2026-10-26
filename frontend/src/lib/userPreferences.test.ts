import test from 'node:test';
import assert from 'node:assert/strict';
import { formatTimeOfDay, formatTimeRange, resolveTheme, storedTheme, THEME_STORAGE_KEY } from './userPreferences.js';

test('formats stored clock values in 12-hour mode with AM/PM', () => {
  assert.equal(formatTimeOfDay('18:25:06', '12h'), '6:25:06 PM');
  assert.equal(formatTimeRange('09:00–13:30', '12h'), '9:00 AM–1:30 PM');
});

test('formats stored clock values in 24-hour mode', () => {
  assert.equal(formatTimeOfDay('6:05', '24h'), '06:05');
  assert.equal(formatTimeRange('09:00-13:30', '24h'), '09:00-13:30');
});

test('resolves light, dark, and system themes consistently', () => {
  assert.equal(resolveTheme('light', true), 'light');
  assert.equal(resolveTheme('dark', false), 'dark');
  assert.equal(resolveTheme('system', true), 'dark');
  assert.equal(resolveTheme('system', false), 'light');
});

test('reads a valid persisted theme and ignores invalid storage values', () => {
  assert.equal(storedTheme({ getItem: key => key === THEME_STORAGE_KEY ? 'dark' : null }), 'dark');
  assert.equal(storedTheme({ getItem: () => 'unexpected' }), null);
});
