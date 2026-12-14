# Govinc UI/UX Style Guide

Status: 2026-11-21 · Audience: product owners, designers, developers, AI agents
Companion documents: [Technology & architecture](ui-technology-architecture.md) · [Work plan](ui-modernization-workplan.txt)

This guide describes the **look, feel and behaviour** of Govinc from the user's point of view.
Reference implementation: the home page (`/`) and the application shell (top bar) on every page.

---

## 1. Design principles

1. **Calm and professional.** Govinc is a governance tool used for hours a day. Neutral surfaces, one brand
   colour, colour only where it carries meaning (status, progress, primary action).
2. **Clarity before density.** Every page answers "Where am I? What is the state? What can I do next?"
   within the first screen.
3. **One way to do things.** The same task looks and behaves the same everywhere (lists, filters, dialogs,
   buttons). Users learn once.
4. **Fast for experts, obvious for newcomers.** Visible menus with descriptions for occasional users,
   `Ctrl/⌘ + K` search and remembered filters for power users.
5. **Accessible by default.** Keyboard-operable, visible focus, sufficient contrast, screen-reader labels.
6. **Speaks the user's language.** Every word is translatable; dates follow the chosen language.

---

## 2. Page anatomy

```
┌──────────────────────────────────────────────────────────────────────────────┐
│ App bar: Logo │ Home  Assessments▾  Security Framework▾  …  │ 🔍 ⏱ 🌐 Avatar▾ │
├──────────────────────────────────────────────────────────────────────────────┤
│ Eyebrow (context, e.g. date or parent area)                                  │
│ Page title                                                 [Secondary] [Primary]
│ Subtitle – one sentence explaining the page                                  │
│                                                                              │
│ KPI tiles (optional)                                                         │
│ ┌ Card ───────────────────────────────┐ ┌ Card (side) ───────┐               │
│ │ Title · subtitle            meta    │ │                    │               │
│ │ Toolbar (search, filters)           │ │                    │               │
│ │ Content (list / table / form)       │ │                    │               │
│ └─────────────────────────────────────┘ └────────────────────┘               │
└──────────────────────────────────────────────────────────────────────────────┘
```

* Content width is limited to 1440 px and centred; generous outer spacing (24 px desktop, 12 px phone).
* The **primary action** of a page (e.g. *New assessment*) sits top-right in the page header, as the only
  filled brand-coloured button. Secondary actions are outlined buttons to its left.
* Content is grouped in **cards** (white surface, subtle border, rounded corners) on a light grey background.

---

## 3. Navigation

### App bar (always visible, top)
* **Logo / organisation name** – returns to Home.
* **Main areas** – Home, Assessments, Security Framework, Organisation, Reporting, Governance, Administration.
  Users only see areas their role permits.
* Clicking an area opens a **mega menu**: area title and description, then pages with an icon, a name and a
  one-line description. Large areas are split into labelled columns (e.g. Administration: *Users & access,
  Appearance, Artificial intelligence, System*).
* The **current area** is highlighted with a lighter background and an accent underline; the current page is
  highlighted inside the menu.
* **Search** (magnifier or `Ctrl/⌘ + K`): type any page name or keyword (in the current language), use
  ↑/↓ and Enter. Only pages the user may open are listed.
* **Session timer**: shows remaining session time; turns red and pulses in the last 2 minutes, followed by a
  dialog offering *Stay signed in*. Any click or key press extends the session automatically.
* **Language** (globe): switches the interface language immediately and remembers it on this device.
* **Account menu** (avatar with initial): name, role, *Personal settings*, *Sign out*, application version.

### Small screens (< 1280 px)
The areas move into a **slide-in drawer** opened with the ☰ button. Areas expand like an accordion; the
current area opens automatically. Tapping outside or pressing Esc closes the drawer.

---

## 4. Colour

| Role | Usage | Default |
|---|---|---|
| Brand | Primary buttons, links, selected states, focus ring, icons in tiles | Configurable (*Administration → Layout & theme*), default `#2274A5` |
| Accent | Small highlights only (active area underline, avatar) | Configurable, default `#FF9505` |
| App bar | Dark navy with a subtle brand-tinted gradient | derived |
| Background | Page background | `#F4F6F9` |
| Surface | Cards, menus, dialogs | `#FFFFFF` |
| Text | Primary / secondary / tertiary | `#101828` / `#475467` / `#667085` |

**Status colours are fixed and carry meaning – never use them decoratively:**

| Meaning | Colour | Examples |
|---|---|---|
| Information / in progress | blue | Assessment *Open*, task *In progress* |
| Attention / waiting | amber | Assessment *In review*, task *Ready for approval* |
| Success / finished | green | Assessment *Completed*, 100 % progress |
| Error / overdue | red | Overdue due date, failed save |
| Neutral / archived | grey | Assessment *Closed*, task *Identified* |

Status is always shown as **text + colour** (badge with dot), never colour alone.

---

## 5. Typography

* System UI font stack (Segoe UI on Windows) – crisp, familiar, no download. Admins may set a different
  font family in *Layout & theme*.
* Base size 14 px; line height 1.5.
* Scale: page title 32 px bold · card title 16 px semibold · body 14 px · meta/help 13 px · labels 12 px semibold.
* **Sentence case everywhere** ("Create assessment", not "Create Assessment"). Uppercase only for small
  group labels in menus.
* Numbers in KPIs and timers use tabular figures so they do not jump.

---

## 6. Icons

* One consistent line-icon set (24 px grid, rounded strokes), rendered in the current text colour.
* Icons support a label – they never replace it, except for universally known icon buttons (search, close,
  menu), which always have a tooltip and screen-reader label.
* No emoji as icons.

---

## 7. Components & behaviour

### Buttons
| Type | Look | Use |
|---|---|---|
| Primary | Filled brand colour | The one main action of a page or dialog |
| Secondary | White with border | Other actions |
| Ghost | Text only | Low-emphasis actions (*Reset filters*) |
| Toggle | Secondary that turns tinted when active | On/off filters (*Only mine*) |

Labels start with a verb ("Create campaign", "Sign out"). Destructive actions are red and always confirmed.

### Cards
Header with title (+ optional subtitle and meta on the right, e.g. "5 of 12"), body, optional footer link
("All tasks →").

### KPI tiles
Icon, label, large number, one-line hint. When a tile represents a filter, clicking it applies the filter to
the list below (and clicking again removes it); the active tile shows a brand-coloured ring.

### Lists (rows)
* Each row is fully clickable and opens the item.
* Row layout: **title** (bold) · meta line with small icons (org unit, catalog, leader, date) · status badge ·
  progress bar with percentage.
* Hover highlights the row; keyboard focus shows a brand outline.

### Search & filters
* A **search field** filters as you type (all words must match; accents ignored).
* A **segmented control** for the most important dimension (status): *All · Active · Open · In review · Completed*.
* Further filters as labelled dropdowns (period, person, catalog) plus sort order.
* Result count is always visible ("3 of 12"). Filters are **remembered** per browser.
* When nothing matches, an empty state explains it and offers *Reset filters*.

### Empty states
Round icon, short title ("No assessments yet"), one helpful sentence, and – if the user may – the action that
fills the empty state ("New assessment").

### Dialogs
* Centered, white, rounded; dimmed and slightly blurred background.
* Title top-left, close (×) top-right; Esc and clicking outside close non-critical dialogs.
* Critical dialogs (session expiry) have a single clear action.

### Progress
Thin bar with percentage at the right; brand colour while in progress, green when complete.

### Feedback
* Saving shows "Saving…" then "Saved." next to the control (live region for screen readers).
* Errors say what happened and what to do ("Could not save settings. Please try again.").
* (Planned) Toast notifications for background actions; confirmation dialog instead of browser `confirm()`.

---

## 8. Language & wording

* Supported: **English** (default), **German** and **French**; more languages can be added without code changes.
* Language is chosen via the globe menu or *Personal settings → Display language*; otherwise the browser
  language is used if supported.
* Dates follow the language: English `Nov 21, 2026`, German `21.11.2026`, French `21/11/2026`; long dates on the home page
  ("Saturday, November 21, 2026" / "Samstag, 21. November 2026" / "samedi 21 novembre 2026").
* Tone: concise, friendly, professional; address the user as "you" (German: formal "Sie", French: formal "vous").
* Use the same term for the same thing everywhere (e.g. *Assessment*, *Org unit*, *Catalog*, *Control*).
* Avoid abbreviations in labels; explain domain terms in descriptions.

---

## 9. Accessibility checklist

* All functions reachable by keyboard; logical tab order; visible focus ring (brand colour).
* "Skip to main content" link appears on first Tab.
* Text contrast ≥ 4.5:1; interactive targets ≥ 32 px high (38 px for primary controls).
* Every icon-only button has a label; decorative icons are hidden from screen readers.
* Menus and toggles expose their state (`aria-expanded`, `aria-pressed`, `aria-current`).
* Motion is subtle (≤ 220 ms) and disabled when the OS requests reduced motion.

---

## 10. Responsive behaviour

| Width | Behaviour |
|---|---|
| ≥ 1760 px | Full app bar incl. search field with shortcut hint |
| 1280 – 1759 px | App bar compacts progressively (search icon, then area icons and user name hidden) |
| < 1280 px | Areas in slide-in drawer; KPI tiles 2 per row; side column moves below the main list |
| < 760 px | Phone layout: single column, filters stack, logo-only app bar |

No page may scroll horizontally (wide tables scroll inside their card).

---

## 11. Do & don't

| Do | Don't |
|---|---|
| One primary button per view | Several competing filled buttons |
| Status as badge with text | Coloured text or colour-only indicators |
| Explain empty screens and offer the next step | Blank areas or "No data" without context |
| Keep labels short and in sentence case | Title Case, ALL CAPS, emoji in labels |
| Use cards on the grey background to group content | Nested boxes with heavy borders, gradients, shine effects |
| Reuse existing GX components | Page-specific colours, fonts or spacing |

---

## 12. Accessibility audit (2026-11-21)

Work item F-25, target WCAG 2.2 AA. Method: axe-core 4.x (tags `wcag2a`, `wcag2aa`, `wcag21a`, `wcag21aa`, `wcag22aa`, plus `best-practice` in the second pass) run in a browser against a seeded dev instance (admin; assessments 1-3, catalog 1, org units), 85 URLs in English (all pages of the work plan, incl. create/edit pages, public pages login / assessment-direct / not-authorized / error), 12 pages repeated in German, plus every `<dialog>` of the key pages forced open (assessment details 17 dialogs, create, lists, governance, admin), the app-bar menus, command palette and personal settings dialog. Keyboard flows were tested with real Tab/Enter/arrow key presses (see below). Violations counted as axe nodes.

| Page(s) | Before | After |
|---|---|---|
| `/login` | 1 (contrast, primary button) | 0 |
| `/assessment-direct`, `/assessment-direct/{token}` | 0 / 1 (contrast) | 0 / 0 |
| `/` (landing) | 4 (contrast 2, label-in-name 2) + 3 best-practice (`role=listitem` on links) | 0 |
| `/assessment/list` | 6 | 0 |
| `/assessment/{id}` (3 seeded ids; all 3 tabs, 17 dialogs) | 2-3 each + 1 best-practice (presence strip outside landmark) | 0 |
| `/assessment/create`, `/create-campaign` | 3 each | 0 |
| `/assessment-urls-list` | 8 | 0 |
| `/reporting/compare` | 2 | 0 |
| Framework: stereotypes, controls, catalogs, domains, capabilities, maturity models/answers (list + create/edit + mapping, 23 URLs, `/security-control/list` incl.) | 2-4 each (sum 70) | 0 (`/security-control/list`: see remaining) |
| Organisation: org units list/create/edit, org services, assessments by org service, mapping (12 URLs) | 2-3 each (sum 33) | 0 |
| `/orgunits/tree-view`, `/orgunits/tree-view/1` | 3 each (label-in-name) | 1 each (tree node, see remaining) |
| Reporting: compliance view/checks/edit, org-unit reporting, capability reports, statistics, compare (13 URLs) | 2-4 each (sum 43) | 0 |
| Governance: deviation analysis, projects, project detail, tasks | 3-4 each (sum 13) | 0 |
| Administration: users (3), auth, external access, API keys, layout, image upload, organisation, OpenAI, AI cache, general, database, e-mail, error log (15 URLs) | 2-7 each (sum 49) | 0 |
| `/not-authorized`, `/error`, unknown URL | 3-4 each | 0 |
| Command palette, user/language menus, mega menus (6), personal settings dialog, GX.confirm, toasts | 1 (palette: `aria-selected` on links) + 2 (label-in-name) | 0 |
| **Total (85 URLs incl. login)** | **268 serious** (`color-contrast` 104 nodes, `label-content-name-mismatch` 164) | **2** (tree node; +8 on `/security-control/list` until the new i18n key is merged) |

German spot check (12 pages incl. assessment list/details/create, tree view, compliance, governance tasks, users, layout, statistics, OpenAI; later extended to 56 URLs): same result as English; one German-only finding (label-in-name on the history buttons, see below).

### What was fixed

* **Colour contrast (light theme).** Brand colour is admin-configurable and the default `#007bff` gave 3.97:1 with white text. New tokens: `--gx-brand-action` (fill behind white text, brand mixed 15 % toward black) is used by `.gx-btn--primary`; `--gx-brand-fg` (brand as text/icon colour, 22 % toward black) is used by `.gx-link` and friends (both only where `color-mix()` exists, otherwise the plain brand colour); `--gx-text-3` darkened from `#667085` to `#5a6478` (4.38:1 on tinted menu rows). Dark theme keeps its own `--gx-brand-fg`. The brand preview in Layout & theme uses the same darkened values.
* **Non-text contrast.** New token `--gx-control-border` (`#858fa1`, 3.2:1) for input / select / textarea borders; table sort affordance uses `--gx-text-3`.
* **Focus visibility.** `.gx-btn:focus-visible` now draws a 2 px solid outline (brand text colour, offset 2 px) instead of a 38 %-alpha ring only.
* **Labels / names (WCAG 2.5.3).** Language button name is now "Language EN" (visible text "EN" contained); user menu button no longer overrides its content with `aria-label` (visually hidden "Account menu" + visible name/role).
* **Command palette.** Proper combobox/listbox: `role=combobox` + `aria-controls` + `aria-activedescendant` on the input, `role=listbox` / `role=option` (was `aria-selected` on links), empty state is a live `status`.
* **Roles.** Removed `role=listitem` on `<a>`/`<button>` rows (landing latest assessments, predecessor picker), removed `aria-haspopup="true"` (implies a menu) from the Reports disclosure button, presence strip is a labelled `region`.
* **Keyboard / focus.** Session-expiry warning moves focus to "Keep session" and restores it afterwards; toasts pause their auto-dismiss on hover/focus (2.2.1); landing KPI scroll respects `prefers-reduced-motion`; sort buttons and breadcrumb links have a 24-28 px target height; create-assessment error messages are linked with `aria-describedby`.
* **German label** of the version history buttons ("Verlauf" visible, long label did not contain it) via new key `a11y.securityControls.action.historyNamed` (pending files `a11y.en/de.properties`).

### Verified without findings

* Skip link: first Tab focuses it, Enter moves focus to `#gx-main`. One `main`, one `h1`, banner/nav landmarks with labels, `lang` attribute follows the UI language, heading order, table header scope, image alt, no duplicate ids on the 53 pages scanned, no keyboard traps, no horizontal scroll at 390 and 320 px (12 pages).
* Tab order and visible focus on assessment list, create, security controls (24-26 consecutive Tab stops each: no hidden or ring-less stops).
* Mega menus and language/user dropdown: Enter opens (`aria-expanded`), Tab enters the panel, Esc closes and returns focus to the trigger.
* Tabs (assessment details, users, organisation details, user picker): roving tabindex, arrow keys, Home/End (assessment details).
* Dialogs (assessment wizard, e-mail, import, GX.confirm): initial focus inside, Tab stays inside, focus returns to the opener on close; danger confirm focuses "Cancel". Esc is native `<dialog>` behaviour and was verified by code reading only (the test browser does not deliver Esc to native dialogs).
* Tree view (arrow keys, roving tabindex), governance status menu (`role=menu`, arrows, Esc, focus return), charts have `role=img` + label, reduced motion disables animations inside `.gx`.

### Remaining / known issues

* ~~**Org tree node (`.gx-ot-node`, 1 serious per tree page)**~~ - fixed by A11Y-1, see "Follow-up" below.
* `/security-control/list` shows 8 label-in-name findings until the lead merges `a11y.*` pending keys into the bundles (the template already references the new key).
* ~~axe reports "needs review" for the app bar text (gradient background, ~11 items per page)~~ - measured and fixed by A11Y-5 (all text >= 4.8:1 for 13 brand colours and both themes), see "Follow-up: A11Y-5" below.
* ~~Dark theme was not audited~~ - audited by A11Y-4, see "Follow-up" below.
* ~~The brand accent colour chosen by an admin is not contrast-checked~~ - A11Y-3: the layout page now shows a contrast hint, see "Follow-up" below.
* ~~Several JS pages were only audited in their initial/empty state~~ - re-audited with populated data by A11Y-4, see "Follow-up" below.
* Not tested with an actual screen reader (NVDA/VoiceOver): still a manual step, with a proxy test and a 10-step script, see "Follow-up: A11Y-5" below. ~~Lighthouse~~ (A11Y-5: 100 / 100 everywhere) and ~~table captions~~ (A11Y-5: 8 tables captioned) are done.
* ~~Esc handling of native `<dialog>` and the session-expiry overlay are unverified in the test browser.~~ Verified in the real Chromium of the e2e suite by A11Y-5.

### Follow-up: A11Y-1, A11Y-3, A11Y-4 (2026-11-21)

Method as above (axe-core, tags `wcag2a`, `wcag2aa`, `wcag21a`, `wcag21aa`, `wcag22aa`, `best-practice`), dev seed instance with data created through the UI. Dark theme was checked two ways: real preference (`localStorage["gx.theme.v1"]="dark"` + reload, 48 URLs) and `document.documentElement.dataset.gxTheme` toggled in place for dynamic states (dialogs, wizard steps). Violations counted as axe nodes.

**A11Y-1 org tree (`/orgunits/tree-view`, `/orgunits/tree-view/1`): 1 -> 0 each.** The `treeitem` (`.gx-ot-node`) now contains only the unit name (one `<text>` with `<tspan>` lines, so its visible text is a prefix of the accessible name "name, leader: x"). The decorative repeat of the name in the bar and the leader text are `aria-hidden` text in a separate layer `#orgTreeActions`, a sibling of the `role=tree` group, panned/zoomed with it; each unit has a `role=group` "Actions for {name}" with the link and the Edit / Delete / "+" buttons. Moving the controls into a group *inside* the tree failed `aria-required-children` (axe: only treeitem/group-of-treeitems allowed), hence the separate layer. Keyboard model unchanged and re-tested with real key presses: arrows / Home / End move between units (roving tabindex), Enter drills down, `+`/`-` zoom, Tab from the selected unit reaches Latest assessment, Edit, Delete, Add child in that order, Edit opens the dialog with focus inside, a picker opened from it stacks (focus inside the top dialog, returns to "Choose" on close). Layout and colours unchanged (screenshot compared).

**A11Y-4 populated and dark pass.**

| State (light and dark) | Result |
|---|---|
| `/assessment/1`: all answered (8 controls, domains expanded, 2 comments), tabs Controls / Details / Results with charts | 0 |
| Wizard dialog (open, after "Next"), e-mail dialog, import dialog (upload, review table with 3 proposals, direct-apply result; upload mocked), guide dialog, all Details dialogs (rename, org unit, compliance check, status, org services, users, interviewees), picker over the e-mail dialog (user pick, corporate directory) | wizard 8 + e-mail 7 before, 0 after (see fixes); rest 0. Focus: initial focus inside, Tab trapped, focus returns to the opener, a stacked dialog gets the focus and the lower dialog stays open |
| `/assessment-direct/{token}`: answered (8 controls, comments, autosave "Saved."), guide dialog (static), finalize confirm, read-only state after finalizing | 0 |
| `/security-control/list` (8 rows) + import wizard steps 1-5 with a CSV | 0 |
| Org tree with 4 units, edit dialog, delete confirm | 0 |
| Users, org units, org services, assessments, catalogs, domains, capabilities, maturity models/answers, mapping, URL list (rows present) | 0 |
| Governance after creating a project and a task through the dialogs: projects, project detail, create-project / create-task dialog (empty and filled), status menu, tasks, deviation analysis | 0 |
| Capability + report created through the UI: capability form, list, report form, report edit (capability assigned), report view/progress, "Controls" dialog, assessment list dialog | 0 |
| Compliance check created through the UI: create form with thresholds, list, view with org unit picker and result | 0 |
| Statistics (charts + tables), landing, org-unit reporting, org service assessment (edit with answers, simple view with e-mail dialog) | 0 (org service e-mail: 1 `color-contrast` before in dark, see fixes) |
| Real dark preference, 48 URLs (all pages with data incl. admin) | 0 on all 48 |

Chart colours (`GX.theme.chartColors()`) measured against the card surface: light 3.1-7.7:1 (accent bars 3.13:1, graphical objects need 3:1), dark 5.5-9.7:1; grid lines are decorative.

*Fixes made in A11Y-4*

* **Quill e-mail editors** (assessment and org service e-mail dialogs): the 7 toolbar buttons had no name (`button-name`). New `GX.labelQuill(quill)` in `gx-ui.js` sets `aria-label` on the toolbar buttons and `role=textbox` / `aria-multiline` / `aria-label` on the editing area; called from `assessment-email.js` and `osa-email.js`.
* **Quill on the dark theme** (new generic block at the end of `gx.css`): toolbar icons (`stroke` / `fill`), borders, placeholder and links use GX tokens; the default link colour failed `color-contrast` on the dark surface.
* **Wizard progress dots** (`assessment-details.css`): hit area was 14 px (target-size, WCAG 2.5.8); the buttons are now 24 x 24 px with the visible 14 px dot drawn by `::before`.

**A11Y-3 contrast hint (`/config/layout`).** Under the brand, brand (dark) and accent colour inputs a `role=status` region (`.lc-contrast`, linked with `aria-describedby`) shows the WCAG ratio of white text on the colour (identical to the colour on white), computed client-side in `layout-config.js` with the relative-luminance formula, updated 300 ms after the last `input` event. Below 4.5:1 it is a `gx-alert--warning` ("Low contrast ... choose a darker colour"), otherwise a plain hint ("meets WCAG AA"). Texts via `GX.t('a11y.layoutConfig.contrast.low|ok')`. Verified: default brand `#007bff` -> 3.98:1 (warning), `#ffcc00` -> 1.51:1, accent `#0b3d91` -> 10.04:1 (ok); the page itself has 0 axe findings in light and dark. The check is on the raw colour; the application darkens the brand for buttons / links (`--gx-brand-action`, `--gx-brand-fg`), so the default `#007bff` shows the warning although the rendered buttons pass (preview below shows the rendered result).

**Remaining after this pass**

* New `js.a11y.*` keys are pending (`a11y2.en/de.properties`, 11 keys); until merged the UI falls back to the English defaults (also in German).
* Not covered: similarity analysis result of the controls import (step 3 analysis, needs AI), the AI answering guide with generated questions (needs an AI key; the dialog was checked statically), assessment wizard answers saved through the AI guide, Word report progress dialog, Esc key in native dialogs and a real screen reader.
* axe "needs review" items (app bar gradient text, text over images) were not resolved automatically.
* Side effect of the audit on the dev instance only: `/assessment/1` was finalized ("In review") by the direct-link test.

### Follow-up: A11Y-5 - dialog keyboard, Lighthouse, screen-reader proxy, app-bar contrast (2026-11-21)

Four items that were "known limits" of the first audit. Everything is reproducible with the opt-in e2e suite (`e2e/README.md`): `tests/dialogs-keyboard.spec.ts` (54 tests), `tests/aria-snapshots.spec.ts` (9), `tests/appbar-contrast.spec.ts` (1), `npm run lighthouse`.

**1. Escape and keyboard on dialogs (real Chromium of the e2e suite).** 36 dialog cases, each: opened from the keyboard (Enter on the focused opener), `:modal` + accessible name, Tab / Shift+Tab never reach the page behind (focus may leave to the browser UI), **Escape closes**, focus returns to the opener. Covered: GX.confirm (maturity model delete, assessment delete = danger variant), personal settings, command palette (button and Ctrl+K), org unit pickers (create assessment, org unit form, deviation analysis, assessment details), predecessor picker, user pickers (single: org unit leader; multi: assessment e-mail), assessment details dialogs (wizard, e-mail, import, rename, compliance check, status, org services, stereotypes, users, interviewees, governance task for a control, direct URL, Word report progress), governance project / task create, OpenAI add provider, database import / extract, security controls import wizard and history, catalog delete, users Azure import and delete, direct URL password, layout font picker, org tree edit dialog (SVG button). Plus: stacked dialogs (picker over e-mail dialog, org unit picker over tree edit dialog: Escape closes only the top one, focus goes back into the lower dialog), non-closable overlay, backdrop click on `data-gx-modal-static` dialogs, the session-expiry `alertdialog`, public direct guide, and Enter / Space / arrows on mega menus, language and user menu (Enter opens, Tab enters, Escape closes and focuses the trigger, Space toggles), assessment tabs (arrows, Home, End, wrap, roving tabindex), users tabs, user picker tabs, domains (`details`), expand-all and filter switch, sortable headers (`aria-sort`), org tree nodes (Space) and actions, governance status menu (Enter, arrows, Escape, apply), org unit picker.

| # | Defect found | Fix |
|---|---|---|
| 1 | Personal settings: after Escape the focus was lost (`<body>`): the opener is an item of the user menu, which closes when the item is activated | `gx-ui.js`: the opener is remembered when a modal dialog opens; if it is no longer rendered after the dialog closed, the focus goes to the control that owns the hidden panel (`aria-controls`) |
| 2 | Word report progress dialog (opened from the Reports popover): same | same generic fix (focus returns to the "Reports" button) |
| 3 | Assessment wizard: closing (Escape or X) reloads the page, so the focus was lost | `assessment-wizard.js` stores the opener id in `sessionStorage` before the reload and focuses it after `load` |
| 4 | User picker tabs: an arrow key moved the focus to the tab, 30 ms later to the search field, so the tab list could not be traversed with the keyboard | `user-picker.js`: the search field is only focused when the tab was not chosen with the arrow keys |
| 5 | Deviation analysis loading overlay: a repeated Escape closed it (Chromium closes a dialog whose `cancel` was prevented when Escape is pressed again without a user activation) | `governance-deviation-analysis.js`: re-opens while the form is submitting |
| 6 | (found on the way) `/create-assessment` rendered the form with an empty catalog list | see F-43: 302 to `/assessment/create` |

Verified without findings: all other dialog cases, focus trap everywhere, stacked dialogs, `data-gx-modal-static`, the session-expiry alert dialog (focus on "Keep session"; the next key press counts as activity and dismisses it, no trap), mega menus, tabs, status menu. By design: the Word report dialog closes with Escape (no close button, so it is also the keyboard escape hatch; the download continues). Not covered (needs data the dev seed lacks): AI cache detail, organisation-details style settings (after a template upload), capability report / compliance view dialogs, OpenAI provider edit, project "changes" / "linked tasks", deviation gap dialogs.

**2. Lighthouse 13 (accessibility + best-practices), Playwright Chromium, light and dark.** `npm run lighthouse`: 36 pages (login and the two public direct pages anonymously, 33 pages as admin: landing, assessment list / details x2 / create / URLs / stereotypes, org units list / create / tree, org services, catalogs, controls list / create, domains, capabilities, maturity models / answers, compliance checks, capability reports, governance projects / tasks / deviation analysis, org unit reporting, compare, statistics, users, config general / layout / OpenAI / database / e-mail / authentication) and 17 interaction states in snapshot mode (assessment with all domains expanded, details tab, results tab, e-mail / import / wizard / rename dialogs, delete confirm, command palette, mega menu, user menu, language menu, personal settings, governance task dialog, import wizard, org unit picker, org tree edit dialog), each in light and dark = **106 runs, 106 x accessibility 100 and 106 x best-practices 100, 0 failed audits** (every run records the `data-gx-theme` it audited: all 53 dark runs were dark). One intermediate run showed 96 / 96 on `/login` (4 console errors "refused to apply style ... MIME type text/html" + target-size): the application resources were rebuilt by Gradle during the run (static files briefly missing, the CSS then answered with the login page); a clean re-run gave 100 / 100, so it is not a defect. As expected the result equals the axe audit above (Lighthouse runs a subset of the axe rules); its additional value is the best-practice category (no console errors, doctype / charset, image aspect ratios, no deprecated APIs). No accessibility defect had to be fixed because of Lighthouse.

**3. Screen-reader proxy (`aria-snapshots.spec.ts`).** A real screen reader cannot be run in this environment, so the accessibility tree Chromium builds for assistive technology is asserted (`ariaSnapshot()`, `getByRole`, `toMatchAriaSnapshot`): login (landmarks, one h1, named fields, failed login announced as alert/status), landing (one banner / main, labelled and unique navigation names, skip link is the first Tab stop and moves the focus to `#gx-main`, heading outline without gaps, toast live regions: `role=status` polite host, `role=alert` for errors), assessment details (labelled tablist / tabs / tabpanel, progress counter in a polite status region, every answer select and comment textarea named, table names), org tree (`tree` + `treeitem` "unit, leader: x", action groups and buttons named per unit), security controls (caption, column headers, sort state, unique row-action names, live region), dialogs (personal settings snapshot, GX.confirm name + description, e-mail dialog), command palette (combobox -> listbox -> options, `aria-activedescendant`, empty state as status), mega menu (`expanded` state, named links, `aria-current`). A generic walk over every role that needs a name (button, link, textbox, combobox, tab, treeitem, option, dialog, ...) asserts that no node has an empty name. One test visits all 40 key pages and checks that every visible data table has a caption / label and named column headers.

| # | Defect found | Fix |
|---|---|---|
| 1 | 8 data tables without an accessible name: assessment list, direct URL list, API keys, compare result, public direct summary, assessment import review table, organisation-details placeholders, and one table per domain on the assessment details page | sr-only `<caption>` (existing keys where a title existed; new keys `a11y3.assessmentImport.table.caption`, `a11y3.assessmentDetails.controls.caption` with the domain name) |

*Not a replacement for a screen reader*: the tree says nothing about verbosity, reading order in browse mode, pronunciation or virtual-cursor quirks of NVDA / JAWS / VoiceOver. That stays a manual step before each release.

*Manual screen-reader script (10 steps, ~30 minutes; NVDA + Firefox or Chrome on Windows, VoiceOver + Safari on macOS; log result and version per step)*

1. **Login** `/login`: page title and language announced; Tab to the user name ("User name, edit") and password; submit a wrong password: the error is read without moving the focus.
2. **Landing** `/`: first Tab = "Skip to main content", Enter lands in the main region; landmark list shows banner, "Main navigation", main; heading list shows one level 1 and the sections below it in order.
3. **Mega menu**: on "Assessments" press Enter ("expanded"), Tab through the links (label + hint read), Escape ("collapsed", focus back on the button); repeat for the language and account menu.
4. **Command palette**: Ctrl+K ("Search, dialog"), type "users", arrow keys read each option with its position, Enter opens the page.
5. **Assessment list**: table caption read, arrow through cells (column header read with each cell), sort button states ("sorted ascending"), filter result count announced after typing.
6. **Assessment details**: tablist (arrows: "Controls tab, selected, 1 of 3"); answer a control with the select, the "x / y controls answered" counter is announced politely, the comment autosave state is announced; the domain disclosure says expanded / collapsed.
7. **Dialogs**: open "Send e-mail" ("dialog, E-mail ..."), focus lands inside, Tab cycles, Escape closes and the focus is back on the button; delete confirmation reads title and message; open the user picker from it (stacked) and close with Escape.
8. **Org tree** `/orgunits/tree-view/1`: arrow keys read "Dev Seed Org Unit, leader: Unassigned, tree view item, level 1"; Tab reaches "Latest assessment", "Edit Dev Seed Org Unit", "Delete ...", "Add child org unit to ...".
9. **Feedback**: save something (comment, status): the toast is announced without moving the focus; provoke an error (e.g. invalid file in the import dialog): announced assertively.
10. **Language and theme**: switch to German (the screen reader changes voice, `lang` follows), switch to dark with the appearance buttons ("pressed" announced); at 200 % zoom no horizontal scrolling, no loss of content.

**4. App-bar text on the gradient (axe "needs review").** `tests/appbar-contrast.spec.ts` computes the WCAG ratio of every text element in the app bar (links, brand labels, search trigger and shortcut, session chip incl. warning state, language code, user name and role, avatar initial) in the browser from the computed styles: gradient position (100deg, worst case over the corners of each element), translucent hover / active / open layers, `opacity` and the alpha of the text colour. It runs for the default theme colours and 12 brand colours (`#007bff #2274A5 #0b3d91 #ffcc00 #e91e63 #28a745 #6f42c1 #ff9505` and the extremes `#ffffff #ffff00 #00ffff #000000`, set as `--primary-blue` on `:root`; the accent colour of the avatar is varied the same way), light and dark, in the states default, hover of every link / search / language / user, open menus and the session warning (2912 measurements). **Before:** 8 of the 13 colour settings in the light theme and 6 in the dark theme had text below 4.5:1: the avatar initial (`#1d1d1d` on a dark / saturated accent colour, down to 1.25:1) and, for light brands, the user role / language code / session time at the right-hand end of the gradient (3.1:1 for `#ffffff`, 3.3:1 for `#ffff00`, 3.9:1 for `#ffcc00`, in hover / open states). **Fix (`gx.css` tokens):** `--gx-appbar-bg-2` = mix of the brand colour with the dark base where the brand's OKLCH lightness is clamped to 0.5 first (`oklch(from var(--gx-brand) min(l, .5) c h)`, 45 % light / 30 % dark theme), so even white or yellow keep >= 4.5:1 with white text incl. the hover layers; `--gx-on-accent` = black or white chosen from the accent colour's lightness (`oklch(from var(--gx-accent) calc((.6 - l) * 1000) 0 0)`) is the avatar text colour. Browsers without relative colour syntax (before Chrome 119, Safari 16.4, Firefox 128) keep the previous static dark gradient end and dark avatar text (default colours pass there). **After:** minimum 4.83:1 over all colours, themes and states.

| Theme | default | #007bff | #2274A5 | #0b3d91 | #ffcc00 | #e91e63 | #28a745 | #6f42c1 | #ff9505 | #ffffff | #ffff00 | #00ffff | #000000 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| light, worst ratio | 7.33 | 7.33 | 7.04 | 8.55 | 4.83 | 8.74 | 6.70 | 6.51 | 7.58 | 7.00 | 7.08 | 5.28 | 5.11 |
| dark, worst ratio | 9.33 | 9.33 | 9.07 | 10.30 | 4.83 | 10.59 | 6.70 | 6.51 | 9.52 | 9.00 | 9.13 | 5.28 | 5.11 |

The visible change is small: a very light brand colour now tints the right-hand end of the bar less (screenshots of the default, `#0b3d91`, `#ffcc00` and `#ffffff` were compared). The brand colour hint on `/config/layout` (A11Y-3) is unchanged.

**Remaining after A11Y-5.** A real screen reader pass (manual, script above); dialogs listed under "Not covered" in item 1; the new `a11y3.*` keys are pending (`a11y3.en/de/fr.properties`, 2 keys) - until merged the two caption kinds show `??key??` in the sr-only caption; `/security-control/list` and other pages keep 0 axe findings.
