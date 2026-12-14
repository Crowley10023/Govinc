import { test, expect, Page } from '@playwright/test';
import { login, open, settle, uniqueName, watchErrors } from './helpers';

async function createProject(page: Page, name: string): Promise<void> {
  await open(page, '/governance/projects');
  await page.locator('#createProjectBtn').click();
  const dialog = page.locator('dialog#projectDialog');
  await expect(dialog).toHaveJSProperty('open', true);
  await dialog.locator('#projectName').fill(name);
  await dialog.locator('#projectDescription').fill('Created by the E2E suite');
  await Promise.all([page.waitForNavigation(), dialog.locator('#projectSubmitBtn').click()]);
  await settle(page);
}

test.describe('7 - governance', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('create a project and a task through the dialogs', async ({ page }) => {
    const errors = watchErrors(page);
    const projectName = uniqueName('E2E project');
    const taskTitle = uniqueName('E2E task');

    await createProject(page, projectName);
    await expect(page.locator('#projectsTable tbody tr', { hasText: projectName })).toHaveCount(1);

    await open(page, '/governance/tasks');
    await page.locator('[data-gx-task-create]').first().click();
    const dialog = page.locator('dialog#taskDialog');
    await expect(dialog).toHaveJSProperty('open', true);

    // validation: title and project are required
    await dialog.locator('#taskSubmit').click();
    await expect(dialog.locator('#taskTitleError')).toBeVisible();
    await expect(dialog).toHaveJSProperty('open', true);

    await dialog.locator('#taskTitle').fill(taskTitle);
    await dialog.locator('#taskDescription').fill('Created by the E2E suite');
    await dialog.locator('#taskProject').selectOption({ label: projectName });
    await Promise.all([page.waitForNavigation(), dialog.locator('#taskSubmit').click()]);
    await settle(page);

    const task = page.locator('article.gx-task', { hasText: taskTitle });
    await expect(task).toHaveCount(1);
    await expect(task).toContainText(projectName);
    errors.assert('governance');
  });

  test('task dialog opens and closes through its buttons', async ({ page }) => {
    await open(page, '/governance/tasks');
    const dialog = page.locator('dialog#taskDialog');
    await page.locator('[data-gx-task-create]').first().click();
    await expect(dialog).toHaveJSProperty('open', true);
    await dialog.locator('.gx-iconbtn[data-gx-close]').click();
    await expect(dialog).toHaveJSProperty('open', false);
    await page.locator('[data-gx-task-create]').first().click();
    await expect(dialog).toHaveJSProperty('open', true);
    await dialog.locator('.gx-modal__foot [data-gx-close]').click();
    await expect(dialog).toHaveJSProperty('open', false);
  });

  test('project dialog closes without saving; project detail opens from the list', async ({ page }) => {
    await open(page, '/governance/projects');
    const dialog = page.locator('dialog#projectDialog');
    await page.locator('#createProjectBtn').click();
    await expect(dialog).toHaveJSProperty('open', true);
    await dialog.locator('#projectName').fill('should not be saved');
    await dialog.locator('.gx-modal__foot [data-gx-close]').click();
    await expect(dialog).toHaveJSProperty('open', false);
    await expect(page.locator('#projectsTable tbody tr', { hasText: 'should not be saved' })).toHaveCount(0);

    const first = page.locator('#projectsTable tbody tr a[href^="/governance/projects/"]').first();
    if (await first.count()) {
      await first.click();
      await expect(page).toHaveURL(/\/governance\/projects\/\d+/);
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    }
  });
});
