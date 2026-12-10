# Macros - user help

A macro is a named shortcut for a frequent task. It stores values for the fields of the task, and asks you only for the rest. The
first step type is *create an assessment*. Macros are global: every macro is available to everybody who is allowed to perform all of
its steps.

## Running a macro

Macros are shown in the section **Macros** of the landing page (above *My tasks*). The section is hidden when you may run no macro.

1. Click a macro, or move to it with `Tab` and press `Enter`. The wizard opens as a dialog (full screen on small screens).
2. The wizard asks **one question per page**: every field that the macro does not fix. Fields with a *default* value are pre-filled
   and can be changed.
3. `Enter` goes to the next page, `Shift+Enter` (or **Back**) to the previous one, `Esc` cancels (you are asked to confirm when you
   entered something). In a multiple selection the first `Enter` confirms the selection, the second one moves on. The page number
   ("Step x of n") is announced to screen readers.
4. The last page is a **summary** of all values, including the fixed ones. **Create** runs the macro.
5. The result page links to the new assessment and, if the macro creates one, shows the direct link with a copy button.

All steps of a run are executed in **one transaction**: either everything is created or nothing. If a step fails, nothing is left
behind and the wizard shows the reason.

## Choosing and ordering your macros

**Customise** opens a list of all macros you may run. Tick the ones you want on your landing page and move them with the up and down
buttons. The selection is yours only. Until you customise, you see all macros, ordered by name. Afterwards, new macros appear in the
dialog with a *New* badge and a hint ("n new macros available"). **Reset to default** returns to the full list.

## Who sees which macro

A macro is offered only if it is active, valid, and you have the right for **every** step. Creating an assessment needs the role
administrator or information security manager, so assessors, delegates and team leaders do not see such a macro, and a direct call of
the API is refused. The rights are checked again when the macro is started. A macro never grants more than the normal pages.

## Managing macros (administrators and information security managers)

**Security Framework > Security Macros** lists all macros with their steps, state (*Active*, *Inactive*, *Invalid*) and the reason why a macro is
invalid. Search, state filter and sortable columns work like in the organisation unit list. Delete removes the macro from all
personal selections.

The editor has name (unique), description, icon and the *Active* switch, and an ordered list of 1 to 10 steps (add, remove, move).
For every field of a step you choose a mode:

| Mode | In the wizard |
| --- | --- |
| **Fixed** | The value is set and the field is not asked (it is shown in the summary). |
| **Default** | The value is pre-filled and can be changed. |
| **Ask** | No value, the field is asked. |

Step types:

- **Create assessment** - fields: name, security catalog, organisation unit, compliance check, predecessor, guide visible in the
  direct view, organisational services, users. Name, catalog and organisation unit are required (fixed, default or ask). A fixed
  compliance check needs a fixed catalog; a fixed predecessor needs a fixed catalog and organisation unit. The compliance check must
  belong to the catalog, the predecessor to the same catalog and organisation unit.
- **Create direct link** - creates the direct link of the assessment made by the latest *Create assessment* step; optional lifetime
  in days (1 to 365, default: the configured lifetime). It can only follow a *Create assessment* step and needs the right to create
  URLs.

The assessment name preset may contain the placeholders `{date}` (ISO date), `{year}`, `{month}`, `{orgUnit}`, `{catalog}` and
`{user}` (the person who runs the macro), for example `ISO 27001 {year} - {orgUnit}`. Other text in braces is refused. Values are
inserted as text and are not interpreted again.

**Try** (for a saved macro) runs the wizard in preview mode: nothing is created.

A macro that refers to a deleted catalog, organisation unit, user or other entity is **invalid**: it is hidden for users and shown
with the reason to managers, and cannot be run until it is fixed.
