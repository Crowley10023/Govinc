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
review, the seeded process *Assessment ready for review* creates the task for the issuer.

## Landing page

The former section *Workspace - Jump straight into an area* is gone; all areas remain reachable through the navigation menu. New:
the section **Macros**, see [Macros](macros.md).
