import { test, expect, Page } from '@playwright/test';
import { ADMIN_PASSWORD, ADMIN_USER, LANG_COOKIE, LANGS, THEME_KEY, login, open, settle } from './helpers';

const LOGIN_TITLE: Record<string, string> = { en: 'Sign in', de: 'Anmelden', fr: 'Connexion', es: 'Iniciar sesión', cs: 'Přihlášení' };
const NAV_HOME: Record<string, string> = { en: 'Home', de: 'Startseite', fr: 'Accueil', es: 'Inicio', cs: 'Úvodní stránka' };

async function langCookie(page: Page): Promise<string | undefined> {
  const cookies = await page.context().cookies();
  return cookies.find((c) => c.name === LANG_COOKIE)?.value;
}

test.describe('1 - login, logout, language', () => {
  test('anonymous access is redirected to the login page', async ({ page }) => {
    await page.goto('/assessment/list');
    await expect(page).toHaveURL(/\/login/);
    await expect(page.getByRole('heading', { level: 1 })).toHaveText(LOGIN_TITLE.en);
  });

  test('wrong password shows an error, correct password signs in, logout returns to login', async ({ page }) => {
    await page.goto('/login?lang=en');
    await page.locator('#username').fill(ADMIN_USER);
    await page.locator('#password').fill(ADMIN_PASSWORD + '-wrong');
    await page.locator('form.gx-form button[type="submit"]').click();
    await expect(page).toHaveURL(/\/login\?error/);
    await expect(page.locator('.gx-alert--danger[role="alert"]')).toBeVisible();

    await page.locator('#username').fill(ADMIN_USER);
    await page.locator('#password').fill(ADMIN_PASSWORD);
    await page.locator('form.gx-form button[type="submit"]').click();
    await page.waitForURL((url) => !url.pathname.startsWith('/login'));
    await expect(page.locator('#gxPrimaryNav')).toBeAttached();
    await expect(page.locator('main#gx-main')).toBeVisible();

    await page.locator('button[aria-controls="gxUserMenu"]').click();
    await expect(page.locator('#gxUserMenu')).toBeVisible();
    await page.locator('#logoutForm button[type="submit"]').click();
    await expect(page).toHaveURL(/\/login/);

    // the session is gone: a protected page redirects to login again
    await page.goto('/assessment/list');
    await expect(page).toHaveURL(/\/login/);
  });

  test('login page: picker switches all five languages and the choice lives in the language cookie', async ({ page }) => {
    await page.goto('/login?lang=en');
    for (const lang of LANGS) {
      const picker = page.locator('.gx-auth__lang .gx-langpicker');
      await picker.locator(`a[lang="${lang}"]`).click();
      await expect(page.locator('html')).toHaveAttribute('lang', lang);
      await expect(page.getByRole('heading', { level: 1 })).toHaveText(LOGIN_TITLE[lang]);
      expect(await langCookie(page), `cookie after switching to ${lang}`).toBe(lang);
      await page.reload();
      await expect(page.locator('html')).toHaveAttribute('lang', lang);
      await expect(page.getByRole('heading', { level: 1 })).toHaveText(LOGIN_TITLE[lang]);
    }
    // a fresh page in the same context keeps the last choice (the last language of LANGS)
    const second = await page.context().newPage();
    await second.goto('/login');
    await expect(second.locator('html')).toHaveAttribute('lang', LANGS[LANGS.length - 1]);
  });

  test('signed-in: language menu switches the UI, persists over reload and navigation', async ({ page }) => {
    await login(page, 'en');
    try {
      for (const lang of ['de', 'fr', 'es', 'cs', 'en'] as const) {
        await page.locator('button[aria-controls="gxLangMenu"]').click();
        await page.locator(`#gxLangMenu a[data-gx-lang="${lang}"]`).click();
        await expect(page.locator('html')).toHaveAttribute('lang', lang);
        await expect(page.locator('#gxPrimaryNav .gx-nav__link').first()).toContainText(NAV_HOME[lang]);
        await expect(page.locator('button[aria-controls="gxLangMenu"] .gx-lang__code')).toHaveText(lang.toUpperCase());
        expect(await langCookie(page), `cookie after switching to ${lang}`).toBe(lang);
        // ?lang= is removed from the address bar after it was consumed
        await expect(page).not.toHaveURL(/[?&]lang=/);

        await page.reload();
        await expect(page.locator('html')).toHaveAttribute('lang', lang);
        await open(page, '/assessment/list');
        await expect(page.locator('html')).toHaveAttribute('lang', lang);
      }
    } finally {
      await page.goto('/?lang=en');
    }
  });

  test('personal settings dialog offers the language picker too', async ({ page }) => {
    await login(page, 'en');
    try {
      await page.locator('button[aria-controls="gxUserMenu"]').click();
      await page.locator('#personalSettingsOpen').click();
      const dialog = page.locator('#personalSettingsDialog');
      await expect(dialog).toHaveJSProperty('open', true);
      await dialog.locator('a[data-gx-lang="de"]').click();
      await expect(page.locator('html')).toHaveAttribute('lang', 'de');
      await settle(page);
    } finally {
      await page.goto('/?lang=en');
    }
  });
});

test.describe('2 - theme preference', () => {
  test('quick toggle switches data-gx-theme and stores gx.theme.v1, survives reload', async ({ page }) => {
    await page.emulateMedia({ colorScheme: 'light' });
    await login(page);
    const html = page.locator('html');
    await expect(html).toHaveAttribute('data-gx-theme', 'light');
    expect(await page.evaluate((k) => localStorage.getItem(k), THEME_KEY)).toBeNull();

    await page.locator('button[aria-controls="gxUserMenu"]').click();
    await page.locator('#themeQuickToggle').click();
    await expect(html).toHaveAttribute('data-gx-theme', 'dark');
    await expect(html).toHaveAttribute('data-gx-theme-pref', 'dark');
    expect(await page.evaluate((k) => localStorage.getItem(k), THEME_KEY)).toBe('dark');

    await page.reload();
    await expect(html).toHaveAttribute('data-gx-theme', 'dark');

    await page.locator('button[aria-controls="gxUserMenu"]').click();
    await page.locator('#themeQuickToggle').click();
    await expect(html).toHaveAttribute('data-gx-theme', 'light');
    expect(await page.evaluate((k) => localStorage.getItem(k), THEME_KEY)).toBe('light');
  });

  test('personal settings: system / light / dark buttons set aria-pressed, attribute and storage', async ({ page }) => {
    await page.emulateMedia({ colorScheme: 'dark' });
    await login(page);
    const html = page.locator('html');
    await expect(html).toHaveAttribute('data-gx-theme', 'dark');
    await expect(html).toHaveAttribute('data-gx-theme-pref', 'system');

    await page.locator('button[aria-controls="gxUserMenu"]').click();
    await page.locator('#personalSettingsOpen').click();
    const group = page.locator('#personalSettingsTheme');
    await expect(group.locator('[data-gx-theme-set="system"]')).toHaveAttribute('aria-pressed', 'true');

    await group.locator('[data-gx-theme-set="light"]').click();
    await expect(html).toHaveAttribute('data-gx-theme', 'light');
    await expect(group.locator('[data-gx-theme-set="light"]')).toHaveAttribute('aria-pressed', 'true');
    await expect(group.locator('[data-gx-theme-set="system"]')).toHaveAttribute('aria-pressed', 'false');
    expect(await page.evaluate((k) => localStorage.getItem(k), THEME_KEY)).toBe('light');

    await group.locator('[data-gx-theme-set="dark"]').click();
    await expect(html).toHaveAttribute('data-gx-theme', 'dark');
    expect(await page.evaluate((k) => localStorage.getItem(k), THEME_KEY)).toBe('dark');

    // "system" removes the stored value and follows the emulated OS scheme again
    await group.locator('[data-gx-theme-set="light"]').click();
    await group.locator('[data-gx-theme-set="system"]').click();
    expect(await page.evaluate((k) => localStorage.getItem(k), THEME_KEY)).toBeNull();
    await expect(html).toHaveAttribute('data-gx-theme', 'dark');
    await page.emulateMedia({ colorScheme: 'light' });
    await expect(html).toHaveAttribute('data-gx-theme', 'light');
    await page.locator('#personalSettingsClose').click();
    await expect(page.locator('#personalSettingsDialog')).toHaveJSProperty('open', false);
  });

  test('a stored preference is applied before the first paint of the login page', async ({ page }) => {
    await page.addInitScript((key) => localStorage.setItem(key, 'dark'), THEME_KEY);
    await page.emulateMedia({ colorScheme: 'light' });
    await page.goto('/login');
    await expect(page.locator('html')).toHaveAttribute('data-gx-theme', 'dark');
  });
});
