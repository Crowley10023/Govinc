// Opt-in Lighthouse run (accessibility + best-practices) over the key pages of a running Govinc instance, in the light and the dark theme.
//
//   cd e2e
//   $env:E2E_BASE_URL = 'http://127.0.0.1:8099'     # dev instance with the dev seed, see README.md
//   npm run lighthouse
//
// Environment: E2E_BASE_URL, E2E_USER / E2E_PASSWORD (default admin / admin),
//   LH_THEMES      comma separated, default "light,dark"
//   LH_ONLY        regular expression: only pages whose name or path matches
//   LH_CATEGORIES  default "accessibility,best-practices"
//   LH_OUT         output folder, default ./lighthouse-results (summary.json, summary.md, one report JSON per page and theme)
//   LH_PORT        remote debugging port of the browser, default 9339
//
// The browser is the Playwright Chromium (`npm run install-browsers`): it is started with a persistent profile so that the
// session cookie and the theme preference (localStorage "gx.theme.v1") are shared with Lighthouse, which drives the same
// browser through puppeteer-core (a dependency of lighthouse). Nothing is written outside LH_OUT.
import { chromium } from '@playwright/test';
import lighthouse, { startFlow } from 'lighthouse';
import puppeteer from 'puppeteer-core';
import fs from 'node:fs';
import path from 'node:path';

const BASE = (process.env.E2E_BASE_URL || 'http://127.0.0.1:8099').replace(/\/$/, '');
const USER = process.env.E2E_USER || 'admin';
const PASSWORD = process.env.E2E_PASSWORD || 'admin';
const THEMES = (process.env.LH_THEMES || 'light,dark').split(',').map((s) => s.trim()).filter(Boolean);
const CATEGORIES = (process.env.LH_CATEGORIES || 'accessibility,best-practices').split(',').map((s) => s.trim());
const ONLY = process.env.LH_ONLY ? new RegExp(process.env.LH_ONLY, 'i') : null;
const OUT = path.resolve(process.env.LH_OUT || 'lighthouse-results');
const PORT = Number(process.env.LH_PORT || 9339);
const THEME_KEY = 'gx.theme.v1';

const PUBLIC_PAGES = [
  { name: 'login', path: '/login' },
  { name: 'assessment-direct (token entry)', path: '/assessment-direct' },
];

const PAGES = [
  { name: 'landing', path: '/' },
  { name: 'assessment list', path: '/assessment/list' },
  { name: 'assessment details (open)', path: '/assessment/1' },
  { name: 'assessment details (review)', path: '/assessment/2' },
  { name: 'assessment create', path: '/assessment/create' },
  { name: 'assessment URLs', path: '/assessment-urls-list' },
  { name: 'assessment stereotypes', path: '/assessment-stereotype/list' },
  { name: 'org units', path: '/orgunits/list' },
  { name: 'org unit create', path: '/orgunits/create' },
  { name: 'org tree', path: '/orgunits/tree-view/1' },
  { name: 'org services', path: '/orgservices/list' },
  { name: 'security catalogs', path: '/security-catalog/list' },
  { name: 'security controls', path: '/security-control/list' },
  { name: 'security control create', path: '/security-control/create' },
  { name: 'security domains', path: '/security-control-domain/list' },
  { name: 'security capabilities', path: '/security-capability/list' },
  { name: 'maturity models', path: '/maturitymodel/list' },
  { name: 'maturity answers', path: '/maturityanswer/list' },
  { name: 'compliance checks', path: '/compliance/checks' },
  { name: 'capability reports', path: '/capability-report/list' },
  { name: 'governance projects', path: '/governance/projects' },
  { name: 'governance tasks', path: '/governance/tasks' },
  { name: 'deviation analysis', path: '/governance/deviation-analysis' },
  { name: 'org unit reporting', path: '/reporting/org-unit' },
  { name: 'assessment compare', path: '/reporting/compare' },
  { name: 'statistics', path: '/statistics' },
  { name: 'users', path: '/users' },
  { name: 'config general', path: '/config/general' },
  { name: 'config layout', path: '/config/layout' },
  { name: 'config OpenAI', path: '/config/openai' },
  { name: 'config database', path: '/config/database' },
  { name: 'config e-mail', path: '/config/email' },
  { name: 'config authentication', path: '/admin/auth-config' },
];

async function login(page) {
  await page.goto(`${BASE}/login?lang=en`);
  await page.locator('#username').fill(USER);
  await page.locator('#password').fill(PASSWORD);
  await page.locator('form.gx-form button[type="submit"]').click();
  await page.waitForURL((url) => !url.pathname.startsWith('/login'));
}

/** Failed (score < 1) weighted audits per category with a few offending nodes. */
function summarise(lhr) {
  const result = { scores: {}, failed: [] };
  for (const [id, category] of Object.entries(lhr.categories)) {
    result.scores[id] = category.score === null ? null : Math.round(category.score * 100);
    for (const ref of category.auditRefs) {
      const audit = lhr.audits[ref.id];
      if (!audit || ref.weight === 0 || ['notApplicable', 'manual', 'informative'].includes(audit.scoreDisplayMode)) continue;
      if (audit.score === null || audit.score >= 1) continue;
      const items = (audit.details && audit.details.items) || [];
      const nodes = items.map((item) => (item.node && (item.node.selector || item.node.snippet)) || item.url || '').filter(Boolean).slice(0, 4);
      result.failed.push({ category: id, id: audit.id, title: audit.title, items: items.length, nodes });
    }
  }
  return result;
}

const slug = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');

const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
async function click(page, selector) {
  await page.waitForSelector(selector, { visible: true, timeout: 15000 });
  await page.click(selector);
  await pause(400);
}
const openUserMenu = (page) => click(page, 'button[aria-controls="gxUserMenu"]');

// Interaction states (Lighthouse snapshot mode): dialogs, menus and tabs are audited while they are open.
const STATES = [
  { name: 'state: assessment, all domains expanded', path: '/assessment/1', setup: (p) => click(p, '#expand-collapse-all-btn') },
  { name: 'state: assessment, details tab', path: '/assessment/1', setup: (p) => click(p, '#tab-details') },
  { name: 'state: assessment, results tab', path: '/assessment/1', setup: async (p) => { await click(p, '#tab-results'); await pause(1200); } },
  { name: 'state: assessment, e-mail dialog', path: '/assessment/1', setup: (p) => click(p, '#send-email-btn') },
  { name: 'state: assessment, import dialog', path: '/assessment/1', setup: (p) => click(p, '#assessment-import-btn') },
  { name: 'state: assessment, wizard dialog', path: '/assessment/1', setup: async (p) => { await click(p, '#assessment-wizard-btn'); await pause(1000); } },
  { name: 'state: assessment, rename dialog', path: '/assessment/1', setup: async (p) => { await click(p, '#tab-details'); await click(p, '#assessment-rename-btn'); } },
  { name: 'state: assessment, delete confirm', path: '/assessment/1', setup: (p) => click(p, '#deleteAssessmentForm button[type="submit"]') },
  { name: 'state: command palette', path: '/', setup: async (p) => { await p.keyboard.down('Control'); await p.keyboard.press('k'); await p.keyboard.up('Control'); await pause(400); } },
  { name: 'state: mega menu open', path: '/', setup: (p) => click(p, '#gxAppbar .gx-nav [data-gx-toggle]') },
  { name: 'state: user menu open', path: '/', setup: (p) => openUserMenu(p) },
  { name: 'state: language menu open', path: '/', setup: (p) => click(p, 'button[aria-controls="gxLangMenu"]') },
  { name: 'state: personal settings dialog', path: '/', setup: async (p) => { await openUserMenu(p); await click(p, '#personalSettingsOpen'); await pause(600); } },
  { name: 'state: governance create task dialog', path: '/governance/tasks', setup: (p) => click(p, '[data-gx-task-create]') },
  { name: 'state: security controls import wizard', path: '/security-control/list', setup: (p) => click(p, '#importBtn') },
  { name: 'state: org unit picker', path: '/assessment/create', setup: async (p) => { await click(p, '#openOrgUnitModal'); await pause(800); } },
  { name: 'state: org tree edit dialog', path: '/orgunits/tree-view/1', setup: async (p) => { await p.waitForSelector('#orgTreeActions .gx-ot-btn--edit', { timeout: 15000 }); await click(p, '#orgTreeActions .gx-ot-btn--edit'); await pause(1000); } },
];

async function main() {
  fs.rmSync(OUT, { recursive: true, force: true });
  fs.mkdirSync(OUT, { recursive: true });
  const context = await chromium.launchPersistentContext(path.join(OUT, '.profile'), {
    headless: true,
    viewport: { width: 1350, height: 940 },
    args: [`--remote-debugging-port=${PORT}`],
  });
  const driver = await context.newPage();
  const browser = await puppeteer.connect({ browserURL: `http://127.0.0.1:${PORT}`, defaultViewport: null });
  const results = [];

  async function audit(pages, theme) {
    for (const entry of pages) {
      if (ONLY && !ONLY.test(entry.name) && !ONLY.test(entry.path)) continue;
      // the theme preference lives in localStorage of the origin; Lighthouse keeps it (disableStorageReset)
      await driver.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded' });
      await driver.evaluate(([key, value]) => localStorage.setItem(key, value), [THEME_KEY, theme]);
      const page = await browser.newPage();
      try {
        const run = await lighthouse(BASE + entry.path, {
          output: 'json', logLevel: 'error',
          onlyCategories: CATEGORIES, disableStorageReset: true, throttlingMethod: 'provided',
          formFactor: 'desktop', screenEmulation: { mobile: false, width: 1350, height: 940, deviceScaleFactor: 1, disabled: false },
        }, undefined, page);
        const summary = summarise(run.lhr);
        const finalPath = new URL(run.lhr.finalDisplayedUrl).pathname;
        // proves that the preference reached the page (the audited document is still loaded in the tab)
        const applied = await page.evaluate(() => document.documentElement.getAttribute('data-gx-theme')).catch(() => null);
        results.push({ name: entry.name, path: entry.path, finalPath, theme, appliedTheme: applied, runtimeError: run.lhr.runtimeError && run.lhr.runtimeError.message, ...summary });
        fs.writeFileSync(path.join(OUT, `${slug(entry.name)}-${theme}.json`), JSON.stringify(run.lhr));
        const scores = Object.entries(summary.scores).map(([k, v]) => `${k}=${v}`).join(' ');
        const failed = summary.failed.length ? `  FAILED: ${summary.failed.map((f) => `${f.id}(${f.items})`).join(', ')}` : '';
        const moved = finalPath !== entry.path && !entry.path.startsWith('/assessment-direct/') ? `  (ended on ${finalPath})` : '';
        const wrongTheme = applied !== theme ? `  THEME NOT APPLIED (data-gx-theme=${applied})` : '';
        console.log(`${theme.padEnd(5)} ${entry.name.padEnd(34)} ${scores}${failed}${moved}${wrongTheme}`);
      } catch (error) {
        results.push({ name: entry.name, path: entry.path, theme, error: String((error && error.message) || error), scores: {}, failed: [] });
        console.log(`${theme.padEnd(5)} ${entry.name.padEnd(34)} ERROR ${(error && error.message) || error}`);
      } finally {
        await page.close().catch(() => undefined);
      }
    }
  }

  async function snapshots(states, theme) {
    for (const entry of states) {
      if (ONLY && !ONLY.test(entry.name) && !ONLY.test(entry.path)) continue;
      await driver.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded' });
      await driver.evaluate(([key, value]) => localStorage.setItem(key, value), [THEME_KEY, theme]);
      const page = await browser.newPage();
      try {
        await page.goto(BASE + entry.path, { waitUntil: 'networkidle2', timeout: 60000 }).catch(() => undefined);
        await pause(600);
        await entry.setup(page);
        const flow = await startFlow(page, {
          config: {
            extends: 'lighthouse:default',
            settings: { onlyCategories: CATEGORIES, formFactor: 'desktop', screenEmulation: { mobile: false, width: 1350, height: 940, deviceScaleFactor: 1, disabled: false } },
          },
        });
        await flow.snapshot({ name: entry.name });
        const lhr = (await flow.createFlowResult()).steps[0].lhr;
        const summary = summarise(lhr);
        const applied = await page.evaluate(() => document.documentElement.getAttribute('data-gx-theme')).catch(() => null);
        results.push({ name: entry.name, path: entry.path, theme, appliedTheme: applied, ...summary });
        fs.writeFileSync(path.join(OUT, `${slug(entry.name)}-${theme}.json`), JSON.stringify(lhr));
        const scores = Object.entries(summary.scores).map(([k, v]) => `${k}=${v}`).join(' ');
        const failed = summary.failed.length ? `  FAILED: ${summary.failed.map((f) => `${f.id}(${f.items})`).join(', ')}` : '';
        console.log(`${theme.padEnd(5)} ${entry.name.padEnd(40)} ${scores}${failed}${applied !== theme ? `  THEME NOT APPLIED (data-gx-theme=${applied})` : ''}`);
      } catch (error) {
        results.push({ name: entry.name, path: entry.path, theme, error: String((error && error.message) || error), scores: {}, failed: [] });
        console.log(`${theme.padEnd(5)} ${entry.name.padEnd(40)} ERROR ${(error && error.message) || error}`);
      } finally {
        await page.close().catch(() => undefined);
      }
    }
  }

  try {
    // the direct URL token is read from the (admin only) URL list, then the public pages are audited anonymously
    await login(driver);
    await driver.goto(`${BASE}/assessment-urls-list`);
    const direct = await driver.locator('#urlsTbody tr:has(a[href="/assessment/1"]) a[href^="/assessment-direct/"]').first().getAttribute('href').catch(() => null);
    await context.clearCookies();
    for (const theme of THEMES) await audit([...PUBLIC_PAGES, ...(direct ? [{ name: 'assessment-direct (answering)', path: direct }] : [])], theme);
    await login(driver);
    for (const theme of THEMES) await audit(PAGES, theme);
    for (const theme of THEMES) await snapshots(STATES, theme);
  } finally {
    await browser.disconnect().catch(() => undefined);
    await context.close();
  }

  fs.writeFileSync(path.join(OUT, 'summary.json'), JSON.stringify(results, null, 2));
  const lines = ['| Page | Theme | ' + CATEGORIES.join(' | ') + ' | Failed audits |', '|---|---|' + CATEGORIES.map(() => '---').join('|') + '|---|'];
  for (const r of results) {
    const failed = r.error ? 'ERROR ' + r.error : (r.failed.map((f) => `${f.id} (${f.items})`).join(', ') || '-');
    lines.push(`| ${r.name} (\`${r.path}\`) | ${r.theme} | ${CATEGORIES.map((c) => (r.scores[c] ?? '-')).join(' | ')} | ${failed} |`);
  }
  fs.writeFileSync(path.join(OUT, 'summary.md'), lines.join('\n') + '\n');
  fs.rmSync(path.join(OUT, '.profile'), { recursive: true, force: true });
  const below = results.filter((r) => r.error || (r.appliedTheme !== undefined && r.appliedTheme !== r.theme) || Object.values(r.scores).some((s) => s !== null && s < 100));
  console.log(`\n${results.length} runs, ${below.length} below 100 or failed. Summary: ${path.join(OUT, 'summary.md')}`);
  process.exitCode = below.length ? 1 : 0;
}

main().catch((error) => { console.error(error); process.exit(2); });
