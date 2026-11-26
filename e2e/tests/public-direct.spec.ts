import { test, expect } from '@playwright/test';
import { login, open, settle, uniqueName, watchErrors } from './helpers';

test.describe('4 - public direct assessment page', () => {
  test('token from the URL list: answer a control, comment, "ready for review" confirm can be cancelled', async ({ page, browser, baseURL }) => {
    await login(page);
    await open(page, '/assessment-urls-list');
    const link = page.locator('#urlsTbody tr:has(a[href="/assessment/1"]) a[href^="/assessment-direct/"]').first();
    await expect(link, 'direct URL of assessment 1 (dev seed)').toBeVisible();
    const href = (await link.getAttribute('href'))!;
    expect(href).toMatch(/^\/assessment-direct\/[^/]+$/);

    // the page is public: use a context without the admin session
    const anonymous = await browser.newContext({ baseURL: baseURL!, viewport: { width: 1440, height: 900 } });
    const pub = await anonymous.newPage();
    const errors = watchErrors(pub);
    try {
      await pub.goto(`${href}?lang=en`);
      await expect(pub.locator('#mainContainer')).toBeVisible();
      await expect(pub.locator('#directLoading')).toBeHidden();
      await expect(pub.locator('#ad-name')).toContainText('Dev Seed');
      await expect(pub.locator('#total-count')).not.toHaveText('0');

      await pub.evaluate(() => document.querySelectorAll('#controls-container details').forEach((d) => ((d as HTMLDetailsElement).open = true)));
      const select = pub.locator('select[data-gx-answer]:not([disabled])').first();
      const controlId = (await select.getAttribute('data-control-id'))!;
      const values = await select.locator('option').evaluateAll((os) => (os as HTMLOptionElement[]).map((o) => o.value).filter((v) => v !== ''));
      const current = await select.inputValue();
      const next = values.find((v) => v !== current)!;

      const answerSaved = pub.waitForResponse((r) => r.url().includes('/answer') && r.request().method() === 'POST');
      await select.selectOption(next);
      expect((await answerSaved).ok(), 'direct answer saved').toBeTruthy();

      const comment = uniqueName('E2E public comment');
      const textarea = pub.locator(`textarea[data-gx-comment][data-control-id="${controlId}"]`);
      const commentSaved = pub.waitForResponse((r) => r.url().includes(`/control/${controlId}/comment`));
      await textarea.fill(comment);
      expect((await commentSaved).ok(), 'direct comment saved').toBeTruthy();

      await pub.reload();
      await expect(pub.locator('#mainContainer')).toBeVisible();
      await expect(pub.locator(`#select-control-${controlId}`)).toHaveValue(next);
      await expect(pub.locator(`textarea[data-gx-comment][data-control-id="${controlId}"]`)).toHaveValue(comment);
      const answered = Number(await pub.locator('#answered-count').innerText());
      expect(answered).toBeGreaterThanOrEqual(1);
      await expect(pub.locator('#completion-track')).toHaveAttribute('aria-valuenow', /\d+/);

      // "ready for review": confirmation dialog, cancel keeps the assessment open
      let finalizeCalls = 0;
      pub.on('request', (r) => { if (r.url().endsWith('/finalize')) finalizeCalls++; });
      await pub.locator('#finalize-btn').click();
      const dialog = pub.locator('dialog.gx-modal[open]');
      await expect(dialog).toBeVisible();
      await expect(dialog.locator('#gxConfirmTitle')).not.toBeEmpty();
      await dialog.locator('.gx-modal__foot .gx-btn--secondary').click();
      await expect(pub.locator('dialog.gx-modal[open]')).toHaveCount(0);
      await expect(pub.locator('#finalize-btn')).toBeVisible();
      await expect(pub.locator('#directReadonly')).toBeHidden();
      expect(finalizeCalls, 'cancel must not call /finalize').toBe(0);

      // language of the public page can be switched
      await pub.locator('[data-gx-lang="de"]').first().click();
      await expect(pub.locator('html')).toHaveAttribute('lang', 'de');
      await settle(pub);
      errors.assert('public direct page');
    } finally {
      await anonymous.close();
    }
  });

  test('invalid token never shows an assessment (landing / error state)', async ({ page }) => {
    await page.goto('/assessment-direct/this-token-does-not-exist?lang=en');
    await expect(page.getByRole('heading', { level: 1 }).first()).toBeVisible({ timeout: 15_000 });
    await expect(page.locator('#mainContainer')).toHaveCount(0);
    await expect(page.locator('body')).not.toContainText('Dev Seed');
  });
});
