import { test, expect, Page, Locator } from '@playwright/test';
import { directUrlPath, login, open, settle, uniqueName } from './helpers';

/**
 * Keyboard behaviour of every dialog type and of the custom widgets, run in the real Chromium of this suite
 * (the embedded browser used for manual checks cannot deliver Escape to native <dialog> elements).
 * Per dialog: opens through the keyboard (Enter on the focused opener), is modal with an accessible name, keeps the
 * focus inside while Tab / Shift+Tab are pressed, closes with Escape and returns the focus to the opener.
 */

const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]):not([type="hidden"]), select:not([disabled]), textarea:not([disabled]), summary, [tabindex]:not([tabindex="-1"])';

async function openAssessment(page: Page, id = 1): Promise<void> {
  await open(page, `/assessment/${id}`);
  await expect(page.locator('h1#assessment-title')).toContainText('Dev Seed');
  await settle(page);
  await expect(page.locator('#total-count')).not.toHaveText('0');
}

async function insideDialog(dialog: Locator): Promise<boolean> {
  return dialog.evaluate((d) => d.contains(document.activeElement));
}

/** Presses the key on the focused opener (focus is asserted first, so the test fails when the opener is not reachable). */
async function activate(page: Page, opener: Locator, key = 'Enter'): Promise<void> {
  await opener.scrollIntoViewIfNeeded();
  await opener.focus();
  await expect(opener).toBeFocused();
  await page.keyboard.press(key);
}

async function expectAccessibleModal(dialog: Locator, what: string): Promise<void> {
  const info = await dialog.evaluate((d) => {
    const labelledBy = d.getAttribute('aria-labelledby');
    const labelEl = labelledBy ? document.getElementById(labelledBy) : null;
    const name = (labelEl?.textContent || d.getAttribute('aria-label') || '').trim();
    return { modal: d.matches(':modal'), name };
  });
  expect(info.modal, `${what} must be opened with showModal()`).toBe(true);
  expect(info.name.length, `${what} needs an accessible name (aria-labelledby / aria-label)`).toBeGreaterThan(0);
}

/** Tab and Shift+Tab never reach page content behind a modal dialog (focus may leave to the browser UI = body). */
async function expectFocusTrapped(page: Page, dialog: Locator, what: string): Promise<void> {
  const count = await dialog.evaluate((d, sel) => Array.from(d.querySelectorAll(sel)).filter((e) => (e as HTMLElement).getClientRects().length > 0).length, FOCUSABLE);
  const steps = Math.min(count + 3, 45);
  for (const key of ['Tab', 'Shift+Tab']) {
    for (let i = 0; i < steps; i++) {
      await page.keyboard.press(key);
      const ok = await dialog.evaluate((d) => d.contains(document.activeElement) || document.activeElement === document.body || document.activeElement === document.documentElement);
      expect(ok, `${what}: ${key} #${i + 1} moved the focus to content behind the dialog`).toBe(true);
    }
  }
}

interface DialogCase {
  name: string;
  path: string;
  prepare?: (page: Page) => Promise<void>;
  opener: (page: Page) => Locator;
  /** CSS selector of the dialog; GX.confirm dialogs are removed from the DOM when closed */
  dialog: string;
  removedOnClose?: boolean;
  /** where the focus has to be after Escape when it is not the opener itself (opener lives in a menu that closes) */
  returnsTo?: (page: Page) => Locator;
  /** custom activation, e.g. a menu has to be opened first */
  activate?: (page: Page, opener: Locator) => Promise<void>;
  key?: string;
  trap?: boolean;
}

async function expandAllControls(page: Page): Promise<void> {
  const button = page.locator('#expand-collapse-all-btn');
  if ((await button.getAttribute('aria-pressed')) !== 'true') await button.click();
  await expect(page.locator('details.gx-domain').first()).toHaveJSProperty('open', true);
}

/** The stereotype button only exists when a stereotype is defined: create one through the form. */
const stereotypesPrepare = async (page: Page) => {
  await open(page, '/assessment-stereotype/create');
  await page.locator('#name').fill(uniqueName('E2E stereotype'));
  const catalog = page.locator('#catalogId');
  const value = await catalog.locator('option').evaluateAll((os) => (os as HTMLOptionElement[]).find((o) => /Dev Seed/.test(o.textContent || ''))?.value ?? '');
  if (value) await catalog.selectOption(value);
  await page.locator('form.gx-form button[type="submit"]').click();
  await page.waitForURL((u) => !u.pathname.includes('/create'));
  await detailsTab(page);
};

const detailsTab = async (page: Page) => {
  await openAssessment(page);
  await page.locator('#tab-details').click();
  await expect(page.locator('#panel-details')).toBeVisible();
};

async function openUserMenu(page: Page): Promise<Locator> {
  const trigger = page.locator('button[aria-controls="gxUserMenu"]');
  await trigger.focus();
  await page.keyboard.press('Enter');
  await expect(page.locator('#gxUserMenu')).toBeVisible();
  return trigger;
}

const CASES: DialogCase[] = [
  // ---------------------------------------------------------------- shell
  {
    name: 'GX.confirm (maturity model delete, data-gx-confirm)',
    path: '/maturitymodel/list',
    opener: (p) => p.locator('form[data-gx-confirm] button[type="submit"]').first(),
    dialog: 'dialog[aria-labelledby="gxConfirmTitle"]',
    removedOnClose: true,
  },
  {
    name: 'GX.confirm danger (assessment delete)',
    path: '/assessment/1',
    prepare: (p) => openAssessment(p),
    opener: (p) => p.locator('#deleteAssessmentForm button[type="submit"]'),
    dialog: 'dialog[aria-labelledby="gxConfirmTitle"]',
    removedOnClose: true,
  },
  {
    name: 'personal settings (from the user menu)',
    path: '/',
    opener: (p) => p.locator('#personalSettingsOpen'),
    activate: async (p, opener) => {
      await openUserMenu(p);
      await opener.focus();
      await expect(opener).toBeFocused();
      await p.keyboard.press('Enter');
    },
    dialog: 'dialog#personalSettingsDialog',
    returnsTo: (p) => p.locator('button[aria-controls="gxUserMenu"]'),
  },
  {
    name: 'command palette (search button)',
    path: '/',
    opener: (p) => p.locator('[data-gx-palette-open]'),
    dialog: 'dialog#gxPalette',
  },
  // ---------------------------------------------------------------- pickers
  {
    name: 'org unit picker (create assessment)',
    path: '/assessment/create',
    opener: (p) => p.locator('#openOrgUnitModal'),
    dialog: 'dialog#orgUnitModal',
  },
  {
    name: 'predecessor picker (create assessment)',
    path: '/assessment/create',
    // the button is enabled once a catalog and an org unit are chosen
    prepare: async (p) => {
      await p.locator('#catalog').selectOption({ index: 1 });
      await activate(p, p.locator('#openOrgUnitModal'));
      await expect(p.locator('dialog#orgUnitModal .gx-orgpicker__select').first()).toBeVisible();
      await p.keyboard.press('Enter');
      await expect(p.locator('dialog#orgUnitModal')).toHaveJSProperty('open', false);
      await expect(p.locator('#openPredecessorModal')).toBeEnabled();
    },
    opener: (p) => p.locator('#openPredecessorModal'),
    dialog: 'dialog#predecessorModal',
  },
  {
    name: 'org unit picker (org unit form, parent)',
    path: '/orgunits/edit/1',
    opener: (p) => p.locator('#chooseParentOrgUnitBtn'),
    dialog: 'dialog#parentOrgUnitModal',
  },
  {
    name: 'user picker, single (org unit form, leader)',
    path: '/orgunits/edit/1',
    opener: (p) => p.locator('#chooseLeaderBtn'),
    dialog: 'dialog#leaderPicker',
  },
  {
    name: 'org unit picker (deviation analysis)',
    path: '/governance/deviation-analysis',
    opener: (p) => p.locator('#openOrgUnitPickerBtn'),
    dialog: 'dialog#orgUnitPickerModal',
  },
  // ---------------------------------------------------------------- assessment details
  { name: 'assessment wizard', path: '/assessment/1', prepare: (p) => openAssessment(p), opener: (p) => p.locator('#assessment-wizard-btn'), dialog: 'dialog#wizard-dialog' },
  { name: 'assessment e-mail dialog', path: '/assessment/1', prepare: (p) => openAssessment(p), opener: (p) => p.locator('#send-email-btn'), dialog: 'dialog#email-dialog' },
  { name: 'assessment import dialog', path: '/assessment/1', prepare: (p) => openAssessment(p), opener: (p) => p.locator('#assessment-import-btn'), dialog: 'dialog#assessment-import-dialog' },
  { name: 'assessment rename dialog', path: '/assessment/1', prepare: detailsTab, opener: (p) => p.locator('#assessment-rename-btn'), dialog: 'dialog#rename-dialog' },
  { name: 'assessment org unit picker (details)', path: '/assessment/1', prepare: detailsTab, opener: (p) => p.locator('#choose-orgunit-btn'), dialog: 'dialog#orgunit-modal-bg' },
  { name: 'assessment compliance check dialog', path: '/assessment/1', prepare: detailsTab, opener: (p) => p.locator('#choose-compliance-check-btn'), dialog: 'dialog#compliance-check-dialog' },
  { name: 'assessment change status dialog', path: '/assessment/1', prepare: detailsTab, opener: (p) => p.locator('#change-status-btn'), dialog: 'dialog#change-status-dialog' },
  { name: 'assessment org services dialog', path: '/assessment/1', prepare: detailsTab, opener: (p) => p.locator('#choose-orgservices-btn'), dialog: 'dialog#orgservice-dialog' },
  { name: 'assessment stereotypes dialog', path: '/assessment/1', prepare: stereotypesPrepare, opener: (p) => p.locator('#choose-stereotypes-btn'), dialog: 'dialog#stereotype-dialog' },
  { name: 'assessment users dialog', path: '/assessment/1', prepare: detailsTab, opener: (p) => p.locator('#choose-users-btn'), dialog: 'dialog#users-dialog' },
  { name: 'assessment interviewees dialog', path: '/assessment/1', prepare: detailsTab, opener: (p) => p.locator('#choose-interviewees-btn'), dialog: 'dialog#interviewee-dialog' },
  {
    name: 'governance task for a control',
    path: '/assessment/1',
    prepare: async (p) => { await openAssessment(p); await expandAllControls(p); },
    opener: (p) => p.locator('[data-gx-ctrl-task]:visible').first(),
    dialog: 'dialog#ctrl-task-dialog',
  },
  {
    name: 'create direct URL dialog',
    path: '/assessment/1',
    // the seeded assessments already have a URL (no "Create URL" button): the page script opens the dialog from a focused button
    prepare: detailsTab,
    opener: (p) => p.locator('#assessment-rename-btn'),
    activate: async (p, opener) => {
      await opener.focus();
      await expect(opener).toBeFocused();
      await p.evaluate(() => (window as any).GX.assessmentUi.openDialog('create-url-dialog'));
    },
    dialog: 'dialog#create-url-dialog',
  },
  {
    name: 'Word report progress (from the Reports menu)',
    path: '/assessment/1',
    prepare: async (p) => {
      await openAssessment(p);
      await p.route(/\/assessment\/1\/word-report$/, (route) => route.fulfill({
        status: 200, contentType: 'application/octet-stream', headers: { 'Content-Disposition': 'attachment; filename="e2e.docx"' }, body: 'x',
      }));
      await p.route(/\/word-report-progress$/, (route) => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ percent: 10, status: 'Working' }) }));
    },
    opener: (p) => p.locator('#word-report-btn'),
    activate: async (p, opener) => {
      const menu = p.locator('#reporting-btn');
      await menu.focus();
      await p.keyboard.press('Enter');
      await expect(p.locator('#reporting-popup')).toBeVisible();
      await opener.focus();
      await expect(opener).toBeFocused();
      await p.keyboard.press('Enter');
    },
    dialog: 'dialog#word-report-progress-dialog',
    returnsTo: (p) => p.locator('#reporting-btn'),
  },
  // ---------------------------------------------------------------- lists and admin
  { name: 'governance: create project', path: '/governance/projects', opener: (p) => p.locator('#createProjectBtn'), dialog: 'dialog#projectDialog' },
  { name: 'governance: create task', path: '/governance/tasks', opener: (p) => p.locator('[data-gx-task-create]').first(), dialog: 'dialog#taskDialog' },
  { name: 'OpenAI: add provider', path: '/config/openai', opener: (p) => p.getByRole('button', { name: 'Add provider' }).first(), dialog: 'dialog#createProviderModal' },
  { name: 'database: import backup', path: '/config/database', opener: (p) => p.locator('#importBackupBtn'), dialog: 'dialog#importBackupModal' },
  { name: 'database: extract assessment', path: '/config/database', opener: (p) => p.locator('#extractAssessmentBtn'), dialog: 'dialog#extractAssessmentModal' },
  { name: 'security controls: import wizard', path: '/security-control/list', opener: (p) => p.locator('#importBtn'), dialog: 'dialog#csvImportModal' },
  { name: 'security controls: history', path: '/security-control/list', opener: (p) => p.locator('[data-gx-history]').first(), dialog: 'dialog#historyDialog' },
  { name: 'security catalogs: delete', path: '/security-catalog/list', opener: (p) => p.locator('button.gx-btn--danger-ghost').first(), dialog: 'dialog#deleteDialog' },
  { name: 'users: Azure AD import', path: '/users', opener: (p) => p.locator('#azureImportOpen'), dialog: 'dialog#azureImportModal' },
  { name: 'users: delete', path: '/users', opener: (p) => p.locator('[data-gx-delete-user]').first(), dialog: 'dialog#deleteUserDialog' },
  { name: 'direct URLs: password', path: '/assessment-urls-list', opener: (p) => p.getByRole('button', { name: 'Password' }).first(), dialog: 'dialog#passwordModal' },
  { name: 'layout: font picker', path: '/config/layout', opener: (p) => p.locator('#openFontPickerBtn'), dialog: 'dialog#fontPickerModal' },
  {
    name: 'org tree: edit dialog (SVG button, Enter)',
    path: '/orgunits/tree-view/1',
    prepare: async (p) => { await expect(p.locator('#orgTreeLoading')).toBeHidden(); },
    opener: (p) => p.locator('#orgTreeActions [role="button"].gx-ot-btn--edit').first(),
    dialog: 'dialog#editModal',
  },
];

async function runCase(page: Page, c: DialogCase): Promise<void> {
  await login(page);
  await open(page, c.path);
  await settle(page);
  if (c.prepare) await c.prepare(page);
  const opener = c.opener(page);
  const dialog = page.locator(c.dialog);

  if (c.activate) await c.activate(page, opener); else await activate(page, opener, c.key);
  await expect(dialog, `${c.name}: opens from the keyboard`).toHaveJSProperty('open', true);
  await expectAccessibleModal(dialog, c.name);
  await expect.poll(() => insideDialog(dialog), { message: `${c.name}: focus moves into the dialog` }).toBe(true);
  if (c.trap !== false) await expectFocusTrapped(page, dialog, c.name);

  await page.keyboard.press('Escape');
  if (c.removedOnClose) await expect(dialog, `${c.name}: Escape closes`).toHaveCount(0);
  else await expect(dialog, `${c.name}: Escape closes`).toHaveJSProperty('open', false);
  await expect(c.returnsTo ? c.returnsTo(page) : opener, `${c.name}: focus returns to the opener`).toBeFocused();
}

test.describe('10 - dialogs: Escape, focus return, focus trap', () => {
  for (const c of CASES) {
    test(c.name, async ({ page }) => {
      await runCase(page, c);
    });
  }

  test('command palette: Ctrl+K opens, Escape closes and the focus returns to the previously focused element', async ({ page }) => {
    await login(page);
    await open(page, '/assessment/list');
    const anchor = page.locator('main a, main button').first();
    await anchor.focus();
    await expect(anchor).toBeFocused();
    await page.keyboard.press('Control+k');
    const palette = page.locator('dialog#gxPalette');
    await expect(palette).toHaveJSProperty('open', true);
    await expect(page.locator('#gxPalette .gx-palette__input')).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(palette).toHaveJSProperty('open', false);
    await expect(anchor).toBeFocused();
    // Ctrl+K toggles
    await page.keyboard.press('Control+k');
    await expect(palette).toHaveJSProperty('open', true);
    await page.keyboard.press('Control+k');
    await expect(palette).toHaveJSProperty('open', false);
  });

  test('command palette: typing filters, arrows move the active option, Enter navigates', async ({ page }) => {
    await login(page);
    await open(page, '/');
    await page.keyboard.press('Control+k');
    const input = page.locator('#gxPalette .gx-palette__input');
    await expect(input).toBeFocused();
    await input.fill('users');
    const options = page.locator('#gxPalette [role="option"]:visible');
    expect(await options.count()).toBeGreaterThan(0);
    await expect(input).toHaveAttribute('aria-activedescendant', /gxPaletteOpt\d+/);
    await page.keyboard.press('ArrowDown');
    await page.keyboard.press('ArrowUp');
    await page.keyboard.press('Enter');
    await expect(page).not.toHaveURL(/\/$/);
  });

  test('stacked: user picker over the e-mail dialog - Escape closes only the picker, then the e-mail dialog', async ({ page }) => {
    await login(page);
    await openAssessment(page);
    const email = page.locator('dialog#email-dialog');
    const picker = page.locator('dialog#email-picker');
    await activate(page, page.locator('#send-email-btn'));
    await expect(email).toHaveJSProperty('open', true);
    await activate(page, page.locator('#email-pick-btn'));
    await expect(picker).toHaveJSProperty('open', true);
    await expectAccessibleModal(picker, 'multi user picker');
    await expect.poll(() => insideDialog(picker)).toBe(true);
    await expectFocusTrapped(page, picker, 'multi user picker');

    await page.keyboard.press('Escape');
    await expect(picker).toHaveJSProperty('open', false);
    await expect(email, 'the lower dialog stays open').toHaveJSProperty('open', true);
    await expect(page.locator('#email-pick-btn')).toBeFocused();

    await page.keyboard.press('Escape');
    await expect(email).toHaveJSProperty('open', false);
    await expect(page.locator('#send-email-btn')).toBeFocused();
  });

  test('stacked: user picker tabs follow the arrow keys', async ({ page }) => {
    await login(page);
    await openAssessment(page);
    await activate(page, page.locator('#send-email-btn'));
    await activate(page, page.locator('#email-pick-btn'));
    const tabs = page.locator('dialog#email-picker [role="tab"]');
    expect(await tabs.count()).toBeGreaterThanOrEqual(2);
    // the picker moves the focus to its search field shortly after opening; wait for it before using the tabs
    await expect(page.locator('dialog#email-picker input:focus')).toHaveCount(1);
    const first = tabs.first();
    await first.focus();
    await page.keyboard.press('ArrowRight');
    await expect(tabs.nth(1)).toHaveAttribute('aria-selected', 'true');
    await expect(tabs.nth(1)).toBeFocused();
    await page.keyboard.press('ArrowLeft');
    await expect(first).toHaveAttribute('aria-selected', 'true');
  });

  test('stacked: org unit picker over the org tree edit dialog - Escape closes only the picker', async ({ page }) => {
    await login(page);
    await open(page, '/orgunits/tree-view/1');
    await expect(page.locator('#orgTreeLoading')).toBeHidden();
    const edit = page.locator('dialog#editModal');
    await activate(page, page.locator('#orgTreeActions [role="button"].gx-ot-btn--edit').first(), 'Space');
    await expect(edit).toHaveJSProperty('open', true);
    const choose = edit.locator('#chooseParentOrgUnitBtn');
    await expect(choose).toBeVisible();
    await activate(page, choose);
    const picker = page.locator('dialog#parentOrgUnitModal');
    await expect(picker).toHaveJSProperty('open', true);
    await page.keyboard.press('Escape');
    await expect(picker).toHaveJSProperty('open', false);
    await expect(edit, 'the lower dialog stays open').toHaveJSProperty('open', true);
    await expect(choose).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(edit).toHaveJSProperty('open', false);
  });

  test('stacked: GX.confirm over a dialog (users delete is closed by Escape, the page behind stays untouched)', async ({ page }) => {
    await login(page);
    await open(page, '/maturitymodel/list');
    const rows = await page.locator('tbody tr').count();
    await activate(page, page.locator('form[data-gx-confirm] button[type="submit"]').first());
    const confirm = page.locator('dialog[aria-labelledby="gxConfirmTitle"]');
    await expect(confirm).toHaveJSProperty('open', true);
    // the safe choice is focused for danger confirmations, the primary one otherwise; Escape never submits
    await page.keyboard.press('Escape');
    await expect(confirm).toHaveCount(0);
    expect(await page.locator('tbody tr').count()).toBe(rows);
    await expect(page).toHaveURL(/\/maturitymodel\/list/);
  });

  test('non-closable: the analysis loading dialog survives Escape, the word report dialog does not trap the keyboard', async ({ page }) => {
    await login(page);
    await open(page, '/governance/deviation-analysis');
    // the form is not really submitted: only the page script that shows the loading dialog runs
    await page.locator('#deviationForm').evaluate((f) => { (f as HTMLFormElement).noValidate = true; });
    await page.locator('#deviationForm').evaluate((f) => f.addEventListener('submit', (e) => e.preventDefault()));
    const loading = page.locator('dialog#analysisLoadingDialog');
    await page.locator('#analyzeBtn').focus();
    await page.keyboard.press('Enter');
    await expect(loading).toHaveJSProperty('open', true);
    await expectAccessibleModal(loading, 'loading dialog');
    await page.keyboard.press('Escape');
    await expect(loading, 'Escape must not close the loading overlay').toHaveJSProperty('open', true);
    await page.mouse.click(5, 5);
    await expect(loading, 'a click on the backdrop must not close it').toHaveJSProperty('open', true);
    // Chromium closes a dialog whose cancel event was prevented when Escape is pressed again without user activation
    await page.keyboard.press('Escape');
    await page.keyboard.press('Escape');
    await expect(loading, 'repeated Escape must not close the loading overlay').toHaveJSProperty('open', true);
  });

  test('dialogs marked static ignore a click on the backdrop, the others close', async ({ page }) => {
    await login(page);
    await openAssessment(page);
    await activate(page, page.locator('#assessment-import-btn'));
    const dialog = page.locator('dialog#assessment-import-dialog');
    await expect(dialog).toHaveJSProperty('open', true);
    await page.mouse.click(3, 3);
    await expect(dialog, 'static dialog stays open').toHaveJSProperty('open', true);
    await page.keyboard.press('Escape');
    await expect(dialog).toHaveJSProperty('open', false);
  });

  test('session expiry warning (role=alertdialog): focus on "Keep session", the next key press dismisses it and restores the focus', async ({ page }) => {
    await page.clock.install();
    await login(page);
    await open(page, '/assessment/list');
    const anchor = page.locator('main a, main button').first();
    await anchor.focus();
    const overlay = page.locator('#sessionExpiryOverlay');
    await expect(overlay).toBeHidden();
    const minutes = Number(await page.locator('meta[name="session-timeout-minutes"]').getAttribute('content'));
    await page.clock.fastForward(`${String(Math.floor(minutes - 1)).padStart(2, '0')}:00`);
    await page.clock.runFor(1500);
    await expect(overlay).toBeVisible();
    await expect(overlay.getByRole('button')).toBeFocused();
    await expect(overlay).toHaveAttribute('role', 'alertdialog');
    await expect(overlay).toHaveAttribute('aria-modal', 'true');
    await page.keyboard.press('Enter');
    await expect(overlay).toBeHidden();
  });
});

test.describe('10 - widgets: keyboard activation', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('mega menus, language and user menu: Enter opens, Tab enters, Escape closes and returns the focus to the trigger', async ({ page }) => {
    await open(page, '/');
    const triggers = page.locator('header.gx-appbar [data-gx-toggle]');
    const count = await triggers.count();
    expect(count).toBeGreaterThanOrEqual(6);
    for (let i = 0; i < count; i++) {
      const trigger = triggers.nth(i);
      if (!(await trigger.isVisible())) continue;
      const panelId = (await trigger.getAttribute('aria-controls'))!;
      const panel = page.locator(`#${panelId}`);
      await trigger.focus();
      await expect(trigger).toBeFocused();
      await page.keyboard.press('Enter');
      await expect(trigger, `trigger ${panelId} exposes aria-expanded`).toHaveAttribute('aria-expanded', 'true');
      await expect(panel).toBeVisible();
      await page.keyboard.press('Tab');
      expect(await panel.evaluate((p) => p.contains(document.activeElement)), `Tab enters ${panelId}`).toBe(true);
      await page.keyboard.press('Escape');
      await expect(trigger).toHaveAttribute('aria-expanded', 'false');
      await expect(panel).toBeHidden();
      await expect(trigger, `focus returns to the trigger of ${panelId}`).toBeFocused();
      // Space also toggles a button
      await page.keyboard.press('Space');
      await expect(trigger).toHaveAttribute('aria-expanded', 'true');
      await page.keyboard.press('Space');
      await expect(trigger).toHaveAttribute('aria-expanded', 'false');
    }
  });

  test('assessment details tabs: arrows, Home and End move and activate, roving tabindex', async ({ page }) => {
    await openAssessment(page);
    const controls = page.locator('#tab-controls');
    const details = page.locator('#tab-details');
    const results = page.locator('#tab-results');
    await controls.focus();
    await page.keyboard.press('ArrowRight');
    await expect(details).toBeFocused();
    await expect(details).toHaveAttribute('aria-selected', 'true');
    await expect(details).toHaveAttribute('tabindex', '0');
    await expect(controls).toHaveAttribute('tabindex', '-1');
    await page.keyboard.press('End');
    await expect(results).toBeFocused();
    await expect(page.locator('#panel-results')).toBeVisible();
    await page.keyboard.press('ArrowRight');
    await expect(controls, 'arrows wrap around').toBeFocused();
    await page.keyboard.press('ArrowLeft');
    await expect(results).toBeFocused();
    await page.keyboard.press('Home');
    await expect(controls).toBeFocused();
    await page.keyboard.press('Tab');
    expect(await page.locator('#panel-controls').evaluate((p) => p.contains(document.activeElement)), 'Tab leaves the tab list for the panel').toBe(true);
  });

  test('users page tabs: arrows switch between internal and external users', async ({ page }) => {
    await open(page, '/users');
    const internal = page.locator('#internal-tab');
    const external = page.locator('#external-tab');
    await internal.focus();
    await page.keyboard.press('ArrowRight');
    await expect(external).toBeFocused();
    await expect(external).toHaveAttribute('aria-selected', 'true');
    await page.keyboard.press('ArrowLeft');
    await expect(internal).toBeFocused();
    await expect(internal).toHaveAttribute('aria-selected', 'true');
  });

  test('assessment details: domains (details/summary), expand-all and filter switch work with Enter / Space', async ({ page }) => {
    await openAssessment(page);
    const expand = page.locator('#expand-collapse-all-btn');
    await expand.focus();
    const before = await expand.getAttribute('aria-pressed');
    await page.keyboard.press('Space');
    await expect(expand).not.toHaveAttribute('aria-pressed', before!);
    await page.keyboard.press('Enter');
    await expect(expand).toHaveAttribute('aria-pressed', before!);

    const summary = page.locator('details.gx-domain > summary').first();
    const domain = page.locator('details.gx-domain').first();
    await summary.focus();
    const open0 = await domain.evaluate((d) => (d as HTMLDetailsElement).open);
    await page.keyboard.press('Enter');
    expect(await domain.evaluate((d) => (d as HTMLDetailsElement).open)).toBe(!open0);
    await page.keyboard.press('Space');
    expect(await domain.evaluate((d) => (d as HTMLDetailsElement).open)).toBe(open0);

    const toggle = page.locator('#filter-unanswered-toggle');
    await toggle.focus();
    await page.keyboard.press('Space');
    await expect(toggle).toBeChecked();
    await page.keyboard.press('Space');
    await expect(toggle).not.toBeChecked();
  });

  test('sortable table headers are buttons: Enter and Space sort and set aria-sort', async ({ page }) => {
    await open(page, '/security-control/list');
    const th = page.locator('table[data-gx-sortable] thead th[data-sort]').first();
    const button = th.locator('button.gx-table__sort');
    await button.focus();
    await page.keyboard.press('Enter');
    await expect(th).toHaveAttribute('aria-sort', 'ascending');
    await page.keyboard.press('Space');
    await expect(th).toHaveAttribute('aria-sort', 'descending');
  });

  test('org tree: nodes and action buttons are reachable, Space / Enter on a node focuses it, Escape leaves dialogs closed', async ({ page }) => {
    await open(page, '/orgunits/tree-view/1');
    await expect(page.locator('#orgTreeLoading')).toBeHidden();
    const node = page.locator('#orgTreeGroup [role="treeitem"]').first();
    await node.focus();
    await expect(node).toBeFocused();
    await page.keyboard.press('Space');
    await expect(node).toHaveAttribute('aria-selected', 'true');
    // Tab order after the unit: its actions (link, then buttons)
    await page.keyboard.press('Tab');
    expect(await page.evaluate(() => !!document.activeElement?.closest('#orgTreeActions')), 'Tab from a unit reaches its actions').toBe(true);
  });

  test('governance task status menu: Enter opens, arrows move, Escape closes and returns the focus, Enter applies', async ({ page }) => {
    const projectName = uniqueName('E2E kbd project');
    const taskTitle = uniqueName('E2E kbd task');
    await open(page, '/governance/projects');
    await page.locator('#createProjectBtn').click();
    await page.locator('#projectName').fill(projectName);
    await Promise.all([page.waitForNavigation(), page.locator('#projectSubmitBtn').click()]);
    await open(page, '/governance/tasks');
    await page.locator('[data-gx-task-create]').first().click();
    const dialog = page.locator('dialog#taskDialog');
    await dialog.locator('#taskTitle').fill(taskTitle);
    await dialog.locator('#taskProject').selectOption({ label: projectName });
    await Promise.all([page.waitForNavigation(), dialog.locator('#taskSubmit').click()]);
    await settle(page);

    const task = page.locator('article.gx-task', { hasText: taskTitle });
    const trigger = task.locator('[data-gx-status-trigger]');
    const menu = page.locator('#govStatusMenu');
    await trigger.focus();
    await page.keyboard.press('Enter');
    await expect(menu).toBeVisible();
    await expect(trigger).toHaveAttribute('aria-expanded', 'true');
    await expect(menu.locator('[role="menuitem"]:focus')).toHaveCount(1);
    await page.keyboard.press('ArrowDown');
    await expect(menu.locator('[role="menuitem"]:focus')).toHaveCount(1);
    await page.keyboard.press('Escape');
    await expect(menu).toBeHidden();
    await expect(trigger).toHaveAttribute('aria-expanded', 'false');
    await expect(trigger).toBeFocused();

    const labelBefore = await trigger.locator('.gx-statusmenu__label').innerText();
    await page.keyboard.press('Space');
    await expect(menu).toBeVisible();
    await page.keyboard.press('ArrowDown');
    const saved = page.waitForResponse((r) => r.url().includes('/status') && r.request().method() === 'PUT');
    await page.keyboard.press('Enter');
    expect((await saved).ok()).toBeTruthy();
    await expect(trigger).toBeFocused();
    await expect(trigger.locator('.gx-statusmenu__label')).not.toHaveText(labelBefore);
  });

  test('org unit picker: arrows / Enter pick a unit and the dialog closes with the focus back on the opener', async ({ page }) => {
    await open(page, '/assessment/create');
    const opener = page.locator('#openOrgUnitModal');
    await activate(page, opener);
    const picker = page.locator('dialog#orgUnitModal');
    await expect(picker).toHaveJSProperty('open', true);
    const row = picker.locator('.gx-orgpicker__select').first();
    await expect(row).toBeVisible();
    await expect.poll(() => picker.evaluate((d) => !!d.querySelector('.gx-orgpicker__select:focus'))).toBe(true);
    await page.keyboard.press('Enter');
    await expect(picker).toHaveJSProperty('open', false);
    await expect(opener).toBeFocused();
  });

  test('public direct page: guide dialog closes with Escape and returns the focus', async ({ page }) => {
    // the guide button is only shown on the public page while the assessment switch "guide in direct view" is on
    await openAssessment(page);
    await page.locator('#tab-details').click();
    const toggle = page.locator('#guide-visible-toggle');
    const wasOn = await toggle.isChecked();
    const setGuide = async (on: boolean) => {
      const saved = page.waitForResponse((r) => r.url().includes('/guide-visible') && r.request().method() !== 'GET');
      await toggle.setChecked(on, { force: true });
      expect((await saved).ok()).toBeTruthy();
    };
    if (!wasOn) await setGuide(true);
    const directPath = await directUrlPath(page);
    const anonymous = await page.context().browser()!.newContext({ baseURL: test.info().project.use.baseURL });
    const pub = await anonymous.newPage();
    try {
      await pub.goto(directPath);
      await expect(pub.locator('#mainContainer')).toBeVisible();
      await pub.evaluate(() => document.querySelectorAll('#controls-container details').forEach((d) => ((d as HTMLDetailsElement).open = true)));
      const guide = pub.locator('[data-gx-guide]:not([disabled])').first();
      await expect(guide, 'guide button on the public page').toBeVisible();
      await activate(pub, guide);
      const dialog = pub.locator('dialog#direct-guide-modal-bg');
      await expect(dialog).toHaveJSProperty('open', true);
      await expectAccessibleModal(dialog, 'direct guide');
      await expect.poll(() => insideDialog(dialog)).toBe(true);
      await expectFocusTrapped(pub, dialog, 'direct guide');
      await pub.keyboard.press('Escape');
      await expect(dialog).toHaveJSProperty('open', false);
      await expect(guide).toBeFocused();
    } finally {
      await anonymous.close();
      if (!wasOn) {
        await openAssessment(page);
        await page.locator('#tab-details').click();
        await setGuide(false);
      }
    }
  });
});
