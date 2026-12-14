import { test, expect, Page } from '@playwright/test';
import { ALL_PAGES, KEY_PAGES } from './pages';
import { directUrlPath, expectNoHorizontalOverflow, login, open, settle, uniqueName } from './helpers';

/**
 * Work plan items F-49 (dialog widths), F-50 (catalog switches), F-52 (catalog control filters)
 * and F-54..F-56 (single-card edit pages are centred).
 */

const VIEWPORTS = [
  { width: 1440, height: 900 },
  { width: 1024, height: 768 },
  { width: 768, height: 1024 },
  { width: 390, height: 844 },
];

test.beforeEach(async ({ page }) => {
  await login(page, 'en');
});

interface DialogMetric {
  id: string;
  width: number;
  left: number;
  right: number;
  scrollOverflow: number;
  bodyOverflow: number;
  pageOverflow: number;
}

/** Opens every <dialog> of the current page with showModal() (content that scripts fill later is not needed for the width check). */
async function measureDialogs(page: Page): Promise<DialogMetric[]> {
  return page.evaluate(() => {
    const out: DialogMetric[] = [];
    document.querySelectorAll('dialog').forEach((d, index) => {
      const dialog = d as HTMLDialogElement;
      if (dialog.id === 'gxPalette') return;
      const wasOpen = dialog.open;
      if (!wasOpen) dialog.showModal();
      const rect = dialog.getBoundingClientRect();
      const body = dialog.querySelector('.gx-modal__body, .gx-wizard__body, .gx-email__body, .gx-import__body') as HTMLElement | null;
      out.push({
        id: dialog.id || `#${index}`,
        width: rect.width,
        left: rect.left,
        right: rect.right,
        scrollOverflow: dialog.scrollWidth - dialog.clientWidth,
        bodyOverflow: body ? body.scrollWidth - body.clientWidth : 0,
        pageOverflow: document.documentElement.scrollWidth - document.documentElement.clientWidth,
      });
      if (!wasOpen) dialog.close();
    });
    return out;
  });
}

test.describe('F-49 dialogs fit every viewport', () => {
  test('all dialogs stay inside the viewport without horizontal scroll', async ({ page }) => {
    test.setTimeout(600_000);
    const paths = [...ALL_PAGES, '/assessment/1', '/assessment/2', '/orgservices/list'];
    const direct = await directUrlPath(page, 1);
    paths.push(direct);
    const failures: string[] = [];
    let checked = 0;
    for (const viewport of VIEWPORTS) {
      await page.setViewportSize(viewport);
      for (const path of Array.from(new Set(paths))) {
        const response = await page.goto(path);
        if (!response || response.status() >= 400) continue;
        await settle(page);
        const metrics = await measureDialogs(page);
        for (const m of metrics) {
          checked++;
          const label = `${path} dialog#${m.id} @${viewport.width}px`;
          if (m.left < -0.5 || m.right > viewport.width + 0.5) failures.push(`${label}: outside viewport (${Math.round(m.left)}..${Math.round(m.right)})`);
          if (m.width > viewport.width - 31) failures.push(`${label}: wider than viewport - 32px (${Math.round(m.width)}px)`);
          if (m.scrollOverflow > 1) failures.push(`${label}: horizontal scroll inside dialog (${m.scrollOverflow}px)`);
          if (m.bodyOverflow > 1) failures.push(`${label}: horizontal scroll inside dialog body (${m.bodyOverflow}px)`);
          if (m.pageOverflow > 1) failures.push(`${label}: page overflow while open (${m.pageOverflow}px)`);
        }
      }
    }
    expect(checked, 'dialogs measured').toBeGreaterThan(40);
    expect(failures, failures.join('\n')).toEqual([]);
  });
});

test.describe('F-50 / F-52 security catalog editor', () => {
  test('switches toggle visually and persist; control filters work', async ({ page }) => {
    const name = uniqueName('E2E Catalog');
    await open(page, '/security-catalog/edit');
    await page.locator('#name').fill(name);
    await page.locator('#description').fill('switch test');
    await page.locator('#revision').fill('1');
    await page.locator('#maturityModelId').selectOption({ index: 1 });

    const track = (id: string) => page.locator(`label[for="${id}"] .gx-switch__track`);
    const bg = (id: string) => track(id).evaluate((el) => getComputedStyle(el).backgroundColor);
    for (const id of ['versionManaged', 'qualifiedFeedbackEnabled']) {
      const before = await bg(id);
      await track(id).click();
      await expect(page.locator(`#${id}`)).toBeChecked();
      await expect.poll(() => bg(id), { message: `${id} track colour must change when checked` }).not.toBe(before);
    }

    // F-52 filters
    const rows = page.locator('#controlList .gx-sec-control:not([hidden])');
    const total = await rows.count();
    expect(total).toBeGreaterThan(2);
    await page.locator('#selectVisible').click();
    await expect(page.locator('#controlCount')).toContainText(`${total} of ${total}`);
    await page.locator('#clearVisible').click();
    await expect(page.locator('#controlCount')).toContainText(`0 of ${total}`);
    await rows.first().locator('input').check();
    await page.locator('#assignmentFilter [data-mode="selected"]').click();
    await expect(rows).toHaveCount(1);
    await page.locator('#assignmentFilter [data-mode="unselected"]').click();
    await expect(rows).toHaveCount(total - 1);
    await page.locator('#resetFilters').click();
    await expect(rows).toHaveCount(total);
    await page.locator('#domainFilter').selectOption({ index: 1 });
    expect(await rows.count()).toBeLessThan(total);
    await page.locator('#resetFilters').click();
    await page.locator('#controlFilter').fill('zzzz-no-such-control');
    await expect(page.locator('#noResults')).toBeVisible();
    await page.locator('#resetFilters').click();

    await page.locator('main form button[type="submit"]').click();
    await page.waitForURL('**/security-catalog/list');

    // reload the editor: both switches are still on
    await page.locator('tr', { hasText: name }).locator('a[href*="/security-catalog/edit"]').click();
    await expect(page.locator('#versionManaged')).toBeChecked();
    await expect(page.locator('#qualifiedFeedbackEnabled')).toBeChecked();
    await expect(page.locator('#controlList input:checked')).toHaveCount(1);
  });
});

test.describe('F-54..F-56 edit pages are centred', () => {
  const PAGES = [
    '/security-control-domain/create',
    '/maturitymodel/edit',
    '/orgunits/create',
    '/security-capability/create',
    '/orgservices/create',
  ];
  for (const path of PAGES) {
    test(`${path} header and card share one centred column`, async ({ page }) => {
      await page.setViewportSize({ width: 1440, height: 900 });
      const response = await page.goto(path);
      expect(response!.status()).toBeLessThan(400);
      await expect(page.locator('main form')).toBeVisible();
      const geometry = await page.evaluate(() => {
        const card = document.querySelector('main .gx-card') as HTMLElement;
        const r = card.getBoundingClientRect();
        return { left: r.left, right: r.right, width: r.width, viewport: document.documentElement.clientWidth };
      });
      expect(Math.abs(geometry.left - (geometry.viewport - geometry.right)), `${path}: left/right gap`).toBeLessThan(2);
      expect(geometry.width, `${path}: card width`).toBeLessThan(900);
    });
  }
});

test.describe('CR-005 longer languages (Spanish, Czech) fit desktop and mobile width', () => {
  for (const lang of ['es', 'cs'] as const) {
    test(`${lang}: no horizontal overflow on the key pages and in the command palette`, async ({ page }) => {
      test.setTimeout(300_000);
      const failures: string[] = [];
      try {
        await login(page, lang);
        for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
          await page.setViewportSize(viewport);
          for (const path of KEY_PAGES) {
            const response = await page.goto(path);
            if (!response || response.status() >= 400) continue;
            await settle(page);
            try {
              await expectNoHorizontalOverflow(page, `${path} (${lang}, ${viewport.width}px)`);
            } catch (e) {
              failures.push(`${path} @${viewport.width}px: ${(e as Error).message.split('\n')[0]}`);
            }
          }
        }
        await page.setViewportSize({ width: 390, height: 844 });
        await open(page, '/');
        await page.keyboard.press('Control+k');
        await expect(page.locator('dialog#gxPalette')).toHaveJSProperty('open', true);
        const palette = await page.locator('dialog#gxPalette').evaluate((d) => d.scrollWidth - d.clientWidth);
        if (palette > 1) failures.push(`command palette @390px: horizontal scroll (${palette}px)`);
        expect(failures, failures.join('\n')).toEqual([]);
      } finally {
        await page.setViewportSize({ width: 1440, height: 900 });
        await open(page, '/?lang=en');
      }
    });
  }
});