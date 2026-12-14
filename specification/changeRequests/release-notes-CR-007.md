# Release notes: CR-007 Macros, review process as a process, assessment improvements

Date: 2026-12-10. Change request: [CR-007](CR-007-macros-and-assessment-improvements.md). Status: implemented.

## What is new for users
- **Macros** (administrators and information security managers manage them under **Assessments > Macros**): reusable shortcuts with preset field values. A macro has 1 to 10 steps; first step types are *Create assessment* and *Create direct link*. Every field is **Fixed**, **Default** or **Ask**; the name can use `{date}`, `{year}`, `{month}`, `{orgUnit}`, `{catalog}`, `{user}`. They are started from the new landing page section **Macros** (above *My tasks*): a wizard asks one question per page, `Enter` goes to the next page, `Shift+Enter` back, `Esc` cancels, the last page is a summary. All steps run in one transaction. Everybody can choose and order their own macros (*Customise*). A macro is only offered to a user who may perform every step; invalid macros (deleted catalog, org unit, ...) are hidden and marked for managers.
- **AI summary prompt per security catalog** (catalog editor, below *Report instructions*, max. 4000 characters; empty = built-in prompt). Used by the management summary and by the AI summary of the PDF report. The PDF contains the AI summary whenever an AI provider is configured. The global summary prompt of the AI settings is gone; on the first start an existing global prompt is copied once to every catalog without a prompt.
- **Statistics**: per security catalog the assessments **created** and **finished** (closed, by close date) in the last 12 months, with trend against the previous 12 months, finish rate and a monthly chart with a table alternative.
- **Assessment details**: the row *Assessment URL* is replaced by an **internal link** and an **external link (direct access)** with descriptions, expiry date and copy buttons. Long URLs wrap.
- **Direct view**: new confirmation text for *Ready for review*, the second sentence is highlighted.
- **Send e-mail**: the AI buttons are called **Interviewee assessment** and **Security review**.
- **Review process**: the review task (and its mail) for *ready for review* is now a normal, visible and changeable **seeded process** "Assessment ready for review" under Security processes (see below).
- **Team leaders**: one person can lead several organisation units; the lead units are editable when a user is created **and** edited; a unit that is led by somebody else can be taken over after a confirmation. The role *Organisation team leader* is now selectable in the user form (it was missing).
- **Removed**: *Run process* in the assessment details (and the `MANUAL` trigger and its API); the landing section *Workspace - Jump straight into an area*. The navigation menu is unchanged; the process log in the assessment details stays.
- Five languages for all new texts (Czech and Spanish machine translated like CR-005, not reviewed by native speakers).

User help: [macros](../../app/src/main/resources/static/docs/macros.md), [AI summary prompt](../../app/src/main/resources/static/docs/ai-summary-prompt.md), [statistics](../../app/src/main/resources/static/docs/statistics.md), [assessment details](../../app/src/main/resources/static/docs/assessment-details.md), [team leaders](../../app/src/main/resources/static/docs/team-leaders.md), [security processes](../../app/src/main/resources/static/docs/security-processes.md).

## Amendment (2026-12-10): macros can send e-mails
- A macro can contain the step **Send e-mail** and has the option **Interviewees** (registered users and freely entered people). The recipients are either *automatic* (the interviewees) or *asked* in the wizard (proposal: the interviewees). The text is written by the **AI with an editable preview** (placeholder `{recipientName}` for the name of each recipient) or by a person. Mails are sent per recipient **after the macro has been saved**; delivery errors are shown on the result page and do not undo the macro. API: step type `SEND_EMAIL`, `interviewees` in the macro draft/detail, `POST /api/macros/{id}/email-draft`; see the appendix of the CR.
- Optional fields of *Create assessment* (predecessor, compliance check, organisational services, ...) can be set to **Empty** in the editor, independent of the catalog and the organisation unit.
- Tests: `MacroEmailStepTest` (15), `macros-email.spec.ts` (4, with an SMTP server inside the spec). No new key outside the five bundles; the German, French, Spanish and Czech texts are written by hand like the rest of this CR.

## Upgrade notes (behaviour changes)
- **Seeded process.** On the first start the process "Assessment ready for review" is created once (marker in the general configuration; not re-created when deleted or changed), owner = the first administrator; without an administrator it is created inactive and must be activated once. It creates the same task and mail as before, but **asynchronously after the status change** and subject to the process limits (`app.process.max-runs-per-entity-hour`). With `app.process.enabled=false`, the kill switch, or the process deactivated, **no review task is created** (documented in the help and in `application.properties`). The process action *Create task* got the options *creator* and localised text keys for this.
- **Manual process start removed.** `POST /api/process-definitions/{id}/run` and `TriggerEvent.MANUAL` are gone (the enum value stays deprecated for reading). Definitions with a manual trigger are shown as invalid, cannot be activated, and active ones are set inactive on start (logged).
- **Statistics API.** `GET /api/dashboard` now follows the rule of the statistics page (administrators and information security managers); assessors, team leaders and delegates get 403 (before: 200 with global data).
- **PDF summary.** Included whenever an AI provider is configured (before: only with a non-empty global prompt). The response language is the language of the requesting user, also for the management summary.
- **Details page.** The external link row is shown only to administrators and information security managers (before the direct link was visible for everybody who could open the details).
- **External access URL.** Must be an absolute `http://` or `https://` URL: the server now rejects other values and ignores a stored value that is not http(s) (security finding of C7-71).
- **Database.** New columns and tables (`macros`, `macro_steps`, `user_landing_macros`, `security_catalogs.ai_summary_prompt`, two marker columns in the general configuration) are created by the schema update; no migration script. The column `openai_configuration.summary_prompt` stays (ignored); old backups still restore.
- Assessment creation is now one transaction (`AssessmentCreationService`); the created event is delivered after the commit of the whole creation.

## Quality
- Java: 903 tests before the amendment, **918** after it (778 before the change request, 819 after the characterization tests), 0 failures, 0 skipped; `MessageBundleConsistencyTest` green. Characterization tests were written first for assessment creation, AI summaries, user leadership and the statistics API; existing tests that had to change (removed or intentionally changed behaviour) are listed with the reason in the todo notes of the CR.
- Security review (C7-71): macros (authorization, IDOR, preset injection, transaction, CSRF), catalog prompt and HTML sanitising, URL rendering, user form take-over; one finding fixed (non-http(s) external access URL could be rendered as a link target), see the CR.
- e2e: full suite against the dev-seed instance: 167 passed, 2 skipped (environment-gated), 0 failed; new specs `macros.spec.ts`, `catalog-ai-prompt.spec.ts`, `statistics-catalog-kpis.spec.ts`, `users-team-leader.spec.ts`; `a11y.spec.ts`, `public-direct.spec.ts`, `assessment-details.spec.ts`, `aria-snapshots.spec.ts`, `process-editor.spec.ts` extended or adapted.

## Known limits
- Macros: no personal macros, no further step types (assign interviewees, campaigns), no scheduling.
- The full restore of an old backup with the removed `summary_prompt` is covered on the selective import path only (the restore code needs MariaDB; H2 cannot run `SHOW CREATE TABLE`).
- MariaDB was not available for the check that no unique index on `org_unit.leader_id` remains; the entity has none and the old migration drops the index by looking it up.
- The AI summary prompt of a catalog can be written by everybody who may edit catalogs; it only replaces the instruction (the data is delimited and the output is sanitised), it is not a confidentiality boundary against catalog editors.
- Rights for a macro are all-or-nothing per macro; there is no per-user macro assignment.
