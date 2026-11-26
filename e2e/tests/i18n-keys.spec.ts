import { test, expect } from '@playwright/test';
import { LANGS, directUrlPath, login, settle, untranslatedKeys } from './helpers';
import { ALL_PAGES } from './pages';

test.describe('10 - no untranslated keys', () => {
  for (const lang of LANGS) {
    test(`no ??key?? text on any visited page (${lang})`, async ({ page, browser, baseURL }) => {
      test.setTimeout(300_000);
      await login(page, lang);
      const found: string[] = [];
      try {
        for (const path of ALL_PAGES) {
          const response = await page.goto(path);
          if (!response || response.status() >= 400) {
            found.push(`${path}: HTTP ${response?.status()}`);
            continue;
          }
          await settle(page);
          await expect(page.locator('html')).toHaveAttribute('lang', lang);
          // dialogs and collapsed sections are part of the DOM: open the collapsed ones so that innerText covers them
          await page.evaluate(() => document.querySelectorAll('details').forEach((d) => ((d as HTMLDetailsElement).open = true)));
          for (const key of await untranslatedKeys(page)) found.push(`${path}: ${key}`);
        }

        const directPath = await directUrlPath(page);
        const anonymous = await browser.newContext({ baseURL: baseURL! });
        const pub = await anonymous.newPage();
        try {
          for (const path of ['/login', '/assessment-direct', directPath]) {
            await pub.goto(`${path}?lang=${lang}`);
            await settle(pub);
            await expect(pub.locator('html')).toHaveAttribute('lang', lang);
            for (const key of await untranslatedKeys(pub)) found.push(`${path}: ${key}`);
          }
        } finally {
          await anonymous.close();
        }
      } finally {
        await page.goto('/?lang=en');
      }
      expect(found, `untranslated keys in ${lang}`).toEqual([]);
    });
  }
});
