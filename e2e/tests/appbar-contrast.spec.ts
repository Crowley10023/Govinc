import { test, expect, Page } from '@playwright/test';
import { login, open } from './helpers';

/**
 * WCAG contrast of the text in the app bar (links, labels, chips, user name, avatar) against the gradient behind it and
 * against the hover / active / open backgrounds, for the default theme colours and for a set of brand colours, in the light and
 * the dark theme. The brand colour is admin-configurable (--primary-blue) and tints the right-hand end of the gradient,
 * so the tokens in gx.css have to keep >= 4.5:1 whatever colour is configured.
 * Colours are read from the computed styles in the browser (gradient position, translucent hover layers and opacity included).
 */

const MIN_RATIO = 4.5;

const BRANDS: Record<string, string> = {
  default: '',
  '#007bff': '#007bff',
  '#2274A5': '#2274A5',
  '#0b3d91': '#0b3d91',
  '#ffcc00': '#ffcc00',
  '#e91e63': '#e91e63',
  '#28a745': '#28a745',
  '#6f42c1': '#6f42c1',
  '#ff9505': '#ff9505',
  // extremes: the lightest and most saturated colours the colour input allows
  '#ffffff': '#ffffff',
  '#ffff00': '#ffff00',
  '#00ffff': '#00ffff',
  '#000000': '#000000',
};
const ACCENT_BY_BRAND = ['#FF9505', '#ffcc00', '#0b3d91', '#ffffff', '#e91e63', '#000000', '#28a745', '#6f42c1', '#ff9505', '#00ffff', '#ffff00', '#007bff', '#2274A5'];

interface Row { where: string; text: string; ratio: number; fg: string; bg: string }

/** Runs in the browser: measures every text element inside the app bar in its current state. */
async function measure(page: Page, label: string, scopeSelector?: string): Promise<Row[]> {
  return page.evaluate(([where, scope]) => {
    const appbar = document.getElementById('gxAppbar') as HTMLElement;
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 1;
    const ctx = canvas.getContext('2d', { willReadFrequently: true })!;
    type RGBA = [number, number, number, number];
    const parse = (css: string): RGBA => {
      ctx.clearRect(0, 0, 1, 1);
      ctx.fillStyle = '#000';
      ctx.fillStyle = css;
      ctx.fillRect(0, 0, 1, 1);
      const d = ctx.getImageData(0, 0, 1, 1).data;
      return [d[0], d[1], d[2], d[3] / 255];
    };
    const cssVar = (name: string): RGBA => {
      const probe = document.createElement('span');
      probe.style.color = `var(${name})`;
      appbar.appendChild(probe);
      const value = getComputedStyle(probe).color;
      probe.remove();
      return parse(value);
    };
    const over = (top: RGBA, bottom: [number, number, number]): [number, number, number] => [
      top[0] * top[3] + bottom[0] * (1 - top[3]),
      top[1] * top[3] + bottom[1] * (1 - top[3]),
      top[2] * top[3] + bottom[2] * (1 - top[3]),
    ];
    const lin = (c: number) => { const s = c / 255; return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4); };
    const lum = (c: number[]) => 0.2126 * lin(c[0]) + 0.7152 * lin(c[1]) + 0.0722 * lin(c[2]);
    const ratio = (a: number[], b: number[]) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };

    // linear-gradient(100deg, bg 0%, bg 45%, bg-2 100%) of .gx-appbar
    const bg1 = cssVar('--gx-appbar-bg'), bg2 = cssVar('--gx-appbar-bg-2');
    const box = appbar.getBoundingClientRect();
    const angle = 100 * Math.PI / 180;
    const dx = Math.sin(angle), dy = -Math.cos(angle);
    const length = Math.abs(box.width * dx) + Math.abs(box.height * dy);
    const gradientAt = (x: number, y: number): [number, number, number] => {
      const t = Math.min(1, Math.max(0, 0.5 + ((x - (box.left + box.width / 2)) * dx + (y - (box.top + box.height / 2)) * dy) / length));
      const k = t <= 0.45 ? 0 : (t - 0.45) / 0.55;
      return [bg1[0] + (bg2[0] - bg1[0]) * k, bg1[1] + (bg2[1] - bg1[1]) * k, bg1[2] + (bg2[2] - bg1[2]) * k];
    };

    const hex = (c: number[]) => '#' + c.map((v) => Math.round(v).toString(16).padStart(2, '0')).join('');
    const rows: { where: string; text: string; ratio: number; fg: string; bg: string }[] = [];
    const root = (scope ? document.querySelector(scope) : appbar) as HTMLElement;
    const elements = [root, ...Array.from(root.querySelectorAll<HTMLElement>('*'))];
    for (const el of elements) {
      const text = Array.from(el.childNodes).filter((n) => n.nodeType === 3).map((n) => n.textContent || '').join(' ').trim();
      if (!text) continue;
      if (el.closest('.gx-menu, .gx-dropdown__panel, .gx-sr-only, [hidden]')) continue;
      const rect = el.getBoundingClientRect();
      if (rect.width === 0 || rect.height === 0) continue;
      if (getComputedStyle(el).visibility === 'hidden') continue;

      // layers between the app bar and the element, outermost first
      const layers: RGBA[] = [];
      let opacity = 1;
      for (let node: HTMLElement | null = el; node && node !== appbar.parentElement; node = node.parentElement) {
        const cs = getComputedStyle(node);
        const bgc = parse(cs.backgroundColor);
        if (bgc[3] > 0) layers.unshift(bgc);
        opacity *= Number(cs.opacity);
        if (node === appbar) break;
      }
      const fg = parse(getComputedStyle(el).color);
      fg[3] *= opacity;

      // worst case over the corners and the centre of the element (the gradient is monotonic along its axis)
      const points: [number, number][] = [[rect.left, rect.top], [rect.right, rect.top], [rect.left, rect.bottom], [rect.right, rect.bottom], [rect.left + rect.width / 2, rect.top + rect.height / 2]];
      let worst = Infinity, worstFg = '', worstBg = '';
      for (const [px, py] of points) {
        let base = gradientAt(Math.min(Math.max(px, box.left), box.right), Math.min(Math.max(py, box.top), box.bottom));
        for (const layer of layers) base = over(layer, base);
        const text = over(fg, base);
        const r = ratio(text, base);
        if (r < worst) { worst = r; worstFg = hex(text); worstBg = hex(base); }
      }
      rows.push({ where, text: text.slice(0, 28), ratio: Math.round(worst * 100) / 100, fg: worstFg, bg: worstBg });
    }
    return rows;
  }, [label, scopeSelector ?? ''] as [string, string]);
}

async function applyColours(page: Page, theme: 'light' | 'dark', brand: string, accent: string): Promise<void> {
  await page.evaluate(([t, b, a]) => {
    const root = document.documentElement;
    root.setAttribute('data-gx-theme', t);
    for (const name of ['--primary-blue', '--primary-blue-dark', '--accent-orange']) root.style.removeProperty(name);
    if (b) { root.style.setProperty('--primary-blue', b); root.style.setProperty('--primary-blue-dark', b); }
    root.style.setProperty('--accent-orange', a);
  }, [theme, brand, accent]);
}

test.describe('11 - app bar contrast (brand colours, themes, states)', () => {
  test('text in the app bar keeps >= 4.5:1 for every brand colour, theme and state', async ({ page }) => {
    test.setTimeout(240_000);
    await login(page);
    await open(page, '/assessment/list');
    await page.addStyleTag({ content: '*, *::before, *::after { transition: none !important; animation: none !important; }' });
    await page.setViewportSize({ width: 1600, height: 900 });

    const nav = page.locator('#gxAppbar .gx-nav__link');
    const navCount = await nav.count();
    const failures: string[] = [];
    const worstBy: Record<string, number> = {};
    let measured = 0;

    const record = (rows: Row[], theme: string, brand: string) => {
      for (const row of rows) {
        measured++;
        const key = `${theme} ${brand}`;
        worstBy[key] = Math.min(worstBy[key] ?? 99, row.ratio);
        if (row.ratio < MIN_RATIO) failures.push(`${theme} brand ${brand} | ${row.where} | "${row.text}" ${row.fg} on ${row.bg} = ${row.ratio}:1`);
      }
    };

    let index = 0;
    for (const theme of ['light', 'dark'] as const) {
      for (const [name, brand] of Object.entries(BRANDS)) {
        await applyColours(page, theme, brand, ACCENT_BY_BRAND[index++ % ACCENT_BY_BRAND.length]);
        await page.mouse.move(700, 450);

        record(await measure(page, 'default'), theme, name);

        // hover / open of every primary link, the search trigger and the two dropdown triggers
        for (let i = 0; i < navCount; i++) {
          const link = nav.nth(i);
          await link.hover();
          record(await measure(page, `hover link ${i}`, '#gxAppbar .gx-nav'), theme, name);
          if ((await link.getAttribute('data-gx-toggle')) !== null) {
            await link.click();
            await expect(link).toHaveAttribute('aria-expanded', 'true');
            record(await measure(page, `open link ${i}`, '#gxAppbar .gx-nav'), theme, name);
            await page.keyboard.press('Escape');
          }
        }
        await page.locator('#gxAppbar .gx-search-trigger').hover();
        record(await measure(page, 'hover search', '#gxAppbar .gx-search-trigger'), theme, name);
        for (const target of ['button[aria-controls="gxLangMenu"]', 'button[aria-controls="gxUserMenu"]']) {
          const trigger = page.locator(`#gxAppbar ${target}`);
          await trigger.hover();
          record(await measure(page, `hover ${target}`, `#gxAppbar ${target}`), theme, name);
          await trigger.click();
          record(await measure(page, `open ${target}`, `#gxAppbar ${target}`), theme, name);
          await page.keyboard.press('Escape');
        }
        await page.mouse.move(700, 450);

        // session timer chip in its warning state
        await page.evaluate(() => document.getElementById('sessionTimerDisplay')?.classList.add('session-timer-warning'));
        record(await measure(page, 'session warning', '#sessionTimerDisplay'), theme, name);
        await page.evaluate(() => document.getElementById('sessionTimerDisplay')?.classList.remove('session-timer-warning'));
      }
    }

    console.log(`app bar contrast: ${measured} measurements`);
    console.log('worst ratio per theme / brand:\n' + Object.entries(worstBy).map(([k, v]) => `  ${k.padEnd(18)} ${v.toFixed(2)}`).join('\n'));
    if (failures.length) {
      const unique = Array.from(new Set(failures.map((f) => f.replace(/ \| (hover|open|default|session)[^|]*\|/, ' |'))));
      console.log(`failures (state omitted, ${failures.length} measurements):\n` + unique.slice(0, 60).join('\n'));
    }
    expect(failures.length, `${failures.length} measurements below ${MIN_RATIO}:1 in the app bar (first: ${failures[0] ?? '-'})`).toBe(0);
  });
});
