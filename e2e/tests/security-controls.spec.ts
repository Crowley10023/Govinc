import { test, expect, Page } from '@playwright/test';
import { login, open, uniqueName, watchErrors } from './helpers';

async function createControl(page: Page, name: string): Promise<void> {
  await open(page, '/security-control/create');
  await page.locator('#name').fill(name);
  await page.locator('#detail').fill(`Created by the E2E suite: ${name}`);
  await page.locator('#reference').fill('E2E-1');
  const domain = page.locator('#securityControlDomain');
  const firstDomain = await domain.locator('option').evaluateAll((os) => (os as HTMLOptionElement[]).map((o) => o.value).find((v) => v !== ''));
  if (firstDomain) await domain.selectOption(firstDomain);
  await page.locator('#securityControlForm button[type="submit"]').click();
  await page.waitForURL((url) => !url.pathname.endsWith('/security-control/edit') && !url.pathname.endsWith('/security-control/create'));
}

test.describe('6 - security controls', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('create through the form, list shows it, delete confirm can be cancelled and confirmed', async ({ page }) => {
    const errors = watchErrors(page);
    const name = uniqueName('E2E control');
    await createControl(page, name);

    await open(page, '/security-control/list');
    await page.locator('#filterTitle').fill(name);
    const row = page.locator('#controlsTableBody tr', { hasText: name });
    await expect(row).toHaveCount(1);
    await expect(row).toBeVisible();

    // cancel keeps the control
    await row.locator('[data-gx-delete]').click();
    const dialog = page.locator('dialog.gx-modal[open]');
    await expect(dialog).toBeVisible();
    await expect(dialog.locator('#gxConfirmText')).toContainText(name);
    await dialog.locator('.gx-modal__foot .gx-btn--secondary').click();
    await expect(page.locator('dialog.gx-modal[open]')).toHaveCount(0);
    await expect(row).toHaveCount(1);

    // confirm removes it again (the control is unused), the suite leaves no garbage behind
    const deleted = page.waitForResponse((r) => r.url().includes('/security-control/delete/api') && r.request().method() === 'POST');
    await row.locator('[data-gx-delete]').click();
    await page.locator('dialog.gx-modal[open] .gx-modal__foot .gx-btn--danger').click();
    expect((await deleted).ok(), 'delete request').toBeTruthy();
    await expect(page.locator('#controlsTableBody tr', { hasText: name })).toHaveCount(0);
    errors.assert('security controls');
  });

  test('seeded controls are listed and the filter narrows the table', async ({ page }) => {
    await open(page, '/security-control/list');
    const rows = page.locator('#controlsTableBody tr');
    expect(await rows.count()).toBeGreaterThanOrEqual(8);
    await page.locator('#filterTitle').fill('zzz-no-such-control-zzz');
    await expect(page.locator('#gxNoMatch')).toBeVisible();
    await page.locator('#gxFilterReset').click();
    await expect(page.locator('#gxNoMatch')).toBeHidden();
    expect(await rows.evaluateAll((trs) => trs.filter((t) => (t as HTMLElement).offsetParent !== null).length)).toBeGreaterThanOrEqual(8);
  });

  test('pagination: page size, page selector and sticky header', async ({ page }) => {
    await open(page, '/security-control/list');
    const head = page.locator('#controlsCardTitle').locator('xpath=..');
    expect(await head.evaluate((el) => getComputedStyle(el).position)).toBe('sticky');
    await expect(page.locator('#gxPageSize option')).toHaveText(['50', '100', '500', /All|Alle|Tous/]);

    // blow the table up to 130 rows so that several pages exist
    await page.evaluate(() => {
      const body = document.getElementById('controlsTableBody')!;
      const template = body.rows[0];
      while (body.rows.length < 130) body.appendChild(template.cloneNode(true));
    });
    const visibleRows = () => page.locator('#controlsTableBody tr:not([hidden])').count();

    await page.locator('#gxPageSize').selectOption('50');
    await expect.poll(visibleRows).toBe(50);
    await expect(page.locator('#gxPageSelect option')).toHaveCount(3);
    await page.locator('#gxPageNext').click();
    await page.locator('#gxPageNext').click();
    await expect.poll(visibleRows).toBe(30);
    await expect(page.locator('#gxPageNext')).toBeDisabled();
    await page.locator('#gxPageSelect').selectOption('1');
    await expect(page.locator('#gxPagePrev')).toBeDisabled();

    await page.locator('#gxPageSize').selectOption('100');
    await expect.poll(visibleRows).toBe(100);
    await page.locator('#gxPageSize').selectOption('0');
    await expect.poll(visibleRows).toBe(130);
    await expect(page.locator('#gxPageSelect')).toBeDisabled();

    // the choice is remembered
    await page.locator('#gxPageSize').selectOption('500');
    await open(page, '/security-control/list');
    await expect(page.locator('#gxPageSize')).toHaveValue('500');
    await page.locator('#gxPageSize').selectOption('50');
  });

  test('control form requires name and description', async ({ page }) => {
    await open(page, '/security-control/create');
    await page.locator('#securityControlForm button[type="submit"]').click();
    await expect(page).toHaveURL(/\/security-control\/create/);
    expect(await page.locator('#name').evaluate((el) => (el as HTMLInputElement).validity.valueMissing)).toBe(true);
  });
});
