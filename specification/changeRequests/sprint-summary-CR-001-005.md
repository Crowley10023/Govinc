# Sprint summary and release notes: CR-001 to CR-005

Date: 2026-11-26. All five change requests are implemented, tested and documented in the UI work plan (F-59 to F-63).

## What is new for users

### 1. Expand / collapse all in the assessment direct view (CR-001)
- The direct view (the link external assessors use) has an **Expand all / Collapse all** button next to the progress bar.
- It opens or closes the security control domains only, also for assessments that are already read-only.
- The label always shows the real state: after you open or close a single domain by hand, the button follows.
- Works with the keyboard and is announced to screen readers. The assessment details page behaves the same way now.

### 2. Better import of answers from a document (CR-002)
Why the old result was so low: the AI only saw the first ~5 pages (14,000 characters), answers with medium certainty were thrown away, comments were often empty and failures looked like "not answered".

- **The whole document is read** (PDF page by page, Word including headings, tables, headers and footers, Excel sheets, text). A very long document is cut into sections and the AI gets the sections that fit the controls it is working on. If something could not be analysed, a notice says how much of the text was used. Nothing is cut silently.
- **Answers follow certainty tiers:** 0.6 and above is proposed and pre-selected; 0.3 to 0.6 is proposed, marked "Low confidence" and not pre-selected; below 0.3 no answer is proposed. If the document is silent about a control it stays "not answered": the AI is told never to pick the lowest answer just because nothing is written.
- **Every control gets a comment** in your interface language, with the source (section or page). If the document does not cover a control, the comment says so. Quotes are checked against the document: a quote that is not in the text is removed and the row is flagged for review.
- **Runs in the background** with a progress bar and a Cancel button (closing the dialog cancels as well). Several AI calls run in parallel; a failed call is retried once in smaller batches. Controls that still fail are shown as **Failed**, not as "not covered".
- **Result report** before you apply anything: controls total, answered (high / low confidence), comment only, not covered, failed, share of controls with an answer or comment, and how much of the document was analysed. The review table has a confidence column, the comment and evidence, a filter (all / needs review / comment only / not covered / failed) and select-by-group buttons.
- **Existing answers and comments are kept** unless you tick "Replace existing answers and comments"; the table shows what would be replaced. Rows without an answer can apply only their comment.
- **Privacy:** prompts and documents are no longer written to the application log, and whole documents are not stored in the AI prompt cache.
- The Excel round trip (export, edit, import) is unchanged.
- New settings (all optional, `app.ai.import.*`, see application.properties): context window, chunk size, batch size, parallel calls and the two confidence thresholds.

### 3. Organization unit list: filter and sorting (CR-003)
- Type in the new filter to find units by name or team leader (ignores case and accents). The count reads "x of y organization units" and is announced to screen readers; an empty result offers a reset.
- The list opens sorted by name (natural order: "Unit 2" before "Unit 10"); the Name header toggles ascending / descending. The filter text stays in the address (`?q=`).
- Sorting in all tables now follows the page language (for example Czech "ch" after "h").

### 4. The navigation search finds data (CR-004)
- Ctrl/Cmd+K (or the Search button) still shows pages instantly. After two characters it also searches **assessments, organization units, security catalogs, security controls, governance projects and users**, grouped, with a short second line and "Show all" where the list page supports it.
- You only find what you may open: assessors and delegates only their assigned assessments, team leaders only the assessments of their units, users only for administrators, and so on. The checks run on the server.
- If the search service is unavailable you see a short message; the page entries keep working.

### 5. Czech and Spanish (CR-005)
- The language menu now offers English, Deutsch, Français, **Español** and **Čeština**. Choice, e-mails, Excel export/import, Word and PDF reports follow the language (the PDF report embeds a font with the Czech characters).
- **Please note: Czech and Spanish are machine-translated and have not been reviewed by native speakers.** A glossary was used and a second AI review pass was applied. Please report wording problems.
- The translation wizard for security controls offers all five languages.

## Fixed along the way
- PDF files with embedded fonts could not be read reliably (library version conflict): the PDF library was updated.
- The language picker wraps on small screens.

## Quality
- 546 automated Java tests pass (new: search per role, import analysis, job flow, extraction, language and PDF font checks). The browser suite (e2e) ran with 134 tests: all pass; it covers the new features, accessibility, the five languages and layout at desktop and mobile width.

## Known limits and open points
- Scanned PDFs (no text layer) are not supported; the user gets a clear message. OCR is out of scope.
- The target for the import (at least 60% of controls with an answer or comment for documents that cover the catalog topics) must be measured with the original document and agreed with the product owner.
- Spanish and Czech have not been checked by native speakers.
