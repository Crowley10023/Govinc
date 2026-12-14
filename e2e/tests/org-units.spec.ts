import { test, expect, Page } from '@playwright/test';
import { login, open, settle, uniqueName, watchErrors } from './helpers';

async function createOrgUnit(page: Page, name: string, childName?: string[]): Promise<void> {
  await open(page, '/orgunits/create');
  await page.locator('#name').fill(name);
  if (childName && childName.length) {
    await page.locator('#childrenIds').selectOption(childName.map((label) => ({ label })));
  }
  await page.locator('form.gx-form button[type="submit"]').click();
  await page.waitForURL(/\/orgunits\/(list|edit)|\/orgunits\/?$/);
}

async function orgUnitId(page: Page, name: string): Promise<string> {
  await open(page, '/orgunits/list');
  const row = page.locator('#orgUnitsTable tbody tr', { hasText: name });
  await expect(row, `org unit ${name} in the list`).toHaveCount(1);
  const href = await row.locator('a[href^="/orgunits/edit/"]').first().getAttribute('href');
  return href!.split('/').pop()!;
}

test.describe('5 - organisation units', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('create org units through the form, they show up in the list, tree view is keyboard navigable', async ({ page }) => {
    const errors = watchErrors(page);
    const stamp = uniqueName('E2E OU');
    const child1 = `${stamp} A-child`;
    const child2 = `${stamp} B-child`;
    const parent = `${stamp} parent`;

    await createOrgUnit(page, child1);
    await createOrgUnit(page, child2);
    // a multi-select with the children only exists in the form after both children are saved
    await createOrgUnit(page, parent, [child1, child2]);

    await open(page, '/orgunits/list');
    for (const name of [child1, child2, parent]) {
      await expect(page.locator('#orgUnitsTable tbody tr', { hasText: name })).toHaveCount(1);
    }

    const parentId = await orgUnitId(page, parent);
    await open(page, `/orgunits/tree-view/${parentId}`);
    await expect(page.locator('#orgTreeLoading')).toBeHidden();
    await expect(page.locator('#orgTreeError')).toBeHidden();

    const tree = page.locator('#orgTreeGroup[role="tree"]');
    const rootItem = tree.locator('[role="treeitem"][aria-level="1"]');
    const children = tree.locator('[role="treeitem"][aria-level="2"]');
    await expect(rootItem).toHaveCount(1);
    await expect(rootItem).toHaveAttribute('aria-label', new RegExp(parent));
    await expect(children).toHaveCount(2);
    await expect(rootItem).toHaveAttribute('aria-expanded', 'true');

    await rootItem.focus();
    await expect(rootItem).toBeFocused();
    await page.keyboard.press('ArrowDown');
    await expect(children.nth(0)).toBeFocused();
    await page.keyboard.press('ArrowRight');
    await expect(children.nth(1)).toBeFocused();
    await page.keyboard.press('ArrowLeft');
    await expect(children.nth(0)).toBeFocused();
    await page.keyboard.press('End');
    await expect(children.nth(1)).toBeFocused();
    await page.keyboard.press('Home');
    await expect(children.nth(0)).toBeFocused();
    await page.keyboard.press('ArrowUp');
    await expect(rootItem).toBeFocused();

    // Enter selects the focused unit: it becomes the focus root of the chart
    await page.keyboard.press('ArrowDown');
    const label = (await children.nth(0).getAttribute('aria-label'))!;
    await page.keyboard.press('Enter');
    await expect(page.locator('#focusLabel')).toContainText(label.split(',')[0]);
    await expect(tree.locator('[role="treeitem"][aria-selected="true"]')).toHaveAttribute('aria-label', new RegExp(label.split(',')[0]));
    await settle(page);
    errors.assert('org tree view');
  });

  test('org unit form: name is required', async ({ page }) => {
    await open(page, '/orgunits/create');
    await page.locator('form.gx-form button[type="submit"]').click();
    await expect(page).toHaveURL(/\/orgunits\/create/);
    expect(await page.locator('#name').evaluate((el) => (el as HTMLInputElement).validity.valueMissing)).toBe(true);
  });

  test('seeded org unit appears in the list and opens in the tree view', async ({ page }) => {
    await open(page, '/orgunits/list');
    const row = page.locator('#orgUnitsTable tbody tr', { hasText: 'Dev Seed Org Unit' });
    await expect(row).toHaveCount(1);
    await row.locator('a[href^="/orgunits/tree-view/"]').click();
    await expect(page.locator('#orgTreeGroup [role="treeitem"]').first()).toBeVisible();
  });

  test('list: sorted by name on load, header toggles aria-sort, quick filter with count and empty state (CR-003)', async ({ page }) => {
    const errors = watchErrors(page);
    const stamp = uniqueName('E2E Filter');
    for (const suffix of ['Zulu', 'alpha', 'Mike 10', 'Mike 2']) await createOrgUnit(page, `${stamp} ${suffix}`);

    await open(page, '/orgunits/list');
    const rows = page.locator('#orgUnitsTable tbody tr');
    const nameHeader = page.locator('#orgUnitsTable thead th').first();
    const names = async () => (await page.locator('#orgUnitsTable tbody tr:not([hidden]) td:first-child').allInnerTexts()).map((s) => s.trim());

    // default order: name ascending, case-insensitive, natural number order (Mike 2 before Mike 10)
    await expect(nameHeader).toHaveAttribute('aria-sort', 'ascending');
    const initial = await names();
    const mine = initial.filter((n) => n.startsWith(stamp));
    expect(mine.map((n) => n.slice(stamp.length + 1))).toEqual(['alpha', 'Mike 2', 'Mike 10', 'Zulu']);
    const collator = new Intl.Collator('en', { sensitivity: 'base', numeric: true });
    expect(initial).toEqual([...initial].sort((a, b) => collator.compare(a, b)));

    // the Name header reverses the order and updates aria-sort
    await nameHeader.getByRole('button').click();
    await expect(nameHeader).toHaveAttribute('aria-sort', 'descending');
    expect((await names()).filter((n) => n.startsWith(stamp)).map((n) => n.slice(stamp.length + 1))).toEqual(['Zulu', 'Mike 10', 'Mike 2', 'alpha']);

    // filter: case and accent insensitive, anywhere in the name; count "x of y" in a polite live region
    const filter = page.getByRole('searchbox', { name: /filter/i });
    const count = page.locator('#orgUnitCount');
    await expect(count).toHaveAttribute('aria-live', 'polite');
    const total = await rows.count();
    await filter.fill(`${stamp.toUpperCase()} mike`);
    await expect(rows.locator('xpath=self::tr[not(@hidden)]')).toHaveCount(2);
    await expect(count).toContainText(`2`);
    await expect(count).toContainText(String(total));
    // sorting keeps working with an active filter
    await expect(nameHeader).toHaveAttribute('aria-sort', 'descending');
    expect((await names()).map((n) => n.slice(stamp.length + 1))).toEqual(['Mike 10', 'Mike 2']);
    await expect(page).toHaveURL(/[?&]q=/);

    // nothing matches: empty state with reset action, table hidden
    await filter.fill('zzzz-no-such-unit');
    await expect(page.locator('#orgUnitNoMatch')).toBeVisible();
    await expect(page.locator('#orgUnitTableWrap')).toBeHidden();
    await page.locator('#orgUnitNoMatchReset').click();
    await expect(page.locator('#orgUnitNoMatch')).toBeHidden();
    await expect(filter).toHaveValue('');
    await expect(rows.locator('xpath=self::tr[not(@hidden)]')).toHaveCount(total);
    await expect(count).not.toContainText(' of ');

    // the filter text survives a reload (?q=) and the clear button resets it
    await filter.fill(`${stamp} alpha`);
    await page.reload();
    await expect(filter).toHaveValue(`${stamp} alpha`);
    await expect(rows.locator('xpath=self::tr[not(@hidden)]')).toHaveCount(1);
    await page.getByRole('button', { name: /clear filter/i }).click();
    await expect(filter).toHaveValue('');
    await settle(page);
    errors.assert('org unit list');
  });

  test('list sorts by the page language: Czech collation puts "ch" after "h" (CR-005)', async ({ page }) => {
    const stamp = uniqueName('E2E CS');
    try {
      for (const suffix of ['Chata', 'Hrad', 'Cibulka']) await createOrgUnit(page, `${stamp} ${suffix}`);
      await open(page, '/orgunits/list?lang=cs');
      await expect(page.locator('html')).toHaveAttribute('lang', 'cs');
      const names = (await page.locator('#orgUnitsTable tbody td:first-child').allInnerTexts()).map((s) => s.trim());
      expect(names.filter((n) => n.startsWith(stamp)).map((n) => n.slice(stamp.length + 1))).toEqual(['Cibulka', 'Hrad', 'Chata']);
      await expect(page.getByRole('searchbox')).toHaveAccessibleName(/Filtr/);
    } finally {
      await open(page, '/orgunits/list?lang=en');
    }
  });
});