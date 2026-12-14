import { test, expect, Page } from '@playwright/test';
import { login, open, settle, uniqueName, watchErrors } from './helpers';

const OPEN_ASSESSMENT = '/assessment/1';

async function openAssessment(page: Page, path = OPEN_ASSESSMENT): Promise<void> {
  await open(page, path);
  await expect(page.locator('h1#assessment-title')).toContainText('Dev Seed');
  await settle(page);
  // answer counters are filled client-side after the page script has run
  await expect(page.locator('#total-count')).not.toHaveText('0');
}

async function expandAll(page: Page): Promise<void> {
  const button = page.locator('#expand-collapse-all-btn');
  if ((await button.getAttribute('aria-pressed')) !== 'true') await button.click();
  await expect(page.locator('details.gx-domain').first()).toHaveJSProperty('open', true);
}

/** Selects an answer that differs from the current one so that a change (and a save) really happens. */
async function chooseDifferentAnswer(page: Page, controlId: string): Promise<string> {
  const select = page.locator(`select.answer-select[data-control-id="${controlId}"]`);
  const current = await select.inputValue();
  const values = await select.locator('option').evaluateAll((os) => (os as HTMLOptionElement[]).map((o) => o.value).filter((v) => v !== ''));
  const next = values.find((v) => v !== current)!;
  const saved = page.waitForResponse((r) => r.url().includes('/assessment/1/answer') && r.request().method() === 'POST');
  await select.selectOption(next);
  expect((await saved).ok(), `saving the answer of control ${controlId}`).toBeTruthy();
  await expect(select).toHaveValue(next);
  return next;
}

test.describe('3 - assessment details', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('answer 3 controls, progress counter follows, answers survive a reload', async ({ page }) => {
    const errors = watchErrors(page);
    await openAssessment(page);
    await expandAll(page);

    const selects = page.locator('select.answer-select:not([disabled])');
    expect(await selects.count()).toBeGreaterThanOrEqual(3);
    const ids: string[] = [];
    for (let i = 0; i < 3; i++) ids.push((await selects.nth(i).getAttribute('data-control-id'))!);

    const chosen: Record<string, string> = {};
    for (const id of ids) chosen[id] = await chooseDifferentAnswer(page, id);

    // progress counter, percentage and bar are consistent with the selects
    const total = Number(await page.locator('#total-count').innerText());
    const answered = Number(await page.locator('#answered-count').innerText());
    const filled = await page.locator('select.answer-select').evaluateAll((els) => els.filter((e) => (e as HTMLSelectElement).value !== '').length);
    expect(answered).toBe(filled);
    expect(answered).toBeGreaterThanOrEqual(3);
    expect(total).toBeGreaterThanOrEqual(answered);
    await expect(page.locator('#completion-percentage')).toHaveText(`${Math.round((answered / total) * 100)}%`);

    await page.reload();
    await settle(page);
    await expandAll(page);
    for (const id of ids) {
      await expect(page.locator(`select.answer-select[data-control-id="${id}"]`)).toHaveValue(chosen[id]);
    }
    await expect(page.locator('#answered-count')).toHaveText(String(answered));
    errors.assert('assessment details');
  });

  test('comment autosave persists after reload', async ({ page }) => {
    await openAssessment(page);
    await expandAll(page);
    const textarea = page.locator('textarea.comment-textarea:not([disabled])').first();
    const controlId = (await textarea.getAttribute('data-control-id'))!;
    const comment = uniqueName('E2E comment');

    const saved = page.waitForResponse((r) => r.url().includes(`/control/${controlId}/comment`) && r.request().method() === 'PUT');
    await textarea.fill(comment);
    expect((await saved).ok()).toBeTruthy();
    await expect(textarea).toHaveClass(/is-saved/);
    await expect(textarea).not.toHaveClass(/is-error/);

    await page.reload();
    await settle(page);
    await expandAll(page);
    await expect(page.locator(`textarea.comment-textarea[data-control-id="${controlId}"]`)).toHaveValue(comment);
  });

  test('filters: unanswered toggle and sort select react', async ({ page }) => {
    await openAssessment(page);
    await expandAll(page);
    const rows = page.locator('tr[data-control-id]');
    const visible = () => rows.evaluateAll((trs) => trs.filter((t) => (t as HTMLElement).offsetParent !== null).length);
    const all = await visible();
    expect(all).toBeGreaterThanOrEqual(8);

    await page.locator('label.gx-ad-filter-switch').click();
    await expect(page.locator('#filter-unanswered-toggle')).toBeChecked();
    const unanswered = await visible();
    expect(unanswered).toBeLessThanOrEqual(all);
    await page.locator('label.gx-ad-filter-switch').click();
    await expect(page.locator('#filter-unanswered-toggle')).not.toBeChecked();
    expect(await visible()).toBe(all);

    await page.locator('#filter-sort-select').selectOption('reference');
    await expect(page.locator('#filter-sort-select')).toHaveValue('reference');
    await page.locator('#filter-sort-select').selectOption('name');
  });

  test('tabs: click and keyboard switch panels and keep aria state', async ({ page }) => {
    await openAssessment(page);
    const tabs = ['controls', 'details', 'results'];
    for (const name of tabs) {
      await page.locator(`#tab-${name}`).click();
      await expect(page.locator(`#tab-${name}`)).toHaveAttribute('aria-selected', 'true');
      await expect(page.locator(`#panel-${name}`)).toBeVisible();
      for (const other of tabs.filter((t) => t !== name)) {
        await expect(page.locator(`#tab-${other}`)).toHaveAttribute('aria-selected', 'false');
        await expect(page.locator(`#panel-${other}`)).toBeHidden();
      }
    }
    await page.locator('#tab-controls').click();
    await page.locator('#tab-controls').focus();
    await page.keyboard.press('ArrowRight');
    await expect(page.locator('#tab-details')).toHaveAttribute('aria-selected', 'true');
    await page.keyboard.press('ArrowLeft');
    await expect(page.locator('#tab-controls')).toHaveAttribute('aria-selected', 'true');
    await expect(page.locator('#panel-controls')).toBeVisible();
  });

  test('details: internal and external link with descriptions; a 300 character URL does not scroll horizontally at 320 px', async ({ page }) => {
    await page.setViewportSize({ width: 320, height: 800 });
    await openAssessment(page);
    await page.locator('#tab-details').click();
    const internal = page.locator('#assessment-internal-url-link');
    await expect(internal).toBeVisible();
    await expect(internal).toHaveAttribute('href', /^https?:\/\/[^/]+\/assessment\/1$/);
    await expect(internal).toHaveText(/^https?:\/\/[^/]+\/assessment\/1$/);
    await expect(page.locator('#assessment-internal-url-cell')).toContainText('login required');
    await expect(page.getByRole('button', { name: 'Copy internal link' })).toBeVisible();
    await expect(page.locator('#assessment-external-url-cell')).toContainText('without an account');
    await expect(page.getByRole('button', { name: 'Copy external link' })).toBeAttached();

    // very long URLs wrap instead of widening the table (WCAG reflow)
    const longUrl = 'https://external.example.com/assessment-direct/' + 'a1b2c3d4e5'.repeat(25);
    await page.evaluate((url) => {
      for (const id of ['assessment-internal-url-link', 'assessment-url-link']) {
        const link = document.getElementById(id)!;
        link.textContent = url;
        link.setAttribute('href', url);
      }
      document.getElementById('assessment-external-url-row')!.hidden = false;
    }, longUrl);
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    expect(overflow, 'horizontal overflow in px').toBeLessThanOrEqual(0);
  });

  test('dialogs: wizard, e-mail and import open and close via their buttons', async ({ page }) => {
    await openAssessment(page);

    const wizard = page.locator('dialog#wizard-dialog');
    await page.locator('#assessment-wizard-btn').click();
    await expect(wizard).toHaveJSProperty('open', true);
    await expect(wizard.locator('#wizard-answer-cards')).toBeAttached();
    await wizard.locator('header [data-gx-wizard="close"]').click();
    await expect(wizard).toHaveJSProperty('open', false);

    const email = page.locator('dialog#email-dialog');
    await page.locator('#send-email-btn').click();
    await expect(email).toHaveJSProperty('open', true);
    // CR-007 C7-11: renamed AI buttons (the request values stay "assessment" / "checking")
    await expect(email.locator('#email-gen-assessment-btn')).toHaveText('Interviewee assessment');
    await expect(email.locator('#email-gen-checking-btn')).toHaveText('Security review');
    await expect(email.locator('#email-gen-assessment-btn')).toHaveAttribute('data-gx-email-generate', 'assessment');
    await expect(email.locator('#email-gen-checking-btn')).toHaveAttribute('data-gx-email-generate', 'checking');
    await email.locator('.gx-iconbtn[data-gx-close]').first().click();
    await expect(email).toHaveJSProperty('open', false);

    const importDialog = page.locator('dialog#assessment-import-dialog');
    await page.locator('#assessment-import-btn').click();
    await expect(importDialog).toHaveJSProperty('open', true);
    await expect(importDialog.locator('#import-file-input')).toBeVisible();
    await importDialog.locator('.gx-modal__foot [data-gx-close]').click();
    await expect(importDialog).toHaveJSProperty('open', false);
  });

  test('closed/review assessment hides the wizard and import actions', async ({ page }) => {
    await open(page, '/assessment/2');
    await settle(page);
    await expect(page.locator('h1#assessment-title')).toContainText('Dev Seed');
    await expect(page.locator('#assessment-wizard-btn')).toHaveCount(0);
    await expect(page.locator('#assessment-import-btn')).toHaveCount(0);
  });
});
