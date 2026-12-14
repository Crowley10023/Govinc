import { test, expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import * as net from 'net';
import {
  NO_OPTIONALS, apiCall, createMacro, deleteLeftoverMacros, deleteMacros, login, lookupId, macroAssessmentStep,
  open, uniqueName, watchErrors,
} from './helpers';

/**
 * CR-007 section 1a (amendment): optional fields can be "Empty", a macro has interviewees and a "Send e-mail" step
 * (automatic or asked recipients; AI text with preview or own text; one personalised mail per recipient).
 * A small SMTP server inside the spec receives the mails the application sends.
 */

type Mail = { to: string[]; text: string };

const wizard = (page: Page) => page.locator('dialog.gx-wizard[open]');
const nextButton = (page: Page) => wizard(page).locator('.gx-modal__foot .gx-btn--primary');

async function expectAccessible(page: Page, scope: string, what: string): Promise<void> {
  const results = await new AxeBuilder({ page }).include(scope)
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']).analyze();
  const serious = results.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical')
    .map((v) => `${v.id}: ${v.help} -> ${v.nodes.slice(0, 3).map((n) => n.target.join(' ')).join('; ')}`);
  expect(serious, `axe on ${what}`).toEqual([]);
}

function decode(raw: string): string {
  return raw.replace(/\r?\n[ \t]+/g, ' ').replace(/=\r?\n/g, '').replace(/=([0-9A-F]{2})/g, (_m, hex) => String.fromCharCode(parseInt(hex, 16)));
}

async function startSmtp(): Promise<{ port: number; mails: Mail[]; close: () => Promise<void> }> {
  const mails: Mail[] = [];
  const server = net.createServer((socket) => {
    let to: string[] = [];
    let data = false;
    let buffer = '';
    socket.write('220 fake ESMTP\r\n');
    socket.on('data', (chunk) => {
      buffer += chunk.toString('utf8');
      for (;;) {
        if (data) {
          const end = buffer.indexOf('\r\n.\r\n');
          if (end < 0) return;
          mails.push({ to, text: decode(buffer.slice(0, end)) });
          buffer = buffer.slice(end + 5);
          data = false;
          to = [];
          socket.write('250 OK\r\n');
          continue;
        }
        const nl = buffer.indexOf('\r\n');
        if (nl < 0) return;
        const line = buffer.slice(0, nl);
        buffer = buffer.slice(nl + 2);
        const command = line.toUpperCase();
        if (command.startsWith('EHLO') || command.startsWith('HELO')) socket.write('250 fake\r\n');
        else if (command.startsWith('RCPT TO')) { to.push(/<([^>]+)>/.exec(line)?.[1] ?? ''); socket.write('250 OK\r\n'); }
        else if (command === 'DATA') { data = true; socket.write('354 go\r\n'); }
        else if (command === 'QUIT') { socket.write('221 bye\r\n'); socket.end(); }
        else socket.write('250 OK\r\n');
      }
    });
    socket.on('error', () => undefined);
  });
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const port = (server.address() as net.AddressInfo).port;
  return { port, mails, close: () => new Promise<void>((resolve) => server.close(() => resolve())) };
}

async function configureSmtp(page: Page, port: number): Promise<void> {
  const result = await apiCall(page, 'POST', '/config/email', { smtpHost: '127.0.0.1', smtpPort: port, smtpTls: false });
  expect(result.status).toBe(200);
}

async function pickOrgUnitWithKeyboard(page: Page, text: string): Promise<void> {
  const picker = page.locator('dialog#macroOrgUnitModal');
  await expect(picker).toHaveJSProperty('open', true);
  for (let i = 0; i < 60; i++) {
    const focused = await page.evaluate(() => document.activeElement?.textContent?.trim() ?? '');
    if (focused.includes(text)) break;
    await page.keyboard.press('ArrowDown');
  }
  await expect(picker.locator('.gx-orgpicker__select:focus')).toContainText(text);
  await page.keyboard.press('Enter');
  await expect(picker).toHaveJSProperty('open', false);
}

const emailStep = (recipients: 'FIXED' | 'ASK', link: string, content: Record<string, unknown>) => ({
  type: 'SEND_EMAIL',
  presets: {
    schemaVersion: 1,
    fields: {
      recipients: { mode: recipients },
      linkType: { mode: 'FIXED', value: link },
      content: { mode: 'FIXED', value: content },
    },
  },
});

test.describe('CR-007 amendment - macro e-mails, interviewees, empty optional fields', () => {
  const created: number[] = [];
  let smtp: Awaited<ReturnType<typeof startSmtp>>;

  test.beforeEach(async ({ page }) => {
    smtp = await startSmtp();
    await login(page);
    await deleteLeftoverMacros(page);
    await configureSmtp(page, smtp.port);
  });

  test.afterEach(async ({ page }) => {
    await deleteMacros(page, created);
    await smtp.close();
  });

  /** Fixed catalog, org unit asked; the other optional fields empty. */
  async function createAssessmentStep(page: Page, name: string) {
    const catalog = await lookupId(page, 'catalogs', 'Dev Seed Catalog');
    return macroAssessmentStep({
      ...NO_OPTIONALS,
      guideVisibleInDirect: { mode: 'FIXED' },
      name: { mode: 'FIXED', value: `${name} {orgUnit}` },
      catalog: { mode: 'FIXED', value: catalog },
      orgUnit: { mode: 'ASK' },
    });
  }

  async function adminUserId(page: Page): Promise<number> {
    return lookupId(page, 'users', 'admin');
  }

  test('editor: Empty mode for optional fields with the catalog asked, interviewees, e-mail step, save and reload', async ({ page }) => {
    const errors = watchErrors(page, [/status of 422/]);
    const name = uniqueName('E2E Macro Mail Editor');
    await open(page, '/macros/new');
    await page.locator('#macroName').fill(name);
    await page.locator('#macroAddType').selectOption('CREATE_ASSESSMENT');
    await page.locator('#macroAddBtn').click();
    const first = page.locator('#macroSteps > li').nth(0);
    const field = (step: ReturnType<Page['locator']>, f: string) => step.locator(`.me-field[data-field="${f}"]`);

    await field(first, 'name').locator('select').first().selectOption('FIXED');
    await field(first, 'name').locator('.me-field__value input').fill(`${name} {orgUnit}`);
    // catalog and org unit are asked: the dependent fields can still be "Empty"
    for (const optional of ['complianceCheck', 'predecessor', 'orgServices', 'users']) {
      const mode = field(first, optional).locator('select').first();
      await expect(mode.locator('option[value="EMPTY"]')).toHaveCount(1);
      await mode.selectOption('EMPTY');
      await expect(field(first, optional).locator('.me-field__value')).toBeHidden();
    }
    // a required field has no "Empty"
    await expect(field(first, 'catalog').locator('select').first().locator('option[value="EMPTY"]')).toHaveCount(0);

    await page.locator('#macroAddType').selectOption('SEND_EMAIL');
    await page.locator('#macroAddBtn').click();
    const second = page.locator('#macroSteps > li').nth(1);
    await expect(second.locator('.me-step__title')).toHaveText('Step 2: Send e-mail');
    await expect(field(second, 'recipients').locator('select').first().locator('option')).toHaveText([
      'Automatic: the interviewees of the macro', 'Ask the user']);
    await field(second, 'recipients').locator('select').first().selectOption('FIXED');
    await field(second, 'linkType').locator('select').first().selectOption('FIXED');
    await field(second, 'linkType').locator('.me-field__value select').selectOption('external');
    await field(second, 'content').locator('select').first().selectOption('FIXED');
    await expect(field(second, 'content').getByLabel('Let the AI write the text when the macro runs (the user sees a preview)')).toBeChecked();
    await field(second, 'content').getByLabel('Kind of e-mail').selectOption('checking');

    // automatic recipients without interviewees are refused with the finding at the field
    await page.locator('#macroSaveBtn').click();
    await expect(field(second, 'recipients').locator('.me-field__error')).toBeVisible();
    await expect(page.locator('#macroIssues')).toBeVisible();
    await expectAccessible(page, '#macroForm', 'the macro editor with an e-mail step');

    await page.locator('#macroIntervieweesHost textarea').fill('Pat Partner <partner@example.org>\nsecond@example.org');
    await page.locator('#macroSaveBtn').click();
    await expect(page.locator('#macroEditorTitle')).toHaveText('Edit macro');
    const id = Number(await page.locator('#gx-main').getAttribute('data-macro-id'));
    created.push(id);

    await open(page, `/macros/${id}`);
    const reloaded = page.locator('#macroSteps > li');
    for (const optional of ['complianceCheck', 'predecessor', 'orgServices', 'users']) {
      await expect(field(reloaded.nth(0), optional).locator('select').first()).toHaveValue('EMPTY');
    }
    await expect(field(reloaded.nth(1), 'recipients').locator('select').first()).toHaveValue('FIXED');
    await expect(field(reloaded.nth(1), 'content').getByLabel('Kind of e-mail')).toHaveValue('checking');
    await expect(page.locator('#macroIntervieweesHost textarea')).toHaveValue('Pat Partner <partner@example.org>\nsecond@example.org');
    errors.assert('macro editor');
  });

  test('wizard: own text, automatic recipients - one personalised mail per interviewee after "Create"', async ({ page }) => {
    const errors = watchErrors(page);
    const name = uniqueName('E2E Macro Mail Own');
    const admin = await adminUserId(page);
    const id = await createMacro(page, name, [
      await createAssessmentStep(page, name),
      emailStep('FIXED', 'external', {
        source: 'USER', subject: 'Invitation: {assessmentName}',
        body: 'Dear {recipientName},\n\nplease take part: {assessmentLink}\n\nKind regards\n{senderName} <b>&</b>',
      }),
    ], { interviewees: { users: [admin], emails: [{ email: 'partner@example.org', name: 'Pat Partner' }] } });
    created.push(id);

    await open(page, '/');
    await page.locator(`#gxMacroTiles .gx-tile[data-macro-id="${id}"]`).click();
    await expect(wizard(page)).toBeVisible();
    await wizard(page).getByRole('button', { name: 'Select org unit' }).focus();
    await page.keyboard.press('Enter');
    await pickOrgUnitWithKeyboard(page, 'Dev Seed Org Unit');
    await expect(nextButton(page)).toBeFocused();
    await page.keyboard.press('Enter');

    // the summary shows the recipients, the link and the text; Enter on "Create"
    await expect(wizard(page)).toContainText('Step 2 of 2: Summary');
    await expect(wizard(page)).toContainText('Pat Partner <partner@example.org>');
    await expect(wizard(page)).toContainText('External link (direct access)');
    await expect(wizard(page)).toContainText('Own text: Invitation: {assessmentName}');
    await expect(nextButton(page)).toBeFocused();
    await page.keyboard.press('Enter');

    await expect(wizard(page)).toContainText('2 of 2 e-mails were sent.');
    await expect.poll(() => smtp.mails.length).toBe(2);
    const toPat = smtp.mails.find((m) => m.to.includes('partner@example.org'))!;
    const toAdmin = smtp.mails.find((m) => m.to.includes('admin@example.com'))!;
    expect(toPat.text).toContain('Dear Pat Partner,');
    expect(toAdmin.text).not.toContain('Dear Pat Partner');
    for (const mail of [toPat, toAdmin]) {
      expect(mail.text).toContain('Invitation: ' + name + ' Dev Seed Org Unit');
      expect(mail.text).toMatch(/<a href="https?:\/\/[^"]+\/assessment-direct\/\d{100}">/);
      expect(mail.text).toContain('&lt;b&gt;&amp;&lt;/b&gt;');
      expect(mail.text).not.toContain('{recipientName}');
      expect(mail.text).not.toContain('{assessmentLink}');
    }
    errors.assert('macro wizard');
  });

  test('wizard: AI preview with the placeholder for the recipient name, asked recipients proposed from the interviewees', async ({ page }) => {
    const name = uniqueName('E2E Macro Mail Ai');
    const admin = await adminUserId(page);
    let drafts = 0;
    await page.route('**/api/macros/*/email-draft', async (route) => {
      drafts++;
      await route.fulfill({
        status: 200, contentType: 'application/json',
        body: JSON.stringify({ subject: 'Join {assessmentName}', body: 'Dear {recipientName},\n\nopen {assessmentLink}\n\n{senderName}', purpose: 'assessment' }),
      });
    });
    const id = await createMacro(page, name, [
      await createAssessmentStep(page, name),
      emailStep('ASK', 'external', { source: 'AI', purpose: 'assessment' }),
    ], { interviewees: { users: [admin], emails: [] } });
    created.push(id);

    await open(page, '/');
    await page.locator(`#gxMacroTiles .gx-tile[data-macro-id="${id}"]`).click();
    await expect(wizard(page)).toBeVisible();
    await wizard(page).getByRole('button', { name: 'Select org unit' }).focus();
    await page.keyboard.press('Enter');
    await pickOrgUnitWithKeyboard(page, 'Dev Seed Org Unit');
    await expect(nextButton(page)).toBeFocused();
    await page.keyboard.press('Enter');

    // recipients: asked, proposed from the interviewees of the macro; one more person typed in
    await expect(wizard(page).locator('.gx-wizard__question')).toContainText('Recipients');
    await expect(wizard(page).locator('.mf-chip')).toHaveCount(1);
    await expectAccessible(page, 'dialog.gx-wizard[open]', 'the recipients page');
    await wizard(page).locator('textarea').fill('Pat Partner <partner@example.org>');
    await nextButton(page).click();

    // the AI text is drafted as soon as the page is shown and can be edited; the example shows the recipient name
    await expect(wizard(page).locator('.gx-wizard__question')).toContainText('E-mail text');
    await expect(wizard(page).locator('input.gx-input')).toHaveValue('Join {assessmentName}');
    await expect(wizard(page).locator('textarea.mf-mail__body')).toHaveValue(/Dear \{recipientName\},/);
    await expect(wizard(page).locator('.mf-mail__examplebody')).toContainText('Dear admin,');
    await expectAccessible(page, 'dialog.gx-wizard[open]', 'the e-mail text page');
    expect(drafts).toBe(1);
    await wizard(page).locator('textarea.mf-mail__body').fill('Dear {recipientName},\n\nplease open {assessmentLink}\n\nThanks, {senderName}');
    await nextButton(page).click();

    await expect(wizard(page)).toContainText('Summary');
    await nextButton(page).click();
    await expect(wizard(page)).toContainText('2 of 2 e-mails were sent.');
    await expect.poll(() => smtp.mails.length).toBe(2);
    const toPat = smtp.mails.find((m) => m.to.includes('partner@example.org'))!;
    expect(toPat.text).toContain('Dear Pat Partner,');
    expect(toPat.text).toContain('Thanks,');
    expect(toPat.text).toContain('Subject: Join ' + name);
  });

  test('wizard: a delivery error after the commit is reported, the assessment exists anyway', async ({ page }) => {
    const name = uniqueName('E2E Macro Mail Down');
    const admin = await adminUserId(page);
    const id = await createMacro(page, name, [
      await createAssessmentStep(page, name),
      emailStep('FIXED', 'external', { source: 'USER', subject: 'Hello', body: 'Link: {assessmentLink}' }),
    ], { interviewees: { users: [admin], emails: [] } });
    created.push(id);
    await smtp.close();
    smtp = await startSmtp();
    await configureSmtp(page, 1);

    await open(page, '/');
    await page.locator(`#gxMacroTiles .gx-tile[data-macro-id="${id}"]`).click();
    await expect(wizard(page)).toBeVisible();
    await wizard(page).getByRole('button', { name: 'Select org unit' }).focus();
    await page.keyboard.press('Enter');
    await pickOrgUnitWithKeyboard(page, 'Dev Seed Org Unit');
    await expect(nextButton(page)).toBeFocused();
    await page.keyboard.press('Enter');
    await nextButton(page).click();

    await expect(wizard(page)).toContainText('0 of 1 e-mails were sent.');
    await expect(wizard(page)).toContainText('These e-mails could not be sent. The assessment was created anyway.');
    await expect(wizard(page).locator('.gx-alert--danger li')).toContainText('admin@example.com');
    await expect(wizard(page).getByRole('link', { name: `${name} Dev Seed Org Unit` })).toBeVisible();
  });
});
