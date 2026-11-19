import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const rootDir = path.resolve(__dirname, '..');
const publicDir = path.join(rootDir, 'public');

describe('Phase 1 Production Readiness Verification', () => {
  it('public directory contains all required icons, manifest, and robots.txt', () => {
    const requiredFiles = [
      'favicon.ico',
      'favicon.svg',
      'favicon-16x16.png',
      'favicon-32x32.png',
      'apple-touch-icon.png',
      'icon-192.png',
      'icon-512.png',
      'manifest.webmanifest',
      'robots.txt',
    ];

    for (const file of requiredFiles) {
      const fullPath = path.join(publicDir, file);
      assert.ok(fs.existsSync(fullPath), `Expected ${file} to exist in frontend/public`);
      const stat = fs.statSync(fullPath);
      assert.ok(stat.size > 0, `Expected ${file} to have non-zero size`);
    }
  });

  it('manifest.webmanifest has correct configuration and valid references', () => {
    const manifestPath = path.join(publicDir, 'manifest.webmanifest');
    const content = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));

    assert.equal(content.name, 'TimeFlow');
    assert.equal(content.short_name, 'TimeFlow');
    assert.ok(content.description && content.description.length > 10);
    assert.equal(content.start_url, '/');
    assert.equal(content.display, 'standalone');
    assert.equal(content.theme_color, '#4a54d8');
    assert.equal(content.background_color, '#ffffff');

    assert.ok(Array.isArray(content.icons), 'Manifest should have icons array');
    assert.ok(content.icons.length >= 4, 'Manifest should include multiple icon formats');

    for (const icon of content.icons) {
      assert.ok(icon.src.startsWith('/'), `Icon src must be absolute: ${icon.src}`);
      const filePath = path.join(publicDir, icon.src.replace(/^\//, ''));
      assert.ok(fs.existsSync(filePath), `Icon referenced in manifest does not exist: ${icon.src}`);
    }
  });

  it('robots.txt allows public pages and disallows private/sensitive areas', () => {
    const robotsPath = path.join(publicDir, 'robots.txt');
    const content = fs.readFileSync(robotsPath, 'utf8');

    assert.ok(content.includes('User-agent: *'), 'Must define User-agent: *');
    assert.ok(content.includes('Allow: /'), 'Must allow indexing of public root');
    assert.ok(content.includes('Disallow: /admin'), 'Must disallow admin area');
    assert.ok(content.includes('Disallow: /api'), 'Must disallow API endpoints');
    assert.ok(!content.includes('secret') && !content.includes('password'), 'Must not expose sensitive info');
  });

  it('index.html connects all favicon and manifest assets', () => {
    const indexPath = path.join(rootDir, 'index.html');
    const html = fs.readFileSync(indexPath, 'utf8');

    assert.ok(html.includes('href="/favicon.ico"'), 'Must link favicon.ico');
    assert.ok(html.includes('href="/favicon.svg"'), 'Must link favicon.svg');
    assert.ok(html.includes('href="/favicon-32x32.png"'), 'Must link favicon-32x32.png');
    assert.ok(html.includes('href="/favicon-16x16.png"'), 'Must link favicon-16x16.png');
    assert.ok(html.includes('href="/apple-touch-icon.png"'), 'Must link apple-touch-icon.png');
    assert.ok(html.includes('href="/manifest.webmanifest"'), 'Must link manifest.webmanifest');
  });

  it('vercel.json includes all required security and caching headers without breaking rewrites', () => {
    const vercelPath = path.join(rootDir, 'vercel.json');
    const vercelConfig = JSON.parse(fs.readFileSync(vercelPath, 'utf8'));

    assert.ok(Array.isArray(vercelConfig.headers), 'vercel.json must have headers array');
    assert.ok(Array.isArray(vercelConfig.rewrites), 'vercel.json must preserve rewrites');

    // Verify SPA rewrite is intact
    const spaRewrite = vercelConfig.rewrites.find((r: { source: string; destination: string }) => r.source === '/(.*)');
    assert.ok(spaRewrite, 'Must have SPA wildcard rewrite');
    assert.equal(spaRewrite.destination, '/index.html');

    // Find global headers
    const globalRule = vercelConfig.headers.find((r: { source: string }) => r.source === '/(.*)');
    assert.ok(globalRule, 'Must have global header rule for /(.*)');

    const headerMap = new Map<string, string>();
    for (const h of globalRule.headers) {
      headerMap.set(h.key.toLowerCase(), h.value);
    }

    assert.ok(headerMap.has('content-security-policy'), 'CSP header missing');
    assert.ok(headerMap.has('strict-transport-security'), 'HSTS header missing');
    assert.ok(headerMap.has('x-content-type-options'), 'X-Content-Type-Options missing');
    assert.equal(headerMap.get('x-content-type-options'), 'nosniff');
    assert.ok(headerMap.has('referrer-policy'), 'Referrer-Policy missing');
    assert.ok(headerMap.has('permissions-policy'), 'Permissions-Policy missing');
    assert.ok(headerMap.has('x-frame-options'), 'X-Frame-Options missing');

    const csp = headerMap.get('content-security-policy')!;
    assert.ok(csp.includes("default-src 'self'"), 'CSP must define default-src');
    assert.ok(csp.includes("script-src 'self' 'unsafe-inline'"), 'CSP must allow inline theme script');
    assert.ok(csp.includes('https://fonts.googleapis.com'), 'CSP must allow Google Fonts style');
    assert.ok(csp.includes('https://fonts.gstatic.com'), 'CSP must allow Google Fonts files');
    assert.ok(csp.includes("frame-ancestors 'none'"), 'CSP must include frame-ancestors none');
    assert.ok(csp.includes("connect-src 'self'") && csp.includes('https://*.onrender.com'), 'CSP must permit Render backend communication');

    // Verify default HTML caching rule (on /(.*) or explicit rule)
    const defaultCache = headerMap.get('cache-control');
    assert.ok(defaultCache && defaultCache.includes('max-age=0'), 'HTML / SPA paths must revalidate (max-age=0)');

    // Verify asset caching rules
    const assetRule = vercelConfig.headers.find((r: { source: string }) => r.source === '/assets/(.*)');
    assert.ok(assetRule, 'Must configure caching for /assets/(.*)');
    const assetCacheHeader = assetRule.headers.find((h: { key: string }) => h.key === 'Cache-Control');
    assert.ok(assetCacheHeader && assetCacheHeader.value.includes('immutable'), 'Assets should be immutable cached');
  });
});
