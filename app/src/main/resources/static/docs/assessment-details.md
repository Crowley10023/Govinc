# Assessment details - links, process log and e-mail

## Internal and external link

The details show two rows instead of one *Assessment URL*:

| Row | Content | Who sees it |
| --- | --- | --- |
| **Internal link** | Absolute URL of the assessment page. For registered users, login required. | everybody who may open the details |
| **External link (direct access)** | The direct URL for interviewees without an account. Anyone with the link can open it until it expires; the expiry date is shown. *Not set* when no direct URL exists. | administrators and information security managers |

The full URL is the link text and every row has a **Copy** button. The external link is built from the *External access URL*
(Administration > External access; it must be an absolute `http://` or `https://` URL), otherwise from the address of the application.
Long URLs wrap and never cause horizontal scrolling. **Create URL** updates the external row without reloading the page.

## Assessment ID

The top bar of the assessment shows the **ID** of the assessment (the number in the address `/assessment/{id}`) with a **Copy** button
("Copied!" is announced). Use it to quote the assessment in e-mails and tickets. The ID is not a secret and gives no access; it is
**not** shown to interviewees in the direct view. In e-mail and task texts of [security processes](security-processes.md) it is
available as `{assessment.id}`.

## Return for rework and status history

An assessment in **review** can be sent back to the interviewees. The creator and an assigned administrator or information security
manager (the people who may change the status) see the button **Return for rework**. The dialog asks for

- a **note** for the interviewees (required, at most 2000 characters),
- optionally **Extend the direct link by n days** (1 to 90; administrators and information security managers only). The option is
  switched on when the link has expired or ends within 7 days; without a direct link a new one is created.

The assessment becomes **Open** again, so the same direct link works again. The note is shown on the assessment ("Returned by ... on
...") and as a banner at the top of the direct view until the assessment is submitted again. The whole questionnaire is returned; use
*qualified feedback* (if the catalog enables it) for remarks on single controls. The generic **Change status** dialog asks for the same
note when you set a review back to *Open*.

The interviewees are informed by the seeded process **Assessment returned for rework** (see
[Security processes](security-processes.md)). With that process (or the process feature) switched off the status still changes and the
note is still shown, but nobody is mailed.

**History** (details tab, row *Status*) opens a popup with every status change: date and time, from and to, who (or *Interviewee
(direct link)* / *Security process*) and the note. Everybody who can open the details can read it. The send-e-mail dialog offers the
template **Returned for rework** that fills subject and message with the note.

## Protection needs (CIA)

Catalogs with the switch **Enable CIA protection needs** (catalog editor) show the block *Protection needs (CIA)* on the details tab:
a radar chart with the axes confidentiality, integrity and availability (scale *Not set*, *Low*, *Medium*, *High*, *Critical*), the three
levels, the derived **criticality** (the highest of the three levels) and *Show data as table* as text alternative. **Edit** (administrators,
information security managers and the creator) opens one dialog with a group of radio buttons per attribute (arrow keys move inside a
group, `Enter` saves, `Esc` cancels) and the description of the chosen level; the chart updates while you choose. Levels can also be set in
the create form (the block appears after you choose a catalog with CIA) and by [macros](macros.md). Interviewees see the values read-only in
the direct view. Switching the catalog setting off hides the values but never deletes them. Administrators can replace the level
descriptions under *Configuration > General* (blank = the translated default). Processes can test `assessment.criticality` and the three
levels in conditions.

## Update from documents and the internet

The button **Update from sources** (open assessments) updates the answers and comments from up to 10 documents in one run and, for
administrators and information security managers, from the public internet (**Check internet**). The AI gets the current answer and
comment of every control and writes back a new answer (only when the evidence is clear) and a rewritten comment that ends with a dated
log note; the result list shows what changed and **Undo this run** restores the previous answers and comments. See
[Update from documents and the internet](ai-update-from-sources.md).

## Process log

The panel *Process log* lists the runs of security processes for this assessment, with a link to the run log. Processes can no longer be
started by hand ("Run process" and the trigger *Started manually* were removed); they start from events. See
[Security processes](security-processes.md).

## Send e-mail

The AI buttons of the e-mail dialog are called **Interviewee assessment** (text for the interviewees of an assessment) and
**Security review** (text for the review). Recipients have a remove button each.

## Direct view

Before an interviewee submits the form the confirmation says that the issuer will be informed and will start the evaluation, and
highlights that the form can no longer be edited after submitting unless the issuer sends it back. When the assessment is ready for
review, the seeded process *Assessment ready for review* creates the task for the issuer. If the issuer returns the assessment
(see above), the direct view shows the note of the issuer as a banner at the top. The direct-view language switcher also selects the
language of the questionnaire texts (machine translation with a *Machine translated* badge and *Show original*), see
[Content translation](content-translation.md).

## Content in your language and translating a comment

Control, domain and answer texts are shown in your interface language where a machine translation exists, with the notice *Machine
translated* and the button **Show original** above the controls. Every comment has a **Translate** action: it translates that one comment
into your interface language, shows it under the original and sends the comment to the AI provider only because you clicked. The original
is never changed. See [Content translation](content-translation.md).

## Landing page

The former section *Workspace - Jump straight into an area* is gone; all areas remain reachable through the navigation menu. New:
the section **Macros**, see [Macros](macros.md).

**My tasks** lists the open tasks assigned to you. The title opens the assessment (or the task page); the status next to it is a menu
button: open it with `Enter`, `Space` or the arrow keys, pick one of the four statuses (the current one is checked) and the change is
saved at once. If saving fails, the status is reset and a message tells you why. *Done* removes the task from the list and updates the
count; **Undo** (a few seconds) restores it. You can change the status of your own tasks; administrators and information security
managers can change any task. The change has the same effects as on the task page (processes that react to a task status run).
