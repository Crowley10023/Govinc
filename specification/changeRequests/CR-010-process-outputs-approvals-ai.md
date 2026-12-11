# CR-010: Process elements with several outputs, approvals as tasks, AI in process elements, simulation report

- Date: 2026-12-11
- Status: **Specified – decisions recorded (2026-12-11); nothing is implemented**
- Amends: [CR-006](CR-006-process-editor.md) (process editor, engine, approvals, AI decision, outline, dry run). CR-006 stays as the record of what was built; where this CR contradicts it, this CR wins (see "Amendment map").
- Related: [CR-007](CR-007-macros-and-assessment-improvements.md) (seeded process definitions, no manual start), [CR-008](CR-008-research-reference-cia-translation-review-tasks.md) (landing page "My tasks", `/api/tasks/{id}/status`), [CR-002](CR-002-ai-document-import.md) (AI safety rules), user help [security-processes.md](../../app/src/main/resources/static/docs/security-processes.md)

General rules (as CR-006/CR-007): follow the GX design system ([ui-ux-style-guide.md](../ui-modernization/ui-ux-style-guide.md)); every new or changed text is externalised in all five bundles (`messages.properties`, `_de`, `_fr`, `_es`, `_cs`; `MessageBundleConsistencyTest` stays green); authorization is enforced on the server; no new external CDN or script sources; WCAG 2.2 AA for all UI parts; no prompt, AI answer or document content in the application log.

## Summary

Review of the process feature against the input of 2026-12-11. The seven points of the input become these changes:

| # | Change | Size |
|---|--------|------|
| 1 | **Every element can have several named outputs.** A connection starts at an output, not at the element. Condition: *true / false*; approval: *approved / declined*; action: *next / on error*; AI decision: **outputs defined by the designer** (plus *none* and *on error*). An unconnected output ends that path. | Large |
| 2 | **Approvals are tasks.** An approval creates an **approval task** for the approver, shown in *My tasks* and the task list with **Approve / Decline** buttons (no status select, optional comment). The decision continues the run. The run log is no longer the only place to decide. | Large |
| 3 | **AI in process elements.** E-mail and task elements can let the AI **formulate** their text. Whenever the AI is used (text or decision) the designer can switch **Approval as task** on (pre-selected). The approver sees the full text and can edit it before approving. | Medium |
| 4 | **No branching inside an element.** The old AI decision that picked *actions inside the node* is replaced; what happens next is modelled with outputs and elements in the view. | Medium |
| 5 | **The AI receives the outputs** (id, name, description) of the AI decision and answers which of them to proceed with (none, one or several). Outputs not allowed or unknown are rejected. | Medium |
| 6 | **Remove the outline** on the right of the editor. Connecting steps without a mouse moves to the properties panel (per output a "goes to" select). | Small |
| 7 | **Simulation shows clearly what would have been done**: a banner "nothing was sent, created or changed", the taken path on the canvas, and a report of every e-mail (recipients, subject, text), task, status change and approval that *would* happen. | Medium |

Existing process definitions are migrated automatically (decision M1).

## Current state and findings

Verified in the code base on 2026-12-11 (`com.govinc.process`, editor `process-editor.js`, tasks `com.govinc.governance`).

| # | Finding | Consequence |
|---|---------|-------------|
| F1 | **One output per element.** `GraphEdge(id, from, to, branch)`: only a condition has two outgoing edges (`branch` true/false); `ProcessGraphValidator` rejects more than one outgoing edge for trigger, action, approval and AI decision (`process.validation.singleOutgoing`, `triggerOutgoing`). `ProcessInterpreter.next()` takes the first edge. A path cannot split except at a condition. | Outputs become a first-class concept (point 1). |
| F2 | **AI decision branches inside the element.** An `AI_DECISION` node holds `allowedOutcomes` (action + fixed params). `AiDecisionParser` accepts `{"decisions":[{"action","params","rationale","confidence"}]}`; the interpreter then runs or approves all chosen actions **inside the node** and continues over its single edge. The designer cannot see in the view what the AI may do. The AI is told the allowed *actions* (`AiPromptBuilder`), not named outputs of the view. | Replaced by outputs (points 4, 5). |
| F3 | **AI writes text only as part of an AI decision.** The AI may write `subject`/`body` (e-mail) and `title`/`description` (task) only when that action is an allowed outcome of an AI decision node (`AiDecisionParser.TEXT_FIELDS`). A plain e-mail or task element cannot use the AI. | Point 3. |
| F4 | **Approvals are not real tasks.** `GovernanceApprovalGateway.request` creates an ordinary `GovernanceTask` ("Approval required: …", text "Approve or reject it in the run log") for the **first** resolved approver and stores its id in `ProcessStepRun.approvalTaskId`. The task has no link to the decision: setting it to *Done* in the task list or in *My tasks* (`/api/tasks/{id}/status`) **does not continue the run**; the decision is only possible in the run log (`POST /api/process-runs/{id}/approve|reject`, URL security ADMIN/ISM, `ApprovalService.canDecide`). Only one waiting node per run is decidable (`ProcessRunController.decidableNode`). Declining ends the whole run; there is no "declined" path. | Point 2. |
| F5 | **Hidden execution mode.** Every action and AI decision has `mode` = `APPROVAL_REQUIRED` (default) / `AUTOMATIC`. The engine inserts an *implicit* approval that does not appear in the view; `CHANGE_ASSESSMENT_STATUS` to `CLOSED` is allowed only with `APPROVAL_REQUIRED` (validator and runtime). A user cannot see in the graph where an approval happens or what happens on decline. | Replaced by explicit approval (decision A2). |
| F6 | **Outline.** `#peOutline` (card "Outline", `process-editor.html`, `renderOutline`/`nextSelect` in `process-editor.js`) lists the steps with "next step" selects. It was added as the keyboard alternative (CR-006 D3). It shows the same information as the canvas and cannot show several outputs per step. | Removed (point 6); keyboard operation moves to the properties panel. |
| F7 | **Simulation.** `ProcessSimulator` runs the interpreter in `DRY_RUN`; each step gets a `describe()` string built in English in the engine ("Would: send the e-mail … to n recipient(s)", "The AI was not asked in this simulation"). The dialog lists steps. The language of the user is not used; the canvas does not show which path was taken; an AI decision is skipped unless the AI is really asked, so everything behind it is not shown. | Point 7. |
| F8 | **Tasks have no kind; approver is a free reference.** Today the approver is a node field (`approver`: user, role or context path, default the process owner) resolved by `ApprovalService`. `GovernanceTask` (title, description, `TaskStatus` IDENTIFIED / IN_PROGRESS / READY_FOR_APPROVAL / DONE, assignee, links, createdBy). `/governance/**` is ADMIN/ISM only; *My tasks* on the landing page works for every logged-in user through `/api/tasks/{id}/status` (assigned user or governance right). | Needs a task kind with decision (point 2). |
| F9 | **Task events.** `GovernanceTaskStatusChangedEvent` is published for every task, including approval tasks. A process triggered by "task → Done" would also fire for approval tasks. | Approval tasks must be excluded from task triggers (decision A5). |
| F10 | **Seeded processes** (CR-007 "Assessment ready for review", CR-008 "Assessment returned for rework") use trigger → one action (mode `AUTOMATIC`) → end. No AI, no approval. | They only need the format change (single `next` output), behaviour unchanged. |

## Goal

- A designer can see in the view **every** path a process can take: each element shows its outputs, each output goes to the next element or ends the path.
- An AI decision is steered by the designer-defined **outputs**; the AI only chooses among them.
- Everything a human must approve is a **task** with Approve / Decline; the run continues on the decision.
- Wherever AI writes or decides, the designer can require a human approval with one switch.
- The simulation tells exactly what would have been done.
- With the feature switched off, with no active process, and for the two seeded processes the behaviour is unchanged.

## 1. Outputs of process elements (points 1, 4)

### Model

- A node has a fixed set of **outputs** derived from its kind (and, for the AI decision, from its configuration). An **output** has `id`, a display name and optionally a description. A **connection** (`GraphEdge`) is `{id, from, output, to}`; the former `branch` field is replaced by `output`. One output has **at most one** connection (a path continues in exactly one element or ends there). An element can have **several incoming** connections.
- Outputs per kind:

| Element | Outputs |
|---------|---------|
| Trigger | `next` |
| Condition | `true`, `false` (both must be connected or end deliberately; unconnected = the path ends) |
| Action (e-mail, task, status change) | `next`, `error`; plus `declined` when *Approval as task* is on (see 3) |
| Approval | `approved`, `declined` |
| AI decision | the designer's outputs (`o1…`), plus `none` (the AI chose no output), `error`, and `declined` when *Approval as task* is on |
| End | none |

- `error` is taken when the element fails (action exception, AI unavailable or invalid answer, no approver resolvable). **Unconnected `error` keeps today's behaviour**: that path fails visibly and the run ends `FAILED` (see "Execution"). Connected `error` handles the failure (for example: create a task "Please check") and the run continues.
- **No branching inside an element.** An element never decides internally which of several things it does. The AI decision only *chooses outputs*; the work behind an output is done by ordinary elements. Condition remains the rule-based decision (true/false).
- Validation (replaces `singleOutgoing`): exactly one trigger, every connection starts at an existing output, an output has at most one connection, no cycles (unchanged), all elements reachable from the trigger (unchanged), at most 10 designer outputs per AI decision with unique names (case-insensitive, 1–40 characters, no empty name), an AI output without description is a **warning**, not an error. Unconnected outputs are allowed (they end the path); the editor marks them with a visible "ends here" hint, never by colour only.

### Execution

- The interpreter walks **paths** (a run can have several open paths because an AI decision may choose several outputs). Paths of one run run **one after the other in the order of the outputs in the definition** (deterministic, no real parallelism, no join in this CR). A path that waits for an approval does not block the others; the run stays `WAITING_APPROVAL` while at least one path waits and no other path can proceed, and ends when all paths have ended.
- **Merge rule:** an element runs at most once per run. If a second path arrives at an element that already ran (or is waiting), the arrival is recorded as a `SKIPPED` step "already reached" and that path ends. (A real join/synchronisation is out of scope.)
- **Failure of one path:** with a connected `error` output the path continues there; otherwise the step is `FAILED`, that path ends, the other paths continue, and the run ends `FAILED` when all paths are done and at least one failed unhandled. The limits stay: at most 100 steps per run (all paths together), run timeout, loop protection, idempotency, restart recovery (CR-006 S2, S4, S5, S11).
- Each step stores the **output taken** (and for the AI decision the chosen outputs with rationale and confidence). `ProcessStepRun` gets the path (`parentStepId`) so the run log can show the tree; a step waiting for approval is resumed by its own id (several waiting steps per run are possible).
- **Permissions (CR-006 S3)** are checked per element at execution time, as today; `CLOSED` rule: see A2.

## 2. Approvals as tasks (point 2)

### Task kind and decision

`GovernanceTask` becomes capable of being an **approval task** (generic, the process feature is its first user):

| Field | Notes |
|-------|-------|
| `kind` | `STANDARD` (default, all existing tasks), `APPROVAL` |
| `decision` | for `APPROVAL`: `OPEN`, `APPROVED`, `DECLINED`, `CANCELLED` (run cancelled / aborted), `SUPERSEDED` (another approver decided) |
| `decisionComment` (optional, ≤ 2000), `decidedBy`, `decidedAt` | set by the decision |
| `processRunId`, `processNodeId`, `proposal` | link to the waiting step; `proposal` = what the approver decides on (structured, see below) |

Schema through `ddl-auto=update` (new nullable columns, default `STANDARD`); backup/restore verified like CR-006 PE-24.

### Behaviour

- An approval element (and every element with *Approval as task* on) **creates an approval task** for the approver and the run waits at that path. Title: "Approval: {process name} – {assessment/task name}"; description: *what happens after approval* (readable, in the language of the approver): the e-mail (recipients, subject, full text), the task (title, description, assignee), the status change, or the outputs chosen by the AI with rationale. Links to the assessment, the process and the run are part of the task. The existing new-task e-mail (`mailForNewTasks`) applies unchanged.
- **Approver rule (decision D3, 2026-12-11)** – the approver is not chosen in the element; it is derived from the **artefact** of the run:
  1. the **information security managers (ISM) of the artefact**: the users with the role ISM that are assigned to the assessment (`assessment.users`), where the artefact is the triggering assessment, or the assessment of the triggering task;
  2. **fallback:** the **creator** of the artefact (assessment `createdBy`; for a task without an assessment, the task's `createdBy`);
  3. none of them → `error` output (visible failure, as for any step).
  Only users who may access the artefact (`canAccessAssessment`) are kept. Several ISM create **one task per ISM (at most 10)**; the first decision wins, the other tasks become `SUPERSEDED` and Done (A1). The approver can be any user (the creator can be an assessor); the permission to decide comes from being the assigned approver of the task, not from a role. **An approval is consent, not a permission:** the approved action still runs with the permissions of the process owner and is rechecked at execution time (CR-006 S3), never with those of the approver. The approval element therefore has no approver field; the process owner is no longer a fallback.
- **UI.** In *My tasks* (landing page, every user) and, for ADMIN/ISM, in the task list (`/governance/tasks`) an approval task shows **Approve** and **Decline** buttons instead of the status select, with an optional comment field (Decline reason is optional, decision A3) and the full `proposal` (read-only, expandable). The buttons are real buttons with an accessible name that contains the task title; the result is announced in a live region (pattern of `landing-tasks.js`); keyboard operation and WCAG 2.2 AA like the rest of the page. An approval task shows a "Approval" badge; once decided it shows "Approved / Declined by … on …" and the comment.
- **API.** `POST /api/tasks/{id}/decision` with `{decision: APPROVED|DECLINED, comment?, edits?}` – only the **assigned approver**, authenticated, CSRF; 409 if already decided; 404/403 as in `GovernanceTaskApiController`. The generic status endpoints (`/api/tasks/{id}/status`, `/governance/tasks/{id}/status`, task update) **refuse to change the status of an open approval task** (the decision is the only way); a decided approval task is read-only. Deleting an open approval task is refused while its run waits (cancel the run instead). Cancelling or aborting a run sets its open approval tasks to `CANCELLED` and Done.
- **Run continues on the decision (not on a status change).** Approve → the `approved` output (or, for an element with *Approval as task*, the element is executed with the approved text and continues over `next`), decline → the `declined` output; the comment is available to later elements as `{approval.comment}` and `{approval.decidedBy}` (placeholder picker, "available after an approval"). An unconnected `declined` output ends that path normally; the run is **not** `FAILED` because somebody declined (decision A6); the run log shows "Declined by … : comment".
- The run log keeps approve / decline for the task's approver when he or she is ADMIN/ISM (the run log is ADMIN/ISM only), and cancel for every ADMIN/ISM, as a second entry point to the **same** decision (same code, same atomic `claim` as today, S3/security-review fix of CR-006), so a decision cannot be taken twice.
- **Triggers.** Approval tasks do not raise `GOVERNANCE_TASK_STATUS_CHANGED` triggers (decision A5); a task filter "kind" is not offered. Existing task events for `STANDARD` tasks are unchanged.
- Restart safety: waiting approvals stay waiting (S11); the task is the visible reminder. No timeout or escalation in this CR.

## 3. AI in process elements (point 3)

### AI text on e-mail and task elements

- The e-mail element (subject, body) and the task element (title, description) get an **"Let the AI write this text"** switch. When on, the designer enters: an **instruction** (what to write, tone, which points), the **context to send** (the same selections as for the AI decision: assessment, control answers, comments, task), and the **language** of the text (one of the five UI languages; default = UI language of the process owner, who is usually the approver). The fixed text fields are then only a fallback shown when the AI is not asked (simulation without AI).
- The AI returns `{"subject","body"}` or `{"title","description"}` only; recipients, assignees, links, statuses and ids always come from the definition (whitelist as CR-006). Texts are plain text, HTML-escaped / sanitised like fixed texts, length limits as today (subject 200, body 10 000, title 255, description 5000). AI-written text keeps the visible **AI notice** in the e-mail / task (CR-006 security review).
- Data limits as CR-006: only the selected context, no credentials, prompt and answer not logged and not cached, no `{placeholder}` expansion of AI text. AI unavailable or invalid answer → `error` output (or `FAILED` when unconnected); the trigger action is unaffected.

### Approval as task for every AI use

- An AI text element and an AI decision have the switch **"Approval as task"** (pre-selected for new elements, replaces the hidden execution mode, decision A2). With it on, the element
  1. asks the AI,
  2. creates an **approval task** whose `proposal` contains the full draft (all text fields, recipients, or the chosen outputs with rationale and confidence),
  3. waits; on **Approve** the element is executed with the approved text (the AI is **not** asked again) and continues over `next` (AI decision: over the chosen outputs); on **Decline** the path continues at the `declined` output.
- **The approver can edit AI-written text before approving** (decision, 2026-12-11): the approval task shows the text fields (subject, body / title, description) editable; the edited values are sent with the decision (`edits`), validated with the same limits, and **replace** the draft. The run log stores both "drafted by the AI" and "edited by <user>" and what was finally used. For an AI decision the approver can only approve or decline (outputs are not editable).
- With the switch **off** the element runs automatically after the AI answer; the editor shows a **warning** for e-mails and status changes reachable behind it, and every automatic AI result is logged with rationale (as CR-006).
- Approval elements without AI work as in section 2; they are the explicit, visible way to ask a human before **any** step (replaces `mode=APPROVAL_REQUIRED` on normal actions).

## 4. AI decision with outputs (points 4, 5)

- The designer defines the **outputs** of the AI decision in the properties panel: name (shown in the view and on the connection), description ("choose this when …"), order. Ids (`o1…`) are stable when names change.
- The AI receives: the instruction, the selected data (as today, marked as data with the random fence), and the **list of outputs with id, name and description**, plus the rule: "choose none, one or several of these outputs; answer only with their ids". Expected answer:
  `{"outputs":[{"id":"o1","rationale":"…","confidence":0.0-1.0}]}` – an empty list means *none*.
- Validation (all or nothing, as `AiDecisionParser`): unknown id, duplicate id, more entries than outputs, extra fields, wrong types, confidence outside 0..1 → the whole answer is rejected → `error` output; error messages never quote the answer. The AI cannot name actions, recipients or parameters any more: the free-text writing of the old decision is gone (it moves to AI text elements, section 3).
- **Execution of the chosen outputs:** each chosen output starts a path (several are possible: fan-out, decision 2026-12-11) in definition order; none chosen → `none`. The step stores the chosen outputs with rationale and confidence; the rationale is shown in the run log and in the approval task, not in e-mails.
- With *Approval as task* the approver sees the chosen outputs (by name) with rationale and confidence and approves or declines the **whole choice**.
- Prompt injection protection is unchanged (random fence, `BEGIN/END DATA` removal, entity values as one short line). A new test class feeds hostile output names/descriptions/data and malicious answers.

## 5. Remove the outline (point 6)

- Remove the card "Outline" (`#peOutline`), `renderOutline` / `nextSelect`, the texts `processUi.editor.outline`, `js.processUi.editor.nextStep|nextBranch|addNext`, the sentence about the outline in `processUi.editor.canvasHelp` (five bundles) and the outline section of the help page; the layout gives the room to the canvas and the properties panel.
- **Keyboard and screen reader operation is kept** (WCAG, the a11y e2e suite stays): the canvas keeps Tab focus per element, Alt + arrows to move, Enter for properties, Delete with confirmation. In the properties panel every output is listed with a **"goes to" select** (all other elements, "ends here" as first option); choosing it creates/changes/removes the connection and is announced in the live region. The "add step" buttons stay; a new element can be created **after** the current output from the properties panel ("Add element after this output"), so a complete process can be built without a mouse. Findings in the validation list still jump to the element.
- On the canvas an element shows its outputs as labelled ports on the right edge (name as text, not only colour), the connection carries the output name.

## 6. Simulation (point 7)

### What the user sees

- The dialog title and a permanent banner: **"Simulation – nothing was sent, created or changed."** The primary action is "Run simulation"; the result is a **report** and the **taken path** on the canvas (numbered badges 1, 2, 3 on the elements/outputs, "not taken" outputs dimmed with the text "not taken" – never colour only). Both are available as soon as the dialog closes until the next edit.
- **Report**, one entry per step in execution order, in the language of the user (i18n keys with arguments instead of the English strings in the engine, F7), with a clear verb line:
  - **Condition:** the rule(s) with the actual values ("answered share 0.62 < 0.8 → true"), and which output is taken.
  - **E-mail – WOULD SEND:** the recipients (names and addresses, with the languages), subject and the **complete text** as it would be sent, incl. the AI notice; recipients dropped by the allowed domain are listed as "would not be sent: domain".
  - **Task – WOULD CREATE:** title, description, assignee, creator, due date, links.
  - **Status change – WOULD CHANGE:** the entity, from → to; a refused change (permission, rule) is shown as "would fail: reason".
  - **Approval – WOULD ASK:** who gets the approval task and what the task would contain; the outcome is chosen by the simulation (below).
  - **AI decision / AI text:** what **would be sent** to the AI (the list of selected context parts and, for a decision, the outputs offered, **not** the data itself), and the result according to the AI mode below.
  - **Skipped / not taken:** outputs not taken and elements not reached are listed in one group "Not executed" so the user sees what a different decision would have done.
- A summary line on top: "Would send 2 e-mails, create 1 task, change 1 status, ask 1 approval."

### Choosing the unknown (AI answer, approval)

- For every **AI decision** the dialog offers: **Ask the AI for real** (the AI is called; nothing else changes; the answer is shown as result) or **Choose the outputs manually** (checkboxes of the outputs, none allowed). For every **AI text** element: ask the AI for real (the real draft is shown) or show the fallback text with the note "the AI would write this text at run time" plus the instruction.
- For every **approval** (explicit or *Approval as task*): **Approved** (default), **Declined**, or **Show both paths** (the report shows both branches, labelled). Simulation never creates a task, never calls the approver.
- The simulation runs on an existing assessment or task as today (CR-006 S8), with the same limits (100 steps, timeout) and the same permission recheck, using the same `ProcessInterpreter` with `Mode.DRY_RUN` so what is simulated is what runs.

### Run log

The run log shows the same structure for real runs: step, output taken, tree of paths, "drafted by the AI / edited by / approved by" for AI text, with the executed e-mail text and recipients (as stored today, 180 days retention).

## Amendment map (CR-006 statements replaced by this CR)

| CR-006 | Now |
|--------|-----|
| Graph: "Action … two outgoing edges (true/false) only for condition"; S7 "single outgoing" | Outputs per element, one connection per output (section 1) |
| Node **AI decision**: "AI chooses which outgoing branches/actions to run" and the *allowed outcomes* list, JSON `decisions[]` | AI chooses among **designer outputs**, JSON `outputs[]` (section 4); actions are ordinary elements behind the outputs |
| "AI activities": the AI writes text as part of a decision outcome | AI text is a switch on the e-mail and task element (section 3) |
| D6 **Execution mode per activity** (`APPROVAL_REQUIRED` / `AUTOMATIC`), implicit approval step | Removed. Explicit *Approval* element; *Approval as task* switch on AI-using elements (A2) |
| "Approval node: pauses the run until a user approves (creates a governance task with approve/reject)" – decided in the run log | Approval task with Approve / Decline in the task UI; decision continues the run; `approved` / `declined` outputs (section 2) |
| `CHANGE_ASSESSMENT_STATUS` to `CLOSED` only with `APPROVAL_REQUIRED` | Only behind an approval, see A2 |
| D3 **outline view** as keyboard alternative | Removed; keyboard operation through the properties panel (section 5) |
| S8 dry run (English step texts, AI optional) | Simulation report (section 6) |
| "Approval declined ends the run" (`ProcessEngine.reject`) | `declined` output; unconnected ends that path (A6) |

## Design decisions and assumptions

Decided by the product owner on 2026-12-11 (answers to the questions of this CR):

- **D1** An AI decision may activate **one or more** outputs; all chosen outputs run (fan-out).
- **D2** Actions have the outputs `next` and `error` (optional); an unconnected output ends the path.
- **D3** The approver is the **ISM of the artefact (assessment); fallback: its creator** (section 2). The decision is made as a **task** with Approve / Decline. (Replaces the first answer "ADMIN / ISM only".)
- **D4** Decline reason is **optional** and available to later steps as `{approval.comment}`.
- **D5** AI-written text: approval as task is optional per AI use and **pre-selected**; the approver sees the full text and **may edit** it before approving.
- **D6** The hidden execution mode is removed.
- **D7** Existing definitions are **migrated automatically** on first start (M1).
- **D8** The outline is removed; connecting moves to the properties panel.
- **D9** Simulation: ask the real AI **or** choose the outputs manually; result as highlighted path plus a "would be done" report.

Assumptions made while writing this specification (please correct if wrong; each is small to change):

- **A1** One approval task per ISM of the artefact (max 10), first decision wins, others `SUPERSEDED`. (Alternative: one task for the first ISM only, as today.) Still an assumption.
- **A2** *(confirmed)* `CLOSED` rule: an action that changes an assessment to `CLOSED` must be reachable **only** through the `approved` output of an approval (explicit element, or *Approval as task* of the AI element directly before it). The validator checks every path from the trigger; the runtime refuses it otherwise. Replaces "mode must be APPROVAL_REQUIRED".
- **A3** Decline needs no reason (D4); the approver may still type one.
- **A4** *(replaced by D3)* No approver picker and no context-path approver; the approver follows the artefact rule.
- **A5** *(confirmed)* Approval tasks do not trigger "task status changed" processes.
- **A6** *(confirmed)* A declined approval is a normal result: unconnected `declined` ends the path and the run is `SUCCEEDED`, not `FAILED`.
- **A7** *(confirmed)* One element runs at most once per run (merge rule); no join/synchronisation, no true parallel execution.
- **A8** AI text is written once, in the language the designer selects (default: the owner's language); e-mails are still not translated per recipient (unchanged limit of CR-006).
- **A9** `{ai.rationale}` is **not** exposed to later elements (AI free text would enter e-mails); only the run log and approval task show it.

## Migration of existing definitions (D7, M1)

- **Format.** Graph JSON schema version 2 (`edges[].output`, node `outputs` derived). The codec **reads version 1 transparently** (`branch` → output `true`/`false`, single edge → `next`), so published versions stay readable and old runs show their steps.
- **Seeded processes** (review, return): only the format changes; behaviour and texts identical (`ReviewProcessSeederTest`, `ReturnProcessSeeder` tests unchanged in their assertions).
- **User-made definitions with v1-only features** are converted **once on first start** into a **new version** (version + 1) of the same definition by `ProcessGraphMigrator`; the old version stays as history. If the old version was ACTIVE the new one is activated for the same owner (otherwise it stays a draft/inactive like before); a migration report per definition (what was converted, what needs attention) is stored with the new version and shown in the editor header.
  - *Action / approval with `mode=APPROVAL_REQUIRED`* → an explicit **Approval** element in front of the action; `approved` → action, `declined` unconnected. `AUTOMATIC` → nothing.
  - *Approval node* → stays; its old `approver` field is dropped because the approver now follows the artefact rule (D3). Where the old approver differs (a fixed user/role or the process owner), the migration report lists it per element so the designer knows who decides now.
  - *AI decision with allowed outcomes* → AI decision with one output per old outcome (name = readable action, e.g. "Create task", "Change status to Open"), an ordinary action element behind each output with the old parameters, `none`/`error` unconnected; where the old AI also wrote text, the action gets *Let the AI write this text* with the old instruction and context. Old `APPROVAL_REQUIRED` → *Approval as task* on. **Known difference:** the old decision chose and wrote in one AI call, the new one chooses first and writes in the element afterwards (up to one more AI call per chosen text element). Listed in the migration report and the release notes.
  - Anything that cannot be converted safely → the new version is created as a **draft** with the validation findings, the old active version keeps running, the report says why.
- **Runs in progress.** Runs that wait for an approval at upgrade time **finish with the old logic**: a retained legacy resume path executes schema-1 versions for `WAITING_APPROVAL` runs only (the approval step id is mapped to a decision on the existing approval task); new runs always use the new engine. The legacy path is removed in a later CR once no such runs exist (not before the 180-day retention has passed). Open approval tasks created by the old gateway are converted to `kind=APPROVAL` so they show Approve / Decline.
- Backup/restore: older backups restore as before; the migration runs on the restored data at the next start (marker in `GeneralConfig`, like the seeders).

## Safety requirements (additions to CR-006 S1–S11)

| # | Requirement |
|---|-------------|
| S12 | The decision API is authorized on the server: only the assigned approver of the task (an ISM of the assessment, or the creator as fallback; any authenticated user, no role check) can decide, and only while he or she still may access the assessment; no decision by task status change; atomic claim so concurrent decisions have one winner; every decision is audited (who, when, comment, edits). An ADMIN/ISM who is not the approver cannot decide (cancel stays possible for ADMIN/ISM). |
| S12a | **Approval is not a permission** (D3): an approval by a creator or ISM never extends what the process owner may do; actions are rechecked against the owner at execution time (CR-006 S3). The approval task and the proposal are visible only to the approver (and ADMIN/ISM in the run log); the proposal contains only data of the artefact the approver may access. |
| S13 | Edited AI text is validated like any text (length, sanitising, no placeholders from the approver's input expanded with data the approver may not see); edits are limited to the text fields of the proposal; recipients, assignees, targets and links cannot be changed by the approver. |
| S14 | The AI sees only the selected context and the output **names/descriptions of the designer**; hostile designer text cannot cause an action outside the defined outputs; an AI answer can only reach outputs of that element. |
| S15 | Fan-out and error handling cannot exceed the limits: 100 steps per run (all paths), 10 outputs per AI decision, one execution per element per run, loop protection and rate limits as before. |
| S16 | A simulation has no side effects at all: no e-mail, no task, no status change, no approval task, no AI call unless the user asks for it, no stored run; it respects the permissions of the user who runs it and shows only data that user may see. |
| S17 | Migration is atomic per definition and idempotent (marker); a failing definition is left untouched and reported. |

## Acceptance criteria

- A condition, approval, action and AI decision show their outputs in the editor; an output can be connected to one element or left unconnected; the validator rejects a second connection from one output, unknown outputs, cycles and unreachable elements.
- An AI decision with three designer outputs: the prompt contains id, name and description of the three outputs; an answer choosing two of them starts exactly these two paths in definition order; an answer choosing none takes `none`; unknown ids, duplicate ids, extra fields or invalid JSON take `error` (or fail visibly when unconnected). A malicious answer and hostile output names cannot cause an action outside the outputs (unit tests).
- An approval of a run on an assessment creates an approval task for each ISM assigned to the assessment, or, when there is none, for its creator (when there is neither, the `error` output is taken); for a task-triggered run the artefact is the task's assessment. The task appears in *My tasks* (also for a creator who is an assessor) with Approve / Decline and no status select; **Approve** continues at `approved`, **Decline** with or without comment continues at `declined` with `{approval.comment}` available; setting the status of an open approval task by the status APIs is refused; a second decision gets 409; a user other than the approver gets 403.
- An e-mail element with *Let the AI write this text* and *Approval as task* asks the AI once, creates an approval task showing the full draft, the approver edits the body, approves, and the e-mail is sent with the **edited** text exactly once; the AI is not asked again; the run log shows drafted / edited / approved. With the switch off the mail is sent after the AI answer and the editor shows the warning.
- A status change to `CLOSED` behind no approval cannot be activated (validation) and is refused at run time.
- Declining an approval whose `declined` output is unconnected ends the path; the run is `SUCCEEDED`; cancelling a waiting run sets its approval tasks to `CANCELLED`.
- Two chosen outputs leading to the same element run it once (second arrival `SKIPPED`); one failing path with a connected `error` output continues there, without one the run ends `FAILED` after the other paths finished.
- The outline is gone (no `#peOutline`, no unused keys); a complete process (trigger → condition → AI decision with outputs → actions → approval) can be built, validated, simulated and activated with the keyboard only; the a11y suite (light and dark theme, five languages) has no new violations.
- The simulation shows the banner, the numbered taken path and the report: e-mails with recipients, subject and full text, tasks, status changes (from → to), approvals; the AI decision either with the real AI answer or the manually chosen outputs; both paths of an approval on request; nothing is created, sent or changed (test counts mails, tasks, status changes, runs, tasks before and after).
- Seeded processes behave identically after the upgrade; user definitions with the old AI decision / execution modes are converted on first start with a migration report; a run waiting for an approval at upgrade time can still be decided and completes.
- All new texts exist in the five languages; `MessageBundleConsistencyTest`, the i18n e2e checks and the existing Java/e2e suites pass (changed existing tests documented, none weakened).

## Out of scope

Parallel execution, join/synchronisation of paths, timers, escalation and reminders for approvals, a designer-chosen approver (approver is always derived from the artefact), manually created approval tasks, approval by e-mail link, per-recipient translation of e-mails, giving AI rationale to later elements, BPMN import/export, new assessment statuses.

## Work plan (todos for agents)

Rules for agents: as in CR-006 (pick the first open todo whose dependencies are `[x]`, mark `[~]` then `[x]`, one todo per commit `CR-010/C10-xx`, never weaken or delete an existing test – a test that must change gets the reason in its todo). Legend: `[ ]` open, `[~]` in progress, `[x]` done, `[!]` blocked, `[>]` moved. Record the Java and e2e baseline in C10-00 before the first production change.

### Phase 0 – Safety net and baseline

- [ ] **C10-00 Baseline and characterization.** Record the passing Java and e2e counts. Characterization tests for: approval gateway/decision flow (task creation, approve, reject, cancel, S11), AI decision parsing and execution in both modes, validator rules touched by this CR, the seeded processes' graphs, dry run report. Done when: green on unchanged code. Deps: –

### Phase 1 – Graph model v2 and migration

- [ ] **C10-10 Graph v2 and codec.** `GraphEdge.output`, outputs per node kind, AI decision `outputs` config, schema version 2, v1 read compatibility (`branch`/single edge), size limits. Deps: C10-00
- [ ] **C10-11 Validator.** Rules of section 1 (output rules, AI outputs, A2 `CLOSED` rule, no approver field, warnings), i18n error keys, unit test per rule. Deps: C10-10
- [ ] **C10-12 `ProcessGraphMigrator` and one-time migration.** Conversions of "Migration", marker in `GeneralConfig`, per-definition atomicity, report, seeded processes. Tests for each conversion, idempotency, failing definition. Deps: C10-11

### Phase 2 – Task kind, approval tasks and decision API

- [ ] **C10-20 Task kind and decision fields.** Columns/entity, defaults, backup/restore check, event exclusion (A5), conversion of existing approval tasks. Deps: C10-00
- [ ] **C10-21 Decision service and API.** `POST /api/tasks/{id}/decision`, atomic claim shared with the run-log approve/decline, status APIs refuse open approval tasks, delete refusal, cancel → `CANCELLED`, `SUPERSEDED` (A1), S12/S13 tests, concurrent decision test. Deps: C10-20
- [ ] **C10-22 Approval gateway v2.** Task with readable proposal, approver rule of D3 (ISM of the assessment, fallback creator, access check) in `ApprovalService`, one task per ISM, errors → `error`, `{approval.comment}`/`{approval.decidedBy}` placeholders. Deps: C10-21, C10-11

### Phase 3 – Engine with outputs and paths

- [ ] **C10-30 Interpreter with paths.** Output-based walk, several open paths, merge rule (A7), `error` handling, `declined` (A6), limits (S15), step output + `parentStepId`, resume per waiting step, legacy resume path for schema-1 waiting runs, restart recovery. Deps: C10-10, C10-22
- [ ] **C10-31 Actions on outputs.** E-mail, task, status changes return `next`/`error`; mode removed; `CLOSED` runtime rule. Existing action tests adapted. Deps: C10-30
- [ ] **C10-32 Run log API and page.** Tree of paths, output taken, decisions, AI drafted/edited/approved; approve/decline buttons call the shared decision code. Deps: C10-30

### Phase 4 – AI

- [ ] **C10-40 AI decision with outputs.** Prompt with outputs (id, name, description), `outputs[]` parser, fan-out start, `none`/`error`, approval as task for the choice. Tests: malicious/invalid answers, hostile names, none/one/several, AI unavailable. Deps: C10-30
- [ ] **C10-41 AI text on e-mail and task.** Instruction, context, language, text-only whitelist, AI notice, *Approval as task* with editable proposal and edit validation (S13), no second AI call after approval. Deps: C10-31, C10-22
- [ ] **C10-42 Approval task UI.** *My tasks* and task list: Approve / Decline, comment, editable AI text, proposal view, decided state, live-region announcements, keyboard and a11y. Deps: C10-21, C10-41

### Phase 5 – Simulation

- [ ] **C10-50 Simulation engine.** `DRY_RUN` through the new interpreter; structured, translated report entries (no English strings), AI mode and approval choices, "not executed" group, summary, S16 test (no side effects). Deps: C10-31, C10-40, C10-41
- [ ] **C10-51 Simulation UI.** Banner, options dialog, report, numbered taken path on the canvas (not by colour only). Deps: C10-50, C10-60

### Phase 6 – Editor

- [ ] **C10-60 Outputs on the canvas and in the properties panel.** Labelled ports, connection labels, "goes to" selects, "Add element after this output", AI outputs editor (add/rename/describe/reorder/delete), AI text and *Approval as task* sections, warnings; execution-mode selector and approver field removed (D3); the properties panel states who will approve ("the ISM of the assessment, otherwise its creator"). Deps: C10-11
- [ ] **C10-61 Remove the outline.** Card, JS, keys in five bundles, help text; keyboard path through the properties panel verified. Deps: C10-60

### Phase 7 – Tests, i18n, documentation, release

- [ ] **C10-70 i18n.** All keys in five bundles (report texts, outputs, approval task, AI text), `MessageBundleConsistencyTest`, `i18n-keys` e2e. Deps: C10-42, C10-51, C10-61
- [ ] **C10-71 e2e.** Adapt `process-editor.spec.ts` (builds without the outline: properties panel and keyboard), new specs: AI decision with several outputs (mock AI server), approval task Approve/Decline in *My tasks*, AI e-mail edited and approved, simulation report, migration of an old definition; extend `a11y.spec.ts`. Deps: C10-70
- [ ] **C10-72 Security review.** `com.govinc.process`, the decision API, edit handling, AI prompt with designer-defined outputs, simulation permissions, migration. Fix findings. Deps: C10-42, C10-51
- [ ] **C10-73 Documentation.** [security-processes.md](../../app/src/main/resources/static/docs/security-processes.md), [overview.md](../overview.md), a note in CR-006 pointing to this CR, release notes `release-notes-CR-010.md` (incl. the migration difference), `application.properties` comments. Deps: C10-71
- [ ] **C10-74 Final regression gate.** Full Java and e2e suites ≥ baseline + new tests, seeded processes unchanged, migration verified on a copy of a database with old definitions. Deps: C10-70…C10-73
