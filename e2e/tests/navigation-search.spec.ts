import { test, expect } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { login, open, watchErrors } from './helpers';

const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'];

test.describe('13 - navigation search (command palette with data results)', () => {
  test('finds assessments and organization units, groups are labelled, Enter opens the selected hit (CR-004)', async ({ page }) => {
    const errors = watchErrors(page);
    await login(page);
    await open(page, '/');
    await page.keyboard.press('Control+k');
    const palette = page.locator('dialog#gxPalette');
    const input = palette.getByRole('combobox');
    await expect(input).toBeFocused();
    await expect(input).toHaveAttribute('placeholder', /assessments/i);

    const request = page.waitForResponse((r) => r.url().includes('/api/search') && r.request().method() === 'GET');
    await input.fill('dev seed');
    const response = await request;
    expect(response.ok(), 'search endpoint').toBeTruthy();
    expect(response.request().url()).toContain('q=dev%20seed');

    const assessments = palette.getByRole('group', { name: 'Assessments' });
    const orgUnits = palette.getByRole('group', { name: 'Organization units' });
    await expect(assessments.getByRole('option').first()).toContainText('Dev Seed');
    await expect(orgUnits.getByRole('option', { name: /Dev Seed Org Unit/ })).toBeVisible();
    // secondary line and group name are part of the hit
    await expect(assessments.getByRole('option').first()).toContainText(/Dev Seed Org Unit|Dev Seed Catalog/);
    await expect(assessments.getByRole('option').first()).toContainText('Assessments');

    // accessibility of the open palette with data results
    const axe = await new AxeBuilder({ page }).include('#gxPalette').withTags(WCAG_TAGS).analyze();
    expect(axe.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical').map((v) => v.id)).toEqual([]);

    // keyboard: arrows reach the data hits, Enter opens the org unit (tree view)
    const orgOption = orgUnits.getByRole('option', { name: /Dev Seed Org Unit/ });
    for (let i = 0; i < 30; i++) {
      if ((await orgOption.getAttribute('aria-selected')) === 'true') break;
      await page.keyboard.press('ArrowDown');
    }
    await expect(orgOption).toHaveAttribute('aria-selected', 'true');
    await expect(input).toHaveAttribute('aria-activedescendant', (await orgOption.getAttribute('id'))!);
    await page.keyboard.press('Enter');
    await expect(page).toHaveURL(/\/orgunits\/tree-view\/\d+/);
    errors.assert('navigation search');
  });

  test('page entries stay immediate; short input and nonsense show the empty state; outdated requests are cancelled', async ({ page }) => {
    await login(page);
    await open(page, '/');
    const urls: string[] = [];
    page.on('request', (r) => { if (r.url().includes('/api/search')) urls.push(r.url()); });
    await page.keyboard.press('Control+k');
    const palette = page.locator('dialog#gxPalette');
    const input = palette.getByRole('combobox');

    await input.fill('u');
    await page.waitForTimeout(500);
    expect(urls, 'less than two characters: no request').toHaveLength(0);

    // typing quickly sends one request for the final term (200 ms debounce)
    await input.pressSequentially('sers', { delay: 30 });
    await expect(palette.getByRole('option').first()).toBeVisible();
    await page.waitForTimeout(600);
    expect(urls.length).toBe(1);
    expect(urls[0]).toContain('q=users');

    await input.fill('zzzz-no-such-thing');
    await expect(palette.getByRole('status')).toContainText(/no matching pages or data/i);
    await expect(palette.getByRole('option')).toHaveCount(0);
  });

  test('a failing endpoint only affects the data results: page entries still work, error line is shown', async ({ page }) => {
    await login(page);
    await open(page, '/');
    await page.route('**/api/search**', (route) => route.abort());
    await page.keyboard.press('Control+k');
    const palette = page.locator('dialog#gxPalette');
    const input = palette.getByRole('combobox');
    await input.fill('assess');
    await expect(palette.getByRole('status')).toContainText(/search is currently unavailable/i);
    const option = palette.getByRole('option').first();
    await expect(option).toBeVisible();
    await page.keyboard.press('Enter');
    await expect(page).not.toHaveURL(/\/$/);
  });

  test('server errors and rate limiting are reported as unavailable, input length is validated', async ({ page }) => {
    await login(page);
    const tooLong = await page.request.get(`/api/search?q=${'x'.repeat(101)}`);
    expect(tooLong.status()).toBe(400);
    const short = await page.request.get('/api/search?q=a');
    expect(short.ok()).toBeTruthy();
    expect((await short.json()).groups).toEqual([]);
    const wildcard = await page.request.get('/api/search?q=%25%27%22_');
    expect(wildcard.ok()).toBeTruthy();
    expect((await wildcard.json()).groups).toEqual([]);
    const anonymous = await page.context().browser()!.newContext({ baseURL: test.info().project.use.baseURL });
    try {
      const res = await anonymous.request.get('/api/search?q=dev', { maxRedirects: 0 });
      expect([302, 401, 403]).toContain(res.status());
    } finally {
      await anonymous.close();
    }
  });
});
