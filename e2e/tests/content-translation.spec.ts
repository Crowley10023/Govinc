import { test, expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { spawn, ChildProcess } from 'child_process';
import * as path from 'path';
import { directUrlPath, expectNoHorizontalOverflow, login, open, untranslatedKeys, watchErrors } from './helpers';

/*
 * CR-008 point 5: content translation. Against the local mock AI server (e2e/support/mock-ai-server.js answers the batch
 * translation prompt and the comment prompt: every text becomes "[de] <text>").
 * Port of the mock: MOCK_AI_PORT (default 9101; use 9104 for a parallel instance); the spec starts the mock itself when nothing answers
 * there. The application has to reach it at MOCK_AI_URL (default http://127.0.0.1:<MOCK_AI_PORT>).
 * The spec works on the dev-seed catalog (id 1) and assessment 1, and deletes the languages it added.
 */
const MOCK_PORT = Number(process.env.MOCK_AI_PORT || 9101);
const MOCK = `http://127.0.0.1:${MOCK_PORT}`;
const MOCK_URL_FOR_APP = process.env.MOCK_AI_URL || MOCK;
const PROVIDER = 'E2E Translation OpenAI';
const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'];
const CATALOG = 1;
const PAGE = `/security-catalog/${CATALOG}/translations`;

let mockProcess: ChildProcess | undefined;

async function mockHealthy(): Promise<boolean> {
  try {
    return (await fetch(`${MOCK}/__mock/health`)).ok;
  } catch {
    return false;
  }
}

async function mockLog(): Promise<Array<{ kind: string; url: string; prompt?: string }>> {
  return (await fetch(`${MOCK}/__mock/log`)).json();
}

async function expectAccessible(page: Page, selector: string, what: string): Promise<void> {
  const results = await new AxeBuilder({ page }).include(selector).withTags(WCAG_TAGS).analyze();
  const serious = results.violations
    .filter((v) => v.impact === 'serious' || v.impact === 'critical')
    .map((v) => `${v.impact} ${v.id} (${v.nodes.length}x): ${v.nodes.slice(0, 2).map((n) => n.target.join(' ')).join('; ')}`);
  expect(serious, `axe violations in ${what}`).toEqual([]);
}

async function gxRequest(page: Page, url: string, method: string, body?: unknown): Promise<{ status: number; text: string }> {
  await page.waitForFunction(() => (window as any).GX && (window as any).GX.fetch);
  return page.evaluate(async ([u, m, b]) => {
    const init: any = { method: m };
    if (b) {
      init.headers = { 'Content-Type': 'application/json' };
      init.body = JSON.stringify(b);
    }
    const response = await (window as any).GX.fetch(u, init);
    return { status: response.status as number, text: await response.text() };
  }, [url, method, body ?? null] as [string, string, unknown]);
}

async function createAndActivateProvider(page: Page): Promise<void> {
  await open(page, '/config/openai?lang=en');
  if (!(await page.locator('#providersTable tbody tr').allInnerTexts()).join('\n').includes(PROVIDER)) {
    await page.locator('[data-gx-create-provider]').first().click();
    const dialog = page.locator('dialog#createProviderModal');
    await expect(dialog).toHaveJSProperty('open', true);
    await dialog.locator('#providerName').selectOption('openai');
    await dialog.locator('#providerDisplayName').fill(PROVIDER);
    await dialog.locator('#createOpenAIKey').fill('sk-e2e-mock');
    await dialog.locator('#createOpenAIModel').fill('mock-model');
    await dialog.locator('#createOpenAIUrl').fill(`${MOCK_URL_FOR_APP}/v1`);
    const created = page.waitForResponse((r) => r.url().endsWith('/config/openai/provider/create') && r.request().method() === 'POST');
    await dialog.locator('#createSubmitBtn').click();
    expect((await created).ok(), 'creating the provider').toBeTruthy();
    await page.goto('/config/openai?lang=en');
  }
  const id = await page.getByRole('button', { name: `Edit provider ${PROVIDER}`, exact: true }).getAttribute('data-provider-id');
  expect((await gxRequest(page, `/config/openai/provider/${id}/activate`, 'POST')).status, 'activating the provider').toBe(200);
}

async function deleteLanguage(page: Page, language: string): Promise<void> {
  await open(page, `/security-catalog/${CATALOG}/translations?lang=en`);
  await gxRequest(page, `${PAGE}/languages/${language}`, 'DELETE');
}

test.describe('Content translation (CR-008 point 5)', () => {
  test.beforeAll(async () => {
    if (!(await mockHealthy())) {
      mockProcess = spawn(process.execPath, [path.join(__dirname, '..', 'support', 'mock-ai-server.js')], {
        env: { ...process.env, MOCK_AI_PORT: String(MOCK_PORT) },
        stdio: 'ignore',
      });
      for (let i = 0; i < 100 && !(await mockHealthy()); i++) await new Promise((resolve) => setTimeout(resolve, 100));
    }
    expect(await mockHealthy(), `mock AI server on ${MOCK}`).toBeTruthy();
    await fetch(`${MOCK}/__mock/reset`, { method: 'POST' });
  });

  test.afterAll(async () => {
    mockProcess?.kill();
  });

  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('catalog Translations page: source language, add language with estimate, progress, coverage, edit, regenerate, review, glossary, delete', async ({ page }) => {
    const errors = watchErrors(page);
    await createAndActivateProvider(page);
    await deleteLanguage(page, 'de');

    // the catalog list links to the page, the editor offers the source language
    await open(page, '/security-catalog/list?lang=en');
    await expect(page.locator(`a[href="${PAGE}"]`).first()).toBeVisible();
    await open(page, `/security-catalog/edit?id=${CATALOG}&lang=en`);
    await expect(page.locator('#sourceLanguage')).toBeVisible();

    await open(page, `${PAGE}?lang=en`);
    await expect(page.getByRole('heading', { level: 1, name: 'Translations' })).toBeVisible();
    await expect(page.locator('.gx-alert--info').first()).toContainText('catalog content only');

    // source language: detect (the mock recognises English), confirm with Save
    await page.locator('#trDetect').click();
    await expect(page.locator('#trSourceStatus')).toContainText('Detected: English');
    await expect(page.locator('#trSourceSelect')).toHaveValue('en');
    await page.locator('#trSourceSave').click();
    await expect(page.locator('#trSourceStatus')).toContainText('Source language saved');

    // add language: the dialog shows the privacy note and an estimate before anything is sent
    const before = (await mockLog()).filter((e) => e.kind === 'translate-batch').length;
    await page.locator('#trAddLanguage').click();
    const dialog = page.locator('dialog#trAddDialog');
    await expect(dialog).toHaveJSProperty('open', true);
    await dialog.locator('#trAddSelect').selectOption('de');
    await expect(dialog.locator('#trAddPrivacy')).toContainText('Answers, comments and personal data');
    await expect(dialog.locator('#trAddEstimate')).toContainText('characters will be sent to the AI provider');
    expect((await mockLog()).filter((e) => e.kind === 'translate-batch').length, 'the estimate sends nothing').toBe(before);
    await expectAccessible(page, 'dialog#trAddDialog', 'the "Add language" dialog');
    await page.locator('#trAddStart').click();
    await expect(dialog).toHaveJSProperty('open', false);

    // progress (aria-live) and the coverage row of the new language
    await expect(page.locator('#trJobText')).toContainText(/Deutsch/);
    const row = page.locator('#trCoverageBody tr', { hasText: 'Deutsch' });
    await expect(row.locator('.gx-progress__value')).toHaveText('100%', { timeout: 30_000 });
    expect((await mockLog()).filter((e) => e.kind === 'translate-batch').length).toBeGreaterThan(before);
    const prompts = (await mockLog()).filter((e) => e.kind === 'translate-batch').map((e) => e.prompt || '').join('\n');
    expect(prompts, 'no comment text reaches a generation job').not.toContain('supplier reviews');

    // texts of the language: edit one by hand, regenerate another, confirm a third
    await row.getByRole('button', { name: /^Open texts: / }).click();
    await expect(page.locator('#trTextsBody tr').first()).toContainText('[de]');
    await expectAccessible(page, '#trTexts', 'the texts table');
    const first = page.locator('#trTextsBody tr').first();
    await first.getByRole('button', { name: /^Edit: / }).click();
    const edit = page.locator('dialog#trEditDialog');
    await expect(edit).toHaveJSProperty('open', true);
    await edit.locator('#trEditText').fill('Von Hand bearbeitet');
    await edit.locator('#trEditSave').click();
    await expect(page.locator('#trTextsBody tr').first()).toContainText('Von Hand bearbeitet');
    await expect(page.locator('#trTextsBody tr').first()).toContainText('Edited by hand');
    await expect(page.locator('#trTextsBody tr').first().getByRole('button', { name: /^Regenerate: / })).toHaveCount(0);
    await expect(page.locator('#trCoverageBody tr', { hasText: 'Deutsch' }).locator('td').nth(4)).toHaveText('1');

    const second = page.locator('#trTextsBody tr').nth(1);
    await second.getByRole('button', { name: /^Mark as reviewed: / }).click();
    await expect(page.locator('#trTextsBody tr').nth(1)).toContainText('Reviewed');

    await page.locator('#trFilterStatus').selectOption('MANUAL');
    await expect(page.locator('#trTextsBody tr')).toHaveCount(1);
    await page.locator('#trFilterStatus').selectOption('ALL');

    // regenerate all keeps the manual and the reviewed text (confirmation with estimate)
    await page.locator('#trCoverageBody tr', { hasText: 'Deutsch' }).getByRole('button', { name: /^Regenerate all: / }).click();
    const confirm = page.locator('dialog.gx-modal[aria-labelledby="gxConfirmTitle"]');
    await expect(confirm).toContainText('Texts edited by hand or confirmed as reviewed stay as they are');
    await confirm.getByRole('button', { name: 'Regenerate' }).click();
    await expect(page.locator('#trJobText')).toContainText(/finished/, { timeout: 30_000 });
    await page.locator('#trFilterStatus').selectOption('MANUAL');
    await expect(page.locator('#trTextsBody tr').first()).toContainText('Von Hand bearbeitet');
    await page.locator('#trFilterStatus').selectOption('ALL');

    // glossary
    await page.locator('#trGlossary').fill('de: Security control = Sicherheitsmaßnahme\nISMS');
    await page.locator('#trGlossarySave').click();
    await expect(page.locator('.gx-toast').last()).toContainText('Glossary saved');

    await expectAccessible(page, 'main', 'the Translations page');
    await page.setViewportSize({ width: 320, height: 800 });
    await expectNoHorizontalOverflow(page, 'the Translations page at 320 px');
    await page.setViewportSize({ width: 1440, height: 900 });
    errors.assert('the Translations page');
  });

  test('direct view in German: translated texts, lang attribute, "Machine translated" badge, Show original; English again after switching', async ({ page }) => {
    const errors = watchErrors(page);
    await createAndActivateProvider(page);
    await open(page, `${PAGE}?lang=en`);
    const overview = JSON.parse((await gxRequest(page, `${PAGE}/overview`, 'GET')).text);
    if (!overview.sourceLanguage) await gxRequest(page, `${PAGE}/source-language`, 'PUT', { language: 'en' });
    if (!overview.coverage.some((c: any) => c.language === 'de')) {
      const started = await gxRequest(page, `${PAGE}/jobs`, 'POST', { language: 'de', mode: 'ADD' });
      expect(started.status).toBe(202);
      await expect.poll(async () => JSON.parse((await gxRequest(page, `${PAGE}/overview`, 'GET')).text).coverage.find((c: any) => c.language === 'de')?.percent, { timeout: 30_000 }).toBe(100);
    }

    const direct = await directUrlPath(page);
    await open(page, `${direct}?lang=de`);
    await expect(page.locator('#directTranslation')).toBeVisible();
    await expect(page.locator('#directTranslation')).toContainText('Maschinell übersetzt');
    // the domains are collapsed: expand them
    await page.evaluate(() => document.querySelectorAll('#controls-container details').forEach((d) => ((d as HTMLDetailsElement).open = true)));
    const name = page.locator('.gx-direct-ctrl__name .gx-table__primary[data-gx-original]').first();
    await expect(name).toBeVisible();
    await expect(name).toHaveAttribute('lang', 'de');
    await expect(name).toContainText('[de]');
    const original = (await name.getAttribute('data-gx-original'))!;
    await expect(page.locator('.gx-tr-badge').first()).toBeVisible();
    // the answer options are translated and are still selected by their stored text
    await expect(page.locator('select[data-gx-answer] option[data-gx-original]').first()).toContainText('[de]');
    await expect(page.locator('#catalog-headline-el')).toBeVisible();
    await expectAccessible(page, 'main', 'the direct view in German');

    const toggle = page.locator('#directTranslationToggle');
    await expect(toggle).toHaveAttribute('aria-pressed', 'false');
    await toggle.click();
    await expect(toggle).toHaveAttribute('aria-pressed', 'true');
    await expect(name).toHaveText(original);
    await expect(name).toHaveAttribute('lang', 'en');
    await expect(page.locator('.gx-tr-badge').first()).toBeHidden();
    await toggle.click();
    await expect(name).toContainText('[de]');

    // the language switcher selects the content language as well
    await page.locator('nav.gx-langpicker a[data-gx-lang="en"]').click();
    await expect(page.locator('html')).toHaveAttribute('lang', 'en');
    await expect(page.locator('#directTranslation')).toBeHidden();
    await expect(page.locator('.gx-direct-ctrl__name .gx-table__primary').first()).not.toContainText('[de]');
    // French is neither enabled nor added: original texts, no notice
    await open(page, `${direct}?lang=fr`);
    await expect(page.locator('#directTranslation')).toBeHidden();
    await expect(page.locator('.gx-direct-ctrl__name .gx-table__primary').first()).not.toContainText('[de]');
    errors.assert('the direct view');
  });

  test('a comment is translated on demand only: Translate under the comment, original unchanged, not visible in the direct view', async ({ page }) => {
    const errors = watchErrors(page);
    await createAndActivateProvider(page);
    // a new text per run: a translation of an earlier run is cached (by the hash of the comment) and would not reach the AI again
    const comment = `The supplier reviews access rights every year (${Date.now()}).`;
    await open(page, '/assessment/1?lang=en');
    await expect(page.locator('#total-count')).not.toHaveText('0');
    // write the comment on the first control (autosaved); the domains are collapsed, open them first
    await page.evaluate(() => document.querySelectorAll('details.gx-domain').forEach((d) => ((d as HTMLDetailsElement).open = true)));
    const textarea = page.locator('textarea.comment-textarea:not([disabled])').first();
    await textarea.scrollIntoViewIfNeeded();
    await textarea.fill(comment);
    await textarea.blur();
    await page.waitForTimeout(2000);

    await open(page, '/assessment/1?lang=de');
    const translateButton = page.locator('[data-gx-translate-comment]').first();
    await expect(translateButton).toBeAttached();
    await expect(translateButton.locator('xpath=following-sibling::span[contains(@class,"gx-hint")]')).toContainText('nur dann an den KI-Anbieter');
    const commentsBefore = (await mockLog()).filter((e) => e.kind === 'translate-comment').length;
    expect((await mockLog()).filter((e) => (e.prompt || '').includes(comment)).length, 'opening the page sends no comment').toBe(0);

    // the control that has the comment: open its domain and press Translate
    const holder = page.locator('[data-gx-comment-translate]').first();
    await holder.scrollIntoViewIfNeeded().catch(() => undefined);
    await page.evaluate(() => document.querySelectorAll('details.gx-domain').forEach((d) => ((d as HTMLDetailsElement).open = true)));
    await holder.locator('[data-gx-translate-comment]').click();
    const result = holder.locator('[data-gx-translation-result]');
    await expect(result).toBeVisible();
    await expect(result).toContainText(`[de] ${comment}`);
    await expect(result.locator('[data-gx-translation-badge]')).toContainText('Maschinell übersetzt');
    await expect(result.locator('[data-gx-translation-text]')).toHaveAttribute('lang', 'de');
    await expect.poll(async () => (await mockLog()).filter((e) => e.kind === 'translate-comment').length).toBe(commentsBefore + 1);

    // clicking again is answered from the stored translation: nothing is sent
    await holder.locator('[data-gx-translate-comment]').click();
    await expect(result).toBeVisible();
    await page.waitForTimeout(500);
    expect((await mockLog()).filter((e) => e.kind === 'translate-comment').length).toBe(commentsBefore + 1);
    await expectAccessible(page, '.gx-ctrl__translate', 'the translated comment');

    // the original comment is unchanged and the direct view neither contains nor shows the translation
    await open(page, '/assessment/1?lang=en');
    await expect(page.locator('textarea.comment-textarea').first()).toHaveValue(comment);
    const direct = await directUrlPath(page);
    const data = await page.request.get(`${direct.replace('/assessment-direct/', '/assessment-direct/')}/alldata?lang=de`);
    expect(await data.text()).not.toContain(`[de] ${comment}`);
    errors.assert('the comment translation');
  });

  test('assessment details in German: translated control texts with lang, Show original, answers still saved by their stored text', async ({ page }) => {
    const errors = watchErrors(page);
    await createAndActivateProvider(page);
    await open(page, `${PAGE}?lang=en`);
    if (!JSON.parse((await gxRequest(page, `${PAGE}/overview`, 'GET')).text).sourceLanguage) await gxRequest(page, `${PAGE}/source-language`, 'PUT', { language: 'en' });
    if (!JSON.parse((await gxRequest(page, `${PAGE}/overview`, 'GET')).text).coverage.some((c: any) => c.language === 'de')) {
      expect((await gxRequest(page, `${PAGE}/jobs`, 'POST', { language: 'de', mode: 'ADD' })).status).toBe(202);
      await expect.poll(async () => JSON.parse((await gxRequest(page, `${PAGE}/overview`, 'GET')).text).coverage.find((c: any) => c.language === 'de')?.percent, { timeout: 30_000 }).toBe(100);
    }

    await open(page, '/assessment/1?lang=de');
    await expect(page.locator('[data-gx-tr-banner]')).toContainText('Maschinell übersetzt');
    await page.evaluate(() => document.querySelectorAll('details.gx-domain').forEach((d) => ((d as HTMLDetailsElement).open = true)));
    const name = page.locator('.gx-ctrl__name[data-gx-original]').first();
    await expect(name).toContainText('[de]');
    await expect(name).toHaveAttribute('lang', 'de');
    const original = (await name.getAttribute('data-gx-original'))!;
    await expectAccessible(page, 'main', 'the assessment details in German');

    // answers are still chosen and stored by the maturity answer, and the row keeps the stored answer text for filters and charts
    const select = page.locator('select.answer-select:not([disabled])').first();
    await expect(select.locator('option[data-gx-original]').first()).toContainText('[de]');
    const option = select.locator('option[data-gx-original]').nth(1);
    const storedText = (await option.getAttribute('data-gx-original'))!;
    const saved = page.waitForResponse((r) => /\/assessment\/1\/answer$/.test(r.url()) && r.request().method() === 'POST');
    await select.selectOption({ index: 2 });
    expect((await saved).ok(), 'saving the answer').toBeTruthy();
    await expect(select.locator('xpath=ancestor::tr')).toHaveAttribute('data-selected-answer', storedText);

    const toggle = page.locator('[data-gx-tr-toggle]');
    await toggle.click();
    await expect(name).toHaveText(original);
    await expect(toggle).toHaveAttribute('aria-pressed', 'true');
    await toggle.click();
    await expect(name).toContainText('[de]');
    // English: no notice, no translated texts
    await open(page, '/assessment/1?lang=en');
    await expect(page.locator('[data-gx-tr-banner]')).toHaveCount(0);
    await page.evaluate(() => document.querySelectorAll('details.gx-domain').forEach((d) => ((d as HTMLDetailsElement).open = true)));
    await expect(page.locator('.gx-ctrl__name').first()).not.toContainText('[de]');
    errors.assert('the assessment details');
  });

  test('general configuration: enabled content languages, saved and applied in the background', async ({ page }) => {
    const errors = watchErrors(page);
    await createAndActivateProvider(page);
    await open(page, `${PAGE}?lang=en`);
    if (!JSON.parse((await gxRequest(page, `${PAGE}/overview`, 'GET')).text).sourceLanguage) await gxRequest(page, `${PAGE}/source-language`, 'PUT', { language: 'en' });
    await open(page, '/config/general?lang=en');
    await expect(page.getByRole('heading', { name: 'Content languages' })).toBeVisible();
    const fr = page.locator('input[data-content-language][value="fr"]');
    await expect(fr).not.toBeChecked();
    await expectAccessible(page, 'section[aria-labelledby="contentLanguageTitle"]', 'the content languages card');
    await fr.check();
    await page.locator('#saveGeneralConfigBtn').click();
    await expect(page.locator('.gx-toast').last()).toContainText('Configuration saved');
    await page.reload();
    await expect(page.locator('input[data-content-language][value="fr"]')).toBeChecked();

    // the existing content of the catalog is translated in the background
    await open(page, `${PAGE}?lang=en`);
    await expect.poll(async () => JSON.parse((await gxRequest(page, `${PAGE}/overview`, 'GET')).text).coverage.find((c: any) => c.language === 'fr')?.percent, { timeout: 40_000 }).toBe(100);
    await expect(page.locator('#trCoverageBody tr', { hasText: 'Français' }).locator('.gx-badge')).toContainText('Enabled for all catalogs');

    // clean up: disable the language and delete the translations of this run
    await open(page, '/config/general?lang=en');
    await page.locator('input[data-content-language][value="fr"]').uncheck();
    await page.locator('#saveGeneralConfigBtn').click();
    await expect(page.locator('.gx-toast').last()).toContainText('Configuration saved');
    await deleteLanguage(page, 'fr');
    await deleteLanguage(page, 'de');
    errors.assert('the general configuration');
  });

  test('the Translations page has no untranslated keys in any language', async ({ page }) => {
    for (const lang of ['de', 'fr', 'es', 'cs']) {
      await open(page, `${PAGE}?lang=${lang}`);
      await expect(page.locator('html')).toHaveAttribute('lang', lang);
      await expect(page.locator('#trCoverage')).toBeAttached();
      expect(await untranslatedKeys(page), `untranslated keys (${lang})`).toEqual([]);
    }
  });
});
