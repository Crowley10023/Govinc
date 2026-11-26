# CR-003: Organization unit list – quick filter and sorting by name

- Date: 2026-11-26
- Status: Implemented (2026-11-26)
- Related: [ui-ux-style-guide.md](../ui-modernization/ui-ux-style-guide.md)

General rules: follow the GX design system; every new text is externalised in `messages.properties`, `messages_de.properties` and `messages_fr.properties`.

## Current state

[orgunit-list.html](../../app/src/main/resources/templates/orgunit-list.html) shows all org units in a table. Column headers are sortable on click (`data-gx-sortable`), but the initial order is whatever `OrgUnitService.getAllOrgUnits()` returns, and there is no filter. The count in the card header shows the total.

## Requirements

1. Add a quick filter input above the table (search icon, label, clear button) that filters rows by name as the user types, case- and accent-insensitive, matching anywhere in the name. Reuse the filter pattern and `GX.normalize` used on the other list pages (for example the assessment list) instead of a new implementation.
2. The filter also matches the team leader name (helps finding units); the placeholder text says so. If this is not wanted, restrict to name only.
3. The count shows "x of y organization units" while a filter is active. When nothing matches, show a "no organization units match" empty state with a reset action; keep the existing empty state for a truly empty list.
4. Default sort is by name ascending (case-insensitive, natural order), applied on first render. The Name column header shows the active sort direction (`aria-sort`) and toggles ascending/descending on click; sorting keeps working with an active filter.
5. Optional: keep the filter text in the URL (`?q=`) so the view survives reload and can be linked. CR-004 can use it for "show all" links.
6. No pagination is introduced; the filter works on the full rendered list.

## Acceptance criteria

- Typing a part of a name immediately hides non-matching rows; clearing the filter shows all rows again.
- On page load the rows are ordered by name; clicking the Name header reverses the order and `aria-sort` is updated.
- Works with the keyboard and screen readers (the filter result count is announced through a polite live region).
- New texts exist in en, de, fr; Playwright test covers filter and sort.

## Effort

Small.
