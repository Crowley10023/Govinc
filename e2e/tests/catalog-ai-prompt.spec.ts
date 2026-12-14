import { test, expect } from '@playwright/test';
import { login, open, uniqueName, watchErrors } from './helpers';

test.describe('CR-007 point 3 - AI summary prompt per security catalog', () => {
  test.beforeEach(async ({ page }) => {
    await login(page);
  });

  test('the prompt is saved with the catalog; the built-in prompt can be shown; it has a length limit', async ({ page }) => {
    const errors = watchErrors(page);
    const name = uniqueName('E2E Prompt Catalog');
    await open(page, '/security-catalog/create');
    await page.locator('#name').fill(name);
    await page.locator('#description').fill('prompt test');
    await page.locator('#revision').fill('1');
    await page.locator('#maturityModelId').selectOption({ index: 1 });

    const prompt = page.locator('#aiSummaryPrompt');
    await expect(prompt).toBeVisible();
    await expect(prompt).toHaveAttribute('maxlength', '4000');
    const builtIn = page.locator('#aiSummaryPromptBuiltIn');
    await expect(builtIn).toBeHidden();
    await page.locator('.gx-prompt-default > summary').click();
    await expect(builtIn).toBeVisible();
    await expect(builtIn).toContainText('Summarize the following security assessment for management');

    await prompt.fill('Write three bullet points for the board.');
    await page.locator('form.gx-form button[type="submit"]').click();
    await page.waitForURL('**/security-catalog/list');

    await page.locator('tr', { hasText: name }).locator('a[href*="/security-catalog/edit"]').click();
    await expect(page.locator('#aiSummaryPrompt')).toHaveValue('Write three bullet points for the board.');
    errors.assert('/security-catalog/edit');
  });

  test('the AI settings no longer have a global summary prompt', async ({ page }) => {
    await open(page, '/config/openai?lang=en');
    await expect(page.locator('#summaryPrompt')).toHaveCount(0);
    await expect(page.locator('#generalCard')).toContainText('configured per security catalog');
    await expect(page.locator('#activeProviderSelect')).toBeVisible();
  });
});
