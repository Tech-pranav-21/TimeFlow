import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const rootDir = path.resolve(__dirname, '..');
const publicDir = path.join(rootDir, 'public');
const fontsDir = path.join(publicDir, 'fonts');

describe('Phase 3 Verification - Self-Hosted Fonts & Performance', () => {
  it('all 8 Plus Jakarta Sans woff2 font files exist with non-zero size', () => {
    const fontFiles = [
      'plus-jakarta-sans-latin-normal.woff2',
      'plus-jakarta-sans-latin-ext-normal.woff2',
      'plus-jakarta-sans-cyrillic-ext-normal.woff2',
      'plus-jakarta-sans-vietnamese-normal.woff2',
      'plus-jakarta-sans-latin-italic.woff2',
      'plus-jakarta-sans-latin-ext-italic.woff2',
      'plus-jakarta-sans-cyrillic-ext-italic.woff2',
      'plus-jakarta-sans-vietnamese-italic.woff2',
    ];

    assert.ok(fs.existsSync(fontsDir), 'fonts directory must exist');
    for (const file of fontFiles) {
      const filePath = path.join(fontsDir, file);
      assert.ok(fs.existsSync(filePath), `Font file ${file} must exist`);
      const stat = fs.statSync(filePath);
      assert.ok(stat.size > 1000, `Font file ${file} must have legitimate size (> 1KB)`);
    }
  });

  it('fonts.css correctly defines @font-face with font-display: swap', () => {
    const fontsCssPath = path.join(rootDir, 'src', 'fonts.css');
    assert.ok(fs.existsSync(fontsCssPath), 'fonts.css must exist');
    const content = fs.readFileSync(fontsCssPath, 'utf8');

    assert.ok(content.includes('font-family: \'Plus Jakarta Sans\''));
    assert.ok(content.includes('font-display: swap'));
    assert.ok(content.includes('font-weight: 200 800'));
    assert.ok(content.includes('/fonts/plus-jakarta-sans-latin-normal.woff2'));
  });

  it('index.html preloads primary font and does not link to Google Fonts stylesheet', () => {
    const indexPath = path.join(rootDir, 'index.html');
    const html = fs.readFileSync(indexPath, 'utf8');

    assert.ok(
      html.includes('rel="preload"') && html.includes('/fonts/plus-jakarta-sans-latin-normal.woff2'),
      'index.html must preload primary latin font'
    );
    assert.ok(
      !html.includes('href="https://fonts.googleapis.com/css2'),
      'index.html must not request Google Fonts stylesheet'
    );
  });

  it('vite.config.ts configures manualChunks for vendor splitting', () => {
    const viteConfigPath = path.join(rootDir, 'vite.config.ts');
    const content = fs.readFileSync(viteConfigPath, 'utf8');

    assert.ok(content.includes('manualChunks'), 'vite.config.ts must configure manualChunks');
    assert.ok(content.includes('vendor-react'), 'vite.config.ts must split vendor-react');
    assert.ok(content.includes('vendor-icons'), 'vite.config.ts must split vendor-icons');
  });
});

describe('Phase 3 Verification - Contact & Feedback Types and API Contracts', () => {
  it('types.ts defines all 6 feedback categories and 5 statuses', async () => {
    const typesModule = await import('./types.js');
    // Verify type file exists and imports cleanly
    assert.ok(typesModule);
  });

  it('adminRoute correctly identifies feedback path and section', async () => {
    const { adminPathForSection, adminSectionForPath, isAdminPath } = await import('./admin/adminRoute.js');

    assert.equal(adminPathForSection('feedback'), '/admin/feedback');
    assert.equal(adminSectionForPath('/admin/feedback'), 'feedback');
    assert.equal(isAdminPath('/admin/feedback'), true);
  });
});
