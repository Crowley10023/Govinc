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
