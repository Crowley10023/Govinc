# Content translation - user help

Security catalogs are written in **one language**. The content translation mechanism shows the catalog content (control names and
texts, domains, capabilities, maturity answers, catalog name, description and headline) in the language of the reader, so that a
questionnaire can be answered in the interviewee's language without maintaining every translation by hand. The texts of the user
interface (menus, buttons) are not part of it; they come from the language bundles.

Translations are **machine translations** made with the AI provider that is configured under **Configuration > AI**. They are stored
(one text per entity, field and language), marked as machine translated, and the original wording is always one click away, because an
answer is given against the original wording.

## Privacy: what is sent to the AI provider

- **Generation jobs send catalog content only**: names, descriptions, control texts, domain, capability and answer texts, the glossary of
  the catalog. Assessment answers, comments and personal data are **never** sent by a generation job.
- **A comment of an interviewee is sent only when a reviewer clicks "Translate" on that comment** (see below). Nothing else triggers it.
- The prompts and the texts are not written to the application log (it only records counts, languages and the outcome of a job).
- (The update runs of [Update from documents and the internet](ai-update-from-sources.md) send current answers and comments by design.)

## For interviewees and reviewers

- The **direct view language switcher** (and the browser language) selects the **content language** as well. There is no language per
  assessment.
- A translated text carries the correct `lang` attribute, a small badge **Machine translated** and the notice at the top of the questionnaire
  with the button **Show original** (press it again for **Show translation**). The same notice and button appear on the assessment details.
- A text that has no translation yet is shown in the original language **at once**; the page never waits for the AI. The translation is made
  in the background and is there the next time the page is opened. If a questionnaire has no translation at all in the chosen language, the
  notice says so.
- If a manager changed the original text after the translation was made, the old translation is still shown (with a hint on the badge)
  until it has been translated again.
- The Excel export of an assessment uses the content language of the requesting user (or `contentLang=de` in the address of the download);
  texts without a translation are written in the original wording. An export in a content language can be **imported again**: control and
  answer are found by their translated texts as well.

## Translate one comment (reviewers)

On the assessment details, every comment has a **Translate** action next to it (everybody who may open the assessment). The comment is
translated into **your interface language**, shown **below the original** with the marker *Machine translated*, and kept (so clicking
again does not send anything, unless the comment changed). The original comment is never changed, and the translation is not visible in the
direct view. The comment is sent to the AI provider only by this click; the note next to the button says so.

## Managers: the page "Translations"

**Security Framework > Security catalogs > Translations** (right: *access to the security framework*, administrators and information security
managers).

1. **Source language.** Choose the language the catalog is written in (also in the catalog editor, field *Language of the content*).
   **Detect** lets the AI suggest it from a sample of the catalog texts; confirm with **Save**. **Nothing is translated while the source
   language is not set**, and the source language itself is never translated.
2. **Add language.** The dialog shows an **estimate** (texts, characters and AI requests) before anything is sent and repeats the privacy
   note. The job runs in the background with progress and **Cancel**. The language is then kept up to date for this catalog: new and changed
   texts are translated afterwards.
3. **Coverage per language**: translated, outdated (the original changed), failed (the AI answer was rejected by the checks), reviewed, edited
   by hand and missing texts.
4. **Texts**: open a language to see every text with its original, translation and status. **Edit** a text: it becomes *edited by hand* and is
   **never overwritten** by a regeneration. **Regenerate** translates one text again (not possible for a text edited by hand). **Mark as
   reviewed** confirms a machine translation (a regeneration of all keeps it too).
5. **Regenerate all** translates every machine translated text again (with an estimate and a confirmation); **Delete language** removes all
   translations of that language of the catalog.
6. **Glossary**: an optional term list given to the AI with every translation of the catalog. One term per line:
   `de: Security control = Sicherheitsmaßnahme` sets a translation for German, a line with only a term such as `ISMS` keeps it unchanged.

Checks on every generated text: not empty, within the length limit of the field, plausible length, the same placeholders (`{0}`, `%s`, `${x}`),
HTML tags and URLs, and not identical to the original unless the original is a proper name. A text that fails is recorded as *failed*; the
original stays visible.

## Administrators: enabled content languages

**Configuration > General > Content languages**: a subset of the five interface languages (English, German, French, Spanish, Czech). When a
language is enabled, the existing content of **every catalog with a known source language** is translated in the background, and new and
changed content afterwards. A catalog without a source language is skipped. Deleting that language on a catalog's page has no lasting effect
while it is enabled globally: the texts are translated again when they are needed.

## Import wizard

The translation of the security control import wizard (`/api/security-control/translate`) is stored through the same mechanism, so the same
text is not translated twice (also across restarts). Stored import texts are removed after 30 days.

## Settings (`application.properties`)

| Property | Default | Meaning |
|----------|---------|---------|
| `app.translation.enabled` | `true` | `false` switches the automatic translation off (lazy fallback, enabled languages, change detection); manager actions still work |
| `app.translation.batch-max-items` / `batch-max-chars` | `15` / `6000` | texts and characters per AI call |
| `app.translation.job.max-items` | `20000` | texts a single job may translate |
| `app.translation.job.ttl-minutes` | `240` | how long a finished job stays visible |
| `app.translation.queue.max-pending` | `2000` | bound of the background queue |
| `app.translation.queue.tick-seconds` | `3` | how often the worker looks at the queue |
| `app.translation.failed-retry-minutes` | `60` | a failed text is not requested again by a page before this |
| `app.translation.backoff-seconds` | `300` | pause of the queue after the AI provider was unavailable |
| `app.translation.debounce-seconds` | `20` | wait before a changed catalog is checked for missing translations |
| `app.translation.import-snippet-ttl-days` | `30` | how long import wizard translations are kept |

## Not included

Native-speaker review, right-to-left layout, content languages beyond the five interface languages, translation of seeded or demo content,
automatic translation of interviewee comments, and the PDF and Word reports (CR-009).
