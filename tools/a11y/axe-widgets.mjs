#!/usr/bin/env node
// Runs axe-core (wcag2a, wcag2aa, wcag21aa) over every widget in the admin preview page.
// Usage: node axe-widgets.mjs [--base URL] [--urls /login,/x] [--types a,b] [--report-only]
// Env: A11Y_ADMIN_USER, A11Y_ADMIN_PASSWORD (admin Basic Auth), A11Y_BASE_URL (optional).
import { chromium } from 'playwright';
import AxeBuilder from '@axe-core/playwright';
import { readdirSync, existsSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const args = process.argv.slice(2);
const opt = (n) => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : undefined; };
const reportOnly = args.includes('--report-only');
const base = (opt('--base') || process.env.A11Y_BASE_URL || 'http://localhost:8080').replace(/\/$/, '');
const extraUrls = (opt('--urls') || '').split(',').map((s) => s.trim()).filter(Boolean);
const onlyTypes = (opt('--types') || '').split(',').map((s) => s.trim()).filter(Boolean);
const user = process.env.A11Y_ADMIN_USER;
const pass = process.env.A11Y_ADMIN_PASSWORD;
if (!user || !pass) { console.error('Set A11Y_ADMIN_USER and A11Y_ADMIN_PASSWORD.'); process.exit(2); }
const auth = 'Basic ' + Buffer.from(`${user}:${pass}`).toString('base64');

async function widgetTypes() {
  try {
    const r = await fetch(`${base}/api/admin/widget-types`, { headers: { Authorization: auth } });
    if (r.ok) return (await r.json()).map((w) => w.widgetType);
    console.warn(`widget-types API returned ${r.status}; falling back to repo dirs`);
  } catch (e) { console.warn(`widget-types API failed (${e.message}); falling back to repo dirs`); }
  const out = new Set();
  const walk = (root) => {
    if (!existsSync(root)) return;
    for (const d of readdirSync(root, { withFileTypes: true })) {
      if (!d.isDirectory() || d.name === 'node_modules' || d.name === 'build') continue;
      const p = join(root, d.name);
      if (p.endsWith(join('static', 'widgets'))) {
        for (const w of readdirSync(p, { withFileTypes: true })) if (w.isDirectory()) out.add(w.name);
      } else walk(p);
    }
  };
  walk(join(here, '..', '..', 'os'));
  walk(join(here, '..', '..', 'brands'));
  return [...out];
}

const types = (onlyTypes.length ? onlyTypes : await widgetTypes()).sort();
const targets = [
  ...types.map((t) => ({ name: t, path: `/dashboard/widget-preview?type=${encodeURIComponent(t)}`, selector: '#preview-widget' })),
  ...extraUrls.map((u) => ({ name: u, path: u, selector: 'body' })),
];
const variants = [];
for (const width of [1280, 390]) for (const scheme of ['light', 'dark']) variants.push({ width, scheme });

const browser = await chromium.launch();
const results = [];
for (const v of variants) {
  const ctx = await browser.newContext({
    viewport: { width: v.width, height: 900 },
    colorScheme: v.scheme,
    extraHTTPHeaders: { Authorization: auth },
  });
  for (const t of targets) {
    const page = await ctx.newPage();
    const row = { target: t.name, width: v.width, scheme: v.scheme, violations: [], error: null };
    try {
      await page.goto(base + t.path, { waitUntil: 'networkidle', timeout: 30000 });
      await page.waitForTimeout(500);
      const r = await new AxeBuilder({ page }).include(t.selector)
        .withTags(['wcag2a', 'wcag2aa', 'wcag21aa']).analyze();
      row.violations = r.violations.map((x) => ({
        id: x.id, impact: x.impact, help: x.help, helpUrl: x.helpUrl,
        nodes: x.nodes.map((n) => ({ target: n.target, html: n.html.slice(0, 200) })),
      }));
    } catch (e) { row.error = e.message.split('\n')[0]; }
    await page.close();
    results.push(row);
  }
  await ctx.close();
}
await browser.close();

const count = (row, imp) => row.violations.filter((x) => x.impact === imp).length;
console.log('\n' + 'TARGET'.padEnd(33) + ' ' + 'VIEW'.padEnd(12) + 'crit seri mod  minor');
for (const r of results) {
  console.log(r.target.padEnd(33) + ` ${String(r.width).padEnd(5)}${r.scheme.padEnd(7)}` +
    (r.error ? `ERROR ${r.error}` : ['critical', 'serious', 'moderate', 'minor'].map((i) => String(count(r, i)).padEnd(5)).join('')));
}
const blocking = results.filter((r) => count(r, 'serious') + count(r, 'critical') > 0);
const errors = results.filter((r) => r.error);
writeFileSync(join(here, 'report.json'), JSON.stringify({ base, generatedAt: new Date().toISOString(), results }, null, 2));
console.log(`\n${results.length} runs, ${blocking.length} with serious/critical, ${errors.length} errors. Wrote tools/a11y/report.json`);
if (!reportOnly && (blocking.length || errors.length)) process.exit(1);
