import { test, expect, Page } from '@playwright/test';
import { login, open, uniqueName, watchErrors } from './helpers';

async function createOrgUnit(page: Page, name: string): Promise<void> {
  await open(page, '/orgunits/create');
  await page.locator('#name').fill(name);
  await page.locator('form.gx-form button[type="submit"]').click();
  await page.waitForURL(/\/orgunits\/(list|edit)|\/orgunits\/?$/);
}

async function createTeamLeader(page: Page, name: string, email: string, units: string[]): Promise<void> {
  await open(page, '/users/new');
  await page.locator('#firstName').fill(name);
  await page.locator('#email').fill(email);
  await page.locator('#role').selectOption('ORGANISATION_TEAM_LEADER');
  await expect(page.locator('#orgUnitSection')).toBeVisible();
  for (const unit of units) {
    await page.locator('#leadOrgUnitList label', { hasText: unit }).locator('input').check();
  }
  await page.locator('#userForm button[type="submit"]').click();
  await page.waitForURL(/\/users\/?$/);
}

test.describe('CR-007 point 9 - team leader of several organisation units', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('lead units are editable on create and edit; a unit of another leader is taken over after a confirmation', async ({ page }) => {
    const errors = watchErrors(page);
    const stamp = uniqueName('E2E TL');
    const unitA = `${stamp} unit A`;
    const unitB = `${stamp} unit B`;
    const unitC = `${stamp} unit C`;
    for (const unit of [unitA, unitB, unitC]) {
      await createOrgUnit(page, unit);
    }

    const firstEmail = `e2e-tl-1-${Date.now()}@example.com`;
    const secondEmail = `e2e-tl-2-${Date.now()}@example.com`;
    await createTeamLeader(page, `${stamp} first`, firstEmail, [unitA, unitB]);

    // the second leader takes unit B over: the form asks for a confirmation that names the unit and its current leader
    await createTeamLeader(page, `${stamp} second`, secondEmail, [unitC]);
    const row = page.locator('tbody tr', { hasText: secondEmail });
    await row.locator('a[href^="/users/edit/"]').click();
    await expect(page.locator('#orgUnitSection')).toBeVisible();
    await expect(page.locator('#leadOrgUnitList label', { hasText: unitC }).locator('input')).toBeChecked();
    const taken = page.locator('#leadOrgUnitList label', { hasText: unitB });
    await expect(taken).toContainText(`${stamp} first`);
    await taken.locator('input').check();
    await page.locator('#userForm button[type="submit"]').click();

    const dialog = page.locator('dialog.gx-modal[open]');
    await expect(dialog).toBeVisible();
    await expect(dialog).toContainText(unitB);
    await dialog.getByRole('button', { name: 'Take over and save' }).click();
    await page.waitForURL(/\/users\/?$/);

    // the edit form of the second leader now lists both units as his own, the first leader keeps only unit A
    await page.locator('tbody tr', { hasText: secondEmail }).locator('a[href^="/users/edit/"]').click();
    await expect(page.locator('#leadOrgUnitList label', { hasText: unitB }).locator('input')).toBeChecked();
    await expect(page.locator('#leadOrgUnitList label', { hasText: unitC }).locator('input')).toBeChecked();
    await open(page, '/users');
    await page.locator('tbody tr', { hasText: firstEmail }).locator('a[href^="/users/edit/"]').click();
    await expect(page.locator('#leadOrgUnitList label', { hasText: unitA }).locator('input')).toBeChecked();
    await expect(page.locator('#leadOrgUnitList label', { hasText: unitB }).locator('input')).not.toBeChecked();
    errors.assert();
  });
});
