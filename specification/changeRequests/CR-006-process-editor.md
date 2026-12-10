# CR-006: Process editor – security process definitions

- Date: 2026-12-05
- Status: Done (2026-12-05) – all required todos are done. The optional PE-14 (events "assessment created" and "qualified feedback created") was not implemented and is moved to [CR-007](CR-007-my-processes-quick-start.md) as QS-25. Release notes: [release-notes-CR-006.md](release-notes-CR-006.md)
- Related: [CR-002](CR-002-ai-document-import.md) (AI job/safety patterns), [qualified-feedback.md](../assessment/qualified-feedback.md), [external-review-notification.md](../assessment/external-review-notification.md)

General rules: follow the GX design system ([ui-ux-style-guide.md](../ui-modernization/ui-ux-style-guide.md)); every new text is externalised in all five bundles (`messages.properties`, `_de`, `_fr`, `_es`, `_cs`; `MessageBundleConsistencyTest` must stay green); authorization is enforced on the server; no new external CDN or script sources.

## Summary

Administrators and information security managers can define **security processes** in the Security Framework area with a graphical **process editor**. A process reacts to an event (for example "assessment switched to status *Review*"), optionally checks conditions, and runs activities: send an e-mail, create a governance task, change a status, or ask the AI to decide which of these to do. Activities can refer to any entity of the security framework, the organisation and the assessments.

Two process types are available at the start:

1. **General** – applies to all matching events.
2. **Security catalog** – is assigned to one or more security catalogs and applies only to events of entities that belong to these catalogs (assessments of the catalog, its controls, domains, …).

Example: *"When an assessment of catalog ISO 27001 is switched to Review, let the AI read the answers and comments and propose follow-ups: create a 'Rework' task for weak domains, or switch the assessment back to Open and send the interviewees an information e-mail."*

## Current state and findings

| # | Finding | Consequence for this CR |
|---|---------|-------------------------|
| 1 | Assessment status (`AssessmentStatus`: OPEN, REVIEW, COMPLETED, CLOSED) is changed in **five places** without a common service: `AssessmentController.doFinalizeAssessment`, `.changeAssessmentStatus`, `.moveToReview` (via `/ready-for-review`), `.reopenAssessment`, and `AssessmentDirectController.finalizeAssessmentDirect`. | There is no single point where a "status changed" event can be raised. A central transition service is needed first (refactoring of existing functionality → protected by characterization tests first, see phase 0). |
| 2 | Side effects are hard-coded: moving to REVIEW calls `GovernanceTaskService.createAssessmentReviewTask` (in two places, duplicated). `reopenAssessment` does not clear `closedBy` while `changeAssessmentStatus` does. | Existing behaviour must be preserved 1:1 (including such inconsistencies, unless explicitly fixed and documented). The built-in review task stays; processes come **in addition**. |
| 3 | `GovernanceTask` already links to user, control, catalog, domain, assessment and project; `GovernanceTaskService.saveNewTask` publishes `NewTaskNotification`, sent by `NewTaskNotificationListener` after commit. | "Create task" action reuses `GovernanceTaskService`; the after-commit event pattern is the model for the process engine. |
| 4 | `EmailService.sendEmail` enforces the allowed recipient domain; `MailMessages` resolves the recipient's language. | "Send e-mail" action reuses both; no own SMTP code. |
| 5 | `OpenAIUtil.askAIOrThrow` + `ImportJobService` (CR-002) give provider abstraction, timeouts, background jobs and no prompt logging. | AI activity reuses this; output must be structured JSON validated against a whitelist. |
| 6 | Schema is managed by Hibernate `ddl-auto=update`; backup/restore in `DatabaseMigrationService` recreates missing tables. | New tables appear automatically; backup/restore must be verified for the new tables. |
| 7 | Navigation is defined in `NavigationService.CATALOG`; section `framework` is gated by `canAccessSecurityFramework()` (ADMIN, ISM). | New entry "Security processes" in group `framework.processes`. |
| 8 | Front end: vanilla JS + GX CSS, no diagram library (only jQuery, chart.js, quill as WebJars). | Editor is built with SVG + vanilla JS (see decision D2). |

## Goal

- A process can be designed, validated, simulated (dry run), activated, deactivated and versioned without code changes.
- Running processes **never** break or slow down the user action that triggered them, never escalate privileges and are fully auditable.
- With no active process (and with the feature switch off, which is the default) the application behaves exactly as today.

## Concepts and model

### Process definition

| Field | Notes |
|-------|-------|
| `id`, `name`, `description` | name unique per type |
| `type` | `GENERAL`, `SECURITY_CATALOG` (enum, extensible) |
| `catalogs` | n:m to `SecurityCatalog`; required for `SECURITY_CATALOG`, empty for `GENERAL` |
| `state` | `DRAFT`, `ACTIVE`, `INACTIVE` |
| `version` | published versions are immutable (`ProcessDefinitionVersion` with the graph JSON); editing an active process creates a new draft version; runs reference the version they used |
| `graph` | JSON (schema version field), see below |
| execution mode | set **per activity** by the designer (decision D6): `APPROVAL_REQUIRED` or `AUTOMATIC` |
| audit | createdBy/At, modifiedBy/At, activatedBy/At |

### Graph (nodes and edges)

| Node kind | Purpose | First release |
|-----------|---------|---------------|
| **Trigger** | exactly one per process; event type + filter (e.g. `ASSESSMENT_STATUS_CHANGED`, from=any, to=`REVIEW`) | yes |
| **Condition** | boolean expression on the context (e.g. `assessment.orgUnit = X`, `answeredRatio < 0.8`); two outgoing edges (true/false) | yes (simple field/operator/value rules, no scripting) |
| **Action** | one activity, see below | yes |
| **AI decision** | AI chooses which outgoing branches/actions to run, with rationale | yes |
| **Approval** | pauses the run until a user approves (creates a governance task with approve/reject) | yes (needed for safety) |
| **End** | terminates the branch | yes |
| Timer/wait, parallel join, sub-process | | later |

### Triggers (events)

Domain events are published **after commit** by central services, never by controllers:

- `ASSESSMENT_STATUS_CHANGED` (from, to, actor) – first release, the main use case
- `GOVERNANCE_TASK_STATUS_CHANGED` (from, to, actor; filter on project/type/linked entity) – first release
- `ASSESSMENT_CREATED`, `QUALIFIED_FEEDBACK_CREATED` – first release if cheap, otherwise phase 2. **Not delivered in CR-006** (PE-14, moved to CR-007 QS-25): the trigger types exist and can be selected, but no event is published yet, so such a process never starts.

Status filters are **selections from the status list**, not free text (decision D7): the designer picks one or more "from" statuses (or "any") and one or more "to" statuses from `AssessmentStatus` (Open, Review, Completed, Closed) or `TaskStatus` (Identified, In progress, Ready for approval, Done), shown with their translated labels. The same pickers are used for conditions and for status-change actions. Lists are built from the enums, so a status added later appears automatically.
- `MANUAL` – started by a user from the entity page ("Run process…") – first release
- Changes to catalogs/controls/org units – later (event list is extensible)

### Entity references (point 5)

Activities and conditions refer to entities through a uniform `EntityRef(type, id)` or a **context path** (`trigger.assessment.createdBy`, `trigger.assessment.orgUnit.leader`). Supported entity types: `SECURITY_CATALOG`, `SECURITY_CONTROL`, `SECURITY_CONTROL_DOMAIN`, `SECURITY_CAPABILITY`, `MATURITY_MODEL`, `ASSESSMENT_STEREOTYPE`, `ORG_UNIT`, `ORG_SERVICE`, `ORG_SERVICE_ASSESSMENT`, `ASSESSMENT`, `GOVERNANCE_PROJECT`, `GOVERNANCE_TASK`, `COMPLIANCE_CHECK`, `USER`, plus roles (`ROLE:INFORMATION_SECURITY_MANAGER`) and assessment parties (`assessment.users`, `assessment.interviewees`, `assessment.externalInterviewees`, `assessment.createdBy`). One `EntityResolver` per type (resolve, label, existence check, belongs-to-catalog check). A referenced entity that was deleted makes the definition invalid (shown in the editor) and the step fail visibly, never silently.

### Actions (point 7)

| Action | Parameters | Safety |
|--------|------------|--------|
| `SEND_EMAIL` | recipients (entity refs/context paths/roles), subject + body template with placeholders (`{assessment.name}`, `{assessment.link}`), language = recipient language | via `EmailService` (allowed domain), templates HTML-escaped/sanitised (`HtmlSanitizer`), max recipients per step, no free external addresses unless in allowed domain |
| `CREATE_TASK` | title/description template, assignee, due date (relative, e.g. +7 days), links (catalog, control, domain, assessment, project) | via `GovernanceTaskService.createTask` (existing notification mail stays) |
| `CHANGE_ASSESSMENT_STATUS` | target status (selection from the status list) | via the new `AssessmentStatusTransitionService` only; same rules as the UI; `CLOSED` (finalize) only with execution mode `APPROVAL_REQUIRED` |
| `CHANGE_TASK_STATUS` | task (context path, e.g. the triggering task or tasks created earlier in the run, or entity ref), target status (selection) | via `GovernanceTaskService` (new `changeStatus` that publishes the event); same permission rules as the task UI |
| `AI_DECISION` | instruction (prompt template), context selection (which data is sent), allowed outcomes (subset of the actions above with fixed parameter ranges) | see AI rules below |
| `ADD_COMMENT` / in-app notification | | later |

### AI activities (point 8)

- The process designer writes an instruction, e.g. *"Review the answers. If controls are unanswered or comments are weak, propose a 'Rework' task per affected domain. If more than 30 % are unanswered, propose switching back to Open with an information e-mail to the interviewees."*
- The designer selects the **allowed outcomes** (e.g. `CREATE_TASK`, `CHANGE_ASSESSMENT_STATUS→OPEN`, `SEND_EMAIL to interviewees`). The AI may only return these, as JSON validated against a schema: `{ "decisions": [ { "action": "...", "params": {...}, "rationale": "...", "confidence": 0.0-1.0 } ] }`. Unknown actions, unknown entity ids, recipients outside the allowed set or invalid JSON are rejected and logged as a failed step (not silently ignored).
- Data sent to the AI is limited to the selected context (e.g. control titles, answers, comments, status), never credentials, and is not written to the application log (same rule as CR-002 B6).
- The designer chooses per AI decision (and per action) whether its result needs approval or runs automatically (D6). With `APPROVAL_REQUIRED` (pre-selected for new nodes) one approval task for the chosen approver lists the proposed actions with rationale; nothing runs until approved. With `AUTOMATIC` the validated decisions run directly; the editor shows a warning when this is selected for status changes or e-mails, and every automatic decision is logged with rationale. The whitelist, permission recheck (S3) and loop protection (S4) apply in both modes.
- AI not configured / unavailable → step fails with a clear status, the run is visible in the run log, the trigger action is unaffected.
- Generated texts (task titles, mail bodies) are in the recipient's / UI language.

## Safety requirements (point 9)

| # | Requirement |
|---|-------------|
| S1 | Global feature switch `app.process.enabled` (default **false**) and a kill switch in the UI (admin) that stops all new runs immediately. With the switch off, no event listener does any work and the menu entry is hidden. |
| S2 | Processes run **asynchronously after commit** (`@TransactionalEventListener(AFTER_COMMIT)` + bounded executor). An exception, timeout or AI failure in a process never rolls back or delays the triggering user action. |
| S3 | Actions run with a technical **process actor**, but only within the permissions of the process owner (the user who activated the version); permission is rechecked at execution time. No action may do what the owner could not do in the UI. |
| S4 | Loop protection: events caused by a process carry the run id; a process is not triggered again by its own run; max chain depth 3; max runs per entity per process per hour (configurable). |
| S5 | Idempotency: one run per (process version, event id); retries do not send mails or create tasks twice. |
| S6 | Every run and step is persisted (`ProcessRun`, `ProcessStepRun`: status, input summary, output, error, duration, actor, AI rationale without the full prompt). Run log page with filter; retention **180 days** (`app.process.run-retention-days=180`), a scheduled job deletes older runs. |
| S7 | Validation before activation: exactly one trigger, all nodes reachable, no cycles, all referenced entities exist and belong to the assigned catalogs, templates parse, recipients resolvable. Invalid definitions cannot be activated. |
| S8 | **Dry run / simulation** against a chosen existing entity: shows which steps would run and what mails/tasks would be produced, without side effects (AI call optional). |
| S9 | Only ADMIN and ISM can create/edit/activate (server-side, `canAccessSecurityFramework()` plus a new `canManageProcesses()`); other roles see nothing. CSRF on all mutating endpoints; graph JSON size limit and schema validation on the server. |
| S10 | Existing hard-coded behaviour (review task on REVIEW, task notification mail, finalize snapshot/org-service freeze) remains unchanged and is not moved into processes in this CR. |
| S11 | Restart safety: runs that were `RUNNING` or `WAITING_APPROVAL` at shutdown are recovered or marked `ABORTED` on start, never silently re-executed. |

## Design decisions

- **D1 Central status transitions.** New `AssessmentStatusTransitionService` with methods equivalent to today's behaviour (`moveToReview`, `finalize`, `changeStatus`, `reopen`, `submitFromDirect`). It publishes `AssessmentStatusChangedEvent(assessmentId, from, to, actorId, origin, processRunId)`. Controllers keep their endpoints, URLs, authorization and responses; only the body delegates.
- **D2 Editor technology.** Own SVG editor in vanilla JS (`static/ui/pages/process-editor.js`, `.css`), consistent with the existing stack, offline, no licence/CSP issues. bpmn-js was considered and rejected (size, licence watermark, BPMN complexity not needed). Graph JSON is the single source; the editor does not need BPMN import/export.
- **D3 Accessibility.** The canvas has an equivalent **outline view** (ordered list of steps with keyboard-editable properties); every operation possible with the mouse is possible with the keyboard (WCAG 2.1 AA, existing a11y e2e suite).
- **D4 Expressions.** Conditions are structured rules (field, operator, value) evaluated by own code. No SpEL/JavaScript/script evaluation of user input.
- **D5 Package.** `com.govinc.process` (`definition`, `engine`, `action`, `ai`, `entity`, `web`).
- **D6 Execution mode per activity.** For every action and AI decision the designer chooses `APPROVAL_REQUIRED` or `AUTOMATIC`. New nodes default to `APPROVAL_REQUIRED`.
- **D7 Status selection.** Triggers, conditions and status-change actions use status pickers (multi-select for filters, single select for targets) built from the enums, with translated labels.

## Decisions (product owner, 2026-12-05)

1. The feature lives in the **Security Framework** menu section (ADMIN + ISM).
2. "ready for review" = `REVIEW`, "to be done" = `OPEN`; no new status. Statuses are chosen from a selection list (D7).
3. Approval or automatic execution is chosen by the designer per activity (D6).
4. Processes can react to and change **assessment and governance task** statuses; the designer defines which.
5. Run log retention 180 days; AI rationales are stored, full prompts are not.

## Open questions

- None at the moment.

## Acceptance criteria

- With `app.process.enabled=false` and with the switch on but no active process, all existing tests (Java + e2e) pass unchanged; the characterization tests of phase 0 pass before and after the refactoring.
- An ISM can draw the example process (trigger → condition → AI decision → approval → task/mail/status change) in the editor using mouse or keyboard only, validate it, simulate it on an existing assessment and activate it.
- Switching an assessment of an assigned catalog to REVIEW starts exactly one run; an assessment of another catalog starts none (type `SECURITY_CATALOG`) while a `GENERAL` process starts for both.
- A failing AI or SMTP step is visible in the run log and does not affect the status change.
- A process that switches an assessment back to OPEN does not trigger itself again.
- The AI cannot cause an action outside the allowed outcomes (unit test with malicious AI responses).
- A process triggered by a task status change (e.g. task → Done) can change the status of the linked assessment, and vice versa; statuses are picked from lists in the editor.
- An AI decision set to `APPROVAL_REQUIRED` executes nothing before approval; set to `AUTOMATIC` it executes the validated decisions and logs them.
- Runs older than 180 days are deleted by the retention job.
- New texts exist in all five languages; a11y suite has no new violations.

## Effort and order

Large. Phases must be done in order 0 → 1 before any other code is written; phases 2–4 (backend) and 6 (editor) can then run partly in parallel. Phase 0 and 1 are released on their own (no visible change) before the feature is switched on.

## Out of scope

BPMN import/export, timers/escalations, parallel joins, sub-processes, processes for external systems (webhooks), new assessment statuses, replacing the existing hard-coded review task.

---

## Work plan (todos for agents)

Rules for agents:
- Pick the first open todo whose dependencies are all `[x]`. Mark it `[~]` (in progress) with your agent/session name, then `[x]` when its "Done when" is met. Do not start a todo whose dependencies are open.
- **Phase 0 must be completed before any existing production class is modified** (point 10: a unit of safety tests for existing functionality before touching it).
- Each todo: run `gradlew test` (or the named test classes) and, for UI todos, the relevant e2e specs. Never weaken or delete an existing test to make a change pass; if an existing test must change, document why in the todo.
- Keep commits small, one todo per commit, reference `CR-006/PE-xx`.

Legend: `[ ]` open, `[~]` in progress, `[x]` done, `[!]` blocked (add reason), `[>]` moved to another CR.

### Phase 0 – Safety net for existing functionality (no production code changes)

- [x] **PE-01 Characterization tests: assessment status transitions (internal UI).**
  New test class `AssessmentStatusTransitionCharacterizationTest` covering today's behaviour of `POST /assessment/{id}/change-status` (each from/to pair incl. invalid value, same status, legacy call without `newStatus`, permission denied for non-creator/non-assigned), `/finalize` (CLOSED, closeDate, closedBy, snapshot controls, org-service inheritance freeze, completedDate on details), `/ready-for-review` (interviewee vs. others, only from OPEN), `/reopen` (OPEN, closeDate cleared, snapshot cleared, **closedBy not cleared** – document as-is).
  Done when: tests pass against the unchanged code. Deps: –
- [x] **PE-02 Characterization tests: direct view submit.**
  `POST /assessment-direct/{url}/finalize`: 401 without unlock, 409 when not OPEN, 422 without an answered control, 200 → REVIEW + review task. Extend `AssessmentSnapshotIntegrationTest`/`AssessmentDirectReviewTaskTest` where they already cover parts; no duplicates. Deps: –
- [x] **PE-03 Characterization tests: side effects.**
  Review task creation (title truncation at 255, assignee = creator, no task when creator null), `NewTaskNotification` published only when assignee has `mailForNewTasks` and an e-mail, `NewTaskNotificationListener` swallows mail errors. Deps: –
- [x] **PE-05 Characterization tests: governance task status changes.**
  Every path that changes `GovernanceTask.status` today (`GovernanceTaskService.updateStatus`, `GovernanceTaskController` endpoints, any other setter call found by search): allowed transitions, permissions per role, unknown task id, response/redirect. Done when: tests pass against the unchanged code. Deps: –
- [x] **PE-04 Baseline record.**
  Record the number of passing Java tests and e2e tests in this CR (section "Baseline") so later phases can prove "no regression". Deps: PE-01, PE-02, PE-03, PE-05

### Phase 1 – Central status transitions and domain events (refactoring, behaviour unchanged)

- [x] **PE-10 `AssessmentStatusTransitionService`.**
  Move the logic of `doFinalizeAssessment`, `moveToReview`, the status branch of `changeAssessmentStatus`, the reopen body and the direct-submit status change into one transactional service. Controllers keep URLs, authorization checks, redirects/response bodies. Remove the duplicated review-task creation. Done when: PE-01…PE-03 green without modification. Deps: PE-04
- [x] **PE-11 `AssessmentStatusChangedEvent`.**
  Published by the service (from, to, actor, origin `UI|DIRECT|PROCESS|API`, optional `processRunId`, unique event id). No listener yet except a test listener. Unit test: exactly one event per real change, none when status is unchanged or the request is rejected. Deps: PE-10
- [x] **PE-12 `GovernanceTaskStatusChangedEvent` (required).**
  Route all task status changes through one `GovernanceTaskService.changeStatus(taskId, status, actor, origin, processRunId)` that publishes the event (from, to, actor, origin, event id). Controllers keep URLs, permissions and responses. Done when: PE-05 green without modification; one event per real change. Deps: PE-11
- [>] **PE-14 Further events (optional for release 1) – moved to [CR-007](CR-007-my-processes-quick-start.md) QS-25.**
  `AssessmentCreatedEvent`, `QualifiedFeedbackCreatedEvent`, with characterization tests first for any touched method. Deps: PE-11
  Why not done and why moved: it was optional and not needed for the main use case (status change → review). Publishing "assessment created" needs one central place where assessments are created; today this is done inline in `AssessmentController.createAssessment` and, in a second copy, in `createCampaign`. CR-007 extracts exactly this code into an `AssessmentCreationService` (QS-10) and adds a third creator (the *Start assessment* activity), so the event is best added there, once, for all three ways. "Qualified feedback created" needs `QualifiedFeedbackService.save` to publish only for a new rating (not for a changed or removed one). Current effect: the trigger types `ASSESSMENT_CREATED` and `QUALIFIED_FEEDBACK_CREATED` can be selected in the editor and a process with them can be activated, but it never starts.
- [x] **PE-13 Release gate phase 1.**
  Full Java + e2e suite equals baseline (PE-04). Deps: PE-10, PE-11, PE-12

### Phase 2 – Domain model and persistence

- [x] **PE-20 Entities.** `ProcessDefinition`, `ProcessDefinitionVersion` (immutable graph JSON, schema version), `ProcessType` (`GENERAL`, `SECURITY_CATALOG`), `ProcessState`, n:m `process_definition_catalog`, repositories. Deps: PE-04
- [x] **PE-21 Graph schema and validator.** Java model for nodes/edges, JSON (de)serialisation, size limit, validation rules S7 with i18n error keys. Unit tests for every rule. Deps: PE-20
- [x] **PE-22 Entity reference layer.** `EntityRef`, `EntityResolver` per type listed in "Entity references", context-path resolution, catalog membership check, label lookup for the editor. Unit tests per resolver. Deps: PE-20
- [x] **PE-23 Run log entities.** `ProcessRun`, `ProcessStepRun`, statuses (`PENDING`, `RUNNING`, `WAITING_APPROVAL`, `SUCCEEDED`, `FAILED`, `SKIPPED`, `ABORTED`), AI rationale field (no prompt), scheduled retention job deleting runs older than `app.process.run-retention-days` (default 180). Deps: PE-20
- [x] **PE-24 Backup/restore check.** Verify `DatabaseMigrationService` backup and restore include the new tables (extend `DatabaseBackupTest`). Deps: PE-20, PE-23

### Phase 3 – Engine and safety

- [x] **PE-30 Feature switch and kill switch.** `app.process.enabled` (default false, documented in `application.properties`), runtime kill switch persisted in `GeneralConfig`; S1 tests. Deps: PE-20
- [x] **PE-31 Trigger matching.** After-commit listeners on `AssessmentStatusChangedEvent` and `GovernanceTaskStatusChangedEvent` → find active versions by trigger, from/to status selection and type (`GENERAL` all, `SECURITY_CATALOG` only if the assessment's / task's catalog is assigned; a task's catalog is its own catalog or that of its assessment or control) → create `ProcessRun`. Tests for status filters and the catalog rule. Deps: PE-11, PE-12, PE-21, PE-23, PE-30
- [x] **PE-32 Executor.** Bounded async executor, step-by-step execution, condition evaluation (D4), branch handling, timeouts, error capture (S2), idempotency (S5), loop protection (S4), restart recovery (S11). Deps: PE-31
- [x] **PE-33 Permission model.** Process owner, permission recheck per action (S3), new `AuthorizationService.canManageProcesses()`. Deps: PE-32
- [x] **PE-34 Dry run.** Simulation mode that executes the graph with side-effect-free action stubs and returns a step report (S8). Deps: PE-32

### Phase 4 – Actions

- [x] **PE-40 `SEND_EMAIL`.** Recipient resolution (refs, paths, roles), templates with placeholders, escaping, recipient language via `MailMessages`, allowed domain via `EmailService`, max recipients. Deps: PE-22, PE-32
- [x] **PE-41 `CREATE_TASK`.** Via `GovernanceTaskService.createTask`; entity links, relative due date, assignee resolution. Deps: PE-22, PE-32
- [x] **PE-42 `CHANGE_ASSESSMENT_STATUS`.** Via `AssessmentStatusTransitionService` with origin `PROCESS` and run id; target from status selection; `CLOSED` only with `APPROVAL_REQUIRED`; loop protection test. Deps: PE-10, PE-32
- [x] **PE-45 `CHANGE_TASK_STATUS`.** Via `GovernanceTaskService.changeStatus` with origin `PROCESS`; task resolved from context (triggering task, tasks created in the run, linked tasks of the assessment) or entity ref; loop protection test (task ↔ assessment ping-pong). Deps: PE-12, PE-32
- [x] **PE-46 Execution mode per activity (D6).** `APPROVAL_REQUIRED` / `AUTOMATIC` on every action and AI decision node; engine inserts an implicit approval step for `APPROVAL_REQUIRED`; tests for both modes. Deps: PE-43
- [x] **PE-43 Approval node.** Creates an approval governance task for the owner; approve/reject endpoint continues/stops the run; S11 for waiting runs. Deps: PE-41
- [x] **PE-44 `AI_DECISION`.** Prompt builder with selected context only, `OpenAIUtil.askAIOrThrow`, JSON schema validation, whitelist of allowed outcomes (incl. assessment and task status changes), confidence/rationale stored, execution according to the node's mode (PE-46); no prompt/response in logs. Tests with mock AI incl. malicious/invalid responses, AI unavailable, both execution modes. Deps: PE-40, PE-41, PE-42, PE-45, PE-46

### Phase 5 – REST API

- [x] **PE-50 Definition API.** CRUD, versioning (draft from active), validate, activate/deactivate, assign catalogs, dry run; `/api/process-definitions/**`; CSRF; authorization tests per role (ADMIN, ISM allowed; others 403). Deps: PE-21, PE-33, PE-34
- [x] **PE-51 Lookup API for the editor.** Entity search per type (reuse `search` providers where possible), list of triggers/actions/fields with i18n labels, assessment and task status lists from the enums with translated labels (D7). Deps: PE-22
- [x] **PE-52 Run log API + manual trigger.** List/filter runs, step details, cancel waiting run, "Run process…" for `MANUAL` trigger. Deps: PE-23, PE-32

### Phase 6 – Process editor UI

- [x] **PE-60 Navigation and list page.** Entry `framework.processes` ("Security processes", group `processes`) in `NavigationService`, hidden when the feature is off; list page with type, catalogs, state, version, last run; filter/sort like CR-003. Deps: PE-50
- [x] **PE-61 Canvas editor.** SVG canvas: palette (trigger, condition, action, AI decision, approval, end), drag & drop, connect, delete, zoom/pan, auto-layout, undo/redo, unsaved-changes guard (`gx-autosave.js` pattern). Deps: PE-60
- [x] **PE-62 Properties panel.** Per node type forms: trigger with from/to status pickers (multi-select, assessment or task statuses), condition rules, e-mail/task templates with placeholder picker, entity pickers (PE-51), status-change target picker, AI instruction + allowed outcomes, execution mode selector (`Approval required` pre-selected, warning for automatic status changes/e-mails), approver. Deps: PE-61, PE-51
- [x] **PE-63 Outline view and keyboard operation (D3).** Deps: PE-61
- [x] **PE-64 Validate, simulate, activate.** Inline validation markers, dry-run dialog with step report, activate/deactivate with confirmation, version history. Deps: PE-62, PE-34
- [x] **PE-65 Run log page.** List and detail of runs/steps, approvals waiting, link from assessment details ("Processes" panel showing runs for this assessment). Deps: PE-52
- [x] **PE-66 Kill switch UI** in Administration › General. Deps: PE-30

### Phase 7 – i18n, tests, documentation, release

- [x] **PE-70 i18n.** All keys in five bundles; e-mail templates' default texts per language; `MessageBundleConsistencyTest`, `i18n-keys.spec.ts` green. Deps: PE-60…PE-66
- [x] **PE-71 e2e.** New spec `process-editor.spec.ts`: create example process by mouse and by keyboard, validate, simulate, activate, trigger by status change, see run, approve AI proposal (mock AI server `e2e/support/mock-ai-server.js`), feature-off hides everything; extend `a11y.spec.ts`. Deps: PE-64, PE-65, PE-44
- [x] **PE-72 Security review.** Run a security review of `com.govinc.process` (authorization, injection in templates/conditions, AI output handling, mail abuse, DoS via graph size/loops). Fix findings. Deps: PE-44, PE-50
- [x] **PE-73 Documentation.** Update [overview.md](../overview.md), user help (`static/docs`), `application.properties` comments, UI work plan entry, release notes (sprint summary style). Deps: PE-71
- [x] **PE-74 Final regression gate.** Full Java + e2e suites ≥ baseline (PE-04) + new tests; feature off by default in the release. Deps: PE-70…PE-73

## Baseline

Recorded by PE-04 on 2026-12-05, taken on the unchanged code (before PE-10):

| Suite | Result |
|-------|--------|
| Java (`gradlew :app:test`) | **546 passed**, 0 failed, 0 skipped |
| e2e (Playwright, dev seed on :8099) | not run before the refactoring; run once after phase 1 (PE-13), see below |

Phase 0 added 57 Java tests (`AssessmentStatusTransitionCharacterizationTest` 35, `AssessmentDirectSubmitCharacterizationTest` 7, `ReviewTaskCharacterizationTest` 4, `GovernanceTaskStatusCharacterizationTest` 11) – all green on the unchanged code.

Release gate phase 1 (PE-13), after PE-10…PE-12: **609 Java tests passed** (546 + 57 phase 0 + 6 `StatusChangedEventsTest`), 0 failed; e2e **134 passed, 2 skipped, 0 failed** (the 2 skips are the MariaDB-only backup/restore tests). The phase 0 tests passed unmodified against the refactored code.

### Notes from phase 0/1 (documented behaviour, kept as-is)

- `/change-status` is allowed only for the creator or an ADMIN/ISM *assigned* to the assessment; an unassigned admin gets 403. The creator may close an assessment through it (`newStatus=CLOSED`), `/finalize` is ADMIN/ISM only.
- `/reopen` keeps `closedBy`; `/change-status` away from CLOSED clears `closeDate` and `closedBy` but keeps the snapshot.
- `/governance/tasks/{id}/status` for an unknown task id is a silent 200; an invalid status renders the error view with HTTP 200 (global exception handler). Any status → any status is allowed; access is ADMIN/ISM by URL security only.
- One existing test had to change: `AssessmentDirectReviewTaskTest` injected a mocked `GovernanceTaskService` into the controller; the controller now delegates to `AssessmentStatusTransitionService`, so the test injects a real service wired with the same mocks. Assertions are unchanged.
- The transition service is `@Transactional`, so the finalize/review steps are now atomic (before, each repository call committed on its own) and the new-task mail is sent after commit.
- Events live in `com.govinc.process.event` (`AssessmentStatusChangedEvent`, `GovernanceTaskStatusChangedEvent`, `StatusChangeOrigin`). They are published inside the transaction, once per real change; listeners use `AFTER_COMMIT`.
- New Spring Boot tests use their own H2 database name and `@DirtiesContext`: the shared `testdb` is `create-drop`, so a context closed by another class drops the tables of the cached contexts.

### Notes from phases 2–5 (backend, no UI yet)

State: 764 Java tests pass (546 baseline + 218 new). All backend todos are done; the UI (phase 6), i18n of the editor texts, the e2e spec, the documentation and the final gate (PE-60…PE-66, PE-70, PE-71, PE-73, PE-74) are open. The feature is off by default (`app.process.enabled=false`); with it off the API answers 404 and no listener, scheduler or recovery does any work (`ProcessApiDisabledTest`, `ProcessTriggerListenerTest`).

- **Model:** `ProcessDefinition` (unique per type and name), `ProcessDefinitionVersion` (only a DRAFT can change its graph; `setGraph` throws otherwise), `ProcessRun` (unique per version and event id, S5) and `ProcessStepRun`. New tables are found by the generic table enumeration of `DatabaseMigrationService.writeFullDumpUsingJdbc`, so backups include them (`ProcessPersistenceTest`); restoring an older backup leaves them untouched.
- **Graph:** JSON schema version 1, strict parsing, 200 KB / 200 nodes / 400 edges / nesting 12. Findings carry `process.validation.*` keys. An AI decision node has at most one outgoing connection; the AI chooses outcomes, not branches.
- **Triggers and events:** after-commit listener -> bounded executor (2 workers, queue 100) -> `ProcessEngine`. Matching: trigger event, from/to status lists, `GENERAL` all, `SECURITY_CATALOG` only when the assessment's/task's catalog (own, its assessment's or its control's) is assigned. Skipped runs (own run, chain depth > 3, rate limit `app.process.max-runs-per-entity-hour`) are recorded as `SKIPPED` with the reason.
- **Execution:** `ProcessInterpreter` walks the graph (also for the dry run and for the resume after an approval); every step is persisted as it happens; failures, timeouts (`app.process.run-timeout-seconds`, default 120) and permission problems end the run as `FAILED` and never reach the caller. Runs that were `RUNNING`/`PENDING` at shutdown become `ABORTED`; `WAITING_APPROVAL` runs keep waiting (only a person resumes them).
- **Permissions (S3):** the process owner is the user who activated the version; his role is re-read at execution time. Status changes mirror the UI: closing, reopening and OPEN to REVIEW need ADMIN/ISM, every other change needs the creator or an assigned manager (`ProcessPermissionService`). CLOSED is refused unless the step needs approval (validator and runtime).
- **Actions:** `SEND_EMAIL` (one mail per recipient through `EmailService`, so the allowed domain applies; body HTML-escaped as a whole, subject one line, recipients are users, roles or external interviewees, at most 50), `CREATE_TASK` (through `GovernanceTaskService.createTask`, linked to the triggering assessment unless configured), `CHANGE_ASSESSMENT_STATUS` (only through `AssessmentStatusTransitionService`, origin `PROCESS` with the run id), `CHANGE_TASK_STATUS` (through `GovernanceTaskService.changeStatus`). Tasks created before an approval pause stay reachable as `run.createdTasks`.
- **Approvals:** an approval node or an `APPROVAL_REQUIRED` action/AI decision creates a governance task for the approver (the node's approver, default the process owner); the run waits. Only the resolved approvers may approve or reject (`ApprovalService`); the approval task is set to Done when the decision is made.
- **AI:** `AiDecisionParser` accepts only `{"decisions": [...]}` with allowed actions; the AI may write only the free-text fields of the action (task title/description, mail subject/body) and, to tell several status outcomes apart, the target status. Recipients, assignees, links and ids always come from the definition. Anything else rejects the whole answer; error messages never quote the answer. The prompt contains only the selected context parts, is marked as data, and the call bypasses the prompt cache; nothing of it is logged. An AI proposal waits for approval in `APPROVAL_REQUIRED` mode and is not asked again on resume.
- **API (PE-50…52):** `/api/process-definitions` (CRUD, `PUT /{id}/graph` with the raw graph JSON, `POST /{id}/draft|validate|activate|deactivate|dry-run|run`), `/api/process-runs` (filter, details, `approve` (202, continues in the background), `reject`, `cancel`) and `/api/process-lookups/meta|entities`. ADMIN and ISM only (URL security plus `canManageProcesses`), 404 while the feature is off, errors as `{key, message, args, issues}` in the user's language. Catalogs of an active process cannot change; a process that ran cannot be deleted.
- **Security review (PE-72, backend):** no findings for authorization/IDOR, privilege escalation, injection, graph parsing, AI whitelist or information disclosure. Two medium findings were fixed: (1) approve/reject/cancel are now atomic (`ProcessRunRepository.claim`, conditional update; the approval is split into the synchronous `beginApproval` and the asynchronous `continueRun`; parallel tests prove one winner); queued events and runs resumed after an approval now also respect the kill switch (S1). (2) The approver sees the full AI-written text (mail body, task description) in the approval task and the run log; AI-written mails start with a visible notice and AI-written tasks end with one; the prompt uses a random per-prompt delimiter, removes fake `BEGIN/END DATA` markers from the data and renders entity values in the instruction as one short line. Re-run the review once the UI exists (templates, CSRF in the browser, XSS in the editor).
- **Decisions taken while implementing:** the editor's labels come from the lookup API; their i18n keys (`process.node.*`, `process.trigger.*`, `process.action.*`, `process.mode.*`, `process.operator.*`, `process.field.*`, `process.path.*`, `process.aiContext.*`, `process.entity.*`) are not defined yet and fall back to humanised names until PE-70. `ProcessEngineIntegrationTest`, `ProcessEndToEndTest` use recording stub handlers (`@Order(HIGHEST_PRECEDENCE)`, `@Primary`) so they stay independent of the real actions.

### Notes from phase 6-7 (UI, i18n, e2e, docs, final gate)

State: all todos are done except the optional PE-14, which is moved to CR-007 (QS-25). 773 Java tests pass (546 baseline + 227 new). e2e with the feature on: 143 passed, 2 skipped; with the feature off (default) the 9 tests of `process-editor.spec.ts` are skipped and all others pass (baseline was 134 passed, 2 skipped). Update 2026-12-05: on the product owner's request the feature is now on by default (`app.process.enabled=true`); `false` still switches it off completely.

- **Pages:** `/security-process` (list, create), `/security-process/{id}` (editor), `/security-process/runs` (run log with approve / reject / cancel), the `Processes` panel on the assessment details page (ADMIN/ISM, feature on) and the kill switch in Administration > General. Scripts `process-list.js`, `process-editor.js`, `process-runs.js`, `assessment-processes.js`; styles `process.css`. All text from the server or the graph is inserted with `textContent` / `value`.
- **i18n (PE-70):** template keys `processUi.*`, script keys `js.processUi.*` and the label families `process.node/trigger/action/mode/operator/field/path/aiContext/entity.*` exist in the five bundles (Czech and Spanish machine translated). `MessageBundleConsistencyTest` and `i18n-keys` style checks (in `process-editor.spec.ts`, five languages) are green.
- **Security review of the UI (PE-72 follow-up):** no findings (DOM XSS, CSRF, authorization, IDOR, redirects, graph handling).
- **Deviations:** PE-71 has no e2e for an AI proposal with the mock AI server and none for a trigger by a real status change; both paths are covered by `ProcessAiIntegrationTest` and `ProcessEndToEndTest`. The e2e uses a MANUAL trigger (assessment panel) to see a run and approve it. The default e-mail template texts per language are not shipped: a new e-mail step starts empty. One existing timing-dependent e2e test (`dialogs-keyboard` user picker tabs) was stabilised.
- **Documentation (PE-73):** `specification/overview.md`, `static/docs/security-processes.md`, `release-notes-CR-006.md`, work plan item F-64, `application.properties` comments.
