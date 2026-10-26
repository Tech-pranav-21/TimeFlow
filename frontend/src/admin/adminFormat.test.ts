import { test } from 'node:test';
import assert from 'node:assert/strict';
import { formatAccountAge } from './adminFormat.js';

const NOW = new Date('2026-09-25T12:00:00Z');

function daysAgo(n: number): string {
  return new Date(NOW.getTime() - n * 24 * 60 * 60 * 1000).toISOString();
}

test('created today reads "Today"', () => {
  assert.equal(formatAccountAge(daysAgo(0), NOW), 'Today');
});

test('created 1 day ago reads "1 day"', () => {
  assert.equal(formatAccountAge(daysAgo(1), NOW), '1 day');
});

test('created 5 days ago reads "5 days"', () => {
  assert.equal(formatAccountAge(daysAgo(5), NOW), '5 days');
});

test('created 29 days ago still reads in days', () => {
  assert.equal(formatAccountAge(daysAgo(29), NOW), '29 days');
});

test('created 30 days ago reads "1 month"', () => {
  assert.equal(formatAccountAge(daysAgo(30), NOW), '1 month');
});

test('created ~3 months ago reads "3 months"', () => {
  assert.equal(formatAccountAge(daysAgo(95), NOW), '3 months');
});

test('created 1 year ago reads "1 year"', () => {
  assert.equal(formatAccountAge(daysAgo(365), NOW), '1 year');
});

test('created 2 years ago reads "2 years"', () => {
  assert.equal(formatAccountAge(daysAgo(365 * 2 + 10), NOW), '2 years');
});
