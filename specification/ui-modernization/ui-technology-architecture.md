# Govinc UI – Technology & Architecture Guide

Status: 2026-11-21 · Applies to: all server-rendered pages of the Govinc web application
Companion documents: [UI/UX style guide](ui-ux-style-guide.md) · [Work plan / artefact tracker](ui-modernization-workplan.txt)

This document describes **how** the harmonised Govinc user interface is built, so that every future page
(written by a person or an AI agent) ends up technically identical and visually consistent.

---

## 1. Technology stack

| Layer | Technology | Notes |
|---|---|---|
| Runtime | Java 17+, Spring Boot 3.2 (Spring MVC 6.1) | Single deployable JAR, Gradle build (`.\gradlew.bat :app:compileJava`) |
| Rendering | Thymeleaf 3.1 (server-side rendering) | No SPA, no client router. Every URL returns complete HTML. |
| Security | Spring Security 6 (form login + dynamic OAuth2/OIDC) | CSRF on by default; templates receive `_csrf` |
| Persistence | Spring Data JPA / Hibernate 6, MariaDB (H2 in tests) | Open-in-view registered manually in `WebConfig` |
| Styling | **GX design system** – plain CSS with custom properties (`static/ui/gx.css`) | No CSS framework, no preprocessor, no build step |
| Behaviour | Vanilla JavaScript (IIFE modules, no dependencies) | `static/ui/gx-*.js`; legacy jQuery only where already used |
| Icons | Inline SVG sprite (`templates/fragments/icons.html`) | No icon font, no CDN |
| Charts / editors | Chart.js 3.9, Quill 1.3 via WebJars | Served locally (no external CDN) |
| i18n | Spring `MessageSource` + `messages*.properties`, cookie-based `LocaleResolver` | Thymeleaf `#{...}`, JS `GX.t()` |

**Why this stack is future-safe**

* Zero front-end toolchain: nothing to upgrade besides the JDK/Spring; works offline and behind strict proxies.
* Web standards only (CSS custom properties, `<dialog>`, `:where()`, `color-mix()` with fallback, ES5-compatible JS).
* Server-side rendering keeps authorization in one place (Java) – the UI only ever renders what the user may see.
* All visual decisions are tokens; re-branding is a token change, not a page change.

---

## 2. File map

```
app/src/main/java/com/govinc/
  i18n/I18nConfig.java            LocaleResolver bean (cookie GOVINC_LANG) + ?lang= interceptor
  i18n/I18nService.java           bean "i18n": supported locales, languages(), current(), jsMessages()
  navigation/NavigationService.java  bean "navigation": menu catalog, role filtering, active state
  LandingController.java          "/" – landing data incl. KPIs (kpiActive, kpiReview, kpiCompleted, kpiAvgProgress)

app/src/main/resources/
  messages.properties             base bundle = English (also fallback)
  messages_de.properties          German
  messages_fr.properties          French
  templates/navigation.html       fragments navHead (head assets) + mainNav (app shell)
  templates/fragments/icons.html  SVG sprite (fragment "sprite")
  templates/fragments/theme-css.html  admin-configurable brand colours -> CSS variables
  templates/landing.html          reference implementation of a fully migrated page
  static/ui/gx.css                design tokens + components (the ONLY place for new CSS)
  static/ui/gx-shell.js           app bar, mega menus, drawer, command palette, GX.t()
  static/ui/gx-ui.js              toast, confirm dialog, sortable tables, [data-gx-close], CSRF helpers (loaded via navHead)
  static/ui/gx-autosave.js        debounced comment autosave of the assessment details page
  static/ui/pages/*.js|css        page-specific scripts/styles (moved out of templates)
  static/ui/gx-landing.js         page script example (filters, sorting, persistence)
  (static/style.css was retired on 2026-11-21 - do not recreate it)
```

---

## 3. Page skeleton (copy this for every migrated page)

```html
<!DOCTYPE html>
<html xmlns:th="http://www.thymeleaf.org" th:lang="${@i18n.current().toLanguageTag()}">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <link rel="icon" type="image/x-icon" href="/favicon.ico">
    <title th:text="#{myarea.page.title}">Title</title>
    <th:block th:replace="~{navigation :: navHead}"></th:block>
</head>
<body class="gx-body">
<div th:replace="~{navigation :: mainNav}"></div>

<main id="gx-main" class="gx gx-page">
    <header class="gx-page-header">
        <div>
            <h1 class="gx-page-header__title" th:text="#{myarea.page.title}"></h1>
            <p class="gx-page-header__subtitle" th:text="#{myarea.page.subtitle}"></p>
        </div>
        <div class="gx-page-header__actions">
            <a class="gx-btn gx-btn--primary" href="/x/create">
                <svg class="gx-icon gx-icon--sm" aria-hidden="true"><use href="#gx-i-plus"/></svg>
                <span th:text="#{myarea.action.create}"></span>
            </a>
        </div>
    </header>

    <section class="gx-card"> ... </section>
</main>

<script th:src="@{/ui/my-page.js(v=${appVersion})}"></script>
</body>
</html>
```

Rules
* `navHead` loads, in this order: the inline theme-preference script (before first paint), brand variables (`theme-css`:
  only `--primary-blue`, `--primary-blue-dark`, `--accent-orange`, `--nav-font-family`), `gx.css` (the only global
  stylesheet), `gx-ui.js`, `gx-theme.js`.
* `mainNav` renders the app bar, the command palette, the personal-settings dialog, the session-expiry dialog
  and loads the shared scripts (`/ui/authorization.js`, `/ui/session-timer.js`, `/ui/personal-settings.js` only when a
  user is signed in, so anonymous pages such as the error page do not request protected resources). **Never** copy
  these into a page.
* Pages that must not show the shell (public assessment, login, embedded iframes) do not include `mainNav`
  but still include `navHead` (or at least `gx.css`) to share tokens and components.
* Cache busting: reference own assets with `@{/ui/file.js(v=${appVersion})}`.

---

## 4. Navigation model

All menu entries live in **one Java list**: `NavigationService.CATALOG`. The template never hard-codes menu items.

```java
new SectionDef("governance", "compass", List.of("/governance"), List.of(
    new Entry("governance.tasks", "/governance/tasks", "list-check", null, Capability.GOVERNANCE)))
```

| Field | Meaning |
|---|---|
| section id | i18n keys `nav.section.<id>` and `nav.section.<id>.desc`, DOM id `gx-menu-<id>` |
| section icon | sprite id without prefix (`compass` -> `#gx-i-compass`) |
| matchPrefixes | URL prefixes that mark the section active when no item matches exactly (detail/edit pages) |
| entry id | i18n keys `nav.item.<id>` (label) and `nav.item.<id>.desc` (one-line description) |
| entry group | optional column inside a mega menu; label key `nav.group.<section>.<group>` |
| Capability | permission gate, mapped to an `AuthorizationService.canXxx()` method |

Behaviour
* Sections without any permitted item are not rendered (role-based navigation without template logic).
* Active state: longest item `href` that equals or prefixes the current path wins; otherwise the longest
  matching section prefix. Result is cached per request.
* The same model feeds the app bar, the mobile drawer and the command palette (the landing "Workspace" tiles were removed by CR-007; the landing page now shows the macro tiles).
* Template access: `${@navigation.sections()}`, `${@navigation.items()}`, `${@navigation.isHome()}`,
  `${@navigation.currentRole()}`.

**Adding a page:** add one `Entry`, add `nav.item.<id>` + `.desc` to *every* bundle, done.
**Security:** the menu is convenience only – every controller must still enforce authorization itself.

---

## 5. Internationalisation (i18n)

### 5.1 Resolution order
1. `?lang=xx` request parameter (any URL) – validated against `app.i18n.locales`; stored in cookie
   `GOVINC_LANG` (1 year, HttpOnly, SameSite=Lax). `gx-shell.js` removes the parameter from the address bar.
2. Cookie `GOVINC_LANG`.
3. Browser `Accept-Language`, negotiated against the supported list.
4. First entry of `app.i18n.locales` (English).

`spring.messages.fallback-to-system-locale=false` guarantees that missing translations fall back to the
**base bundle (English)** and never to the server OS language.

### 5.2 Configuration
```properties
app.i18n.locales=en,de,fr,es,cs   # first = default; supported languages: English (base), German, French, Spanish (neutral), Czech
spring.messages.basename=messages
spring.messages.encoding=UTF-8
spring.messages.fallback-to-system-locale=false
```
`build.gradle.kts` filters resources with `filteringCharset = "UTF-8"` – bundles and templates are UTF-8 (no `\u` escapes needed).

### 5.3 Key conventions
* Pattern `<area>.<component>.<element>[.<variant>]`, lowerCamelCase segments: `landing.kpi.active.hint`.
* Shared: `common.*` (buttons/verbs), `format.*` (date patterns), `role.<ENUM>`, `assessment.status.<ENUM>`,
  `task.status.<ENUM>`, `nav.*`, `session.*`, `personalSettings.*`.
* Client-side keys start with `js.` – only these are shipped to the browser.
* Every key must exist in **all** bundles, in the same order/section. English is the source text.
* Messages **with arguments** go through `java.text.MessageFormat`: write `''` for an apostrophe, use `{0}` placeholders.
  Never build sentences by concatenating translated fragments.

### 5.4 Usage
| Where | How |
|---|---|
| Thymeleaf text | `th:text="#{landing.tasks.title}"` |
| With arguments | `th:text="#{landing.greeting(${userName})}"` |
| Dynamic key | `th:text="#{${'assessment.status.' + a.status}}"` |
| Inside expressions | `${#messages.msg('format.date')}` |
| Attributes | `th:placeholder="#{...}"`, `th:title`, `th:aria-label`, `th:alt` |
| Dates | `${#temporals.format(date, #messages.msg('format.date'))}` (locale-aware month names) |
| JavaScript | `GX.t('landing.resultCount', '{0} of {1}', [visible, total])` – key without `js.`, English fallback |
| Java (controllers/services) | inject `MessageSource`, call `getMessage(key, args, LocaleContextHolder.getLocale())` |
| Supported languages | `${@i18n.languages()}` → `code`, `nativeName`, `active` |

### 5.5 Adding a language
Supported languages: **English** (base bundle, default), **German** (`messages_de.properties`),
**French** (`messages_fr.properties`, formal "vous"; glossary documented at the top of the file),
**Spanish** (`messages_es.properties`, neutral, no regional vocabulary) and **Czech** (`messages_cs.properties`).
Spanish and Czech are machine-translated with the glossary [i18n-glossary-cs-es.md](i18n-glossary-cs-es.md) and were not
reviewed by native speakers; `MessageBundleConsistencyTest` guards key parity and placeholders of every bundle.
Native language names of the five shipped languages are fixed in `I18nService` (independent of the JVM locale data).
To add another one:
1. Copy `messages.properties` to `messages_<code>.properties` and translate (same keys, same order).
2. Append `<code>` to `app.i18n.locales`.
3. Nothing else – language menus are generated (native names come from the JDK locale data) and the Excel
   re-import automatically recognises the report headers/source texts of every configured language.

Typography notes for the French bundle: a non-breaking space (U+00A0) precedes `: ; ? ! %` and sits inside
`« »`; apostrophes are written `''` in messages with `{n}` arguments (MessageFormat) and `'` otherwise,
including all `js.*` keys (served raw to the browser).

---

## 6. GX design system (technical view)

### 6.1 Layering
* `gx.css` is the only global stylesheet (the legacy `style.css` is retired). All GX selectors are prefixed `gx-`.
* A scoped reset `:where(.gx) …` normalises browser defaults (buttons, links, headings, lists, form fonts)
  **only inside elements with class `gx`**. `:where()` keeps specificity at 0 so component classes always win
  without `!important` wars.
* `body.gx-body` provides the page base (font, colour, background, flex column); pages with the shell
  (`.gx-shell`) reserve the 60 px app bar height through `body.gx-body:has(.gx-shell)::before`.
* Generic components that were duplicated in page CSS live in section 9 "Promoted components" of `gx.css`
  (overlay, spinner, toggle pill, answering-guide body, chip, dropzone, choice rows, details card, status menu,
  chart box, ...). Page CSS only holds page-specific layout.

### 6.2 Tokens (CSS custom properties, `:root`)
* Brand: `--gx-brand`, `--gx-brand-strong`, `--gx-accent` are derived from the admin "Layout & Theme"
  settings (`--primary-blue`, `--primary-blue-dark`, `--accent-orange`). Tints (`--gx-brand-soft`,
  focus ring, app-bar gradient) use `color-mix()` inside `@supports`, with static fallbacks.
* Neutrals: `--gx-bg`, `--gx-surface`, `--gx-surface-2`, `--gx-surface-hover`, `--gx-border(-strong)`, `--gx-text(-2|-3)`.
* Semantic: `--gx-success|warning|danger|info|neutral` + `-bg` variants.
* Type scale: `--gx-fs-xs … --gx-fs-3xl` (rem-based; base 14 px). Spacing: `--gx-space-1 … -10` (4 px grid).
* Radius: `--gx-radius-sm|md|lg|pill`. Elevation: `--gx-shadow-sm|md|lg`. Motion: `--gx-dur`, `--gx-ease`.
* Dark theme: `[data-gx-theme="dark"]` on `<html>` overrides the tokens (surfaces, text, borders, status colours with
  AA contrast, shadows, backdrops, `color-scheme: dark`). Extra tokens carry theme-dependent roles:
  `--gx-brand-fg` (brand colour as text/icon), `--gx-brand-hover`, `--gx-on-brand`, `--gx-success-solid` /
  `--gx-danger-solid` (fills behind white text), `--gx-backdrop`, `--gx-overlay`, `--gx-hover-dim`, `--gx-shadow-color`,
  `--gx-logo-bg`. **Never hard-code colours in page CSS/JS** - use tokens (`GX.theme.color('--gx-…')` for canvas/Chart.js).
* Preference model: `system` (default, follows `prefers-color-scheme`), `light`, `dark`; stored in
  `localStorage["gx.theme.v1"]` (`light`/`dark`, absent = system). A tiny synchronous inline script in `navigation :: navHead`
  sets `data-gx-theme` (resolved) and `data-gx-theme-pref` before first paint (also on login/public pages);
  `/ui/gx-theme.js` keeps it in sync (OS changes while `system`, other tabs), wires `[data-gx-theme-set="system|light|dark"]`
  (segmented control in the personal-settings dialog) and `[data-gx-theme-toggle]` (account menu), exposes `GX.theme`
  (`preference()`, `current()`, `set()`, `toggle()`, `cssVar()`, `color()`, `alpha()`, `chartColors()`,
  `applyChartDefaults(Chart)`) and fires `gx:themechange` on `document` (`detail: {preference, theme}`).
  Chart.js pages read colours at render time and redraw on that event.

### 6.3 Components (class API)
| Component | Classes |
|---|---|
| Page layout | `gx-page`, `gx-page-header` (`__eyebrow`, `__title`, `__subtitle`, `__actions`), `gx-grid` (`--kpi`, `--main`), `gx-stack`, `gx-section` |
| Button | `gx-btn` + `--primary` / `--secondary` / `--ghost`, size `--sm`; toggle via `aria-pressed` |
| Link | `gx-link` |
| Card | `gx-card`, `__head`, `__title`, `__subtitle`, `__body`, `__body--flush`, `__foot` |
| KPI tile | `gx-kpi` (`button` when it filters), `__icon--brand|warning|success|info`, `__label`, `__value`, `__hint` |
| Badge | `gx-badge` + `--info|warning|success|danger|neutral`, `--plain` (no dot) |
| Progress | `gx-progress`, `__track`, `__bar` (`.is-done`, `.is-low`), `__value` |
| Form | `gx-field`, `gx-label`, `gx-input`, `gx-select`, `gx-search`, `gx-check-row` |
| Segmented control | `gx-segmented`, `__btn[aria-pressed]` |
| Toolbar | `gx-toolbar`, `__row`, `__actions`, `__meta` |
| List rows | `gx-list`, `gx-row` (`__main`, `__title`, `__meta`, `__side`) |
| Task item | `gx-task`, `__title`, `__meta` (`.is-overdue`) |
| Tiles | `gx-tiles`, `gx-tile`, `__title`, `__desc` |
| Empty state | `gx-empty` (`--compact`), `__icon`, `__title` |
| Dialogs | `<dialog class="gx gx-modal">` (`__head`, `__title`, `__body`, `__foot`), `gx-alertdialog` |
| Icon | `<svg class="gx-icon [gx-icon--sm|--lg]" aria-hidden="true"><use href="#gx-i-NAME"/></svg>` |
| Utilities | `gx-sr-only` |

Component classes added with F-20 … F-23 (section 8 of `gx.css`, behaviour in `static/ui/gx-ui.js`):

| Component | Classes / API |
|---|---|
| Data table | `gx-table-wrap` > `gx-table` (`--compact`), `__primary`, `__num`, `__actions`; sortable via `<table data-gx-sortable>` + `<th data-sort="text|number">` (optional `data-sort-value` on cells); clickable rows `<tr data-href>`; `gx-pager` |
| Form | `gx-form`, `gx-form-grid` (`gx-field--wide`), `gx-field`, `gx-label` (+ `gx-required`), `gx-input`, `gx-select`, `gx-textarea`, `gx-hint`, `gx-field-error`, `aria-invalid="true"`, `gx-switch` (`__track`), `gx-file`, `gx-form-actions` |
| Alert | `gx-alert` + `--info|success|warning|danger`, `__title`, `__body` |
| Toast | `GX.toast(message, 'success'|'info'|'warning'|'danger', [ms])` – host `.gx-toasts` is created on demand (live region) |
| Confirm | `GX.confirm({title, message, confirmLabel, danger}) → Promise<boolean>`; declarative `data-gx-confirm="…"` (+ `-title`, `-label`, `-danger`) on a form or submit button |
| Tabs / breadcrumb | `gx-tabs`, `gx-tab[aria-selected]`, `gx-tabpanel`; `<ol class="gx-breadcrumb">` |
| Stepper | `gx-stepper`, `gx-step` (`is-current`, `is-done`) |
| Misc | `gx-btn--danger|--danger-ghost|--block|--lg`, `gx-dl`, `gx-code`, `gx-pre`, `gx-card--narrow`, `gx-modal--lg`, `gx-hidden` |
| Standalone pages | `gx-auth`, `gx-auth__card|logo|title|subtitle|lang|divider` (login, public pages) |
| JS helpers | `GX.csrf()`, `GX.fetch(url, opts)` (adds CSRF header), `GX.post(action, fields)` (form POST with CSRF) |

Pages **without** the shell (login, public assessment) include `~{navigation :: navHead}` in `<head>` and
`~{navigation :: standalone}` in `<body>` (icon sprite, `GX_MESSAGES`, `GX.t`) instead of `mainNav`.

Pagination for tables and the remaining components (date picker, combobox) are not needed yet; add on demand.


### 6.4 Layers, breakpoints
* z-index: app bar `1200`, app bar with open menu `10010` (above legacy sticky bars at 9998), dialogs use the
  native top layer (`showModal()`), session-expiry overlay `9999`.
* Breakpoints: ≥1760 full app bar; <1760 search collapses to icon; 1280–1599 nav icons and brand text hidden;
  1280–1439 user name hidden; **<1280 drawer navigation** (icons and brand text return); <760 compact phone layout.

---

## 7. JavaScript conventions
* One IIFE per file, `'use strict'`, no new globals except the shared `window.GX` namespace
  (`GX.t`, `GX.normalize`).
* Hook behaviour with `data-gx-*` attributes or ids, never with styling classes.
* Use `hidden` attribute / `aria-expanded` / `aria-pressed` for state; CSS reacts to them.
* CSRF for `fetch`: read `_csrf` header/token from the page (see `personal-settings.js`,
  `data-csrf-header` / `data-csrf-token`) and send it on every state-changing request.
* Persist UI preferences in `localStorage` under versioned keys `gx.<page>.<thing>.v1`.
* Ids used by shared scripts must stay stable: `sessionTimerDisplay`, `sessionTimeRemaining`,
  `sessionExpiryOverlay`, `sessionExpiryCountdown`, `personalSettingsDialog/Open/Close/Form/Status`,
  `mailForNewTasks`, `logoutForm`.

---

## 8. Security notes
* Static GX assets are under `/ui/**`, which is listed in `SecurityConfig.PUBLIC_URLS` so that public pages
  (login, assessment-direct) can use the design system.
* Data passed into JavaScript must use Thymeleaf JS inlining (`/*[[${...}]]*/`) – it JSON-escapes values.
  Never concatenate user data into inline scripts or `th:utext`.
* `?lang=` is validated against the configured list; unknown values are ignored.
* Logout is a POST form (CSRF-protected) inside the account menu.
* Public AI guide of the direct link: `POST /assessment-direct/{obfuscatedId}/guide/{questions|answer|summary}` (the
  tokenless `/assessment-direct/guide/*` endpoints were removed from `PUBLIC_URLS` and `CSRF_IGNORED_URLS`). The controller
  (`AssessmentDirectController.checkGuideAccess`) validates token, expiry (410), password gate (401), `guideVisibleInDirect`
  (403), OPEN status (423) and a per-token+client-address limit (`DirectGuideRateLimiter`, default 30 calls / 600 s,
  `govinc.direct-guide.rate-limit.max-calls` / `.window-seconds`, HTTP 429 `srv.ai.rateLimited`) before any AI call.
  The public surface only changed shape (three entries replaced by three token-scoped ones), it did not grow.
* AI rich text (management summary) is stored and rendered through `com.govinc.util.HtmlSanitizer` (allow-list
  p, br, ul, ol, li, strong, em, h3-h5, no attributes); templates use `th:utext="${@htmlSanitizer.sanitize(...)}"`, Word
  placeholders use `HtmlSanitizer.toPlainText`. AI theme proposals (`/config/openai/suggest-theme*`) are preview only and never persisted.

---

## 9. Testing
* `UiShellI18nTest` – renders the landing page with data, checks English default, German and French switch + cookie,
  Accept-Language negotiation, fallback for unsupported languages (e.g. `it-IT`), and active-section detection on a
  legacy page; fails on unresolved message keys (`??key??`).
* `GovincPagesTest` – renders all main pages inside the shell (catches template errors).
* Run: `.\gradlew.bat :app:test --tests "com.govinc.UiShellI18nTest" --tests "com.govinc.GovincPagesTest"`.
* Visual check: responsive widths 1440 / 1024 / 768 / 390 px, keyboard-only walkthrough, both languages.

---

## 10. Migration recipe for a legacy page (for agents)
1. Pick the next row in the work plan; set `UI=IN_PROGRESS`.
2. Read the template and its controller; list all model attributes and JS hooks (ids, `data-*`, `onclick`).
3. Replace the page skeleton (section 3). Keep the controller contract unchanged unless needed.
4. Rebuild the body with GX components; move inline `<script>` blocks to `static/ui/pages/<page>.js` when they
   exceed a few lines.
5. Externalise every string (`#{}` / `GX.t`) into **both** bundles.
6. Check that no CSS class of the old markup is left behind in `gx.css` or `ui/pages/<page>.css`.
7. Run the tests in section 9; add assertions for new keys if valuable.
8. Update the work plan row (UI/I18N = DONE, date, notes).

---

## 11. Local verification
### 11.1 Dev seed data (`app.dev-seed.enabled`)
For visual checks of catalog, maturity and assessment pages a supported seed component exists:
`com.govinc.configuration.DevSeedData`. It is **off by default** (`app.dev-seed.enabled=false`) and therefore never
active in production or in the test suite.

* Enable it for one run, e.g. `--app.dev-seed.enabled=true` (command line / `--args` of `bootRun`) or the
  environment variable `APP_DEV_SEED_ENABLED=true`. Optional: `app.dev-seed.admin-email` (default
  `admin@example.com`; the user is created with role ADMIN if missing and becomes `createdBy` of the assessments).
* On `ApplicationReadyEvent` (lowest precedence, after schema creation and all other startup listeners) it creates,
  in one transaction, the catalog "Dev Seed Catalog" with a maturity model (5 answers: 0/25/50/75/100),
  2 domains x 4 controls, the org unit "Dev Seed Org Unit" and 3 assessments (OPEN / REVIEW / OPEN) and then a
  direct URL per assessment (`AssessmentUrlsService.createOrReplaceUrl`). It is idempotent (skipped when the catalog
  exists) and logs the counts read back in a new transaction, e.g.
  `[dev-seed] persisted: catalog=Dev Seed Catalog controls=8 maturityAnswers=5 assessments=3 directUrls=3`.
  The direct URLs are listed under `/assessment-direct/urls`.
* Why plain "seed through the repositories" lost the ManyToMany rows: `SecurityCatalog.getSecurityControls()`
  returns a sorted **copy**, so `catalog.getSecurityControls().add(..)` changes nothing and
  `security_catalog_controls` stays empty. The owning side must be set with `setSecurityControls(Set)` /
  `MaturityModel.setMaturityAnswers(Set)` (`MaturityAnswer.maturityModels` is the inverse side and is not written).
  No startup initialiser touches the join tables, so nothing drops them later.

---

## 12. Known product questions

### 12.1 Domain averages: Word report counts unanswered controls as 0, PDF and UI average answered controls only
Status: **decided and implemented 2026-11-26** - DECISION (product owner): option B, unanswered applicable controls count as 0 in every domain average. Word already did this; `AssessmentReporter` (PDF chapter 4) now divides by all applicable controls of the domain, and `initializeMaturityRatingChart()` in `static/assessment-details.js` counts every applicable control (empty selection = 0) so domains without answers are drawn at 0. The overall "Average Score" (PDF chapter 3, Word/UI compliance block, `ComplianceService`) is unchanged: still answered controls only. The analysis below describes the situation before the change.

**What differs**

| Output | Class / method | Population of a domain average |
|---|---|---|
| Word report, chapter "Average Maturity Rating by Domain" (bar chart + table) | `AssessmentReporterWord`, domain stats loop before `buildDomainAveragesTable(...)` | **every applicable control of the domain** (`assessment.getEffectiveControls()` minus not-applicable). A control without answer row (`answerMap.get(id) == null`) or an answer row without maturity answer contributes `score = 0` and still counts in the divisor (`stats[0] += score; stats[1]++`). The "Controls" column shows the applicable controls, not the answered ones. |
| PDF report, chapter "4. Domain Overview Table" (and the "Average Score" in the summary table of chapter 3) | `AssessmentReporter.createPdfReport`, loops over `scoresByControl` | **only controls that have an answer row** (`answerMap.containsKey(ctrl.getId())`, not-applicable rows excluded). Unanswered controls are skipped in numerator and divisor; a domain without any answer shows `0.0`. |
| UI, assessment-details > Results tab, chart "Average maturity rating by domain" | `static/assessment-details.js` `initializeMaturityRatingChart()` | **only controls with a selected maturity answer** (reads the live `select.answer-select`, skips not-applicable rows and empty selections). A domain without any answer is not drawn at all. |
| Word, compliance block ("Average Score" row) and UI compliance card ("Average maturity score") | `AssessmentReporterWord.buildComplianceTable`, `ComplianceService` | answered controls only (`scoreCount`), same as PDF/UI. |

So the Word domain table and chart are the odd one out; the overall "Average Score" is answered-only in Word (compliance block), PDF and UI, which makes the Word report internally inconsistent as well.

**Example** - domain "Access control" with 4 applicable controls, two answered "Managed" (rating 75) and two not yet answered:

* UI chart: (75 + 75) / 2 = **75.0**
* PDF domain overview: (75 + 75) / 2 = **75.0**
* Word domain table and bar chart: (75 + 75 + 0 + 0) / 4 = **37.5** (controls column: 4)

A domain with no answers at all: UI shows no bar, PDF shows `0.0`, Word shows `0.0` (4 controls).

**Secondary differences found on the way**: (a) the PDF counts an answer row with a null maturity answer as answered with score 0 (via `AssessmentControlAnswer.getScore()`), the UI does not; (b) the PDF domain table order follows a `HashMap` (`groupingBy`), Word follows catalog order and the UI sorts by name.

**Options for the decision**: A) answered-only everywhere (change `AssessmentReporterWord` domain stats to skip controls without a maturity answer; keep the "Controls" column as `answered / applicable`); B) treat unanswered as 0 everywhere (PDF and UI would drop to 37.5 for the example, UI chart would also have to show unanswered domains); C) keep the difference but label the Word table ("unanswered controls count as 0").
