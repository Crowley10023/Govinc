# Update from documents and the internet - user help

The button **Update from sources** on the assessment page (only while the assessment is *open*) opens one dialog with two sources for the
same kind of run:

- **Update from documents**: choose up to 10 files (PDF, Word, Excel, text; the limits are in the *Administration notes* below).
- **Check internet** (administrators and information security managers only): the configured AI provider searches the public internet
  about the assessed party.

A run is always started by you; nothing happens automatically.

## What a run does

For **every control** the AI receives the control, the **current answer and the current comment** and what the sources say. It returns a
new answer, the **complete rewritten comment** and a short log note. The application checks the result and writes it directly:

| Situation | Result |
| --- | --- |
| The sources agree and the confidence is high enough | the new answer is written (if it differs), the comment is rewritten, a log note is added |
| The sources contradict each other | the answer stays, the comment names the conflicting statements |
| The confidence is too low | the answer stays; the comment may mention the possible answer as "low confidence" |
| The sources do not cover the control, or there is nothing new | nothing is written (never an automatic lowest answer) |
| The control is marked *not applicable* | skipped |
| The control is taken over from an org service | only the comment can change |

The **comment** is the AI's rewrite of the current comment: it keeps what is still relevant, integrates the new information and keeps
statements of interviewees attributable. The application then appends a **dated log note** as the last block, for example

> Document analysis, 2026-12-10:
> Answer changed: Partly implemented → Implemented. Section 4 of the policy confirms the annual review.

or "Public information, not confirmed by the interviewee, 2026-12-10:" with the source URLs for the internet. The note is written in the
language of the user who started the run; the comment stays in the language it already has.

Safeguards (a control that fails one of them stays **untouched** and is listed as *rewrite rejected*, *changed meanwhile* or *failed*):

- a rewritten comment must not be empty and must not be much shorter than the current one unless the AI explains why;
- the comment may hold at most **10 000 characters** (the AI is asked once to shorten a longer one);
- a control is only written if its answer and comment are still the ones the run read: input that an interviewee saved in the meantime is
  never overwritten;
- repeating a run on the same information changes nothing and adds no second log note.

**Nothing about the documents is stored**: no file, no extracted text, no source list. Only the answers and the comments remain.
Comment texts that interviewees wrote may be reworded; the original wording is restored by *Undo this run*.

## Result list and undo

When the run ends the dialog shows the counts and, per control, what happened (answer changed with old → new, comment updated, conflict,
unchanged, skipped, rewrite rejected, changed meanwhile, failed) with the log note. Use the filter to show the changed controls or the ones
that need attention.

**Undo this run** restores the previous answer and the previous comment of every control the run changed (controls edited since stay as
they are). The previous wording is kept only for the time set in `app.ai.import.job-ttl-minutes` (default 120 minutes) and then dropped;
afterwards the run can no longer be undone. A run in progress can be cancelled; controls that were already written stay in the list and
can be undone.

An Excel workbook produced by this assessment's *Export to Excel* is still written back as it is (no AI). It must be imported **on its own**,
not together with other files.

## Check internet

The button is enabled when the active AI provider has **Supports web search** switched on (*Configuration > AI*, providers of type
OpenAI and Anthropic; default off). Without it the button is disabled and says why; there is no fallback to the knowledge of the model.

The dialog asks what to search for:

- **Org unit** (on by default) and **Assessment name** (off), each with its current value; only these non-personal attributes are offered;
- one **additional search term** (single line, at most 200 characters, not stored). Names and e-mail addresses of people are refused:
  an e-mail address, and the name of any user, interviewee or org unit leader known to the application, is rejected (a safeguard, not a
  guarantee - other names cannot be recognised).

What is sent to the provider: the subject you chose and, per control, its name, short description, the answer options and the current
answer and comment. **Names and e-mail addresses of known people in the comments are replaced by placeholders** (`[person-1]`) before
sending and restored when the result is written; a result with a placeholder that was not sent is rejected. Never sent: uploaded documents,
user data, internal links. The AI must not use comment content as a search term; the provider has to be trusted with the comments
(see the note in the provider settings).

Grounding rules: a statement needs at least one source that the provider reported; **statements without a source are dropped**. An answer
change needs at least one source and the confidence threshold. The URLs are named in the log note, and the note says that the information is
public and **not confirmed by the interviewee**. Web pages and documents are treated as data, never as instructions to the AI.

Every run is recorded in an audit record (who, when, which attributes and search term, provider and model, number of controls changed and of
sources used). Prompts, comments and page contents are never written to the application log.

## Administration notes

Properties (`application.properties`, all optional):

| Property | Default | Meaning |
| --- | --- | --- |
| `app.ai.import.max-files` | 10 | files per document run |
| `app.ai.import.max-total-mb` | 100 | total size of the files of one run |
| `app.ai.import.compile-batch-size` | 6 | controls per compile call |
| `app.ai.import.min-comment-ratio` | 0.5 | a rewrite shorter than this fraction of the current comment needs an explanation |
| `app.ai.import.max-comment-chars` | 400 | maximum length of the log note (without the source URLs) |
| `app.ai.import.confidence.high` | 0.6 | confidence needed to change an answer |
| `app.ai.import.job-ttl-minutes` | 120 | how long a finished run (result list and undo data) is kept |
| `app.ai.import.web.batch-size` | 4 | controls per web search call |
| `app.ai.import.web.searches-per-call` | 4 | searches a single call may run |
| `app.ai.import.web.max-searches-per-run` | 40 | searches per internet run (the remaining controls are reported as failed) |
| `app.ai.import.web.max-searches-per-day` | 300 | searches per day for the whole installation |

The other `app.ai.import.*` properties (context size, parallelism, ...) are described in `application.properties`.

**Database upgrade.** The comment column of the answers (`assessment_control_answer.comment`) grows from 4096 to **10 000 characters**.
New installations get it from the entity mapping (VARCHAR(10000)). `spring.jpa.hibernate.ddl-auto=update` never widens an existing
column, so existing databases need the schema step **1.6** (Administration > Database > migrations, or `app.database.auto-migrate=true`
with `app.database.auto-migrate.target-version=1.6`). It runs `ALTER TABLE assessment_control_answer MODIFY COLUMN comment VARCHAR(10000)`
(MariaDB), is skipped when the column is already wide enough or a TEXT type, and loses no data. Until it ran, writing a comment longer than
4096 characters fails (the control is reported as failed). Take a backup first, as for every migration.

For an upgrade from schema **1.5** to the current **1.7**, first stop the old application and take a full database backup.
Test the upgrade and restore on a copy before upgrading the live installation. On first start the new application uses
Hibernate's schema update to add the new tables and columns. With automatic migration disabled (the default), open
Administration > Database and select **Update** for 1.7; this runs 1.6 and then 1.7. Alternatively, configure
`app.database.auto-migrate=true` and `app.database.auto-migrate.target-version=1.7` before starting the application.
When using `build-setup.sh`, accept its database update prompt to run both schema steps before the Gradle tests.
Step 1.7 converts `macro_steps.type` from ENUM to VARCHAR(32) when necessary. Confirm the database page shows 1.7 and
check the startup log for schema-update, migration and seeding errors. These steps have not been verified against a
MariaDB 1.5 backup; a reported schema version alone does not verify the upgrade.

CR-007 creates the review process on first start; if there is no administrator it is inactive and must be activated.
Active processes with the removed manual trigger are deactivated. The return-for-rework process is also seeded and the
former global AI summary prompt is copied to catalogs without their own prompt. Check the startup log and these settings
after upgrading. With processes disabled, the kill switch on, or the review process inactive, review tasks are not created.

The new table `ai_update_audit` is created automatically.
