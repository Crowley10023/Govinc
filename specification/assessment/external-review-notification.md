# External review notification

> CR-007 point 2: this behaviour is no longer built into the status transition. It is provided by the seeded, active process
> definition **Assessment ready for review** (Security Framework > Security processes). Administrators can change, deactivate or
> delete it; it is created once per installation and never re-created.

- When an assessment is successfully moved to review (internal *Ready for review*, status change to *In review*, or the submit of the
  direct link by an external interviewee), the process `Assessment ready for review` creates an informational governance task
  assigned to the assessment creator (trigger `ASSESSMENT_STATUS_CHANGED`, to = `REVIEW`, action `CREATE_TASK`, execution mode
  automatic, created by the same user).
- The task identifies the assessment and states that it is ready for review; title and description are in the language of the
  creator ("Assessment ready for review: {assessment.name}", "The assessment '{assessment.name}' is ready for review."). The creator is
  informed by the usual new-task e-mail if *mail for new tasks* is on and an address exists (sender: the creator).
- Failed or repeated submissions must not create additional tasks: only a real status change publishes the event the process reacts to.
- The assessment is the task's related item, and the task's View button opens the assessment.
- Historical assessments without a creator cannot receive an assigned task: the step of the run is recorded as `SKIPPED`.
- The process runs asynchronously after the commit of the status change; the task appears a moment later and the run is visible in the
  run log. With `app.process.enabled=false`, the kill switch or a deactivated process, no review task is created.
- Seeding: once per installation (marker `review_process_seeded` in the general configuration) on application start. Owner (and
  activating user) is the first administrator; without an administrator the process is created inactive and a warning is logged.

## Return for rework (CR-008 point 6)

The opposite step, REVIEW to OPEN, is the explicit action **Return for rework** (`POST /assessment/{id}/return-for-rework`, creator or
assigned ADMIN/ISM, a note of at most 2000 characters is required, the direct link can be extended or created). It runs through
`AssessmentStatusTransitionService`, the event `AssessmentStatusChangedEvent` carries the `note`, and the same event writes the row of
`assessment_status_history` (from, to, actor, origin, note, time). The notification of the interviewees is again a seeded process,
**Assessment returned for rework** (trigger `ASSESSMENT_STATUS_CHANGED` from `REVIEW` to `OPEN`, action `SEND_EMAIL` to
`trigger.assessment.externalInterviewees` and `trigger.assessment.interviewees`, marker `return_process_seeded`, same seeding rules).
Its texts are in the five languages (`process.text.returnMail.*`, rendered per recipient) and use the template variables
`{assessment.id}`, `{assessment.directLink}` (absolute external link, empty when none/expired/not configured) and `{trigger.note}`.
With the process or the process feature off, nobody is mailed; the status change and the note shown in the application are unaffected.
