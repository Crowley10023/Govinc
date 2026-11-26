# CR-004: Navigation search shows assessments, org units and more

- Date: 2026-11-26
- Status: Implemented (2026-11-26)
- Related: [CR-003](CR-003-orgunit-list-filter-sort.md) (query prefill for the org unit list), [ui-technology-architecture.md](../ui-modernization/ui-technology-architecture.md)

General rules: follow the GX design system; every new text is externalised in `messages.properties`, `messages_de.properties` and `messages_fr.properties`; authorization is enforced on the server.

## Current state

The search in the navigation bar is the command palette (Ctrl/Cmd+K) in [navigation.html](../../app/src/main/resources/templates/navigation.html) with logic in [gx-shell.js](../../app/src/main/resources/static/ui/gx-shell.js). It is purely client-side and only filters the static list of navigation entries ("Search pages and functions"). No data from the application is searched.

## Requirements

1. Keep the palette and its behaviour (shortcut, keyboard navigation, combobox/listbox accessibility). Navigation entries still appear immediately and without a server round trip.
2. Add a server endpoint (for example `GET /api/search?q=...&limit=...`) that returns grouped results as JSON. The palette calls it after a short debounce (about 200 ms) once at least 2 characters are typed, cancels outdated requests, and shows the groups below the page entries with group headings.
3. Searched entity types in the first release:
   - Assessments (name, org unit, security catalog name): link to the assessment details.
   - Organization units (name, team leader): link to the edit page or tree view.
   - Security catalogs, and security controls by reference/name where the user may see them.
   - Governance projects (name) if the user has governance access.
   - Users (name, e-mail) for administrators only.
   Further types (org services, capabilities, templates) can follow; the design makes adding a type a small change (one provider per entity type, registered through a common interface).
4. Authorization is applied on the server per type and per object, with the same rules as the list pages: for assessments `canViewAssessmentList` / `canAccessAssessment`, for org units `canViewOrgUnits` / `getAccessibleOrgUnits`, and so on. Types the user may not see are not queried and not revealed. Assessors and delegates only find what they may open.
5. Matching is case- and accent-insensitive, matches word starts and substrings, and ranks exact and prefix matches first. At most 5 results per group are shown (configurable), with a "show all" link that opens the corresponding list page with the query prefilled where the list supports it.
6. Results show an icon, the title, a secondary line (for example org unit or status) and the group name; they are selectable with the same keyboard handling as page entries.
7. Empty, loading and error states are shown ("No matching pages or data", "Searching...", "Search is currently unavailable"); a failing endpoint must not break the page entry search.
8. Performance: queries use indexed or limited repository queries; the endpoint responds in under 300 ms for typical data volumes. Input is validated (length limit, no wildcard injection) and the endpoint is rate-limited like other JSON endpoints.
9. Placeholder, hint and empty texts cover data ("Search pages, assessments, organization units...") in en, de, fr.

## Acceptance criteria

- Typing the name of an assessment finds it for a user who may open it and does not find it for a user who may not (verified by tests for each role: admin, information security manager, team leader, delegate, assessor).
- Typing an org unit name lists it under "Organization units"; Enter opens it.
- Page entries still work when the endpoint is unavailable; the error line appears only for data results.
- Existing accessibility tests for the palette still pass; a new e2e test covers a data search.

## Effort

Medium (new endpoint and palette extension).

## Out of scope

Full-text search across control guides or document contents.
