# Content translation (CR-008 point 5)

Implementation specification of the content translation mechanism. User help: [content-translation.md](../../app/src/main/resources/static/docs/content-translation.md).
Change request: [CR-008](../changeRequests/CR-008-research-reference-cia-translation-review-tasks.md) section 5.

## Model

`ContentTranslation` (table `content_translations`), unique per `(entity_type, entity_id, field_name, language)`:

| Column | Meaning |
|--------|---------|
| `entity_type` | `CATALOG`, `CONTROL`, `DOMAIN`, `CAPABILITY`, `MATURITY_ANSWER`, `ANSWER_COMMENT` (an interviewee comment, entity id = id of the answer row), `IMPORT_SNIPPET` (import wizard, content addressed) |
| `field_name` | `name`, `detail`, `description`, `headline`, `answer`, `comment`; for `IMPORT_SNIPPET` the hash of the normalised text |
| `language` | one of the five UI languages |
| `translated_text` | the translation (TEXT type); null for `FAILED` |
| `source_language`, `source_hash` | language of the original and SHA-256 of the source text the translation was made from |
| `status` | `MACHINE`, `REVIEWED`, `MANUAL`, `STALE`, `FAILED` |
| `provider`, `model`, `failure_reason` | provider type and model that made it; the reason code of a rejection (never content) |
| `created_at`, `updated_at`, `reviewed_by`, `reviewed_at` | |

Additions to existing tables (all nullable, created by `ddl-auto=update`): `security_catalogs.source_language`,
`security_catalogs.translation_languages` (languages added for the catalog, kept up to date), `security_catalogs.translation_glossary`
(TEXT), `general_config.content_languages` (enabled content languages).

## Lookup (decision D7)

`ContentTranslationService.resolve(type, id, field, sourceText, language)` is the only lookup consumers use; pages use the per-request
`ContentLookup` (`service.lookup(...)`, or the `@content` helper / `ContentTexts` in templates and exports), which prefetches the rows of a
catalog with one query per entity type.

1. blank text, the source language, a language that is neither enabled in the general configuration nor added for the catalog, or a catalog
   without a source language: the original (no query, no AI);
2. no row: the **original at once**, the text is offered to the background queue (`TranslationQueue`, bounded, de-duplicated);
3. row `FAILED`: the original; asked again only after `app.translation.failed-retry-minutes`;
4. row with a matching hash: the translation (`MACHINE` / `REVIEWED` / `MANUAL`);
5. row with a different hash (or `STALE`): the **old translation with `stale=true`**; a non-manual row is queued for re-translation.

No request waits for the AI. `Resolved` carries `text`, `original`, `translated`, `stale`, `status`, `language`, `sourceLanguage`;
`machine()` is true for `MACHINE`/`STALE` (the "Machine translated" marker).

## Source change detection

`ContentSourceListener` (JPA entity listener on `SecurityControl`, `SecurityControlDomain`, `MaturityAnswer`, `SecurityCapability`,
`SecurityCatalog`) sees every save (editors, import, API, seed). After the commit the queue compares the hashes: `MACHINE`/`REVIEWED` rows
whose source changed become `STALE` and are re-translated in the background, `FAILED` rows are dropped, `MANUAL` rows are kept (shown with
the hint that the original changed). `SecurityCatalogService.save` additionally asks the queue (after a pause) to translate the texts of
new controls for the languages kept up to date.

## Generation

`TranslationGenerator`: batches (`app.translation.batch-max-items`, `batch-max-chars`), one prompt with a JSON array of
`{id, text, maxLength}` and a structured JSON answer `{"translations":[{"id","text"}]}`; rules for placeholders/HTML/URLs/proper names and the
catalog glossary (`TranslationGlossary`) are part of every prompt. Unparsable or incomplete answers are retried once, in halves. Every result is
checked by `TranslationValidator` (not empty, field length limit, length ratio 0.25 to 4, same placeholders/tags/URLs, not identical unless a proper
name); a rejected text is stored as `FAILED` with the reason code.

`TranslationJobService` runs "Add language" and "Regenerate all" (one worker, queue of 100, one job per catalog and language, bounded by
`app.translation.job.max-items`, progress, cancel between batches, estimate before the start) and the sweep when a content language is enabled.
A manual translation is never overwritten; a reviewed one only by an explicit regeneration of that single text.

What is sent: the texts of `CatalogContent` (catalog name/description/headline, control name/detail, domain name/description, capability
name/description, maturity answer text/description) and the glossary. Never answers, comments, personal data, report instructions or AI prompts
of the catalog. Logs contain counts, ids, languages and outcomes only.

## Consumers

| Consumer | How |
|----------|-----|
| Direct view | `alldata` keeps the original fields and adds `contentLanguage`, `sourceLanguage` and `translation` (texts per control/domain/maturity answer/headline with `status`, `stale`, `machine`); the page sets `lang`, a badge per translated control, the notice and "Show original" (`content-translation.js`) |
| Assessment details, wizard, answering guide, step page | `@content` in the templates; translated elements carry `lang`, `data-gx-original`; answers are still matched by their stored text (`data-gx-original` on options); the AI always gets the stored texts |
| Excel export | content language of the requesting user or `contentLang`; the import of the Govinc export also matches translated texts (`TranslatedCatalogIndex`) |
| Catalog list | catalog name and description, with the badge |
| Interviewee comments | `POST /assessment/{id}/control/{controlId}/comment-translation` (right: may open the assessment), reviewer UI language, cached as `ANSWER_COMMENT`, sent only by this call |
| Import wizard | `/api/security-control/translate` stores through the same service as `IMPORT_SNIPPET` (the static cache is gone) |

## Management

Page `/security-catalog/{id}/translations` and API below it (right `canAccessSecurityFramework()`, CSRF on every mutation, every text addressed by
the API must belong to the catalog of the URL): `overview`, `items`, `source-language`, `detect-source`, `glossary`, `estimate`, `jobs`,
`jobs/{id}`, `jobs/{id}/cancel`, `languages/{language}` (DELETE), `text` (PUT), `text/regenerate`, `text/review`.
Enabled content languages: `POST /config/general` with `contentLanguages`.

## Tests

`ContentTranslationCharacterizationTest` (written before the change), `TranslationUnitTest`, `ContentTranslationFlowTest`,
`ContentTranslationWebTest`; the AI layer is the recording fake `RecordingAi`.
