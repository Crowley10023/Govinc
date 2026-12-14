# AI update from documents and the internet

Behaviour of the update run behind the button **Update from sources** of the assessment page. Introduced by [CR-008](../changeRequests/CR-008-research-reference-cia-translation-review-tasks.md)
point 1, it replaces the review table and the apply step of the document import of [CR-002](../changeRequests/CR-002-ai-document-import.md).
The Govinc Excel round trip is unchanged. User help: `static/docs/ai-update-from-sources.md`.

## Model

Documents and the internet are two **sources** of one pipeline (`SourceUpdateEngine`):

1. **Stage A (documents)** - every file (up to `app.ai.import.max-files`, total `app.ai.import.max-total-mb`) is extracted, chunked and
   analysed by `DocumentAnalyzer` (batches, retry, progress per file, cancel). Result: findings per control and source. The document text is
   dropped after each file. A Govinc Excel export is rejected inside a multi-file run.
2. **Stage B (compile)** - one call per batch of controls receives the control, the **current answer and current comment** and the findings
   of **all** sources of the run (documents), or - for "Check internet" - the control, the current state and the web search tool in the same
   call. It returns `answerId`, `confidence`, `conflict`, the complete rewritten `comment`, a short `logNote`, a `shortenedReason` and
   `sources` (URLs). Controls without a usable finding in any document (all "not covered") are not sent.
3. **Write-back** - `UpdateRules` decides, `AssessmentSourceUpdateStore` writes a control only when its stored answer and comment are still
   those the run read (concurrent-change guard), per control and in its own transaction.

Nothing about the sources is stored: no file, text, source record or origin flag. Only the answer and the comment remain.

## Rules (`UpdateRules`)

| Situation | Result |
|-----------|--------|
| Answer differs, no conflict, confidence >= `app.ai.import.confidence.high` (0.6) | answer written, previous answer named in the log note |
| Findings contradict each other (answered findings with different answers) or the AI reports a conflict | `CONFLICT`: answer unchanged, comment rewritten |
| Confidence below the threshold | answer unchanged, comment still updated |
| Not covered / nothing new (rewrite equals the current comment after whitespace normalisation or is its prefix, answer unchanged) | `UNCHANGED`, nothing written (idempotent) |
| Control "not applicable" | `SKIPPED` |
| Answer taken over from an org service | answer is never changed, comment can be |
| Rewrite empty | `REWRITE_REJECTED` (`EMPTY_REWRITE`) |
| Rewrite shorter than `app.ai.import.min-comment-ratio` (0.5) of the current comment and no `shortenedReason` | `REWRITE_REJECTED` (`TOO_SHORT`) |
| Placeholder `[person-n]` that was not sent | `REWRITE_REJECTED` (`UNKNOWN_PLACEHOLDER`) |
| Rewrite plus log block longer than 10 000 characters | one condense call; still too long: `REWRITE_REJECTED` (`TOO_LONG`) |
| Stored answer or comment changed since the run read it | `CHANGED_MEANWHILE`, nothing written |

The comment becomes `rewrite + blank line + heading + log note`. Heading: "Document analysis, yyyy-MM-dd:" or "Public information, not
confirmed by the interviewee, yyyy-MM-dd:" (bundle keys `srv.assessment.sources.*`, language of the user who started the run). The log note
is `Answer changed: old -> new.` (server) plus the AI note, at most `app.ai.import.max-comment-chars` characters, and for the internet the
source URLs on an extra line. The comment column of `AssessmentControlAnswer` is 10 000 characters (`COMMENT_MAX_LENGTH`); existing databases
are widened by schema step 1.6 (`DatabaseMigrationService.migrateTo_1_6`, `ALTER TABLE ... MODIFY COLUMN comment VARCHAR(10000)`),
because `ddl-auto=update` does not widen columns.

## Internet ("Check internet")

- **Rights:** ADMIN and ISM that may answer the assessment; others get 403. Status rule as the document run: only OPEN assessments.
- **Availability:** `OpenAIUtil.webSearchStatus()`: provider setting `supportsWebSearch=true` (default off) and an adapter for the provider
  type (OpenAI: Responses API with the `web_search` tool; Anthropic: Messages API with the `web_search_20250305` server tool). Ollama and
  OpenAI-compatible endpoints have no adapter; the button is disabled with the reason, there is no fallback to model memory.
- **Subject:** `POST /assessment/{id}/import/web` with `useOrgUnit`, `useAssessmentName` and `freeText` (single line, <= 200 characters). The
  server refuses a free text with an e-mail address or a known user / interviewee / org unit leader name (case-insensitive whole words, `PeopleDirectory`).
- **Data sent:** subject, per control name, detail, answer options, current answer and comment. Known names and all e-mail addresses in the
  comments are replaced by numbered placeholders and restored on write.
- **Grounding:** a control whose `sources` are not among the citations / retrieved pages the provider reported is dropped (`NO_CITATION`);
  an answer change needs such a source; text added to the comment must contain a verified URL, and every URL it contains must be verified or
  already in the old comment.
- **Limits:** `app.ai.import.web.searches-per-call`, `...max-searches-per-run`, `...max-searches-per-day` (per installation, in memory);
  controls that could not be searched are reported as failed (`LIMIT_RUN`, `LIMIT_DAY`).
- **Prompt injection:** documents, comments and web pages are delimited and declared data in every prompt; the server never trusts the output
  (all checks above run on the server).
- **Audit:** entity `AiUpdateAudit` and one log line per run (who, when, attributes, free text, provider, model, counts); no prompt, comment,
  document or page content in the application log.

## Result and undo

`GET /assessment/{id}/import/jobs/{jobId}` returns the progress per file and, when the run ends, the counts, notices and one entry per
control (`UNCHANGED`, `ANSWER_CHANGED`, `COMMENT_UPDATED`, `CONFLICT`, `SKIPPED`, `CHANGED_MEANWHILE`, `REWRITE_REJECTED`, `FAILED`) with the
log note and a reason code. `POST .../jobs/{jobId}/undo` restores the previous answer and comment of the written controls that were not edited
since. The undo data (previous wording) lives only in the job for `app.ai.import.job-ttl-minutes`. `POST /assessment/{id}/import/apply` of
CR-002 is kept for API compatibility; the UI does not use it.
