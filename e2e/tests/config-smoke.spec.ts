import { test, expect } from '@playwright/test';
import { login, open, settle, expectNoHorizontalOverflow, watchErrors } from './helpers';
import { CONFIG_PAGES } from './pages';

const VIEWPORTS = [
  { name: '1440px', width: 1440, height: 900 },
  { name: '390px', width: 390, height: 844 },
];

test.describe('8 - config pages smoke', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  for (const viewport of VIEWPORTS) {
    test(`all config pages render without console errors or horizontal overflow at ${viewport.name}`, async ({ page }) => {
      await page.setViewportSize({ width: viewport.width, height: viewport.height });
      const errors = watchErrors(page);
      const problems: string[] = [];
      for (const path of CONFIG_PAGES) {
        errors.clear();
        const response = await page.goto(path);
        if (!response || response.status() >= 400) {
          problems.push(`${path}: HTTP ${response?.status()}`);
          continue;
        }
        await settle(page);
        if (!(await page.locator('main#gx-main').isVisible())) problems.push(`${path}: no visible main#gx-main`);
        if ((await page.getByRole('heading', { level: 1 }).count()) < 1) problems.push(`${path}: no h1`);
        const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
        if (overflow > 1) problems.push(`${path}: horizontal overflow of ${overflow}px`);
        for (const e of errors.errors) problems.push(`${path}: ${e}`);
      }
      expect(problems, `problems at ${viewport.name}`).toEqual([]);
    });
  }

  test('primary navigation menu opens and does not overflow', async ({ page }) => {
    await open(page, '/');
    await page.locator('#gxPrimaryNav button[data-gx-toggle]').last().click();
    const links = page.locator('#gxPrimaryNav .gx-menu:not([hidden]) a.gx-menu__link');
    await expect(links.first()).toBeVisible();
    await expectNoHorizontalOverflow(page, 'home with open menu');
  });
});
