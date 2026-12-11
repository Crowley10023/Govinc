# Security processes - user help

Security processes let you describe in a graphical editor what should happen after an event, for example *when an assessment is
closed, send an e-mail to the team leader and create a follow-up task*. The feature is on by default and available to administrators
and information security managers under **Security Framework > Security processes**. It can be switched off completely with
`app.process.enabled=false`.

## Concepts

| Term | Meaning |
| --- | --- |
| Process | A named definition with a type (*General* or *Security catalog*, the latter only reacts to events of the assigned catalogs). |
| Version | Every change goes into a draft. Activating a draft makes it the active version; an active version cannot be edited, start a *New draft* instead. |
| Step | A box in the editor. Kinds: **Trigger**, **Condition**, **Action**, **AI decision**, **Approval**, **End**. |
| Run | One execution of a process for one assessment or task. The run log shows every step. |

### Steps

- **Trigger** - the event that starts the process: assessment status changed, task status changed, assessment created, or qualified
  feedback created. For status changes you can restrict *from* and *to* statuses (empty = every change).
  *Assessment created* fires once for every new assessment (create form, or one per organisation unit of a campaign); *qualified
  feedback created* fires when a rating is stored for the first time, not when it is changed or removed.
- **Condition** - up to 20 rules (status, catalog, organisation unit, answered share, **criticality and the CIA levels** of the assessment
  (*Low* to *Critical*; only for catalogs with CIA enabled, a level that is not set never matches, use *is one of* for "High or higher"),
  task status, task due in days) combined with AND / OR.
  Connect the **true** and the **false** branch to the next steps. There is no free-form expression.
- **Action** - send an e-mail, create a task, change the status of an assessment, change the status of a task. Texts can use
  placeholders such as `{assessment.name}` or `{task.link}`; the placeholder picker inserts them. Besides the name, link, status,
  catalog and organisation unit of the assessment there are `{assessment.id}` (the ID shown in the top bar of the assessment),
  `{assessment.directLink}` (the absolute external link; empty when there is none, it has expired or the *External access URL* is not
  configured) and `{trigger.note}` (the note of the status change, for example the reason of a return for rework). Recipients, assignees and targets
  are chosen from lists or taken from the event ("creator of the assessment", "team leader of the organisation unit" ...). A task can
  optionally name its *creator* (default: the process owner); if that user does not exist for the event, the step is skipped.
- **AI decision** - the AI receives the data you select and one instruction, and may only choose one of the outcomes you allow. It
  can write the free text of an e-mail or task. It can never change recipients, targets or links. The selected data is sent to the
  AI provider.
- **Approval** - the run waits until the approver agrees or declines.
- **End** - the run finishes.

### Execution mode

Actions and AI decisions are set to **Needs approval** by default: the run creates an approval task for the approver (default: the
owner of the process) and waits. Choose **Automatic** only for harmless steps; the editor warns about it. Closing an assessment
always needs an approval. Texts written by the AI are marked as AI generated in the e-mail or task and shown in full to the approver.

## Designing a process

1. **New process**: choose the type, enter a name (and catalogs for the catalog type). The editor opens.
2. Add steps with the buttons above the canvas. Drag a step to move it; drag from the dot on the right of a step onto another step to
   connect them. Click a connection to remove it. Mouse wheel with Ctrl zooms, dragging the background pans, *Auto-layout* arranges
   the steps, *Fit* shows everything.
3. Select a step to edit its properties on the right.
4. **Save** (Ctrl+S), **Validate** to see findings (click a finding to jump to its step), **Simulate** to run the draft on an existing
   assessment or task without sending, creating or changing anything (the AI is only asked when you tick the box).
5. **Activate** after confirming. **Deactivate** stops the process from reacting; runs in progress are not affected.

### Keyboard and screen readers

The *Outline* lists all steps; every step has "next step" selects (for a condition one for true and one for false), so a process can be
built without a mouse. On the canvas, Tab focuses a step, Alt + arrow keys move it (Shift for larger steps), Enter opens its
properties, Delete removes it (after a confirmation). Changes are announced in a live region.

## Run log

**Security processes > Run log** lists the runs with filters for process and status. *Details* shows each step with its input, result,
AI rationale and errors. A run waiting for approval can be approved or rejected by its approver, and cancelled by an administrator or
information security manager. The assessment details page has a **Process log** panel with the runs for this assessment and a link
to the run log. Processes cannot be started by hand; the former *Started manually* trigger is no longer supported: definitions that
still use it are reported as invalid ("Trigger no longer supported"), cannot be activated, and active ones were set to inactive. Old
runs started that way stay readable.

## The process "Assessment ready for review"

Every installation gets this process once, when the version with CR-007 first starts: when an assessment moves to **In review**
(internal *Ready for review*, status change or the direct view of an interviewee), the creator of the assessment gets a task
"Assessment ready for review: *name*" (and the usual new-task e-mail if the creator switched on *mail for new tasks*). Task title
and description are written in the language of the creator. An assessment without a creator is skipped (the run log shows a
*Skipped* step). The process is created as active and owned by the first administrator; without an administrator at that time it is
created *inactive* and must be activated by an administrator (a warning is logged). You can change, deactivate or delete it - it is
not created again. Replacing the task title or description in the editor turns the text into a fixed one (no longer translated).
Note: with `app.process.enabled=false`, the kill switch or a deactivated process, no review task is created any more.

## The process "Assessment returned for rework"

Every installation also gets this process once (same rules as above: created once, active and owned by the first administrator, or
inactive without one; it can be changed, deactivated or deleted and does not come back). Trigger: an assessment goes from **In review**
back to **Open** (the action *Return for rework* or the *Change status* dialog). Action: one e-mail to every external and every
internal interviewee of the assessment with the subject "Please revise: *name* (ID *n*)" and a text with the note of the reviewer, the
name of the reviewer and the direct link. Every recipient gets the text in his or her language (default language for external
interviewees and users without a stored language); replacing the subject or text in the editor turns it into a fixed text. Without a
valid direct link (none, expired, or no *External access URL* configured) the link line stays empty - use *Extend the direct link* in the
return dialog. With the process or the process feature switched off, the status still changes and the note is still shown in the
application, but **nobody is mailed**. The process "Assessment ready for review" is not changed by this.

## Safety nets

- **Kill switch:** Administration > General > *Stop all security processes* stops new runs, queued runs and resumed approvals at once.
- **Loop protection:** a status change made by a process does not start the same process again; chains are limited in depth and the
  number of runs per process, entity and hour is limited (`app.process.max-runs-per-entity-hour`).
- **Limits:** a process has at most 200 steps and 400 connections, 50 recipients per e-mail; a run ends as FAILED after
  `app.process.run-timeout-seconds`.
- **Retention:** runs older than `app.process.run-retention-days` are deleted nightly.
- E-mails go only to the users, roles and external interviewees named in the process and respect the allowed recipient domain of the e-mail settings.
  E-mail texts are not translated per recipient; the text you write is sent as written (the seeded process "Assessment returned for rework"
  ships texts in the five languages until you edit them).
