import { test } from 'node:test';
import assert from 'node:assert/strict';
import { isAdminPath } from './adminRoute.js';

test('matches the bare /admin path', () => {
  assert.equal(isAdminPath('/admin'), true);
});

test('matches /admin/login and other admin subpaths', () => {
  assert.equal(isAdminPath('/admin/login'), true);
  assert.equal(isAdminPath('/admin/anything/else'), true);
});

test('does not match the normal app root', () => {
  assert.equal(isAdminPath('/'), false);
});

test('does not match a path that merely starts with "admin" as a word, not a segment', () => {
  assert.equal(isAdminPath('/administration'), false);
});

test('does not match an unrelated path', () => {
  assert.equal(isAdminPath('/tasks'), false);
});

// ---- Stage 5: admin sections ----------------------------------------------------------------

import { adminPathForSection, adminSectionForPath, isPlainLeftClick } from './adminRoute.js';

test('the bare /admin path is the Dashboard (the default section after signing in)', () => {
  assert.equal(adminSectionForPath('/admin'), 'dashboard');
});

test('/admin/users is User Management', () => {
  assert.equal(adminSectionForPath('/admin/users'), 'users');
  assert.equal(adminSectionForPath('/admin/users/'), 'users');
});

test('the login path and unrecognised admin paths fall back to the Dashboard', () => {
  assert.equal(adminSectionForPath('/admin/login'), 'dashboard');
  assert.equal(adminSectionForPath('/admin/anything/else'), 'dashboard');
});

test('a path that merely starts with "/admin/users" as a word prefix is not User Management', () => {
  assert.equal(adminSectionForPath('/admin/usersettings'), 'dashboard');
});

test('each section maps to its own path, and the mapping round-trips', () => {
  assert.equal(adminPathForSection('dashboard'), '/admin');
  assert.equal(adminPathForSection('users'), '/admin/users');
  assert.equal(adminSectionForPath(adminPathForSection('dashboard')), 'dashboard');
  assert.equal(adminSectionForPath(adminPathForSection('users')), 'users');
  assert.equal(isAdminPath(adminPathForSection('dashboard')), true);
  assert.equal(isAdminPath(adminPathForSection('users')), true);
});

test('an ordinary left click on a navigation link is intercepted to switch section in place', () => {
  assert.equal(isPlainLeftClick({ button: 0, metaKey: false, ctrlKey: false, shiftKey: false, altKey: false }), true);
});

test('modified or non-primary clicks are left to the browser (open in new tab / window)', () => {
  const base = { button: 0, metaKey: false, ctrlKey: false, shiftKey: false, altKey: false };
  assert.equal(isPlainLeftClick({ ...base, ctrlKey: true }), false);
  assert.equal(isPlainLeftClick({ ...base, metaKey: true }), false);
  assert.equal(isPlainLeftClick({ ...base, shiftKey: true }), false);
  assert.equal(isPlainLeftClick({ ...base, altKey: true }), false);
  assert.equal(isPlainLeftClick({ ...base, button: 1 }), false); // middle click
  assert.equal(isPlainLeftClick({ ...base, button: 2 }), false); // right click
});

// ---- Stage 6: the User Activity page URL --------------------------------------------------------

import { adminUserActivityPath, adminUserIdForActivityPath } from './adminRoute.js';

const USER_ID = '123e4567-e89b-12d3-a456-426614174000';

test('the activity URL for a user is /admin/users/{id}/activity', () => {
  assert.equal(adminUserActivityPath(USER_ID), `/admin/users/${USER_ID}/activity`);
});

test('the user id is read back from an activity URL, with or without a trailing slash', () => {
  assert.equal(adminUserIdForActivityPath(`/admin/users/${USER_ID}/activity`), USER_ID);
  assert.equal(adminUserIdForActivityPath(`/admin/users/${USER_ID}/activity/`), USER_ID);
});

test('an uppercase id in a pasted link is normalised to lowercase', () => {
  assert.equal(adminUserIdForActivityPath(`/admin/users/${USER_ID.toUpperCase()}/activity`), USER_ID);
});

test('the URL built for a user round-trips back to that same user', () => {
  assert.equal(adminUserIdForActivityPath(adminUserActivityPath(USER_ID)), USER_ID);
});

test('paths that are not an activity URL name no user', () => {
  for (const path of [
    '/admin',
    '/admin/users',
    '/admin/users/',
    '/admin/login',
    `/admin/users/${USER_ID}`,
    `/admin/users/${USER_ID}/activity/extra`,
    `/admin/users/${USER_ID}/ban`,
    `/users/${USER_ID}/activity`,
    `/admin/users/${USER_ID}x/activity`,
  ]) {
    assert.equal(adminUserIdForActivityPath(path), null, path);
  }
});

test('a malformed id never names a user, so no request can be made for it', () => {
  assert.equal(adminUserIdForActivityPath('/admin/users/not-a-uuid/activity'), null);
  assert.equal(adminUserIdForActivityPath('/admin/users/123/activity'), null);
  assert.equal(adminUserIdForActivityPath('/admin/users/../activity'), null);
});

test('an activity URL is still part of the Users section (so the Users tab stays current)', () => {
  assert.equal(adminSectionForPath(adminUserActivityPath(USER_ID)), 'users');
});

// ---- TIMEFLOW-FIX-30 Stage 7: the Audit Logs section ----------------------------------------------

test('/admin/audit-logs is the Audit Logs section, with or without a trailing slash', () => {
  assert.equal(adminSectionForPath('/admin/audit-logs'), 'audit-logs');
  assert.equal(adminSectionForPath('/admin/audit-logs/'), 'audit-logs');
});

test('a path that merely starts with "/admin/audit-logs" as a word prefix is not the Audit Logs section', () => {
  assert.equal(adminSectionForPath('/admin/audit-logs-old'), 'dashboard');
  assert.equal(adminSectionForPath('/admin/audit'), 'dashboard');
});

test('the Audit Logs section maps to its own path, and the mapping round-trips', () => {
  assert.equal(adminPathForSection('audit-logs'), '/admin/audit-logs');
  assert.equal(adminSectionForPath(adminPathForSection('audit-logs')), 'audit-logs');
  assert.equal(isAdminPath(adminPathForSection('audit-logs')), true);
});

test('adding Audit Logs left the other sections and their paths exactly as they were', () => {
  assert.equal(adminPathForSection('dashboard'), '/admin');
  assert.equal(adminPathForSection('users'), '/admin/users');
  assert.equal(adminSectionForPath('/admin'), 'dashboard');
  assert.equal(adminSectionForPath('/admin/users'), 'users');
  assert.equal(adminSectionForPath('/admin/users/123e4567-e89b-12d3-a456-426614174000/activity'), 'users');
});

// ---- TIMEFLOW-FIX-30 Stage 8: the Demos section ----------------------------------------------------

test('/admin/demos is the Demos section, with or without a trailing slash', () => {
  assert.equal(adminSectionForPath('/admin/demos'), 'demos');
  assert.equal(adminSectionForPath('/admin/demos/'), 'demos');
});

test('a path that merely starts with "/admin/demos" as a word prefix is not the Demos section', () => {
  assert.equal(adminSectionForPath('/admin/demos-old'), 'dashboard');
  assert.equal(adminSectionForPath('/admin/demo'), 'dashboard');
});

test('the Demos section maps to its own path, and the mapping round-trips', () => {
  assert.equal(adminPathForSection('demos'), '/admin/demos');
  assert.equal(adminSectionForPath(adminPathForSection('demos')), 'demos');
  assert.equal(isAdminPath(adminPathForSection('demos')), true);
});

test('adding Demos left every other section and its path exactly as it was', () => {
  assert.equal(adminPathForSection('dashboard'), '/admin');
  assert.equal(adminPathForSection('users'), '/admin/users');
  assert.equal(adminPathForSection('audit-logs'), '/admin/audit-logs');
  assert.equal(adminSectionForPath('/admin/audit-logs'), 'audit-logs');
  assert.equal(adminSectionForPath('/admin/users/123e4567-e89b-12d3-a456-426614174000/activity'), 'users');
});

// ---- Stage 9: System Health ---------------------------------------------------------------------

test('/admin/system-health is the System Health section, with or without a trailing slash', () => {
  assert.equal(adminSectionForPath('/admin/system-health'), 'system-health');
  assert.equal(adminSectionForPath('/admin/system-health/'), 'system-health');
  assert.equal(isAdminPath('/admin/system-health'), true);
});

test('System Health maps to its own path and the mapping round-trips', () => {
  assert.equal(adminPathForSection('system-health'), '/admin/system-health');
  assert.equal(adminSectionForPath(adminPathForSection('system-health')), 'system-health');
});

test('a path that merely starts with "/admin/system-health" as a word prefix is not System Health', () => {
  assert.equal(adminSectionForPath('/admin/system-healthy'), 'dashboard');
  assert.equal(adminSectionForPath('/admin/system'), 'dashboard');
});

test('every other section still maps exactly as before', () => {
  assert.equal(adminSectionForPath('/admin'), 'dashboard');
  assert.equal(adminSectionForPath('/admin/users'), 'users');
  assert.equal(adminSectionForPath('/admin/demos'), 'demos');
  assert.equal(adminSectionForPath('/admin/audit-logs'), 'audit-logs');
  assert.equal(adminSectionForPath('/admin/login'), 'dashboard');
  assert.equal(adminPathForSection('dashboard'), '/admin');
  assert.equal(adminPathForSection('users'), '/admin/users');
  assert.equal(adminPathForSection('demos'), '/admin/demos');
  assert.equal(adminPathForSection('audit-logs'), '/admin/audit-logs');
});

// ---- Stage 10: Settings -------------------------------------------------------------------------

test('/admin/settings is the Settings section, with or without a trailing slash', () => {
  assert.equal(adminSectionForPath('/admin/settings'), 'settings');
  assert.equal(adminSectionForPath('/admin/settings/'), 'settings');
  assert.equal(isAdminPath('/admin/settings'), true);
});

test('Settings maps to its own path and the mapping round-trips', () => {
  assert.equal(adminPathForSection('settings'), '/admin/settings');
  assert.equal(adminSectionForPath(adminPathForSection('settings')), 'settings');
});

test('a path that merely starts with "/admin/settings" as a word prefix is not Settings', () => {
  assert.equal(adminSectionForPath('/admin/settingsx'), 'dashboard');
  assert.equal(adminSectionForPath('/admin/setting'), 'dashboard');
});

test('adding Settings left every other section and its path exactly as it was', () => {
  assert.equal(adminSectionForPath('/admin'), 'dashboard');
  assert.equal(adminSectionForPath('/admin/users'), 'users');
  assert.equal(adminSectionForPath('/admin/demos'), 'demos');
  assert.equal(adminSectionForPath('/admin/audit-logs'), 'audit-logs');
  assert.equal(adminSectionForPath('/admin/system-health'), 'system-health');
  assert.equal(adminPathForSection('dashboard'), '/admin');
  assert.equal(adminPathForSection('users'), '/admin/users');
  assert.equal(adminPathForSection('demos'), '/admin/demos');
  assert.equal(adminPathForSection('audit-logs'), '/admin/audit-logs');
  assert.equal(adminPathForSection('system-health'), '/admin/system-health');
});
