# CR-001: Expand / collapse all in the assessment direct view

- Date: 2026-11-26
- Status: Implemented (2026-11-26)
- Related: [ui-technology-architecture.md](../ui-modernization/ui-technology-architecture.md), [ui-ux-style-guide.md](../ui-modernization/ui-ux-style-guide.md)

General rules: follow the GX design system (gx-* classes, sprite icons, keyboard and screen-reader support); every new text is externalised in `messages.properties`, `messages_de.properties` and `messages_fr.properties` (JS strings follow the `js.*` convention); update the UI work plan if a page's status changes.

## Current state

- The direct view ([assessment-direct.html](../../app/src/main/resources/templates/assessment-direct.html), [assessment-direct.js](../../app/src/main/resources/static/ui/pages/assessment-direct.js)) renders one collapsible `<details>` card per security control domain, built client-side in `buildDomain`. There is no way to open or close all domains at once.
- The assessment details page already has this ([controls-panel.html](../../app/src/main/resources/templates/fragments/assessment/controls-panel.html) button `expand-collapse-all-btn`, `toggleAllDomains` in [assessment-details.js](../../app/src/main/resources/static/assessment-details.js)). Its label is driven by a boolean and does not follow domains the user opens or closes manually.

## Requirements

1. Add a toggle button "Expand all" / "Collapse all" to the direct view, placed with the filter/progress bar or directly above the domain list, visible whenever domains are rendered.
2. The button acts on the domain cards only (`#controls-container`), not on the "Assessment details" card.
3. The label and `aria-pressed` reflect the real state: if all domains are open the button offers "Collapse all", otherwise "Expand all". Opening or closing single domains updates it (listen to the `toggle` event).
4. The button works for read-only (closed) assessments as well, since it does not change data.
5. The action must be fast for catalogs with many domains and controls (no re-render, only toggle `open`).
6. Optional, same change: apply the same state-following behaviour to the assessment details page so both views behave identically.

## Acceptance criteria

- Clicking the button with all domains closed opens all and the label becomes "Collapse all"; clicking again closes all.
- After manually closing one domain, the label reads "Expand all".
- The button is reachable by keyboard and announced with its state; texts exist in en, de, fr (new keys `assessmentDirect.*`; the existing `js.assessmentDetails.filter.*` keys may be reused).
- Playwright test in `e2e/tests` covers the direct view toggle.

## Effort

Small.
