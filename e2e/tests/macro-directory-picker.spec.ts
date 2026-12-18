import { test, expect } from '@playwright/test';
import path from 'path';

test('directory interviewees remain deferred and can be removed from proposed recipients', async ({ page }) => {
  await page.setContent(`
    <dialog id="macroUserPicker" data-up-multi="true" data-confirm-label="Add">
      <div role="tablist">
        <button data-up-tab="local">Local</button><button data-up-tab="corp">Corporate</button>
      </div>
      <div data-up-panel="local">
        <input data-up-filter>
        <table><tbody data-up-local-body></tbody></table>
        <p data-up-local-empty></p>
        <input type="checkbox" data-up-select-all="local">
      </div>
      <div data-up-panel="corp" hidden>
        <input data-up-query><button data-up-search>Search</button>
        <p data-up-status></p>
        <table data-up-corp-table hidden><tbody data-up-corp-body></tbody></table>
        <p data-up-corp-empty hidden></p>
        <input type="checkbox" data-up-select-all="corp">
      </div>
      <p data-up-feedback></p><span data-up-count></span>
      <button data-up-confirm disabled>Add</button>
    </dialog>
    <div id="interviewees"></div><div id="recipients"></div>
  `);
  await page.evaluate(() => {
    Object.assign(window, {
      directoryRequests: [] as string[],
      GX: {
        t: (_key: string, fallback: string) => fallback,
        fetch: (url: string) => {
          (window as Window & { directoryRequests: string[] }).directoryRequests.push(url);
          return Promise.resolve({
            ok: true,
            status: 200,
            json: () => Promise.resolve(url === '/users/azure/search'
              ? { results: [{ displayName: 'Taylor New', givenName: 'Taylor', surname: 'New', mail: 'taylor@example.org' }] }
              : []),
          });
        },
      },
    });
  });
  const uiPath = path.resolve(__dirname, '..', '..', 'app', 'src', 'main', 'resources', 'static', 'ui');
  await page.addScriptTag({ path: path.join(uiPath, 'user-picker.js') });
  await page.addScriptTag({ path: path.join(uiPath, 'macro-fields.js') });
  await page.evaluate(`
    window.intervieweeControl = GX.macroFields.create({ field: 'interviewees', kind: 'RECIPIENTS' });
    document.getElementById('interviewees').appendChild(window.intervieweeControl.root);
  `);

  await page.getByRole('button', { name: 'Assign Corporate Directory User' }).click();
  const picker = page.locator('#macroUserPicker');
  await expect(picker.locator('[data-up-tab="local"]')).toBeHidden();
  await picker.locator('[data-up-query]').fill('Taylor');
  await picker.locator('[data-up-search]').click();
  await picker.locator('[data-up-corp-body] input[type="checkbox"]').check();
  await picker.locator('[data-up-confirm]').click();
  await expect(page.locator('#interviewees')).toContainText('Taylor New <taylor@example.org>');
  const value = await page.evaluate('window.intervieweeControl.get()');
  expect(await page.evaluate('window.directoryRequests')).toEqual(['/users/azure/search']);
  expect(value).toEqual({
    users: [],
    emails: [],
    directoryUsers: [{ email: 'taylor@example.org', displayName: 'Taylor New', givenName: 'Taylor', surname: 'New' }],
  });

  await page.evaluate(`
    window.recipientControl = GX.macroFields.create({ field: 'recipients', kind: 'RECIPIENTS' });
    document.getElementById('recipients').appendChild(window.recipientControl.root);
    window.recipientControl.set(window.intervieweeControl.get());
  `);
  await expect(page.locator('#recipients')).toContainText('Taylor New <taylor@example.org>');
  await page.locator('#recipients').getByRole('button', { name: 'Remove {0}' }).click();
  expect(await page.evaluate('window.recipientControl.get()')).toEqual({ users: [], emails: [] });
});
