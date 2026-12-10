import { test, expect, Page } from '@playwright/test';
import {
  MacroField, NO_OPTIONALS, apiCall, createMacro, deleteLeftoverMacros, deleteMacros, devSeedMacro, login, lookupId, macroAssessmentStep, macroUrlStep,
  open, settle, uniqueName, watchErrors, expectNoHorizontalOverflow,
} from './helpers';

/** The wizard dialog and its parts. */
const wizard = (page: Page) => page.locator('dialog.gx-wizard[open]');
const nextButton = (page: Page) => wizard(page).locator('.gx-modal__foot .gx-btn--primary');
const progress = (page: Page) => wizard(page).locator('.gx-wizard__progress');

/** Creates a security catalog through the form and returns its name. */
async function createCatalog(page: Page): Promise<string> {
  const name = uniqueName('E2E Macro Catalog');
  await open(page, '/security-catalog/create');
  await page.locator('#name').fill(name);
  await page.locator('#description').fill('macro test');
  await page.locator('#revision').fill('1');
  await page.locator('#maturityModelId').selectOption({ index: 1 });
  await page.locator('form.gx-form button[type="submit"]').click();
  await page.waitForURL('**/security-catalog/list');
  return name;
}

async function deleteCatalog(page: Page, name: string): Promise<void> {
  await open(page, '/security-catalog/list');
  await page.locator('tr', { hasText: name }).locator('[data-gx-delete]').click();
  await page.locator('#deleteDialogConfirm').click();
  await expect(page.locator('tr', { hasText: name })).toHaveCount(0);
}

/** Moves the focus in the org unit picker with the arrow keys until the row with the text is focused, then selects it. */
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

test.describe('CR-007 point 1 - macros', () => {
  const created: number[] = [];

  test.beforeEach(async ({ page }) => {
    await login(page);
    await deleteLeftoverMacros(page);
  });

  test.afterEach(async ({ page }) => {
    await deleteMacros(page, created);
  });

  /* ---------------------------------------------------------------- manage */

  test('manage: create through the editor with two steps, save, reload, try and delete', async ({ page }) => {
    // the first save is refused on purpose (HTTP 422, shown in the page): that is not an error of the page
    const errors = watchErrors(page, [/status of 422/]);
    const name = uniqueName('E2E Macro Editor');
    await open(page, '/macros/new');
    await expect(page.locator('#macroEditorTitle')).toHaveText('New macro');
    await expect(page.locator('#macroForm')).toBeVisible();

    // a direct link step needs an earlier "Create assessment" step; "Try" needs a saved macro
    await expect(page.locator('#macroAddType option[value="CREATE_DIRECT_URL"]')).toBeDisabled();
    await expect(page.locator('#macroTryBtn')).toBeDisabled();

    // server side validation: no name, no step
    await page.locator('#macroSaveBtn').click();
    await expect(page.locator('#macroIssues')).toBeVisible();
    await expect(page.locator('#macroNameError')).toBeVisible();
    await expect(page.locator('#macroName')).toHaveAttribute('aria-invalid', 'true');

    await page.locator('#macroName').fill(name);
    await page.locator('#macroDescription').fill('Created by the e2e suite');
    await page.locator('#macroIcon').selectOption('shield');
    await page.locator('#macroAddBtn').click();
    const steps = page.locator('#macroSteps > li');
    await expect(steps).toHaveCount(1);
    const first = steps.nth(0);
    await expect(first.locator('.me-step__title')).toHaveText('Step 1: Create assessment');

    const field = (step: ReturnType<Page['locator']>, name: string) => step.locator(`.me-field[data-field="${name}"]`);
    await field(first, 'name').locator('select').first().selectOption('FIXED');
    await field(first, 'name').locator('.me-field__value input').fill(`${name} {year}`);
    await field(first, 'catalog').locator('select').first().selectOption('FIXED');
    await field(first, 'catalog').locator('.me-field__value select').selectOption({ label: 'Dev Seed Catalog' });
    // a compliance check can only be preset when the catalog is fixed too: the option is available now ...
    await expect(field(first, 'complianceCheck').locator('select').first().locator('option[value="FIXED"]')).toBeEnabled();
    // ... and the org unit is asked in the wizard
    await expect(field(first, 'orgUnit').locator('select').first()).toHaveValue('ASK');

    await expect(page.locator('#macroAddType option[value="CREATE_DIRECT_URL"]')).toBeEnabled();
    await page.locator('#macroAddType').selectOption('CREATE_DIRECT_URL');
    await page.locator('#macroAddBtn').click();
    await expect(steps).toHaveCount(2);
    const second = steps.nth(1);
    await field(second, 'expiryDays').locator('select').first().selectOption('FIXED');
    await field(second, 'expiryDays').locator('.me-field__value input').fill('14');

    // the direct link step cannot move above the step it needs
    await expect(second.getByRole('button', { name: /Move step 2 .* up/ })).toBeDisabled();
    await expect(first.getByRole('button', { name: /Move step 1 .* down/ })).toBeDisabled();

    await page.locator('#macroSaveBtn').click();
    await expect(page.locator('#macroEditorTitle')).toHaveText('Edit macro');
    await expect(page).toHaveURL(/\/macros\/(\d+)$/);
    const id = Number(/\/macros\/(\d+)$/.exec(page.url())![1]);
    created.push(id);
    await expect(page.locator('#macroTryBtn')).toBeEnabled();

    // reload: everything was stored
    await page.reload();
    await expect(page.locator('#macroForm')).toBeVisible();
    await expect(page.locator('#macroName')).toHaveValue(name);
    await expect(page.locator('#macroIcon')).toHaveValue('shield');
    await expect(steps).toHaveCount(2);
    const catalogId = await lookupId(page, 'catalogs', 'Dev Seed Catalog');
    await expect(field(steps.nth(0), 'catalog').locator('.me-field__value select')).toHaveValue(String(catalogId));
    await expect(field(steps.nth(1), 'expiryDays').locator('.me-field__value input')).toHaveValue('14');
    await expect(field(steps.nth(0), 'orgUnit').locator('.me-field__value')).toBeHidden();

    // try: the wizard runs in preview mode
    await page.locator('#macroTryBtn').click();
    await expect(wizard(page)).toBeVisible();
    await expect(wizard(page).locator('.gx-modal__title')).toHaveText(`Try: ${name}`);
    await expect(progress(page)).toContainText('Step 1 of');
    await page.keyboard.press('Escape');
    await expect(wizard(page)).toHaveCount(0);

    // the list shows it
    await open(page, `/macros?q=${encodeURIComponent(name)}`);
    const row = page.locator('#macroRows tr', { hasText: name });
    await expect(row).toHaveCount(1);
    await expect(row.locator('td').nth(1)).toHaveText('2');
    await expect(row).toContainText('Active');
    await expect(row).toContainText('Valid');

    // delete asks for a confirmation
    await row.locator('[data-macro-delete]').click();
    const confirm = page.locator('dialog.gx-modal[open]');
    await expect(confirm).toContainText(name);
    await confirm.getByRole('button', { name: 'Cancel' }).click();
    await expect(row).toHaveCount(1);
    await row.locator('[data-macro-delete]').click();
    await page.locator('dialog.gx-modal[open]').getByRole('button', { name: 'Delete' }).click();
    await expect(row).toHaveCount(0);
    created.splice(created.indexOf(id), 1);
    errors.assert('/macros');
  });

  test('editor: the pickers of the create form (org unit, users), dependent presets and a saved preset round trip', async ({ page }) => {
    const errors = watchErrors(page);
    const name = uniqueName('E2E Macro Pickers');
    await open(page, '/macros/new');
    await page.locator('#macroName').fill(name);
    await page.locator('#macroAddBtn').click();
    const step = page.locator('#macroSteps > li').first();
    const field = (field: string) => step.locator(`.me-field[data-field="${field}"]`);

    // the compliance check depends on the catalog: no preset without a catalog preset
    await expect(field('complianceCheck').locator('select').first().locator('option[value="FIXED"]')).toBeDisabled();
    await expect(field('complianceCheck').locator('select').first().locator('option[value="DEFAULT"]')).toBeDisabled();
    await field('catalog').locator('select').first().selectOption('DEFAULT');
    await field('catalog').locator('.me-field__value select').selectOption({ label: 'Dev Seed Catalog' });
    await expect(field('complianceCheck').locator('select').first().locator('option[value="DEFAULT"]')).toBeEnabled();
    await expect(field('complianceCheck').locator('select').first().locator('option[value="FIXED"]')).toBeDisabled();
    // fixing the catalog allows a fixed compliance check
    await field('catalog').locator('select').first().selectOption('FIXED');
    await expect(field('complianceCheck').locator('select').first().locator('option[value="FIXED"]')).toBeEnabled();

    await field('name').locator('select').first().selectOption('FIXED');
    await field('name').locator('.me-field__value input').fill(`${name} {orgUnit}`);

    // org unit: the picker dialog of the create assessment form
    await field('orgUnit').locator('select').first().selectOption('FIXED');
    await field('orgUnit').getByRole('button', { name: 'Select org unit' }).click();
    await page.locator('dialog#macroOrgUnitModal .gx-orgpicker__select', { hasText: 'Dev Seed Org Unit' }).click();
    await expect(field('orgUnit')).toContainText('Selected: Dev Seed Org Unit');

    // users: the user picker, local users only
    await field('users').locator('select').first().selectOption('DEFAULT');
    await field('users').getByRole('button', { name: 'Add users' }).click();
    const picker = page.locator('dialog#macroUserPicker');
    await picker.locator('[data-up-filter]').fill('admin');
    await picker.getByRole('checkbox', { name: /Select admin/ }).check();
    await picker.locator('[data-up-confirm]').click();
    await expect(field('users').locator('.mf-chip')).toHaveCount(1);

    await page.locator('#macroSaveBtn').click();
    await expect(page).toHaveURL(/\/macros\/\d+$/);
    created.push(Number(/\/macros\/(\d+)$/.exec(page.url())![1]));

    await page.reload();
    await expect(field('orgUnit')).toContainText('Selected: Dev Seed Org Unit');
    await expect(field('users').locator('.mf-chip')).toContainText('admin');
    await expect(field('users').locator('select').first()).toHaveValue('DEFAULT');
    await expect(field('catalog').locator('select').first()).toHaveValue('FIXED');
    errors.assert('/macros/{id}');
  });

  test('manage: the list filters, sorts and shows an empty result; the navigation entry is in the Assessments section', async ({ page }) => {
    const stamp = uniqueName('E2E Macro List');
    const catalog = await lookupId(page, 'catalogs', 'Dev Seed Catalog');
    const one = [macroAssessmentStep({ name: { mode: 'ASK' }, catalog: { mode: 'FIXED', value: catalog }, orgUnit: { mode: 'ASK' } })];
    created.push(await createMacro(page, `${stamp} Alpha`, one));
    created.push(await createMacro(page, `${stamp} Beta`, one, { active: false }));
    created.push(await createMacro(page, `${stamp} Gamma`, [...one, macroUrlStep(5)]));

    await open(page, `/macros?q=${encodeURIComponent(stamp)}`);
    const rows = page.locator('#macroRows tr');
    await expect(rows).toHaveCount(3);
    await expect(page.locator('#macroCount')).toHaveText(/3 of \d+ macros/);
    await expect(page.locator('#macroTable thead th').first()).toHaveAttribute('aria-sort', 'ascending');
    await expect(rows.first()).toContainText('Alpha');

    await page.locator('#macroStateFilter').selectOption('INACTIVE');
    await expect(rows).toHaveCount(1);
    await expect(rows.first()).toContainText('Beta');
    await expect(rows.first()).toContainText('Inactive');
    await page.locator('#macroStateFilter').selectOption('');

    // sort by number of steps (descending on the second click)
    const stepsHeader = page.getByRole('columnheader', { name: 'Steps' });
    await stepsHeader.getByRole('button').click();
    await stepsHeader.getByRole('button').click();
    await expect(stepsHeader).toHaveAttribute('aria-sort', 'descending');
    await expect(rows.first()).toContainText('Gamma');

    await page.locator('#macroFilter').fill(`${stamp} nothing like this`);
    await expect(page.locator('#macroNoMatch')).toBeVisible();
    await expect(rows).toHaveCount(0);
    await page.locator('#macroNoMatchReset').click();
    await expect(page.locator('#macroFilter')).toHaveValue('');
    await expect(page.locator('#macroNoMatch')).toBeHidden();

    // navigation: Assessments section, current page marked
    const nav = page.getByRole('navigation', { name: 'Main navigation' });
    await expect(nav.locator('a[href="/macros"]').first()).toHaveAttribute('aria-current', 'page');
  });

  /* ---------------------------------------------------------------- landing page */

  test('landing page: the Macros section sits above "My tasks", is hidden without macros and shows the tiles', async ({ page }) => {
    const errors = watchErrors(page);
    const visible = await apiCall(page, 'GET', '/api/macros/visible');
    test.skip(visible.body.length > 0, 'other macros exist on this instance');

    await open(page, '/');
    await expect(page.locator('#gxMacros')).toHaveCount(0);

    const name = uniqueName('E2E Macro Tile');
    created.push(await devSeedMacro(page, name));
    await open(page, '/');
    const section = page.locator('#gxMacros');
    await expect(section).toBeVisible();
    await expect(section.getByRole('heading', { level: 2 })).toHaveText('Macros');
    await expect(section.locator('.gx-tile', { hasText: name })).toBeVisible();
    await expect(section.locator('.gx-tile', { hasText: name })).toContainText(`Description of ${name}`);
    await expect(section.getByRole('link', { name: 'Manage macros' })).toHaveAttribute('href', '/macros');
    const macroTop = (await section.boundingBox())!.y;
    const tasksTop = (await page.locator('#gxTasksTitle').boundingBox())!.y;
    expect(macroTop, 'Macros above My tasks').toBeLessThan(tasksTop);
    errors.assert('/');
  });

  test('landing page: customise the selection and the order; new macros are announced in the dialog; reset', async ({ page }) => {
    const errors = watchErrors(page);
    const stamp = uniqueName('E2E Macro Pick');
    const catalog = await lookupId(page, 'catalogs', 'Dev Seed Catalog');
    const one = [macroAssessmentStep({ name: { mode: 'ASK' }, catalog: { mode: 'FIXED', value: catalog }, orgUnit: { mode: 'ASK' } })];
    created.push(await createMacro(page, `${stamp} A`, one));
    created.push(await createMacro(page, `${stamp} B`, one));
    // start from the default selection of this user
    expect((await apiCall(page, 'DELETE', '/api/me/landing-macros')).status).toBe(200);

    await open(page, '/');
    const tiles = page.locator('#gxMacroTiles .gx-tile');
    await expect(tiles.filter({ hasText: stamp })).toHaveCount(2);

    await page.locator('#gxMacrosCustomise').click();
    const dialog = page.locator('dialog[aria-labelledby="gxMacroCustomiseTitle"]');
    await expect(dialog).toBeVisible();
    await expect(dialog.getByRole('heading', { name: 'Customise macros' })).toBeVisible();
    await expect(dialog.locator('.gx-alert')).toHaveCount(0);
    const rows = dialog.locator('.mc-row');
    const mine = rows.filter({ hasText: stamp });
    await expect(mine).toHaveCount(2);
    await expect(mine.first()).toContainText(`${stamp} A`);

    // order with the keyboard-reachable buttons, announced in a live region
    await mine.nth(0).getByRole('button', { name: `Move ${stamp} A down` }).click();
    await expect(dialog.locator('[role="status"].gx-sr-only')).toContainText(`${stamp} A moved to position`);
    await expect(rows.filter({ hasText: stamp }).first()).toContainText(`${stamp} B`);
    await mine.filter({ hasText: `${stamp} A` }).getByRole('checkbox').uncheck();
    await dialog.getByRole('button', { name: 'Save' }).click();
    await expect(dialog).toHaveCount(0);
    await expect(tiles.filter({ hasText: stamp })).toHaveCount(1);
    await expect(tiles.filter({ hasText: `${stamp} B` })).toHaveCount(1);

    // persisted for this user
    await page.reload();
    await expect(page.locator('#gxMacroTiles .gx-tile').filter({ hasText: stamp })).toHaveCount(1);

    // a macro created later is announced, not added
    created.push(await createMacro(page, `${stamp} C`, one));
    await page.reload();
    await expect(page.locator('#gxMacroTiles .gx-tile').filter({ hasText: `${stamp} C` })).toHaveCount(0);
    await page.locator('#gxMacrosCustomise').click();
    await expect(dialog.locator('.gx-alert')).toContainText('1 new macro(s) available');
    await expect(dialog.locator('.mc-row', { hasText: `${stamp} C` })).toContainText('New');

    await dialog.getByRole('button', { name: 'Reset to default' }).click();
    await expect(dialog).toHaveCount(0);
    await expect(page.locator('#gxMacroTiles .gx-tile').filter({ hasText: stamp })).toHaveCount(3);
    errors.assert('/ customise');
  });

  /* ---------------------------------------------------------------- wizard */

  test('wizard: a keyboard-only run (Enter through all steps), Shift+Enter back, Esc asks before discarding, result page', async ({ page, context }) => {
    const errors = watchErrors(page);
    await context.grantPermissions(['clipboard-read', 'clipboard-write']);
    const name = uniqueName('E2E Macro Keys');
    const id = await devSeedMacro(page, name);
    created.push(id);
    await open(page, '/');
    const tile = page.locator(`#gxMacroTiles .gx-tile[data-macro-id="${id}"]`);
    await tile.focus();
    await page.keyboard.press('Enter');

    // step 1: the focus is on the field; Enter opens the picker, Enter selects, the focus moves to "Next"
    await expect(wizard(page)).toBeVisible();
    await expect(progress(page)).toHaveText('Step 1 of 4: Organizational unit');
    await expect(wizard(page).locator('.gx-wizard__question')).toContainText('Organizational unit');
    const orgButton = wizard(page).getByRole('button', { name: 'Select org unit' });
    await expect(orgButton).toBeFocused();

    // validation per step with the message of the server: nothing selected yet
    await page.keyboard.press('Enter');
    await pickOrgUnitWithKeyboard(page, 'Dev Seed Org Unit');
    await expect(nextButton(page)).toBeFocused();
    await expect(wizard(page)).toContainText('Selected: Dev Seed Org Unit');

    // Esc with an entry asks for a confirmation; "Keep editing" stays in the wizard
    await page.keyboard.press('Escape');
    const discard = page.locator('dialog.gx-modal[open]').last();
    await expect(discard).toContainText('Cancel the macro?');
    await discard.getByRole('button', { name: 'Keep editing' }).click();
    await expect(wizard(page)).toBeVisible();
    await expect(wizard(page)).toContainText('Selected: Dev Seed Org Unit');

    // step 2: the name (default with placeholders), Enter accepts; Shift+Enter goes back and keeps the answer
    await page.keyboard.press('Enter');
    await expect(progress(page)).toHaveText('Step 2 of 4: Assessment name');
    const nameInput = wizard(page).getByRole('textbox', { name: 'Assessment name' });
    await expect(nameInput).toBeFocused();
    await expect(nameInput).toHaveValue(`${name} {year} {orgUnit}`);
    await page.keyboard.press('Shift+Enter');
    await expect(progress(page)).toContainText('Step 1 of 4');
    await expect(wizard(page)).toContainText('Selected: Dev Seed Org Unit');
    await nextButton(page).focus();
    await page.keyboard.press('Enter');
    await expect(progress(page)).toContainText('Step 2 of 4');
    await page.keyboard.press('Enter');

    // step 3: a switch, Enter continues
    await expect(progress(page)).toContainText('Step 3 of 4');
    const guide = wizard(page).getByRole('checkbox');
    await expect(guide).toBeFocused();
    await expect(guide).not.toBeChecked();
    await page.keyboard.press('Space');
    await expect(guide).toBeChecked();
    await page.keyboard.press('Enter');

    // summary: all values, fixed ones included; Enter on "Create"
    await expect(progress(page)).toHaveText('Step 4 of 4: Summary');
    const resolved = `${name} ${new Date().getFullYear()} Dev Seed Org Unit`;
    const summary = wizard(page);
    await expect(summary).toContainText(resolved);
    await expect(summary).toContainText('Dev Seed Catalog');
    await expect(summary.locator('.gx-badge', { hasText: 'Fixed' }).first()).toBeVisible();
    await expect(summary).toContainText('Validity in days');
    await expect(nextButton(page)).toBeFocused();
    await expect(nextButton(page)).toHaveText('Create');
    await page.keyboard.press('Enter');

    // result: links to the assessment and the direct URL with a copy button
    await expect(wizard(page).getByRole('heading', { name: 'The macro has finished' })).toBeVisible();
    const assessmentLink = wizard(page).getByRole('link', { name: resolved });
    await expect(assessmentLink).toHaveAttribute('href', /^\/assessment\/\d+$/);
    const urlField = wizard(page).getByLabel('Direct link');
    await expect(urlField).toHaveValue(/\/assessment-direct\//);
    await wizard(page).getByRole('button', { name: 'Copy link' }).click();
    await expect(page.locator('.gx-toast')).toContainText('copied');
    expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(await urlField.inputValue());
    await expect(wizard(page)).toContainText('Valid until');

    const href = await assessmentLink.getAttribute('href');
    await wizard(page).locator('.gx-modal__foot').getByRole('button', { name: 'Close' }).click();
    await expect(wizard(page)).toHaveCount(0);
    await open(page, href!);
    await expect(page.locator('h1').first()).toContainText(resolved);
    errors.assert('keyboard run');
  });

  test('wizard: validation per step shows the server message and stays on the page; Esc closes without entries', async ({ page }) => {
    const name = uniqueName('E2E Macro Validate');
    const id = await devSeedMacro(page, name);
    created.push(id);
    await open(page, '/macros');
    await page.locator('#macroRows tr', { hasText: name }).locator('[data-macro-try]').click();
    await expect(wizard(page)).toBeVisible();
    await expect(wizard(page).getByRole('heading', { level: 2 })).toHaveText(`Try: ${name}`);

    // required org unit: Enter without an answer
    await page.keyboard.press('Shift+Enter');
    await expect(progress(page)).toContainText('Step 1 of 4');
    await nextButton(page).focus();
    await page.keyboard.press('Enter');
    const error = wizard(page).locator('.gx-field-error[role="alert"]:not([hidden])');
    await expect(error).toBeVisible();
    await expect(error).not.toBeEmpty();
    await expect(progress(page)).toContainText('Step 1 of 4');

    // nothing entered: Esc closes at once, no confirmation
    await page.keyboard.press('Escape');
    await expect(wizard(page)).toHaveCount(0);
    await expect(page.locator('dialog.gx-modal[open]')).toHaveCount(0);
  });

  test('wizard: the user picker adds users as removable chips; the local users only (no corporate directory)', async ({ page }) => {
    const errors = watchErrors(page);
    const name = uniqueName('E2E Macro Users');
    const catalog = await lookupId(page, 'catalogs', 'Dev Seed Catalog');
    const unit = await lookupId(page, 'orgUnits', 'Dev Seed Org Unit');
    const id = await createMacro(page, name, [macroAssessmentStep({
      ...NO_OPTIONALS,
      users: { mode: 'ASK' },
      name: { mode: 'FIXED', value: `${name} users` },
      catalog: { mode: 'FIXED', value: catalog },
      orgUnit: { mode: 'FIXED', value: unit },
      guideVisibleInDirect: { mode: 'FIXED' },
    })]);
    created.push(id);
    await open(page, '/');
    await page.locator(`#gxMacroTiles .gx-tile[data-macro-id="${id}"]`).click();
    await expect(progress(page)).toHaveText('Step 1 of 2: Assigned users');
    const add = wizard(page).getByRole('button', { name: 'Add users' });
    await expect(add).toBeFocused();
    await expect(wizard(page)).toContainText('No users selected');

    await page.keyboard.press('Enter');
    const picker = page.locator('dialog#macroUserPicker');
    await expect(picker).toHaveJSProperty('open', true);
    await expect(picker.locator('[data-up-tab="corp"]')).toBeHidden();
    await picker.locator('[data-up-filter]').fill('admin');
    await picker.getByRole('checkbox', { name: /Select admin/ }).check();
    await picker.locator('[data-up-confirm]').click();
    await expect(picker).toHaveJSProperty('open', false);
    await expect(wizard(page)).toContainText('1 selected');
    await expect(wizard(page).locator('.mf-chip')).toHaveCount(1);
    await expect(nextButton(page)).toBeFocused();

    // a chip can be removed again; the summary shows the users
    await wizard(page).getByRole('button', { name: /^Remove admin/ }).click();
    await expect(wizard(page).locator('.mf-chip')).toHaveCount(0);
    await add.click();
    await picker.locator('[data-up-filter]').fill('admin');
    await picker.getByRole('checkbox', { name: /Select admin/ }).check();
    await picker.locator('[data-up-confirm]').click();
    await nextButton(page).focus();
    await page.keyboard.press('Enter');
    await expect(progress(page)).toHaveText('Step 2 of 2: Summary');
    await expect(wizard(page)).toContainText('Assigned users');
    await expect(wizard(page)).toContainText('admin');
    await page.keyboard.press('Escape');
    await expect(page.locator('dialog.gx-modal[open]').last()).toContainText('Cancel the macro?');
    await page.locator('dialog.gx-modal[open]').last().getByRole('button', { name: 'Discard answers' }).click();
    await expect(wizard(page)).toHaveCount(0);
    errors.assert('user picker');
  });

  test('wizard: a run that the server refuses creates nothing and says so (deleted catalog, failing step)', async ({ page }) => {
    const stamp = uniqueName('E2E Macro Rollback');
    const catalogName = await createCatalog(page);
    const unit = await lookupId(page, 'orgUnits', 'Dev Seed Org Unit');
    const dev = await lookupId(page, 'catalogs', 'Dev Seed Catalog');
    const temp = await lookupId(page, 'catalogs', catalogName);
    const everything = { ...NO_OPTIONALS, guideVisibleInDirect: { mode: 'FIXED' } as MacroField, orgUnit: { mode: 'FIXED', value: unit } as MacroField };
    const first = macroAssessmentStep({ ...everything, name: { mode: 'FIXED', value: `${stamp} A` }, catalog: { mode: 'FIXED', value: dev } });
    const second = macroAssessmentStep({ ...everything, name: { mode: 'FIXED', value: `${stamp} B` }, catalog: { mode: 'FIXED', value: temp } });
    const macro = await createMacro(page, stamp, [first, second]);
    created.push(macro);

    const assessmentsNamed = async () => {
      const response = await page.request.get('/assessment/list');
      return ((await response.text()).match(new RegExp(stamp, 'g')) ?? []).length;
    };
    expect(await assessmentsNamed()).toBe(0);

    await open(page, '/');
    await page.locator(`#gxMacroTiles .gx-tile[data-macro-id="${macro}"]`).click();
    await expect(progress(page)).toHaveText('Step 1 of 1: Summary');
    await expect(wizard(page)).toContainText(`${stamp} A`);
    await expect(wizard(page)).toContainText(`${stamp} B`);

    // the server fails in the second step (HTTP 500): the message of the server is shown, the wizard stays open
    await page.route(`**/api/macros/${macro}/run`, (route) => route.fulfill({
      status: 500,
      contentType: 'application/json',
      body: JSON.stringify({ key: 'macro.error.stepFailed', message: 'Step 2 (Create assessment) failed. Nothing was created.', issues: [] }),
    }));
    await nextButton(page).click();
    await expect(wizard(page).locator('.gx-alert--danger')).toContainText('Step 2 (Create assessment) failed. Nothing was created.');
    await expect(nextButton(page)).toBeEnabled();
    await page.unroute(`**/api/macros/${macro}/run`);
    expect(await assessmentsNamed()).toBe(0);

    // the catalog of the second step disappears while the wizard is open: the run is refused and nothing of step 1 is created
    const other = await page.context().newPage();
    await deleteCatalog(other, catalogName);
    await other.close();
    await nextButton(page).click();
    await expect(wizard(page).getByRole('alert')).toContainText(/invalid|no longer exists/i);
    await expect(wizard(page).locator('.gx-modal__title')).toHaveText('The macro cannot be started');
    expect(await assessmentsNamed()).toBe(0);
  });

  /* ---------------------------------------------------------------- invalid macros */

  test('invalid macro: hidden on the landing page, marked with the reason for managers, refused when run', async ({ page }) => {
    const visible = await apiCall(page, 'GET', '/api/macros/visible');
    test.skip(visible.body.length > 0, 'other macros exist on this instance');
    const catalogName = await createCatalog(page);
    const temp = await lookupId(page, 'catalogs', catalogName);
    const name = uniqueName('E2E Macro Invalid');
    const id = await createMacro(page, name, [macroAssessmentStep({ name: { mode: 'ASK' }, catalog: { mode: 'FIXED', value: temp }, orgUnit: { mode: 'ASK' } })]);
    created.push(id);
    await deleteCatalog(page, catalogName);

    await open(page, '/');
    await expect(page.locator('#gxMacros')).toHaveCount(0);

    await open(page, `/macros?q=${encodeURIComponent(name)}`);
    const row = page.locator('#macroRows tr', { hasText: name });
    await expect(row).toContainText('Invalid');
    await expect(row.locator('.me-issues li').first()).toBeVisible();
    await page.locator('#macroStateFilter').selectOption('INVALID');
    await expect(row).toHaveCount(1);

    await open(page, `/macros/${id}`);
    await expect(page.locator('#macroValidity')).toBeVisible();
    await expect(page.locator('#macroValidityList li').first()).toBeVisible();

    // running is refused (the wizard of the manager says why)
    await page.locator('#macroTryBtn').click();
    await expect(wizard(page).getByRole('alert')).toBeVisible();
    await expect(wizard(page).locator('.gx-modal__title')).toHaveText('The macro cannot be started');
    expect((await apiCall(page, 'POST', `/api/macros/${id}/run`, { answers: {} })).status).toBe(409);
  });

  /* ---------------------------------------------------------------- rights */

  test('rights: the manager API and pages are closed to other roles (local user with the role Assessor)', async ({ browser, page, baseURL }) => {
    const user = process.env.E2E_ASSESSOR_USER;
    const password = process.env.E2E_ASSESSOR_PASSWORD;
    test.skip(!user || !password, 'needs a local user: start the instance with USERS="{admin:\'admin,admin@example.com\', <user>:\'<password>\'}" and set E2E_ASSESSOR_USER / E2E_ASSESSOR_PASSWORD (README)');

    // the application user (role Assessor) behind the local login
    await open(page, '/users');
    if ((await page.locator('tbody tr', { hasText: `${user}@local` }).count()) === 0) {
      await open(page, '/users/new');
      await page.locator('#firstName').fill(user!);
      await page.locator('#email').fill(`${user}@local`);
      await page.locator('#role').selectOption('ASSESSOR');
      await page.locator('#userForm button[type="submit"]').click();
      await page.waitForURL(/\/users\/?$/);
    }
    const catalog = await lookupId(page, 'catalogs', 'Dev Seed Catalog');
    const id = await createMacro(page, uniqueName('E2E Macro Rights'), [macroAssessmentStep({ name: { mode: 'ASK' }, catalog: { mode: 'FIXED', value: catalog }, orgUnit: { mode: 'ASK' } })]);
    created.push(id);

    const context = await browser.newContext({ baseURL: baseURL!, viewport: { width: 1440, height: 900 } });
    const assessor = await context.newPage();
    try {
      await assessor.goto('/login?lang=en');
      await assessor.locator('#username').fill(user!);
      await assessor.locator('#password').fill(password!);
      await assessor.locator('form.gx-form button[type="submit"]').click();
      await assessor.waitForURL((url) => !url.pathname.startsWith('/login'));
      await assessor.goto('/?lang=en');

      // no section, no navigation entry
      await expect(assessor.locator('#gxMacros')).toHaveCount(0);
      await expect(assessor.locator('a[href="/macros"]')).toHaveCount(0);
      // pages and API
      await assessor.goto('/macros');
      await expect(assessor.locator('#macroTable')).toHaveCount(0);
      expect((await apiCall(assessor, 'GET', '/api/macros')).status).toBe(403);
      expect((await apiCall(assessor, 'GET', `/api/macros/${id}`)).status).toBe(403);
      expect((await apiCall(assessor, 'GET', '/api/macros/visible')).body).toEqual([]);
      for (const path of [`/api/macros/${id}/wizard`, `/api/macros/${id}/run`]) {
        const result = await apiCall(assessor, path.endsWith('run') ? 'POST' : 'GET', path, path.endsWith('run') ? { answers: {} } : undefined);
        expect(result.status, path).toBe(403);
      }
    } finally {
      await context.close();
    }
  });

  /* ---------------------------------------------------------------- layout */

  test('layout: the wizard is a full page on small screens; the pages do not overflow at 320 px', async ({ page }) => {
    const name = uniqueName('E2E Macro Small');
    const id = await devSeedMacro(page, name);
    created.push(id);
    await page.setViewportSize({ width: 320, height: 640 });
    for (const path of ['/macros', `/macros/${id}`, '/']) {
      await open(page, path);
      await settle(page);
      await expectNoHorizontalOverflow(page, path);
    }
    await open(page, '/');
    await page.locator(`#gxMacroTiles .gx-tile[data-macro-id="${id}"]`).click();
    await expect(wizard(page)).toBeVisible();
    const box = (await wizard(page).boundingBox())!;
    expect(box.width, 'wizard width').toBeGreaterThanOrEqual(319);
    expect(box.height, 'wizard height').toBeGreaterThanOrEqual(639);
    await expectNoHorizontalOverflow(page, 'wizard');
    await page.keyboard.press('Escape');
  });
});
