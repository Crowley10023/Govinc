# Macros - user help

A macro is a named shortcut for a frequent task. It stores values for the fields of the task, and asks you only for the rest. Step
types are *create an assessment*, *create direct link* and *send e-mail*. Macros are global: every macro is available to everybody who
is allowed to perform all of its steps.

## Running a macro

Macros are shown in the section **Macros** of the landing page (above *My tasks*). The section is hidden when you may run no macro.

1. Click a macro, or move to it with `Tab` and press `Enter`. The wizard opens as a dialog (full screen on small screens).
2. The wizard asks **one question per page**: every field that the macro does not fix. Fields with a *default* value are pre-filled
   and can be changed.
3. `Enter` goes to the next page, `Shift+Enter` (or **Back**) to the previous one, `Esc` cancels (you are asked to confirm when you
   entered something). In a multiple selection the first `Enter` confirms the selection, the second one moves on. The page number
   ("Step x of n") is announced to screen readers.
4. The last page is a **summary** of all values, including the fixed ones. **Create** runs the macro.
5. The result page links to the new assessment and, if the macro creates one, shows the direct link with a copy button. If the macro
   sent e-mails it shows how many were sent and lists the addresses that could not be reached.

All steps of a run are executed in **one transaction**: either everything is created or nothing. If a step fails, nothing is left
behind and the wizard shows the reason. E-mails are the exception by nature: they are sent **after** everything has been saved
(so no e-mail is sent for an assessment that was not created), and a delivery error afterwards does not undo the macro; it is
shown on the result page.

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

The editor has name (unique), description, icon and the *Active* switch and an ordered
list of 1 to 10 steps (add, remove, move). For every field of a step you choose a mode:

| Mode | In the wizard |
| --- | --- |
| **Fixed** | The value is set and the field is not asked (it is shown in the summary). |
| **Default** | The value is pre-filled and can be changed. |
| **Ask** | No value, the field is asked. |
| **Empty** | Only for optional fields: no value and not asked (the summary shows a dash). It works independent of the other fields, also when the catalog or the organisation unit is asked. |

Step types:

- **Create assessment** - fields: name, security catalog, organisation unit, compliance check, predecessor, guide visible in the
  direct view, organisational services, assigned users, **interviewees** (see below), and the CIA protection needs **confidentiality, integrity, availability** (*Not set*,
  *Low*, *Medium*, *High*, *Critical*; fixed, default or ask like the other fields). The CIA values are only stored when the chosen
  catalog has CIA enabled; for other catalogs they are ignored (the wizard still asks them when the mode is *Ask*, answer *Not set*).
  Macros saved before these fields existed neither ask nor set them (the fields show as *Empty* in the editor).
  Name, catalog and organisation unit are required (fixed, default or ask). When the organisation unit is asked, users who may manage
  the organisation (administrators, security managers) also see **Create new org unit** next to the selection. A fixed
  compliance check needs a fixed catalog; a fixed predecessor needs a fixed catalog and organisation unit - if you do not want
  a value, set the field to *Empty*. The compliance check must belong to the catalog, the predecessor to the same catalog and
  organisation unit.
- **Create direct link** - creates the direct link of the assessment made by the latest *Create assessment* step; optional lifetime
  in days (1 to 365, default: the configured lifetime). It can only follow a *Create assessment* step and needs the right to create
  URLs.
- **Send e-mail** - sends the invitation e-mail for the assessment made by the latest *Create assessment* step (same right as the
  *Send e-mail* dialog of the assessment). It needs your own e-mail address as sender and a configured mail server. Fields:
  - *Recipients*: **Automatic** sends to the **interviewees** defined in the *Create assessment* step (nothing is asked again);
    **Ask the user** asks in the wizard and proposes those interviewees. *Automatic* can only be chosen when the interviewees of
    the *Create assessment* step are *Ask* or *Fixed/Default* with a value (not *Empty*). When the wizard asks for the
    interviewees and the recipients are automatic, at least one interviewee must be entered before the wizard continues.
  - *Link in the e-mail*: the **internal** link (login required, only for registered users) or the **external** link (direct access;
    it is created if the assessment has none). People who are not registered users can only get the external link. After sending
    the external link, free addresses are recorded as external interviewees of the assessment, as in the e-mail dialog.
  - *E-mail text*: **let the AI write it** (kind: *Interviewee assessment* or *Security review*) - the wizard shows the draft as an
    editable preview before anything is sent - or **write the text yourself** (in the macro, or asked in the wizard).

  The text is plain text. These placeholders are replaced separately for every recipient: `{recipientName}` (the name of the
  person; a neutral word if no name is known), `{assessmentName}`, `{assessmentLink}` (a link to the assessment; added at the end
  if you do not use it) and `{senderName}`. Every recipient gets an own e-mail. A password of the external link is added to the mail.

**Interviewees** (field of the *Create assessment* step) are the people who answer the assessment. Add registered users with the
picker, corporate-directory users with **Assign Corporate Directory User**, and other people with **Create external user** (surname,
given name, e-mail address); at most 100. When the macro runs, missing directory users are created with the Assessor role; existing
users retain their current roles. Directory users become both assigned users and interviewees; other registered users become
interviewees, and external users are recorded as external interviewees. They are also recipients of an *automatic* e-mail step.
For an internal link, every recipient must be registered or a directory user selected for the assessment. A deleted registered
interviewee referenced by ID makes the macro invalid. Macros saved before this field existed leave it empty.

The assessment name preset may contain the placeholders `{date}` (ISO date), `{year}`, `{month}`, `{orgUnit}`, `{catalog}` and
`{user}` (the person who runs the macro), for example `ISO 27001 {year} - {orgUnit}`. Other text in braces is refused. Values are
inserted as text and are not interpreted again.

**Try** (for a saved macro) runs the wizard in preview mode: nothing is created.

A macro that refers to a deleted catalog, organisation unit, user or other entity is **invalid**: it is hidden for users and shown
with the reason to managers, and cannot be run until it is fixed.
