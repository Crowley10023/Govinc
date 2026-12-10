import { test, expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { THEME_KEY, login, open, settle, watchErrors, expectNoHorizontalOverflow } from './helpers';

const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'];

async function dashboard(page: Page) {
  const response = await page.request.get('/api/dashboard', { headers: { Accept: 'application/json' } });
  expect(response.ok(), 'GET /api/dashboard').toBeTruthy();
  return response.json();
}

test.describe('CR-007 point 4 - assessments per security catalog (last 12 months)', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('the section sits above the existing charts; "All catalogs" comes first and the numbers match the API', async ({ page }) => {
    const errors = watchErrors(page);
    const data = await dashboard(page);
    await open(page, '/statistics');
    const section = page.locator('#catalogKpiSection');
    await expect(section).toBeVisible();
    await expect(section.getByRole('heading', { level: 2 })).toHaveText(/last 12 months/i);
    await expect(page.locator('#catalogKpiPeriod')).not.toHaveText(/Loading/);

    const sectionTop = (await section.boundingBox())!.y;
    const monthlyTop = (await page.locator('#monthlyTitle').boundingBox())!.y;
    expect(sectionTop, 'catalog KPIs are above the monthly chart').toBeLessThan(monthlyTop);

    const cards = page.locator('#catalogKpiGrid > li');
    await expect(cards).toHaveCount(1 + data.catalogKpis.catalogs.length);
    await expect(cards.first().getByRole('heading', { level: 3 })).toHaveText('All catalogs');
    await expect(cards.first().locator('[data-f="created"]')).toHaveText(String(data.catalogKpis.total.created));
    await expect(cards.first().locator('[data-f="finished"]')).toHaveText(String(data.catalogKpis.total.finished));

    // sorted by created (desc)
    const created = await cards.locator('[data-f="created"]').allTextContents();
    const perCatalog = created.slice(1).map(Number);
    expect([...perCatalog].sort((a, b) => b - a)).toEqual(perCatalog);

    // every card has a chart and the table alternative with the 12 months
    for (let i = 0; i < (await cards.count()); i++) {
      const card = cards.nth(i);
      await expect(card.locator('canvas[role="img"]')).toHaveAttribute('aria-label', /.+/);
      await card.locator('details.gx-stat-data > summary').click();
      await expect(card.locator('tbody tr')).toHaveCount(12);
    }
    errors.assert('/statistics');
  });

  test('catalogs without activity are listed collapsed', async ({ page }) => {
    const data = await dashboard(page);
    await open(page, '/statistics');
    const inactive = page.locator('#catalogKpiInactive');
    if (data.catalogKpis.inactiveCatalogs.length === 0) {
      await expect(inactive).toBeHidden();
      return;
    }
    await expect(inactive).toBeVisible();
    await expect(inactive).not.toHaveJSProperty('open', true);
    await inactive.locator('summary').click();
    await expect(inactive.locator('li')).toHaveCount(data.catalogKpis.inactiveCatalogs.length);
  });

  for (const theme of ['light', 'dark'] as const) {
    test(`the section has no serious accessibility violations (${theme} theme)`, async ({ page }) => {
      await page.addInitScript(([key, value]) => localStorage.setItem(key, value), [THEME_KEY, theme]);
      await open(page, '/statistics');
      await expect(page.locator('#catalogKpiGrid > li').first()).toBeVisible();
      await page.evaluate(() => document.querySelectorAll('#catalogKpiSection details').forEach((d) => ((d as HTMLDetailsElement).open = true)));
      const results = await new AxeBuilder({ page }).include('#catalogKpiSection').withTags(WCAG_TAGS).analyze();
      const serious = results.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical');
      expect(serious.map((v) => `${v.id}: ${v.nodes[0]?.target.join(' ')}`)).toEqual([]);
    });
  }

  test('reduced motion switches the chart animation off', async ({ page }) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await open(page, '/statistics');
    await expect(page.locator('#catalogKpiGrid canvas').first()).toBeVisible();
    const animation = await page.evaluate(() => {
      const canvas = document.querySelector('#catalogKpiGrid canvas') as HTMLCanvasElement;
      // @ts-ignore Chart.js is a global on this page
      return Chart.getChart(canvas).options.animation;
    });
    expect(animation).toBe(false);
  });

  test('the cards reflow to one column without horizontal scrolling at 320 px', async ({ page }) => {
    await page.setViewportSize({ width: 320, height: 800 });
    await open(page, '/statistics');
    await expect(page.locator('#catalogKpiGrid > li').first()).toBeVisible();
    await settle(page);
    await expectNoHorizontalOverflow(page, '/statistics at 320px');
    const cards = page.locator('#catalogKpiGrid > li');
    if ((await cards.count()) > 1) {
      const first = (await cards.nth(0).boundingBox())!;
      const second = (await cards.nth(1).boundingBox())!;
      expect(second.y, 'second card is below the first (one column)').toBeGreaterThan(first.y);
    }
  });
});
