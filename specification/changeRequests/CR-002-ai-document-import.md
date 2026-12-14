# CR-002: Assessment details, import from document (AI) – improve coverage and comments

- Date: 2026-11-26
- Status: Implemented (2026-11-26)
- Related: [qualified-feedback.md](../assessment/qualified-feedback.md)
- Update (CR-008 point 1): the review table and the apply step described below were replaced by direct write-back with a result list and "Undo this run", several documents per run and an internet source; see [ai-update-from-sources.md](../assessment/ai-update-from-sources.md). Stage A (this CR) is unchanged.

General rules: follow the GX design system; every new text is externalised in `messages.properties`, `messages_de.properties` and `messages_fr.properties`; authorization is enforced on the server.

## Current state and findings

Flow: [AssessmentImportController](../../app/src/main/java/com/govinc/assessment/AssessmentImportController.java) `POST /assessment/{id}/import/upload` goes to [AssessmentImportService](../../app/src/main/java/com/govinc/assessment/AssessmentImportService.java). A Govinc Excel export is re-imported verbatim; every other file (PDF, DOCX, DOC, XLSX, TXT, MD, CSV) is converted to text and sent to the AI in batches of 10 controls.

The reported result (13% of the questions answered) is **not good enough**. Analysis of the code shows the number is mostly caused by the implementation, not by the content of the document:

| # | Finding | Effect |
|---|---------|--------|
| 1 | The extracted text is cut to `MAX_AI_TEXT_CHARS = 14,000` characters (about 3,500 tokens). Anything after the first ~5 pages is never seen by the AI. | Largest cause. Controls covered later in the document stay unanswered. The user is not told. |
| 2 | The prompt tells the AI to return `answerId = null` below confidence 0.5, and the service drops every answer below `MIN_CONFIDENCE = 0.5`. | Cautious answers are discarded; the user sees "not answered" instead of a reviewable suggestion. |
| 3 | The prompt allows an empty comment when the document gives no direct statement ("do NOT invent a rationale"). | Many rows have no comment even where the document is relevant. |
| 4 | The whole (truncated) document is repeated in every batch of 10 controls. | A 160-control catalog means 16 calls with identical context; cost and latency are high and block using larger context. |
| 5 | Control details are cut to 240 characters in the prompt. | Less context for matching. |
| 6 | If a batch fails (AI error, invalid JSON), `fallbackProposals` silently returns "not answered" rows. | Failures look like "document had no evidence". |
| 7 | Batches run sequentially inside one HTTP request with a 120 s timeout per call. | Long waits, request timeouts for big catalogs, no progress. |
| 8 | The `evidence` field of `Proposal` exists but is never filled. | The reviewer cannot see why an answer was proposed. |
| 9 | `OpenAIUtil.askAI` prints the full prompt and response to `System.out`. | Customer document content ends up in logs; gets worse with larger prompts. |

## Goal

Every uploaded document (PDF, Word, text, Excel that is not a Govinc export, etc.) is interpreted by the AI, and every security control is filled as well as the document allows: a proposed maturity answer where the document supports one, and always a comment based on the document (or an explicit statement that the document does not cover the control). The user reviews and applies the result as today.

## Requirements

### B1. Use the whole document

- Remove the hard 14,000 character cut-off. Extract the full text, including tables, headers/footers and text in Excel sheets; keep headings as structure markers.
- If the document fits the configured model context, send it complete. Otherwise split it into overlapping chunks along headings/paragraphs and select the relevant chunks per control batch (keyword/BM25 ranking at minimum; embeddings if the active provider supports them). Context window and chunk size are configurable (`app.ai.*`), not hard-coded.
- Optionally run a first pass that produces a short outline of the document (topics per section) which is added to every batch prompt.
- Show a notice when the document had to be shortened or could not be analysed completely. Silent truncation is not allowed.

### B2. Fill answers as well as possible

- Keep the confidence the AI reports, but change the handling: confidence >= 0.6 is proposed and pre-selected; 0.3 to 0.6 is proposed but marked "low confidence" and not pre-selected; below 0.3 no answer is proposed. Thresholds are configurable.
- The prompt must ask for the best-fitting answer whenever the document contains any relevant statement, including partial or indirect evidence, and explain how the answer scale maps to the evidence (use the answer descriptions of the maturity model).
- Never auto-select the lowest ("not implemented") answer just because the document is silent: absence of evidence stays "not answered", with a comment that says so.
- Existing answers and comments are not overwritten unless the user chooses to (default: only fill empty controls; the apply step shows what would be replaced).

### B3. Comments are always based on the document

- Each proposal contains a comment of up to about 400 characters in the language of the user interface (or the assessment language, if one is defined), summarising what the document says about the control, with a source reference (section title or page, and a short quote where useful). This is also stored in `Proposal.evidence` and shown in the review table.
- If the document does not cover the control, the comment states this explicitly (for example "Not addressed in the document") instead of being empty. The user can decide in the review dialog whether such comments are applied; default is to apply them only together with an answer.
- The model must not invent facts: statements must be traceable to the document text. Validation: reject or flag comments whose quote does not occur in the document.
- Check the maximum comment length in the persistence layer and truncate with an ellipsis rather than failing.

### B4. Robust processing

- Process batches in parallel with a bounded pool, retry a failed batch once (smaller batch size on retry), and report the number of controls that could not be analysed. Do not turn failures into silent "not answered" rows.
- Run the analysis as a background job with progress (the assessment SSE channel exists) instead of one blocking request; the dialog shows progress and can be cancelled. Respect the `app.ai.timeout-seconds` setting per call.
- Keep the Govinc Excel round-trip path unchanged.

### B5. Review dialog and result report

- The result summary shows: controls total, answered (high / low confidence), comment only, not covered, failed, and how much of the document was analysed (characters or pages).
- The review table gets a confidence column, the evidence/comment text, a filter (all / needs review / not covered) and select-all per confidence group.
- The coverage figure (the former 13%) is reported in the same way so the user can judge whether low coverage comes from the document or from a processing problem.

### B6. Privacy and logging

- Remove the `System.out` dumps of prompts and responses in `OpenAIUtil` (use debug-level logging without document content). Document text is only sent to the configured provider and is not persisted beyond the response cache; the prompt cache must not retain full documents longer than necessary (review `cacheResponse`). This can be done immediately as a quick win.

## Acceptance criteria

- A benchmark document set is defined (at least: a long Word policy of 30+ pages, a PDF with tables, a short text file, a non-export Excel list) with a manually prepared expected mapping for one catalog. With the mock AI server (`e2e/support/mock-ai-server.js`) the service-level tests prove that text beyond the former 14,000 characters reaches the AI.
- On the document that produced 13%, the share of controls with a proposed answer or an evidence-based comment increases clearly; the target is agreed with the product owner after measuring the baseline (proposal: >= 60% for documents that actually cover the catalog topics).
- No proposal row has an empty comment when the AI returned a result for it.
- A failed AI call or unparsable answer is visible to the user and does not show as "not covered".
- Unit tests cover chunking/selection, confidence tiers, comment validation and failure reporting; an e2e test covers upload, progress, review and apply.
- Prompts and documents no longer appear in the application log.

## Open questions

- Which provider/model sizes must be supported (context window differs between OpenAI, Ollama, Anthropic)? This drives chunk size.
- Should comments be written in the document language or in the UI language? Proposal: UI language.
- Is OCR for scanned PDFs in scope? Proposal: out of scope, but show a clear message when a PDF contains no extractable text.

## Effort and order

Large. Do B1 + B2 + B3 first (largest gain), then B4/B5; B6 can be done at once.

## Out of scope

OCR for scanned documents, additional file formats, changes to the Govinc Excel round-trip import.
