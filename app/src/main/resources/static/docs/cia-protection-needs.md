# CIA protection needs - user help

Some security catalogs classify the object of an assessment by **confidentiality**, **integrity** and **availability** (CIA). The
feature is switched on **per catalog**; every other catalog is unaffected.

## Switching it on

Security Framework > Security catalogs > edit the catalog > **Enable CIA protection needs**. Assessments of that catalog then show and
store the three levels. Switching it off later only hides the values, they stay stored and come back when it is switched on again.

## Levels, criticality and chart

Each attribute has one of **Low**, **Medium**, **High**, **Critical** or is **not set**; CIA is never mandatory. The **criticality** is
derived: the highest of the three levels (nothing when none is set). The block *Protection needs (CIA)* on the details tab shows

- a radar chart with the scale *Not set* (centre) to *Critical* (outer ring); the text alternative of the chart names every level, and
  *Show data as table* shows the same values as a table,
- the three levels and the criticality as labelled badges (never colour only).

## Setting the values

- **On the assessment:** **Edit** (administrators, information security managers and the creator of the assessment; closed assessments are
  locked). One dialog contains a radio group per attribute (*Not set | Low | Medium | High | Critical*, arrow keys move inside a group) with
  the description of the chosen level below it and a live preview of the chart. `Enter` saves, `Esc` cancels.
- **When creating an assessment:** the create form shows the block after you choose a catalog with CIA. Values are optional.
- **In macros:** the step *Create assessment* has the three fields with the modes *Fixed*, *Default* and *Ask* (see [Macros](macros.md)).
- Interviewees see the values **read-only** in the direct view; there is no way to write them from there.

## Level texts

The texts under the levels are the translated defaults. Administrators can replace them under **Configuration > General**
(at most 500 characters each); a blank field uses the default again. An own text is shown unchanged in every language.

## Processes and reports

[Security processes](security-processes.md) can test `assessment.criticality`, `assessment.confidentiality`, `assessment.integrity` and
`assessment.availability` in conditions (for example *create a task when a Critical assessment enters review*). The chart for the PDF and
Word reports is provided by a reusable service; its place in the reports is defined in CR-009.
