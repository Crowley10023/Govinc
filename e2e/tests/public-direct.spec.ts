import { test, expect } from '@playwright/test';
import { directUrlPath, login, open, settle, uniqueName, watchErrors } from './helpers';

test.describe('4 - public direct assessment page', () => {
  test('internal URL copy and public direct page: answer a control, comment, "ready for review" confirm can be cancelled', async ({ page, browser, baseURL }) => {
    await login(page);
    await open(page, '/assessment-urls-list');
    const copyLink = page.locator('#urlsTbody tr:has(a[href="/assessment/1"]) [data-gx-action="copy-url"]').first();
    await expect(copyLink, 'copy button for assessment 1 internal URL (dev seed)').toBeVisible();
    const internalPath = (await copyLink.getAttribute('data-copy-url'))!;
    expect(internalPath).toBe('/assessment/1');
    await page.context().grantPermissions(['clipboard-read', 'clipboard-write'], { origin: new URL(baseURL!).origin });
    await copyLink.click();
    await expect.poll(() => page.evaluate(() => navigator.clipboard.readText())).toBe(new URL(internalPath, baseURL!).href);
    const href = await directUrlPath(page, 1);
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
      await expect(dialog.locator('#gxConfirmText')).toContainText('The issuer will be informed and will start the evaluation.');
      await expect(dialog.locator('.gx-alert--warning[data-gx-confirm-hint]')).toContainText('can no longer edit the form');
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

  for (const [assessmentId, readOnly] of [[1, false], [2, true]] as const) {
    test(`expand / collapse all (assessment ${assessmentId}${readOnly ? ', read-only' : ''}): follows the real state, domains only`, async ({ page, browser, baseURL }) => {
      await login(page);
      const href = await directUrlPath(page, assessmentId);
      const anonymous = await browser.newContext({ baseURL: baseURL!, viewport: { width: 1440, height: 900 } });
      const pub = await anonymous.newPage();
      const errors = watchErrors(pub);
      try {
        await pub.goto(`${href}?lang=en`);
        await expect(pub.locator('#mainContainer')).toBeVisible();
        if (readOnly) await expect(pub.locator('#directReadonly')).toBeVisible();

        const toggle = pub.locator('#direct-expand-all-btn');
        const domains = pub.locator('#controls-container > details');
        const closed = pub.locator('#controls-container > details:not([open])');
        expect(await domains.count()).toBeGreaterThan(1);
        await expect(toggle).toBeVisible();
        await expect(toggle).toHaveAccessibleName(/expand all/i);
        await expect(toggle).toHaveAttribute('aria-pressed', 'false');

        await toggle.click();
        await expect(closed).toHaveCount(0);
        await expect(toggle).toHaveText(/collapse all/i);
        await expect(toggle).toHaveAttribute('aria-pressed', 'true');
        // the "Assessment details" card is not a domain and stays as it was
        await expect(pub.locator('#assessmentDetailsCard')).not.toHaveAttribute('open', '');

        // closing one domain by hand: the button offers "Expand all" again
        await domains.first().locator('summary').click();
        await expect(toggle).toHaveText(/expand all/i);
        await expect(toggle).toHaveAttribute('aria-pressed', 'false');
        await toggle.click();
        await expect(closed).toHaveCount(0);
        await expect(toggle).toHaveText(/collapse all/i);

        // opening the last closed domain by hand flips the state without clicking the button
        await toggle.click();
        await expect(domains.locator('xpath=self::details[@open]')).toHaveCount(0);
        for (let i = 0; i < await domains.count(); i++) await domains.nth(i).locator('summary').click();
        await expect(toggle).toHaveText(/collapse all/i);

        // keyboard: reachable and operable with Enter
        await toggle.focus();
        await pub.keyboard.press('Enter');
        await expect(closed).toHaveCount(await domains.count());
        await expect(toggle).toHaveAttribute('aria-pressed', 'false');

        // German UI: translated label
        await pub.locator('[data-gx-lang="de"]').first().click();
        await expect(pub.locator('html')).toHaveAttribute('lang', 'de');
        await expect(pub.locator('#direct-expand-all-btn')).toHaveText(/alle aufklappen/i);
        await settle(pub);
        errors.assert('direct view expand/collapse');
      } finally {
        await anonymous.close();
      }
    });
  }
});
