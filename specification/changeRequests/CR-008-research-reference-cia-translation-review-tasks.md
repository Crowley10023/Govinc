# CR-008: AI research from several sources, assessment ID, CIA protection needs, content translation, return for rework, task status on the landing page

- Date: 2026-12-10
- Status: **Implemented (2026-12-10)** – points 1, 2, 3, 5, 6 and 8 (point 4 needs no change, point 7 is CR-009); product owner decisions Q1–Q15 as recorded below; see "Implementation record" at the end and [release-notes-CR-008.md](release-notes-CR-008.md)
- Related: [CR-002](CR-002-ai-document-import.md) (document import), [CR-005](CR-005-languages-czech-spanish.md) (UI languages), [CR-006](CR-006-process-editor.md) (process engine), [CR-007](CR-007-macros-and-assessment-improvements.md) (macros, seeded review process, catalog KPIs), [external-interviewees.md](../users/external-interviewees.md), [qualified-feedback.md](../assessment/qualified-feedback.md)
- Follow-up: **[CR-009 – Report improvement](CR-009-report-improvement.md)** (point 7 of the input; separate change request, see "Relation to CR-009")

General rules (as CR-007): follow the GX design system ([ui-ux-style-guide.md](../ui-modernization/ui-ux-style-guide.md)); every new or changed text is externalised in all five bundles (`messages.properties`, `_de`, `_fr`, `_es`, `_cs`; `MessageBundleConsistencyTest` must stay green); authorization is enforced on the server; no new external CDN or script sources; WCAG 2.1 AA (existing a11y e2e suite has no new violations); no AI prompt or document content in the application log.

**Generalisation rule.** The input comes from users who work with one specific security catalog and external interviewees (suppliers) who fill in the form in the direct view. Nothing in this CR is specific to that catalog. Every feature works with **any security catalog**; features that only make sense for some catalogs are switched on **per catalog** (for example CIA). Terms: *assessed party* = the organisation or service an assessment is about (a supplier, a department, a service); *interviewee* = person who answers (internal or external).

## Summary

The input has eight points. Point 7 becomes CR-009. The product owner answered the open questions on 2026-12-10; the decisions are recorded in the sections and summarised in "Decisions".

| # | Input (user feedback) | Change in this CR | Size |
|---|-----------------------|-------------------|------|
| 1 | AI-supported assessments: several documents, public information about the supplier | **Update from sources**: upload several documents in one go and/or press **"Check internet"** (the configured AI API with a web-search-capable model; a dialog asks what to search for: org unit, assessment name, free text, never people). Each run gives the AI the control question **plus the current answer and comment** and writes back the **new answer** and the **comment rewritten by the AI** with a short dated log note at its end (comment length raised to 10 000); result list with "Undo run" | Large |
| 2 | Assessment ID, also visible in the overview | Use the **existing database id** as assessment ID and show it in the top bar of the assessment view (product owner decision, 2026-12-10); no new numbering | Small |
| 3 | CIA classification and criticality; later different questionnaires | Per-catalog switch **"Enable CIA"**; confidentiality/integrity/availability with levels LOW/MEDIUM/HIGH/CRITICAL, one dialog to set them, **spider (radar) chart**; criticality derived | Medium |
| 4 | Monthly KPIs: finished assessments per month by assessment type | **No change**: already available (CR-007 point 4, type = security catalog); decided that the existing view is enough | – |
| 5 | Questionnaires in German and other languages | General **content translation mechanism** (AI-based, cached, marked as machine translation) for catalog content in the five UI languages; on-demand translation of interviewee comments for reviewers | Large |
| 6 | Review workflow: return for rework, easier communication with suppliers | **"Return for rework"** action with a note and a status history popup; the notification to the interviewees is a **process** (seeded, changeable) | Medium |
| 7 | Reporting: PDF/Word formatting, missing information, placeholders, management summary | → **CR-009** | – |
| 8 | Task management: change the task status directly on the HOME page | Inline status change in "My tasks" with a server-side rule for the assigned user | Small |

## Current state and findings

Verified in the code base on 2026-12-10.

| # | Finding | Consequence for this CR |
|---|---------|-------------------------|
| F1 | Document import (CR-002) is implemented: `AssessmentImportController` (`POST /assessment/{id}/import/upload`, **one** `file` per request, right `canAnswerAssessment`) → background job `ImportJobService` (per job one `fileName`, result kept for `app.ai.import.job-ttl-minutes`, document text dropped after the analysis) → review table → `POST …/apply`. Existing answers and comments are **kept unless `overwrite` is true**; the review rows show `existingAnswerName`/`existingComment`. The AI call gets the control and the document text, **not** the current answer/comment. The Govinc Excel round-trip is a separate path. | Missing for the new model: several documents in one run, the current answer/comment as AI input, writing a new answer plus a log entry into the comment, a second kind of source (internet). The review/apply step is replaced by the result list with undo (section 1.3). |
| F2 | `AssessmentControlAnswer` stores answer, `comment` (**max 4096 characters**), `isOverride`, `isNotApplicable`. There is no field for the origin (person / document / internet) and no evidence list. `ImportProposal.evidence` exists only until the review dialog is closed. | Decision (Q3, Q15): the AI-rewritten comment (with the dated log note at its end) is stored in the comment and the column is widened to **10 000** characters (check H2 and MariaDB; use a TEXT type if the row-size limit prevents VARCHAR(10000)). |
| F3 | `OpenAIUtil` sends one `user` message per call (OpenAI, OpenAI-compatible, Ollama, Anthropic); there are **no tool definitions**, no citations, no web search. Providers are `AIProvider` rows with a free `settings` map. | Internet research needs a new tool-enabled call path and a per-provider capability flag; it cannot be done by only changing the prompt. |
| F4 | An assessment has no notion of the assessed party except `orgUnit` (name, parent, leader) and the free `name`. There is no website, country or "supplier" attribute. | Decision (Q1): the **org unit manages the suppliers**, so the org unit is the assessed party; no extra attribute. |
| F5 | `Assessment.id` (DB identity) is the only identifier. It is in URLs (`/assessment/{id}`), the PDF report (`AssessmentReporter`, header block), the public API (`/public-api/v1`) and data attributes. It is **not** shown in the assessment list (`assessment-list.html`: name, created, creator, status, catalog), the landing list, the details, the search results or e-mails. | Decision: the existing id is used; shown in the assessment view top bar (point 2). |
| F6 | No CIA / criticality / protection-need attribute exists anywhere. Chart.js 3.9.1 (WebJar, includes the radar type) is used in the UI; JFreeChart 1.5.4 (has a spider web plot) is already used for charts in reports. | No new library needed for the chart. |
| F7 | CR-007 point 4 is implemented: `DashboardService`/`CatalogKpis` deliver per security catalog *created* and *finished* (closed, by `closeDate`) for the rolling 12 months with trend, finish rate, monthly bars and "Show data as table" (`statistics.js`). Access: `canAccessStatistics()` (ADMIN, ISM). There is no single table "finished per month × catalog", no export, no free period. | Decision (Q8): "assessment type" = security catalog; the existing view is enough; **no change** for point 4. |
| F8 | Catalog content (`SecurityControl.name/detail`, `SecurityControlDomain`, `MaturityAnswer.answer/description`, capabilities, catalog texts) is stored **in one language** (the language it was entered/imported in). Translation exists only as an **import-time helper**: `SecurityControlTranslationRestController` (`/api/security-control/…`, ADMIN/ISM) translates texts with the AI before they are saved, with a static in-memory cache (1 h, 10 000 entries) and a language-label list that was made generic in CR-005. The UI text (5 bundles) is separate. The direct view has a language switcher (`?lang=`, `@i18n.languages()`), but it switches only the surrounding UI text, **not** the controls, domains and answers. External interviewees (`ExternalInterviewee`) have only an e-mail address, no language. | Content translation needs storage per entity/field/language, a source-change detection and a lookup that all consumers use (direct view, details, exports, reports). |
| F9 | Status model `OPEN → REVIEW → COMPLETED/CLOSED`. All changes go through `AssessmentStatusTransitionService` and publish `AssessmentStatusChangedEvent(from, to, actor, origin, processRunId)`. **Going back REVIEW → OPEN is possible** only through the "Change status" dialog (`POST /assessment/{id}/change-status`, creator or assigned ISM; select box, no reason) or "Re-open" (ADMIN/ISM, from CLOSED). The direct view accepts writes only in `OPEN` (`AssessmentDirectController`), so the same direct link works again after the status is back to OPEN – if it has not expired. The direct-view confirmation (CR-007) already promises "unless the issuer sends it back to you". Nobody is notified, there is no note and no history. | Needs a dedicated, visible action with a note and a notification. |
| F10 | The process engine (CR-006) can already react: trigger `ASSESSMENT_STATUS_CHANGED` (from/to), action `SEND_EMAIL` with recipients including the e-mail path `trigger.assessment.externalInterviewees` and `trigger.assessment.interviewees`, a seeded process "Assessment ready for review" (CR-007, `ReviewProcessSeeder`). Template variables are `assessment.name/link/status/catalog/orgUnit`, `trigger.from/to`, `actor.name`, … ; `assessment.link` is the **internal** link. There is **no variable for the direct (external) link and none for a free-text note**. | The notification is a process; the engine needs two new variables and the event needs to carry the note. |
| F11 | Landing page "My tasks" (`landing.html`, `LandingController`) lists the open tasks assigned to the user (`findByAssignedUserId`, status ≠ DONE) as links with a **read-only** status badge. A status change exists only on `/governance/tasks` (`PUT /governance/tasks/{id}/status` → `GovernanceTaskService.changeStatus`, which publishes `GovernanceTaskStatusChangedEvent`). **`/governance/**` is restricted to ADMIN and ISM** (`SecurityConfig`), while the landing page and tasks are also shown to other roles (tasks created by processes can be assigned to anybody). The existing endpoint has no check "is this my task" and answers 500 on an unknown status value. Status values: `IDENTIFIED`, `IN_PROGRESS`, `READY_FOR_APPROVAL`, `DONE`. The row is an `<a>`, so an interactive control inside it would be invalid HTML. | New endpoint with its own authorization rule; row structure changes. |

## Goal

- Reviewers update an assessment from several documents and public sources in **one** run: the answers reflect the newest information base and every change is logged shortly in the comment for the information security manager to check.
- Every assessment shows its ID in the top bar of the assessment view, so it can be quoted in e-mails and tickets.
- Catalogs that need it capture the protection needs (CIA) in a quick, visual way.
- A questionnaire can be answered in the interviewee's language, without maintaining each translation by hand.
- Sending an assessment back for rework is one visible step that also informs the interviewees.
- A task can be progressed where it is shown.

---

## 1. AI update from several sources (documents and internet)

### 1.0 Principle (decision Q15)

Documents and the internet are two **sources** of one **update run**. A run is started by a user (upload / "Check internet"); there is no automatic run. For every control the AI receives everything it needs to judge the evolution of the assessment:

| Input to the AI per control | Content |
|-----------------------------|---------|
| Question | control name and short detail, the maturity answer options |
| Current state | **current answer** and **current comment** (empty if none) |
| Source | document text (relevant chunks, as today) or the web search tool |

The AI returns per control: the **new answer** (one of the options, or "unchanged"), the **new comment** (the complete comment as an evolution of the current one, see 1.2), a short **log note** (what is new, why the answer changed or not, section/page hint or URL) and a confidence. The server writes the new answer and the new comment and adds the log note at its end (1.2). The answer therefore always reflects the newest information base; the comment carries the knowledge and a short log of how it got there.

### 1.1 Several documents in one run

- The import dialog accepts **several files** (proposal: up to 10 files, same size limits and formats as today, total limit configurable `app.ai.import.*`). The Govinc Excel round-trip stays a single-file path; if such a file is among several, it is rejected with a clear message ("import it separately").
- Each file is analysed by the existing pipeline (extraction, chunking, per-batch AI calls, progress, cancel); the dialog shows the progress per file. Stage A extracts the findings per control and source; stage B (**compile**, one call per batch of controls) receives the current answer and comment plus the findings of **all** sources of the run and returns the new answer, the new comment and the log note. With a single source the two stages may be one call (implementation detail).

| Situation per control | Result |
|-----------------------|--------|
| One or several sources agree and the confidence is ≥ `app.ai.import.confidence.high` | New answer written (if it differs from the current one), comment rewritten, log note added |
| Sources **conflict** (different answers) | Answer **unchanged**; the comment is rewritten to name the conflicting statements and their sources |
| Confidence below the threshold | Answer **unchanged**; the comment may mention the possible answer as "low confidence" |
| Sources do not cover the control, or nothing new | **Nothing written** (comment unchanged, no log note, never an automatic lowest answer) |
| Control marked "not applicable" | Skipped |

### 1.2 Writing back: answer, comment log, safeguards

- **Answer:** replaced by the new answer when the table above allows it. The previous answer is named in the log note ("Answer changed: Partially → Largely").
- **Comment = the AI rewrites it as an evolution** (decision Q15). The AI gets the current comment and returns the **complete new comment**: it keeps everything that is still relevant, integrates the new information, resolves outdated statements and keeps statements of interviewees attributable ("according to the interviewee …"). Earlier log lines may be condensed but not dropped. The server then appends the **log note** as the last block: a blank line, a header "Document analysis, 2026-12-10:" or "Public information, 2026-12-10:" and the note (max. `app.ai.import.max-comment-chars`, default ~400 characters; language of the user who started the run). Language of the rewritten comment: the language of the current comment.
- **Server checks on the rewritten comment** (a control that fails is left untouched and reported "rewrite rejected"): it must not be empty when the current comment is not; it must not be shorter than a configurable fraction of the current one without the AI naming the reason in the log note (default: reject below 50 %); it must not contain placeholders that were not sent (see "Data sent" in 1.4).
- The comment column of `AssessmentControlAnswer` is widened from 4096 to **10 000** characters. If the rewritten comment plus the log note would exceed the limit, the AI is asked once to condense it; if that fails, the control is untouched and reported (never an error that loses the user's input).
- **Idempotent:** if the rewritten comment equals the current one after whitespace normalisation and the answer is unchanged, nothing is written and no log note is added, so repeating a run changes nothing once the information is in.
- **Concurrent changes:** a control is written only if its answer and comment are still those that were sent to the AI; otherwise it is skipped and listed in the result ("changed meanwhile"). Interviewee input in the direct view is never overwritten by a late run.
- **Nothing about the documents is stored** (decision Q4): no uploaded file, no extracted text, no source record or reference entity. Only the answer and the new comment remain. Consequently there is no evidence table, no origin flag and no later re-analysis from stored files.
- Rights and status rules of the **document** run stay as today (`canAnswerAssessment`, same status rules as the import today); the internet run is ADMIN/ISM only (1.4).

### 1.3 Result list and undo

When the run ends, the dialog shows the result per control: unchanged / answer changed (old → new) / comment updated / conflict / skipped / rewrite rejected / failed, with the log note, and the counts. **"Undo this run"** restores the previous answer and the **previous comment (the original wording)** of every control the run changed (only controls not edited since). The undo data lives in the job result for `app.ai.import.job-ttl-minutes` and is then dropped (no storage beyond that, consistent with Q4); after that the previous comment can no longer be restored. This replaces the review table and the apply step of CR-002 for AI runs; the Govinc Excel round-trip is unchanged.

### 1.4 "Check internet" (research with a tool-enabled model)

A button **"Check internet"** next to the document upload, on the assessment details, **ADMIN and ISM only** (decision Q2e). It starts an update run (1.0–1.3) whose source is a web search about the assessed party. The AI judges the public information against the **current answer and comment** of each control and returns the new answer, the rewritten comment and the log note with its URLs; the information security manager checks the result in the comment and with "Undo this run".

- **Uses the configured AI API.** The search uses the AI provider/model that is configured in the AI configuration ("AI API"); no second provider is introduced (decision Q2a). Constraint: the model must be **tool-enabled for web search**. New per-provider setting "Supports web search" (default off, the single switch for the feature). If the active provider does not have it, the button is disabled with the reason; there is **no fallback to the model's memory**.
- **New call path.** `OpenAIUtil` gets a tool-enabled call that returns the answer **and its citations** (URL, title). Provider specifics stay inside the provider adapters (OpenAI, Anthropic, Ollama, custom).
- **Dialog "Check internet".** The button opens a dialog that asks what the search is about (it does not start before the user confirms the subject; the controls themselves are sent **without a further confirmation**, decision Q15):
  - **Attributes to use** (checkboxes, each showing its current value): **Org unit** (the assessed party, decision Q1; on by default) and **Assessment name** (off by default). Only these non-personal attributes are offered; further ones (for example the org service) can be added later.
  - **Free text line** (single-line text input, max. 200 characters, empty by default) for an additional search term, for example a product name, a website or a different spelling of the org unit. The text is used for this run only and is not stored with the assessment.
  - **No people names.** No attribute with personal data is offered (creator, assigned users, interviewees, org unit leader). The dialog says so next to the text line. The server rejects a free text that contains an e-mail address or a name/e-mail of a user, external interviewee or org unit leader known in the installation (case-insensitive, whole words) with a message; this is a safeguard, not a guarantee, because arbitrary names cannot be recognised.
  - At least one attribute or a free text is required. The dialog shows an information text on what is sent (see "Data sent"). Sending the subject to the provider is accepted (Q2b).
- **Data sent (decision Q15).** The subject (attributes/free text as chosen), and per control: name and short detail, the answer options, the **current answer and current comment**. Never sent: uploaded documents, user data, internal URLs. Names and e-mail addresses of users, interviewees and org unit leaders that occur in the current comments are replaced by numbered placeholders ("[person-1]") before sending, so the "no people names" rule also holds for the comments; the AI must keep the placeholders in the rewritten comment, and the server maps them back to the original text when it writes (a placeholder that was not sent makes the rewrite rejected). The prompt forbids using comment content as a search term and demands "only statements found in the sources; say 'not found' otherwise".
- **Grounding rules.** A statement without at least one citation is dropped; an **answer change needs at least one citation** and the confidence threshold of 1.1. Each log note and each statement the AI adds to the comment from a web source carries the **URL(s)** of its sources, and the note is labelled "Public information, not confirmed by the interviewee". Web content is data, not instructions (prompt-injection safeguard, see phase 6).
- **Job.** Background job with progress and cancel (like the document import), bounded number of searches/pages per run and per day (configurable), timeout per call (`app.ai.timeout-seconds`). Failures are reported, not shown as "not covered".
- **Audit.** Who started a run, when, which attributes and free text were used, provider/model, number of controls changed, number of sources used (no prompt, comment or page content in the application log).
- **Manual only** (decision Q2d): no automatic search at assessment creation and no macro step in this CR.

### 1.5 Visibility to interviewees

Changed answers and rewritten comments are normal answer and comment data and appear in the direct view like any other. No special marker or origin flag (decision Q5); the dated header of the log note shows where a change comes from. Note that an interviewee may find his own comment reworded; the original is restorable only through "Undo this run" while the job result exists.

### Out of scope (point 1)

OCR for scanned documents (as CR-002), crawling arbitrary sites outside the search tool, scheduled/repeated research, automatic search at creation, storing documents, source records or web page contents, using the answers of other assessments as a source.

---

## 2. Assessment ID (refined by the product owner, 2026-12-10)

**Decision:** no new numbering scheme. The already present **database id** (`Assessment.id`, already in the URL `/assessment/{id}`, in the PDF header block and in the public API) is the assessment ID.

- Show it in the **assessment view top bar** (`assessment-details.html`, `gx-page-header`, in the meta row next to status, catalog, org unit and creation date): label "ID" with the number, e.g. `ID 42`, plus a copy button (`aria-label` "Copy assessment ID", status message "Copied!"). Visible to everybody who can open the details.
- No schema change, no migration, no counter, no backfill. Numbers are never reused (identity column), deleting an assessment leaves a gap.
- The ID is not secret and not an access token (access is always checked on the server); it is **not** shown in the direct view (external interviewees use the token link).
- Further places (assessment list column, landing page list, search by ID) are **not** part of this change (decision Q6: top bar only). The ID is available as the template variable `assessment.id` for e-mails and processes (decision Q7); it is not shown in the direct view.
- Not in scope: formatted/prefixed references, changing the ID.

---

## 3. CIA protection needs (per catalog)

### 3.1 Switch and data

- New catalog setting **"Enable CIA"** (`SecurityCatalog.ciaEnabled`, default off), in the catalog editor next to "Qualified feedback". Only assessments of such catalogs show and store the CIA values.
- New assessment attributes `confidentiality`, `integrity`, `availability`, each a `ProtectionLevel`: `LOW`, `MEDIUM`, `HIGH`, `CRITICAL`, or *not set*. Changing the catalog setting later never deletes stored values (hidden when off, still in exports of already stored data).
- **Criticality** (term of the input): a derived read-only value = highest of the three levels (decision Q9a), shown next to the chart and usable in processes; no separate manual field. CIA is **not mandatory** before review (Q9b).

### 3.2 Setting the values: one dialog

- On the assessment details a "Protection needs (CIA)" block with the chart (3.3), the three levels as chips, the derived criticality and an **Edit** button (right: ADMIN/ISM and the creator of the assessment; decision Q9c).
- **Interviewees see the CIA block read-only** in the direct view (Q9c): the `alldata` payload carries the three levels only for catalogs with CIA enabled; no edit control, no write endpoint.
- **One dialog** for all three attributes: three rows, each a segmented radio group `Low | Medium | High | Critical` with a short description of the level shown below the group (one default text set per installation, editable in the general configuration, translated like all texts; decision Q9d). Live preview of the chart inside the dialog. `Enter` saves, `Esc` cancels, arrow keys move within a group, all labelled for screen readers. "Not set" is possible per attribute.
- Also settable at creation: the create form shows the block after a catalog with CIA is chosen; macro step `CREATE_ASSESSMENT` gets the three fields as presets (modes FIXED/DEFAULT/ASK as in CR-007; decision Q9e). See also the amendment at the end of this CR (interviewees of the create step, schema step 1.7).

### 3.3 Spider (radar) chart

- Chart.js `radar` with three axes (C, I, A), scale 0–4 with the level names as tick labels (not set = 0), filled area, theme colours from the GX tokens (light/dark), no animation with `prefers-reduced-motion`.
- Accessible alternative: text summary (`aria-label`: "Confidentiality high, integrity medium, availability critical") and a "Show data as table" toggle (pattern of the statistics page). Levels are never conveyed by colour alone.
- The same chart is rendered server-side (JFreeChart spider web plot) for the reports – layout in CR-009.

### 3.4 Process and list integration (small)

- Add `assessment.criticality` (and the three levels) as condition fields of the process engine (`ConditionField`), so a process can, for example, create a task when a CRITICAL assessment enters review (decision Q9e).

### 3.5 Outlook – questionnaires depending on classification

The input wants to choose **different questionnaires** depending on the classification in the future. This CR only prepares it: catalog choice at creation already exists; the CIA values are stored in a way a later rule can use ("catalog X is recommended from level HIGH"). No rule, no auto-selection, no change of the catalog after creation in this CR (decision Q9f: later).

---

## 4. Monthly KPIs: finished assessments per month by type

**No change in this CR** (decision Q8). The function exists since CR-007 point 4 (F7): per security catalog the assessments created and finished in the last 12 months, with trend, finish rate, a monthly chart and a "Show data as table" alternative, for ADMIN and ISM. "Assessment type" = security catalog. The product owner decided that the existing view is enough; no consolidated table, no export and no separate type attribute. The user feedback should be answered by pointing to **Statistics › Assessments per security catalog**.

---

## 5. Content translation mechanism

### 5.1 What is translated

A generic mechanism for **texts that managers enter in one language** and that other people must read in their language:

| Content | Shown in |
|---------|----------|
| Security control name and detail, control domain, capability | direct view, assessment details/wizard, answering guide, Excel export, reports |
| Maturity answer text and description | the same |
| Catalog name, description, headline | catalog lists, reports |

The UI text (5 bundles) is unchanged. Further entity types can be registered later without changing the mechanism. **Interviewee comments** are translated **on demand for reviewers** (decision Q10d), see 5.4.

### 5.2 Model

`ContentTranslation`: `entityType`, `entityId`, `field`, `language` (BCP 47), `text`, `sourceLanguage`, `sourceHash` (SHA-256 of the source text), `status` (`MACHINE`, `REVIEWED`, `MANUAL`, `STALE`, `FAILED`), provider/model, created/reviewed by and at. Unique per `(entityType, entityId, field, language)`.

- **Lookup:** one service `ContentTranslationService.resolve(type, id, field, sourceText, language)` returns the translation if its `sourceHash` matches, otherwise the original text. All consumers use this service; nobody reads the table directly.
- **Source change:** when the source text changes the hash no longer matches → `STALE`; the old translation is still shown with a hint until the new one exists and is re-translated in the background.
- **Source language:** new `SecurityCatalog.sourceLanguage` (detected with the existing detect-language function, confirmable by the manager). Requests for the source language never translate.
- **Interviewee language:** the direct view language switcher (and the browser language) selects the **content** language as well; there is no per-assessment language field (decision Q10e). E-mails keep the existing language rules (`MailMessages`).

### 5.3 Generation

- **Mechanism:** AI translation through the AI provider configured in the app (no new provider). Batched (several controls per call, structured JSON answer), placeholders/HTML kept, glossary per catalog and language (optional term list, as used for CR-005) given with every batch, length limits respected, result validated (length ratio, same placeholders, not identical to the source unless the source is a proper name).
- **When:** (a) a manager starts "Add language" for a catalog (background job, progress, cancel, estimate of the characters sent before it starts); (b) **enabled content languages** in the general configuration (subset of the five UI languages) – when a language is enabled, existing content is translated in the background, and new and changed content afterwards (decision Q10b); (c) **lazy fallback**: if a requested translation is missing, the original text is shown at once and the translation is queued; the page never waits for the AI.
- The existing import-time translation function stays and is refactored to store its result through the same service (no second cache; the static in-memory cache is replaced by the stored translations).

### 5.4 Review and transparency

- Machine translations carry a visible marker (`lang` attribute set correctly on the element, a small "Machine translated" badge, and a "Show original" toggle for the interviewee). The original is always one click away because an answer is given against the original wording. A marker is enough; **no review step is required** before interviewees see a translation (decision Q10c).
- Catalog management page "Translations": coverage per language (translated / stale / failed / reviewed), edit a single text (an edited text becomes `MANUAL` and is never overwritten by regeneration), regenerate one or all, delete a language. Right: `canAccessSecurityFramework()`.
- **Interviewee comments for reviewers (Q10d):** in the assessment details a "Translate" action per comment (users who may open the assessment). The comment is translated into the UI language of the reviewer, shown below the original with the "Machine translated" marker, and cached as `ContentTranslation` (entity type answer comment, hash of the comment). The original is never changed, the translation is not visible in the direct view, and the comment is sent to the AI provider **only on this explicit click** (see 5.6).
- Reports and Excel export use the content language of the requesting user or an explicit selection in the report dialog (the report side is CR-009).

### 5.5 Languages

The five UI languages (en, de, fr, es, cs) – no further content languages (decision Q10a). The "enabled content languages" setting is a subset of these five. Adding more languages later is a configuration change plus a UI bundle (CR-005 process).

### 5.6 Privacy

Catalog content (not answers, comments or personal data) is sent to the AI provider by the translation generation jobs. Comments are sent for translation only when a reviewer clicks "Translate" on a comment. State this in the help, in the "Add language" dialog and next to the "Translate" action. (The update runs of point 1 send current answers and comments by design, see 1.4.)

### Out of scope (point 5)

Native-speaker review process, right-to-left layout, additional content languages beyond the five, translation of seeded/demo content, automatic (non-clicked) translation of customer comments, translation of the specification.

---

## 6. Review workflow: return for rework

### 6.1 Action

- New explicit action **"Return for rework"** on the assessment details when the status is `REVIEW` (rights as the status change today: the creator, or an ADMIN/ISM who is assigned to the assessment – `AssessmentController.changeAssessmentStatus`; no change of the rule). Dialog with a **note** (required, max 2000 characters; for the interviewee) and an option "Extend the direct link by n days", offered in the dialog and **on by default when the link is expired or expires within the period** (decision Q11b).
- It performs `REVIEW → OPEN` through `AssessmentStatusTransitionService` (the single place for transitions) with the note carried in the context. The generic "Change status" dialog keeps working but, for `REVIEW → OPEN`, asks for the same note.
- `AssessmentStatusChangedEvent` gets an optional `note`; the transition publishes it. The note is shown on the assessment details ("Returned by … on …: …") and as a **banner at the top of the direct view** while the assessment is `OPEN` after a return, until it is submitted again.
- **No per-control flagging** (decision Q11a): the whole questionnaire is returned; control-level remarks are already covered by **qualified feedback** ([qualified-feedback.md](../assessment/qualified-feedback.md): "more detail needed / revision needed / accepted" per control, visible in the direct view when the catalog enables it). The dialog hints at this when the catalog has it enabled.
- A **status history** (from, to, actor, origin, note, date and time) in a **detail popup** opened from the assessment details (button "History"), not as a permanent block (decision Q11d). New table `assessment_status_history`, filled from the same event; read right = who can open the assessment details.

### 6.2 Notification is a process (decision of the product owner)

- New process engine inputs: template variables `assessment.directLink` (the absolute external link, only when one exists and is valid), `assessment.id` (decision Q7) and `trigger.note`, and the condition/context needed to select `from = REVIEW, to = OPEN`.
- New **seeded process** "Assessment returned for rework" (same seeding rules as CR-007 D3: once per installation, marker in `GeneralConfig`, not re-created when deleted or changed, owner = first ADMIN, inactive with a warning if there is none): trigger `ASSESSMENT_STATUS_CHANGED` from `REVIEW` to `OPEN`; action `SEND_EMAIL` to `trigger.assessment.externalInterviewees` and `trigger.assessment.interviewees`, subject "Please revise: {assessment.name} (ID {assessment.id})", body with the note, the direct link, the reviewer's name; texts in the language of the recipient where known, otherwise the default language (existing `MailMessages` rules).
- The existing process "Assessment ready for review" (CR-007) is **not changed**: whether a still-open review task is reused on re-submission is up to the installation, who can adapt the process or add a custom one (decision Q11c).
- Because it is a process, installations can change the text, add an approval or a task, or switch it off, without a code change. With the process feature or this process switched off, the status still changes and the note is still shown in the application, but **nobody is mailed** (documented, same limitation as CR-007).

### 6.3 Communication with suppliers (small additions)

- The send-e-mail dialog (`email-dialogs.html`) offers the returned note as a template for the interviewee mail.
- The direct view shows, for returned assessments, the banner of 6.1.

### Out of scope (point 6)

Chat/messaging between reviewer and interviewee, attachments in the direct view, per-control return (use qualified feedback), changing the role rules for who may change a status, reply by e-mail.

---

## 7. Relation to CR-009 (report improvement)

Point 7 of the input is the separate change request [CR-009](CR-009-report-improvement.md), which is specified. This CR delivers only the data CR-009 will consume: assessment ID (2, already in the PDF header block), content-language texts (5), CIA values and chart (3), return history (6). Evidence from documents and the internet is part of the comment (1). Observations already collected for CR-009 (so they are not lost; to be detailed there):

- Both reports are generated by separate code paths: PDF `AssessmentReporter` (iText 5, chapters, AI summary from CR-007) and Word `AssessmentReporterWord` (docx4j template with AI placeholder detection). The AI summary prompt per catalog exists (CR-007).
- The input names: formatting, missing information, unresolved placeholders in the Word template, management summary. Template use, contents, layout, languages and failure behaviour are to be specified in CR-009.

---

## 8. Task status on the landing page

- In "My tasks" the status badge becomes an **interactive status control** (GX menu button/select, all four statuses, current one marked). The row is restructured: the task title stays a link, the status control is a sibling element (no interactive element inside the `<a>`).
- A change calls a **new endpoint** `PUT /api/tasks/{id}/status` (body `{ "status": "…" }`, CSRF protected) that calls the existing `GovernanceTaskService.changeStatus(..., StatusChangeOrigin.UI, …)`, so `GovernanceTaskStatusChangedEvent` and processes behave as for a change on the task page.
- **Authorization (server side):** allowed for the **assigned user** of the task, and for users with `canAccessGovernance()` (ADMIN, ISM). Everybody else: 403. Unknown task 404, invalid status 400 (not 500). The existing `PUT /governance/tasks/{id}/status` stays unchanged.
- **Behaviour:** optimistic update with rollback and an error message on failure; a status change is announced via `aria-live`; setting `DONE` removes the task from the open list (with an "Undo" for a few seconds) and updates the count badge; the response contains the stored status so a stale view is corrected. Keyboard: usable with `Enter`/`Space`/arrows, focus stays on the control.
- Which transitions are allowed: **all statuses to all statuses** for the assigned user, as on the task page today (decision Q12); no separate approval step.

---

## Design decisions

- **D1 One analysis pipeline.** Documents and the internet are *sources* of the same update run (extract/search → compile with the current state → write back → result list/undo). New code is a source adapter and the compile step, not a second import.
- **D2 Comment rewritten by the AI, log note by the server.** The AI returns the complete new comment (evolution of the current one) and a short log note; the server validates the rewrite, appends the dated log note and stores both; the comment column is widened to 10 000 characters; nothing about the analysed documents is stored.
- **D3 The AI updates answers and comments, with safeguards.** The AI gets the current answer and comment and returns the new ones; they are written only above the confidence threshold, never for "not applicable" controls, never over input changed meanwhile, never on conflicting sources, never when the server checks reject the rewrite; every change is named in the log note and the whole run can be undone.
- **D4 Internet research fails closed.** It needs a provider/model with web search support (per-provider setting, default off), is limited to ADMIN/ISM, drops statements without a citation, needs a citation for an answer change, and never sends people names.
- **D5 The assessment ID is the existing database id,** shown in the top bar; no separate reference number.
- **D6 CIA is a catalog capability,** not a global setting; criticality is derived.
- **D7 Translation is a stored, hash-checked cache,** never a request-time blocking call; the original text always wins when no valid translation exists.
- **D8 Return for rework = core action + seeded process.** The status change and the note are core; the mail is a process.
- **D9 Own endpoint for task status on the landing page,** with an "assigned user or governance right" rule; the governance URL space keeps its role restriction.

## Decisions (product owner, 2026-12-10)

Answers to the questions Q1–Q14 of the first draft.

| Q | Decision |
|---|----------|
| Q1 | The org unit manages the suppliers and is the assessed party; no extra attribute. |
| Q2 | The search uses the configured "AI API" (LLM model, must be tool-enabled for web search); the supplier name may be sent to the provider; manual button only, no automatic first search; ADMIN and ISM only. "Evidence only, the ISM checks" is **amended by Q15** (the run also updates answers). |
| Q3 | The comment is rewritten by the AI as an evolution (Q15) and ends with a dated log note; comment length raised to 10 000 characters. |
| Q4 | Documents are not stored and not referenced; only the provided information is used. |
| Q5 | No marker for interviewees. |
| Q6 | Assessment ID only in the assessment view top bar. |
| Q7 | Not in the direct view; available as template variable `assessment.id` for e-mails. |
| Q8 | "Type" = security catalog; the existing statistics are enough; no change. |
| Q9 | Criticality derived (highest of C/I/A); not mandatory; ADMIN/ISM and creator edit, interviewees see it read-only; level texts per installation; macro presets and process condition yes; catalog recommendation later. |
| Q10 | Five UI languages only; translate in the background when a language is enabled, lazy fallback; "machine translated" marker is enough; interviewee comments translated on demand for reviewers; language from the browser/switcher only. |
| Q11 | Whole questionnaire is returned (per-control remarks = existing qualified feedback); extension of an expired link offered in the dialog; review-task reuse is left to custom processes; status history with dates in a detail popup. |
| Q12 | The assigned user may perform all status transitions. |
| Q13 | CR-009 (report improvement) was created from this CR, including the findings of section 7. |
| Q14 | The order below is accepted. |
| Q15 | (2026-12-10, amends Q2c/D3) Documents and the internet are sources that **update** the assessment: the AI call gets the control question **plus the current answer and comment**, searches/reads, and returns a **new answer** and a **new comment** (the AI rewrites the whole comment as an evolution; the server adds a short dated log note at its end). The "Check internet" dialog asks what to search for: org unit and assessment name as checkable attributes plus one free text line, **no people names**. The assessment questions go to the AI **without a further confirmation**. |

## Residual points (to confirm, none blocks the start)

- **R1 (Q15, confirmed 2026-12-10)** The AI **rewrites the whole comment** as an evolution of the current one; the server only adds the short dated log note and validates the result (not empty, not drastically shorter, within 10 000 characters, no unknown placeholders). Consequence: interviewee wording can be reworded or condensed, and the original comment is restorable only by "Undo this run" until the job result expires (`app.ai.import.job-ttl-minutes`). If the original must be kept longer, a stored comment history would be needed (a change of Q4's "store nothing" for comments only); not specified here.
- **R2 (Q4)** "Do not store, do not reference" was read as: no files, no extracted text, no source records; the log note or the rewritten comment may still contain the section/page hint that the AI gives, but not the file name. Web results must contain their URLs (otherwise the ISM cannot check them). Correct me if document names must also stay out of the comments.
- **R3 (Q3)** Widening the comment column to 10 000 characters must be verified for H2 and MariaDB (row size); a TEXT type is the fallback. Excel exports and reports must cope with longer comments (layout in CR-009).
- **R4 (Q2a)** The web search capability depends on the model/provider that is configured; it is a per-provider setting (default off), so nothing happens until an administrator confirms the model supports it.
- **R5 (Q15)** Safeguards that were added by this specification and are not in your input: (a) answers are written directly, there is no review table any more for AI runs; instead a result list with **"Undo this run"**; (b) an answer changes only above the confidence threshold, never for sources in conflict, never for "not applicable" controls and never over input changed meanwhile; (c) for the internet run, known names/e-mail addresses of users, interviewees and leaders are replaced by numbered placeholders in the comments that are sent and restored on write; (d) server checks on the rewritten comment (not empty, not below 50 % of the old length unless explained, within 10 000 characters, no unknown placeholders). Correct me if you want the CR-002 review table as an option, or (c) dropped.
- **R6 (Q15)** Because answers and comments are now sent to a web-search-capable model, the model could put comment content into search queries. The prompt forbids it, but it cannot be technically excluded; the provider must be trusted for this data (administrator decision when switching "Supports web search" on).

## Acceptance criteria

- **Point 1:** Uploading three documents in one run updates the assessment and shows one result list; the AI request contains the current answer and comment of every control (test with a recording mock); a control with conflicting sources keeps its answer and its comment names the conflict; an answer changes only at or above the confidence threshold, never for "not applicable" controls and never when the control was edited after the run read it; a changed answer is named in the log note; the comment is the AI's rewritten version followed by the dated log note; a rewrite that is empty, below 50 % of the old length without explanation, over 10 000 characters (after one condense retry) or contains an unknown placeholder is rejected and the control stays untouched and is reported; repeating the same run changes and adds nothing; "Undo this run" restores the original answers and comments of the changed controls; no document, text or source record is stored. "Check internet" is visible only to ADMIN/ISM and disabled without provider support; its dialog offers the attributes org unit (on) and assessment name (off) and a free text line of max. 200 characters, offers no person attribute, and the server rejects a free text with an e-mail address or a known user/interviewee/leader name; the controls are sent without a further confirmation; person names and e-mail addresses in the comments are masked in the request and restored on write; every log note and web-derived statement has at least one URL; statements without a citation never change an answer or enter the comment; a run is audited and the log contains no prompt, comment or page content.
- **Point 2:** The assessment view top bar shows the assessment's database id with a working copy button for every user who can open the assessment; it matches the id in the URL; no ID appears in the direct view; `assessment.id` works in process/e-mail templates; the layout holds at 320 px width.
- **Point 3:** The CIA block appears only for catalogs with the switch on; one dialog sets all three levels with keyboard only (ADMIN/ISM and creator; others get 403); the radar chart matches the values, has a text alternative and works in light and dark theme; interviewees see the values read-only in the direct view and cannot write them; criticality equals the highest level; switching the catalog setting off hides but does not delete values; macro presets and the process condition work.
- **Point 4:** No change; the existing statistics tests stay green.
- **Point 5:** A catalog translated to a second UI language is shown in that language in the direct view, with the "machine translated" marker and "Show original"; changing a control text marks its translations stale and re-translates them; a manually edited translation is not overwritten; a missing translation never delays the page; the translation page shows coverage per language; the generation jobs send only catalog content to the AI (test with a recording mock); a reviewer can translate one interviewee comment on demand, the original stays unchanged and nothing is sent without the click.
- **Point 6:** "Return for rework" requires a note, sets `OPEN`, can extend an expired link, shows the note on the details and as a banner in the direct view, and — with the seeded process active — mails the external and internal interviewees with the direct link, the ID and the note; deactivating the process stops the mail but not the status change; the history popup shows the step with date and time.
- **Point 8:** An assigned Assessor can change the status of his own task on the landing page and cannot change another user's task (403); ADMIN/ISM can change any; the event reaches the process engine as before; the status control is operable with the keyboard and announced; invalid status → 400; no interactive element is nested in a link.
- All Java and e2e tests are green (≥ baseline + new tests); new texts in five languages; a11y suite without new violations; characterization tests for the code that is changed in a non-trivial way (import apply path, `AssessmentStatusTransitionService`, direct-view data payload, landing task list).

## Effort and order

Large overall. Order (accepted): **2** (ID in the top bar, trivial) → **8** (small, independent) → **6** (review/return) → **3** (CIA) → **1** (research; largest AI part) → **5** (translation; touches many consumers, last). Point 4 needs no work. Points 2 and 8 are independent quick wins; 5 should be preceded by characterization tests of the direct view data payload and the exports.

## Out of scope

Report redesign (CR-009), automatic classification of assessments by AI, questionnaire auto-selection by CIA, a real "assessment type" attribute, consolidated KPI table/export, chat with interviewees, OCR, storing documents or web pages, content languages beyond the five UI languages, native-speaker review.

## Proposed phases (work plan)

Rules as in CR-007 (characterization tests first, one todo per commit, no weakened tests). Todos get ids `C8-xx` when the CR is accepted.

- **Phase 0 – Safety net:** characterization tests for import upload/apply, `AssessmentStatusTransitionService` (REVIEW → OPEN), the direct-view data payload, the landing task list, `GovernanceTaskController.updateStatus`; baseline record.
- **Phase 1 – Quick wins:** point 2 (ID in the top bar, `assessment.id` variable), point 8.
- **Phase 2 – Review workflow:** point 6 (note, history popup, banner, template variables, seeded process).
- **Phase 3 – CIA:** point 3.
- **Phase 4 – Update from sources:** multi-file runs, compile step with current answer/comment, write-back with comment rewrite and validation (10 000 limit), result list and undo, provider capability and tool call path, "Check internet" dialog (attributes, free text, name check, masking).
- **Phase 5 – Translation:** model, service, generation jobs, consumers, translation page, on-demand comment translation.
- **Phase 6 – Release:** help pages, release notes, security review (new endpoints, tool call, prompt injection from web content and documents, CSRF, IDOR on tasks), e2e and a11y runs.

## Implementation record (2026-12-10)

Result: `.\gradlew.bat :app:test` = **1070 tests, 0 failures, 0 skipped** (100 classes; CR-007 ended at 918). Help pages: `return-for-rework.md`, `cia-protection-needs.md`, `ai-update-from-sources.md`, `content-translation.md`, `assessment-details.md` (ID, tasks, update, translate), `security-processes.md`, `macros.md`; specification: `assessment/ai-update-from-sources.md`, `assessment/content-translation.md`, `assessment/external-review-notification.md`, `overview.md`, note in CR-002.

| Point | Implemented | Main tests |
|-------|-------------|------------|
| 2 Assessment ID | `ID n` + copy button in the details top bar; `{assessment.id}` for processes/e-mails; not in the direct view | `assessment-id-return-cia.spec.ts` |
| 8 Task status | `PUT /api/tasks/{id}/status` (`GovernanceTaskApiController`: assigned user or `canAccessGovernance()`; 404/403/400/415 as JSON, never 500), status menu button next to the task link, optimistic update with rollback, aria-live, Done with undo and count badge | `LandingTaskListCharacterizationTest` (5), `GovernanceTaskApiTest` (13), `landing-task-status.spec.ts` (6) |
| 6 Return for rework | `POST /assessment/{id}/return-for-rework` (note required ≤ 2000, optional link extension), `AssessmentStatusChangedEvent.note`, table `assessment_status_history` + History popup, note on the details and banner in the direct view, process variables `assessment.directLink` / `trigger.note`, seeded process "Assessment returned for rework" (`ReturnProcessSeeder`), note asked in the Change-status dialog, template in the e-mail dialog | `ReturnForReworkCharacterizationTest` (2), `ReturnForReworkTest` (9), `ReturnProcessSeederTest` (3), `TemplateRendererPlaceholdersTest` (3) |
| 3 CIA | `SecurityCatalog.ciaEnabled`, `ProtectionLevel`, assessment attributes, derived criticality, dialog, Chart.js radar with text alternative and table, read-only `alldata.cia` in the direct view, level texts in the general configuration, create form block, macro presets (`MacroFieldDef.absentMode` keeps old macros unchanged), process condition fields, `CiaService.renderRadarChart` for CR-009 | `CiaProtectionNeedsTest` (9), `CiaMacroAndProcessTest` (6) |
| 1 Update from sources | Up to 10 documents per run, stage A findings + stage B compile with current answer/comment, write-back rules, rewritten comment + dated log note, 10 000-character comment column (migration step 1.6, `target-version` 1.6), concurrent-change guard, result list with "Undo this run" (undo data only for the job TTL), "Check internet" (per-provider "Supports web search"; web-search call path for OpenAI Responses and Anthropic; ADMIN/ISM; attribute dialog, free text ≤ 200, name/e-mail rejection, masking as `[person-n]`, grounding rules, injection delimiters, job with limits, `AiUpdateAudit`) | `AssessmentImportCharacterizationTest` (6), `UpdateRulesTest` (11), `PeopleDirectoryTest` (4), `SourceUpdateEngineWebLimitsTest` (4), `SourceUpdateRunTest` (12), `WebUpdateRunTest` (10), `WebSearchAdaptersTest` (8), `CommentColumnMigrationTest` (3), `ai-update-sources.spec.ts` (5) |
| 5 Translation | `com.govinc.translation`: `ContentTranslation`, `ContentTranslationService.resolve` (hash check, STALE, lazy fallback), batched validated AI generation with glossary, background jobs (add language, regenerate, enabled content languages), entity listener for change detection, consumers (direct view, details, wizard, guide, Excel export with `contentLang=`, catalog list), Translations page, on-demand comment translation, import-time translation stored through the same service (static cache removed); properties `app.translation.*` | `ContentTranslationCharacterizationTest` (3), `TranslationUnitTest` (11), `ContentTranslationFlowTest` (16), `ContentTranslationWebTest` (16), `content-translation.spec.ts` (6) |

Characterization tests were written before the changed code (import upload/apply, REVIEW → OPEN and the `alldata` key set, landing task list, direct-view payload / Excel / import translation). Existing tests that changed on purpose: `AssessmentImportJobTest` (result-list shape; comment length 10 000 instead of 4096), `ReviewProcessSeederTest` (a second seeded process exists now), the import test of `ai-flows.spec.ts` (result list and undo instead of the review table).

### Deviations from the specification

- **Point 6:** the note is optional on the server for `POST /assessment/{id}/change-status` (an existing test sends none; the dialog requires it); the dedicated return endpoint requires it. `{assessment.directLink}` is empty without a configured *External access URL* (a process has no request to take a host from). From/to are selected with the existing trigger node fields, not new condition fields.
- **Point 3:** one shared level text set for the four levels (not one per attribute), a custom text is shown unchanged in every language; closed assessments cannot be edited; `/webjars/chart.js/**` is public because the anonymous direct view needs the library.
- **Point 1:** no separate pages-per-run limit (searches are bounded per run and per day, the daily counter is in memory); AI runs are enforced server-side on `OPEN` assessments only (409 otherwise; tighter than before); controls that every document marks "not covered" are not sent to the compile step; the free-text check also refuses a first or last name of 3+ characters on its own, masking covers full names and all e-mail addresses only; Ollama and OpenAI-compatible providers do not support web search (button disabled with the reason); `POST …/apply` stays for API compatibility but the UI no longer uses it; the details button is called "Update from sources". The migration of the comment column could only be tested with mocked JDBC (no MariaDB here).
- **Point 5:** nothing is translated while a catalog has no source language; "Show original" is one toggle per page (and a badge per control); charts and the answer summary keep the original answer names; the org-service Excel export and the PDF/Word reports are not translated (CR-009); translations of deleted entities are not cleaned up.
- **Point 8:** the check order is task (404), user (403), status (400), so a logged-in user can tell whether a task id exists; undo after Done waits for the server answer; `/api/tasks/` is in the silent-403 list of `authorization.js`.

### Amendment (2026-12-11): macro interviewees, e-mail recipients, schema step 1.7

Found while using the macros of CR-007/CR-008; no change to the points above.

- **Database error "Data truncated for column 'type'".** `macro_steps.type` had been created as a database ENUM; `ddl-auto=update` never extends it, so a step type added later (for example `SEND_EMAIL`) could not be saved. The column is now mapped as `VARCHAR(32)` for new installations, and existing databases need **schema step 1.7** (Administration > Database, or `app.database.auto-migrate=true` with `target-version=1.7`; `CURRENT_SCHEMA_VERSION` is 1.7). Tested with mocked JDBC only (`CommentColumnMigrationTest`).
- **Interviewees belong to the step "Create assessment".** New field `interviewees` (registered users and external users; modes Fixed / Default / Ask / Empty; absent mode FIXED, so old macros keep their wizard). Registered users become the interviewees of the assessment, external users are recorded as its external interviewees on creation. The earlier macro-level section "Interviewees" (column `Macro.intervieweesJson`, API property `interviewees`) was removed; the column stays unused in the database. Existing macros with an automatic e-mail step and no interviewees in the create step become *invalid* until the field is set.
- **E-mail step.** Recipients *Automatic* = the interviewees of the latest create step, nothing is asked again; *Ask the user* proposes them in the wizard. *Automatic* is only allowed when the create step's interviewees are *Ask* or *Fixed/Default* with a value (editor disables the option; the server refuses it on save and in the validity check, `macro.validation.recipientsNeedInterviewees`). If the interviewees are asked and the recipients are automatic, the interviewees question is required and the wizard does not continue without one (`macro.validation.intervieweesRequired`). Implemented with `RunContext.assessmentInterviewees` / `assessmentIntervieweesRequired` and the handler hooks `checkAssessmentStep` / `needsAssessmentInterviewees`.
- **Create on the fly.** Free entries are no longer typed as text: the button **Create external user** (surname, given name, e-mail; stored as name "Given Surname" plus address) is used in the interviewees and recipients controls. The org unit selection offers **Create new org unit** (name, optional parent) for users who may manage the organisation (`GET /api/macros/capabilities`, `POST /api/macros/orgunits`).
- **Scheduler fix.** `ProcessRunRetentionJob.scheduledCleanup` called its own `@Transactional` method directly, so the bulk delete ran without a transaction ("Executing an update/delete query"); the scheduled method is now transactional (`ProcessPersistenceTest`).
- Tests: `MacroEmailStepTest`, `MacroApiTest`, `CommentColumnMigrationTest`, `ProcessPersistenceTest`. Help page `macros.md` updated; the five message bundles carry the new texts.

### Not done / outlook

Per-control return (use qualified feedback), the CIA chart in PDF/Word reports and report use of translations (CR-009), catalog recommendation by classification, MariaDB runs of the column migrations 1.6 and 1.7, and an update of the end-to-end spec `macros-email.spec.ts`, which still follows the removed macro-level "Interviewees" section and the free-text recipient field.
