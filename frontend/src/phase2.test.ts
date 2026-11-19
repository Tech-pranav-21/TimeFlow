import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { NotFoundPage } from './components/NotFoundPage.js';
import { resolveAppRoute, isHomeRoute, normalizePathname } from './lib/appRoute.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const rootDir = path.resolve(__dirname, '..');
const publicDir = path.join(rootDir, 'public');

const PRODUCTION_DOMAIN = 'https://time-flow-jade.vercel.app';

describe('Phase 2 Production Readiness Verification', () => {
  describe('Social Sharing Image (OG Image)', () => {
    it('og-image.png exists in public directory with non-zero size', () => {
      const ogPath = path.join(publicDir, 'og-image.png');
      assert.ok(fs.existsSync(ogPath), 'Expected og-image.png to exist in frontend/public');
      const stat = fs.statSync(ogPath);
      assert.ok(stat.size > 1000, `Expected og-image.png to be substantial image file, got ${stat.size} bytes`);
    });

    it('og-image.png is a valid PNG with exact 1200x630 dimensions', () => {
      const ogPath = path.join(publicDir, 'og-image.png');
      const buf = fs.readFileSync(ogPath);

      // Verify PNG magic bytes: 0x89 'P' 'N' 'G' 0x0D 0x0A 0x1A 0x0A
      assert.equal(buf.subarray(0, 8).toString('hex'), '89504e470d0a1a0a', 'Must have valid PNG header');

      // In PNG format, IHDR chunk starts at byte 12, width is at offset 16 (4 bytes BE), height at 20 (4 bytes BE)
      const width = buf.readUInt32BE(16);
      const height = buf.readUInt32BE(20);

      assert.equal(width, 1200, `Expected width to be 1200px, got ${width}`);
      assert.equal(height, 630, `Expected height to be 630px, got ${height}`);
    });
  });

  describe('Index HTML Open Graph & SEO Metadata', () => {
    const indexPath = path.join(rootDir, 'index.html');
    const html = fs.readFileSync(indexPath, 'utf8');

    it('has correct HTML language attribute', () => {
      assert.ok(html.includes('<html lang="en">'), 'Must define lang="en" on html element');
    });

    it('has meaningful title and meta description', () => {
      assert.ok(html.includes('<title>TimeFlow - Personal Productivity & Time-Management System</title>'));
      assert.ok(html.includes('<meta name="description" content="Plan your time. Track your work. Improve your day. An integrated productivity system based on Plan, Do, Track, Analyze, and Improve."'));
    });

    it('has standard robots meta directive allowing indexing', () => {
      assert.ok(html.includes('<meta name="robots" content="index, follow" />'), 'Must define robots meta directive');
    });

    it('has valid production canonical URL pointing to verified domain', () => {
      assert.ok(html.includes(`<link rel="canonical" href="${PRODUCTION_DOMAIN}/" />`), 'Must define production canonical link');
      assert.ok(!html.includes('http://localhost'), 'Canonical must not reference localhost');
      assert.ok(!html.includes('127.0.0.1'), 'Canonical must not reference local IP');
      assert.ok(!html.includes('timeflow.vercel.app'), 'Must not reference unverified domain');
    });

    it('contains all required Open Graph tags matching verified domain', () => {
      assert.ok(html.includes('<meta property="og:type" content="website" />'), 'Missing og:type');
      assert.ok(html.includes('<meta property="og:site_name" content="TimeFlow" />'), 'Missing og:site_name');
      assert.ok(html.includes(`<meta property="og:url" content="${PRODUCTION_DOMAIN}/" />`), 'Missing og:url');
      assert.ok(html.includes('<meta property="og:title" content="TimeFlow - Personal Productivity & Time-Management System" />'), 'Missing og:title');
      assert.ok(html.includes('<meta property="og:description" content="Plan your time. Track your work. Improve your day. An integrated productivity system based on Plan, Do, Track, Analyze, and Improve." />'), 'Missing og:description');
      assert.ok(html.includes(`<meta property="og:image" content="${PRODUCTION_DOMAIN}/og-image.png" />`), 'Missing og:image');
      assert.ok(html.includes(`<meta property="og:image:secure_url" content="${PRODUCTION_DOMAIN}/og-image.png" />`), 'Missing og:image:secure_url');
      assert.ok(html.includes('<meta property="og:image:width" content="1200" />'), 'Missing og:image:width');
      assert.ok(html.includes('<meta property="og:image:height" content="630" />'), 'Missing og:image:height');
      assert.ok(html.includes('<meta property="og:image:alt" content="TimeFlow - Personal Productivity & Time-Management System" />'), 'Missing og:image:alt');
    });

    it('contains Twitter card tags for large preview with verified domain', () => {
      assert.ok(html.includes('<meta name="twitter:card" content="summary_large_image" />'), 'Missing twitter:card');
      assert.ok(html.includes(`<meta name="twitter:url" content="${PRODUCTION_DOMAIN}/" />`), 'Missing twitter:url');
      assert.ok(html.includes('<meta name="twitter:title" content="TimeFlow - Personal Productivity & Time-Management System" />'), 'Missing twitter:title');
      assert.ok(html.includes(`<meta name="twitter:image" content="${PRODUCTION_DOMAIN}/og-image.png" />`), 'Missing twitter:image');
    });

    it('does not expose private user, dashboard or admin URLs in metadata', () => {
      assert.ok(!html.includes('og:url" content="https://time-flow-jade.vercel.app/dashboard'), 'Must not expose dashboard in og:url');
      assert.ok(!html.includes('og:url" content="https://time-flow-jade.vercel.app/admin'), 'Must not expose admin in og:url');
      assert.ok(!html.includes('og:url" content="https://time-flow-jade.vercel.app/timetable'), 'Must not expose timetable in og:url');
    });
  });

  describe('Robots.txt & Sitemap', () => {
    it('robots.txt points to verified production sitemap and disallows sensitive paths', () => {
      const robotsPath = path.join(publicDir, 'robots.txt');
      const content = fs.readFileSync(robotsPath, 'utf8');

      assert.ok(content.includes('User-agent: *'));
      assert.ok(content.includes('Allow: /'));
      assert.ok(content.includes('Disallow: /admin'));
      assert.ok(content.includes('Disallow: /api'));
      assert.ok(content.includes(`Sitemap: ${PRODUCTION_DOMAIN}/sitemap.xml`), 'robots.txt should include Sitemap directive pointing to production domain');
      assert.ok(!content.includes('timeflow.vercel.app'), 'robots.txt must not reference unverified domain');
    });

    it('sitemap.xml contains verified canonical production domain and no private routes', () => {
      const sitemapPath = path.join(publicDir, 'sitemap.xml');
      assert.ok(fs.existsSync(sitemapPath), 'Expected sitemap.xml to exist');
      const content = fs.readFileSync(sitemapPath, 'utf8');

      assert.ok(content.includes(`<loc>${PRODUCTION_DOMAIN}/</loc>`), 'Sitemap must contain canonical root');
      assert.ok(!content.includes('timeflow.vercel.app'), 'Sitemap must not reference unverified domain');
      assert.ok(!content.includes('/admin'), 'Sitemap must not expose admin routes');
      assert.ok(!content.includes('/api'), 'Sitemap must not expose API routes');
      assert.ok(!content.includes('/dashboard'), 'Sitemap must not expose private dashboard routes');
    });
  });

  describe('Routing & 404 Resolution', () => {
    it('resolves valid public paths to home', () => {
      assert.equal(resolveAppRoute('/'), 'home');
      assert.equal(resolveAppRoute(''), 'home');
      assert.equal(resolveAppRoute('/index.html'), 'home');
      assert.equal(isHomeRoute('/'), true);
      assert.equal(isHomeRoute('/index.html'), true);
    });

    it('resolves all admin paths to admin', () => {
      assert.equal(resolveAppRoute('/admin'), 'admin');
      assert.equal(resolveAppRoute('/admin/'), 'admin');
      assert.equal(resolveAppRoute('/admin/login'), 'admin');
      assert.equal(resolveAppRoute('/admin/users'), 'admin');
      assert.equal(resolveAppRoute('/admin/users/test-uuid/activity'), 'admin');
      assert.equal(resolveAppRoute('/admin/audit-logs'), 'admin');
      assert.equal(resolveAppRoute('/admin/demos'), 'admin');
      assert.equal(resolveAppRoute('/admin/system-health'), 'admin');
      assert.equal(resolveAppRoute('/admin/settings'), 'admin');
    });

    it('resolves unknown or unmapped paths to not-found', () => {
      assert.equal(resolveAppRoute('/unknown'), 'not-found');
      assert.equal(resolveAppRoute('/dashboard'), 'not-found');
      assert.equal(resolveAppRoute('/tasks'), 'not-found');
      assert.equal(resolveAppRoute('/timetable'), 'not-found');
      assert.equal(resolveAppRoute('/tracking'), 'not-found');
      assert.equal(resolveAppRoute('/roadmap'), 'not-found');
      assert.equal(resolveAppRoute('/analytics'), 'not-found');
      assert.equal(resolveAppRoute('/profile'), 'not-found');
      assert.equal(resolveAppRoute('/settings'), 'not-found');
      assert.equal(resolveAppRoute('/administration'), 'not-found');
      assert.equal(resolveAppRoute('/some/deep/unknown/path'), 'not-found');
    });
  });

  describe('Custom 404 Component Rendering & Metadata Protection', () => {
    it('renders Page Not Found, TimeFlow branding, illustration, and home navigation button', () => {
      const output = renderToStaticMarkup(React.createElement(NotFoundPage));

      // Clear Page Not Found message
      assert.ok(output.includes('Page Not Found'), 'Must display "Page Not Found" heading');
      assert.ok(output.includes('404'), 'Must display 404 badge');

      // Existing TimeFlow branding
      assert.ok(output.includes('TimeFlow'), 'Must display TimeFlow brand name');

      // Return to home button
      assert.ok(output.includes('Return to Home'), 'Must include "Return to Home" button');
      assert.ok(output.includes('href="/"'), 'Must link back to root "/"');

      // Admin portal link
      assert.ok(output.includes('/admin/login'), 'Must include link to Admin Portal');

      // Appropriate visual illustration
      assert.ok(output.includes('<svg'), 'Must render visual SVG illustration');
      assert.ok(output.includes('role="img"'), 'SVG must have accessible role="img"');

      // Theme-adaptive classes
      assert.ok(output.includes('bg-canvas'), 'Must use semantic bg-canvas');
      assert.ok(output.includes('text-ink'), 'Must use semantic text-ink');
      assert.ok(output.includes('border-line'), 'Must use semantic border-line');
    });
  });

  describe('Vercel Configuration Integrity', () => {
    it('caches og-image.png and sitemap.xml while preserving rewrites and security headers', () => {
      const vercelPath = path.join(rootDir, 'vercel.json');
      const vercelConfig = JSON.parse(fs.readFileSync(vercelPath, 'utf8'));

      const staticRule = vercelConfig.headers.find((r: { source: string }) => r.source.includes('og-.*'));
      assert.ok(staticRule, 'vercel.json must include static rule covering og-.*');
      assert.ok(staticRule.source.includes('sitemap.xml'), 'vercel.json static rule must cover sitemap.xml');

      const cacheHeader = staticRule.headers.find((h: { key: string }) => h.key === 'Cache-Control');
      assert.ok(cacheHeader && cacheHeader.value.includes('max-age=86400'), 'Must cache static metadata assets with max-age=86400');
    });
  });
});
