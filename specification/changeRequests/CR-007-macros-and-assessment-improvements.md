# CR-007: Macros, review process as a process definition and assessment improvements

- Date: 2026-12-10
- Status: Implemented (2026-12-10, see [release-notes-CR-007.md](release-notes-CR-007.md))
- Related: [CR-006](CR-006-process-editor.md) (process definitions, `AssessmentStatusTransitionService`), [CR-003](CR-003-orgunit-list-filter-sort.md) (list filter/sort pattern), [external-review-notification.md](../assessment/external-review-notification.md) (replaced by point 2), [external-interviewees.md](../users/external-interviewees.md)

General rules: follow the GX design system ([ui-ux-style-guide.md](../ui-modernization/ui-ux-style-guide.md)); every new or changed text is externalised in all five bundles (`messages.properties`, `_de`, `_fr`, `_es`, `_cs`; `MessageBundleConsistencyTest` must stay green); authorization is enforced on the server; no new external CDN or script sources; WCAG 2.1 AA (existing a11y e2e suite has no new violations).

## Summary

| # | Change | Size |
|---|--------|------|
| 1 | **Macros**: global, reusable shortcuts with preset field values, started from a new section on the landing page. First step type: *create an assessment*. Remaining (not preset) fields are asked in a wizard, one step at a time, `Enter` goes to the next step. | Large |
| 2 | Remove the **built-in "ready for review" process** (review task + mail) and ship it as a seeded, active **process definition** instead. | Medium |
| 3 | **AI summary prompt per security catalog** instead of the global AI configuration field; built-in "summarize" prompt as fallback. Used for the management summary and the PDF report summary. | Medium |
| 4 | **Statistics**: KPIs "assessments created" and "assessments finished" per security catalog for the last 12 months. | Medium |
| 5 | **Direct view**: new confirmation text for "Ready for review". | Small |
| 6 | **Send e-mail**: rename the AI buttons "For assessment" → "Interviewee assessment", "For checking" → "Security review". | Small |
| 7 | ~~Remove recipients in "Send e-mail"~~ – **withdrawn** (product owner, 2026-12-10): the report referred to an outdated recipient list; the current dialog already has a remove button per recipient. | – |
| 8 | Remove **"Run process"** (and the `MANUAL` trigger) from the assessment details; keep the process log. | Small |
| 9 | One person can be **team leader of several org units**, editable in the user form. | Small |
| 10 | Assessment details: show the **internal and the external URL** with descriptions; long URLs must not break the layout. | Small |
| 11 | Landing page: remove the section **"Workspace – Jump straight into an area"**. | Small |

## Current state and findings

| # | Finding | Consequence for this CR |
|---|---------|-------------------------|
| F1 | There is no preset/macro/favourite concept. The landing page (`LandingController.home`, `landing.html`) has greeting/actions, KPI tiles, the assessment list, "My tasks" and workspace tiles. Per-user settings exist only as `User.mailForNewTasks` and `User.preferredLanguage` (`PersonalSettingsController`). | New entities for macros and for the per-user landing selection. |
| F2 | Create assessment: `GET/POST /assessment/create` (`AssessmentController.showCreateAssessmentForm`, `createAssessment`), allowed by `AuthorizationService.canCreateAssessment()` (ADMIN, ISM). Fields of `create-assessment.html`: `name` (required), `catalogId` (required), `orgUnitId` (required, picker), `complianceCheckId` (optional, depends on catalog), `predecessorId` (optional, picker), `guideVisibleInDirect` (checkbox), `orgServiceIds` (multi), `userIds` (multi). `createAssessment` publishes `AssessmentCreatedEvent` (CR-006 PE-14). | The macro step must reuse the same creation logic (extract a service method used by the controller and the macro), the same validation and the same event. |
| F3 | Built-in review process: `AssessmentStatusTransitionService.moveToReview` calls `GovernanceTaskService.createAssessmentReviewTask` (task "Assessment ready for review: {name}" assigned to the creator); `saveNewTask` publishes `NewTaskNotification`, `NewTaskNotificationListener` sends the mail after commit (only when the creator has `mailForNewTasks` and an e-mail). Runs for the internal `/ready-for-review`, `/change-status` → REVIEW and the direct-view submit. Specified in [external-review-notification.md](../assessment/external-review-notification.md); covered by `ReviewTaskCharacterizationTest`, `AssessmentDirectReviewTaskTest`, `AssessmentDirectSubmitCharacterizationTest`, `AssessmentStatusTransitionCharacterizationTest`. CR-006 S10 explicitly kept it out of processes. | Remove from the transition service; provide the same behaviour as a seeded process (decision D3). The characterization tests that assert the task must be adapted (documented change, not weakened). |
| F4 | There are **two** AI summaries: (a) management summary on the assessment page, `AssessmentController.generateManagementSummary` (`POST /assessment/{id}/management-summary`) with a **hard-coded** instruction – the configured prompt is not used; (b) the AI summary in the PDF report, `AssessmentReporter` (chapter 3), which uses `OpenAIConfiguration.summaryPrompt` and is **skipped when the prompt is empty**. The prompt is edited in `openai-config.html` (keys `openaiConfig.general.summaryPrompt*`) via `OpenAIConfigController`. No tests reference it. | Move the instruction to `SecurityCatalog`; both summaries use it (decision D5). |
| F5 | `SecurityCatalog` has `headline`, `reportInstructions`, `qualifiedFeedbackEnabled`, …; edited in `edit-security-catalog.html` through `SecurityCatalogController` (`@ModelAttribute` binding). | New field `aiSummaryPrompt` fits next to `reportInstructions`. |
| F6 | Statistics: `/statistics` (`StatisticsController`, `statistics.html`, `static/ui/pages/statistics.js`, Chart.js 3.9.1) fed by `GET /api/dashboard` (`DashboardService.buildDashboard`). Today: 4 KPIs, "assessments created per month (12 months)", "distribution by catalog", recent assessments; built with `findAll()` in memory. `Assessment` has `creationDate` and `closeDate` (`LocalDate`); `closeDate` is set when the assessment is closed (finalized) and cleared on reopen. | New per-catalog KPI section; aggregate in the database, not with `findAll()`. |
| F7 | Direct view confirmation: `js.assessmentDirect.finalize.title/message` ("Mark this assessment as ready for review? The IS Manager will be notified …"). | New wording (point 5). |
| F8 | Send e-mail dialog (`fragments/assessment/email-dialogs.html`, `assessment-email.js`): AI buttons `data-gx-email-generate="assessment"/"checking"` with keys `assessmentDetails.email.forAssessment` / `.forChecking`. | Only the texts change, keys and request values stay. |
| F9 | Process panel on the assessment details (`assessment-details.html` around line 160, `assessment-processes.js`): run list + process select + "Run process" button → `POST /api/process-definitions/{id}/run` → `ProcessTriggerService` (`TriggerEvent.MANUAL`). It is the only use of `MANUAL`. | Remove button, select, endpoint and trigger (decision D7); keep the run list. |
| F10 | `OrgUnit.leader` is `@ManyToOne`, migration `V1_1__Allow_Multiple_Org_Units_Per_Leader.sql` dropped the unique index (one hard-coded index name, MariaDB syntax). The org unit editor allows any user as leader. But the **user form** offers the lead units only while creating a team leader (`user-form.js`: `showUnits = … && !isEdit`, text "Available at user creation only"), and units that already have a leader are disabled ("Only units without a current leader are available"). `UserController.updateUser` clears all led units of a team leader and re-assigns only the submitted ones. | Make the lead units editable on create and edit, allow taking over a unit (decision D9), verify that no unique constraint remains in any supported database. |
| F11 | Assessment details, row "Assessment URL" (`fragments/assessment/details-panel.html`): one link with the assessment **name** as text pointing to the relative `/assessment-direct/{token}`. It ignores the configured external access URL (`GeneralConfigService.buildAssessmentDirectUrl`), shows no internal URL and no expiry. | Two rows with full URLs and descriptions, built by the same service as the e-mail links. |
| F12 | Landing page section "Workspace" / "Jump straight into an area" (`landing.html`, `<section aria-labelledby="gxAreasTitle">`, generated from `@navigation.sections()`), keys `landing.areas.title` / `landing.areas.subtitle` in five bundles. The same areas are reachable through the navigation menu. No Java or e2e test references the section. | Remove the section and its keys (point 11). |
## Goal

- Frequent tasks (first: creating an assessment of a given kind) take a few keystrokes from the landing page and use consistent presets.
- The review behaviour is no longer hard-coded; it is a normal, visible and changeable process – with identical behaviour after the upgrade.
- The AI summary can be tuned per security catalog.
- Better management overview in the statistics.
- Several small usability corrections (points 5, 6, 8, 9, 10).

---

## 1. Macros

### Concept

A **macro** is a global, named sequence of **steps**. Each step has a type and, per field of that type, a **preset**. Macros are managed by ADMIN and ISM; all users can run the macros they are allowed to run.

| Field | Notes |
|-------|-------|
| `id`, `name`, `description` | name unique; texts entered by the manager (not translated) |
| `icon` | optional, from the GX icon set (selection list) |
| `steps` | ordered list (1..10) of `MacroStep` |
| `active` | inactive macros are only visible to managers |
| audit | createdBy/At, modifiedBy/At |

`MacroStep`: `position`, `type`, `presets` (JSON, schema version, validated on the server).

**Step types in this CR**

| Type | Fields (= fields of the existing UI) | Required right |
|------|--------------------------------------|----------------|
| `CREATE_ASSESSMENT` | `name`, `catalog`, `orgUnit`, `complianceCheck`, `predecessor`, `guideVisibleInDirect`, `orgServices`, `users` | `canCreateAssessment()` |
| `CREATE_DIRECT_URL` | `expiryDays` (optional) – creates the direct link for the assessment created by an earlier step | same check as "Create URL" on the assessment details (ADMIN/ISM, assessment open) |

The model is extensible (later: send e-mail, assign interviewees, create campaign). A step can refer to the result of an earlier step (`CREATE_DIRECT_URL` always works on the assessment of the last `CREATE_ASSESSMENT` step; the editor allows it only after such a step).

**Preset per field** – each field of a step has a mode:

| Mode | Meaning in the wizard |
|------|-----------------------|
| `FIXED` | value is set, the field is **not** asked (shown read-only in the summary) |
| `DEFAULT` | value is pre-filled, the field is asked and can be changed |
| `ASK` | no value, the field is asked |

Required fields (`name`, `catalog`, `orgUnit`) must be `FIXED`, `DEFAULT` or `ASK` – never empty. The `name` preset can use placeholders: `{date}` (ISO date), `{year}`, `{month}`, `{orgUnit}`, `{catalog}`, `{user}`. Dependent fields follow the existing rules (compliance checks only of the chosen catalog; a `FIXED` compliance check requires a `FIXED` catalog).

### Visibility and rights

- A macro is offered to a user only if the user has the right for **every** step (server-side check, same methods as the UI, re-checked when the macro is run). Example: an Assessor never sees a macro containing `CREATE_ASSESSMENT`.
- A macro whose presets refer to a deleted or inaccessible entity (catalog, org unit, user, …) is **invalid**: hidden for users, marked with the reason for managers. Running it is refused.
- Running a macro never grants more than the UI: every step calls the same service with the same validation and authorization as the corresponding page.

### Landing page section "Macros"

- New section on the landing page (above "My tasks"), tiles with icon, name and description; `Enter`/click starts the macro. Hidden if the user has no visible macro.
- **Personal selection:** "Customise" opens a dialog listing all macros the user may run (checkbox list with order up/down). Stored per user (`UserLandingMacro`: user, macro, position). Default for a user who has never customised: all visible active macros, ordered by name. New macros appear automatically for users without a customised list; users with a customised list see a hint "n new macros available" in the dialog.
- Managers additionally get a link "Manage macros".

### Wizard (running a macro)

- Opens as a GX dialog (or full page on small screens). One question per step page: every field with mode `ASK` or `DEFAULT`, in the order of the steps and fields. Fields that depend on an earlier answer (compliance check after catalog) are asked after it.
- **`Enter` moves to the next step** (and on the last step confirms); `Shift+Enter`/"Back" goes back; `Esc` cancels with confirmation when something was entered. In multi-selects and pickers `Enter` first confirms the selection inside the control, a second `Enter` moves on (documented in the help text of the step). Focus is set to the field of each step; progress "Step x of n" is announced (`aria-live`).
- Validation happens per step (same rules and messages as the create form). The last page is a **summary** of all values (fixed ones included) with "Create".
- Execution is one server request (`POST /api/macros/{id}/run` with the answers), all steps in **one transaction**: either all succeed or nothing is created. Events (`AssessmentCreatedEvent`) are published as today, after commit.
- Result page: links to the created assessment (and the direct URL with copy button, if created).

### Management UI

- New navigation entry "Macros" in the **Assessments** section (`NavigationService`), visible for `canManageMacros()` (new, ADMIN and ISM). List with name, steps, state, validity, filter/sort like CR-003.
- Editor: name, description, icon, active; ordered steps (add, remove, move); per field: mode selector + value control (the same pickers as the create form: catalog select, org unit picker, user picker, …). "Try" runs the wizard in preview mode (no creation).
- Delete with confirmation; deleting removes the macro from all personal selections.

### Out of scope (point 1)

Personal (user-owned) macros, macros for other entities than listed, scheduling, campaign creation by macro.

---

## 2. Built-in "ready for review" process → process definition

- Remove `governanceTaskService.createAssessmentReviewTask(...)` from `AssessmentStatusTransitionService.moveToReview` and delete `GovernanceTaskService.createAssessmentReviewTask` (no other caller). The status change and the `AssessmentStatusChangedEvent` stay unchanged.
- Ship a **seeded process definition** "Assessment ready for review" (type `GENERAL`, state `ACTIVE`, version 1) that reproduces the old behaviour:
  - Trigger `ASSESSMENT_STATUS_CHANGED`, from = any, to = `REVIEW` (all origins: UI, direct view, process).
  - Action `CREATE_TASK`, execution mode `AUTOMATIC`: title "Assessment ready for review: {assessment.name}" (truncated to 255), description "The assessment '{assessment.name}' is ready for review.", assignee `trigger.assessment.createdBy`, created by the same user, linked to the assessment. The new-task mail is sent by the existing `NewTaskNotification` path (same condition `mailForNewTasks`).
  - Skipped when the assessment has no creator (as today): the action records a `SKIPPED` step instead of failing.
  - Task texts in the language of the assignee (`MailMessages` / i18n keys), not hard-coded English.
- Seeding: once per installation (marker in `GeneralConfig`), on startup after schema update; not re-created when an admin deletes or changes it. The owner (S3 of CR-006) is the first ADMIN; if there is none, the process is seeded `INACTIVE` and a warning is logged.
- Upgrade: existing installations get the seeded process on first start of the new version → identical behaviour.
- With `app.process.enabled=false` or the kill switch on, no review task is created any more. This is accepted (decision D3) and documented in the help and in `application.properties`.
- Update [external-review-notification.md](../assessment/external-review-notification.md): the behaviour is now provided by the seeded process; note that it can be changed in Security Framework › Security processes.

---

## 3. AI summary prompt per security catalog

- New field `SecurityCatalog.aiSummaryPrompt` (TEXT, nullable, max 4000 characters), edited in `edit-security-catalog.html` below "Report instructions" with hint and a "Show built-in prompt" toggle that displays the default text.
- **Built-in prompt** (`AiSummaryPrompts.DEFAULT`, English instruction, i18n not needed for the AI): *"Summarize the following security assessment for management: overall security posture, key findings, main risks and recommended next steps. Be concise and factual."*
- Prompt resolution for both summaries: catalog prompt if not blank, else the built-in prompt.
- The catalog prompt replaces only the **instruction**. The application still adds the data (assessment name, org unit, catalog, status, answers, comments, stereotypes, totals, answer distribution) and the technical output rules (management summary: HTML with `<p>`, `<strong>`, `<ul>`, `<li>`, sanitised by `HtmlSanitizer.sanitizeSummary`; PDF: plain text). The data is marked as data in the prompt (same delimiter rule as CR-006 AI prompts) so a catalog prompt cannot change the output format or leak other data. The response language is the UI language of the requesting user (as today for the management summary).
- Management summary (`generateManagementSummary`): the hard-coded instruction is replaced by the resolved prompt; the stereotype paragraph instruction stays an application rule.
- PDF report (`AssessmentReporter`): the AI summary is now included whenever an AI provider is configured (before: only with a non-empty global prompt). AI configured but unreachable → the existing "not available" text; no AI provider configured → section omitted. The data part is extended to the same data as the management summary (answers with control names, not only answer texts).
- Remove the general config topic: field, input and hint in `openai-config.html`, handling in `OpenAIConfigController`, keys `openaiConfig.general.summaryPrompt*` in all bundles, `OpenAIConfiguration.summaryPrompt` (the database column stays, it is ignored; old backups still restore).
- **Migration:** on first start, a non-empty global `summaryPrompt` is copied to every catalog without `aiSummaryPrompt` (one-time, marker in `GeneralConfig`), so existing installations keep their PDF summaries. Logged with the number of catalogs.
- Prompts are never written to the application log (remove the existing `System.out.println` of the AI result in `AssessmentReporter`).

---

## 4. Statistics: assessments created and finished per security catalog

- New section "Assessments per security catalog (last 12 months)" on `/statistics`, above the existing charts.
- Period: rolling 12 months including the current month (e.g. 2026-01 … 2026-12).
- **Created** = assessments with `creationDate` in the period. **Finished** = assessments in status `CLOSED` with `closeDate` in the period (decision D6). Reopened assessments do not count as finished (their `closeDate` is cleared).
- One KPI card per security catalog that has at least one created or finished assessment in the period (others listed collapsed under "Catalogs without activity"): catalog name, big numbers *created* and *finished*, change against the previous 12 months (▲/▼ with percent, "new" when the previous value is 0), finish rate (finished / created, shown as "–" when created = 0), and a small monthly bar chart (created vs. finished, Chart.js, no animation when `prefers-reduced-motion`). Each chart has a "Show data as table" alternative (as the existing charts).
- Sorted by created (desc), then name. Totals card "All catalogs" first.
- Data: `/api/dashboard` gets a new block `catalogKpis` (or a separate `GET /api/dashboard/catalog-kpis`), computed with grouped repository queries (`group by catalog, year, month`), not with `findAll()`. Same access rule and assessment scope as the existing statistics (`canAccessStatistics()`).
- Colours and layout from the GX design tokens; works in light/dark theme; responsive grid (1–4 columns).

---

## 5. Direct view: "Ready for review" confirmation text

New text for `js.assessmentDirect.finalize.message` (title "Ready for review" stays; buttons unchanged), all five languages:

> You are about to submit this form. The issuer will be informed and will start the evaluation.
> After submitting you can no longer edit the form, unless the issuer sends it back to you.

The second sentence is shown as a highlighted hint (`gx-alert--warning`) in the dialog. "Issuer" = the creator of the assessment (who receives the review task of the seeded process, point 2).

---

## 6. Send e-mail: rename AI buttons

| Key | Old (en) | New (en) | de |
|-----|----------|----------|----|
| `assessmentDetails.email.forAssessment` | For assessment | Interviewee assessment | Interviewee-Assessment |
| `assessmentDetails.email.forChecking` | For checking | Security review | Security Review |

fr/es/cs translated accordingly (glossary [i18n-glossary-cs-es.md](../ui-modernization/i18n-glossary-cs-es.md)). Keys, `data-gx-email-generate` values and the server request stay unchanged. Check help pages (`static/docs`) and e2e specs for the old labels.

## 7. Remove recipients – withdrawn

No change. Verified: every recipient chip in `assessment-email.js` has a remove button (`gx-chip__remove`, label "Remove {0}").

---

## 8. Remove "Run process" from the assessment details

- Remove the process select and the "Run process" button from the "Processes" panel (`assessment-details.html`), the run code in `assessment-processes.js` and the keys `processUi.panel.runButton` (and related select/feedback keys, if unused afterwards). The panel keeps the list of runs for this assessment with the link to the run log; title "Process log".
- Remove the manual start completely (decision D7): `POST /api/process-definitions/{id}/run`, the manual start in `ProcessTriggerService`, the `MANUAL` trigger in the editor (trigger list from the lookup API) and its validator support.
- Existing data: `TriggerEvent.MANUAL` stays as a deprecated enum value only for reading. Definitions with a `MANUAL` trigger are shown as invalid ("Trigger no longer supported") and cannot be activated; `ACTIVE` ones are set `INACTIVE` on startup (logged). Past runs with the `MANUAL` trigger stay readable in the run log (label kept).
- Update CR-006 documentation references (overview, help) where "Run process…" is described.

---

## 9. One team leader for several org units

- User form (`user_form.html`, `user-form.js`, `UserController`): the "Lead organisation units" selection is shown for team leaders on **create and edit**; remove "(Available at user creation only.)" from the role hint and update `userForm.field.leadOrgUnits.hint`. The rule that the role *Organisation Team Leader* can only be assigned at creation (`userForm.role.editInfo`) is unchanged.
- Units already led by **another** user are selectable and labelled "{unit} (led by {name})"; selecting one moves the leadership to this user (decision D9). Before saving, the form lists the take-overs ("The following units will get a new leader: …") for confirmation. An org unit has exactly one leader.
- `UserController.createUser/updateUser`: assign all selected units (also those with another leader), unassign units of this user that are no longer selected; done in one transaction; IDs that don't exist are ignored. Only ADMIN (unchanged).
- Use a searchable multi-select (existing picker pattern) instead of the plain `<select multiple>` when there are more than 10 units.
- Database: verify that no unique constraint/index on `org_unit.leader_id` remains in H2 and MariaDB (fresh schema and migrated schema). If one is found, drop it in a new migration by looking up the constraint name instead of a hard-coded name.
- Access check: `canAccessAssessmentThroughLeadership` and `getAccessibleOrgUnits` work for several led units and their children (test).

---

## 10. Assessment details: internal and external URL

Replace the row "Assessment URL" in `details-panel.html` by two rows:

| Row | Content | Description (hint) |
|-----|---------|--------------------|
| **Internal link** | absolute URL of `/assessment/{id}` (base URL like the e-mail links) | "For registered users; login required." |
| **External link (direct access)** | absolute direct URL built with `GeneralConfigService.buildAssessmentDirectUrl` (configured external access URL, fallback base URL), expiry date if set; "Not set" when no direct URL exists | "For interviewees without an account; anyone with the link can open it until it expires." |

- The full URL is shown as link text (not the assessment name), each with a copy button (`aria-label` "Copy internal link" / "Copy external link", status message "Copied!").
- Long URLs: the cell gets `min-width: 0`, the link `overflow-wrap: anywhere; word-break: break-word`; optionally visually shortened in the middle on narrow screens while the full URL stays in `href`, `title` and the copied value. The details table must not scroll horizontally at 320 px width (WCAG reflow).
- After "Create URL" (`assessment-details.js`) the external row is updated with the absolute URL and the expiry date without reload.
- Visibility unchanged: the external URL only for users who may see it today (ADMIN/ISM).

---

## 11. Landing page: remove the "Workspace" section

- Remove the section "Workspace – Jump straight into an area" (the tiles generated from `@navigation.sections()`) from `landing.html`.
- Remove the keys `landing.areas.title` and `landing.areas.subtitle` from all five bundles; remove CSS (`gx-tiles`, `gx-tile*`) only if it is no longer used anywhere (the macro tiles of point 1 may reuse it).
- `NavigationService.sections()` stays (used by the navigation menu). Help pages (`static/docs`) and screenshots that show the section are updated.

---

## Design decisions

- **D1 Macro storage.** Entities `Macro`, `MacroStep` (presets as validated JSON, schema version 1, size limit 20 KB), `UserLandingMacro`; package `com.govinc.macro` (`model`, `service`, `step`, `web`). One `MacroStepHandler` per step type (fields, validation, permission check, execute) – adding a type does not touch the wizard.
- **D2 One creation path.** The body of `AssessmentController.createAssessment` moves to `AssessmentCreationService.create(request, actor)`; the controller and the `CREATE_ASSESSMENT` handler both call it (characterization tests first). Same for the direct URL creation.
- **D3 Review process as data.** The built-in review task becomes the seeded process "Assessment ready for review" (active). Without the process feature there is no review task; accepted.
- **D4 Macro rights.** Visibility = all steps permitted for the user; checked when listing and again when running (server).
- **D5 Summary prompt.** Catalog prompt or built-in prompt replaces only the instruction; data and output format are added by the application; used by management summary and PDF report.
- **D6 Finished.** "Finished" = status `CLOSED` with `closeDate` in the period.
- **D7 No manual process start.** The `MANUAL` trigger and its API are removed; old definitions become invalid/inactive, old runs stay readable.
- **D8 Wizard keyboard model.** `Enter` = next/confirm, `Shift+Enter`/Back = previous, `Esc` = cancel; inside list controls the first `Enter` confirms the control.
- **D9 Leader take-over.** In the user form a unit led by another user can be taken over after confirmation; one leader per unit.

## Decisions (product owner, 2026-12-10)

1. Macros are managed by ADMIN and ISM; they contain an ordered list of steps; not preset fields are asked in a wizard, `Enter` leads to the next step.
2. The built-in review process is removed and shipped as an equivalent, active seeded process definition.
3. The per-catalog prompt is used for both AI summaries (assessment page and PDF report).
4. "Assessments finished" = closed (finalized) assessments by close date.
5. Point 7 is withdrawn (outdated list).
6. "Run process" is removed together with the `MANUAL` trigger and its API; the process log stays.
7. A unit already led by another user may be taken over in the user form.

## Open questions

- None at the moment. (Assumptions to confirm during review: step type `CREATE_DIRECT_URL` in release 1; default landing selection = all visible macros; landing section placed above "My tasks".)

## Acceptance criteria

- An ISM creates a macro "Yearly ISO assessment" (catalog fixed, org unit asked, name `ISO 27001 {year} – {orgUnit}`, users default) plus "create direct URL"; a user with the right sees it on the landing page, runs it with keyboard only (`Enter` through all steps) and gets the assessment and the URL. An Assessor and a Team Leader do not see it; a direct API call by them is refused (403).
- A user can choose and order the macros of his landing page; another user's selection is not affected.
- A macro referring to a deleted catalog is hidden for users and marked invalid for managers.
- Running a macro whose second step fails creates nothing (transaction).
- After the upgrade, "ready for review" (internal and direct) creates exactly the same task and mail as before, now through the seeded process (visible in the run log). Deactivating the process stops it. No code path creates the review task directly any more.
- The management summary and the PDF summary use the catalog prompt, else the built-in prompt; the AI configuration page has no summary prompt any more; an existing global prompt was copied to the catalogs.
- Statistics show per catalog created/finished in the last 12 months with trend and monthly chart; numbers match a database count (test with fixed data incl. reopened assessments).
- The direct view shows the new confirmation text in all five languages.
- The e-mail dialog shows "Interviewee assessment" and "Security review".
- The assessment details have no "Run process" any more and still show the process runs; `POST /api/process-definitions/{id}/run` answers 404/405.
- A team leader can be edited to lead three units, including one taken over from another leader; access to the assessments of all three units (and children) works.
- The details show internal and external URL with descriptions; a 300-character URL wraps without horizontal scrolling at 320 px.
- The landing page no longer shows the "Workspace" section for any role; the navigation menu is unchanged.
- All Java and e2e tests are green (≥ baseline + new tests); new texts in five languages; a11y suite without new violations.

## Effort and order

Large overall (macros). Points 5, 6, 10, 11 are independent quick wins; 8 and 9 are small; 2 and 3 are medium and need characterization tests first; 4 is medium; 1 is the largest and is done last (it uses the creation service of phase 0).

## Out of scope

Personal macros, macro step types other than listed, scheduled macros, changes to the process engine beyond the seeded process and the removal of `MANUAL`, new statistics besides point 4, changing the role-assignment rule of team leaders.

---

## Work plan (todos for agents)

Rules for agents (as CR-006):
- Pick the first open todo whose dependencies are all `[x]`. Mark it `[~]` with your agent/session name, then `[x]` when "Done when" is met.
- **Characterization tests come first** for every existing class that is modified in a non-trivial way (C7-01…C7-04).
- Each todo: run `gradlew test` (or the named test classes) and, for UI todos, the relevant e2e specs. Never weaken or delete an existing test to make a change pass; if an existing test must change, document why in the todo.
- Small commits, one todo per commit, reference `CR-007/C7-xx`.

Legend: `[ ]` open, `[~]` in progress, `[x]` done, `[!]` blocked (add reason), `[>]` moved to another CR.

### Phase 0 – Safety net (no production code changes)

- [x] **C7-01 Characterization tests: assessment creation.** `POST /assessment/create`: required fields, catalog/compliance check dependency, org services, users, predecessor, guide flag, permission (ADMIN/ISM yes, others 403), `AssessmentCreatedEvent` once. Extend existing tests where they cover parts; no duplicates. Deps: –
  Done: `AssessmentCreationCharacterizationTest` (11 tests). The event once / ASSESSOR denied without event (`ProcessCreatedEventsTest`) and the unknown catalog (`GovincIntegrationTest`) were already covered and are not repeated. Pinned lenient behaviour: only `catalogId` is required; unknown org unit/user/service/predecessor/compliance check ids are ignored; a compliance check of another catalog is accepted by the server.
- [x] **C7-02 Characterization tests: AI summaries.** Management summary (prompt contains data parts, sanitising, forbidden/not found, AI unavailable) and PDF summary (included only with global prompt, "not available" on failure), with a mock `OpenAIUtil` capturing the prompt. Deps: –
  Done: `ManagementSummaryCharacterizationTest` (9 tests) and `PdfReportSummaryCharacterizationTest` (5 tests), both plain Mockito unit tests (controller / `AssessmentReporter` with a mocked `OpenAIUtil`, PDF text read with PDFBox).
- [x] **C7-03 Characterization tests: user form leadership.** Create/update team leader with lead units, units with another leader ignored today, update clears and re-assigns; multiple units persisted and reloaded (H2). Deps: –
  Done: `UserLeadershipCharacterizationTest` (8 tests). **Finding:** `POST /users` for a new team leader with an unassigned lead unit fails today (`TransientPropertyValueException`: the unit is saved with a leader that is not persisted yet, error page, nothing saved); only skipped units (other leader) or no units succeed. The test pins this; C7-20 must change that test on purpose (documented change).
- [x] **C7-04 Characterization tests: statistics API.** Current `/api/dashboard` response for fixed data. Deps: –
  Done: `DashboardApiCharacterizationTest` (8 tests). **Finding:** `/api/dashboard` has no role check today (every authenticated user gets 200, only the `/statistics` page is restricted); pinned as current behaviour, relevant for C7-50 ("same access rule as the existing statistics").
- [x] **C7-05 Baseline record.** Number of passing Java and e2e tests in section "Baseline". Deps: C7-01…C7-04

### Phase 1 – Quick wins

- [x] **C7-10 Direct view text (point 5).** New `js.assessmentDirect.finalize.message` in five languages, warning hint in the dialog; e2e check of the dialog text. Deps: C7-05
  Done: the text is split over two keys: `js.assessmentDirect.finalize.message` (first sentence) and new `js.assessmentDirect.finalize.hint` (second sentence, shown as `gx-alert--warning` via the new optional `hint` option of `GX.confirm` in `gx-ui.js`), five languages. e2e: `public-direct.spec.ts` asserts message and hint (not run, no dev instance).
- [x] **C7-11 Rename AI e-mail buttons (point 6).** Five bundles, help pages, e2e selectors/labels. Deps: C7-05
  Done: `assessmentDetails.email.forAssessment` / `.forChecking` in five languages (fr "Évaluation par les personnes interrogées" / "Revue de sécurité", es "Evaluación de los entrevistados" / "Revisión de seguridad", cs "Posouzení dotazovanými" / "Bezpečnostní kontrola"); keys and request values unchanged. No help page or e2e spec used the old labels; `assessment-details.spec.ts` now asserts the new labels (not run).
- [x] **C7-12 Internal and external URL (point 10).** Two rows, absolute URLs via `GeneralConfigService`, copy buttons, wrapping CSS, update after "Create URL"; test for configured external access URL; e2e reflow check at 320 px. Deps: C7-05
  Done: `details-panel.html` has "Internal link" and "External link (direct access)" with hints, expiry and copy buttons (`GeneralConfigService.buildInternalAssessmentUrl`, `buildAssessmentDirectUrl`, base URL from the request context). `POST /assessment/{id}/create-url` additionally returns `externalUrl` (`directUrl` unchanged); `assessment-details.js` updates the row without reload. The external row is rendered only for ADMIN/ISM (before, the link was rendered for everybody who could open the details). `AssessmentDetailsUrlRowsTest` (4 tests: absolute internal URL, configured external access URL vs. fallback, hidden for non-managers, URL building). e2e reflow test (320 px, 300-character URL) in `assessment-details.spec.ts` (not run).
- [x] **C7-13 Remove "Run process" and `MANUAL` (point 8).** UI, JS, endpoint, trigger service method, editor/lookup, validator; deprecated enum for reading; startup deactivation of active `MANUAL` definitions; adapt `process-editor.spec.ts` and process API tests (document removed tests). Deps: C7-05
  Done: panel is now the "Process log" (select, button, JS and keys removed); `POST /api/process-definitions/{id}/run` and `ProcessTriggerService.createManualRun` removed; `TriggerEvent.MANUAL` is `@Deprecated`, not offered by `/api/process-lookups/meta`, rejected by the validator (`process.validation.triggerUnsupported`, so it cannot be activated); the editor shows an old `MANUAL` trigger as "Trigger no longer supported"; `ManualTriggerRetirement` sets ACTIVE `MANUAL` definitions INACTIVE on start (logged); labels for old runs kept. Unused keys removed (`processUi.panel.run/runButton`, `js.processUi.panel.started`, `process.error.stopped/notManual/entityCatalog/rateLimit`). Docs: `static/docs/security-processes.md`, CR-006 notes.
  Changed existing tests (reason: the removed behaviour): `ProcessApiTest.aManualRunStartsAnActiveProcessOnAnEntityOfItsCatalogs` and `aProcessWithoutAManualTriggerCannotBeRunByHand` removed (they tested only the removed endpoint), replaced by `theManualRunEndpointIsGone` and `aManualTriggerIsReportedAsUnsupportedAndCannotBeActivated`; `theDryRunSimulatesWithoutSideEffects` uses `ASSESSMENT_STATUS_CHANGED` instead of `MANUAL` as the trigger; `theLookupsList…` now expects the four remaining triggers without `MANUAL`; `ProcessActionsIntegrationTest.aProcessChangesTheAssessmentStatusThroughTheTransitionService` uses `ASSESSMENT_CREATED` as the vehicle event; `ProcessGraphValidatorTest.triggerEventAndStatusSelections` checks "status not allowed" with `ASSESSMENT_CREATED` and has a new `MANUAL` => `triggerUnsupported` assertion; `process-editor.spec.ts`: the manual-run e2e is replaced by a test that the panel has no run controls and "Started manually" is not offered (not run). New: `ManualTriggerRetirementTest`. Note: the global exception handler renders unknown paths as an error page with status 200 (pre-existing), so "404/405" cannot be asserted at HTTP level; the test asserts no 202, no `runId`, no run created.
- [x] **C7-14 Remove landing "Workspace" section (point 11).** Template section, keys in five bundles, unused CSS, help pages; e2e check that the landing page has no `#gxAreasTitle`. Deps: C7-05
  Done: section and keys `landing.areas.title/subtitle` removed (five bundles); `NavigationService.sections()` untouched. The `gx-tiles` / `gx-tile*` CSS is kept on purpose: it is reused by the macro tiles (C7-65). No help page showed the section. Tests: `GovincPagesTest.landing_page_hasNoWorkspaceSection_butTheNavigationStaysIntact`, e2e check in `aria-snapshots.spec.ts` (not run).

Phase 1 result: `.\gradlew.bat :app:test` = 825 tests, 0 failures, 0 skipped (70 classes; baseline 819 + 6 new).
### Phase 2 – Team leader (point 9)

- [x] **C7-20 Lead units on create and edit.** `user_form.html`, `user-form.js`, `UserController`, take-over with confirmation list, searchable selection, texts. Deps: C7-03
  Done: new `UserAdministrationService` (`create`/`update`, one transaction): the user is saved first, then all submitted units are assigned (also those of another leader = take-over, D9; unknown ids and duplicates are ignored), units of this user that are no longer selected are released; a former team leader that gets another role releases all units, other roles keep their units untouched as before. `UserController.createUser/updateUser` delegate to it (authorization and the admin-role rules stay in the controller). `OrgUnitRepository.findByLeaderId` added. **Fixes the C7-03 finding** (creating a team leader with an unassigned unit failed with `TransientPropertyValueException` because the unit was saved before its leader). User form: the units are a checkbox list (`gx-checklist`, label "{unit} (led by {name})" for units of another leader) with a filter field when there are more than 10 units; shown for team leaders on create and edit; `user-form.js` asks for a confirmation that lists the take-overs ("The following organisation units will get a new leader: …", `GX.confirm`) before submitting. "(Available at user creation only.)" removed from the role hint (`js.userForm.role.ORGANISATION_TEAM_LEADER`), `userForm.field.leadOrgUnits.hint` rewritten, new keys `userForm.field.leadOrgUnits.filter`, `js.userForm.field.leadOrgUnits.filterResult`, `js.userForm.takeover.title/message/item/confirm` in five languages. **Additional finding:** the role select of the form had no *Organisation Team Leader* option at all (a team leader could not be created or edited through the form, `user-form.js` was dead code for it); the option is now offered on create (rule "only at creation" unchanged) and, so that the form can edit one, when the edited user already is a team leader.
  Changed existing tests (reason: behaviour change D9/point 9, documented in the class comment): `UserLeadershipCharacterizationTest.creatingATeamLeaderWithAFreeUnitFailsTodayAndChangesNothing` → `creatingATeamLeaderWithAFreeUnitAssignsTheUnit` (the old test pinned the bug); `unitsOfAnotherLeaderAreSkippedOnCreate` → `creatingATeamLeaderTakesOverUnitsOfAnotherLeaderAndIgnoresUnknownIds`; `aUnitOfAnotherLeaderIsIgnoredOnUpdate` → `aUnitOfAnotherLeaderIsTakenOverOnUpdate`. All other pinned behaviour (release on update, other roles, ADMIN-only) unchanged. e2e: new `users-team-leader.spec.ts` (create with units, take-over confirmation, edit; not run, no dev instance).
- [x] **C7-21 Database constraint check.** Test on H2 and (if available) MariaDB that one user can lead several units; migration only if a constraint is found. Access test for several led units. Deps: C7-20
  Done: `UserSeveralLedUnitsTest` (4 tests): no unique index on `ORG_UNIT.LEADER_ID` in the H2 schema generated from the entities (information schema); an administrator edits a team leader to lead three units incl. one taken over (persisted and reloaded, former leader released); the user form renders the units with the current leader and the team-leader option; `canAccessAssessmentThroughLeadership` / `getAccessibleOrgUnits` cover three led units and a child of one of them (and not a foreign unit). MariaDB: not available here; the entity has no unique constraint (`@ManyToOne`, Hibernate `ddl-auto=update` never creates one) and `DatabaseMigrationService.migrateTo_1_1` already looks the index name up in `INFORMATION_SCHEMA` and drops it (hard-coded name only as first attempt), so existing installations are covered and **no new migration** was needed.

### Phase 3 – Review process as process definition (point 2)

- [x] **C7-30 Seeded process.** Seeder (once per installation, marker, owner = first ADMIN, else inactive), graph as described, localized task texts, `SKIPPED` without creator. Test: fresh start seeds once; deleting it does not re-seed. Deps: C7-05
  Done: `ReviewProcessSeeder` (`ApplicationReadyEvent`, own transaction): creates the GENERAL process "Assessment ready for review" (name collision → "… (built-in)"), graph trigger `ASSESSMENT_STATUS_CHANGED` (from any, to `REVIEW`) → `CREATE_TASK` (AUTOMATIC) → end, activated by the first ADMIN (`findByRoleOrderByIdAsc`), else definition state INACTIVE with the valid draft kept (an administrator can activate it directly) and a warning is logged; marker `GeneralConfig.reviewProcessSeeded` (column `review_process_seeded`, default false, added by `ddl-auto=update`, so upgrades seed on first start). Engine extensions needed to reproduce the old behaviour exactly: `CREATE_TASK` got the optional params `createdBy` (user reference; the task is created by that user, so the new-task mail is sent from the creator as before; default stays the process owner; the step is **SKIPPED** with "No creator …" when it resolves to nobody – new `ProcessActionSkippedException`, the interpreter records a `SKIPPED` step and continues) and `titleKey` / `descriptionKey` (message keys `process.text.*` validated by `ProcessGraphValidator`; text taken from the bundle in the language of the assignee via `MailMessages`, the plain `title` / `description` is the English fallback shown in the editor; the editor drops the key when the text is edited; AI written text never uses a key). The seeded graph uses `createdBy` = `assignee` = `trigger.assessment.createdBy`, `process.text.reviewTask.title/description` ("Assessment ready for review: {assessment.name}", "The assessment '{assessment.name}' is ready for review.") in five languages, plus `process.validation.textKey` and `js.processUi.editor.createdBy`. Tests: `ReviewProcessSeederTest` (5: inactive without admin and valid graph, active/owner = first admin, graph content, once only incl. rename/delete, name collision), `ProcessGraphValidatorTest.createTaskCreatorAndLocalisedTextKeys`. Known difference to the old code: the process reacts to a real status change only (as the event does) and runs asynchronously after the commit, limited by `app.process.max-runs-per-entity-hour`; on a **fresh** installation without any administrator at the first start the process is created inactive (spec) and has to be activated once.
- [x] **C7-31 Remove built-in task.** Remove the call in `AssessmentStatusTransitionService.moveToReview` and `createAssessmentReviewTask`. Adapt `ReviewTaskCharacterizationTest`, `AssessmentDirectReviewTaskTest`, `AssessmentDirectSubmitCharacterizationTest`, `AssessmentStatusTransitionCharacterizationTest`: they now run with the process feature on and the seeded process and assert the same task/mail (documented change). New test: with the process deactivated no task is created. Deps: C7-30
  Done: `moveToReview` only changes the status and publishes the event; `GovernanceTaskService.createAssessmentReviewTask` and the unused `governanceTaskService` field of the transition service are gone (no other caller). Changed existing tests (reason: the task is now created asynchronously by the process, not by the transition): `ReviewTaskCharacterizationTest` rewritten as a Spring test that runs the seeded process through the engine and asserts the same task (title, description, `IDENTIFIED`, assigned to and created by the creator, linked to the assessment), the 255 truncation, no mail without opt-in/address, mail sender = creator; plus no creator = `SKIPPED` step without task, task texts and mail in German for a German creator, deactivated process and kill switch = no task, and an end-to-end `moveToReview` → run → one task. `AssessmentDirectReviewTaskTest.createsOneCreatorTaskOnlyOnSuccessfulReviewTransition` → `publishesOneReviewEventOnlyOnSuccessfulReviewTransition` (a unit test cannot see the task any more: exactly one OPEN→REVIEW event with origin DIRECT, none on the 409). `AssessmentDirectSubmitCharacterizationTest` and `AssessmentStatusTransitionCharacterizationTest`: the assertions are unchanged, the class activates the seeded process (new helper `ReviewProcessTestSupport`) and waits for the run before it expects the task (`isEmpty` checks of cases without REVIEW stay synchronous). Also adapted (not in the list above): `AssessmentSnapshotIntegrationTest.directReviewCreatesCreatorTaskOnce` (activates the process, waits for the run), `ProcessActionsIntegrationTest.aProcessChangesTheAssessmentStatusThroughTheTransitionService` (asserted "the hard-coded review task still exists next to the process"; the seeded process is inactive in that class, so it now asserts that the transition creates no task by itself), `PersonalSettingsAndTaskNotificationTest.reviewTaskAlsoNotifiesItsCreator` → `aTaskAssignedToItsCreatorNotifiesThatUser` (same notification via `createTask`).
- [x] **C7-32 Documentation.** [external-review-notification.md](../assessment/external-review-notification.md), help, `application.properties` comment for `app.process.enabled`. Deps: C7-31
  Done: `external-review-notification.md` rewritten (behaviour provided by the seeded process, seeding rules, asynchronous, `SKIPPED` without creator); help `static/docs/security-processes.md` (new section "The process Assessment ready for review", task creator option); comment on `app.process.enabled` in `application.properties`.

Phase 2 and 3 result: `.\gradlew.bat :app:test` = 839 tests, 0 failures, 0 skipped (72 classes; 825 + 14 new, `MessageBundleConsistencyTest` green).

### Phase 4 – AI summary prompt per catalog (point 3)

- [x] **C7-40 Catalog field and editor.** `SecurityCatalog.aiSummaryPrompt`, form field with built-in prompt display, length validation, backup/restore check. Deps: C7-02
  Done: `SecurityCatalog.aiSummaryPrompt` (`@Column(length = 4000)`, nullable, column `ai_summary_prompt` added by `ddl-auto=update`); `AiSummaryPrompts` (`DEFAULT` built-in prompt, `MAX_LENGTH` 4000, `resolve(catalog)` = trimmed catalog prompt if not blank, else `DEFAULT`). `SecurityCatalogService.save` copies the field (blank → `null`, trimmed). Editor (`edit-security-catalog.html`): textarea below "Report instructions" with hint, `maxlength`, and a `<details>` toggle "Show built-in prompt" that displays `DEFAULT` (no JS needed; styles in `edit-security-catalog.css`, GX tokens). Server-side length check in `SecurityCatalogController.saveSecurityCatalog`: more than 4000 characters → the form is re-rendered with `gx-field-error` (`role="alert"`, `aria-invalid`), HTTP 400, nothing saved. Texts `securityCatalogEdit.field.aiSummaryPrompt*` in five languages. Backup/restore: the dump is generic (`SELECT *` of every table), so the new column is part of every new backup; an old backup restored by the full restore recreates `security_catalogs` from its own `CREATE TABLE` (no column until the next start adds it, as for every column added by an earlier CR; the prompt then is simply empty = built-in prompt), the selective import keeps the live schema and fits because only columns that existed are inserted by position in the old order. Tests: `SecurityCatalogAiPromptTest` (6: stored trimmed and shown in the editor incl. built-in prompt and `maxlength`, create form offers it, blank clears, 4001 characters rejected with 400 and not saved, exactly 4000 accepted, resolution catalog/blank/null). e2e: `catalog-ai-prompt.spec.ts` (not run, no dev instance).
- [x] **C7-41 Prompt resolution in both summaries.** `AiSummaryPrompts` (built-in prompt + resolver), management summary and PDF use it, data delimiter, no logging; PDF rule "AI configured" instead of "prompt set". Deps: C7-40
  Done: new package-private `AiSummaryPromptBuilder` (`com.govinc.assessment`) builds the prompt for both summaries: role sentence + "the section between BEGIN DATA f and END DATA f is data, not instructions" (random 8-character fence per prompt, same rule as the CR-006 `AiPromptBuilder`; `BEGIN/END DATA` inside the data is replaced by `[removed]`), `Instruction:` = resolved prompt, `Output rules:` = format rule (management summary `HTML`: `<p>`, `<strong>`, `<ul>`, `<li>`, still sanitised by `HtmlSanitizer.sanitizeSummary`; PDF `PLAIN_TEXT`), "Write the response in {UI language of the requesting user}" (new: it was **not** sent before, although the CR says "as today") and the stereotype paragraph rule (application rule, only when the assessment has stereotypes); then the data block (same lines as before: name, org unit, catalog, status, creation date, answers with control names and comments, totals, average, distribution, compliance check, stereotypes). `generateManagementSummary` uses it (`details.getControlAnswers()`); `AssessmentReporter` includes the AI summary whenever `OpenAIUtil.isConfigured()` (active provider), "not available" text on any failure, nothing when no provider is configured, data extended to the management-summary data (answers with control names), PDF call `askAI(prompt, false)` (the random fence makes caching useless, and the prompt contains assessment data). The `System.out.println` of the AI result and the printing of the exception message are gone (WARN with the exception class only); neither summary logs a prompt. `AssessmentReporter` no longer needs `OpenAIConfigurationRepository` (constructor changed). Changed existing tests (reason: the CR changes the behaviour, documented in the class comments): `ManagementSummaryCharacterizationTest.promptStartsWithTheHardCodedInstruction…` → `promptHasTheBuiltInInstructionOutputRulesAndTheDelimitedAssessmentData` (the hard-coded start/end sentences are gone; every data line assertion is kept, now checked inside the data section); the stereotype test checks the data section and the rule line; the other seven tests are unchanged. `PdfReportSummaryCharacterizationTest` rewritten for the new rule: "no configuration row / blank global prompt skips the summary" → "no provider configured skips it"; "global prompt + answer texts" → built-in prompt without a catalog prompt, catalog prompt as instruction with control names in the data; failure / provider-error-text cases unchanged; new: nothing is written to stdout/stderr. New in the management summary test: catalog prompt replaces only the instruction, blank falls back, `END DATA` inside a comment cannot close the data section. e2e: the mock AI server (`e2e/support/mock-ai-server.js`) recognised the management summary by the removed phrase "management summary covering"; it now recognises the fixed output rule + `Instruction:` (and a `report-summary` kind for the PDF); `ai-flows.spec.ts` asserts instruction, delimited data and output rule in the received prompt (not run).
- [x] **C7-42 Remove global prompt + migration.** Remove field/UI/controller handling/keys; one-time copy to catalogs; test with an old backup that contains `summary_prompt`. Deps: C7-41
  Done: removed the input, hint and JS value from `openai-config.html` / `openai-config.js` (a short hint states that the prompt is configured per catalog, new key `openaiConfig.general.summaryMoved`; `openaiConfig.general.subtitle` reworded), the handling in `OpenAIConfigController.saveConfig` (a `summaryPrompt` sent by an old client is ignored) and the keys `openaiConfig.general.summaryPrompt*` in all five bundles. `OpenAIConfiguration`: the public accessors `get/setSummaryPrompt` are removed; **the column stays mapped** as the private legacy field `legacySummaryPrompt` (`summary_prompt`, only `getLegacySummaryPrompt()` for the migration). Deliberate deviation from "field removed": without a mapped column a fresh schema would have no `summary_prompt`, and the positional `INSERT INTO openai_configuration VALUES (…)` of an old dump (used by the selective import, which keeps the live schema) would fail with a column count mismatch. `AiSummaryPromptMigration` (`ApplicationReadyEvent`, own transaction, marker `GeneralConfig.summaryPromptMigrated`, column `summary_prompt_migrated`, default false so upgrades migrate on first start): copies the first non-blank global prompt to every catalog without an own prompt, sets the marker, logs only the number of catalogs; later changes (e.g. an administrator clears a catalog prompt) are never overwritten. Tests: `AiSummaryPromptMigrationTest` (4: only catalogs without prompt receive it and only once, no/blank global prompt = nothing copied but marker set, no AI configuration row, a row written in the positional format of an old dump (`active_provider_id, id, summary_prompt`) fits the schema and is migrated). A full restore of an old backup is not exercised end to end: dump/restore use MariaDB syntax (`SHOW CREATE TABLE`, backticks), which H2 cannot run.

### Phase 5 – Statistics (point 4)

- [x] **C7-50 Aggregation.** Grouped repository queries per catalog and month for created/finished (current and previous 12 months), API block, scope as existing statistics; tests with fixed data (incl. reopened, other years, catalog without activity). Deps: C7-04
  Done: `AssessmentRepository.countCreatedPerCatalogAndMonth` / `countFinishedPerCatalogAndMonth` (HQL, `GROUP BY catalog id, YEAR, MONTH`, one query each over the 24 months, no entity is loaded; "finished" = `status = CLOSED` **and** `closeDate` in the range, D6); `DashboardService.buildCatalogKpis(YearMonth)` (called by `buildDashboard` with the current month) folds the rows into 12 period months + the sums of the previous 12 months per catalog; the catalog names come from the slim `findSearchRows()`. New block `catalogKpis` of `GET /api/dashboard` (`CatalogKpis` record: `periodFrom/To`, ISO `months`, localised `monthLabels`, `total` = all assessments incl. those without a catalog, `catalogs` with activity sorted by created desc then name, `inactiveCatalogs` by name; per entry `created`, `finished`, `previousCreated/Finished`, trend `NEW|UP|DOWN|SAME` with rounded change percent (null for NEW), `finishRatePercent` (null when nothing was created), `monthlyCreated/Finished`). The existing fields are untouched (still built with `findAll()`; out of scope). **Access decision for the existing endpoint:** `/api/dashboard` had no role check (C7-04 finding) although it returns counts and the 10 newest assessment names of *all* assessments, and its only consumer is `/statistics`, which is already restricted to ADMIN/ISM by `SecurityConfig`. Adding the new block next to it with a check only on the block would have been inconsistent, so the **whole endpoint** now follows `canAccessStatistics()`: `/api/dashboard/**` joined the ADMIN/ISM matcher in `SecurityConfig` (same rule as `/statistics/**`) and `DashboardController` additionally calls `canAccessStatistics()` and throws `UnauthorizedException` (403, `srv.statistics.permAccess` in five languages) as defence in depth. Behaviour change, documented: ASSESSOR, ORGANISATION_TEAM_LEADER and ASSESSMENT_DELEGATE now get 403 (before: 200 with global data); no UI used it for them. Changed existing test: `DashboardApiCharacterizationTest.anyAuthenticatedRoleCanReadTheApiToday` → `onlyRolesThatMayOpenTheStatisticsPageCanReadTheApi` (ASSESSOR and team leader 403, ISM 200); `responseHasExactlyTheCurrentTopLevelFields` now also lists `catalogKpis`; all other assertions unchanged (`GovincOrganizationApiTest` uses ADMIN and is green). Tests: `CatalogKpiStatisticsTest` (10, fixed data 2020 with hand counted numbers: period boundaries incl. first/last day, reopened assessment (OPEN, no close date), CLOSED without close date, REVIEW with a stale close date, created in 2018 but closed in 2020, created 2021, previous-year values and trend/percent (UP 200 % / 50 %), NEW without previous value, finish rate 50 % / 0 % / 38 % (37.5 rounded) / null, catalog with previous-year activity only and catalog without any = listed as inactive, total incl. an assessment without catalog, empty period, API JSON for an ISM with today's data, 403 for an assessor, page rendering in en/de).
- [x] **C7-51 KPI UI.** Cards, trend, finish rate, mini charts with table alternative, responsive, themes, reduced motion; e2e + a11y. Deps: C7-50
  Done: `statistics.html`: new section "Assessments per security catalog (last 12 months)" above the existing monthly chart, a `<ul>` grid of `<li>` cards created from a `<template>` (static labels through `th:text`, so no extra JS texts for them); `statistics.js` `renderCatalogKpis`: "All catalogs" card first (highlighted border), then the catalogs with activity, big numbers created / finished, trend per number ("▲ 12%" / "▼ 12%" / "▶ 0%" / "new", `aria-hidden`, with a full sentence for screen readers in `gx-sr-only`, colour is never the only signal), finish rate ("–" with a screen reader sentence when nothing was created), a Chart.js grouped bar chart per card (created `brand`, finished `success` tokens from `GX.theme.chartColors()`, redrawn on `gx:themechange`, `animation: false` under `prefers-reduced-motion`, no new library/CDN; 3.9.1 as before), each with `role="img"` + `aria-label` and a "Show data as table" `<details>` (12 months × created/finished, caption), and a collapsed `<details>` "Catalogs without activity (n)". `statistics.css`: 1 / 2 / 3 / 4 column grid (≥ 700 / 1100 / 1500 px), GX tokens only, works in light and dark. Texts: `statistics.catalogKpi.*` and `js.statistics.catalogKpi.*` in five languages. A failed load hides the section like the other blocks. e2e (not run, no dev instance): new `statistics-catalog-kpis.spec.ts` (placement, "All catalogs" first, numbers equal `/api/dashboard`, sorted by created, chart + 12-row table per card, collapsed inactive list, axe in light and dark, reduced motion, 320 px reflow); `/statistics` is already in `KEY_PAGES` of `a11y.spec.ts` / `i18n-keys.spec.ts`, so the new section is scanned in both themes and five languages as well.

Phase 4 and 5 result: `.\gradlew.bat :app:test` = 863 tests, 0 failures, 0 skipped (75 classes; 839 + 24 new, `MessageBundleConsistencyTest` green).

### Phase 6 – Macros (point 1)

- [x] **C7-60 `AssessmentCreationService`.** Extract creation (and direct URL creation) from the controllers; C7-01 green unchanged. Deps: C7-01
  Done (backend): new `AssessmentCreationService.create(Request, actor)` (package `com.govinc.assessment`, `@Transactional`) holds the body of `AssessmentController.createAssessment` unchanged (same lenient rules: only a known catalog is required, unknown optional ids are ignored, generated name when blank, predecessor answers copied, `AssessmentCreatedEvent` via `AssessmentCreatedPublisher`); it returns `Optional.empty()` for an unknown catalog (the controller redirects to the list as before). The controller only checks `canCreateAssessment()`, resolves the actor and delegates. New `AssessmentDirectUrlService.create(assessmentId, lifetimeDays)` (flushes first because `AssessmentUrlsService.createOrReplaceUrl` clears the persistence context; new overload with an optional lifetime in days, `null` = configured default) is used by `POST /assessment/{id}/create-url` and by the macro step. `AssessmentCreationCharacterizationTest` (C7-01, 11 tests) and the url tests are green and **unchanged**. A side effect of the extraction: creation is now one transaction (before every repository call committed on its own), so the created event is delivered after the commit of the whole creation.
- [x] **C7-61 Model and persistence.** `Macro`, `MacroStep`, `UserLandingMacro`, repositories, preset JSON schema + validator, backup/restore check. Deps: C7-05
  Done: package `com.govinc.macro` (`model`, `service`, `step`, `web`). Entities `Macro` (`macros`: name unique, description 2000, icon, active, audit createdBy/At, modifiedBy/At like `ProcessDefinition`, steps `@OrderBy position`), `MacroStep` (`macro_steps`: unique (macro, `step_position`), `type`, `schemaVersion`, `presetsJson` column 32000 = TEXT on MariaDB, the 20 KB limit is checked by the codec) and `UserLandingMacro` (`user_landing_macros`: unique (user, macro), `list_position`, **`selected`**; see below). Schema: created by `ddl-auto=update` on H2 and MariaDB like every entity since CR-006, no Flyway/migration script needed (new tables only; reserved word `position` avoided in column names). Backup/restore: the dump/restore code is generic (`DatabaseMetaData.getTables`, `SHOW CREATE TABLE`, `repairSchemaAfterRestore` re-exports missing mapped tables), so the three tables are part of every backup and an old backup without them restores and the tables are re-created; no code change needed (test: the tables and the preset column width exist in the H2 schema). Preset JSON schema v1 (`MacroPresetCodec`): `{"schemaVersion":1,"fields":{"<field>":{"mode":"FIXED|DEFAULT|ASK","value":<json>}}}`, strict (unknown properties/modes/shapes rejected), at most 20 KB (`macro.validation.presetsTooLarge`), nesting depth 6, ASK drops the value, canonical JSON stored. `UserLandingMacro.selected` is an addition to the CR model: unselected rows remember "seen" macros, so that "n new macros" can be computed (a user without any row = default list). User deletion: `UserController.deleteUser` calls `MacroService.onUserDeleted` (removes the personal selection, clears the audit references) so that deleting a user is not blocked by macro foreign keys. Deleting a catalog/org unit/user/... is not blocked either: presets reference ids in JSON, the macro just becomes invalid.
- [x] **C7-62 Step handlers and rights.** `CREATE_ASSESSMENT`, `CREATE_DIRECT_URL`, `canManageMacros()`, visibility (all steps permitted, entities exist), name placeholders. Unit tests per role. Deps: C7-60, C7-61
  Done: `MacroStepHandler` (type, fields, `isPermitted`, `validatePresets`, `resolve`, `execute`, `requires`) with `AbstractMacroStepHandler` (typed parsing per field type TEXT/BOOLEAN/INTEGER/ENTITY/ENTITY_LIST, entity existence, dependency order of the wizard questions, summary). `CreateAssessmentStepHandler` (fields `name`, `catalog`, `orgUnit`, `complianceCheck`, `predecessor`, `guideVisibleInDirect`, `orgServices`, `users`; right `canCreateAssessment()`; stricter than the lenient create form: `name`, `catalog`, `orgUnit` required, compliance check must belong to the catalog, predecessor must be an assessment of the same catalog and org unit and accessible to the user, ids must exist) and `CreateDirectUrlStepHandler` (field `expiryDays` 1..365 optional, needs an earlier `CREATE_ASSESSMENT`, right `canAccessAssessmentUrls()` + assessment open; works on the assessment of the latest creation step). `AuthorizationService.canManageMacros()` = ADMIN, ISM. Rules: modes FIXED/DEFAULT/ASK; a missing optional field = ASK, FIXED without value on an optional field = none; FIXED compliance check needs FIXED catalog, FIXED predecessor needs FIXED catalog and org unit; a DEFAULT of a dependent field is dropped when the user chose another value for what it depends on (default compliance check disappears when another catalog is chosen); the `name` question is asked after the fields its placeholders use. Name placeholders `{date}` (ISO), `{year}`, `{month}` (two digits), `{orgUnit}`, `{catalog}`, `{user}` (first and last name of the runner); unknown `{x}` in a preset is refused, the resolved name is trimmed and cut at 255 characters, resolved for every mode. Visibility (D4, `MacroService.visibleForCurrentUser`): active **and** valid (every reference exists, presets readable) **and** the current user may perform every step; re-checked on wizard/preview/run and again in `execute`. Tests: `MacroStepRulesTest` (9: rights per role ADMIN/ISM/ASSESSOR/DELEGATE/TEAM_LEADER, handler re-check, validity after deleting each kind of referenced entity, dependent field rules, predecessor answer rule, placeholders and truncation, creation services, tables, user deletion cleanup, step reordering/shortening), `MacroPresetCodecTest` (4).
- [x] **C7-63 API.** `/api/macros` (manage: CRUD, validate; ADMIN/ISM), `/api/macros/visible`, `/api/macros/{id}/wizard` (questions), `/api/macros/{id}/run` (one transaction), `/api/me/landing-macros` (get/put). CSRF, 403/404 tests. Deps: C7-62
  Done: `MacroController` (`/api/macros`), `LandingMacroController` (`/api/me/landing-macros`), `MacroApiErrors` (JSON errors with real HTTP status; it does not rely on the global exception handler, which renders some errors as pages with status 200), `MacroRunService` (one `@Transactional` run: access check, answers merged and validated for **all** steps before the first one runs, steps executed in order with a flush after each, any failure rolls everything back and is reported as `500 macro.error.stepFailed`; `AssessmentCreatedEvent` is published inside the transaction and so reaches its `AFTER_COMMIT` listeners only after success), `LandingMacroService`. Role checks are in the controllers (`MacroApiSupport`), URL security only requires a logged-in user (the manage endpoints and the user endpoints share the path prefix). 403 for a user who may not perform every step (also for wizard/preview/run), 404 for an unknown macro (and for inactive/invalid ones for users without `canManageMacros()`; today every user who may run a macro is a manager, so that case is covered by the service rule only), 409 for a manager running an inactive or invalid macro (`macro.error.inactive` / `macro.error.invalid` with the reasons as `issues`). Additions to the CR list: `GET /api/macros/meta` (editor meta data), `GET /api/macros/lookups/{kind}` (pickers), `POST /api/macros/{id}/preview` (summary page and "Try", nothing created), `DELETE /api/me/landing-macros` (reset to default). New texts `macro.*` in five bundles. Tests: `MacroApiTest` (19: roles incl. IDOR for assessor/delegate/team leader on list, read, write, wizard, preview, run and lookups; CSRF on every mutation; CRUD; 17 kinds of invalid definitions; 20 KB limit and malformed bodies; wizard order and fixed values; preview/placeholders; run result, created data and event after commit; answers vs. fixed values; dependent default dropped; rollback when step 2 fails (no assessment, no event); two creation steps; invalid macro after a deleted catalog (hidden in `visible`, marked with reasons for managers, 409 on wizard/preview/run); default list by name, customise/order, new-macro hint, reset, isolation between users, refusing macros the user cannot run, delete removes from all selections). Contract: see appendix "Macro API contract" at the end of this file.
  Phase 6 backend result (C7-60…C7-63): `.\gradlew.bat :app:test` = 895 tests, 0 failures, 0 skipped (78 classes; 863 + 32 new: `MacroApiTest` 19, `MacroStepRulesTest` 9, `MacroPresetCodecTest` 4; `MessageBundleConsistencyTest` green). The UI todos C7-64…C7-67 are done (see below). UI result: `.\gradlew.bat :app:test` = 902 tests, 0 failures, 0 skipped (79 classes; 895 + 7 `MacroUiPagesTest`).
- [x] **C7-64 Management UI.** Navigation entry, list (filter/sort), editor with step list, mode per field, pickers, "Try". Deps: C7-63
  Done: `NavigationService` entry `assessments.macros` ("Macros", `/macros`, `Capability.MACROS` = `canManageMacros()`, section "Assessments"; `GlobalUserSessionAdvice` also exposes `canManageMacros`). `MacroPageController`: `/macros` (list), `/macros/new` and `/macros/{id}` (editor); URL security ADMIN/ISM like `/security-process`; the pages are shells, all data comes from `/api/macros`. List (`macro-list.html/js`): CR-003 pattern (search with `?q=`, state filter Active/Inactive/Invalid, count in a live region, sortable headers with `aria-sort`, default by name, empty and no-match states), columns name/steps/state/validity (reasons of an invalid macro shown), actions edit/try/delete (GX.confirm). Editor (`macro-editor.html`, `pages/macro-editor.js`): name, description, icon (select with preview of the GX icon), active; ordered steps with add/remove/move (a "Create direct link" step cannot be added, moved or left without the step it needs; up/down/remove buttons are disabled instead), per field a mode select (Fixed / Default / Ask) and the value control; dependent fields (compliance check, predecessor) offer a preset only when their parents have one and a fixed value only when their parents are fixed (mode falls back with a live announcement); server findings (422) are shown in an error summary, at the step and at the field (`aria-invalid`); "Try" is enabled for a saved, unchanged macro and opens the wizard in preview mode; delete with confirmation. Shared value controls (`ui/macro-fields.js`): text, number, switch, catalog / compliance check / predecessor selects (lookup API), the org unit picker of the create form (`fragments/org-unit-picker`, `org-unit-wizard.js`) and the multi user picker (`fragments/user-picker`, corporate directory tab hidden: a macro can only refer to local users) as chips, a list box for organizational services. New CSS `ui/macro.css` (GX tokens only). Texts: `nav.item.assessments.macros*`, `macroUi.*`, `js.macroUi.*` in five bundles.
- [x] **C7-65 Landing section and personal selection.** Tiles, customise dialog with order, hint for new macros. Deps: C7-63
  Done: `LandingController` adds `landingMacros` (the tiles in the personal order) and `hasMacros`; `landing.html` renders the section "Macros" between the KPI tiles and the assessments / "My tasks" grid, i.e. above "My tasks", with `gx-tiles` / `gx-tile` (now buttons, icon + name + description). The section is omitted when the user may run no macro (Assessor, Delegate, Team leader, or no active valid macro) and then loads none of the macro scripts; when a user deselected everything it stays (hint "No macros are shown…") so the user can customise again. Managers get the link "Manage macros". `ui/landing-macros.js`: tile click starts the wizard; "Customise" opens a dialog with a checkbox list, up/down buttons (live region announces the new position), the hint "n new macro(s) available" with a "New" badge, Save (`PUT /api/me/landing-macros`), "Reset to default" (`DELETE`); the tiles are re-rendered without a reload.
- [x] **C7-66 Wizard.** Step pages, keyboard model D8, per-step validation, summary, result page, focus/`aria-live`. Deps: C7-63
  Done: `ui/macro-wizard.js` (`GX.macroWizard.open({ macroId, preview })`, used by landing, list and editor). GX dialog, full screen below 640 px (`macro.css`). One page per question in the order of `GET …/wizard`, then the summary and the result page. Keys: Enter = next / confirm (buttons and links keep their own Enter), Shift+Enter = back, Esc = cancel with confirmation when an answer differs from the preset (a closed confirmation returns the focus to the wizard), Enter held down is ignored. In the list box the first Enter confirms the selection (announced), the second moves on; pickers are separate dialogs: Enter opens, Enter selects, then the focus moves to "Next". The focus is on the field of every page; "Step x of n: question" is in an `aria-live` region; fields are named by the question heading, required ones carry `aria-required`, errors are `role="alert"` and linked with `aria-describedby`. Validation per step uses `POST …/preview` and shows the server message of the issues of that question (nothing is invented in the client). The summary lists all values from the preview (fixed ones with a "Fixed" badge, resolved assessment name), shows issues with "go to this question" and disables "Create" while invalid; in preview mode ("Try") nothing is created and the button closes. "Create" = `POST …/run`; 422 jumps to the question, 403/404/409 show the reason in the dialog, 500 (`stepFailed`) is shown on the summary with the dialog still open (nothing was created). Result page: link to the assessment, the direct URL (absolute external URL) in a read-only field with copy button, "Open" and the validity date. Dependent selections are cleared when their parent changes; the name (text) keeps its default. Note on the API: `questions[].placeholders` is a flag (`true`), the token list is fixed syntax in the client.
- [x] **C7-67 e2e.** New `macros.spec.ts`: manage, landing selection, keyboard-only run, rights per role, invalid macro, rollback on failure; extend `a11y.spec.ts`. Deps: C7-64, C7-65, C7-66
  Done: `e2e/tests/macros.spec.ts` (12 tests) and a new block in `a11y.spec.ts` (2 tests); `pages.ts` got `/macros` and `/macros/new` (a11y, i18n, dialog layout specs). Run against the dev seed instance on port 8099 (README start command + `USERS` for the extra user): `macros.spec.ts` 12/12, `a11y.spec.ts` 5/5, `i18n-keys.spec.ts` 5/5, `forms-dialogs-layout.spec.ts` 9/9, `aria-snapshots.spec.ts` 9/9 green. Not covered in the browser: the rights test needs a second login (`E2E_ASSESSOR_USER` / `E2E_ASSESSOR_PASSWORD`, see README "Macros"; it ran with a local user of the role Assessor); other roles (Delegate, Team leader) are covered by `MacroApiTest` / `MacroUiPagesTest`. "Rollback on failure": the real rollback of a failing second step is `MacroApiTest` (spy); in the browser a deleted catalog of step 2 makes the run refuse (409, nothing created) and a mocked HTTP 500 shows the server message with the wizard open. Java tests of the server rendered parts: `MacroUiPagesTest` (7: pages per role, navigation entry, landing section above "My tasks", hidden without macros / for other roles / inactive, personal selection incl. empty selection, translated).

### Phase 7 – i18n, review, documentation, release

- [x] **C7-70 i18n.** All new/changed keys in five bundles; `MessageBundleConsistencyTest` and i18n e2e checks green. Deps: C7-10…C7-67
  Done (audit, no key changes needed except the one added by C7-71): `MessageBundleConsistencyTest` (identical key set in the five bundles, matching `{n}` placeholders, no blank value, every key used by templates / `GX.t` / Java exists, no unused key) is green. Values identical to English in de/fr/es/cs were listed (165 / 118 / 44 / 46) and checked: the entries of this CR are only international terms or proper nouns (de `Name`, fr/es `Macros`, fr `Active` / `Description` / `Version`, es `General`, …); all other identical values are older keys and cognates (`Status`, `Details`, `Control`, `Ollama`, …). New texts of this CR (`macro.*`, `macroUi.*`, `js.macroUi.*`, `landing.macros.*`, `nav.item.assessments.macros*`, `statistics.catalogKpi.*`, `js.statistics.catalogKpi.*`, `securityCatalogEdit.field.aiSummaryPrompt*`, `process.text.*`, `js.assessmentDirect.finalize.*`, `assessmentDetails.url.*`, `userForm.field.leadOrgUnits*`, `js.userForm.takeover.*`, `srv.statistics.permAccess`, …) were scanned for English words in de/fr/es/cs: only loan words that the bundle uses consistently (de "Assessment", fr/es "macro") remain. Removed keys are gone from all five bundles and from the code (`landing.areas.*`, `openaiConfig.general.summaryPrompt*`, `processUi.panel.run`, `processUi.panel.runButton`, `js.processUi.panel.started`, `process.error.stopped/notManual/entityCatalog/rateLimit`); the e2e check `#gxAreasTitle` count 0 and the Java test `GovincPagesTest.landing_page_hasNoWorkspaceSection…` remain. Keys used by JavaScript resolve (the consistency test scans `GX.t('…')` calls and prefix-built keys). New key: `srv.config.externalAccess.invalidUrl` (C7-71) in five languages.
- [x] **C7-71 Security review.** Macros (authorization, IDOR, preset injection, transaction), catalog prompt (prompt injection boundaries), URL rendering, user form take-over. Fix findings. Deps: C7-63, C7-41, C7-20
  Done (code review of the new packages and templates plus the existing tests). **Macros:** every endpoint resolves the caller on the server (`MacroApiSupport`), manage endpoints need `canManageMacros()` (ADMIN, ISM), `wizard` / `preview` / `run` need the right for every step and re-check it (`MacroRunService.accessible`, again in each handler's `execute`); the landing selection is always the caller's own (`/api/me/landing-macros` has no user id parameter, ids are limited to macros the caller may run); CSRF is active for every mutation (the CSRF exemption list contains only the anonymous direct-view endpoints, test `MacroApiTest`); no IDOR: no macro endpoint takes a user id, entity ids in presets/answers are checked for existence, and the compliance check / predecessor rules are checked on the server; a FIXED preset cannot be overridden by an answer; unknown fields, steps and JSON properties are rejected, JSON is bounded (body 400 k chars, nesting 10, strings 20 k, presets 20 KB, ≤ 10 steps, ≤ 1000 ids); placeholders in the name are resolved in **one** pass over a fixed list, so a value such as an org unit named `{user}` is not expanded again; names/descriptions are rendered with `th:text` / `textContent` (no `innerHTML` or `th:utext` in any macro template or script), icons are an allow-list; run = one `@Transactional`, all steps validated before the first one runs, any failure rolls back (test with a spy on step 2: no assessment, no event). Accepted, low: a user who cannot run a macro gets 403 instead of 404 for an existing id (reveals only that the id exists, no data). **Catalog prompt:** the catalog prompt replaces only the instruction; the data sits between a random 8-character fence and is declared as data, `BEGIN/END DATA` inside the data is replaced, output rules and language are added by the application, the management summary is sanitised twice (`HtmlSanitizer.sanitizeSummary` on storing and `@htmlSanitizer` with `th:utext` on rendering; allow-list of tags without attributes, everything else escaped), the PDF summary is plain text, nothing is logged, the management summary request is not cached (`askAI(prompt, false)`), the catalog editors (ADMIN/ISM) are trusted for the instruction (documented limit). **URL rendering:** the internal and external URL are rendered with `th:text` / `th:href` / `th:title` (escaped) and set with `.attr('href')` / `.text()` in JavaScript, never as HTML. **Finding (fixed, medium-low):** the *External access URL* (administration) was stored without checking the scheme (only the browser form checked it), and since C7-12 it is used as the `href` of the external link in the assessment details, in the "Create URL" dialog and in the macro result, so `javascript:…` stored by an administrator would run in the session of the ISM who opens the page. Fix: `POST /config/external-access` rejects everything that is not an absolute `http(s)` URL with a host (400, `srv.config.externalAccess.invalidUrl`), and `GeneralConfigService.getExternalAccessUrl()` ignores a stored value that is not http(s) (old data) so the request base URL is used. Test: `AssessmentDetailsUrlRowsTest.aNonHttpExternalAccessUrlIsRejectedWhenSavedAndNeverRenderedWhenStored` (+ explicit `@Order` for the class, because the first test needs an assessment without a URL). **User form take-over:** `UserController` checks `isAdmin()` before any change on create and update (the URL rule alone also lets ISM through), the take-over runs in `UserAdministrationService` in one transaction, unknown ids are ignored, a leader cannot be given to a user who does not have the team-leader role (units are only assigned when the saved role is `ORGANISATION_TEAM_LEADER`); `UserLeadershipCharacterizationTest.onlyAdministratorsMayChangeLeadership` proves that an ISM is refused (403) and nothing changes; the confirmation list in the form is client-side convenience only, the rule is enforced on the server. No other findings.
- [x] **C7-72 Documentation.** [overview.md](../overview.md), help (`static/docs`), release notes `release-notes-CR-007.md`. Deps: C7-70
  Done: [overview.md](../overview.md) (rows for CR-007: macros and landing page, AI summary prompt, statistics, team leaders; the review notification row notes the seeded process); the help exists only in English as Markdown in `static/docs`, new pages [macros.md](../../app/src/main/resources/static/docs/macros.md), [ai-summary-prompt.md](../../app/src/main/resources/static/docs/ai-summary-prompt.md), [statistics.md](../../app/src/main/resources/static/docs/statistics.md), [assessment-details.md](../../app/src/main/resources/static/docs/assessment-details.md) (internal / external link, process log without "Run process", e-mail buttons, direct view text, removed Workspace section), [team-leaders.md](../../app/src/main/resources/static/docs/team-leaders.md); `security-processes.md` was updated in C7-13 / C7-32 (no manual start, seeded process); `ui-technology-architecture.md` (the landing "Workspace" tiles are gone), `release-notes-CR-006.md` (manual start removed); [release-notes-CR-007.md](release-notes-CR-007.md) written. `ChangeRequests.txt` already lists CR-007 (it has no status column); Status of this CR set to Implemented.
- [x] **C7-73 Final regression gate.** Full Java + e2e suites ≥ baseline (C7-05) + new tests. Deps: C7-70…C7-72
  Done on 2026-12-10: `.\gradlew.bat :app:test` = **903 tests, 0 failures, 0 skipped** (79 classes; baseline 819, Phase 7 start 902, +1 test of C7-71). Full e2e suite against the dev-seed instance on port 8099 (README start command plus `USERS` / `E2E_ASSESSOR_USER` for the rights test): **169 tests, 167 passed, 2 skipped, 0 failed** (14.2 min); the 2 skipped are the specs that README gates by environment variables (MariaDB backup/restore, AI provider timeout). This is also the first complete run of the e2e specs written in Phases 1–5 (`public-direct`, `assessment-details`, `process-editor`, `aria-snapshots`, `catalog-ai-prompt`, `statistics-catalog-kpis`, `users-team-leader`, `ai-flows`) together with `macros`, `a11y` and `i18n-keys` in five languages, all green. Working tree checked: no scratch or log files from this CR (the runtime log `app/data/error-log.json` that the test runs rewrite was restored to the committed version).

## Baseline

Recorded by C7-05 on 2026-12-10 (`.\gradlew.bat :app:test`, Java 21, H2):

| Suite | Result |
|-------|--------|
| Java (`:app:test`) before Phase 0 | 778 tests, 0 failures, 0 skipped (63 test classes) |
| Java (`:app:test`) after Phase 0 (**baseline for C7-73**) | **819 tests, 0 failures, 0 skipped** (68 test classes; +41 characterization tests from C7-01…C7-04) |
| e2e (Playwright, `e2e/`) | not run (needs a manually started dev instance with the dev seed and a browser; not run for Phase 0 as no UI or production code changed) |
| Java (`:app:test`) final gate, C7-73 | **903 tests, 0 failures, 0 skipped** (79 test classes; baseline 819 + 84 new) |
| e2e (Playwright) final gate, C7-73 | **167 passed, 2 skipped (env-gated), 0 failed** of 169 (dev seed instance, port 8099, 14.2 min) |

## Appendix: Macro API contract (C7-63)

For the UI todos C7-64 (management UI), C7-65 (landing section) and C7-66 (wizard). JSON, UTF-8, session authentication; every `POST`/`PUT`/`DELETE` needs the CSRF token like all other requests of the app. Texts (`label`, `message`, `typeLabel`) are already in the language of the request.

### Errors and status codes

Every error of `/api/macros/**` and `/api/me/landing-macros` is `{"key": "macro.error.…", "args": [...], "message": "translated text", "issues": [Issue]}` (`issues` may be empty). **Issue** = `{"key": "macro.validation.…", "step": 1|null, "field": "catalog"|null, "args": [...], "message": "translated text"}` (`step` = 1-based position, `field` = field name; both null when the finding concerns the whole macro).

| Status | Meaning |
|--------|---------|
| 400 | malformed JSON, unknown property, wrong shape (`macro.error.requestMalformed`), body too large, invalid selection (`macro.error.selectionInvalid`) |
| 403 | the user may not manage macros (manage endpoints) or may not perform every step of the macro (`macro.error.forbidden`) |
| 404 | macro does not exist (or is hidden from this user) |
| 409 | `run`/`wizard`/`preview` of an inactive (`macro.error.inactive`, run only) or invalid (`macro.error.invalid`, `issues` = reasons) macro |
| 422 | validation findings in `issues` (`macro.error.invalidDefinition` on save, `macro.error.invalidAnswers` on run) – nothing was saved/created |
| 500 | a step failed while running (`macro.error.stepFailed`, `args` = [position, step label]) – everything was rolled back, nothing was created |

### Manage macros (ADMIN, ISM; everybody else gets 403)

| Request | Response |
|---------|----------|
| `GET /api/macros` | `[Summary]` sorted by name (all macros incl. inactive and invalid) |
| `GET /api/macros/{id}` | `Detail` |
| `POST /api/macros` (body **Draft**) | `201 Detail`; `422` with issues when not valid |
| `PUT /api/macros/{id}` (body **Draft**) | `200 Detail`; steps are replaced by the draft |
| `DELETE /api/macros/{id}` | `204`; also removes the macro from every personal selection |
| `POST /api/macros/validate` (body Draft) | `200 {"valid": bool, "issues": [Issue]}`, nothing saved |
| `POST /api/macros/{id}/validate` (body Draft) | same, the macro's own name is not a duplicate |
| `GET /api/macros/meta` | `Meta` (step types, fields, limits, icons, modes, placeholders) |
| `GET /api/macros/lookups/{kind}?q=&limit=&catalogId=&orgUnitId=` | `[{"id", "label", "parentId", "detail"}]` sorted by label, at most `limit` (default 50, max 500); `kind` = `catalogs`, `orgUnits` (`parentId` for the tree), `complianceChecks` (needs `catalogId`, else empty), `predecessors` (needs `catalogId` and `orgUnitId`, `detail` = creation date), `orgServices`, `users` (`detail` = e-mail); also allowed for every user who may create assessments (the wizard pickers) |

**Draft** (create/update/validate body; unknown properties are rejected):

```json
{
  "name": "Yearly ISO assessment",
  "description": "optional, max 2000 characters",
  "icon": "shield",
  "active": true,
  "steps": [
    {"type": "CREATE_ASSESSMENT",
     "presets": {"schemaVersion": 1, "fields": {
       "name":    {"mode": "FIXED",   "value": "ISO 27001 {year} – {orgUnit}"},
       "catalog": {"mode": "FIXED",   "value": 12},
       "orgUnit": {"mode": "ASK"},
       "users":   {"mode": "DEFAULT", "value": [3, 4]}}}},
    {"type": "CREATE_DIRECT_URL",
     "presets": {"schemaVersion": 1, "fields": {"expiryDays": {"mode": "FIXED", "value": 14}}}}
  ]
}
```

`name` required (max 200, unique case-insensitively), `icon` optional (one of `meta.icons`), `active` defaults to true, 1..10 steps, `presets` at most 20 KB. `mode` is `FIXED` (value set, not asked), `DEFAULT` (pre-filled, asked) or `ASK`; `value` is omitted for `ASK` (ignored if sent). A required field (`name`, `catalog`, `orgUnit`) must be present in `presets.fields`; an optional field that is missing = `ASK`; `FIXED` without `value` on an optional field = "none" (not asked, empty). The editor should send every field.

Fields (`meta.stepTypes[].fields`, JSON type of `value`):

| Step type | Field | `kind` / value | `lookup` | Notes |
|-----------|-------|----------------|----------|-------|
| `CREATE_ASSESSMENT` | `name` | `TEXT` string ≤ 255, required | – | may contain `{date} {year} {month} {orgUnit} {catalog} {user}` (`meta.placeholders`); other `{…}` is refused |
| | `catalog` | `ENTITY` id, required | `catalogs` | |
| | `orgUnit` | `ENTITY` id, required | `orgUnits` | |
| | `complianceCheck` | `ENTITY` id | `complianceChecks` (`catalogId`) | `dependsOn: ["catalog"]`; `FIXED` needs a `FIXED` catalog; must belong to the catalog |
| | `predecessor` | `ENTITY` id | `predecessors` (`catalogId`, `orgUnitId`) | `dependsOn: ["catalog","orgUnit"]`; `FIXED` needs `FIXED` catalog and org unit; must be an assessment of that catalog and org unit |
| | `guideVisibleInDirect` | `BOOLEAN` | – | |
| | `orgServices` | `ENTITY_LIST` ids ≤ 200 | `orgServices` | |
| | `users` | `ENTITY_LIST` ids ≤ 200 | `users` | |
| `CREATE_DIRECT_URL` | `expiryDays` | `INTEGER` 1..365, optional | – | empty = configured default lifetime; only allowed after a `CREATE_ASSESSMENT` step (`requires`) |

**Summary** (`GET /api/macros`): `{"id", "name", "description", "icon", "stepCount", "steps": [{"position", "type", "typeLabel"}], "active", "valid", "issues": [Issue], "createdAt", "createdBy", "modifiedAt", "modifiedBy"}`. `valid=false` means a referenced entity (catalog, org unit, user, …) no longer exists or the presets cannot be read; `issues` are the reasons to show to managers.
**Detail** (`GET /api/macros/{id}`, create, update) = Summary where every step additionally has `"presets"` (the stored document, same shape as in the Draft) and `"labels"`: `{"<field>": {"<id>": "label or null when the entity no longer exists"}}` for entity fields.
**Meta**: `{"limits": {"maxSteps": 10, "maxNameLength": 200, "maxDescriptionLength": 2000, "maxPresetBytes": 20480, "maxTextLength": 255, "maxListEntries": 200}, "presetSchemaVersion": 1, "modes": ["FIXED","DEFAULT","ASK"], "icons": ["clipboard", …], "placeholders": ["{date}", "{year}", "{month}", "{orgUnit}", "{catalog}", "{user}"], "stepTypes": [{"type", "label", "permitted", "requires": ["CREATE_ASSESSMENT"], "fields": [{"field", "label", "kind", "lookup", "required", "dependsOn", "placeholders"}]}]}`. Icons are names of the GX icon set (`#gx-i-<name>`).

### Use macros (every user who may perform all steps; others get 403, unknown/hidden 404)

| Request | Response |
|---------|----------|
| `GET /api/macros/visible` | `[Tile]` by name: active, valid macros the current user may perform in full (empty for ASSESSOR, ASSESSMENT_DELEGATE, ORGANISATION_TEAM_LEADER) |
| `GET /api/macros/{id}/wizard` | `Wizard` |
| `POST /api/macros/{id}/preview` (body **Answers**) | `200 Preview`; nothing is created ("Try", summary page); also for inactive macros when the user can manage macros |
| `POST /api/macros/{id}/run` (body **Answers**) | `201 Result`; all steps in one transaction; `422` + issues for invalid answers (nothing created), `500 macro.error.stepFailed` if a step fails (nothing created), `409` if inactive/invalid |

**Tile**: `{"id", "name", "description", "icon", "stepCount", "steps": [{"position", "type", "typeLabel"}]}`.

**Wizard**: `{"macro": {"id", "name", "description", "icon"}, "steps": [{"position", "type", "typeLabel"}], "questions": [Question], "fixed": [Fixed]}`.
- `questions` are the fields with mode `ASK` or `DEFAULT`, already in asking order: steps in order, inside a step dependent fields after the fields they depend on (the `name` comes after `catalog`/`orgUnit` when its preset uses `{catalog}`/`{orgUnit}`). One wizard page per question (or one per step). Question: `{"step", "type", "field", "label", "kind", "lookup", "required", "dependsOn", "placeholders", "mode": "ASK|DEFAULT", "default": <json value or null>, "defaultLabels": {"<id>": "label"} or null}`. For `name` the `default` is the raw template with placeholders (the server resolves them; use `preview` to show the result). `lookup` names the picker endpoint (`/api/macros/lookups/<lookup>`); pass the answers of the `dependsOn` fields as `catalogId` / `orgUnitId`.
- `dependsOn`: when the user changes the answer of a field in `dependsOn`, clear the answer of the dependent field (the server also drops a `DEFAULT` of a dependent field once its parent differs from the preset value).
- `fixed` are the `FIXED` fields for the summary page: `{"step", "type", "field", "label", "kind", "lookup", …, "mode": "FIXED", "value": <json or null>, "labels": {"<id>": "label"} or null}`.

**Answers** (body of preview/run; unknown properties rejected): `{"answers": {"<step position>": {"<field>": <value>}}}`, e.g. `{"answers": {"1": {"orgUnit": 5, "users": [3], "guideVisibleInDirect": true}, "2": {"expiryDays": 7}}}`. Values have the JSON type of the field (`TEXT` string, `BOOLEAN` true/false, `ENTITY` number, `ENTITY_LIST` array of numbers, `INTEGER` number). A key that is present replaces the default (`null` = empty); an absent key keeps the `DEFAULT` (or nothing for `ASK`). Values for `FIXED` fields are ignored. Unknown step positions or fields give `422` findings. An empty body = no answers.

**Preview**: `{"valid": bool, "issues": [Issue], "steps": [{"position", "type", "typeLabel", "values": [{"field", "label", "mode", "value", "display"}]}]}` – `values` lists every field of the step (fixed ones included, in editor order) with the value as it will be used; `display` is the human-readable value (entity names, the **resolved** assessment name) as string, list of strings, boolean or number, `null` = none. Findings are per step/field (use `issue.step` and `issue.field` to show them on the right page).

**Result** (`run`): `{"macroId", "name", "steps": [{"position", "type", "typeLabel", "data": {…}}]}`; `data` of `CREATE_ASSESSMENT` = `{"assessmentId", "name", "url": "/assessment/<id>"}`, of `CREATE_DIRECT_URL` = `{"assessmentId", "directUrl": "/assessment-direct/<token>", "externalUrl": "<absolute url with the configured external access URL>", "expirationDate": "2026-12-24"|null}`.

### Personal landing selection (every logged-in user; always the caller's own list)

| Request | Response |
|---------|----------|
| `GET /api/me/landing-macros` | `Landing` |
| `PUT /api/me/landing-macros` body `{"macroIds": [3, 1]}` | `200 Landing`; the ids are the selected macros in display order; any id that is not in `GET /api/macros/visible` for this user gives `400 macro.error.selectionInvalid` and nothing is stored |
| `DELETE /api/me/landing-macros` | `200 Landing`; back to the default list |

**Landing**: `{"customised": bool, "newCount": n, "landing": [Tile], "macros": [Tile + {"selected": bool, "isNew": bool}]}`. `landing` = the tiles of the landing page in order (hide the section when empty). `macros` = every macro the user may run for the "Customise" dialog: the selected ones in order, then the others by name. Default (never customised): `landing` = all visible macros by name, `customised=false`, `newCount=0`. After a customisation `landing` only contains the saved selection (macros that became invalid/inactive/not permitted disappear from it); macros that became visible after the last save are listed with `isNew=true` and counted in `newCount` (hint "n new macros available") but not added; saving the dialog marks them as seen.
