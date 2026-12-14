import { test, expect, Page, BrowserContext } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { apiCall, expectNoHorizontalOverflow, open, uniqueName, watchErrors } from './helpers';

/**
 * CR-008 point 8: the status of a task can be changed on the landing page ("My tasks"). Needs a local login with the
 * role Assessor, see README "Macros": start the instance with USERS="{admin:'admin,admin@example.com', <user>:'<password>'}"
 * and set E2E_ASSESSOR_USER / E2E_ASSESSOR_PASSWORD.
 */

const USER = process.env.E2E_ASSESSOR_USER;
const PASSWORD = process.env.E2E_ASSESSOR_PASSWORD;

const card = (page: Page) => page.locator('#gxMyTasks');
const rowOf = (page: Page, title: string) => card(page).locator('[data-gx-my-task]').filter({ hasText: title });
const triggerOf = (page: Page, title: string) => rowOf(page, title).locator('[data-gx-status-trigger]');
const menu = (page: Page) => page.locator('#gxTaskStatusMenu');
const count = (page: Page) => page.locator('#gxTasksCount');
const live = (page: Page) => page.locator('#gxTasksLive');

async function expectAccessible(page: Page, scope: string, what: string): Promise<void> {
  const results = await new AxeBuilder({ page }).include(scope)
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']).analyze();
  const serious = results.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical')
    .map((v) => `${v.id}: ${v.help} -> ${v.nodes.slice(0, 3).map((n) => n.target.join(' ')).join('; ')}`);
  expect(serious, `axe on ${what}`).toEqual([]);
}

async function csrf(page: Page): Promise<Record<string, string>> {
  const html = await (await page.request.get('/')).text();
  const token = /data-csrf-token="([^"]+)"/.exec(html)?.[1];
  const header = /data-csrf-header="([^"]+)"/.exec(html)?.[1];
  return token && header ? { [header]: token } : {};
}

async function putStatus(page: Page, id: number, body: string) {
  const response = await page.request.fetch(`/api/tasks/${id}/status`, {
    method: 'PUT', headers: { 'Content-Type': 'application/json', Accept: 'application/json', ...(await csrf(page)) }, data: body,
  });
  const text = await response.text();
  return { status: response.status(), body: text ? JSON.parse(text) : null };
}

/** Opens the status menu of a task with the keyboard and picks an entry by its label (arrow keys + Enter). */
async function pick(page: Page, title: string, label: string): Promise<void> {
  const trigger = triggerOf(page, title);
  await trigger.focus();
  await page.keyboard.press('Enter');
  await expect(menu(page)).toBeVisible();
  for (let i = 0; i < 4; i++) {
    if ((await page.evaluate(() => document.activeElement?.textContent?.trim())) === label) break;
    await page.keyboard.press('ArrowDown');
  }
  await expect(page.locator(':focus')).toHaveText(label);
  await page.keyboard.press('Enter');
}

test.describe.configure({ mode: 'serial' });

test.describe('CR-008 point 8: task status on the landing page', () => {
  let ids: Record<string, number> = {};
  let titles: Record<string, string> = {};
  let context: BrowserContext;
  let assessor: Page;
  let admin: Page;

  test.beforeAll(async ({ browser, baseURL }) => {
    test.skip(!USER || !PASSWORD, 'needs a local user with the role Assessor (README "Macros")');
    context = await browser.newContext({ baseURL: baseURL!, viewport: { width: 1440, height: 900 } });
    admin = await context.newPage();
    await admin.goto('/login?lang=en');
    await admin.locator('#username').fill(process.env.E2E_USER || 'admin');
    await admin.locator('#password').fill(process.env.E2E_PASSWORD || 'admin');
    await admin.locator('form.gx-form button[type="submit"]').click();
    await admin.waitForURL((url) => !url.pathname.startsWith('/login'));

    await open(admin, '/users');
    if ((await admin.locator('tbody tr', { hasText: `${USER}@local` }).count()) === 0) {
      await open(admin, '/users/new');
      await admin.locator('#firstName').fill(USER!);
      await admin.locator('#email').fill(`${USER}@local`);
      await admin.locator('#role').selectOption('ASSESSOR');
      await admin.locator('#userForm button[type="submit"]').click();
      await admin.waitForURL(/\/users\/?$/);
    }
    await open(admin, '/users');
    const href = await admin.locator('tbody tr', { hasText: `${USER}@local` }).locator('a[href^="/users/edit/"]').first().getAttribute('href');
    const userId = Number(href!.split('/').pop());

    for (const key of ['a', 'b', 'c', 'd']) {
      titles[key] = uniqueName(`E2E Task ${key.toUpperCase()}`);
      const created = await apiCall(admin, 'POST', '/governance/tasks/create', { title: titles[key], assignedUserId: userId });
      expect(created.status, `create task ${key}`).toBe(200);
      ids[key] = created.body.id as number;
    }
    titles.foreign = uniqueName('E2E Task Foreign');
    const foreign = await apiCall(admin, 'POST', '/governance/tasks/create', { title: titles.foreign });
    ids.foreign = foreign.body.id as number;

    const second = await browser.newContext({ baseURL: baseURL!, viewport: { width: 1440, height: 900 } });
    assessor = await second.newPage();
    await assessor.goto('/login?lang=en');
    await assessor.locator('#username').fill(USER!);
    await assessor.locator('#password').fill(PASSWORD!);
    await assessor.locator('form.gx-form button[type="submit"]').click();
    await assessor.waitForURL((url) => !url.pathname.startsWith('/login'));
    await assessor.goto('/?lang=en');
  });

  test.afterAll(async () => {
    if (!admin) return;
    for (const id of Object.values(ids)) await apiCall(admin, 'DELETE', `/governance/tasks/${id}`);
    await context.close();
  });

  test('the title is a link and the status control is a sibling: nothing interactive inside a link', async () => {
    const errors = watchErrors(assessor);
    await assessor.goto('/?lang=en');
    await expect(rowOf(assessor, titles.a)).toBeVisible();
    await expect(rowOf(assessor, titles.foreign)).toHaveCount(0);
    await expect(rowOf(assessor, titles.a).locator('a.gx-task__title')).toHaveText(titles.a);
    expect(await assessor.locator('#gxMyTasks a :is(button, a, input, select, [role="button"], [role="menu"], [tabindex])').count()).toBe(0);
    await expect(triggerOf(assessor, titles.a)).toHaveAttribute('aria-haspopup', 'menu');
    await expect(triggerOf(assessor, titles.a)).toHaveAttribute('aria-label', new RegExp(`Identified.*${titles.a}`));
    errors.assert('landing');
  });

  test('keyboard: the menu opens on Enter with the current status marked, arrows move, Enter applies, focus stays on the control', async () => {
    const errors = watchErrors(assessor);
    await assessor.goto('/?lang=en');
    const trigger = triggerOf(assessor, titles.a);
    await trigger.focus();
    await assessor.keyboard.press('Enter');
    await expect(menu(assessor)).toBeVisible();
    await expect(trigger).toHaveAttribute('aria-expanded', 'true');
    await expect(menu(assessor).locator('[aria-checked="true"]')).toHaveCount(1);
    await expect(assessor.locator(':focus')).toHaveText('Identified');
    await expectAccessible(assessor, '#gxMyTasks', 'landing task list with the open menu');
    await assessor.keyboard.press('Escape');
    await expect(menu(assessor)).toBeHidden();
    await expect(trigger).toBeFocused();

    await assessor.keyboard.press('ArrowDown');
    await expect(menu(assessor)).toBeVisible();
    await assessor.keyboard.press('ArrowDown');
    await expect(assessor.locator(':focus')).toHaveText('In progress');
    await assessor.keyboard.press('Enter');
    await expect(menu(assessor)).toBeHidden();
    await expect(trigger).toBeFocused();
    await expect(trigger).toContainText('In progress');
    await expect(live(assessor)).toContainText(`Status of task "${titles.a}" changed to "In progress".`);

    // the stored status survives a reload and the REST answer carries it
    await assessor.reload();
    await expect(triggerOf(assessor, titles.a)).toContainText('In progress');
    errors.assert('landing');
  });

  test('Done removes the task with an Undo, updates the count; Undo restores it; without Undo the task goes away', async () => {
    const errors = watchErrors(assessor);
    await assessor.goto('/?lang=en');
    const before = Number(await count(assessor).textContent());

    await pick(assessor, titles.b, 'Done');
    const row = rowOf(assessor, titles.b);
    await expect(row.locator('[data-gx-task-undo]')).toBeFocused();
    await expect(count(assessor)).toHaveText(String(before - 1));
    await expect(live(assessor)).toContainText(`Task "${titles.b}" marked as done. Open tasks: ${before - 1}.`);
    await expect(row.locator('[data-gx-status-trigger]')).toBeHidden();
    await expectAccessible(assessor, '#gxMyTasks', 'landing task list with the undo bar');

    await assessor.keyboard.press('Enter');
    await expect(triggerOf(assessor, titles.b)).toBeFocused();
    await expect(triggerOf(assessor, titles.b)).toContainText('Identified');
    await expect(count(assessor)).toHaveText(String(before));
    await assessor.reload();
    await expect(triggerOf(assessor, titles.b)).toContainText('Identified');

    await pick(assessor, titles.b, 'Done');
    await expect(live(assessor)).toContainText(`Task "${titles.b}" marked as done.`);
    // the countdown is paused while the focus is on the bar: leave it
    await assessor.keyboard.press('Tab');
    await expect(rowOf(assessor, titles.b)).toHaveCount(0, { timeout: 20_000 });
    await expect(count(assessor)).toHaveText(String(before - 1));
    await assessor.reload();
    await expect(rowOf(assessor, titles.b)).toHaveCount(0);
    errors.assert('landing');
  });

  test('a failed request rolls the control back and shows an error; a 403 says so', async () => {
    await assessor.goto('/?lang=en');
    const trigger = triggerOf(assessor, titles.c);
    await assessor.route('**/api/tasks/*/status', (route) => route.fulfill({ status: 500, contentType: 'text/html', body: '<html>boom</html>' }));
    await pick(assessor, titles.c, 'Ready for approval');
    await expect(assessor.locator('.gx-toast--danger')).toContainText(`The status of task "${titles.c}" could not be changed. It is still "Identified".`);
    await expect(trigger).toContainText('Identified');
    await expect(trigger).toBeFocused();
    await assessor.unroute('**/api/tasks/*/status');

    await assessor.route('**/api/tasks/*/status', (route) => route.fulfill({ status: 403, contentType: 'application/json', body: '{"error":"forbidden"}' }));
    await pick(assessor, titles.c, 'Done');
    await expect(assessor.locator('.gx-toast--danger', { hasText: 'You are not allowed to change the status' })).toBeVisible();
    await expect(assessor.locator('.gx-toast--danger', { hasText: 'You do not have permission' })).toHaveCount(0);
    await expect(rowOf(assessor, titles.c).locator('[data-gx-status-trigger]')).toBeVisible();
    await expect(rowOf(assessor, titles.c).locator('[data-gx-status-trigger]')).toBeFocused();
    await expect(rowOf(assessor, titles.c).locator('[data-gx-task-undo]')).toHaveCount(0);
    await assessor.unroute('**/api/tasks/*/status');
    await assessor.goto('/?lang=en');
    await expect(triggerOf(assessor, titles.c)).toContainText('Identified');
  });

  test('server rules: not mine 403, unknown 404, invalid 400, admin may change any task', async () => {
    expect((await putStatus(assessor, ids.foreign, '{"status":"DONE"}')).status).toBe(403);
    expect((await putStatus(assessor, 99999999, '{"status":"DONE"}')).status).toBe(404);
    const invalid = await putStatus(assessor, ids.d, '{"status":"NOPE"}');
    expect(invalid.status).toBe(400);
    expect(invalid.body.error).toBe('invalid_status');
    const own = await putStatus(assessor, ids.d, '{"status":"READY_FOR_APPROVAL"}');
    expect(own).toEqual({ status: 200, body: { id: ids.d, status: 'READY_FOR_APPROVAL' } });
    const noCsrf = await assessor.request.fetch(`/api/tasks/${ids.d}/status`, {
      method: 'PUT', headers: { 'Content-Type': 'application/json' }, data: '{"status":"DONE"}',
    });
    expect(noCsrf.status()).toBe(403);
    const byAdmin = await apiCall(admin, 'PUT', `/api/tasks/${ids.foreign}/status`, { status: 'IN_PROGRESS' });
    expect(byAdmin.status).toBe(200);
    expect(byAdmin.body.status).toBe('IN_PROGRESS');
  });

  test('320 px: the list reflows, the menu stays reachable; localised labels', async () => {
    await assessor.setViewportSize({ width: 320, height: 800 });
    await assessor.goto('/?lang=de');
    await expect(rowOf(assessor, titles.c)).toBeVisible();
    await triggerOf(assessor, titles.c).focus();
    await assessor.keyboard.press('Enter');
    await expect(menu(assessor)).toBeVisible();
    await expectNoHorizontalOverflow(assessor, 'landing at 320 px with the open task menu');
    await expect(menu(assessor).locator('button')).toHaveText(['Erkannt', 'In Bearbeitung', 'Bereit zur Freigabe', 'Erledigt']);
    await assessor.keyboard.press('Escape');
    await expect(triggerOf(assessor, titles.c)).toHaveAttribute('aria-label', /Status: Erkannt\./);
    await assessor.setViewportSize({ width: 1440, height: 900 });
  });
});
