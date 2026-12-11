# Govinc end-to-end tests (Playwright)

Browser-based end-to-end suite for the Govinc UI. It is **opt-in and intentionally outside `./gradlew test`**: it needs
a running application, Node.js and a downloaded browser, so it is neither part of the Gradle build nor of CI by default.
Nothing in `app/` or the Gradle files references this folder.

## What is covered

| Spec | Area |
|------|------|
| `auth-i18n-theme.spec.ts` | login / logout, wrong password, language switch en/de/fr/es/cs (picker, `GOVINC_LANG` cookie, persistence), theme preference (`localStorage` `gx.theme.v1`, `data-gx-theme`) |
| `assessment-details.spec.ts` | answer 3 controls, progress counter, comment autosave, reload persistence, filters, tabs (click + keyboard), wizard / e-mail / import dialogs open and close |
| `public-direct.spec.ts` | public direct page from the token in `/assessment-urls-list`: answer, comment, "ready for review" confirm dialog (cancel), invalid token; expand / collapse all domains (open and read-only assessment, state follows manual changes, keyboard, German label) |
| `org-units.spec.ts` | create org units through the form, list, tree view keyboard navigation (arrows, Home/End, Enter); list: default sort by name (natural order), `aria-sort`, quick filter (name / team leader) with count in a live region, empty state, `?q=`, Czech collation |
| `security-controls.spec.ts` | create control through the form, list shows it, delete confirm dialog (cancel, then confirm as clean-up) |
| `governance.spec.ts` | create project and task through the dialogs, dialog open/close |
| `config-smoke.spec.ts` | all `/config/*`, `/admin/auth-config`, `/users`: no console errors, no horizontal overflow at 1440 px and 390 px |
| `a11y.spec.ts` | axe-core scan (`wcag2a`, `wcag2aa`, `wcag21a`, `wcag21aa`, `wcag22aa`) of ~30 key pages in light and dark theme; serious/critical violations fail the test |
| `i18n-keys.spec.ts` | no `??key??` text (visible text, titles, aria-labels, placeholders) on any visited page in en, de, fr, es and cs |
| `navigation-search.spec.ts` | command palette with data results (`GET /api/search`): groups, secondary line, keyboard selection and Enter, debounce / no request below 2 characters, a failing endpoint only affects the data results, input validation, axe scan of the open palette |
| `data-flows.spec.ts` | security-controls CSV import wizard (5 steps, quotes / braces in names, error paths), Excel export + import dialog round trip, PDF / Word download of an assessment without answers, direct-URL password gate (wrong / right / reload / reset re-locks / remove). The database backup / restore test needs MariaDB and is skipped unless `E2E_MARIADB=1` |
| `dialogs-keyboard.spec.ts` | keyboard behaviour in the real Chromium: 36 dialog cases (GX.confirm, personal settings, command palette, org unit / user pickers, assessment details dialogs, governance, OpenAI, database, security controls import wizard, org tree edit, ...) open from the keyboard, are modal with a name, trap Tab, close with **Escape** and return the focus to the opener; stacked dialogs (Escape closes only the top one); non-closable loading overlay; session-expiry alert dialog; Enter / Space / arrow keys on tabs, mega menus, status menu, sortable headers, org tree, domains |
| `aria-snapshots.spec.ts` | screen reader proxy: accessibility-tree assertions (`ariaSnapshot()`, `getByRole`) on login, landing, assessment details, org tree, security controls, dialogs, command palette and mega menu - landmarks, heading outline, accessible names of every control, live regions, table captions / headers (see "Screen readers" below) |
| `appbar-contrast.spec.ts` | WCAG contrast of the app bar text (links, labels, chip, user, avatar) against the gradient and the hover / active / open layers for the default and 12 brand colours in light and dark theme (sets `--primary-blue` on `:root`) |
| `forms-dialogs-layout.spec.ts` | every `<dialog>` of ~35 pages force-opened at 1440 / 1024 / 768 / 390 px (inside the viewport, no horizontal scroll); catalog editor switches (visual state + persistence) and control filters; single-card edit pages are centred |
| `catalog-ai-prompt.spec.ts` | CR-007 point 3: AI summary prompt of the catalog editor (saved, built-in prompt toggle, length limit); the AI settings have no global summary prompt any more |
| `statistics-catalog-kpis.spec.ts` | CR-007 point 4: "Assessments per security catalog (last 12 months)" on `/statistics`: placed above the charts, "All catalogs" first, numbers match `/api/dashboard`, mini charts with table alternative, collapsed catalogs without activity, axe scan in light and dark theme, reduced motion, 320 px reflow |
| `users-team-leader.spec.ts` | CR-007 point 9: lead organisation units are editable when creating and editing a team leader; a unit of another leader is taken over after the confirmation list |
| `macros-email.spec.ts` | CR-007 section 1a (macro amendment): mode "Empty" for optional fields, interviewees, the step "Send e-mail" in the editor; wizard runs with own text (automatic recipients), AI preview with the `{recipientName}` placeholder and asked recipients (the AI draft is mocked with `page.route`), and a delivery error after the commit. The spec starts an SMTP server of its own and points the application at it (`POST /config/email`, it stays configured afterwards); axe checks of the new pages |
| `macros.spec.ts` | CR-007 point 1 (macros): editor (two steps, server validation, ordering rules, save / reload, try, delete with confirmation), list (filter, state, sort, `?q=`), landing section (above "My tasks", hidden without macros, tiles), customise dialog (selection, order, "new macros" hint, reset), keyboard-only wizard run (Enter through all steps, Shift+Enter back, Esc asks before discarding, result page with copy button), per-step validation with the server message, a refused / failed run creates nothing, invalid macro (deleted catalog), rights of a non-manager (needs an extra local user, see "Macros" below), full-page wizard at 320 px. `a11y.spec.ts` additionally scans the macro pages, the landing section, the customise dialog and every wizard page type (also `/macros` and `/macros/new` are in `pages.ts`) |
| `ai-flows.spec.ts` | every AI dependent flow against a local mock AI provider (see "AI flows" below): provider setup, answering guide, wizard, e-mail drafts in the sender language, management summary, CSV import (language detection, translation, similarity), theme proposal failures, deviation analysis, public direct guide, org service e-mail + guide, the "no AI configured" behaviour, and the assessment update from a document (long document, background job with progress, result list, "Undo this run", cancel, provider failure) |
| `ai-update-sources.spec.ts` | CR-008 point 1 against the mock AI (which also answers the OpenAI Responses API with the `web_search` tool): provider setting "Supports web search" (OpenAI / Anthropic only, default off, saved), "Check internet" disabled with the reason, the subject dialog (org unit on, assessment name off, free text of at most 200 characters, server-side refusal of an e-mail address), grounded result list with the "not confirmed by the interviewee" label and "Undo this run", several documents in one run (progress per file, the compile request carries the current answer and comment and the findings of all documents), translation in the five languages, 320 px reflow, axe scans of every step |

| `assessment-id-return-cia.spec.ts` | CR-008 points 2, 6, 3: the assessment ID with copy button in the top bar (no ID in the direct view, 320 px); "Return for rework" (required note, banner on the details and in the direct view in English / German, history popup, generic status dialog asks for the note, e-mail template from the note, axe checks); CIA protection needs (catalog switch, dialog with keyboard-only radio groups and live chart preview, radar chart text alternative and table, read-only direct view without write endpoint, create form block, hidden-not-deleted when switched off, axe in light/dark, 320 px) and the level texts in the general configuration. The spec switches the CIA flag of the dev seed catalog on and off again and returns assessment 2 to review at the end |

Tests are independent and repeatable on the same instance: records created by a test get a timestamped unique name,
and tests that change the (profile-stored) UI language switch back to English.

## Prerequisites

* Node.js 20+ and npm
* JDK 17+ for the application (the Gradle wrapper in the repository root is used)
* The application running **with the dev seed** (see below); the tests rely on
  `admin` / `admin`, catalog "Dev Seed Catalog" (8 controls, 2 domains, 5 maturity answers), org unit
  "Dev Seed Org Unit", assessments 1-3 (OPEN / REVIEW / OPEN) and their direct URLs.
  Do not point the suite at a production system: it creates and answers data.

## Start a dev instance

Dev seed and an in-memory H2 database, see section 11 "Local verification" of
`specification/ui-modernization/ui-technology-architecture.md`. From the repository root (PowerShell):

```powershell
$env:SPRING_DATASOURCE_URL = 'jdbc:h2:mem:e2e;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,VALUE'
$env:SPRING_DATASOURCE_DRIVER_CLASS_NAME = 'org.h2.Driver'
$env:SPRING_DATASOURCE_USERNAME = 'sa'
$env:SPRING_DATASOURCE_PASSWORD = ''
$env:SPRING_JPA_HIBERNATE_DDL_AUTO = 'create-drop'
$env:SPRING_JPA_DATABASE_PLATFORM = 'org.hibernate.dialect.H2Dialect'
$env:SERVER_PORT = '8099'
$env:SPRING_AUTOCONFIGURE_EXCLUDE = 'org.springframework.boot.autoconfigure.security.oauth2.client.servlet.OAuth2ClientAutoConfiguration'
$env:SPRING_SESSION_STORE_TYPE = 'none'
$env:APP_DEV_SEED_ENABLED = 'true'
.\gradlew.bat :app:bootRun --console=plain
```

Wait for the log line `[dev-seed] persisted: catalog=Dev Seed Catalog controls=8 ...`. Stop the instance afterwards
(Ctrl+C, or `Stop-Process -Id <pid of the process listening on the port>`).

Linux/macOS: the same variables with `export NAME=value`, then `./gradlew :app:bootRun --console=plain`.

## Run

```powershell
cd e2e
npm install
npm run install-browsers          # once: downloads Chromium
npm test                          # headless, against http://127.0.0.1:8099
npm run test:headed               # with a visible browser

$env:E2E_BASE_URL = 'http://127.0.0.1:8107'   # another instance / port
npx playwright test tests/a11y.spec.ts        # a single spec
npx playwright test -g "tree view"            # by title
```

Optional environment variables: `E2E_BASE_URL` (default `http://127.0.0.1:8099`), `E2E_USER` / `E2E_PASSWORD`
(default `admin` / `admin`). The Playwright config does not start the application (no `webServer`): it has to be running.

## AI flows (`tests/ai-flows.spec.ts`, mock AI server)

No real AI provider is needed. `support/mock-ai-server.js` (Node built-ins only) imitates the provider APIs the
application calls: OpenAI style `POST /v1/chat/completions` (also used by "OpenAI custom"), Ollama `POST /api/chat`
(+ `/api/generate`, `GET /api/tags`) and `GET /v1/models`. It chooses a deterministic reply from the prompt (answering-guide
questions, wizard proposals, e-mail drafts that name the requested language, translations prefixed with the language code,
similarity results, theme JSON, deviation gap texts, language detection) and logs every request (`GET /__mock/log`).
`POST /__mock/mode {"mode":"ok|http500|invalid-json|empty|timeout|slow"}` switches the failure behaviour,
`POST /__mock/reset` clears the log.

```powershell
cd e2e
$env:E2E_BASE_URL = 'http://127.0.0.9:8108'              # the dev-seed instance (see "Start a dev instance")
npx playwright test tests/ai-flows.spec.ts --output=test-results-ai
```

* The spec starts the mock itself when nothing answers on `MOCK_AI_PORT` (default `9101`) and stops it afterwards. To run it
  by hand: `node support/mock-ai-server.js` (e.g. to try the app against it).
* The spec creates the providers "E2E Mock OpenAI" / "E2E Mock Ollama" (through the `/config/openai` dialogs) and "E2E Mock Custom"
  (JSON endpoint) when missing, and switches the active provider between them (every provider type has its own prompt-cache
  namespace). It also creates the compliance check "E2E AI Check" for the deviation analysis. The application has to reach the mock at
  `MOCK_AI_URL` (default `http://127.0.0.1:<MOCK_AI_PORT>`). The last active provider stays configured afterwards.
* The "provider never answers" test is skipped unless `E2E_AI_TIMEOUT_SECONDS` is set to the value the application was started with
  (`APP_AI_TIMEOUT_SECONDS`, property `app.ai.timeout-seconds`, default 120 s); use e.g. `APP_AI_TIMEOUT_SECONDS=8`.
* The successful "Propose theme by AI" run is covered: the proposal only fills the form (preview), is not persisted and
  "Reset to saved values" restores the rendered values.
* The public direct guide is limited to 30 AI calls per link and client address per 10 minutes (HTTP 429); a spec run needs about
  8 of them. For many repeated runs raise it, e.g. `--govinc.direct-guide.rate-limit.max-calls=200` (or restart the instance).
  The AI Word-template hints are not covered either (the Anthropic provider now has a client; only its web search path is
  tested, with a mock HTTP server in the Java tests).
* Other agents/people may run Playwright in the same folder: `--output=test-results-ai` keeps the artefacts of this spec apart.
* CR-008 "update from sources": the mock also answers `POST /v1/responses` (OpenAI Responses API with the `web_search` tool,
  citations as `url_citation` annotations) and the Anthropic `web_search` server tool on `POST /v1/messages`, and recognises the
  compile prompt of an update run (log kinds `update-compile` and `web-update`, whole prompt logged). `tests/ai-update-sources.spec.ts`
  uses it (`MOCK_AI_PORT=9103` if the default port is taken); its runs write into the dev-seed assessment 1 and undo themselves.

## Macros (`tests/macros.spec.ts`)

The spec runs against the dev seed (catalog "Dev Seed Catalog", org unit "Dev Seed Org Unit") and cleans up the macros it creates;
the assessments created by the wizard runs stay (they have unique names). Two tests skip themselves when the instance already has
visible macros ("hidden without macros", "invalid macro").

The rights test needs a second login with a role that may not manage macros. The dev instance only knows `admin`, so start it with one more
local user (property `users`, here as environment variable) and give the same name to the spec; the spec creates the application user
`<name>@local` with the role Assessor itself:

```powershell
$env:USERS = "{admin:'admin,admin@example.com', e2eassessor:'e2epass'}"   # before .\gradlew.bat :app:bootRun
$env:E2E_ASSESSOR_USER = 'e2eassessor'
$env:E2E_ASSESSOR_PASSWORD = 'e2epass'
npx playwright test tests/macros.spec.ts
```

Without `E2E_ASSESSOR_USER` / `E2E_ASSESSOR_PASSWORD` that one test is skipped (the role matrix of the API is covered by `MacroApiTest`).

## Content translation (`tests/content-translation.spec.ts`)

CR-008 point 5. Uses the mock AI server like the AI flows (it answers the batch translation prompt and the comment prompt: every text becomes
`[de] <text>`); `MOCK_AI_PORT=9104` for a second instance. The spec works on the dev-seed catalog (id 1) and assessment 1: it creates the
provider "E2E Translation OpenAI" (and activates it), adds German (and, through the general configuration, French) to the catalog and deletes
those languages again. It covers the Translations page (source language and detection, estimate and privacy note, progress, coverage, edit,
regenerate, review, glossary, 320 px reflow), the direct view and the assessment details in German (lang attribute, badge, "Show original",
answers still saved by their stored text), the on-demand translation of a comment (sent only on the click, cached, not in the direct view),
the enabled content languages in the general configuration, and axe checks of all of it. `/security-catalog/1/translations` is also part of
`KEY_PAGES` (accessibility and "no untranslated keys" specs).

## Lighthouse (opt-in, `npm run lighthouse`)

`scripts/lighthouse.mjs` runs the Lighthouse **accessibility** and **best-practices** categories over 36 pages (login and the public
direct pages anonymously, everything else as `admin`) plus 17 interaction states audited in snapshot mode (dialogs, menus, command
palette, tabs, expanded domains) in the light and the dark theme (106 runs, ~20 minutes), using the Playwright Chromium (persistent
profile, so cookie and `gx.theme.v1` are shared with Lighthouse; every run records the `data-gx-theme` it actually audited).
`npm install` brings the `lighthouse` devDependency. Do not rebuild the application resources (`gradlew processResources` / `test`)
while it runs: a moment without static files shows up as bogus console errors.

```powershell
$env:E2E_BASE_URL = 'http://127.0.0.1:8099'
npm run lighthouse                                  # all pages, both themes -> lighthouse-results/summary.md + one JSON per run
$env:LH_ONLY = 'login|landing'; $env:LH_THEMES = 'dark'; npm run lighthouse   # subset
```

Other variables: `LH_OUT` (output folder, default `lighthouse-results`, git-ignored), `LH_CATEGORIES`, `LH_PORT`. The exit code is 1
when a page scores below 100 in a category. Lighthouse does not replace the axe scan (`a11y.spec.ts`): it runs a subset of the same
axe rules plus its own best-practice audits.

## Screen readers

A real screen reader (NVDA, JAWS, VoiceOver, TalkBack) cannot be driven from this suite. `aria-snapshots.spec.ts` therefore asserts
the accessibility tree that Chromium exposes to those tools (roles, names, states, landmarks, headings, live regions); it catches
missing names, unlabelled landmarks, empty headers or broken ARIA relations but **not** how a particular screen reader pronounces,
orders or verbosely announces the content. Testing with NVDA / VoiceOver remains a manual step before a release: the 10-step script
is in section 12 of `specification/ui-modernization/ui-ux-style-guide.md`.

## Reports and debugging

* Console: one line per test (`list` reporter).
* HTML report: `npx playwright show-report` (written to `playwright-report/`).
* A failing test keeps a screenshot and a trace in `test-results/`; open a trace with
  `npx playwright show-trace test-results/<test-folder>/trace.zip`.
* Debug a single test: `npx playwright test tests/org-units.spec.ts --debug`.

`node_modules/`, `test-results/`, `test-results-ai/` and `playwright-report/` are git-ignored.

## Data-flow specs and the MariaDB backup / restore test

`tests/data-flows.spec.ts` has two groups:

* **H2 dev-seed instance** (the default instance above): CSV import wizard, Excel export / import round trip, report
  downloads and the direct-URL password gate. The CSV import test needs no AI provider (language detection and the
  similarity check answer 503, which the wizard reports inline). The tests clean up after themselves (imported controls
  are deleted again, the URL password is removed).
* **Database backup / restore** (`describe` "database backup and restore (MariaDB only)"): the backup code reads
  `SHOW CREATE TABLE` and therefore does **not** run on H2. The group is skipped unless the environment variable
  `E2E_MARIADB=1` is set. Run it only against a throw-away MariaDB instance: the test creates a backup, restores it
  (everything created after the backup is gone) and tries to import a file that is not a backup.

Start a portable MariaDB 10.11 on Windows (no installation, no admin rights) and a dev-seed app on top of it:

```powershell
# one-time: download the ZIP build of MariaDB 10.11 (winx64) and unpack it to $env:TEMP\mariadb
$root = "$env:TEMP\mariadb"; New-Item -ItemType Directory -Force $root | Out-Null
Invoke-WebRequest https://archive.mariadb.org/mariadb-10.11.9/winx64-packages/mariadb-10.11.9-winx64.zip -OutFile "$root\mariadb.zip"
Expand-Archive "$root\mariadb.zip" $root
$bin = "$root\mariadb-10.11.9-winx64\bin"
& "$bin\mysql_install_db.exe" --datadir="$root\data" --port=3307     # creates data\my.ini, root password empty

# every start: the server stays in the foreground (use a second terminal or Start-Process)
& "$bin\mysqld.exe" --defaults-file="$root\data\my.ini" --console

# one-time: database and user used by the app (root has no password after mysql_install_db)
& "$bin\mariadb.exe" --host=127.0.0.1 --port=3307 -uroot -e "CREATE DATABASE govinc CHARACTER SET utf8mb4; CREATE USER 'govinc'@'%' IDENTIFIED BY 'govincpw'; GRANT ALL ON govinc.* TO 'govinc'@'%';"
```

App on port 8110 against that database (dev seed, backups go to a scratch directory), then the specs:

```powershell
$env:SPRING_DATASOURCE_URL = 'jdbc:mariadb://127.0.0.1:3307/govinc'
$env:SPRING_DATASOURCE_USERNAME = 'govinc'
$env:SPRING_DATASOURCE_PASSWORD = 'govincpw'
$env:SPRING_DATASOURCE_DRIVER_CLASS_NAME = 'org.mariadb.jdbc.Driver'
$env:SPRING_AUTOCONFIGURE_EXCLUDE = 'org.springframework.boot.autoconfigure.security.oauth2.client.servlet.OAuth2ClientAutoConfiguration'
$env:SPRING_SESSION_STORE_TYPE = 'none'
$env:SERVER_PORT = '8110'
$env:APP_DEV_SEED_ENABLED = 'true'
$env:APP_DATABASE_BACKUP_DIR = "$env:TEMP\govinc-e2e-backups"
.\gradlew.bat :app:bootRun --console=plain

# in e2e\
$env:E2E_BASE_URL = 'http://127.0.0.1:8110'; $env:E2E_MARIADB = '1'
npx playwright test tests/data-flows.spec.ts
```

Without `E2E_MARIADB` the three H2 tests run and the backup test is reported as skipped.

## Notes for maintaining the tests

* Prefer roles, labels and ids; no `data-testid` attributes exist in the app.
* Native `<dialog>` elements are tested with a real `Escape` key press (`dialogs-keyboard.spec.ts`; Chromium closes a modal dialog
  and restores the focus to the opener). Some dialogs of other specs are still closed through their buttons - both are fine.
* Parallel runs in the same folder overwrite `test-results/`: use `--output=<other folder>` for a second run.
* `dialogs-keyboard.spec.ts` creates one stereotype (needed for the stereotype dialog), a governance project and a task per run;
  the other dialog cases only open and close dialogs. Not covered: dialogs that need data the dev seed does not have (AI cache
  detail, organisation details style settings after a template upload, capability report / compliance view dialogs, OpenAI
  provider edit, project "changes" / "linked tasks" dialogs, deviation analysis gap dialogs).
* `a11y.spec.ts` has a `KNOWN` list for accepted violations (`"<path>|<axe rule id>"`); keep it empty when possible.
* The language of a signed-in user is stored in the profile and wins over the cookie, so `login(page, lang)` in
  `tests/helpers.ts` always starts from a known language.
