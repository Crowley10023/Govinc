# Release notes: CR-006 Security process editor

Date: 2026-12-05. The feature is **on by default** (product owner decision, 2026-12-05). `app.process.enabled=false` switches it off completely: no menu entry, the pages and the API answer 404, and no listener, scheduler or recovery does any work.

## What is new for users (feature on)
- **Security Framework > Security processes** (administrators and information security managers): a graphical editor for processes that react to events (assessment or task status changed, assessment created, qualified feedback created, started manually) and then send e-mails, create tasks, change statuses or ask an AI.
- Steps: trigger, condition (true / false branch), action, AI decision, approval, end. Texts use placeholders such as `{assessment.name}`.
- Safe by default: actions and AI decisions need an **approval**; the AI can only pick one of the outcomes you allow and can write free text, never recipients, targets or links. AI texts are marked as such and shown in full to the approver.
- Versions: edit a draft, validate, **simulate** on an existing assessment or task (nothing is sent or changed), activate, deactivate, start a new draft.
- Keyboard and screen reader operation through an outline with "next step" selects; WCAG 2.2 AA checked in the light and dark theme.
- **Run log** with step details and approve / reject / cancel; a **Processes** panel on the assessment details page (runs and manual start).
- **Kill switch** in Administration > General stops all new, queued and resumed runs at once.
- Five languages for all new texts (Czech and Spanish machine translated like CR-005, not reviewed by native speakers).

User help: [security-processes.md](../../app/src/main/resources/static/docs/security-processes.md).

## Behaviour-preserving refactoring
All assessment and task status changes now go through `AssessmentStatusTransitionService` and `GovernanceTaskService`, which publish events. Characterization tests were written first and pass unchanged.

## Settings
`app.process.enabled`, `app.process.run-retention-days` (180), `app.process.max-runs-per-entity-hour` (10), `app.process.run-timeout-seconds` (120).

## Quality
- Java: 773 tests (546 baseline + 227 new), all green. Security review of the backend (two medium findings fixed) and of the UI (no findings).
- e2e: new `process-editor.spec.ts` (9 tests: build by outline and keyboard, validate, simulate, activate, manual run and approval, kill switch, axe light / dark, five languages). With the feature on: 143 passed, 2 skipped. With the feature off (default): the 9 process tests are skipped and everything else passes. One existing, timing-dependent test (`dialogs-keyboard`, user picker tabs) was stabilised.

## Known limits
- E-mail texts are not translated per recipient.
- No e2e test for the AI approval path (covered by `ProcessAiIntegrationTest`).
- The triggers *assessment created* and *qualified feedback created* can be selected and activated, but no such event is published yet, so these processes never start (CR-006 PE-14, moved to CR-007 QS-25). Use *assessment status changed* or *manual* until then.
