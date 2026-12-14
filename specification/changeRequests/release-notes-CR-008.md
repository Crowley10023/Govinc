# Release notes: CR-008 Update from sources, assessment ID, CIA, content translation, return for rework, task status

Date: 2026-12-10. Change request: [CR-008](CR-008-research-reference-cia-translation-review-tasks.md). Status: implemented (points 1, 2, 3, 5, 6, 8; point 4 needs no change, point 7 is [CR-009](CR-009-report-improvement.md)).

## What is new for users
- **Update from sources (point 1).** Upload up to 10 documents in one run and/or press **Check internet** (administrators and information security managers; needs an AI provider with *Supports web search*). For every control the AI gets the question **plus the current answer and comment** and returns a new answer, the **comment rewritten as an evolution** and a short log note that the server appends with a date (comment limit now 10 000 characters). Conflicting sources, low confidence, "not applicable" controls and controls edited meanwhile are never overwritten; web statements carry URLs. The result list has **Undo this run** (original answers and wording, available while the job result exists). Nothing about the documents is stored. The review table of CR-002 is replaced; the Excel round trip is unchanged.
- **Assessment ID (point 2).** The top bar of the assessment view shows `ID n` with a copy button; `{assessment.id}` is available in process and e-mail templates.
- **CIA protection needs (point 3).** Catalog switch *Enable CIA*; confidentiality / integrity / availability (low, medium, high, critical) set in one dialog, radar chart with text alternative and table, derived criticality, read-only in the direct view, level texts in the general configuration, create form block, macro presets and process conditions.
- **Content translation (point 5).** Catalog content (controls, domains, capabilities, maturity answers, catalog texts) is translated by the AI into the five UI languages, stored and checked against the source text (stale detection, manual edits are kept), shown in the direct view with a *Machine translated* marker and *Show original*. Catalog page **Translations** (coverage, edit, regenerate, delete), enabled content languages in the general configuration, translate a single interviewee comment on demand.
- **Return for rework (point 6).** Dedicated action with a required note and optional extension of the direct link; the note is shown on the details and as a banner in the direct view; **History** popup with the status steps. The mail to the interviewees is the seeded, changeable process **Assessment returned for rework**.
- **Task status on the landing page (point 8).** The status of a task is changed in *My tasks* (assigned user, administrators and information security managers); Done can be undone for a few seconds.

User help: [ai-update-from-sources](../../app/src/main/resources/static/docs/ai-update-from-sources.md), [cia-protection-needs](../../app/src/main/resources/static/docs/cia-protection-needs.md), [content-translation](../../app/src/main/resources/static/docs/content-translation.md), [return-for-rework](../../app/src/main/resources/static/docs/return-for-rework.md), [assessment-details](../../app/src/main/resources/static/docs/assessment-details.md), [security-processes](../../app/src/main/resources/static/docs/security-processes.md), [macros](../../app/src/main/resources/static/docs/macros.md).

## Upgrade notes
- **Database.** Migration step **1.6** widens the comment column of the control answers to 10 000 characters (`app.database.auto-migrate.target-version` is now 1.6; with auto-migration off, run the step from the database page). It was only tested with mocked JDBC, not on MariaDB. New tables and columns (`content_translations`, `assessment_status_history`, `ai_update_audit`, CIA columns, translation columns, marker columns) are created by the schema update.
- **AI runs write directly** (no review table) and only on `OPEN` assessments (the server now refuses other states with 409). Anthropic is now a real client for plain AI calls as well.
- **Web search** is off until an administrator ticks *Supports web search* on the provider; supported: OpenAI (Responses API) and Anthropic. Ollama and OpenAI-compatible providers do not support it.
- **Seeded process** "Assessment returned for rework" is created once per installation (not re-created when deleted or changed). Without a configured *External access URL* the variable `{assessment.directLink}` is empty.
- **Translation** needs a source language per catalog (set once in the catalog editor); nothing is translated before. New properties `app.translation.*` and `app.ai.import.*` (max files, limits, web search limits) with defaults.
- The translated-content static cache of the import helper is gone (stored translations are used instead).

## Quality
- Java: **1070 tests**, 0 failures, 0 skipped (918 after CR-007).
- e2e (dev-seed instance): full suite 191 passed, 2 skipped (environment-gated), 2 failures that were test timing problems (a navigation racing a page reload in `ai-flows.spec.ts`, fixed with a wait; a dialog test that passes on rerun). New specs: `landing-task-status`, `assessment-id-return-cia`, `ai-update-sources`, `content-translation`, with axe checks.
- Security review of the new code: no findings. Residual, accepted: prompt injection into the update prompts by whoever can edit comments or findings is limited by the write-back rules, citation requirement and undo; the task status endpoint tells a logged-in user whether a task id exists.

## Known limits
- No per-control return (use qualified feedback), no catalog recommendation from the classification, the CIA chart and translations are not yet in the PDF/Word reports (CR-009), the org-service Excel export is not translated.
- The daily web-search counter is kept in memory; there is no separate pages-per-run limit.
- Web search findings are public information that the interviewee has not confirmed; the information security manager checks them in the comment.
