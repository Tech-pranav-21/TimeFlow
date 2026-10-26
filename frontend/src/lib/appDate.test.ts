import test from 'node:test';
import assert from 'node:assert';
import {
  appLiveTimeStr,
  appTodayStr,
  monthStrOf,
  dayOfWeekOf,
  addDaysToDateStr,
} from './appDate.js';

test('appLiveTimeStr formats time in configured timezone', () => {
  // 12:00:00 UTC
  const fixedInstant = new Date('2026-09-23T12:00:00.000Z');

  // In Asia/Kolkata (UTC+5:30), 12:00:00 UTC is 17:30:00 (5:30:00 PM)
  const kolkataTime = appLiveTimeStr('Asia/Kolkata', fixedInstant, 'en-US', '12h');
  assert.match(kolkataTime, /05:30:00\s*PM/i);

  // In America/New_York (EDT, UTC-4), 12:00:00 UTC is 08:00:00 (8:00:00 AM)
  const nyTime = appLiveTimeStr('America/New_York', fixedInstant, 'en-US', '12h');
  assert.match(nyTime, /08:00:00\s*AM/i);

  // In Europe/London (BST, UTC+1), 12:00:00 UTC is 13:00:00 (1:00:00 PM)
  const londonTime = appLiveTimeStr('Europe/London', fixedInstant, 'en-US', '12h');
  assert.match(londonTime, /01:00:00\s*PM/i);
});

test('appLiveTimeStr respects the selected 12-hour or 24-hour preference', () => {
  const fixedInstant = new Date('2026-09-23T12:00:00.000Z');
  assert.match(appLiveTimeStr('Asia/Kolkata', fixedInstant, 'en-US', '12h'), /5:30:00\s*PM/i);
  assert.match(appLiveTimeStr('Asia/Kolkata', fixedInstant, 'en-US', '24h'), /17:30:00/);
});

test('appLiveTimeStr reflects configured timezone when it differs from browser timezone', () => {
  const fixedInstant = new Date('2026-09-23T12:00:00.000Z');

  // Asia/Kolkata and America/New_York differ by 9.5 hours
  const kolkataTime = appLiveTimeStr('Asia/Kolkata', fixedInstant, 'en-US', '12h');
  const nyTime = appLiveTimeStr('America/New_York', fixedInstant, 'en-US', '12h');

  assert.notStrictEqual(kolkataTime, nyTime);
  assert.match(kolkataTime, /05:30:00\s*PM/i);
  assert.match(nyTime, /08:00:00\s*AM/i);
});

test('appLiveTimeStr safely falls back to local browser time when timezone is null or undefined', () => {
  const fixedInstant = new Date('2026-09-23T12:00:00.000Z');
  const expectedLocal = fixedInstant.toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  });

  const nullResult = appLiveTimeStr(null, fixedInstant);
  const undefinedResult = appLiveTimeStr(undefined, fixedInstant);

  assert.strictEqual(nullResult, expectedLocal);
  assert.strictEqual(undefinedResult, expectedLocal);
});

test('appLiveTimeStr safely falls back when timezone string is invalid', () => {
  const fixedInstant = new Date('2026-09-23T12:00:00.000Z');
  const expectedLocal = fixedInstant.toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  });

  // Invalid timezone should not throw RangeError; should fallback gracefully
  const invalidResult = appLiveTimeStr('Invalid/Timezone_Name', fixedInstant);
  assert.strictEqual(invalidResult, expectedLocal);
});

test('existing appDate helper functions remain intact', () => {
  // Test monthStrOf
  assert.strictEqual(monthStrOf('2026-09-23'), '2026-09');

  // Test dayOfWeekOf: 2026-09-23 is Wednesday (3)
  assert.strictEqual(dayOfWeekOf('2026-09-23'), 3);

  // Test addDaysToDateStr
  assert.strictEqual(addDaysToDateStr('2026-09-23', 1), '2026-09-24');
  assert.strictEqual(addDaysToDateStr('2026-09-23', -1), '2026-09-22');

  // Test appTodayStr with null falls back without throwing
  const todayFallback = appTodayStr(null);
  assert.match(todayFallback, /^\d{4}-\d{2}-\d{2}$/);

  // Test appTodayStr with configured timezone
  const kolkataToday = appTodayStr('Asia/Kolkata');
  assert.match(kolkataToday, /^\d{4}-\d{2}-\d{2}$/);
});
