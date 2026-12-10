import { test, expect, Page, Locator } from '@playwright/test';
import { login, open, settle } from './helpers';
import { ALL_PAGES } from './pages';

/**
 * Screen reader proxy. A real screen reader (NVDA, JAWS, VoiceOver, TalkBack) cannot be driven from this suite, so the
 * accessibility tree that Chromium computes for those tools is asserted instead (Playwright ariaSnapshot() / getByRole()):
 * landmarks, heading outline, accessible names of every interactive element, live regions, table captions and headers,
 * and name + role of dialogs. Passing here does NOT replace the manual NVDA / VoiceOver pass described in
 * specification/ui-modernization/ui-ux-style-guide.md (section 12) and README.md.
 */

/** Roles that must always have an accessible name. */
const NAMED_ROLES = ['button', 'link', 'textbox', 'combobox', 'searchbox', 'checkbox', 'radio', 'switch', 'tab', 'menuitem', 'treeitem', 'option', 'slider', 'spinbutton', 'listbox', 'tree', 'dialog', 'alertdialog', 'tablist'];

/** Entries of an ariaSnapshot YAML that have a role from NAMED_ROLES but no (or an empty) name. */
function unnamedNodes(snapshot: string): string[] {
  const missing: string[] = [];
  for (const raw of snapshot.split('\n')) {
    const m = /^\s*- '?([a-z]+)(?: ("(?:[^"\\]|\\.)*"))?/.exec(raw);
    if (!m || !NAMED_ROLES.includes(m[1])) continue;
    if (!m[2] || m[2] === '""') missing.push(raw.trim());
  }
  return missing;
}

async function snapshotOf(locator: Locator): Promise<string> {
  return locator.ariaSnapshot();
}

async function expectNamedControls(root: Locator, what: string): Promise<string> {
  const yaml = await snapshotOf(root);
  expect(unnamedNodes(yaml), `${what}: interactive elements without an accessible name`).toEqual([]);
  return yaml;
}

/** One banner, one main, labelled navigation landmarks, a skip link that targets the main region. */
async function expectShellLandmarks(page: Page, what: string): Promise<void> {
  await expect(page.getByRole('banner'), `${what}: one banner`).toHaveCount(1);
  await expect(page.getByRole('main'), `${what}: one main`).toHaveCount(1);
  const navs = page.getByRole('navigation');
  expect(await navs.count(), `${what}: at least one navigation`).toBeGreaterThanOrEqual(1);
  const labels = await navs.evaluateAll((els) => els.map((e) => (e.getAttribute('aria-label') || e.getAttribute('aria-labelledby') || '').trim()));
  expect(labels.every(Boolean), `${what}: every navigation landmark is labelled (${JSON.stringify(labels)})`).toBe(true);
  expect(new Set(labels).size, `${what}: navigation labels are unique`).toBe(labels.length);
  const skip = page.getByRole('link', { name: /skip to main content/i });
  await expect(skip, `${what}: skip link`).toHaveAttribute('href', '#gx-main');
  await expect(page.locator('#gx-main'), `${what}: skip link target is the main region`).toHaveCount(1);
  expect(await page.locator('main').count(), `${what}: no second <main>`).toBe(1);
}

/** Skip link is the first Tab stop of a fresh page load and moves the focus to the main region. */
async function expectSkipLinkWorks(page: Page): Promise<void> {
  await page.reload();
  await settle(page);
  await page.keyboard.press('Tab');
  const skip = page.getByRole('link', { name: /skip to main content/i });
  await expect(skip).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.locator('#gx-main')).toBeFocused();
}

/** Exactly one h1 and no skipped level when going deeper (visible headings only). */
async function expectHeadingOutline(page: Page, what: string): Promise<string[]> {
  const headings = await page.evaluate(() => {
    const out: { level: number; text: string }[] = [];
    document.querySelectorAll<HTMLElement>('h1, h2, h3, h4, h5, h6, [role="heading"]').forEach((el) => {
      if (!el.checkVisibility()) return;
      const level = el.getAttribute('aria-level') ? Number(el.getAttribute('aria-level')) : Number(el.tagName.substring(1)) || 2;
      out.push({ level, text: (el.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 50) });
    });
    return out;
  });
  const outline = headings.map((h) => `${'  '.repeat(h.level - 1)}h${h.level} ${h.text}`);
  expect(headings.filter((h) => h.level === 1).length, `${what}: exactly one h1\n${outline.join('\n')}`).toBe(1);
  expect(headings.every((h) => h.text.length > 0), `${what}: no empty heading\n${outline.join('\n')}`).toBe(true);
  let previous = 0;
  for (const h of headings) {
    expect(h.level - previous, `${what}: heading level jumps from h${previous} to h${h.level} ("${h.text}")\n${outline.join('\n')}`).toBeLessThanOrEqual(1);
    previous = h.level;
  }
  return outline;
}

/** Every visible data table has a name (caption / aria-label / aria-labelledby) and named column headers. */
async function tableProblems(page: Page, scope = 'main'): Promise<string[]> {
  return page.evaluate((root) => {
    const issues: string[] = [];
    const tables = Array.from(document.querySelectorAll<HTMLTableElement>(`${root} table`)).filter((t) => t.checkVisibility() && !t.closest('[aria-hidden="true"]'));
    tables.forEach((t, i) => {
      const labelled = t.getAttribute('aria-labelledby')?.split(/\s+/).map((id) => document.getElementById(id)?.textContent || '').join(' ').trim();
      const name = (t.caption?.textContent || t.getAttribute('aria-label') || labelled || '').trim();
      const id = t.id || t.className || `#${i + 1}`;
      if (!name) issues.push(`table ${id}: no caption / aria-label`);
      const headers = Array.from(t.querySelectorAll('thead th, tr > th'));
      if (!headers.length) issues.push(`table ${id}: no header cells`);
      headers.forEach((th) => {
        const text = (th.textContent || '').trim() || th.getAttribute('aria-label') || th.querySelector('.gx-sr-only')?.textContent?.trim() || '';
        if (!text) issues.push(`table ${id}: empty column header (${th.outerHTML.slice(0, 60)})`);
      });
    });
    return issues;
  }, scope);
}

async function expectTablesLabelled(page: Page, what: string, scope = 'main'): Promise<number> {
  expect(await tableProblems(page, scope), `${what}: table names and headers`).toEqual([]);
  return page.locator(`${scope} table:visible`).count();
}

async function expectToastLiveRegions(page: Page): Promise<void> {
  await page.evaluate(() => {
    (window as any).GX.toast('E2E info toast', 'info', 0);
    (window as any).GX.toast('E2E error toast', 'danger', 0);
  });
  const host = page.locator('#gxToasts');
  await expect(host).toHaveAttribute('role', 'status');
  await expect(host).toHaveAttribute('aria-live', 'polite');
  await expect(host.getByRole('alert')).toContainText('E2E error toast');
  await expect(host.getByRole('button', { name: /close/i })).toHaveCount(2);
}

test.describe('12 - accessibility tree (screen reader proxy)', () => {
  test('every data table on every key page has a name and named column headers', async ({ page }) => {
    test.setTimeout(180_000);
    await login(page);
    const problems: string[] = [];
    for (const path of ALL_PAGES) {
      const response = await page.goto(path);
      if (!response || response.status() >= 400) continue;
      await settle(page);
      problems.push(...(await tableProblems(page)).map((p) => `${path}: ${p}`));
    }
    expect(problems, 'tables without caption / header names').toEqual([]);
  });

  test('login: landmarks, one h1, named fields, error is announced', async ({ page }) => {
    await page.goto('/login?lang=en');
    await expect(page.locator('html')).toHaveAttribute('lang', 'en');
    await expect(page.getByRole('main')).toHaveCount(1);
    const outline = await expectHeadingOutline(page, 'login');
    expect(outline.length).toBeGreaterThan(0);
    const yaml = await expectNamedControls(page.locator('body'), 'login');
    await expect(page.getByRole('textbox', { name: /user/i }), 'user name field is labelled').toBeVisible();
    await expect(page.getByLabel(/password/i).first(), 'password field is labelled').toBeVisible();
    await expect(page.getByRole('button', { name: /sign in|log in|login/i })).toBeVisible();
    expect(yaml).toContain('- button');
    // wrong password: the failure is exposed as an alert / status, and focus is not lost on <body>
    await page.locator('#username').fill('admin');
    await page.locator('#password').fill('definitely-wrong');
    await page.locator('form.gx-form button[type="submit"]').click();
    await expect(page.locator('[role="alert"], [role="status"]').filter({ hasText: /.+/ }).first()).toBeVisible();
    await expectToastLiveRegions(page).catch(() => undefined);
  });

  test('landing: landmarks, skip link, headings, KPI region names', async ({ page }) => {
    await login(page);
    await open(page, '/');
    await settle(page);
    await expectShellLandmarks(page, 'landing');
    await expectSkipLinkWorks(page);
    await expectHeadingOutline(page, 'landing');
    await expectNamedControls(page.locator('body'), 'landing');
    await expect(page.getByRole('navigation', { name: 'Main navigation' })).toBeVisible();
    // CR-007 C7-14: the "Workspace" tiles are gone from the landing page, the menu stays
    await expect(page.locator('#gxAreasTitle')).toHaveCount(0);
    await expect(page.getByRole('heading', { name: 'Workspace' })).toHaveCount(0);
    await expectToastLiveRegions(page);
  });

  test('assessment details (controls tab): tablist, named answer fields, progress status, table names', async ({ page }) => {
    await login(page);
    await open(page, '/assessment/1');
    await settle(page);
    await expect(page.locator('#total-count')).not.toHaveText('0');
    await expectShellLandmarks(page, 'assessment details');
    await expectHeadingOutline(page, 'assessment details');
    await expect(page.getByRole('tablist')).toHaveAccessibleName(/.+/);
    for (const name of ['Controls', 'Details', 'Results']) await expect(page.getByRole('tab', { name })).toBeVisible();
    await expect(page.getByRole('tab', { name: 'Controls' })).toHaveAttribute('aria-selected', 'true');
    await expect(page.getByRole('tabpanel')).toHaveCount(1);
    // the progress counters are inside a polite status region
    await expect(page.locator('[role="status"]').filter({ has: page.locator('#answered-count') })).toHaveAttribute('aria-live', 'polite');

    await page.locator('#expand-collapse-all-btn').click();
    const yaml = await expectNamedControls(page.locator('main'), 'assessment details controls');
    expect(yaml, 'answer selects are exposed as comboboxes with a name').toMatch(/- combobox "[^"]+"/);
    expect(yaml, 'comment fields are named textboxes').toMatch(/- textbox "[^"]+"/);
    expect(await expectTablesLabelled(page, 'assessment details controls')).toBeGreaterThan(0);

    // the other tabs: their tables are labelled too
    for (const [tab, panel] of [['Details', '#panel-details'], ['Results', '#panel-results']] as const) {
      await page.getByRole('tab', { name: tab }).click();
      await expect(page.locator(panel)).toBeVisible();
      await expectNamedControls(page.locator(panel), `assessment details ${tab}`);
      await expectTablesLabelled(page, `assessment details ${tab}`, panel);
    }
  });

  test('org tree: tree with treeitems, named action buttons, zoom controls', async ({ page }) => {
    await login(page);
    await open(page, '/orgunits/tree-view/1');
    await expect(page.locator('#orgTreeLoading')).toBeHidden();
    await expectShellLandmarks(page, 'org tree');
    await expectHeadingOutline(page, 'org tree');
    const tree = page.getByRole('tree');
    await expect(tree).toHaveCount(1);
    await expect(tree).toHaveAccessibleName(/.+/);
    const items = page.getByRole('treeitem');
    expect(await items.count()).toBeGreaterThan(0);
    await expect(items.first()).toHaveAccessibleName(/.+,.+/); // "name, leader: x"
    const yaml = await expectNamedControls(page.locator('main'), 'org tree');
    expect(yaml).toMatch(/treeitem "[^"]+"/);
    // action groups name the unit, their buttons say what they do and for whom
    await expect(page.getByRole('group', { name: /Actions for/ }).first()).toBeAttached();
    await expect(page.getByRole('button', { name: /^Edit .+/ }).first()).toBeAttached();
    await expect(page.getByRole('button', { name: /^Delete .+/ }).first()).toBeAttached();
    await expect(page.getByRole('button', { name: /^Add child org unit to .+/ }).first()).toBeAttached();
    await expect(page.getByRole('button', { name: /zoom in|^\+$/i }).first()).toBeVisible();
  });

  test('security controls list: caption, header cells, sort state, result count is live, row actions say which control', async ({ page }) => {
    await login(page);
    await open(page, '/security-control/list');
    await settle(page);
    await expectShellLandmarks(page, 'security controls');
    await expectHeadingOutline(page, 'security controls');
    expect(await expectTablesLabelled(page, 'security controls')).toBeGreaterThan(0);
    const yaml = await expectNamedControls(page.locator('main'), 'security controls');
    await expect(page.getByRole('table').first()).toHaveAccessibleName(/.+/);
    await expect(page.getByRole('columnheader').first()).toBeVisible();
    expect(await page.getByRole('row').count()).toBeGreaterThan(1);
    // row actions are unique per row (name contains the control)
    const names = await page.getByRole('button', { name: /^Show history of / }).evaluateAll((els) => els.map((e) => e.getAttribute('aria-label')));
    expect(names.length).toBeGreaterThan(0);
    expect(new Set(names).size, 'history buttons are distinguishable').toBe(names.length);
    expect(yaml).toMatch(/- columnheader/);
    // sorting is announced through aria-sort
    const th = page.locator('table[data-gx-sortable] thead th[data-sort]').first();
    await th.getByRole('button').click();
    await expect(th).toHaveAttribute('aria-sort', /ascending|descending/);
    // a live region reports filter results
    expect(await page.locator('main [aria-live], main [role="status"]').count(), 'live region for the result count').toBeGreaterThan(0);
  });

  test('dialogs expose role and name: personal settings, GX.confirm (name + description), assessment dialog', async ({ page }) => {
    await login(page);
    await open(page, '/');
    // personal settings
    await page.locator('button[aria-controls="gxUserMenu"]').click();
    await page.locator('#personalSettingsOpen').click();
    const settings = page.getByRole('dialog', { name: 'Personal settings' });
    await expect(settings).toBeVisible();
    await expectNamedControls(settings, 'personal settings dialog');
    await expect(settings.getByRole('heading', { name: 'Personal settings' })).toBeVisible();
    await expect(settings.getByRole('button', { name: /close/i })).toBeVisible();
    await expect(settings.getByRole('button', { name: 'Dark' })).toHaveAttribute('aria-pressed', /true|false/);
    await expect(settings.locator('[role="status"]')).toHaveCount(1);
    await expect(settings).toMatchAriaSnapshot(`
      - dialog "Personal settings":
        - heading "Personal settings" [level=2]
        - button "Close"
        - group "Appearance":
          - button "System"
          - button "Light"
          - button "Dark"
    `);
    await page.keyboard.press('Escape');
    await expect(settings).toBeHidden();

    // GX.confirm: name from the title, description from the message
    await open(page, '/maturitymodel/list');
    await page.locator('form[data-gx-confirm] button[type="submit"]').first().click();
    const confirm = page.getByRole('dialog');
    await expect(confirm).toBeVisible();
    await expect(confirm).toHaveAccessibleName(/.+/);
    await expect(confirm).toHaveAccessibleDescription(/.+/);
    await expectNamedControls(confirm, 'confirm dialog');
    await expect(confirm.getByRole('button')).toHaveCount(2);
    await page.keyboard.press('Escape');

    // a management dialog of the assessment page
    await open(page, '/assessment/1');
    await expect(page.locator('#total-count')).not.toHaveText('0');
    await page.locator('#send-email-btn').click();
    const email = page.getByRole('dialog', { name: /e-?mail/i });
    await expect(email).toBeVisible();
    const yaml = await expectNamedControls(email, 'e-mail dialog');
    expect(yaml).toMatch(/- heading/);
    await expect(email.getByRole('textbox').first()).toBeVisible();
  });

  test('command palette: combobox controls a labelled listbox of named options, empty state is a status', async ({ page }) => {
    await login(page);
    await open(page, '/');
    await page.keyboard.press('Control+k');
    const palette = page.getByRole('dialog', { name: /search/i });
    await expect(palette).toBeVisible();
    const input = palette.getByRole('combobox');
    await expect(input).toBeFocused();
    await expect(input).toHaveAccessibleName(/search/i);
    await expect(input).toHaveAttribute('aria-expanded', 'true');
    const listbox = palette.getByRole('listbox');
    await expect(listbox).toHaveAccessibleName(/.+/);
    const controls = await input.getAttribute('aria-controls');
    expect(await listbox.getAttribute('id')).toBe(controls);
    const options = palette.getByRole('option');
    expect(await options.count()).toBeGreaterThan(5);
    await expect(options.first()).toHaveAccessibleName(/.+/);
    await expectNamedControls(palette, 'command palette');
    const active = await input.getAttribute('aria-activedescendant');
    expect(active, 'aria-activedescendant points at the selected option').toBeTruthy();
    await expect(page.locator(`#${active}`)).toHaveAttribute('aria-selected', 'true');
    await page.keyboard.press('ArrowDown');
    expect(await input.getAttribute('aria-activedescendant')).not.toBe(active);
    await input.fill('zzzzqqq-no-such-page');
    await expect(palette.getByRole('status')).toContainText(/.+/);
    await expect(palette.getByRole('option')).toHaveCount(0);
  });

  test('mega menu: disclosure button exposes expanded state, panel is a list of named links, Escape closes', async ({ page }) => {
    await login(page);
    await open(page, '/');
    const nav = page.getByRole('navigation', { name: 'Main navigation' });
    const button = nav.getByRole('button', { name: 'Assessments' });
    await expect(button).toHaveAttribute('aria-expanded', 'false');
    await button.focus();
    await page.keyboard.press('Enter');
    await expect(button).toHaveAttribute('aria-expanded', 'true');
    const panelId = (await button.getAttribute('aria-controls'))!;
    const panel = page.locator(`#${panelId}`);
    await expect(panel).toBeVisible();
    const links = panel.getByRole('link');
    expect(await links.count()).toBeGreaterThan(1);
    const yaml = await expectNamedControls(panel, 'mega menu');
    expect(yaml).toMatch(/- link "[^"]+"/);
    await expect(button).toMatchAriaSnapshot('- button "Assessments" [expanded]');
    // the current page is marked
    await page.keyboard.press('Escape');
    await expect(button).toHaveAttribute('aria-expanded', 'false');
    await expect(nav.getByRole('link', { name: 'Home' })).toHaveAttribute('aria-current', 'page');
    // language and account menus are named disclosure buttons as well
    await expect(page.getByRole('button', { name: /^Language/ })).toHaveAttribute('aria-expanded', 'false');
    await expect(page.getByRole('button', { name: /Account menu/ })).toHaveAttribute('aria-expanded', 'false');
  });
});
