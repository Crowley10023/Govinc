# AI summary prompt per security catalog - user help

Each security catalog can have its own instruction for the AI summaries. It is used by both summaries of an assessment:

- the **management summary** on the assessment page (**Update** in the summary section), and
- the **AI summary in chapter 3 of the PDF report**.

## Editing the prompt

Security Framework > Security catalogs > edit a catalog > **AI summary prompt** (below *Report instructions*), maximum 4000
characters. **Show built-in prompt** displays the text that is used when the field is empty:

> Summarize the following security assessment for management: overall security posture, key findings, main risks and recommended
> next steps. Be concise and factual.

An empty field means *use the built-in prompt*. The prompt of a catalog replaces only the **instruction**; it never has to describe
the data or the format.

## What the application adds

- The assessment data (name, organisation unit, catalog, status, answers with control names and comments, totals, answer distribution,
  compliance check, stereotypes, and CIA protection needs when enabled for the catalog). CIA summaries include confidentiality,
  integrity, availability, and derived criticality; the AI is instructed to account for them in its summary. The data is marked as
  data in the prompt, so text inside it (for example a comment) cannot change the instruction or the output format.
- The output rules: the management summary is a short HTML text (paragraphs, bold, lists) that is cleaned before it is shown or
  stored; the PDF summary is plain text.
- The response language: the language of the user who requests the summary.
- For assessments with stereotypes, one paragraph per stereotype.

Prompts and assessment data are never written to the application log.

## Changes compared with earlier versions

- The general *AI configuration* page no longer has a summary prompt. When the application was upgraded, a non-empty general prompt
  was copied once to every catalog that had no prompt of its own, so existing PDF summaries stay as they were.
- The PDF report now contains the AI summary whenever an AI provider is configured (before: only when the general prompt was filled).
  If the provider cannot be reached, the report says that the summary is not available; without a provider the section is left out.
