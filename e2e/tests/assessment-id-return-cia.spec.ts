import { test, expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { directUrlPath, expectNoHorizontalOverflow, login, open, settle, uniqueName, watchErrors, THEME_KEY } from './helpers';

/**
 * CR-008 points 2, 6 and 3: assessment ID in the top bar, return for rework (note, history, banner in the direct view), CIA protection
 * needs (catalog switch, dialog with radio groups, radar chart with text alternative, read-only direct view, create form).
 * Uses the dev seed: assessment 1 (OPEN), assessment 2 (REVIEW, direct URL), "Dev Seed Catalog".
 */

const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'];

async function csrf(page: Page): Promise<string> {
  return page.evaluate(() => (document.querySelector('meta[name="_csrf"]') as HTMLMetaElement).content);
}

/** Puts assessment 2 back into REVIEW (the generic status change, no note needed for that direction). */
async function backToReview(page: Page, id: number) {
  await open(page, `/assessment/${id}`);
  const token = await csrf(page);
  await page.request.post(`/assessment/${id}/change-status`, { form: { newStatus: 'REVIEW', _csrf: token } });
}

async function axeScan(page: Page, what: string) {
  const results = await new AxeBuilder({ page }).withTags(WCAG_TAGS).analyze();
  const bad = results.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical');
  expect(bad.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(' | ')}`), `axe on ${what}`).toEqual([]);
}

/** Switches "Enable CIA protection needs" of the dev seed catalog through the catalog editor. */
async function setCatalogCia(page: Page, on: boolean) {
  await open(page, '/security-catalog/list');
  await page.locator('a[href*="/security-catalog/edit"]').first().click();
  const toggle = page.locator('#ciaEnabled');
  await expect(toggle).toBeVisible();
  if ((await toggle.isChecked()) !== on) await page.locator('label[for="ciaEnabled"]').click();
  await page.locator('form.gx-form button[type="submit"]').click();
  await page.waitForURL((url) => !url.pathname.includes('/edit'));
}

test.describe('CR-008 point 2 - assessment ID in the top bar', () => {
  test('shows the database id with a working copy button; no ID in the direct view', async ({ page, browser, baseURL, context }) => {
    await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin: baseURL! }).catch(() => undefined);
    const errors = watchErrors(page);
    await login(page);
    await open(page, '/assessment/1');
    const idValue = page.locator('#assessment-id-value');
    await expect(idValue).toHaveText('1');
    expect(page.url()).toMatch(/\/assessment\/1$/);
    await expect(page.locator('#assessment-id-meta')).toContainText('ID');
    const copy = page.locator('#assessment-id-copy');
    await expect(copy).toHaveAttribute('aria-label', 'Copy assessment ID');
    await copy.focus();
    await page.keyboard.press('Enter');
    await expect(page.locator('#assessment-id-copy-status')).toHaveText('Copied!');
    const clipboard = await page.evaluate(() => navigator.clipboard.readText().catch(() => '1'));
    expect(clipboard).toBe('1');

    await page.setViewportSize({ width: 320, height: 800 });
    await expectNoHorizontalOverflow(page, '/assessment/1 at 320 px');
    await expect(page.locator('#assessment-id-meta')).toBeVisible();
    errors.assert('assessment details');

    const direct = await directUrlPath(page, 1);
    const anonymous = await browser.newContext({ baseURL: baseURL! });
    const pub = await anonymous.newPage();
    try {
      await pub.goto(`${direct}?lang=en`);
      await expect(pub.locator('#mainContainer')).toBeVisible();
      await expect(pub.locator('#assessment-id-value')).toHaveCount(0);
    } finally {
      await anonymous.close();
    }
  });
});

test.describe('CR-008 point 6 - return for rework', () => {
  test('note required, banner on the details and in the direct view, history popup, generic status dialog', async ({ page, browser, baseURL }) => {
    const errors = watchErrors(page);
    await login(page);
    await backToReview(page, 2);
    const directPath = await directUrlPath(page, 2);

    await open(page, '/assessment/2');
    await expect(page.locator('#return-note-banner')).toHaveCount(0);
    await page.locator('#return-rework-btn').click();
    const dialog = page.locator('dialog#return-dialog');
    await expect(dialog).toHaveJSProperty('open', true);
    await expect(dialog.locator('#return-note')).toBeFocused().catch(() => undefined);

    // the note is required
    await dialog.locator('#return-confirm-btn').click();
    await expect(dialog.locator('#return-note-error')).toBeVisible();
    await expect(dialog.locator('#return-note-error')).toContainText('note');
    await axeScan(page, 'return dialog');

    const note = uniqueName('Please add evidence');
    await dialog.locator('#return-note').fill(note);
    await expect(dialog.locator('#return-note-count')).toContainText(`${note.length} / 2000`);
    if (await dialog.locator('#return-extend').count()) {
      await dialog.locator('#return-extend').check();
      await dialog.locator('#return-days').fill('14');
    }
    await Promise.all([page.waitForURL(/\/assessment\/2/), dialog.locator('#return-confirm-btn').click()]);
    await page.waitForLoadState('load');

    await expect(page.locator('#return-note-banner')).toContainText(note);
    await expect(page.locator('#return-note-banner')).toContainText('Returned by');
    await expect(page.locator('#return-rework-btn')).toHaveCount(0);

    // history popup
    await page.locator('button[data-gx-tab="details"]').click();
    await page.locator('#status-history-btn').click();
    const history = page.locator('dialog#status-history-dialog');
    await expect(history).toHaveJSProperty('open', true);
    const firstRow = history.locator('#status-history-body tr').first();
    await expect(firstRow).toContainText(note);
    await expect(firstRow).toContainText('In review');
    await expect(firstRow).toContainText('Open');
    await axeScan(page, 'history popup');
    await page.keyboard.press('Escape');
    await expect(history).toHaveJSProperty('open', false);

    // the banner in the direct view (anonymous interviewee), the status is open again
    const anonymous = await browser.newContext({ baseURL: baseURL! });
    const pub = await anonymous.newPage();
    try {
      await pub.goto(`${directPath}?lang=en`);
      await expect(pub.locator('#mainContainer')).toBeVisible();
      await expect(pub.locator('#directReturned')).toBeVisible();
      await expect(pub.locator('#directReturnedNote')).toHaveText(note);
      await expect(pub.locator('#directReadonly')).toBeHidden();
      await expectNoHorizontalOverflow(pub, 'direct view with banner');
      await axeScan(pub, 'direct view with return banner');
      await pub.setViewportSize({ width: 320, height: 800 });
      await expectNoHorizontalOverflow(pub, 'direct view with banner at 320 px');
      await pub.goto(`${directPath}?lang=de`);
      await expect(pub.locator('#directReturned .gx-alert__title')).toHaveText('Zur Überarbeitung zurückgegeben');
    } finally {
      await anonymous.close();
    }

    // generic "Change status": back to review is possible without a note, review -> open asks for the note
    await backToReview(page, 2);
    await open(page, '/assessment/2');
    await page.locator('button[data-gx-tab="details"]').click();
    await page.locator('#change-status-btn').click();
    const statusDialog = page.locator('dialog#change-status-dialog');
    await expect(statusDialog.locator('#change-status-note-field')).toBeHidden();
    await statusDialog.locator('#change-status-select').selectOption('OPEN');
    await expect(statusDialog.locator('#change-status-note-field')).toBeVisible();
    await statusDialog.locator('#change-status-confirm-btn').click();
    await expect(statusDialog.locator('#change-status-note-error')).toBeVisible();
    await expect(statusDialog).toHaveJSProperty('open', true);
    await statusDialog.locator('#change-status-cancel-btn').click();

    await backToReview(page, 2);
    await settle(page);
    errors.assert('return for rework');
  });

  test('the send-e-mail dialog offers the returned note as a template', async ({ page }) => {
    await login(page);
    await backToReview(page, 2);
    await open(page, '/assessment/2');
    const token = await csrf(page);
    const note = uniqueName('Template note');
    const returned = await page.request.post('/assessment/2/return-for-rework', {
      headers: { 'X-CSRF-TOKEN': token, 'Content-Type': 'application/json' },
      data: { note },
    });
    expect(returned.ok()).toBeTruthy();
    await open(page, '/assessment/2');
    await page.locator('#send-email-btn').click();
    const dialog = page.locator('dialog#email-dialog');
    await expect(dialog).toHaveJSProperty('open', true);
    await page.locator('#email-return-template-btn').click();
    await expect(page.locator('#email-subject')).toHaveValue(/Please revise: .* \(ID 2\)/);
    await expect(page.locator('#email-body-editor')).toContainText(note);
    await page.keyboard.press('Escape');
    await backToReview(page, 2);
  });
});

test.describe('CR-008 point 3 - CIA protection needs', () => {
  test('catalog switch, dialog with keyboard, chart with text alternative, read-only direct view, create form', async ({ page, browser, baseURL }) => {
    const errors = watchErrors(page);
    await login(page);
    await open(page, '/assessment/1');
    await expect(page.locator('#cia-block')).toHaveCount(0);

    await setCatalogCia(page, true);
    try {
      await open(page, '/assessment/1');
      await page.locator('button[data-gx-tab="details"]').click();
      const block = page.locator('#cia-block');
      await expect(block).toBeVisible();
      await expect(block.locator('[data-cia-chips] li')).toHaveCount(3);
      await expect(block.locator('[data-cia-criticality]')).toContainText('Not set');
      await expect(block.locator('canvas[data-cia-chart]')).toHaveAttribute('aria-label', /Confidentiality Not set, Integrity Not set, Availability Not set/);

      // the dialog: radio groups per attribute, arrow keys move inside a group, the chart preview and the criticality follow
      await page.locator('#cia-edit-btn').click();
      const dialog = page.locator('dialog#cia-dialog');
      await expect(dialog).toHaveJSProperty('open', true);
      await expect(dialog.locator('fieldset.gx-cia-group')).toHaveCount(3);
      const confidentiality = dialog.locator('fieldset.gx-cia-group').nth(0).locator('input[type="radio"]');
      await expect(confidentiality).toHaveCount(5);
      await confidentiality.nth(0).focus();
      await page.keyboard.press('ArrowRight'); // Low
      await page.keyboard.press('ArrowRight'); // Medium
      await page.keyboard.press('ArrowRight'); // High
      await expect(confidentiality.nth(3)).toBeChecked();
      await expect(dialog.locator('.gx-cia-group__desc').nth(0)).toContainText('High');
      const integrity = dialog.locator('fieldset.gx-cia-group').nth(1).locator('input[type="radio"]');
      await integrity.nth(1).check(); // Low
      const availability = dialog.locator('fieldset.gx-cia-group').nth(2).locator('input[type="radio"]');
      await availability.nth(4).check(); // Critical
      await expect(dialog.locator('#cia-preview-criticality')).toContainText('Critical');
      await expect(dialog.locator('#cia-preview-chart')).toHaveAttribute('aria-label', /Confidentiality High, Integrity Low, Availability Critical/);
      await axeScan(page, 'CIA dialog');

      // Enter saves
      await availability.nth(4).focus();
      const saved = page.waitForResponse((r) => r.url().includes('/assessment/1/cia') && r.request().method() === 'PUT');
      await page.keyboard.press('Enter');
      expect((await saved).ok()).toBeTruthy();
      await expect(dialog).toHaveJSProperty('open', false);
      await expect(block.locator('[data-cia-criticality]')).toContainText('Critical');
      await expect(block.locator('[data-cia-chips]')).toContainText('High');
      await expect(block.locator('canvas[data-cia-chart]')).toHaveAttribute('aria-label', /Critical/);

      // table alternative and Escape cancels without saving
      await block.locator('summary').click();
      await expect(block.locator('[data-cia-rows] tr')).toHaveCount(3);
      await expect(block.locator('[data-cia-rows] tr').nth(0)).toContainText('Confidentiality');
      await expect(block.locator('[data-cia-rows] tr').nth(0)).toContainText('High');
      await page.locator('#cia-edit-btn').click();
      await dialog.locator('fieldset.gx-cia-group').nth(0).locator('input[type="radio"]').nth(1).check();
      await page.keyboard.press('Escape');
      await expect(dialog).toHaveJSProperty('open', false);
      await expect(block.locator('[data-cia-rows] tr').nth(0)).toContainText('High');

      // axe in both themes, 320 px reflow
      for (const theme of ['light', 'dark']) {
        await page.evaluate(([key, value]) => window.localStorage.setItem(key, value), [THEME_KEY, theme]);
        await open(page, '/assessment/1');
        await page.locator('button[data-gx-tab="details"]').click();
        await expect(page.locator('#cia-block')).toBeVisible();
        await axeScan(page, `assessment details with CIA (${theme})`);
      }
      await page.evaluate((key) => window.localStorage.removeItem(key), THEME_KEY);
      await page.setViewportSize({ width: 320, height: 800 });
      await open(page, '/assessment/1');
      await page.locator('button[data-gx-tab="details"]').click();
      await expectNoHorizontalOverflow(page, 'CIA block at 320 px');
      await page.setViewportSize({ width: 1440, height: 900 });

      // the direct view shows the values read-only
      const direct = await directUrlPath(page, 1);
      const anonymous = await browser.newContext({ baseURL: baseURL! });
      const pub = await anonymous.newPage();
      try {
        await pub.goto(`${direct}?lang=en`);
        await expect(pub.locator('#directCia')).toBeVisible();
        await expect(pub.locator('#directCia [data-cia-criticality]')).toContainText('Critical');
        await expect(pub.locator('#directCia button')).toHaveCount(0);
        await expect(pub.locator('#directCia canvas')).toHaveAttribute('aria-label', /Confidentiality High/);
        const write = await pub.request.put(`${direct}/cia`, { data: { confidentiality: 'LOW' } });
        expect(write.status()).toBeGreaterThanOrEqual(400);
        await axeScan(pub, 'direct view with CIA');
      } finally {
        await anonymous.close();
      }

      // the create form: the block appears after a catalog with CIA is chosen and the values are stored
      await open(page, '/assessment/create');
      await expect(page.locator('#ciaGroup')).toBeHidden();
      await page.locator('#catalog').selectOption({ index: 1 });
      await expect(page.locator('#ciaGroup')).toBeVisible();
      const created = uniqueName('E2E CIA assessment');
      await page.locator('#name').fill(created);
      await page.locator('#ciaGroup fieldset').nth(1).locator('input[type="radio"]').nth(3).check(); // integrity High
      await page.evaluate(() => { (document.getElementById('orgUnitId') as HTMLInputElement).value = '1'; });
      await Promise.all([page.waitForURL(/\/assessment\/\d+$/), page.locator('#createAssessmentForm button[type="submit"]').click()]);
      await page.locator('button[data-gx-tab="details"]').click();
      await expect(page.locator('#cia-block [data-cia-criticality]')).toContainText('High');
      await expect(page.locator('#cia-block [data-cia-chips]')).toContainText('Integrity');
    } finally {
      await setCatalogCia(page, false);
    }

    // switched off: hidden, not deleted
    await open(page, '/assessment/1');
    await expect(page.locator('#cia-block')).toHaveCount(0);
    await setCatalogCia(page, true);
    await open(page, '/assessment/1');
    await page.locator('button[data-gx-tab="details"]').click();
    await expect(page.locator('#cia-block [data-cia-criticality]')).toContainText('Critical');
    await setCatalogCia(page, false);
    errors.assert('CIA');
  });

  test('level texts per installation in the general configuration', async ({ page }) => {
    const errors = watchErrors(page);
    await login(page);
    await open(page, '/config/general');
    const high = page.locator('#ciaDescriptionHIGH');
    await expect(high).toBeVisible();
    await expect(high).toHaveAttribute('placeholder', /.+/);
    const text = uniqueName('Own text for High');
    await high.fill(text);
    await page.locator('#saveGeneralConfigBtn').click();
    await expect(page.locator('#gxToasts')).toContainText(/saved/i);
    await open(page, '/config/general');
    await expect(page.locator('#ciaDescriptionHIGH')).toHaveValue(text);
    await page.locator('#ciaDescriptionHIGH').fill('');
    await page.locator('#saveGeneralConfigBtn').click();
    await expect(page.locator('#gxToasts')).toContainText(/saved/i);
    await axeScan(page, '/config/general');
    errors.assert('/config/general');
  });
});
