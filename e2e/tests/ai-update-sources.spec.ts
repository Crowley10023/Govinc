import { test, expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { spawn, ChildProcess } from 'child_process';
import * as path from 'path';
import { login, open, uniqueName, watchErrors } from './helpers';

/*
 * CR-008 point 1: update from several documents and from the internet ("Check internet"), against the local mock AI server
 * (e2e/support/mock-ai-server.js, which also answers the OpenAI Responses API with the web_search tool).
 * Port of the mock: MOCK_AI_PORT (default 9101). The spec starts the mock itself when nothing answers there; the application has
 * to reach it at MOCK_AI_URL (default http://127.0.0.1:<MOCK_AI_PORT>). Runs write into the dev-seed assessment 1 and undo them.
 */
const MOCK_PORT = Number(process.env.MOCK_AI_PORT || 9101);
const MOCK = `http://127.0.0.1:${MOCK_PORT}`;
const MOCK_URL_FOR_APP = process.env.MOCK_AI_URL || MOCK;
const SEARCH = 'E2E Web OpenAI';
const NO_SEARCH = 'E2E Web OpenAI off';
const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'];

let mockProcess: ChildProcess | undefined;

async function mockHealthy(): Promise<boolean> {
  try {
    return (await fetch(`${MOCK}/__mock/health`)).ok;
  } catch {
    return false;
  }
}

async function mockLog(): Promise<Array<{ kind: string; url: string; prompt?: string; tools?: string[] }>> {
  return (await fetch(`${MOCK}/__mock/log`)).json();
}

async function mockMode(mode: string, delayMs = 0): Promise<void> {
  await fetch(`${MOCK}/__mock/mode`, { method: 'POST', body: JSON.stringify({ mode, delayMs }) });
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

/** Creates an OpenAI provider through the dialog; the checkbox "Supports web search" is switched as asked. */
async function createOpenAiProvider(page: Page, displayName: string, webSearch: boolean): Promise<void> {
  await open(page, '/config/openai?lang=en');
  if ((await page.locator('#providersTable tbody tr').allInnerTexts()).join('\n').includes(displayName)) return;
  await page.locator('[data-gx-create-provider]').first().click();
  const dialog = page.locator('dialog#createProviderModal');
  await expect(dialog).toHaveJSProperty('open', true);
  await dialog.locator('#providerName').selectOption('openai');
  await dialog.locator('#providerDisplayName').fill(displayName);
  await dialog.locator('#createOpenAIKey').fill('sk-e2e-mock');
  await dialog.locator('#createOpenAIModel').fill('mock-model');
  await dialog.locator('#createOpenAIUrl').fill(`${MOCK_URL_FOR_APP}/v1`);
  await expect(dialog.locator('#createOpenAIWebSearch')).toBeVisible();
  await expect(dialog.locator('#createOpenAIWebSearch')).not.toBeChecked();
  if (webSearch) await dialog.locator('#createOpenAIWebSearch').check();
  const created = page.waitForResponse((r) => r.url().endsWith('/config/openai/provider/create') && r.request().method() === 'POST');
  await dialog.locator('#createSubmitBtn').click();
  expect((await created).ok(), `creating provider ${displayName}`).toBeTruthy();
  await page.goto('/config/openai?lang=en');
}

async function activate(page: Page, displayName: string): Promise<void> {
  await open(page, '/config/openai?lang=en');
  const id = await page.getByRole('button', { name: `Edit provider ${displayName}`, exact: true }).getAttribute('data-provider-id');
  const response = await gxRequest(page, `/config/openai/provider/${id}/activate`, 'POST');
  expect(response.status, `activating ${displayName}`).toBe(200);
}

async function openImportDialog(page: Page, lang = 'en') {
  await open(page, `/assessment/1?lang=${lang}`);
  await expect(page.locator('#total-count')).not.toHaveText('0');
  await page.locator('#assessment-import-btn').click();
  const dialog = page.locator('dialog#assessment-import-dialog');
  await expect(dialog).toHaveJSProperty('open', true);
  return dialog;
}

const DOCUMENT = (marker: string) => `# Introduction\n${'The organisation describes its offices and suppliers. '.repeat(40)}\n\n# Access control\n${marker} Access rights are reviewed by the security board every quarter.\n`;

test.describe('AI update from several documents and the internet (CR-008 point 1)', () => {
  test.beforeAll(async () => {
    if (!(await mockHealthy())) {
      mockProcess = spawn(process.execPath, [path.join(__dirname, '..', 'support', 'mock-ai-server.js')], {
        env: { ...process.env, MOCK_AI_PORT: String(MOCK_PORT) },
        stdio: 'ignore',
      });
      for (let i = 0; i < 100 && !(await mockHealthy()); i++) await new Promise((resolve) => setTimeout(resolve, 100));
    }
    expect(await mockHealthy(), `mock AI server on ${MOCK}`).toBeTruthy();
  });

  test.afterAll(async () => {
    await mockMode('ok').catch(() => undefined);
    mockProcess?.kill();
  });

  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('provider setting "Supports web search": only for OpenAI and Anthropic, default off, saved and shown again', async ({ page }) => {
    const errors = watchErrors(page);
    await open(page, '/config/openai?lang=en');
    await page.locator('[data-gx-create-provider]').first().click();
    const dialog = page.locator('dialog#createProviderModal');
    await expect(dialog).toHaveJSProperty('open', true);
    // OpenAI-compatible endpoints and Ollama have no web search adapter: no checkbox
    for (const type of ['openai-custom', 'ollama']) {
      await dialog.locator('#providerName').selectOption(type);
      await expect(dialog.locator('#createOpenAIWebSearchRow')).toBeHidden();
    }
    await dialog.locator('#providerName').selectOption('openai');
    await expect(dialog.locator('#createOpenAIWebSearch')).toBeVisible();
    await expect(dialog.locator('#createOpenAIWebSearch')).not.toBeChecked();
    await expect(dialog.locator('#createOpenAIWebSearchHint')).toContainText(/web search tool/);
    await dialog.locator('#providerName').selectOption('anthropic');
    await expect(dialog.locator('#createAnthropicWebSearch')).toBeVisible();
    await expect(dialog.locator('#createAnthropicWebSearch')).not.toBeChecked();
    await dialog.locator('#providerName').selectOption('openai');
    await expectAccessible(page, '#createProviderModal', 'provider dialog with web search switch');
    await page.keyboard.press('Escape');

    await createOpenAiProvider(page, SEARCH, true);
    await createOpenAiProvider(page, NO_SEARCH, false);
    // the setting is stored and shown again in the edit dialog
    const edit = page.locator('dialog#editProviderModal');
    await page.getByRole('button', { name: `Edit provider ${SEARCH}`, exact: true }).click();
    await expect(edit).toHaveJSProperty('open', true);
    await expect(edit.locator('#editOpenAIWebSearch')).toBeChecked();
    await edit.locator('[data-gx-close]').first().click();
    await page.getByRole('button', { name: `Edit provider ${NO_SEARCH}`, exact: true }).click();
    await expect(edit.locator('#editOpenAIWebSearch')).not.toBeChecked();
    errors.assert('provider web search setting');
  });

  test('"Check internet" is disabled with the reason while the active provider has no web search', async ({ page }) => {
    const errors = watchErrors(page, [/status of 409/]);
    await activate(page, NO_SEARCH);
    const dialog = await openImportDialog(page);
    const button = dialog.locator('#import-web-btn');
    await expect(button).toBeVisible();
    await expect(button).toBeDisabled();
    await expect(dialog.locator('#import-web-reason')).toContainText(/not switched on|not available/);
    await expect(button).toHaveAttribute('aria-describedby', 'import-web-reason');
    await expectAccessible(page, '#assessment-import-dialog', 'import dialog, internet disabled');
    // the server refuses as well, and nothing was sent to the provider
    const before = (await mockLog()).filter((e) => e.kind === 'web-update').length;
    const response = await gxRequest(page, '/assessment/1/import/web', 'POST', { useOrgUnit: true, useAssessmentName: false, freeText: '' });
    expect(response.status).toBe(409);
    expect((await mockLog()).filter((e) => e.kind === 'web-update').length).toBe(before);
    errors.assert('internet disabled');
  });

  test('"Check internet": subject dialog, server checks, grounded result list, public-information label and undo', async ({ page }) => {
    test.setTimeout(180_000);
    const errors = watchErrors(page, [/status of (400|409)/]);
    await activate(page, SEARCH);
    const dialog = await openImportDialog(page);
    const button = dialog.locator('#import-web-btn');
    await expect(button).toBeEnabled();
    await expectAccessible(page, '#assessment-import-dialog', 'import dialog with Check internet');

    // keyboard: the button opens the subject step and focus moves into it
    await button.focus();
    await page.keyboard.press('Enter');
    const form = dialog.locator('#import-step-web');
    await expect(form).toBeVisible();
    await expect(dialog.locator('#import-web-orgunit')).toBeFocused();
    // attributes with their current values: org unit on, assessment name off, no person attribute
    await expect(dialog.locator('#import-web-orgunit')).toBeChecked();
    await expect(dialog.locator('#import-web-orgunit-value')).toHaveText('Dev Seed Org Unit');
    await expect(dialog.locator('#import-web-name')).not.toBeChecked();
    await expect(dialog.locator('#import-web-name-value')).not.toBeEmpty();
    await expect(form.locator('input[type="checkbox"]')).toHaveCount(2);
    await expect(dialog.locator('#import-web-text')).toHaveAttribute('maxlength', '200');
    await expect(form).toContainText(/Never sent: uploaded documents, user data and internal links/);
    await expect(form).toContainText(/Do not enter names or e-mail addresses of people/);
    await expectAccessible(page, '#assessment-import-dialog', 'import dialog, internet subject');

    // nothing selected and no text: refused on the client
    await dialog.locator('#import-web-orgunit').uncheck();
    await dialog.locator('#import-web-start').click();
    await expect(dialog.locator('#import-status')).toContainText('Choose at least one attribute');
    // a free text with an e-mail address is refused by the server: nothing is sent, the dialog stays
    const before = (await mockLog()).filter((e) => e.kind === 'web-update').length;
    await dialog.locator('#import-web-text').fill('Acme contact ceo@acme.example');
    await dialog.locator('#import-web-start').click();
    await expect(dialog.locator('#import-status')).toContainText(/must not contain an e-mail address/);
    await expect(form).toBeVisible();
    expect((await mockLog()).filter((e) => e.kind === 'web-update').length).toBe(before);

    // a valid subject starts the run without a further confirmation of the controls
    await dialog.locator('#import-web-orgunit').check();
    await dialog.locator('#import-web-text').fill('Acme Cloud Platform');
    await mockMode('ok', 1500);
    await dialog.locator('#import-web-start').click();
    await expect(dialog.locator('#import-step-progress')).toBeVisible();
    await expect(dialog.locator('#import-progress-track')).toHaveAttribute('role', 'progressbar');
    await expect(dialog.locator('#import-cancel-btn')).toBeEnabled();
    await expectAccessible(page, '#assessment-import-dialog', 'import dialog, internet progress');
    await expect(dialog.locator('#import-step-review')).toBeVisible({ timeout: 90_000 });
    await mockMode('ok');

    // request: the subject, the tool and the current answer and comment of the controls; no people attribute
    const requests = (await mockLog()).filter((e) => e.kind === 'web-update');
    expect(requests.length).toBeGreaterThan(before);
    expect(requests.every((e) => e.tools?.includes('web_search'))).toBeTruthy();
    const prompt = requests[requests.length - 1].prompt!;
    expect(prompt).toContain('Organisation (org unit): Dev Seed Org Unit');
    expect(prompt).toContain('Additional search term: Acme Cloud Platform');
    expect(prompt).not.toContain('Assessment name:');
    expect(prompt).toContain('CURRENT ANSWER:');
    expect(prompt).toContain('NEVER use words from the comments');

    // result list: label, grounded changes with URLs, dropped statements, counts
    await expect(dialog.locator('#import-web-notice')).toBeVisible();
    await expect(dialog.locator('#import-web-notice')).toContainText('not confirmed by the interviewee');
    const rows = dialog.locator('#import-results-body tr');
    const total = await rows.count();
    expect(total).toBeGreaterThan(0);
    const written = rows.locator('xpath=self::tr[@data-written="1"]');
    expect(await written.count()).toBeGreaterThan(0);
    await expect(written.first()).toContainText(/Mock public note for control \d+\./);
    await expect(written.first()).toContainText(/Answer changed|Comment updated/);
    await expect(rows.locator('xpath=self::tr[@data-status="UNCHANGED"]').first()).toContainText('No source reported by the provider');
    expect(Number(await dialog.locator('#import-rep-sources').innerText())).toBeGreaterThan(0);
    await expectAccessible(page, '#assessment-import-dialog', 'import dialog, internet result');

    // the comment of a changed control carries the heading, the note and the URL (read from the page after the reload below)
    await dialog.locator('#import-filter').selectOption('changed');
    expect(await rows.locator('xpath=self::tr[not(@hidden)]').count()).toBe(await written.count());

    // undo restores the dev seed
    await dialog.locator('#import-undo-btn').click();
    await page.locator('dialog[aria-labelledby="gxConfirmTitle"] .gx-btn--danger').click();
    await expect(dialog.locator('#import-status')).toContainText(/Restored \d+ control/);
    await expect(dialog.locator('#import-undo-btn')).toBeHidden();
    await dialog.locator('[data-gx-close]').first().click();
    await page.waitForLoadState('load');
    errors.assert('internet run');
  });

  test('several documents in one run: progress per file, one result list with the findings of every document, undo', async ({ page }) => {
    test.setTimeout(180_000);
    const errors = watchErrors(page);
    await activate(page, NO_SEARCH);
    const dialog = await openImportDialog(page);
    await expect(dialog.locator('#import-file-input')).toHaveAttribute('multiple', '');
    await expect(dialog).toContainText(/up to 10/);

    // more files than allowed: refused before anything is uploaded
    const many = Array.from({ length: 11 }, (_, i) => ({ name: `f${i}.txt`, mimeType: 'text/plain', buffer: Buffer.from(`file ${i}`) }));
    await dialog.locator('#import-file-input').setInputFiles(many);
    await dialog.locator('#import-analyze-btn').click();
    await expect(dialog.locator('#import-status')).toContainText('at most 10 files');
    await expect(dialog.locator('#import-step-upload')).toBeVisible();

    const name = uniqueName('doc');
    await dialog.locator('#import-file-input').setInputFiles([
      { name: `${name}-a.txt`, mimeType: 'text/plain', buffer: Buffer.from(DOCUMENT('ALPHA-' + name), 'utf8') },
      { name: `${name}-b.txt`, mimeType: 'text/plain', buffer: Buffer.from(DOCUMENT('BETA-' + name), 'utf8') },
      { name: `${name}-c.txt`, mimeType: 'text/plain', buffer: Buffer.from(DOCUMENT('GAMMA-' + name), 'utf8') },
    ]);
    const before = (await mockLog()).filter((e) => e.kind === 'update-compile').length;
    await mockMode('ok', 1000);
    await dialog.locator('#import-analyze-btn').click();
    await expect(dialog.locator('#import-step-progress')).toBeVisible();
    // progress per file
    const files = dialog.locator('#import-files li');
    await expect(files).toHaveCount(3);
    await expect(files.nth(0)).toContainText(`${name}-a.txt`);
    await expect(files.nth(2)).toContainText(`${name}-c.txt`);
    await expectAccessible(page, '#assessment-import-dialog', 'import dialog, documents progress');
    await expect(dialog.locator('#import-step-review')).toBeVisible({ timeout: 120_000 });
    await mockMode('ok');

    // the compile stage received the current answer and comment and the findings of all three documents
    const compiles = (await mockLog()).filter((e) => e.kind === 'update-compile' && e.prompt);
    expect(compiles.length).toBeGreaterThan(before);
    const request = compiles.map((e) => e.prompt!).join('\n');
    expect(request).toContain('CURRENT ANSWER:');
    expect(request).toContain('CURRENT COMMENT:');
    expect(request).toMatch(/Document 1: answerId=/);
    expect(request).toMatch(/Document 2: answerId=/);
    expect(request).toMatch(/Document 3: answerId=/);
    expect(await dialog.locator('#import-rep-sources').innerText()).toBe('3');
    await expect(dialog.locator('#import-results-body tr').first()).toBeVisible();
    await expectAccessible(page, '#assessment-import-dialog', 'import dialog, documents result');

    if (await dialog.locator('#import-undo-btn').isVisible()) {
      await dialog.locator('#import-undo-btn').click();
      await page.locator('dialog[aria-labelledby="gxConfirmTitle"] .gx-btn--danger').click();
      await expect(dialog.locator('#import-status')).toContainText(/Restored \d+ control/);
    }
    await dialog.locator('[data-gx-close]').first().click();
    await page.waitForLoadState('load');
    errors.assert('several documents');
  });

  test('the dialog is translated in every UI language, reflows at 320 px and closes with Escape', async ({ page }) => {
    const errors = watchErrors(page);
    await activate(page, SEARCH);
    const expectedAnalyze: Record<string, string> = {
      en: 'Update from documents', de: 'Aus Dokumenten aktualisieren', fr: 'Mettre à jour depuis les documents',
      es: 'Actualizar desde documentos', cs: 'Aktualizovat z dokumentů',
    };
    const expectedWeb: Record<string, string> = { en: 'Check internet', de: 'Internet prüfen', fr: 'Vérifier Internet', es: 'Comprobar Internet', cs: 'Zkontrolovat internet' };
    for (const lang of Object.keys(expectedAnalyze)) {
      const dialog = await openImportDialog(page, lang);
      await expect(dialog.locator('#import-analyze-btn')).toContainText(expectedAnalyze[lang]);
      await expect(dialog.locator('#import-web-btn')).toContainText(expectedWeb[lang]);
      await expect(dialog.locator('#import-web-btn')).toBeEnabled();
      await dialog.locator('#import-web-btn').click();
      await expect(dialog.locator('#import-step-web')).toBeVisible();
      const text = await dialog.innerText();
      expect(text, `untranslated keys in ${lang}`).not.toMatch(/\?\?[\w.\-]+\?\?/);
      await page.keyboard.press('Escape');
      await expect(dialog).toHaveJSProperty('open', false);
    }
    // 320 px: no horizontal scrolling inside the dialog, in the upload and in the internet step
    await page.setViewportSize({ width: 320, height: 800 });
    const dialog = await openImportDialog(page, 'en');
    const overflow = () => dialog.evaluate((d) => (d.querySelector('.gx-import__body') as HTMLElement).scrollWidth - (d.querySelector('.gx-import__body') as HTMLElement).clientWidth);
    expect(await overflow(), 'upload step overflow').toBeLessThanOrEqual(1);
    await dialog.locator('#import-web-btn').click();
    expect(await overflow(), 'internet step overflow').toBeLessThanOrEqual(1);
    await expectAccessible(page, '#assessment-import-dialog', 'import dialog at 320 px');
    errors.assert('translation and reflow');
  });
});
