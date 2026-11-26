# CR-005: Add Czech and Spanish user interface languages

- Date: 2026-11-26
- Status: Implemented (2026-11-26)
- Related: [ui-technology-architecture.md](../ui-modernization/ui-technology-architecture.md), [ui-ux-style-guide.md](../ui-modernization/ui-ux-style-guide.md)
- Languages: Czech (`cs`) and neutral Spanish (`es`, no regional vocabulary). Regional variants (`cs-CZ`, `es-ES`, `es-MX`) are mapped to the base language, as for `de-CH` today.
- The new languages are **additional**: English, German and French stay unchanged and supported (five languages in total).

## Current state

- Supported UI languages are English (default/fallback), German and French. The list is configuration driven: `app.i18n.locales=en,de,fr` in [application.properties](../../app/src/main/resources/application.properties), read by [I18nService](../../app/src/main/java/com/govinc/i18n/I18nService.java). The language menus (navigation bar, drawer), the personal settings, the general configuration "default language" and the public pages all build their language list from `@i18n.languages()`, so they pick up new languages automatically.
- All text is in `messages.properties` (English), `messages_de.properties` and `messages_fr.properties`: currently 3,327 keys per file, of which 900 are `js.*` keys for client-side text. The three files are in sync (no missing or extra keys).
- Language handling in the backend (locale resolver, user preference stored as BCP 47 tag, e-mail language per recipient via `MailMessages`, Excel export headers via `AssessmentExcelLabels` for all supported locales, AI mail drafts via `MailDraftLanguage`) is locale-generic.
- Some places are **not** generic and need work (see requirements 4 to 6).

## Requirements

### 1. Enable the languages

- Add `cs` and `es` to `app.i18n.locales` (order: `en,de,fr,es,cs`; English stays first as default/fallback).
- Language names in the menus come from the JVM (`Locale.getDisplayLanguage`): they must show "Čeština" and "Español". Verify that the runtime used for the packaged application contains the full locale data (`jdk.localedata`); if not, add explicit native names.
- Existing users, the stored default language and personal preferences keep working without a database migration (tags are free text); verify that `cs` and `es` can be stored and loaded.

### 2. Create the translation bundles

- Create `messages_cs.properties` and `messages_es.properties` with exactly the same keys as `messages.properties`, in the same order, UTF-8 encoded, including all 900 `js.*` keys.
- Translate with AI. There is no native-speaker review, so quality is secured by a defined process instead: a short glossary is created first (and stored with the specification) and given to the AI with every translation batch so terms stay consistent. It covers at least: assessment, security control, security control domain, security catalog, maturity model / maturity answer, organization unit, org service, capability, compliance check, governance project, information security manager, team leader, assessor, delegate, qualified feedback. The existing German and French bundles serve as additional reference for terminology.
- After translating, run a second AI pass per bundle that checks consistency with the glossary, flags untranslated or mixed-language values, and compares a back-translation to English for the most visible texts (navigation, buttons, dialogs, validation messages, e-mails). Findings are fixed before release.
- Neutral Spanish: no regional vocabulary or idioms (avoid Spain-only or Latin-America-only words), standard written Spanish understood everywhere.
- Placeholders (`{0}`, `{1}`), HTML entities and line breaks are preserved. Do not build sentences from fragments. Do not use grammatical plural forms of count messages (Czech has three plural forms: 1, 2 to 4, 5+); use neutral wording such as "Organization units: {0}" where a count is shown.
- Prefer a formal address form in both languages (Czech "vy", Spanish "usted"-neutral phrasing) and avoid regional vocabulary in Spanish.
- The e-mail texts, validation messages (`srv.*`) and error pages are part of the bundle and are translated in the same pass.

### 3. Formatting and typography

- Dates, numbers and sorting use the page language (`Intl` with `document.documentElement.lang`, server `Locale`): verify Czech and Spanish output and Czech collation (for example "ch" after "h") in the lists that sort by name.
- Characters with diacritics (Czech: ě š č ř ž ý á í é ú ů ď ť ň; Spanish: á é í ó ú ñ ü ¿ ¡) must render correctly in the UI font, in e-mails (charset UTF-8), in the Excel export and in the Word/PDF reports. Check the fonts used by the report generator ([AssessmentReporterWord](../../app/src/main/java/com/govinc/assessment/AssessmentReporterWord.java)) and any chart rendering.
- Spanish text is typically 20 to 30% longer than English: check buttons, table headers, the navigation, dialogs and the command palette for truncation and wrapping, in light and dark theme and on mobile width.

### 4. Places with hard-coded language lists (must be changed)

- [SecurityControlTranslationRestController](../../app/src/main/java/com/govinc/catalog/SecurityControlTranslationRestController.java) `getLanguageLabel` knows "es" but not "cs": add Czech (and fall back to `Locale.getDisplayLanguage(Locale.ENGLISH)` for any other code so this list does not have to be maintained).
- The security control import wizard ([import-wizard.html](../../app/src/main/resources/templates/fragments/security-controls/import-wizard.html)) offers only German and English as translation targets with fixed checkboxes and keys `securityControls.import.lang.de/en`. Generate the choices from `@i18n.languages()` so French, Spanish and Czech are offered, using the native language name instead of per-language message keys.
- The AI prompt in `AssessmentReporterWord.identifyPlaceholdersWithAI` lists German equivalents for template placeholders ("Titel", "Datum", "Autor", ...). Add the Czech ("Název", "Datum", "Autor", "Vypracoval") and Spanish ("Título", "Fecha", "Autor", "Elaborado por") equivalents (French can be added at the same time).
- Search the code and templates for other fixed `de`/`fr` lists, switches or `lang.*` keys and make them generic.

### 5. Content created by the AI in the user's language

- Features that ask the AI to answer in the interface language (mail drafts, assessment import comments from CR-002, translations) must work for `cs` and `es`: the language is passed by its English name, not by a code. Spot-check the output of each feature in both languages.

### 6. Tests and quality gates

- Add `cs` and `es` to `LANGS` in `e2e/tests/helpers.ts`, so that the "no untranslated keys" test (`i18n-keys.spec.ts`), the language switch test and the layout/accessibility tests run for all five languages.
- Add a unit test or build check that compares the key sets of all `messages_*.properties` files with the base file and fails on missing or additional keys and on changed placeholders. This protects the parity the project currently has only by convention.
- Check the accessibility tests with the new languages (`lang` attribute on `<html>`, correct pronunciation hints are not required).
- Update the UI work plan and the user documentation where the supported languages are listed.

## Acceptance criteria

- The language menu offers English, Deutsch, Français, Español and Čeština; choosing one switches the whole UI, persists for logged-in users and sets `<html lang>` correctly; the general configuration can set either as default language.
- `messages_cs.properties` and `messages_es.properties` contain all 3,327 keys with unchanged placeholders; the e2e "no untranslated keys" test passes for `cs` and `es` on all pages, including the public pages (login, direct assessment view).
- The glossary is stored with the specification, and the AI consistency and back-translation check of both bundles has been run with all findings resolved. The release notes state that Czech and Spanish are machine-translated and have not been reviewed by native speakers, so users can report wording problems.
- E-mails, Excel export/re-import (header labels per language), Word/PDF reports and AI-generated texts work in both languages with correct diacritics.
- The translation import wizard offers all supported languages and translates to Czech and Spanish.
- No visible truncation or overlap in the main pages at desktop and mobile width in Spanish and Czech.

## Open questions

None. Decisions taken:

- Spanish is neutral Spanish with tag `es`.
- No native-speaker review; AI translation with glossary and automated checks (see requirement 2).
- Czech and Spanish are added next to English, German and French; browser language negotiation treats them like the existing languages.
- Seeded and demo content is not translated; catalog content translation continues to use the import wizard.

## Effort

Medium. The code change is small (configuration plus the places in requirement 4); the main effort is translation, the automated checks and testing.

## Out of scope

Native-speaker review, translation of seeded/demo content, right-to-left languages, translation of existing customer content in the database, and translation of the specification documents.
