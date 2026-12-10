import { test, expect, Page, BrowserContext } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { spawn, ChildProcess } from 'child_process';
import * as path from 'path';
import { LANGS, directUrlPath, login, open, settle, uniqueName, watchErrors } from './helpers';

/*
 * AI flows against the local mock AI server (e2e/support/mock-ai-server.js).
 * The spec starts the mock itself when nothing answers on MOCK_AI_PORT (default 9101) and configures providers that
 * point to it through the UI of /config/openai. The application must be able to reach the mock at MOCK_AI_URL
 * (default http://127.0.0.1:<MOCK_AI_PORT>). See "AI flows" in README.md.
 */

const MOCK_PORT = Number(process.env.MOCK_AI_PORT || 9101);
const MOCK = `http://127.0.0.1:${MOCK_PORT}`;
const MOCK_URL_FOR_APP = process.env.MOCK_AI_URL || MOCK;
const OPENAI = 'E2E Mock OpenAI';
const OLLAMA = 'E2E Mock Ollama';
const CUSTOM = 'E2E Mock Custom';
const CHECK_NAME = 'E2E AI Check';
const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'];
const LANGUAGE_NAME: Record<string, string> = { en: 'English', de: 'German', fr: 'French', es: 'Spanish', cs: 'Czech' };
// failed AI calls are logged by the browser as failed resources; the scripts log the failure themselves as well
const EXPECTED_AI_ERRORS = [/status of (50[23]|404)/, /Language detection error|Translation error|Error analyzing/];

type MockMode = 'ok' | 'http500' | 'invalid-json' | 'empty' | 'timeout';

/* ------------------------------------------------------------------ mock server */
let mockProcess: ChildProcess | undefined;

async function mockHealthy(): Promise<boolean> {
  try {
    return (await fetch(`${MOCK}/__mock/health`)).ok;
  } catch {
    return false;
  }
}

async function mockMode(mode: MockMode, delayMs = 0): Promise<void> {
  await fetch(`${MOCK}/__mock/mode`, { method: 'POST', body: JSON.stringify({ mode, delayMs }) });
}

async function mockLog(): Promise<Array<{ kind: string; url: string; prompt?: string }>> {
  return (await fetch(`${MOCK}/__mock/log`)).json();
}

async function mockKinds(): Promise<string[]> {
  return (await mockLog()).map((entry) => entry.kind);
}

/* ------------------------------------------------------------------ providers */
let providersReady = false;

async function createProviderThroughUi(page: Page, type: 'openai' | 'ollama', displayName: string): Promise<void> {
  await page.locator('[data-gx-create-provider]').first().click();
  const dialog = page.locator('dialog#createProviderModal');
  await expect(dialog).toHaveJSProperty('open', true);
  await dialog.locator('#providerName').selectOption(type);
  await dialog.locator('#providerDisplayName').fill(displayName);
  if (type === 'openai') {
    await dialog.locator('#createOpenAIKey').fill('sk-e2e-mock');
    await dialog.locator('#createOpenAIModel').fill('mock-model');
    await dialog.locator('#createOpenAIUrl').fill(`${MOCK_URL_FOR_APP}/v1`);
  } else {
    await dialog.locator('#createOllamaModel').fill('mock-model');
    await dialog.locator('#createOllamaUrl').fill(MOCK_URL_FOR_APP);
  }
  const created = page.waitForResponse((r) => r.url().endsWith('/config/openai/provider/create') && r.request().method() === 'POST');
  await dialog.locator('#createSubmitBtn').click();
  expect((await created).ok(), `creating provider ${displayName}`).toBeTruthy();
  await page.goto('/config/openai');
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

/** Creates the three mock providers when missing (UI for OpenAI and Ollama, the JSON endpoint for "OpenAI custom"). */
async function ensureProviders(page: Page): Promise<void> {
  if (providersReady) return;
  await open(page, '/config/openai?lang=en');
  const names = async () => (await page.locator('#providersTable tbody tr').allInnerTexts()).join('\n');
  if (!(await names()).includes(OPENAI)) await createProviderThroughUi(page, 'openai', OPENAI);
  if (!(await names()).includes(OLLAMA)) await createProviderThroughUi(page, 'ollama', OLLAMA);
  if (!(await names()).includes(CUSTOM)) {
    const response = await gxRequest(page, '/config/openai/provider/create', 'POST', {
      name: 'openai-custom', displayName: CUSTOM, active: false, description: 'E2E mock',
      settings: { apiKey: 'k-e2e-mock', model: 'mock-model', baseUrl: `${MOCK_URL_FOR_APP}/v1`, headerName: 'api-key' },
    });
    expect(response.status, `creating provider ${CUSTOM}: ${response.text}`).toBe(200);
  }
  providersReady = true;
}

/** Makes the given mock provider the active one. Each provider type has its own prompt cache namespace. */
async function useProvider(page: Page, displayName: string): Promise<void> {
  await ensureProviders(page);
  await open(page, '/config/openai?lang=en');
  const row = page.locator('#providersTable tbody tr').filter({ hasText: displayName });
  const id = await row.locator('[data-provider-id]').first().getAttribute('data-provider-id');
  const response = await gxRequest(page, `/config/openai/provider/${id}/activate`, 'POST');
  expect(response.status, `activating ${displayName}`).toBe(200);
}

async function clearAiCache(page: Page): Promise<void> {
  await open(page, '/config/ai-cache?lang=en');
  const response = await gxRequest(page, '/config/ai-cache/clear-all', 'POST');
  expect(response.status, 'clearing the AI prompt cache').toBe(200);
}

async function csrfToken(page: Page): Promise<string> {
  return (await page.locator('meta[name="_csrf"]').first().getAttribute('content')) || '';
}

/* ------------------------------------------------------------------ helpers */
async function expectAccessible(page: Page, selector: string, what: string): Promise<void> {
  const results = await new AxeBuilder({ page }).include(selector).withTags(WCAG_TAGS).analyze();
  const serious = results.violations
    .filter((v) => v.impact === 'serious' || v.impact === 'critical')
    .map((v) => `${v.impact} ${v.id} (${v.nodes.length}x): ${v.nodes.slice(0, 2).map((n) => n.target.join(' ')).join('; ')}`);
  expect(serious, `axe violations in ${what}`).toEqual([]);
}

/** Untranslated ??key?? markers inside one container (a page-wide scan would also report pending keys of unrelated pages). */
async function untranslatedIn(page: Page, selector: string): Promise<string[]> {
  return page.evaluate((sel) => {
    const root = document.querySelector(sel);
    const found = new Set<string>();
    if (!root) return ['container ' + sel + ' not found'];
    const re = /\?\?[\w.\-]+\?\?/g;
    const scan = (text: string | null) => (text || '').replace(re, (m) => { found.add(m); return m; });
    scan((root as HTMLElement).innerText);
    root.querySelectorAll('[title],[aria-label],[placeholder],[alt]').forEach((el) => ['title', 'aria-label', 'placeholder', 'alt'].forEach((a) => scan(el.getAttribute(a))));
    return Array.from(found);
  }, selector);
}

async function expectNoRawErrors(page: Page, selector: string): Promise<void> {
  const text = await page.locator(selector).innerText();
  expect(text, `raw error text in ${selector}`).not.toMatch(/Exception|stack ?trace|Unrecognized token|JSONObject|JSONArray|Whitelabel|HTTP 50\d/i);
}

async function openAssessment(page: Page, lang: string): Promise<void> {
  await open(page, `/assessment/1?lang=${lang}`);
  await expect(page.locator('#total-count')).not.toHaveText('0');
  await page.evaluate(() => document.querySelectorAll('details').forEach((d) => ((d as HTMLDetailsElement).open = true)));
}

async function ensureComplianceCheck(page: Page): Promise<void> {
  await open(page, '/compliance/checks');
  if ((await page.locator('main').innerText()).includes(CHECK_NAME)) return;
  await open(page, '/compliance/create');
  await page.locator('#checkName').fill(CHECK_NAME);
  await page.locator('#checkCatalog').selectOption({ label: 'Dev Seed Catalog' });
  await page.locator('#complianceCheckForm button[type="button"]').first().click();
  await page.locator('#complianceCheckForm [data-gx-field="value"]').first().fill('80');
  await page.locator('#complianceCheckForm [data-gx-field="ruleDescription"]').first().fill('E2E AI rule');
  await page.locator('#complianceCheckForm button[type="submit"]').click();
  await page.waitForURL(/compliance\/checks/);
}

/** Query string of the deviation analysis for the dev-seed org unit / catalog and the e2e compliance check. */
async function deviationQuery(page: Page): Promise<string> {
  await ensureComplianceCheck(page);
  await open(page, '/governance/deviation-analysis?lang=en');
  const units = await (await page.request.get('/assessmentdetails/orgunits')).json();
  const unit = (units as Array<{ id: number; name: string }>).find((u) => u.name === 'Dev Seed Org Unit');
  expect(unit, 'org unit "Dev Seed Org Unit" (dev seed)').toBeTruthy();
  const catalogId = await page.locator('#catalogId option', { hasText: 'Dev Seed Catalog' }).first().getAttribute('value');
  const checkId = await page.locator('#checkId option', { hasText: CHECK_NAME }).first().getAttribute('value');
  return `orgUnitId=${unit!.id}&catalogId=${catalogId}&checkId=${checkId}`;
}

async function runImport(page: Page, tag: string, opts: { translateEn?: boolean } = {}) {
  const dialog = page.locator('dialog#csvImportModal');
  await page.locator('#importBtn').click();
  await expect(dialog).toHaveJSProperty('open', true);
  const csv = `name,detail,reference,domain\nDev Seed Control 1.1,Detail ${tag},REF1,Governance\n${tag},Der Zugriff ist nicht erlaubt und die Passwörter werden mit Salz gehasht,REF2,Zugriff ${tag}\n`;
  await page.locator('#csvFile').setInputFiles({ name: 'e2e.csv', mimeType: 'text/csv', buffer: Buffer.from(csv, 'utf8') });
  await page.locator('#step1NextBtn').click();
  await expect(page.locator('#step2')).toBeVisible();
  // detection finished: either the confidence line or the error reason is shown
  await expect(page.locator('#confidenceText')).not.toBeEmpty();
  return { dialog, csv };
}

/* ------------------------------------------------------------------ tests */
test.describe.configure({ mode: 'serial' });

test.describe('11 - AI flows (mock AI provider)', () => {
  test.setTimeout(150_000);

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
    await mockMode('ok');
    await login(page);
  });

  test('provider: created through the UI, activated, connection test (en/de/fr) and failure texts', async ({ page }) => {
    const errors = watchErrors(page);
    await ensureProviders(page);
    await open(page, '/config/openai?lang=en');
    const row = page.locator('#providersTable tbody tr').filter({ hasText: OPENAI });
    await expect(row).toBeVisible();
    if (await row.locator('[data-gx-activate]').count()) {
      const activated = page.waitForResponse((r) => r.url().includes('/activate'));
      await row.locator('[data-gx-activate]').click();
      expect((await activated).ok(), 'activate through the UI').toBeTruthy();
      await expect(page.locator('.gx-toast')).toContainText(/activated/i);
    }
    await open(page, '/config/openai?lang=en');
    await expect(page.locator('#providersTable tbody tr').filter({ hasText: OPENAI })).toContainText(/Active/);
    await expect(page.locator('#activeProviderSelect')).toBeVisible();
    await expectAccessible(page, 'main', '/config/openai');

    for (const lang of LANGS) {
      await open(page, `/config/openai?lang=${lang}`);
      await page.locator('#testPrompt').fill(`Hello mock ${lang}`);
      await page.locator('#testSubmitBtn').click();
      await expect(page.locator('#testResult pre')).toContainText(`Mock AI reply: Hello mock ${lang}`);
      expect(await untranslatedIn(page, 'main'), `untranslated keys (${lang})`).toEqual([]);
    }
    expect(await mockKinds()).toContain('generic');

    for (const mode of ['http500', 'invalid-json', 'empty'] as const) {
      await mockMode(mode);
      await open(page, '/config/openai?lang=en');
      await page.locator('#testPrompt').fill(`probe ${mode} ${uniqueName('x')}`);
      await page.locator('#testSubmitBtn').click();
      await expect(page.locator('#testResult pre')).toContainText(/reported an error|Error calling/);
      // the admin diagnostic shows the provider's own error text, but never a stack trace
      await expect(page.locator('body')).not.toContainText(/Whitelabel|at com\.govinc|\.java:\d+/);
    }
    errors.assert('/config/openai');
  });

  test('provider: a provider that never answers ends in a friendly error (needs APP_AI_TIMEOUT_SECONDS<=15)', async ({ page }) => {
    test.skip(!process.env.E2E_AI_TIMEOUT_SECONDS, 'set E2E_AI_TIMEOUT_SECONDS to the value the app was started with (APP_AI_TIMEOUT_SECONDS)');
    await useProvider(page, OPENAI);
    await mockMode('timeout');
    await open(page, '/config/openai?lang=en');
    await page.locator('#testPrompt').fill(uniqueName('timeout'));
    await page.locator('#testSubmitBtn').click();
    await expect(page.locator('#testResult pre')).toContainText(/reported an error|timed out/i, {
      timeout: (Number(process.env.E2E_AI_TIMEOUT_SECONDS) + 20) * 1000,
    });
  });

  test('answering guide on the assessment page: questions, answers, proposal (en/de/fr), failure text', async ({ page }) => {
    await useProvider(page, OLLAMA);
    const errors = watchErrors(page, EXPECTED_AI_ERRORS);
    for (const [index, lang] of LANGS.entries()) {
      await openAssessment(page, lang);
      await page.locator('.gx-guide-btn').nth(index).click();
      const dialog = page.locator('dialog#answering-guide-dialog');
      await expect(dialog).toHaveJSProperty('open', true);
      await expect(page.locator('#answering-guide-questions .gx-guide__qlabel')).toHaveCount(5);
      const questions = await page.locator('#answering-guide-questions .gx-pill[data-value="Yes"]').count();
      for (let i = 0; i < questions; i++) {
        await page.locator(`#answering-guide-questions .gx-pill[data-question-index="${i}"][data-value="${i < 4 ? 'Yes' : 'No'}"]`).click();
      }
      await page.locator('[data-gx-guide-submit]').click();
      await expect(page.locator('.gx-guide__answer.is-suggested')).toHaveCount(1);
      await expectAccessible(page, '#answering-guide-dialog', `answering guide (${lang})`);
      expect(await untranslatedIn(page, '#answering-guide-dialog'), `untranslated keys (${lang})`).toEqual([]);
      await page.locator('#answering-guide-close-btn').click();
      await expect(dialog).toHaveJSProperty('open', false);
    }
    const kinds = await mockKinds();
    expect(kinds).toContain('guide-questions');
    expect(kinds).toContain('guide-propose');
    expect(kinds).toContain('guide-summary');
    errors.assert('answering guide');

    // provider failure: the dialog shows a friendly message, no raw error
    await clearAiCache(page);
    await mockMode('http500');
    await openAssessment(page, 'en');
    await page.locator('.gx-guide-btn').nth(6).click();
    const alert = page.locator('#answering-guide-questions [role="alert"]');
    await expect(alert).toBeVisible();
    await expect(alert).not.toBeEmpty();
    await expectNoRawErrors(page, '#answering-guide-dialog');
    await expect(page.locator('#answering-guide-overlay')).not.toHaveClass(/is-active/);
  });

  test('assessment wizard: AI order, guided questions, recommendation and comment (en), German labels (de)', async ({ page }) => {
    await useProvider(page, OLLAMA);
    const errors = watchErrors(page, EXPECTED_AI_ERRORS);
    await openAssessment(page, 'en');
    await page.locator('#assessment-wizard-btn').click();
    const wizard = page.locator('dialog#wizard-dialog');
    await expect(wizard).toHaveJSProperty('open', true);
    await expect(page.locator('#wizard-control-info h3')).toBeVisible();
    await expect(page.locator('#wizard-answer-cards .gx-wizard__card').first()).toBeVisible();
    await expect(page.locator('#wizard-ai-guide .gx-guide__qlabel')).toHaveCount(5);
    for (let i = 0; i < 5; i++) await page.locator(`#wizard-ai-guide [data-q-idx="${i}"][data-value="${i < 3 ? 'Yes' : 'No'}"]`).click();
    await page.locator('[data-gx-wizard="submit-guide"]').click();
    await expect(page.locator('.gx-wizard__card.is-guide-suggested')).toHaveCount(1);
    await expect(page.locator('#wizard-comment-input')).toHaveValue(/Mock AI summary/);
    await expectAccessible(page, '#wizard-dialog', 'assessment wizard');
    expect(await untranslatedIn(page, '#wizard-dialog')).toEqual([]);
    const kinds = await mockKinds();
    expect(kinds).toContain('wizard-order');
    expect(kinds).toContain('guide-questions');
    await page.locator('[data-gx-wizard="close"]').first().click();
    await page.waitForLoadState('load');

    await openAssessment(page, 'de');
    await page.locator('#assessment-wizard-btn').click();
    await expect(page.locator('#wizard-ai-guide .gx-guide__qlabel')).toHaveCount(5);
    await expect(page.locator('#wizard-ai-guide .gx-pill[data-value="Yes"]').first()).toHaveText('Ja');
    expect(await untranslatedIn(page, '#wizard-dialog')).toEqual([]);
    await page.locator('[data-gx-wizard="close"]').first().click();
    await page.waitForLoadState('load');
    errors.assert('assessment wizard');
  });

  test('e-mail draft comes back in the sender language (en/de/fr); provider failure shows a message', async ({ page }) => {
    await useProvider(page, OLLAMA);
    const errors = watchErrors(page, EXPECTED_AI_ERRORS);
    for (const lang of LANGS) {
      await openAssessment(page, lang);
      await page.locator('#send-email-btn').click();
      await expect(page.locator('dialog#email-dialog')).toHaveJSProperty('open', true);
      await page.locator('#email-gen-assessment-btn').click();
      await expect(page.locator('#email-subject')).toHaveValue(`[${LANGUAGE_NAME[lang]}] Mock e-mail draft`);
      await expect(page.locator('#email-body-editor')).toContainText(`This draft was written in ${LANGUAGE_NAME[lang]}`);
      await expect(page.locator('#email-body-editor a').first()).toBeVisible();
      await expect(page.locator('#email-gen-assessment-btn')).toBeEnabled();
      await expectAccessible(page, '#email-dialog', `e-mail dialog (${lang})`);
      expect(await untranslatedIn(page, '#email-dialog'), `untranslated keys (${lang})`).toEqual([]);
    }
    const drafts = (await mockLog()).filter((entry) => entry.kind === 'email-draft').map((entry) => entry.prompt || '');
    for (const lang of LANGS) expect(drafts.some((p) => p.includes(`in ${LANGUAGE_NAME[lang]}, the sender's language`)), `prompt language ${lang}`).toBeTruthy();
    errors.assert('e-mail draft');

    await mockMode('http500');
    await openAssessment(page, 'en');
    await page.locator('#send-email-btn').click();
    await page.locator('#email-gen-checking-btn').click();
    await expect(page.locator('#email-gen-status')).toContainText(/\S/);
    await expect(page.locator('#email-gen-checking-btn')).toBeEnabled();
    await expect(page.locator('#email-subject')).toHaveValue('');
    await expectNoRawErrors(page, '#email-dialog');
  });

  test('AI management summary in the results tab (en/de) and its failure text', async ({ page }) => {
    await useProvider(page, OLLAMA);
    for (const [lang, tab] of [['en', 'Results'], ['de', 'Ergebnisse']] as const) {
      await open(page, `/assessment/1?lang=${lang}`);
      await page.getByRole('tab', { name: tab }).click();
      await page.locator('#update-management-summary-btn').click();
      await expect(page.locator('#management-summary-text')).toContainText('Mock management summary');
      await expect(page.locator('#management-summary-status')).not.toBeEmpty();
      await expectAccessible(page, '#management-summary-text', `management summary (${lang})`);
    }
    // CR-007 point 3: instruction (catalog prompt or the built-in one) and the delimited data are sent, the output rules stay fixed
    const summaryPrompts = (await mockLog()).filter((entry) => entry.kind === 'management-summary').map((entry) => entry.prompt || '');
    expect(summaryPrompts.length).toBeGreaterThan(0);
    for (const prompt of summaryPrompts) {
      expect(prompt).toMatch(/Instruction:\n.+/);
      expect(prompt).toMatch(/BEGIN DATA [0-9a-f]{8}\n[\s\S]*END DATA [0-9a-f]{8}\n$/);
      expect(prompt).toContain('Return the response as HTML using only <p>, <strong>, <ul>, <li> tags.');
    }
    await mockMode('http500');
    await open(page, '/assessment/1?lang=en');
    await page.getByRole('tab', { name: 'Results' }).click();
    await page.locator('#update-management-summary-btn').click();
    await expect(page.locator('#management-summary-status')).toContainText(/^Error:/);
    await expect(page.locator('#update-management-summary-btn')).toBeEnabled();
    await expectNoRawErrors(page, '#management-summary-status');
  });

  test('CSV import wizard: language detection, translation, similarity analysis (en/de) and failures', async ({ page }) => {
    await useProvider(page, OLLAMA);
    const errors = watchErrors(page, EXPECTED_AI_ERRORS);

    await open(page, '/security-control/list?lang=en');
    let { dialog } = await runImport(page, uniqueName('E2E import'), {});
    await expect(page.locator('#detectedLanguage')).toHaveText('German');
    await expect(page.locator('#confidenceText')).toContainText(/Confidence: \d+%/);
    await expectAccessible(page, '#csvImportModal', 'import wizard step 2');
    await page.locator('#translateEN').check();
    await page.locator('#step2NextBtn').click();
    await expect(page.locator('#step3')).toBeVisible();
    await expect(page.locator('#previewTableBody tr').first()).toContainText('[en] Dev Seed Control 1.1');
    await page.locator('#step3AnalysisBtn').click();
    await expect(page.locator('#analysisResultsSection')).toBeVisible();
    await expect(page.locator('#analysisResultsTableBody tr')).toHaveCount(2);
    await expect(page.locator('#analysisResultsTableBody tr').first()).toContainText('High');
    await expect(page.locator('#analysisUnavailable')).toBeHidden();
    await page.locator('.gx-sc-match').first().click();
    await expect(page.locator('dialog#matchDetailModal')).toHaveJSProperty('open', true);
    await expect(page.locator('dialog#matchDetailModal')).toContainText('Dev Seed Control 1.1');
    await expectAccessible(page, '#matchDetailModal', 'match detail dialog');
    await page.locator('dialog#matchDetailModal button').first().click();
    await expect(page.locator('dialog#matchDetailModal')).toHaveJSProperty('open', false);
    await page.locator('#wizardCloseBtn').click();
    await expect(dialog).toHaveJSProperty('open', false);

    await open(page, '/security-control/list?lang=de');
    ({ dialog } = await runImport(page, uniqueName('E2E Import'), {}));
    await expect(page.locator('#detectedLanguage')).toHaveText('Deutsch');
    await expect(page.locator('#confidenceText')).toContainText(/Konfidenz: \d+/);
    expect(await untranslatedIn(page, '#csvImportModal')).toEqual([]);
    await page.locator('#wizardCloseBtn').click();
    errors.assert('CSV import wizard');

    // provider failure: every step explains itself and the wizard stays usable
    await mockMode('http500');
    await open(page, '/security-control/list?lang=en');
    ({ dialog } = await runImport(page, uniqueName('E2E fail'), {}));
    await expect(page.locator('#detectedLanguage')).toHaveText('Unable to detect');
    await expect(page.locator('#confidenceText')).toHaveClass(/gx-field-error/);
    await page.locator('#translateEN').check();
    await page.locator('#step2NextBtn').click();
    await expect(page.locator('#wizardError')).toBeVisible();
    await expectNoRawErrors(page, '#wizardError');
    await page.locator('#translateEN').uncheck();
    await page.locator('#step2NextBtn').click();
    await expect(page.locator('#step3')).toBeVisible();
    await page.locator('#step3AnalysisBtn').click();
    await expect(page.locator('#analysisResultsSection')).toBeVisible();
    await expect(page.locator('#analysisUnavailable')).toBeVisible();
    await expect(page.locator('#analysisResultsTableBody tr').first()).toContainText('Not analyzed');
    await expectNoRawErrors(page, '#analysisUnavailable');
    await page.locator('#wizardCloseBtn').click();
  });

  test('layout "propose theme by AI": provider failures are reported in the page (the stored theme stays untouched)', async ({ page }) => {
    await useProvider(page, OPENAI);
    const errors = watchErrors(page, EXPECTED_AI_ERRORS);
    for (const [mode, lang] of [['http500', 'en'], ['invalid-json', 'de'], ['empty', 'fr']] as const) {
      await mockMode(mode);
      await open(page, `/config/layout?lang=${lang}`);
      await page.locator('#ai-theme-propose-btn').click();
      await expect(page.locator('#ai-theme-status .gx-alert--danger')).toBeVisible();
      await expect(page.locator('#ai-theme-propose-btn')).toBeEnabled();
      await expectNoRawErrors(page, '#ai-theme-status');
      expect(await untranslatedIn(page, 'main'), `untranslated keys (${lang})`).toEqual([]);
    }
    errors.assert('layout theme');
  });

  test('layout "propose theme by AI": a successful proposal only fills the form until it is saved; reset restores the saved values', async ({ page }) => {
    await useProvider(page, OPENAI);
    await mockMode('ok');
    const errors = watchErrors(page, EXPECTED_AI_ERRORS);
    await open(page, '/config/layout?lang=en');
    const savedPrimary = await page.locator('#primaryColor').inputValue();
    const savedFont = await page.locator('#fontFamily').inputValue();
    await expect(page.locator('#ai-theme-propose-btn')).toHaveAttribute('data-has-logo', /true|false/);

    await page.locator('#ai-theme-propose-btn').click();
    await expect(page.locator('#ai-theme-status .gx-alert--success')).toContainText('review and save');
    await expect(page.locator('#primaryColor')).toHaveValue('#1f5fbf');
    await expect(page.locator('#accentColor')).toHaveValue('#e8890c');
    await expect(page.locator('#fontFamily')).toHaveValue('Segoe UI, Arial, sans-serif');
    await expect(page.locator('#primaryColorContrast')).not.toBeEmpty();
    expect(await untranslatedIn(page, 'main'), 'untranslated keys').toEqual([]);

    // nothing was persisted by the proposal
    await open(page, '/config/layout?lang=en');
    await expect(page.locator('#primaryColor')).toHaveValue(savedPrimary);
    await expect(page.locator('#fontFamily')).toHaveValue(savedFont);

    await page.locator('#ai-theme-propose-btn').click();
    await expect(page.locator('#primaryColor')).toHaveValue('#1f5fbf');
    await page.locator('#ai-theme-reset-btn').click();
    await expect(page.locator('#primaryColor')).toHaveValue(savedPrimary);
    await expect(page.locator('#fontFamily')).toHaveValue(savedFont);
    await expect(page.locator('#ai-theme-status')).toContainText('saved values');
    errors.assert('layout theme preview');
  });

  test('deviation analysis: AI grouped gaps (en/de), standard texts with a notice when the AI fails', async ({ page }) => {
    await useProvider(page, OLLAMA);
    const errors = watchErrors(page, EXPECTED_AI_ERRORS);
    const query = await deviationQuery(page);
    for (const lang of ['en', 'de'] as const) {
      await open(page, `/governance/deviation-analysis?${query}&lang=${lang}`);
      await expect(page.locator('#gapTable tbody tr').first()).toContainText('Mock gap in');
      await expect(page.locator('#deviationAiFallback')).toHaveCount(0);
      expect(await untranslatedIn(page, 'main'), `untranslated keys (${lang})`).toEqual([]);
    }
    await expectAccessible(page, 'main', 'deviation analysis');
    errors.assert('deviation analysis');

    await clearAiCache(page);
    await mockMode('http500');
    await open(page, `/governance/deviation-analysis?${query}&lang=en`);
    await expect(page.locator('#deviationAiFallback')).toBeVisible();
    await expect(page.locator('#gapTable tbody tr').first()).not.toContainText('Mock gap in');
    await expect(page.locator('#gapTable tbody tr').first()).toContainText('Controls below threshold');
    await expectAccessible(page, 'main', 'deviation analysis (fallback)');
  });

  test('public direct page: AI guide for anonymous users (en/de/fr) and failure text', async ({ page, browser, baseURL }) => {
    await useProvider(page, OLLAMA);
    await open(page, '/assessment/1?lang=en');
    await page.getByRole('tab', { name: 'Details' }).click();
    const toggle = page.locator('#guide-visible-toggle');
    if (!(await toggle.isChecked())) {
      const saved = page.waitForResponse((r) => r.url().includes('/guide-visible'));
      await toggle.check({ force: true });
      expect((await saved).ok()).toBeTruthy();
    }
    const href = await directUrlPath(page);

    const anonymous: BrowserContext = await browser.newContext({ baseURL: baseURL!, viewport: { width: 1440, height: 900 } });
    const pub = await anonymous.newPage();
    const errors = watchErrors(pub, EXPECTED_AI_ERRORS);
    try {
      for (const [index, lang] of LANGS.entries()) {
        await pub.goto(`${href}?lang=${lang}`);
        await expect(pub.locator('#directLoading')).toBeHidden();
        await pub.evaluate(() => document.querySelectorAll('#controls-container details').forEach((d) => ((d as HTMLDetailsElement).open = true)));
        await pub.locator('[data-gx-guide]').nth(index).click();
        await expect(pub.locator('#direct-guide-questions .gx-direct-question')).toHaveCount(5);
        for (let i = 0; i < 5; i++) await pub.locator(`#direct-guide-questions [data-qi="${i}"][data-val="${i < 4 ? 'Yes' : 'No'}"]`).click();
        await pub.locator('#direct-guide-questions .gx-btn--primary').click();
        // 4 of 5 "yes" maps to a rating of 75 (the guide never proposes the highest rating)
        await expect(pub.locator('#direct-guide-maturity-list .is-suggested')).toHaveCount(1);
        await expect(pub.locator('#direct-guide-maturity-list .is-suggested')).toContainText('Largely implemented');
        await expectAccessible(pub, '#direct-guide-modal-bg', `public guide (${lang})`);
        expect(await untranslatedIn(pub, '#direct-guide-modal-bg'), `untranslated keys (${lang})`).toEqual([]);
        await pub.keyboard.press('Escape');
        await pub.evaluate(() => (document.getElementById('direct-guide-modal-bg') as HTMLDialogElement | null)?.close());
      }
      errors.assert('public direct guide');

      await clearAiCache(page);
      await mockMode('http500');
      await pub.goto(`${href}?lang=en`);
      await expect(pub.locator('#directLoading')).toBeHidden();
      await pub.evaluate(() => document.querySelectorAll('#controls-container details').forEach((d) => ((d as HTMLDetailsElement).open = true)));
      await pub.locator('[data-gx-guide]').nth(4).click();
      await expect(pub.locator('#direct-guide-message')).toBeVisible();
      await expect(pub.locator('#direct-guide-message')).toContainText(/\S/);
      await expectNoRawErrors(pub, '#direct-guide-modal-bg');
    } finally {
      await anonymous.close();
    }
  });

  test('org service assessment: e-mail draft in the sender language and the answering guide', async ({ page }) => {
    await useProvider(page, OLLAMA);
    const errors = watchErrors(page, EXPECTED_AI_ERRORS);
    await open(page, '/orgservices/list?lang=en');
    const editLink = page.locator('a[href^="/orgservice-assessment/edit/"]').first();
    test.skip((await editLink.count()) === 0, 'no org service in this instance');
    const id = (await editLink.getAttribute('href'))!.split('/').pop();

    for (const lang of LANGS) {
      await open(page, `/orgservice-assessment/simple/${id}?lang=${lang}`);
      await page.locator('[data-osa-email-open]').click();
      await expect(page.locator('dialog#osa-email-dialog')).toHaveJSProperty('open', true);
      await page.locator('#osa-email-gen-btn').click();
      await expect(page.locator('#osa-email-subject')).toHaveValue(`[${LANGUAGE_NAME[lang]}] Mock e-mail draft`);
      await expect(page.locator('#osa-email-gen-btn')).toBeEnabled();
      await expectAccessible(page, '#osa-email-dialog', `org service e-mail (${lang})`);
      expect(await untranslatedIn(page, '#osa-email-dialog'), `untranslated keys (${lang})`).toEqual([]);
    }

    await open(page, `/orgservice-assessment/edit/${id}?lang=en`);
    await page.locator('#maturityModelSelect').selectOption({ index: 1 });
    const boxes = page.locator('.control-applicable');
    for (let i = 0; i < (await boxes.count()); i++) if (!(await boxes.nth(i).isChecked())) await boxes.nth(i).check();
    await page.locator('[data-osa-guide]').first().click();
    await expect(page.locator('dialog#osa-guide-dialog')).toHaveJSProperty('open', true);
    await expect(page.locator('#osa-guide-questions .gx-guide__qlabel')).toHaveCount(5);
    await expectAccessible(page, '#osa-guide-dialog', 'org service guide');
    errors.assert('org service assessment');

    await clearAiCache(page);
    await mockMode('http500');
    await open(page, `/orgservice-assessment/edit/${id}?lang=en`);
    await page.locator('#maturityModelSelect').selectOption({ index: 1 });
    await page.locator('[data-osa-guide]').nth(2).click();
    await expect(page.locator('#osa-guide-dialog')).toContainText('did not return a usable answer');
    await expectNoRawErrors(page, '#osa-guide-dialog');
  });

  test('NO AI configured: every flow shows a friendly message, the endpoints answer 503 (never a raw 500)', async ({ page }) => {
    await useProvider(page, OLLAMA);
    // deactivate the active provider (the configuration keeps pointing to it, which reads as "not active")
    await open(page, '/config/openai?lang=en');
    const activeRow = page.locator('#providersTable tbody tr').filter({ hasText: OLLAMA });
    const id = await activeRow.locator('[data-provider-id]').first().getAttribute('data-provider-id');
    const off = await gxRequest(page, `/config/openai/provider/${id}`, 'PUT', { displayName: OLLAMA, active: false });
    expect(off.status, `deactivating ${OLLAMA}: ${off.text}`).toBe(200);
    try {
      const errors = watchErrors(page, EXPECTED_AI_ERRORS);
      const notConfigured = /No AI provider is configured|The configured AI provider/;

      // the endpoints
      await open(page, '/config/openai?lang=en');
      const token = await csrfToken(page);
      const probes: Array<[string, unknown]> = [
        ['/api/security-control/detect-language', { content: 'Hello world', method: 'detect' }],
        ['/api/security-control/translate', { language: 'de', name: 'x', detail: 'y', domain: 'z' }],
        ['/api/security-control/import/analyze-single', { name: 'x', detail: 'y' }],
        ['/assessment/generate-answering-guide-questions', { controlId: 1, controlName: 'c', controlDetail: 'd' }],
        ['/assessment/1/email/generate', { purpose: 'assessment', baseUrl: 'http://localhost' }],
        ['/assessment/1/management-summary', {}],
        ['/config/openai/suggest-theme-noimage', {}],
      ];
      for (const [url, data] of probes) {
        const response = await page.request.post(url, { data, headers: { 'X-CSRF-TOKEN': token, Accept: 'application/json' } });
        expect(response.status(), `${url} without AI provider`).toBe(503);
        const body = await response.json();
        expect(body.errorCode, url).toBe('AI_NOT_CONFIGURED');
        expect(body.message, url).toMatch(/\S/);
      }

      // the connection test of the admin page
      await page.locator('#testPrompt').fill('Hello');
      await page.locator('#testSubmitBtn').click();
      await expect(page.locator('#testResult pre')).toContainText(notConfigured);

      // answering guide
      await openAssessment(page, 'en');
      await page.locator('.gx-guide-btn').first().click();
      await expect(page.locator('#answering-guide-questions [role="alert"]')).toContainText(notConfigured);
      await page.locator('#answering-guide-close-btn').click();

      // wizard: the order falls back silently, the guide section explains itself and offers a retry
      await page.locator('#assessment-wizard-btn').click();
      await expect(page.locator('#wizard-answer-cards .gx-wizard__card').first()).toBeVisible();
      await expect(page.locator('#wizard-ai-guide [role="alert"]')).toContainText(notConfigured);
      await expect(page.locator('#wizard-ai-guide [data-gx-wizard="retry"]')).toBeVisible();
      await expectAccessible(page, '#wizard-dialog', 'wizard without AI');
      await page.locator('[data-gx-wizard="close"]').first().click();
      await page.waitForLoadState('load');

      // e-mail draft and management summary
      await openAssessment(page, 'en');
      await page.locator('#send-email-btn').click();
      await page.locator('#email-gen-assessment-btn').click();
      await expect(page.locator('#email-gen-status')).toContainText(notConfigured);
      await expect(page.locator('#email-subject')).toHaveValue('');
      await expect(page.locator('#email-body-editor')).not.toContainText('No AI provider');
      await open(page, '/assessment/1?lang=en');
      await page.getByRole('tab', { name: 'Results' }).click();
      await page.locator('#update-management-summary-btn').click();
      await expect(page.locator('#management-summary-status')).toContainText(notConfigured);

      // CSV import wizard
      await open(page, '/security-control/list?lang=en');
      await runImport(page, uniqueName('E2E noai'), {});
      await expect(page.locator('#confidenceText')).toContainText(notConfigured);
      await page.locator('#step2NextBtn').click();
      await page.locator('#step3AnalysisBtn').click();
      await expect(page.locator('#analysisUnavailable')).toContainText(notConfigured);
      await expectAccessible(page, '#csvImportModal', 'import wizard without AI');
      await page.locator('#wizardCloseBtn').click();

      // theme proposal and deviation analysis
      await open(page, '/config/layout?lang=en');
      await page.locator('#ai-theme-propose-btn').click();
      await expect(page.locator('#ai-theme-status .gx-alert--danger')).toContainText(notConfigured);
      await open(page, `/governance/deviation-analysis?${await deviationQuery(page)}&lang=en`);
      await expect(page.locator('#deviationAiFallback')).toBeVisible();
      await expect(page.locator('#gapTable tbody tr').first()).toBeVisible();
      errors.assert('flows without AI');
    } finally {
      await open(page, '/config/openai?lang=en');
      await useProvider(page, OLLAMA);
    }
  });

  test('assessment import from a document: background job with progress, result report, review, apply and cancel (CR-002)', async ({ page, browser }) => {
    test.setTimeout(180_000);
    const errors = watchErrors(page);
    await useProvider(page, OPENAI);
    await clearAiCache(page);
    await open(page, '/assessment/1?lang=en');
    await expect(page.locator('#total-count')).not.toHaveText('0');
    await page.evaluate(() => (window as any).GX);
    const totalControls = Number(await page.locator('#total-count').innerText());

    const dialog = page.locator('dialog#assessment-import-dialog');
    await page.locator('#assessment-import-btn').click();
    await expect(dialog).toHaveJSProperty('open', true);
    await expect(dialog).toContainText(/reads the full text/);

    // a long document: the sentence at the end lies far beyond the former 14,000 character limit
    const filler = 'The organisation describes its offices, suppliers and general management principles in this chapter. ';
    const tail = 'Access rights are reviewed by the security board every quarter and recorded in the ticket system.';
    const document = `# Introduction\n${filler.repeat(300)}\n\n# Access control\n${tail}\n${filler.repeat(100)}`;
    expect(document.indexOf(tail)).toBeGreaterThan(14_000);
    await mockMode('ok', 1200);
    const requestsBefore = (await mockLog()).filter((e) => e.kind === 'import-match').length;
    await dialog.locator('#import-file-input').setInputFiles({ name: 'policy.txt', mimeType: 'text/plain', buffer: Buffer.from(document, 'utf8') });
    await dialog.locator('#import-analyze-btn').click();

    // progress is shown while the (slow) provider works, nothing is saved yet
    await expect(dialog.locator('#import-step-progress')).toBeVisible();
    await expect(dialog.locator('#import-progress-track')).toHaveAttribute('role', 'progressbar');
    await expect(dialog.locator('#import-cancel-btn')).toBeEnabled();

    // result report and review
    await expect(dialog.locator('#import-step-review')).toBeVisible({ timeout: 60_000 });
    await mockMode('ok');
    const prompts = (await mockLog()).filter((e) => e.kind === 'import-match' && e.prompt);
    expect(prompts.length).toBeGreaterThan(requestsBefore);
    expect(prompts.some((e) => e.prompt!.includes(tail)), 'text beyond the former 14,000 characters reached the AI').toBeTruthy();
    expect(prompts.every((e) => e.prompt!.includes('written in English')), 'comments requested in the UI language').toBeTruthy();

    const report = dialog.locator('#import-report');
    await expect(report).toContainText('Answered, high confidence');
    const high = Number(await dialog.locator('#import-rep-high').innerText());
    const low = Number(await dialog.locator('#import-rep-low').innerText());
    const commentOnly = Number(await dialog.locator('#import-rep-comment').innerText());
    const notCovered = Number(await dialog.locator('#import-rep-notcovered').innerText());
    expect(high + low + commentOnly + notCovered + Number(await dialog.locator('#import-rep-failed').innerText())).toBe(totalControls);
    expect(high).toBeGreaterThan(0);
    expect(notCovered).toBeGreaterThan(0);
    await expect(dialog.locator('#import-rep-analysed')).toContainText('100%');
    await expect(dialog.locator('#import-rep-withresult')).toContainText('%');

    const rows = dialog.locator('#import-proposals-body tr');
    await expect(rows).toHaveCount(totalControls);
    // every row has a comment; only high confidence rows are pre-selected
    for (let i = 0; i < totalControls; i++) {
      await expect(rows.nth(i).locator('.import-row-comment')).not.toHaveValue('');
    }
    expect(await dialog.locator('tr[data-status="ANSWERED_HIGH"] .import-row-check:checked').count()).toBe(high);
    expect(await dialog.locator('tr:not([data-status="ANSWERED_HIGH"]) .import-row-check:checked').count()).toBe(0);
    await expect(rows.locator('xpath=self::tr[@data-status="NOT_COVERED"]/td[5]//textarea').first()).toHaveValue('Not addressed in the document.');
    await expect(rows.locator('xpath=self::tr[@data-status="ANSWERED_LOW"]').first()).toContainText('Low confidence');
    // the quote of the low confidence row is not in the document: flagged and removed
    await expect(rows.locator('xpath=self::tr[@data-quote="UNVERIFIED"]').first()).toContainText(/was not found in the document/);

    // filter and group selection
    await dialog.locator('#import-filter').selectOption('notCovered');
    await expect(rows.locator('xpath=self::tr[not(@hidden)]')).toHaveCount(notCovered);
    await dialog.locator('#import-filter').selectOption('review');
    expect(await rows.locator('xpath=self::tr[not(@hidden)]').count()).toBeGreaterThan(0);
    await dialog.locator('#import-filter').selectOption('all');
    await dialog.locator('[data-import-select="low"]').click();
    await expect(rows.locator('xpath=self::tr[@data-status="ANSWERED_LOW"]/td[1]/input').first()).toBeChecked();
    await dialog.locator('[data-import-select="none"]').click();
    expect(await dialog.locator('.import-row-check:checked').count()).toBe(0);
    await dialog.locator('[data-import-select="high"]').click();
    await expectAccessible(page, '#assessment-import-dialog', 'import review');

    // apply the high confidence rows (existing answers of the dev seed are kept by default)
    const applied = page.waitForResponse((r) => r.url().includes('/import/apply'));
    await dialog.locator('#import-apply-btn').click();
    const body = await (await applied).json();
    expect(body.ok).toBeTruthy();
    expect(body.written + body.kept + body.skipped + body.comments).toBeGreaterThanOrEqual(1);
    await page.waitForLoadState('load');

    // a second upload that is cancelled: nothing is applied and the dialog returns to the upload step
    await open(page, '/assessment/1?lang=en');
    await page.locator('#assessment-import-btn').click();
    await mockMode('ok', 4000);
    await dialog.locator('#import-file-input').setInputFiles({ name: 'again.txt', mimeType: 'text/plain', buffer: Buffer.from(document, 'utf8') });
    await dialog.locator('#import-analyze-btn').click();
    await expect(dialog.locator('#import-step-progress')).toBeVisible();
    await dialog.locator('#import-cancel-btn').click();
    await expect(dialog.locator('#import-step-upload')).toBeVisible({ timeout: 30_000 });
    await expect(dialog.locator('#import-status')).toContainText(/cancelled/i);
    await mockMode('ok');

    // the AI provider fails: the user sees an error, not a table of "not covered" rows
    await mockMode('http500');
    await dialog.locator('#import-file-input').setInputFiles({ name: 'fail.txt', mimeType: 'text/plain', buffer: Buffer.from(document + uniqueName('x'), 'utf8') });
    await dialog.locator('#import-analyze-btn').click();
    await expect(dialog.locator('#import-status')).toContainText(/None of the \d+ controls could be analysed/, { timeout: 60_000 });
    await expect(dialog.locator('#import-step-review')).toBeHidden();
    await mockMode('ok');
    errors.assert('assessment import');
  });
});