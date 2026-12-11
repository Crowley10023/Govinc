# Return for rework - user help

When an interviewee has submitted an assessment and the review finds that answers must be revised, the reviewer does not need a
side channel any more: **Return for rework** sends the assessment back with a note and informs the interviewees.

## Who and when

The button is shown on an assessment in **review** to the creator of the assessment and to an administrator or information security
manager who is assigned to it (the same people who may use *Change status*). The server checks this again; everybody else gets an error.

## The dialog

1. Write the **note** for the interviewees (required, at most 2000 characters). It is shown unchanged on the assessment and in the
   direct view, so do not put internal remarks into it.
2. Optionally tick **Extend the direct link by n days** (administrators and information security managers). It is ticked for you when
   the direct link has expired, ends within 7 days, or does not exist; a missing link is created. The dialog tells you the state of the link.
3. **Return for rework**: the status becomes *Open*. The same direct link works again as long as it has not expired.

The whole questionnaire is returned. For remarks on single controls use the **qualified feedback** of the catalog (the dialog reminds you
when the catalog has it).

## What the interviewees see and get

- **Direct view:** a banner at the top with the note, the reviewer and the date, until the assessment is submitted again.
- **E-mail:** the seeded process *Assessment returned for rework* mails the external and the internal interviewees with the direct link,
  the ID of the assessment and the note, in the language of the recipient. The process can be changed or switched off under Security Framework >
  Security processes; without it the status still changes but nobody is mailed. You can also write to the interviewees yourself: the
  e-mail dialog offers the template *Returned for rework*.
- **Assessment details:** the note ("Returned by ... on ...") is shown above the progress bar until the next submission; **History** (row *Status*)
  lists every status change with date, time, person, origin and note.

The generic **Change status** dialog asks for the same note when you set a review back to *Open*. See also
[Assessment details](assessment-details.md) and [Security processes](security-processes.md).
