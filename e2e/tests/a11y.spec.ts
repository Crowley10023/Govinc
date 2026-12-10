import { test, expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { THEME_KEY, deleteMacros, devSeedMacro, directUrlPath, login, open, settle, uniqueName } from './helpers';
import { KEY_PAGES } from './pages';

const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'];

/** Violations accepted for now, "<path>|<rule id>"; keep this list empty whenever possible and document each entry. */
const KNOWN: string[] = [];

async function scan(page: Page, path: string, theme: 'light' | 'dark'): Promise<string[]> {
  const response = await page.goto(path);
  if (!response || response.status() >= 400) return [`${path} [${theme}]: HTTP ${response?.status()}`];
  await settle(page);
  await expect(page.locator('html')).toHaveAttribute('data-gx-theme', theme);
  const results = await new AxeBuilder({ page }).withTags(WCAG_TAGS).analyze();
  return results.violations
    .filter((v) => v.impact === 'serious' || v.impact === 'critical')
    .filter((v) => !KNOWN.includes(`${path}|${v.id}`))
    .map((v) => {
      const targets = v.nodes.slice(0, 3).map((n) => n.target.join(' ')).join('; ');
      return `${path} [${theme}] ${v.impact} ${v.id} (${v.nodes.length}x): ${v.help} -> ${targets}`;
    });
}

test.describe('9 - axe WCAG 2.2 AA', () => {
  for (const theme of ['light', 'dark'] as const) {
    test(`key pages have no serious/critical violations (${theme} theme)`, async ({ page }) => {
      test.setTimeout(300_000);
      await page.addInitScript(([key, value]) => localStorage.setItem(key, value), [THEME_KEY, theme]);
      await login(page);
      const violations: string[] = [];
      for (const path of KEY_PAGES) violations.push(...(await scan(page, path, theme)));

      // the public pages of anonymous users
      const directPath = await directUrlPath(page);
      const anonymous = await page.context().browser()!.newContext({ baseURL: test.info().project.use.baseURL });
      const pub = await anonymous.newPage();
      await pub.addInitScript(([key, value]) => localStorage.setItem(key, value), [THEME_KEY, theme]);
      try {
        violations.push(...(await scan(pub, '/login', theme)));
        violations.push(...(await scan(pub, '/assessment-direct', theme)));
        await pub.goto(directPath);
        await expect(pub.locator('#mainContainer')).toBeVisible();
        await pub.evaluate(() => document.querySelectorAll('#controls-container details').forEach((d) => ((d as HTMLDetailsElement).open = true)));
        const results = await new AxeBuilder({ page: pub }).withTags(WCAG_TAGS).analyze();
        for (const v of results.violations.filter((x) => x.impact === 'serious' || x.impact === 'critical')) {
          violations.push(`public direct page [${theme}] ${v.impact} ${v.id} (${v.nodes.length}x): ${v.help} -> ${v.nodes.slice(0, 3).map((n) => n.target.join(' ')).join('; ')}`);
        }
      } finally {
        await anonymous.close();
      }
      expect(violations, `WCAG violations in ${theme} theme`).toEqual([]);
    });
  }

  test('assessment details with all domains expanded (dark) is accessible', async ({ page }) => {
    await page.addInitScript(([key, value]) => localStorage.setItem(key, value), [THEME_KEY, 'dark']);
    await login(page);
    await page.goto('/assessment/1');
    await settle(page);
    await page.evaluate(() => document.querySelectorAll('details.gx-domain').forEach((d) => ((d as HTMLDetailsElement).open = true)));
    const results = await new AxeBuilder({ page }).withTags(WCAG_TAGS).analyze();
    const serious = results.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical');
    expect(serious.map((v) => `${v.id}: ${v.nodes[0]?.target.join(' ')}`)).toEqual([]);
  });
});

/** CR-007 point 1: the macro pages (also part of KEY_PAGES), the landing section, the customise dialog and the wizard pages. */
test.describe('9b - axe WCAG 2.2 AA: macros', () => {
  for (const theme of ['light', 'dark'] as const) {
    test(`landing section, customise dialog, editor and wizard (question, summary, result) have no serious violations (${theme} theme)`, async ({ page }) => {
      test.setTimeout(180_000);
      await page.addInitScript(([key, value]) => localStorage.setItem(key, value), [THEME_KEY, theme]);
      await login(page);
      const id = await devSeedMacro(page, uniqueName('E2E Macro A11y'));
      const scan = async (what: string) => {
        const results = await new AxeBuilder({ page }).withTags(WCAG_TAGS).analyze();
        const serious = results.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical');
        expect(serious.map((v) => `${v.id}: ${v.nodes[0]?.target.join(' ')}`), `${what} [${theme}]`).toEqual([]);
      };
      const wizard = page.locator('dialog.gx-wizard[open]');
      try {
        await open(page, `/macros/${id}`);
        await expect(page.locator('#macroSteps > li').first()).toBeVisible();
        await scan('macro editor with steps');

        await open(page, '/');
        await expect(page.locator('#gxMacros')).toBeVisible();
        await scan('landing page with the macro section');
        await page.locator('#gxMacrosCustomise').click();
        await expect(page.locator('dialog[aria-labelledby="gxMacroCustomiseTitle"]')).toBeVisible();
        await scan('customise dialog');
        await page.keyboard.press('Escape');

        await page.locator(`#gxMacroTiles .gx-tile[data-macro-id="${id}"]`).click();
        await expect(wizard.locator('.gx-wizard__progress')).toContainText('Step 1 of 4');
        await scan('wizard question (picker)');
        await wizard.getByRole('button', { name: 'Select org unit' }).click();
        await page.locator('dialog#macroOrgUnitModal .gx-orgpicker__select', { hasText: 'Dev Seed Org Unit' }).click();
        await wizard.locator('.gx-modal__foot .gx-btn--primary').click();
        await expect(wizard.locator('.gx-wizard__progress')).toContainText('Step 2 of 4');
        await scan('wizard question (text)');
        await wizard.locator('.gx-modal__foot .gx-btn--primary').click();
        await wizard.locator('.gx-modal__foot .gx-btn--primary').click();
        await expect(wizard.locator('.gx-wizard__progress')).toContainText('Summary');
        await expect(wizard).toContainText('Dev Seed Catalog');
        await scan('wizard summary');
        await wizard.locator('.gx-modal__foot .gx-btn--primary', { hasText: 'Create' }).click();
        await expect(wizard.getByRole('heading', { name: 'The macro has finished' })).toBeVisible();
        await scan('wizard result');
      } finally {
        await deleteMacros(page, [id]);
      }
    });
  }
});
