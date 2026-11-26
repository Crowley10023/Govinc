import { expect, Page, BrowserContext } from '@playwright/test';

export const ADMIN_USER = process.env.E2E_USER || 'admin';
export const ADMIN_PASSWORD = process.env.E2E_PASSWORD || 'admin';
export const LANGS = ['en', 'de', 'fr', 'es', 'cs'] as const;
export const LANG_COOKIE = 'GOVINC_LANG';
export const THEME_KEY = 'gx.theme.v1';

/** Unique, readable suffix for records created by a test run (repeated runs never collide). */
export function uniqueName(prefix: string): string {
  const d = new Date();
  const pad = (n: number) => String(n).padStart(2, '0');
  const stamp = `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}-${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}`;
  return `${prefix} ${stamp}-${Math.floor(Math.random() * 1000)}`;
}

/** Signs in through the login form (UI login: the CSRF token is handled by the page itself). */
export async function login(page: Page, lang: string = 'en'): Promise<void> {
  await page.goto(`/login?lang=${lang}`);
  await page.locator('#username').fill(ADMIN_USER);
  await page.locator('#password').fill(ADMIN_PASSWORD);
  await page.locator('form.gx-form button[type="submit"]').click();
  await page.waitForURL((url) => !url.pathname.startsWith('/login'));
  // The language of a signed-in user is stored in the profile and wins over the cookie: always start from a known one
  await page.goto(`/?lang=${lang}`);
  await expect(page.locator('html')).toHaveAttribute('lang', lang);
}

export async function setLanguage(context: BrowserContext, lang: string): Promise<void> {
  const url = new URL(process.env.E2E_BASE_URL || 'http://127.0.0.1:8099');
  await context.addCookies([{ name: LANG_COOKIE, value: lang, domain: url.hostname, path: '/' }]);
}

/** Collects console errors and uncaught page errors; call assert() at the end of a test. */
export function watchErrors(page: Page, ignore: RegExp[] = []) {
  const errors: string[] = [];
  const skip = (text: string) => ignore.some((re) => re.test(text));
  page.on('console', (msg) => {
    if (msg.type() !== 'error') return;
    const text = `${msg.text()} @ ${msg.location().url ?? ''}`;
    if (!skip(text)) errors.push(`console: ${text}`);
  });
  page.on('pageerror', (err) => {
    if (!skip(err.message)) errors.push(`pageerror: ${err.message} @ ${page.url()} ${(err.stack || '').split('\n').slice(1, 3).join(' | ')}`);
  });
  return {
    errors,
    clear: () => errors.splice(0, errors.length),
    assert: (what = 'page') => expect(errors, `console/page errors on ${what}`).toEqual([]),
  };
}

/** Waits until the page and its XHRs have settled (SSE streams are not awaited: they never go idle). */
export async function settle(page: Page): Promise<void> {
  await page.waitForLoadState('load');
  await page.waitForLoadState('networkidle', { timeout: 5_000 }).catch(() => undefined);
}

/** Opens a path and fails with a readable message when the server answered with an error status. */
export async function open(page: Page, path: string) {
  const response = await page.goto(path);
  expect(response, `no response for ${path}`).not.toBeNull();
  expect(response!.status(), `HTTP status of ${path}`).toBeLessThan(400);
  await page.waitForLoadState('load');
  return response!;
}

export async function expectNoHorizontalOverflow(page: Page, what: string): Promise<void> {
  const overflow = await page.evaluate(() => {
    const el = document.documentElement;
    return { scrollWidth: el.scrollWidth, clientWidth: el.clientWidth };
  });
  expect(overflow.scrollWidth, `horizontal overflow on ${what}`).toBeLessThanOrEqual(overflow.clientWidth + 1);
}

/** The text of the page that a user can see or that is exposed through labels (hidden templates excluded). */
export async function untranslatedKeys(page: Page): Promise<string[]> {
  return page.evaluate(() => {
    const found = new Set<string>();
    const re = /\?\?[\w.\-]+\?\?/g;
    const scan = (text: string | null | undefined) => {
      (text || '').replace(re, (m) => { found.add(m); return m; });
    };
    scan(document.body.innerText);
    scan(document.title);
    document.querySelectorAll('[title],[aria-label],[placeholder],[alt]').forEach((el) => {
      scan(el.getAttribute('title'));
      scan(el.getAttribute('aria-label'));
      scan(el.getAttribute('placeholder'));
      scan(el.getAttribute('alt'));
    });
    return Array.from(found);
  });
}

/** Opens a native <dialog> through its trigger, asserts it is open, closes it through a close button. */
export async function expectDialogOpenClose(page: Page, trigger: ReturnType<Page['locator']>, dialogId: string, closeSelector = '[data-gx-close]') {
  const dialog = page.locator(`dialog#${dialogId}`);
  await trigger.click();
  await expect(dialog).toHaveJSProperty('open', true);
  await dialog.locator(closeSelector).first().click();
  await expect(dialog).toHaveJSProperty('open', false);
}

/** Path of the public direct page of a dev-seed assessment, read from the (admin-only) URL list. */
export async function directUrlPath(page: Page, assessmentId = 1): Promise<string> {
  await open(page, '/assessment-urls-list');
  const link = page.locator(`#urlsTbody tr:has(a[href="/assessment/${assessmentId}"]) a[href^="/assessment-direct/"]`).first();
  await expect(link, `direct URL of assessment ${assessmentId} (dev seed)`).toBeVisible();
  return (await link.getAttribute('href'))!;
}
