import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { normalizePathname, isHomeRoute, resolveAppRoute } from './appRoute.js';

describe('App Route Resolution & Normalization', () => {
  it('normalizes empty, null, or undefined paths to root /', () => {
    assert.equal(normalizePathname(''), '/');
    assert.equal(normalizePathname(null), '/');
    assert.equal(normalizePathname(undefined), '/');
    assert.equal(normalizePathname('   '), '/');
    assert.equal(normalizePathname('/'), '/');
  });

  it('normalizes repeated slashes and trailing slashes', () => {
    assert.equal(normalizePathname('///'), '/');
    assert.equal(normalizePathname('/admin/'), '/admin');
    assert.equal(normalizePathname('/admin/users/'), '/admin/users');
    assert.equal(normalizePathname('//dashboard///'), '/dashboard');
  });

  it('correctly identifies valid home routes', () => {
    assert.equal(isHomeRoute('/'), true);
    assert.equal(isHomeRoute(''), true);
    assert.equal(isHomeRoute('/index.html'), true);
    assert.equal(isHomeRoute('///'), true);

    assert.equal(isHomeRoute('/admin'), false);
    assert.equal(isHomeRoute('/dashboard'), false);
    assert.equal(isHomeRoute('/tasks'), false);
    assert.equal(isHomeRoute('/unknown'), false);
  });

  it('resolves admin routes strictly to admin', () => {
    assert.equal(resolveAppRoute('/admin'), 'admin');
    assert.equal(resolveAppRoute('/admin/'), 'admin');
    assert.equal(resolveAppRoute('/admin/login'), 'admin');
    assert.equal(resolveAppRoute('/admin/users'), 'admin');
    assert.equal(resolveAppRoute('/admin/audit-logs'), 'admin');
    assert.equal(resolveAppRoute('/admin/demos'), 'admin');
    assert.equal(resolveAppRoute('/admin/system-health'), 'admin');
    assert.equal(resolveAppRoute('/admin/settings'), 'admin');
    assert.equal(resolveAppRoute('/admin/users/123/activity'), 'admin');
    assert.equal(resolveAppRoute('/admin/anything-unrecognized'), 'admin');
  });

  it('resolves public root strictly to home', () => {
    assert.equal(resolveAppRoute('/'), 'home');
    assert.equal(resolveAppRoute(''), 'home');
    assert.equal(resolveAppRoute('/index.html'), 'home');
  });

  it('resolves non-admin word starting with admin to not-found', () => {
    assert.equal(resolveAppRoute('/administration'), 'not-found');
    assert.equal(resolveAppRoute('/admin-portal'), 'not-found');
  });

  it('resolves internal tabs or unknown paths to not-found', () => {
    // TimeFlow tabs are managed client-side in memory; hitting them as URLs directly displays 404
    assert.equal(resolveAppRoute('/dashboard'), 'not-found');
    assert.equal(resolveAppRoute('/timetable'), 'not-found');
    assert.equal(resolveAppRoute('/tasks'), 'not-found');
    assert.equal(resolveAppRoute('/tracking'), 'not-found');
    assert.equal(resolveAppRoute('/roadmap'), 'not-found');
    assert.equal(resolveAppRoute('/learning'), 'not-found');
    assert.equal(resolveAppRoute('/analytics'), 'not-found');
    assert.equal(resolveAppRoute('/profile'), 'not-found');
    assert.equal(resolveAppRoute('/settings'), 'not-found');
    assert.equal(resolveAppRoute('/404'), 'not-found');
    assert.equal(resolveAppRoute('/unknown/page'), 'not-found');
    assert.equal(resolveAppRoute('/random-slug-123'), 'not-found');
  });
});
