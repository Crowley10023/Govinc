import { test, expect, Page } from '@playwright/test';
import * as fs from 'node:fs';
import * as os from 'node:os';
import * as path from 'node:path';
import { login, open, settle, uniqueName, watchErrors } from './helpers';

/*
 * Data-heavy flows: CSV import wizard, Excel export / import round trip, report downloads, URL password gate.
 * They run on the H2 dev-seed instance (see README). The database backup / restore flows need a real MariaDB
 * (the backup code reads SHOW CREATE TABLE) and are skipped unless E2E_MARIADB=1.
 */

const NO_AI = [/50[23]/, /Language detection error/, /Error analyzing control/, /Translation error/];

function tempFile(name: string, content: string | Buffer): string {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'govinc-e2e-'));
  const file = path.join(dir, name);
  fs.writeFileSync(file, content);
  return file;
}

async function deleteControl(page: Page, name: string): Promise<void> {
  await open(page, '/security-control/list');
  await page.locator('#filterTitle').fill(name);
  const row = page.locator('#controlsTableBody tr', { hasText: name });
  if ((await row.count()) === 0) return;
  const deleted = page.waitForResponse((r) => r.url().includes('/security-control/delete/api') && r.request().method() === 'POST');
  await row.first().locator('[data-gx-delete]').click();
  await page.locator('dialog.gx-modal[open] .gx-modal__foot .gx-btn--danger').click();
  await deleted;
}

test.describe('7 - data flows (H2 dev seed)', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('CSV import wizard: five steps, quotes and braces in names survive, controls are listed', async ({ page }) => {
    const errors = watchErrors(page, NO_AI);
    const stamp = uniqueName('E2E csv').replace(/\s+/g, '-');
    const plain = `${stamp}-plain`;
    const tricky = `${stamp} "quoted" {braces}`;
    const skipped = `${stamp}-skip`;
    const csv = [
      'name,detail,reference,domain',
      `${plain},Plain description with umlauts äöüß,E2E-1,E2E Import Domain`,
      `"${tricky.replace(/"/g, '""')}","Detail, with comma and } brace",E2E-2,E2E Import Domain`,
      `${skipped},Never imported,E2E-3,E2E Import Domain`,
    ].join('\n');
    const file = tempFile('import.csv', csv);

    await open(page, '/security-control/list');
    await page.locator('#importBtn').click();
    const wizard = page.locator('dialog#csvImportModal');
    await expect(wizard).toHaveJSProperty('open', true);

    // step 1: wrong extension and a malformed header are reported inline, the next button stays usable only with a valid file
    await wizard.locator('#csvFile').setInputFiles(tempFile('notes.txt', 'x'));
    await expect(wizard.locator('#wizardError')).toBeVisible();
    await wizard.locator('#csvFile').setInputFiles(tempFile('bad.csv', 'title,desc\nx,y\n'));
    await wizard.locator('#step1NextBtn').click();
    await expect(wizard.locator('#wizardError')).toBeVisible();
    await expect(wizard.locator('#step1')).toBeVisible();

    await wizard.locator('#csvFile').setInputFiles(file);
    await wizard.locator('#step1NextBtn').click();
    // step 2: language detection needs an AI provider; without one the wizard still lets the user continue
    await expect(wizard.locator('#step2')).toBeVisible();
    await wizard.locator('#step2NextBtn').click();
    // step 3: preview
    await expect(wizard.locator('#step3')).toBeVisible();
    await expect(wizard.locator('#previewTableBody tr')).toHaveCount(3);
    await expect(wizard.locator('#previewStats')).toContainText('3');
    await wizard.locator('#step3SkipBtn').click();
    // step 4: no catalog; step 5: confirm
    await expect(wizard.locator('#step4')).toBeVisible();
    await wizard.locator('#step4NextBtn').click();
    await expect(wizard.locator('#step5')).toBeVisible();
    await expect(wizard.locator('#step5Summary')).toContainText('3');
    await wizard.locator('#submitImportBtn').click();

    await page.waitForURL(/\/security-control\/list/);
    await expect(page.locator('.gx-toast')).toContainText(/imported|importiert|import/i);
    await page.locator('#filterTitle').fill(stamp);
    await expect(page.locator('#controlsTableBody tr', { hasText: plain })).toHaveCount(1);
    await expect(page.locator('#controlsTableBody tr', { hasText: '"quoted" {braces}' })).toHaveCount(1);

    for (const name of [plain, tricky, skipped]) await deleteControl(page, name);
    errors.assert('csv import wizard');
  });

  test('Excel export, import dialog round trip and report downloads', async ({ page }) => {
    const errors = watchErrors(page, [...NO_AI, /\/import\/upload/]); // the broken workbook is answered with HTTP 400
    await open(page, '/assessment/3');
    await page.evaluate(() => document.querySelectorAll('details.gx-domain').forEach((d) => ((d as HTMLDetailsElement).open = true)));
    const select = page.locator('select.answer-select:not([disabled])').first();
    const values = await select.locator('option').evaluateAll((os) => (os as HTMLOptionElement[]).map((o) => o.value).filter((v) => v !== ''));
    const saved = page.waitForResponse((r) => r.url().includes('/answer') && r.request().method() === 'POST', { timeout: 15_000 }).catch(() => null);
    await select.selectOption(values[values.length - 1]);
    await saved;
    await settle(page);

    const excel = await page.request.get('/assessment/3/excel');
    expect(excel.status(), 'excel export').toBe(200);
    expect(excel.headers()['content-type']).toContain('spreadsheetml');
    const workbook = await excel.body();
    expect(workbook.subarray(0, 2).toString('latin1')).toBe('PK');

    // reports are built even when an assessment has no answers yet (PDF and Word)
    for (const [url, type] of [['/assessment/2/report', 'pdf'], ['/assessment/2/word-report', 'wordprocessingml']] as const) {
      const response = await page.request.get(url);
      expect(response.status(), url).toBe(200);
      expect(response.headers()['content-type']).toContain(type);
    }

    // the exported workbook is written straight back (no AI, no review step)
    await page.locator('#assessment-import-btn').click();
    const dialog = page.locator('dialog#assessment-import-dialog');
    await dialog.locator('#import-file-input').setInputFiles({
      name: 'assessment_3.xlsx',
      mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
      buffer: workbook,
    });
    await dialog.locator('#import-analyze-btn').click();
    await expect(dialog.locator('#import-step-result')).toBeVisible();
    await expect(dialog.locator('#import-result-rows')).toHaveText(/^[1-9]\d*$/);
    await expect(dialog.locator('#import-result-written')).toHaveText(/^[1-9]\d*$/);

    // a file that is not a workbook is rejected with a readable message in the dialog
    await open(page, '/assessment/3');
    await page.locator('#assessment-import-btn').click();
    await page.locator('dialog#assessment-import-dialog #import-file-input').setInputFiles({ name: 'broken.xlsx', mimeType: 'application/octet-stream', buffer: Buffer.from('not a workbook') });
    await page.locator('dialog#assessment-import-dialog #import-analyze-btn').click();
    await expect(page.locator('#import-status')).toHaveClass(/is-error/);
    await expect(page.locator('#import-status')).not.toContainText('NotOfficeXml');
    errors.assert('excel round trip');
  });

  test('direct URL password: set, public gate (wrong / right / reload), reset re-locks, remove', async ({ page, browser, baseURL }) => {
    await open(page, '/assessment-urls-list');
    const row = page.locator('#urlsTbody tr:has(a[href="/assessment/3"])').first();
    await expect(row).toBeVisible();
    const href = (await row.locator('a[href^="/assessment-direct/"]').first().getAttribute('href'))!;
    const password = 'E2e-Secret-1!';

    await row.locator('[data-gx-action="password"]').click();
    const dialog = page.locator('dialog#passwordModal');
    await expect(dialog).toHaveJSProperty('open', true);
    // an empty field must not silently remove or set anything
    await dialog.locator('#savePasswordBtn').click();
    await expect(page.locator('.gx-toast')).toBeVisible();
    await dialog.locator('#passwordInput').fill(password);
    await Promise.all([page.waitForNavigation(), dialog.locator('#savePasswordBtn').click()]);
    await expect(page.locator('#urlsTbody tr:has(a[href="/assessment/3"]) .gx-badge--success').first()).toBeVisible();

    const anonymous = await browser.newContext({ baseURL: baseURL!, viewport: { width: 1440, height: 900 } });
    const pub = await anonymous.newPage();
    const errors = watchErrors(pub, [/401/]);
    try {
      await pub.goto(`${href}?lang=en`);
      await expect(pub.locator('#passwordGatePage')).toBeVisible();
      await expect(pub.locator('#mainContainer')).toBeHidden();
      await pub.locator('#passwordGateSubmit').click();
      await expect(pub.locator('#passwordGateError')).toBeVisible();
      await pub.locator('#passwordGateInput').fill('wrong password');
      await pub.locator('#passwordGateSubmit').click();
      await expect(pub.locator('#passwordGateError')).toBeVisible();
      await expect(pub.locator('#mainContainer')).toBeHidden();
      expect((await anonymous.request.get(`${href}/alldata`)).status(), 'data stays locked').toBe(401);

      await pub.locator('#passwordGateInput').fill(password);
      await pub.locator('#passwordGateSubmit').click();
      await expect(pub.locator('#mainContainer')).toBeVisible();
      await pub.reload();
      await expect(pub.locator('#mainContainer')).toBeVisible();
      await expect(pub.locator('#passwordGatePage')).toBeHidden();

      // resetting the password locks sessions that unlocked the old one
      await page.reload();
      await page.locator('#urlsTbody tr:has(a[href="/assessment/3"]) [data-gx-action="password"]').click();
      await expect(page.locator('#passwordInput')).toHaveValue(password);
      await page.locator('#passwordInput').fill('E2e-Other-2!');
      await Promise.all([page.waitForNavigation(), page.locator('#savePasswordBtn').click()]);
      expect((await anonymous.request.get(`${href}/alldata`)).status(), 'old unlock is void').toBe(401);
      await pub.reload();
      await expect(pub.locator('#passwordGatePage')).toBeVisible();
      errors.assert('public password gate');
    } finally {
      await anonymous.close();
      // clean-up: remove the protection again
      await open(page, '/assessment-urls-list');
      await page.locator('#urlsTbody tr:has(a[href="/assessment/3"]) [data-gx-action="password"]').click();
      await page.locator('#clearPasswordBtn').click();
      await Promise.all([page.waitForNavigation(), page.locator('dialog.gx-modal[open] .gx-modal__foot .gx-btn--danger').click()]);
    }
  });
});

test.describe('8 - database backup and restore (MariaDB only)', () => {
  test.skip(!process.env.E2E_MARIADB, 'needs a MariaDB backed instance: set E2E_MARIADB=1 (see README)');

  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('create a backup, change data, restore it, reject a file that is not a backup', async ({ page }) => {
    const errors = watchErrors(page, [/config\/database\/import/]); // the rejected import is answered with HTTP 400
    await open(page, '/config/database');
    await expect(page.locator('#currentVersion')).not.toHaveText('');

    // backup: the status region announces progress and the buttons are disabled meanwhile
    await expect(page.locator('#createBackupBtn')).toBeEnabled();
    await page.locator('#createBackupBtn').click();
    await expect(page.locator('#dbStatusRegion')).toContainText(/.+/);
    await expect(page.locator('#createBackupBtn')).toBeDisabled();
    await expect(page.locator('#dbStatusRegion .gx-alert--success')).toBeVisible({ timeout: 60_000 });
    const backupName = (await page.locator('#backupTableBody tr[data-file]').first().getAttribute('data-file'))!;
    expect(backupName).toMatch(/\.sql$/);

    // change data after the backup
    const control = uniqueName('E2E after backup');
    await open(page, '/security-control/create');
    await page.locator('#name').fill(control);
    await page.locator('#detail').fill('Created between backup and restore');
    await page.locator('#reference').fill('E2E-B');
    const domain = page.locator('#securityControlDomain');
    const first = await domain.locator('option').evaluateAll((os) => (os as HTMLOptionElement[]).map((o) => o.value).find((v) => v !== ''));
    if (first) await domain.selectOption(first);
    await page.locator('#securityControlForm button[type="submit"]').click();
    await page.waitForURL((url) => !url.pathname.endsWith('/security-control/create'));

    // restore: cancel keeps the data, confirm brings the backup state back
    await open(page, '/config/database');
    const restore = page.locator(`#backupTableBody tr[data-file="${backupName}"] [data-db-restore]`);
    await restore.click();
    const confirm = page.locator('dialog.gx-modal[open]');
    await expect(confirm.locator('#gxConfirmText')).toContainText(backupName);
    await confirm.locator('.gx-modal__foot .gx-btn--secondary').click();
    await open(page, '/security-control/list');
    await page.locator('#filterTitle').fill(control);
    await expect(page.locator('#controlsTableBody tr', { hasText: control })).toHaveCount(1);

    await open(page, '/config/database');
    await page.locator(`#backupTableBody tr[data-file="${backupName}"] [data-db-restore]`).click();
    await page.locator('dialog.gx-modal[open] .gx-modal__foot .gx-btn--danger').click();
    await expect(page.locator('#dbStatusRegion')).toContainText(/restore|wiederher|restaur/i, { timeout: 60_000 });
    await page.waitForURL(/\/config\/database/, { timeout: 30_000 });
    await settle(page);
    await open(page, '/security-control/list');
    await page.locator('#filterTitle').fill(control);
    await expect(page.locator('#controlsTableBody tr', { hasText: control })).toHaveCount(0);

    // import: a file that is not a Govinc backup is rejected before the database is touched
    await open(page, '/config/database');
    await page.locator('#importBackupBtn').click();
    await page.locator('#importFileInput').setInputFiles(tempFile('not-a-backup.sql', 'DROP TABLE IF EXISTS security_controls;\n'));
    await page.locator('#importConfirmBtn').click();
    await page.locator('dialog.gx-modal[open] .gx-modal__foot .gx-btn--danger').last().click();
    await expect(page.locator('#dbStatusRegion .gx-alert--danger')).toBeVisible({ timeout: 30_000 });

    await open(page, '/security-control/list');
    expect(await page.locator('#controlsTableBody tr').count(), 'controls survived the rejected import').toBeGreaterThan(0);
    errors.assert('database backup');
  });
});
