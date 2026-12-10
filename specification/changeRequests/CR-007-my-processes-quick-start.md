# CR-007: "My processes" – quick start of process instances from the landing page

- Date: 2026-12-07
- Status: Rolled back (2026-12-10) – the implementation was removed from the code base; this document is kept for reference only. CR-006 is unchanged. The release notes file is empty.
- Related: [CR-006](CR-006-process-editor.md) (process editor and engine, the base of this CR; its open todo PE-14 is taken over as QS-25), [release-notes-CR-006.md](release-notes-CR-006.md), [security-processes.md](../../app/src/main/resources/static/docs/security-processes.md), [ui-ux-style-guide.md](../ui-modernization/ui-ux-style-guide.md)

General rules (same as CR-006): follow the GX design system; every new text is externalised in all five bundles (`messages.properties`, `_de`, `_fr`, `_es`, `_cs`; `MessageBundleConsistencyTest` must stay green); authorization is enforced on the server; no new external CDN or script sources; WCAG 2.2 AA, keyboard operable, light and dark theme.

## Summary

Today a process (CR-006) only starts by itself on an event, or manually by an ADMIN/ISM on one existing assessment or task. This CR adds a third way: a process can be **requested by a user**.

1. New trigger type **User requirement** in the process editor. The designer defines on the trigger *who* may request it (roles), *which inputs* the process needs and which of them are preset by the designer or asked from the user at start. The designer can also offer the process as a **quick entry**.
2. New activity **Start assessment**: creates an assessment from the inputs of the request (catalog, org unit, name, participants, compliance check, predecessor). All existing activities (e-mail, task, status change, AI decision, approval) can follow.
3. The landing page gets a card **My processes**. Every user chooses (and orders) the quick entries that are shown to him. One click opens a small start dialog that asks only for what the process did not preset, then starts a run ("instance") of the process.
4. The block with the **Workspace tiles** (quick links) at the bottom of the landing page is removed.
5. Taken over from CR-006 (PE-14): the triggers **assessment created** and **qualified feedback created** really start processes (today they can be selected but never fire).

Example: an ISM designs *"Special check of assessment with catalog ISO 27001"* (type *Security catalog*, catalog ISO 27001 preset, org unit and participants asked at start, then *Start assessment* → *Create task "Kick-off" for the requester* → *Send e-mail to participants*). He offers it as a quick entry for ADMIN, ISM and team leaders. A team leader adds it to *My processes* and starts a special check for his org unit in two clicks.

## Current state and findings

| # | Finding | Consequence for this CR |
|---|---------|-------------------------|
| 1 | Landing page [landing.html](../../app/src/main/resources/templates/landing.html) / [LandingController](../../app/src/main/java/com/govinc/LandingController.java): header with three action buttons, KPI tiles, assessment list + "My tasks" column, and at the very bottom the card "Workspace" (`gxAreasTitle`, tiles from `@navigation.sections()`). The model attributes are guarded by try/catch so the page never fails. | Remove only the Workspace card (and its now unused `landing.areas.*` keys). The navigation model stays (app bar, mega menu, command palette use it). `.gx-tiles` / `.gx-tile` CSS is reused for the new card. No Java or e2e test references the tiles. |
| 2 | `TriggerEvent` = `ASSESSMENT_STATUS_CHANGED`, `GOVERNANCE_TASK_STATUS_CHANGED`, `ASSESSMENT_CREATED`, `QUALIFIED_FEEDBACK_CREATED`, `MANUAL`. `MANUAL` starts on an existing `ASSESSMENT`/`GOVERNANCE_TASK` via `POST /api/process-definitions/{id}/run`, ADMIN/ISM only. | `MANUAL` stays unchanged. `USER_REQUIREMENT` is a new event without a mandatory entity and with typed inputs. |
| 3 | The whole engine assumes a trigger **entity**: `ProcessRun.triggerEntityType/Id`, `ProcessContextLoader.load(run)` fails with "The triggering entity no longer exists" when it is missing, `ProcessContext.assessment` is final. | The run needs the request inputs (stored on the run), the context needs an assessment that can appear *during* the run (Start assessment), and the loader must rebuild this on resume after an approval. |
| 4 | Creating an assessment is implemented inline in `AssessmentController.createAssessment` (`POST /assessment/create`): name generation, org unit, users, org services, predecessor incl. **copying the predecessor's answers**, compliance check, `createdBy`. `/create-campaign` has a second copy of parts of it. Only ADMIN/ISM may create (`canCreateAssessment`). | Extract an `AssessmentCreationService` (behaviour preserved, characterization tests first) and let both the controller and the new action use it. Campaign creation is not touched except where it trivially delegates. |
| 5 | S3 of CR-006: actions run within the permissions of the **process owner** (the user who activated the version), re-checked at execution time (`ProcessPermissionService`). The owner is ADMIN/ISM. | Decision taken (see "Decisions"): keep S3. The requester is gated by the trigger's allowed roles, recorded as "requested by", becomes `createdBy`/assigned user of the created assessment and is `{actor}`. |
| 6 | All `/api/process-*` URLs and pages are ADMIN/ISM only (`canAccessProcesses`, 404 when `app.process.enabled=false`). Run log/approval is ADMIN/ISM. | A new, separate API for requesters (`/api/process-requests`, `/api/my-processes`) open to every authenticated user, server-filtered to what that user may start and see. The manager APIs stay as they are. |
| 7 | Lookups for assessment creation (`/assessment/predecessors`, `/assessment/compliance-checks`, user picker, org unit pickers) are available to creators (ADMIN/ISM) only or are not scoped to the requester. | New requester-scoped lookup endpoints. A requester can only pick what he may see today. |
| 8 | Dialogs use `<dialog>` + `showModal()` (e.g. `process-list.js`, `process-runs.js`); `GX.fetch` adds CSRF; `user-picker.js` is the existing user selection widget. | Reuse for the start dialog and the customize dialog. |
| 9 | Per-user settings: only `User.preferredLanguage` and `mailForNewTasks` exist; there is no generic user-preference store. User deletion (`UserController`) cleans assessments and org units by hand. | New entity `UserProcessShortcut` (user, definition, position). User deletion must remove the user's shortcuts. |
| 10 | The assessment details page has a "Processes" panel that lists runs by `triggerEntityType/Id`. | Runs created by *Start assessment* must show up in the panel of the new assessment (result entity, see D3). |
| 11 | CR-006 PE-14 (optional) was not done: `TriggerEvent.ASSESSMENT_CREATED` and `QUALIFIED_FEEDBACK_CREATED` are selectable in the editor and documented in the user help, but nothing publishes these events (`ProcessTriggerListener` only listens to the two status events), so such processes never start. | Moved here as **QS-25**: the new `AssessmentCreationService` (QS-10) becomes the single place that creates assessments (create form, campaign, *Start assessment*), so the event is published there once. |

## Goal

- A user can start a prepared process in one or two clicks from the landing page, without knowing the process editor, and gets a clear result (link to the created assessment, or status).
- Designers decide per process: who may request it, what is preset, what is asked, whether it is offered as a quick entry.
- Every user decides which quick entries are on his landing page and in what order.
- The landing page is cleaner: no Workspace tiles.
- No privilege escalation: a requester can neither start a process he is not allowed to, nor pick entities he may not see, nor override designer presets. With `app.process.enabled=false` or the kill switch on, nothing is startable and the card is hidden.

## Concepts and model

### Trigger `USER_REQUIREMENT`

Added to `TriggerEvent` and to the trigger node of the graph (versioned with the graph, so changing roles or inputs needs a new version and an activation, like any other change).

| Trigger field | Notes |
|---------------|-------|
| `event` | `USER_REQUIREMENT` |
| `allowedRoles` | non-empty subset of `Role` (`ADMIN`, `INFORMATION_SECURITY_MANAGER`, `ORGANISATION_TEAM_LEADER`, `ASSESSMENT_DELEGATE`, `ASSESSOR`). Default for a new trigger: ADMIN + ISM. Server-side gate for start and for visibility. |
| `quickEntry` | boolean, default `true`. Only quick entries can be added to *My processes*. (A process without quick entry cannot be started by users at all in this CR; see out of scope.) |
| `icon` | one of a fixed whitelist of existing GX sprite icons, default `play`. |
| `confirm` | boolean, default `true`. If the process asks nothing, the start still shows a confirm dialog (protects from accidental one-click starts). Ignored when at least one input is asked. |
| `inputs` | list of input definitions, see below. |

Label and subtitle of the entry are the **process name** and **description** (no second title, no duplicate maintenance). Texts of processes are user content and are not translated (same as in CR-006).

### Inputs (decision: fixed typed set)

Every input has a `key` from a fixed enum, a `mode` and, for `PRESET`, a value. Modes: **NOT_USED**, **PRESET** (designer fixes it, the requester cannot change it), **ASK** (asked in the start dialog; `required` flag).

| Key | Type | Used by | Lookup scope for the requester (see S2) |
|-----|------|---------|------------------------------------------|
| `CATALOG` | one security catalog | Start assessment (required there) | catalogs assigned to the process (type `SECURITY_CATALOG`) or all (type `GENERAL`) |
| `ORG_UNIT` | one org unit | Start assessment | ADMIN/ISM all; team leader own units and children; other roles none |
| `ORG_SERVICES` | 0..n org services | Start assessment | as `ORG_UNIT` |
| `USERS` | 0..n users (assessment participants) | Start assessment | ADMIN/ISM all; other roles cannot be asked – preset only (decision 10, user lists contain e-mail addresses) |
| `NAME` | text, 1..255 | Start assessment (name), `{input.name}` | free text |
| `COMPLIANCE_CHECK` | one compliance check of the chosen catalog | Start assessment | checks of the chosen catalog |
| `PREDECESSOR` | one assessment (answers are copied, as in the create form) | Start assessment | assessments the requester may access, same catalog (and org unit if given) |
| `ASSESSMENT` | one **existing** assessment | context for all following steps (process "on an existing assessment") | assessments the requester may access, within the process's catalog scope |
| `TEXT` | free text, 0..1000, plain | `{input.text}`, AI context | free text |

Rules:
- `ASSESSMENT` and *Start assessment* exclude each other in one graph (a run has one assessment).
- The exact lookup scope is **confirmed against `AuthorizationService` in QS-30** (the table is the proposal; the stricter rule wins when in doubt).
- Preset values are validated at design time (exist, belong to the assigned catalogs). A deleted preset entity invalidates the definition (editor marks it, activation blocked, same as CR-006 S7).
- Input values are **data**, never templates: `{input.name}`/`{input.text}` are inserted escaped and are not re-expanded, even if they contain `{...}`.

### Activity `START_ASSESSMENT`

New `ActionType` + `StartAssessmentAction` (`ActionHandler`). No own parameters except the execution mode: all values come from the run's inputs (preset or asked). Behaviour:

- Creates **one** assessment through the new `AssessmentCreationService` (the same code as the create form): catalog (required), org unit, name (`NAME`, else generated like today), org services, users, compliance check, predecessor incl. answer copy, creation date, `guideVisibleInDirect` = false.
- `createdBy` = the **requester**; the requester is added to the assigned users if not included, so that every allowed role can open what he created.
- Afterwards the assessment is part of the run context: `{assessment.name}`, `{assessment.link}`, condition fields on the assessment, the context paths `trigger.assessment.*` (e.g. *Send e-mail* to `trigger.assessment.users`), *Change assessment status* and *Create task* linked to the assessment all work in the following steps. The existing path names are kept; for a request, `trigger.assessment` means the assessment of the run (created or chosen with input `ASSESSMENT`).
- The created assessment is recorded as the run's **result entity** (D3), logged in the step output ("Created assessment #123 'X'") and shown in the result link.
- Execution mode: selectable like for every action; new Start assessment nodes are pre-set to `AUTOMATIC` (D5, confirmed), no editor warning. Permission recheck: the owner must be allowed to create assessments (S3).
- Dry run (S8): describes "Would create assessment 'X' (catalog …, org unit …)" and continues with a transient, never persisted assessment so that the following steps can be simulated.

Existing activities must also work **without** an assessment (a requirement like "please review policy X" with `TEXT` → *Create task* for the ISM): QS-33 checks every handler and renderer for a missing assessment and adds tests.

### Landing page card "My processes"

```
┌ My processes ─────────────────────────────  [⚙ Customize] ┐
│ [▶ Special check ISO 27001]  [▶ Request policy review]    │
│   Catalog ISO 27001            Creates a task for the ISM  │
│ ── Recent requests ───────────────────────────────────────  │
│  Special check ISO 27001 · Succeeded · Assessment "SC-…" → │
└────────────────────────────────────────────────────────────┘
```

- Position: full-width card between the KPI tiles and the assessments/tasks grid. Tiles reuse `.gx-tile` (as `<button>` elements, accessible name "Start: {name}", description as hint, icon from the trigger).
- Card is **hidden** when the user has no available entries at all (clean page for roles without any), when the feature is off or the kill switch is on.
- Empty selection but entries available: a short empty state with a "Choose my processes" button.
- **Customize** opens a dialog: list of all entries available to the user (checkbox "show on my start page", name, description, catalog badge), ordering by "Move up / Move down" buttons (keyboard and screen reader operable; drag & drop is optional). Saved per user, max 12 (`app.process.max-shortcuts-per-user`).
- **Recent requests** (last 5 of the user, own runs only): process name, status badge, time, link to the result when present. No step details, no internal error text (a generic message; details are in the manager run log).
- Server-rendered tiles (no flicker); the dialogs and the start use the JSON API.

### Start dialog

`<dialog>` with the process name and description as title/subtitle. Shows the **preset** inputs as a read-only summary ("Catalog: ISO 27001") for transparency, and the **asked** inputs as fields (typed pickers: catalog select, org unit select/tree, org service multi-select, user picker, name field, compliance check select that depends on the catalog, predecessor select that depends on catalog and org unit, existing-assessment search, text area). Required fields are validated client- and server-side, messages are linked with `aria-describedby`. A random `requestId` (UUID) is sent with the start; double click or retry returns the same run (S5).

After the start: the dialog closes, a status toast "Started" appears; when the run finishes (polling `GET /api/process-requests/{runId}`, max. 60 s) a second toast shows the result with a link ("Assessment 'X' created → open"). A run that waits for approval shows "Waiting for approval by …". Failures show a generic message, never raw exceptions.

### Editor changes (CR-006 editor)

- Trigger properties: event select gets "User requirement"; then roles (checkbox group), quick entry, icon, confirm, and an **Inputs table** with one row per key: mode (Not used / Preset / Ask at start), preset picker (reuse the entity pickers of the editor), required checkbox for ask. Same in the **outline view** (D3 of CR-006: everything possible with the mouse is possible with the keyboard).
- Validation messages for the new rules (below), shown inline as for other nodes.
- *Start assessment* in the action palette/outline; placeholder picker gets `{input.name}`, `{input.text}`.
- Dry run dialog for USER_REQUIREMENT: shows the same form as the start dialog (shared component), so the designer simulates with real input values; nothing is created or sent.

## API (new, requester side)

All under authentication; every mutating call needs CSRF; 404 while `app.process.enabled=false`; 409 `process.error.stopped` while the kill switch is on.

| Endpoint | Purpose |
|----------|---------|
| `GET /api/my-processes` | the user's shortcuts (ordered) that are currently available (ACTIVE definition, active version has a USER_REQUIREMENT trigger with `quickEntry`, user's role in `allowedRoles`) |
| `GET /api/my-processes/available` | all entries the user may add (for the Customize dialog), with `selected` flag |
| `PUT /api/my-processes` | body: ordered list of definition ids; replaces the selection; max `app.process.max-shortcuts-per-user`; ignores ids that are not available to the user |
| `GET /api/process-requests/{definitionId}/form` | the start form: name, description, preset summary (labels only), asked inputs with `required`, `confirm` flag |
| `GET /api/process-requests/{definitionId}/lookups/{inputKey}?q=&catalogId=&orgUnitId=` | requester-scoped option lists with paging and search |
| `POST /api/process-requests/{definitionId}` | body: `{ requestId, inputs: {KEY: value} }` → 202 `{ runId }` |
| `GET /api/process-requests/{runId}` | status of **own** run: `status`, `message`, `resultLinks` (only entities the requester may access); other users' runs → 404 |
| `GET /api/process-requests/mine?size=5` | own recent requests |

The manager APIs (`/api/process-definitions/**`, `/api/process-runs/**`) are unchanged except: the dry run accepts `inputs` for USER_REQUIREMENT definitions, `GET /api/process-lookups/meta` additionally returns roles, input keys (with kind and lookup capability) and the icon whitelist, and `POST /api/process-definitions/{id}/run` keeps refusing everything but `MANUAL`.

## Safety requirements

| # | Requirement |
|---|-------------|
| Q1 | The start endpoint checks, in this order, on the server: feature on and not killed (S1); definition `ACTIVE` with an active version whose trigger is `USER_REQUIREMENT` and `quickEntry`; requester's role in `allowedRoles` (from the **active version's graph**, never from the client); input validation (Q2); rate limit (Q5); idempotency (Q4). Anything else is 403/404/409 with a message key. |
| Q2 | Input validation: unknown keys and keys not in mode `ASK` are rejected (a requester can never overwrite a preset); types, lengths and required flags checked; every referenced entity must exist, be within the process's catalog scope (type `SECURITY_CATALOG`: the catalog must be an assigned one) **and be visible to the requester** (lookup scope table). A violation is a 403/422, not a silent fallback. No IDOR via ids in the request. |
| Q3 | S3 stays: actions run within the owner's permissions, re-checked at execution. In addition, for `USER_REQUIREMENT` runs the requester's role is re-checked against `allowedRoles` of the run's version when the run starts executing. The requester is recorded (`triggerActorId`) and shown as "requested by" in the run log. |
| Q4 | Idempotency (S5): `eventId` = the client's `requestId` (must be a UUID, otherwise 400); unique (version, event id) already exists. A repeated request with the same id by the same user returns the existing run; by another user → 409. |
| Q5 | Rate limits: `app.process.max-requests-per-user-hour` (default 20) per (process, requester) in addition to the existing per-entity limit; exceeded → 409 with `process.error.rateLimit` (same as CR-006). Max inputs size 20 KB. |
| Q6 | Loop protection (S4), chain depth, run timeout, restart recovery (S11), retention (S6) apply unchanged. Inputs are stored on the run (`inputsJson`, ids and short text only, no credentials) and deleted with the run. |
| Q7 | The requester sees only his own runs and only what he may access; generic failure texts; no step output, rationale or AI text from the run log (those stay ADMIN/ISM). Result links are only returned for entities the requester may access. |
| Q8 | User text inputs are never executed or expanded as templates, are HTML-escaped on output (mail, task, UI) and go to an AI node only as marked data (existing delimiter rules of CR-006). |
| Q9 | Shortcuts: only for definitions the user may currently start (checked on save and on read); removing a role from `allowedRoles`, deactivating or deleting the process hides the entry without error; user deletion deletes his shortcuts. |
| Q10 | With feature off/kill switch: card hidden, `GET` APIs 404/empty, start refused. With no active USER_REQUIREMENT process the landing page only differs by the removed Workspace tiles. |

## Validation rules (extend S7, error keys `process.validation.*`)

1. USER_REQUIREMENT trigger: at least one allowed role; every role known; input keys unique and known; modes valid; preset values present, existing and in catalog scope; icon in the whitelist.
2. `START_ASSESSMENT` needs `CATALOG` (preset or ask-required; for type `SECURITY_CATALOG` with exactly one assigned catalog it is set implicitly), at most one Start assessment node, not combined with input `ASSESSMENT`, only in graphs whose trigger is `USER_REQUIREMENT`.
3. Steps that read the assessment (`CHANGE_ASSESSMENT_STATUS`, `{assessment.*}` placeholders, `trigger.assessment.*` context paths, assessment conditions) are only allowed where an assessment exists on **every** path to them (after Start assessment, or with input `ASSESSMENT` preset/ask-required).
4. Every `ASK` input must be answerable by **every** allowed role (lookup scope table); otherwise error "role X cannot choose Y – preset it or remove the role".
5. `{input.*}` placeholders only for inputs that are in use.

## Design decisions

- **D1 One trigger, typed inputs.** `USER_REQUIREMENT` instead of a new process type; type `GENERAL`/`SECURITY_CATALOG` keeps its meaning (the catalog rule restricts the catalog input).
- **D2 Request is not an entity event.** The run carries `inputsJson`; the context is built from inputs (`ProcessContext.inputs()`, `ProcessContext.withAssessment(...)` for the created or chosen assessment). The loader rebuilds the context on resume from inputs and the result entity.
- **D3 Result entity.** New nullable columns `ProcessRun.resultEntityType/Id` (set by Start assessment) instead of re-pointing the trigger entity; the assessment "Processes" panel and the result link query "trigger or result".
- **D4 Shortcuts reference the definition, not the version.** A request always runs the active version; a new draft does not change running entries.
- **D5 Execution mode.** D6 of CR-006 remains (per activity), but a new *Start assessment* node defaults to `AUTOMATIC`: the request itself is the explicit human intent, an approval for every quick start would defeat the purpose. Other nodes keep `APPROVAL_REQUIRED` as default and their warnings.
- **D6 Identity: owner-requester.** See Q3.
- **D7 Services.** `AssessmentCreationService` (shared with the create form), `ProcessRequestService` (validation, run creation, idempotency, rate limit), `ProcessRequestLookupService` (requester-scoped lookups), `ProcessShortcutService`, controllers `ProcessRequestController`, `MyProcessesController` in `com.govinc.process.web`; entity `UserProcessShortcut` in `com.govinc.process.request`. Package layout stays under `com.govinc.process` (D5 of CR-006).
- **D8 Shared UI component.** `process-request-form.js` renders the typed form (used by the landing start dialog and the editor's dry run); `my-processes.js` for the landing card.

## Decisions (product owner, 2026-12-07)

1. A "quick process entry" is the **User requirement trigger** of a process; its input specification defines what the start dialog asks (and what is preset).
2. The process designer (who edits the trigger) defines the potential quick entries; each user selects which of them appear on his own landing page.
3. The **trigger defines the allowed roles** dynamically (not a fixed ADMIN/ISM circle).
4. Only the Workspace tiles are removed from the landing page; the header buttons and everything else stay.
5. The feature is always on together with the processes feature (`app.process.enabled`, kill switch); no own switch.
6. Actions run within the **owner's** permissions; the requester is recorded, becomes creator/participant and is `{actor}` (owner-requester).
7. After a start the user gets a toast with a link to the result and a small "recent requests" list with his own runs.
8. Inputs are a fixed, typed set (catalog, org unit, org services, users, name, compliance check, predecessor, existing assessment, text), each preset / asked / not used.

Confirmed assumptions (product owner, 2026-12-07):

9. **One assessment per request** (one org unit) – for now; campaigns for many org units stay on the campaign page, a "for each org unit" loop is a later CR.
10. Input `USERS` can only be **asked from ADMIN/ISM**; for other roles users must be preset (privacy of e-mail addresses).
11. The start dialog also appears when nothing is asked (confirm flag, default on).
12. A new *Start assessment* step defaults to **automatic** execution (D5).
13. At most **12** quick entries per user.

Default without separate confirmation: label of an entry = process name, subtitle = process description (no separate title).

## Acceptance criteria

- The Workspace card is gone from the landing page in all five languages and both themes; the app bar menu, mega menu and command palette are unchanged; all existing tests pass (landing tests updated only where they asserted the removed card, documented in the todo).
- With `app.process.enabled=true` and **no** USER_REQUIREMENT process, the landing page shows no "My processes" card and behaves as before except the removed tiles; with the feature off nothing of this CR is visible or reachable (API 404).
- An ISM can define the example process in the editor (mouse or keyboard only), validate (including the new rules), simulate with real inputs and activate it.
- A team leader (allowed role) sees the entry under *Customize*, adds it, sees the tile on the landing page, starts it, is asked only for the inputs set to "ask", and gets a link to the created assessment. The assessment has the preset catalog, the chosen org unit, the requester as creator and participant, and (if configured) the predecessor's answers are copied exactly like in the create form.
- A role that is **not** in `allowedRoles` does not see the entry and gets 403 on a direct start; a preset cannot be overridden by a crafted request; an org unit/user/assessment the requester may not see is refused (tests per role and per input key).
- A double click or repeated request with the same `requestId` creates one run and one assessment.
- A failing step (mail, AI, missing permission of the owner) never blocks the start; the requester sees a generic failure/"waiting for approval" status, the ISM sees details in the run log.
- Deactivating the process, removing the role, killing the feature or deleting the user leaves no error on the landing page; the user's shortcuts are deleted with the user.
- A run created by Start assessment appears in the "Processes" panel of the new assessment and in the run log with "requested by".
- Existing processes (status triggers, MANUAL) behave exactly as before (CR-006 tests unchanged and green); `MANUAL` run endpoint still refuses USER_REQUIREMENT processes.
- (QS-25) A process with trigger *assessment created* starts once for an assessment created by the create form, once per assessment of a campaign and once for an assessment created by *Start assessment* of another process; a process with trigger *qualified feedback created* starts when a new rating is stored, not when it is changed or removed.
- New texts exist in all five languages; a11y suite has no new violations on `/`, in the start dialog, in the customize dialog and in the editor trigger panel.

## Effort and order

Medium to large. Order: phase 0 → 1 first (landing cleanup is independent and can ship alone; the assessment creation refactoring needs its characterization tests first). Phases 2–3 (engine) before 4 (API); phase 5 (editor) and 6 (landing UI) can run in parallel after 4.

## Out of scope

Default shortcuts per role or for new users; admin-pushed shortcuts; starting a process from other places than the landing page (menu, command palette, entity pages – the `MANUAL` "Run process…" panel stays as is); for-each over several org units; new input types beyond the list; file upload inputs; scheduling/timers; notifications to the requester about finished runs by e-mail; per-language process names; changing the existing hard-coded behaviour of the create form or campaign page.

---

## Work plan (todos for agents)

Rules for agents (same as CR-006):
- Pick the first open todo whose dependencies are all `[x]`. Mark it `[~]` (agent/session name), then `[x]` when its "Done when" is met. Do not start a todo whose dependencies are open.
- **Phase 0 must be completed before any existing production class listed there is modified.**
- Each todo: run `gradlew test` (or the named test classes) and, for UI todos, the relevant e2e specs. Never weaken or delete an existing test to make a change pass; if an existing test must change, document why in the todo.
- Keep commits small, one todo per commit, reference `CR-007/QS-xx`.

Legend: `[ ]` open, `[~]` in progress, `[x]` done, `[!]` blocked (add reason).

### Phase 0 – Baseline, landing cleanup, safety net

- [x] **QS-01 Baseline record.** Run the full Java and e2e suites on the unchanged code and record the numbers in "Baseline" (CR-006 ended with 773 Java tests; e2e 143 passed, 2 skipped with the feature on). Deps: –
- [x] **QS-02 Remove the Workspace tiles.** Delete the section `gxAreasTitle` from `landing.html`; remove keys `landing.areas.title/subtitle` from all five bundles (check first that nothing else uses them); keep `.gx-tiles/.gx-tile` CSS; update `ui-technology-architecture.md` (line "…landing 'Workspace' tiles") and the UI work plan entry F-09 ("areas"). Run `UiShellI18nTest`, `MessageBundleConsistencyTest`, `aria-snapshots.spec.ts` (landing heading outline), `a11y.spec.ts`, `navigation-search.spec.ts`. Done when: tests green, landing visually checked light/dark and mobile width. Deps: QS-01
- [x] **QS-03 Characterization tests: assessment creation.** New `AssessmentCreationCharacterizationTest` for `POST /assessment/create` (name given/generated with and without org unit, org unit, users, org services, compliance check, predecessor incl. copied answers with override/not-applicable flags, unknown ids ignored, `createdBy`, permission denied for non-ADMIN/ISM, redirect target) and for `POST /assessment/create-campaign` (one assessment per org unit, name with and without prefix, catalog/org services/users copied to each, unknown org unit skipped, missing catalog or org units → redirect without creation, permission denied). Done when: tests pass against the unchanged code. Deps: QS-01
- [x] **QS-04 Characterization tests: landing controller.** Model attributes of `/` (KPIs, lists, tasks, error fallback) so that adding attributes cannot change them. Deps: QS-01

### Phase 1 – Refactoring (behaviour unchanged)

- [x] **QS-10 `AssessmentCreationService`.** Move the body of `createAssessment` and the per-org-unit creation of `createCampaign` into a transactional service with a command object (catalog, name, org unit, users, org services, predecessor, compliance check, guide flag, creator); the campaign calls it once per org unit, keeping its own name pattern. After this, no other code calls `new Assessment()` for creation (QS-25 relies on it). Controllers keep URLs, authorization, redirects. Done when: QS-03 green without modification. Deps: QS-03
- [x] **QS-11 Release gate phase 0–1.** Full Java + e2e equal baseline plus QS-03/04. Deps: QS-02, QS-04, QS-10

### Phase 2 – Trigger, inputs, graph validation

- [x] **QS-20 Enums and graph model.** `TriggerEvent.USER_REQUIREMENT`, `ActionType.START_ASSESSMENT`, `RequestInputKey`, `InputMode`; trigger node fields (`allowedRoles`, `quickEntry`, `icon`, `confirm`, `inputs`) with strict parsing and size limits in `ProcessGraphCodec`; icon whitelist. Existing graphs parse unchanged (backward compatibility test with CR-006 graph fixtures). Deps: QS-11
- [x] **QS-21 Validator rules 1–5.** Implement the validation rules above in `ProcessGraphValidator` with `process.validation.*` keys; availability-of-assessment analysis ("on every path"); unit test per rule incl. SECURITY_CATALOG catalog scope and the role-vs-lookup rule (rule 4 uses the lookup matrix from QS-30, so the matrix lives in one class `RequestInputPolicy` created here and extended in QS-30). Deps: QS-20
- [x] **QS-22 Run model.** `ProcessRun.inputsJson` (nullable text), `resultEntityType/Id`; `ProcessRunRepository` queries "by trigger or result entity" for the assessment panel and the requester's own runs (`triggerActorId`, `triggerEvent=USER_REQUIREMENT`); retention job covers the new columns; backup/restore test extended. Deps: QS-20
- [x] **QS-23 Context and loader.** `ProcessContext`: `inputs()`, `withAssessment()` (mutable assessment), `requester`; `ProcessContextLoader.load(run)` builds the context from `inputsJson`/result entity for USER_REQUIREMENT runs (no "trigger entity missing" failure); `TemplateRenderer` + `TemplateSyntax` get `{input.name}`, `{input.text}` (escaped, no re-expansion); the existing context paths keep their names: `trigger.assessment.*` resolve to the run's assessment (created or chosen) and `trigger.actor` to the requester. Tests incl. injection strings in inputs. Deps: QS-22
- [x] **QS-24 Trigger matching exclusion.** USER_REQUIREMENT definitions are never matched by event listeners; `createManualRun`/`/run` keep refusing them. Tests. Deps: QS-20
- [x] **QS-25 Events "assessment created" and "qualified feedback created" (moved from CR-006 PE-14).**
  (a) `AssessmentCreatedEvent(assessmentId, actorId, origin UI|CAMPAIGN|PROCESS, processRunId, eventId)` published by `AssessmentCreationService` inside the transaction, **once per created assessment** (a campaign publishes one per org unit); *Start assessment* passes its run id, so the existing loop protection (S4: own run, chain depth 3) applies. This requires the campaign creation to go through the service as well (QS-10).
  (b) `QualifiedFeedbackCreatedEvent(assessmentId, controlId, rating, actorId, eventId)` published by `QualifiedFeedbackService.save` only when a **new** rating is stored (not on change or removal); characterization tests for `save` (new / change / remove, and the calling endpoints) first, written against the unchanged code.
  (c) `ProcessTriggerListener` handles both after commit (entity `ASSESSMENT`); catalog rule and rate limit as for status events; no from/to filter (the validator already refuses one).
  Tests: exactly one event per creation, none on rollback/permission denied; a `GENERAL` and a `SECURITY_CATALOG` process start / do not start as expected; a process with *assessment created* that is started by a *Start assessment* run of the same process is skipped. Update the user help (`security-processes.md`) and state in `release-notes-CR-007.md` that the known limit of CR-006 is resolved. Deps: QS-10, QS-22

### Phase 3 – Action and permissions

- [x] **QS-30 `RequestInputPolicy` / lookup matrix.** Single class that answers "may role R choose input key K, and which entities of that type may user U see" by delegating to `AuthorizationService`/org-unit leadership rules; the lookup scope table of this CR is confirmed or tightened here (document the result in the table). Unit tests per role × key. Deps: QS-21
- [x] **QS-31 `StartAssessmentAction`.** Handler using `AssessmentCreationService`; creator = requester, requester added to users; sets `context.withAssessment` and the run's result entity; owner permission check (new `ProcessPermissionService.mayCreateAssessment`); `describe()` for the dry run with a transient assessment; default mode AUTOMATIC in the editor meta. Tests: success, copy of predecessor answers, missing catalog, owner lost the role (fails visibly), AUTOMATIC and APPROVAL_REQUIRED, resume after approval keeps the created assessment. Deps: QS-23, QS-30
- [x] **QS-32 Dry run for requests.** `ProcessSimulator`/`ProcessDefinitionController.dryRun` accept `inputs`; validation like a real start but no run, no side effects; report for Start assessment and the following steps; AI call optional as today. Deps: QS-31
- [x] **QS-33 Handlers without assessment.** Review every `ActionHandler`, `TemplateRenderer`, `ReferenceResolver` and `AiPromptBuilder` for a missing assessment (clear step failure instead of NPE; `CREATE_TASK`/`SEND_EMAIL` work with `TEXT`/actor only). Tests. Deps: QS-23
- [x] **QS-34 AI context part `request`.** Optional AI context part with `input.name` / `input.text` as marked data (existing delimiter handling); test with prompt-injection text. Deps: QS-23

### Phase 4 – Requester APIs and shortcuts

- [x] **QS-40 `UserProcessShortcut` + `ProcessShortcutService`.** Entity (user, definition, position, createdAt; unique (user, definition)), repository, service (available entries per user, replace selection, max count, order), cascade on definition delete, deletion on user delete (`UserController`), backup/restore check. Tests. Deps: QS-20
- [x] **QS-41 `ProcessRequestService` + `ProcessRequestController`.** `form`, `lookups`, `start`, `status`, `mine` per the API table; Q1–Q8 enforced; ids and role from the active version only; own-run filtering; generic messages; rate limits `app.process.max-requests-per-user-hour`; security config for the new URL space (authenticated, CSRF); 404 when the feature is off. Tests: per role (all five) × allowed/not allowed, crafted preset override, foreign org unit/user/assessment, double submit, other user's run id (404), kill switch, deactivated process, feature off. Deps: QS-31, QS-40
- [x] **QS-42 `MyProcessesController`.** `GET /api/my-processes`, `/available`, `PUT /api/my-processes`. Tests incl. role removed after selection. Deps: QS-40
- [x] **QS-43 Lookup meta for the editor.** `ProcessLookupController.meta` returns roles, input keys (kind, lookup capability), icon whitelist; unit/API test. Deps: QS-20

### Phase 5 – Editor UI (CR-006 editor)

- [x] **QS-50 Trigger panel.** Event "User requirement", roles, quick entry, icon, confirm, inputs table with mode/preset/required (reuse entity pickers); same in the outline view; i18n via `processUi.*` keys. Deps: QS-43
- [x] **QS-51 Start assessment node.** Palette/outline entry, default mode AUTOMATIC, no warning, node summary text, placeholder picker with `input.*`. Deps: QS-50
- [x] **QS-52 Dry run with inputs.** Dry-run dialog uses the shared form component (QS-61) for USER_REQUIREMENT. Deps: QS-32, QS-61
- [x] **QS-53 Validation display.** New validation keys in the editor markers and the validate dialog. Deps: QS-50

### Phase 6 – Landing page UI

- [x] **QS-60 Card "My processes".** Server-rendered tiles in `landing.html` (new `LandingController` attributes `quickProcesses`, `recentRequests`, guarded by try/catch like the others), empty state, hidden when nothing is available/feature off; styles in `gx.css` or `process.css` (GX tokens, light/dark, mobile). Deps: QS-42, QS-02
- [x] **QS-61 `process-request-form.js`.** Typed form renderer with the pickers (catalog, org unit, org services, user picker reuse, name, compliance check dependent on catalog, predecessor dependent on catalog/org unit, assessment search, text), client validation, `aria-describedby` errors, focus management. Deps: QS-41
- [x] **QS-62 Start flow.** Tile click → form (or confirm) in `<dialog>`, POST with `requestId`, toasts, polling of the status, result link, waiting-for-approval and failure texts; "Recent requests" refresh. Deps: QS-60, QS-61
- [x] **QS-63 Customize dialog.** Available entries with checkboxes, move up/down, save via `PUT /api/my-processes`, live update of the card without reload, keyboard and screen reader operation. Deps: QS-60
- [x] **QS-64 Assessment details panel.** "Processes" panel (`assessment-processes.js`) shows runs where the assessment is the result entity and "requested by". Deps: QS-22

### Phase 7 – i18n, tests, documentation, release

- [x] **QS-70 i18n.** All keys (`landing.myProcesses.*`, `processUi.request.*`, `js.*`, `process.validation.*`, `process.input.*`, `process.trigger.USER_REQUIREMENT`, `process.action.START_ASSESSMENT`, error keys) in five bundles; Czech/Spanish machine translated and marked as such in the release notes (as CR-005/006); `MessageBundleConsistencyTest` and the i18n e2e checks green. Deps: QS-50…QS-64
- [x] **QS-71 e2e.** New spec `my-processes.spec.ts`: ISM designs and activates the example process (keyboard), team leader adds it in Customize, starts it, result link opens the assessment; role without permission sees nothing; double click creates one assessment; feature off hides the card; extend `a11y.spec.ts` (landing with card, start dialog, customize dialog) and `aria-snapshots.spec.ts` (landing outline). Deps: QS-70
- [x] **QS-72 Security review.** Review of the requester API (authorization per role, IDOR on every input id and run id, preset override, lookups leaking users/org units, injection via input text into mail/task/AI prompt, rate limits, CSRF) and of the new UI (DOM XSS). Fix findings. Deps: QS-41, QS-62, QS-63
- [x] **QS-73 Documentation.** Update [overview.md](../overview.md), user help `static/docs/security-processes.md` (designing a user requirement, start dialog, My processes), `application.properties` comments (`app.process.max-shortcuts-per-user`, `app.process.max-requests-per-user-hour`), UI work plan, style guide (card pattern), `release-notes-CR-007.md`. Deps: QS-71
- [x] **QS-74 Final regression gate.** Full Java + e2e ≥ baseline + new tests, feature on and off; CR-006 tests unchanged and green. Deps: QS-25, QS-70…QS-73

## Baseline

Recorded 2026-12-07 on the unchanged code (QS-01): Java 773 tests passed, 0 failed. (e2e of CR-006: 143 passed, 2 skipped with the feature on; with the feature off the 9 process tests are skipped.)

Result at the end of CR-007 (QS-74): Java 824 tests passed (773 baseline + 13 characterization tests QS-03/04 + 38 new tests: `RequestGraphValidatorTest` 11, `ProcessRequestApiTest` 21, `ProcessCreatedEventsTest` 5, one more in `ProcessApiDisabledTest`). One existing test was extended and documented: `ProcessApiTest` (the editor meta now lists the action `START_ASSESSMENT`). New e2e: `my-processes.spec.ts` (5 tests) and the group "11 - security processes: user requirement (CR-007)" in `process-editor.spec.ts` (5 tests).

## New settings

| Property | Default | Meaning |
|----------|---------|---------|
| `app.process.max-shortcuts-per-user` | 12 | maximum quick entries per user |
| `app.process.max-requests-per-user-hour` | 20 | requests per user and process and hour |

No new feature switch; `app.process.enabled` and the kill switch of CR-006 apply.
