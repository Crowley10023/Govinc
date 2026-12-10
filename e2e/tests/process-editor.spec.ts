import { test, expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { LANGS, THEME_KEY, login, open, settle, uniqueName, untranslatedKeys, watchErrors } from './helpers';

/**
 * CR-006 security process editor. The feature is on by default; the whole file is skipped only when the application runs
 * with APP_PROCESS_ENABLED=false,
 * otherwise the whole file is skipped (the switch is off by default).
 */
const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'];

async function featureOn(page: Page): Promise<boolean> {
  const response = await page.goto('/security-process');
  return !!response && response.status() < 400;
}

async function createProcess(page: Page, name: string): Promise<void> {
  await open(page, '/security-process');
  await page.locator('#processCreateBtn').click();
  const dialog = page.locator('dialog#processDialog');
  await expect(dialog).toHaveJSProperty('open', true);
  await dialog.locator('#processName').fill(name);
  await Promise.all([page.waitForURL(/\/security-process\/\d+$/), dialog.locator('#processSubmit').click()]);
  await expect(page.locator('#peCanvas')).toBeVisible();
  await settle(page);
}

async function connect(page: Page, fromIndex: number, toLabel: string): Promise<void> {
  const item = page.locator('#peOutline > li').nth(fromIndex);
  await item.locator('select').last().selectOption({ label: toLabel });
}

test.describe('11 - security processes (CR-006)', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
    test.skip(!(await featureOn(page)), 'APP_PROCESS_ENABLED is off');
  });

  test('list, create, design, validate, simulate, activate and deactivate a process', async ({ page }) => {
    test.setTimeout(120_000);
    const errors = watchErrors(page);
    const name = uniqueName('E2E process');
    await createProcess(page, name);
    await expect(page.locator('#peTitle')).toHaveText(name);

    // build: trigger -> action (create task) -> end, with the outline (no mouse needed)
    await page.locator('[data-add="TRIGGER"]').click();
    await page.locator('[data-add="ACTION"]').click();
    await page.locator('[data-add="END"]').click();
    await expect(page.locator('#peCanvas .pe-node')).toHaveCount(3);
    await connect(page, 0, 'Action');
    await connect(page, 1, 'End');

    // the action needs a title: fill the properties of the action
    await page.locator('#peOutline > li').nth(1).getByRole('button').first().click();
    const props = page.locator('#peProperties');
    await props.getByLabel('Action', { exact: true }).selectOption({ label: 'Create task' });
    await props.getByLabel('Title', { exact: true }).fill('Follow up {assessment.name}');

    // validate before saving a trigger with a status filter
    await page.locator('#peOutline > li').nth(0).getByRole('button').first().click();
    await props.getByLabel('Event').selectOption({ label: 'Assessment status changed' });
    await props.getByRole('group', { name: 'To status' }).getByLabel('Closed').check();

    await page.locator('#peSave').click();
    await expect(page.locator('#peSave')).toBeDisabled();
    await page.locator('#peValidate').click();
    await expect(page.locator('#peFindings')).toContainText('No findings.');

    // reload keeps the graph
    await page.reload();
    await expect(page.locator('#peCanvas .pe-node')).toHaveCount(3);

    // simulate on the first dev-seed assessment, nothing is written
    await page.locator('#peSimulate').click();
    const sim = page.locator('dialog#peSimDialog');
    await expect(sim).toHaveJSProperty('open', true);
    await expect(sim.locator('#peSimEntity option').first()).toBeAttached();
    await sim.locator('#peSimRun').click();
    await expect(sim.locator('#peSimResult')).toContainText('Result');
    await sim.locator('.gx-modal__foot [data-gx-close]').click();
    await expect(sim).toHaveJSProperty('open', false);

    // activate through the confirm dialog
    await page.locator('#peActivate').click();
    const confirm = page.locator('dialog[aria-labelledby="gxConfirmTitle"]');
    await expect(confirm).toHaveJSProperty('open', true);
    await confirm.getByRole('button', { name: 'Activate' }).click();
    await expect(page.locator('#peNotice')).toContainText('cannot be edited');
    await expect(page.locator('#peDeactivate')).toBeVisible();
    await expect(page.locator('#peDraft')).toBeVisible();

    // a new draft makes it editable again; deactivate the active version
    await page.locator('#peDraft').click();
    await expect(page.locator('#peActivate')).toBeVisible();
    await page.locator('#peDeactivate').click();
    await page.locator('dialog[aria-labelledby="gxConfirmTitle"]').getByRole('button', { name: 'Deactivate' }).click();
    await expect(page.locator('#peSubtitle')).toContainText('Inactive');

    // list shows it
    await open(page, '/security-process');
    await expect(page.locator('#processRows tr', { hasText: name })).toHaveCount(1);
    await page.locator('#processFilter').fill(name);
    await expect(page.locator('#processCount')).toContainText('1 of');
    errors.assert('security process editor');
  });

  test('an invalid process is reported with findings and cannot be activated', async ({ page }) => {
    const name = uniqueName('E2E invalid');
    await createProcess(page, name);
    await page.locator('[data-add="ACTION"]').click();
    await page.locator('#peSave').click();
    await expect(page.locator('#peFindings li button, #peFindings li span').first()).toBeVisible();
    await page.locator('#peActivate').click();
    await expect(page.locator('dialog[aria-labelledby="gxConfirmTitle"]')).toHaveCount(0);
    await expect(page.locator('#peFindings')).not.toContainText('No findings.');
  });

  test('keyboard: focus a step, Alt+arrow moves it, Delete asks for confirmation', async ({ page }) => {
    await createProcess(page, uniqueName('E2E keyboard'));
    await page.locator('[data-add="TRIGGER"]').click();
    const node = page.locator('#peCanvas .pe-node').first();
    await node.focus();
    const before = await node.getAttribute('transform');
    await page.keyboard.press('Alt+ArrowRight');
    await expect(page.locator('#peCanvas .pe-node').first()).not.toHaveAttribute('transform', before!);
    await page.keyboard.press('Delete');
    const confirm = page.locator('dialog[aria-labelledby="gxConfirmTitle"]');
    await expect(confirm).toHaveJSProperty('open', true);
    await page.keyboard.press('Escape');
    await expect(page.locator('#peCanvas .pe-node')).toHaveCount(1);
  });

  test('manual run from the assessment panel shows up in the run log and can be approved', async ({ page }) => {
    test.setTimeout(120_000);
    const name = uniqueName('E2E manual');
    await createProcess(page, name);
    await page.locator('[data-add="TRIGGER"]').click();
    await page.locator('[data-add="ACTION"]').click();
    await page.locator('[data-add="END"]').click();
    await connect(page, 0, 'Action');
    await connect(page, 1, 'End');
    const props = page.locator('#peProperties');
    await page.locator('#peOutline > li').nth(0).getByRole('button').first().click();
    await props.getByLabel('Event').selectOption({ label: 'Started manually' });
    await page.locator('#peOutline > li').nth(1).getByRole('button').first().click();
    await props.getByLabel('Action', { exact: true }).selectOption({ label: 'Create task' });
    await props.getByLabel('Title', { exact: true }).fill('E2E follow up');
    await page.locator('#peSave').click();
    await expect(page.locator('#peSave')).toBeDisabled();
    await page.locator('#peValidate').click();
    await expect(page.locator('#peFindings')).toContainText('No findings.');
    await page.locator('#peActivate').click();
    await page.locator('dialog[aria-labelledby="gxConfirmTitle"]').getByRole('button', { name: 'Activate' }).click();
    await expect(page.locator('#peDeactivate')).toBeVisible();

    await open(page, '/assessment/1');
    const panel = page.locator('#assessmentProcesses');
    await expect(panel).toBeVisible();
    await panel.locator('#assessmentProcessSelect').selectOption({ label: name });
    await panel.locator('#assessmentProcessRun').click();
    const entry = panel.locator('#assessmentProcessRuns li', { hasText: name });
    await expect(entry).toHaveCount(1, { timeout: 15_000 });
    await expect(entry).toContainText('Waiting for approval');

    await entry.getByRole('link').click();
    const dialog = page.locator('dialog#runDialog');
    await expect(dialog).toHaveJSProperty('open', true);
    await expect(dialog.locator('#runApprove')).toBeVisible();
    await dialog.locator('#runApprove').click();
    await expect(dialog.locator('#runDetail')).toContainText('Succeeded', { timeout: 20_000 });
    await expect(dialog.locator('#runApprove')).toBeHidden();

    // clean up: deactivate so the process does not stay active on the shared instance
    await open(page, '/security-process');
    await page.locator('#processRows tr', { hasText: name }).getByRole('link', { name: /Open/ }).click();
    await page.locator('#peDeactivate').click();
    await page.locator('dialog[aria-labelledby="gxConfirmTitle"]').getByRole('button', { name: 'Deactivate' }).click();
    await expect(page.locator('#peSubtitle')).toContainText('Inactive');
  });

  test('run log page opens and the filters work', async ({ page }) => {
    const errors = watchErrors(page);
    await open(page, '/security-process/runs');
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Process runs');
    await page.locator('#runsStatus').selectOption('FAILED');
    await expect(page.locator('#runsCount')).toContainText('runs');
    errors.assert('process runs');
  });

  test('kill switch in the general configuration is stored and shown on the list', async ({ page }) => {
    await open(page, '/config/general');
    const box = page.locator('#processKillSwitch');
    await expect(box).toBeVisible();
    await box.check();
    await page.locator('#saveGeneralConfigBtn').click();
    await expect(page.locator('#processKillState')).toBeVisible();
    await open(page, '/security-process');
    await expect(page.locator('#processKillBanner')).toBeVisible();
    await open(page, '/config/general');
    await page.locator('#processKillSwitch').uncheck();
    await page.locator('#saveGeneralConfigBtn').click();
    await expect(page.locator('#processKillState')).toBeHidden();
    await open(page, '/security-process');
    await expect(page.locator('#processKillBanner')).toBeHidden();
  });

  for (const theme of ['light', 'dark'] as const) {
    test(`pages have no serious or critical axe violations (${theme})`, async ({ page }) => {
      test.setTimeout(120_000);
      await page.addInitScript(([key, value]) => localStorage.setItem(key, value), [THEME_KEY, theme]);
      await createProcess(page, uniqueName('E2E axe'));
      await page.locator('[data-add="TRIGGER"]').click();
      await page.locator('[data-add="ACTION"]').click();
      await page.locator('#peSave').click();
      const editor = page.url();
      const violations: string[] = [];
      for (const path of ['/security-process', editor, '/security-process/runs']) {
        await open(page, path.replace(/^https?:\/\/[^/]+/, ''));
        await settle(page);
        const results = await new AxeBuilder({ page }).withTags(WCAG_TAGS).analyze();
        for (const v of results.violations.filter((x) => x.impact === 'serious' || x.impact === 'critical')) {
          violations.push(`${path} [${theme}] ${v.id}: ${v.nodes.slice(0, 3).map((n) => n.target.join(' ')).join('; ')}`);
        }
      }
      expect(violations).toEqual([]);
    });
  }

  test('no untranslated keys on the process pages in all languages', async ({ page }) => {
    test.setTimeout(120_000);
    await createProcess(page, uniqueName('E2E i18n'));
    await page.locator('[data-add="TRIGGER"]').click();
    await page.locator('[data-add="ACTION"]').click();
    await page.locator('#peSave').click();
    const editor = new URL(page.url()).pathname;
    try {
      for (const lang of LANGS) {
        await page.goto(`${editor}?lang=${lang}`);
        await settle(page);
        await page.locator('#peOutline > li').first().getByRole('button').first().click();
        expect(await untranslatedKeys(page), `editor ${lang}`).toEqual([]);
        for (const path of ['/security-process', '/security-process/runs']) {
          await page.goto(`${path}?lang=${lang}`);
          await settle(page);
          expect(await untranslatedKeys(page), `${path} ${lang}`).toEqual([]);
        }
      }
    } finally {
      await page.goto('/?lang=en');
    }
  });
});
